package app.grocerylist.local

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.test.core.app.ApplicationProvider
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.IOException

/** Unit tests for G-304 Feel: sounds toggle, silent/vibrate/DND gates, haptics, liveFrom receive sound, and raw resources. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var controller: ActivityController<GroceryActivity>? = null
    private var wasConversations = false

    private object Quiet : WebSocket {
        override fun cancel() {}
        override fun close(code: Int, reason: String?) = true
        override fun queueSize() = 0L
        override fun request() = Request.Builder().url("https://example.com").build()
        override fun send(text: String) = true
        override fun send(bytes: ByteString) = true
    }

    @After fun reset() {
        conversations = wasConversations
        controller?.pause()?.stop()?.destroy()
        controller = null
        Feel.playOverride = null
        Feel.canPlayOverride = null
        Feel.loadOverride = null
        Feel.nowOverride = null
        Feel.release()
        Feel.setAppForeground(true)
        Feel.setSounds(context, true)
    }

    private fun idle() {
        Memory.queue.submit {}.get()
        Household.network.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun openShared(shared: String): GroceryActivity {
        wasConversations = conversations
        conversations = true
        context.deleteDatabase(shared)
        context.getSharedPreferences("house", 0).edit()
            .putString("uid", "u1")
            .putString("names", """{"u1":"avi","u2":"maya"}""")
            .putString("house", "l1")
            .putString("file", shared)
            .putString("lists", """[{"id":"l1","name":"doc night","temporary":false,"owner":"u1"}]""")
            .commit()
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true)
            .putBoolean("historyNoticeSeen", true)
            .commit()
        val built = Robolectric.buildActivity(GroceryActivity::class.java).create()
        controller = built
        return built.get()
    }

    private class FakeSoundLoader : FeelSoundLoader {
        val calls = HashMap<FeelMoment, Int>()
        val callbacks = HashMap<FeelMoment, (Boolean) -> Unit>()
        val failedImmediately = HashSet<FeelMoment>()
        val played = mutableListOf<FeelMoment>()
        var released = false

        override fun load(moment: FeelMoment, onComplete: (Boolean) -> Unit) {
            calls[moment] = (calls[moment] ?: 0) + 1
            if (failedImmediately.remove(moment)) onComplete(false) else callbacks[moment] = onComplete
        }

        override fun play(moment: FeelMoment) {
            assertFalse("a released loader must not play", released)
            played += moment
        }

        override fun release() {
            released = true
            callbacks.clear()
        }

        fun complete(moment: FeelMoment, success: Boolean = true) {
            callbacks.remove(moment)?.invoke(success) ?: error("no pending load for $moment")
        }
    }

    private fun installLoader(loader: FakeSoundLoader, clock: () -> Long = { 0L }) {
        Feel.release()
        Feel.loadOverride = { loader }
        Feel.nowOverride = clock
        Feel.setAppForeground(true)
        Feel.init(context)
        FeelMoment.entries.forEach { assertEquals(1, loader.calls[it]) }
    }

    @Test fun unloadedSoundPlaysWhenReadyInTimeAndOnlyNewestRequestWaits() {
        val loader = FakeSoundLoader()
        var now = 0L
        installLoader(loader) { now }
        Feel.send(context, null)
        now = 200L
        Feel.claim(context, null)

        loader.complete(FeelMoment.Send)
        assertTrue(loader.played.isEmpty())
        now = 300L
        loader.complete(FeelMoment.Claim)
        assertEquals(listOf(FeelMoment.Claim), loader.played)
    }

    @Test fun unloadedSoundDropsAfterThreeHundredMilliseconds() {
        val loader = FakeSoundLoader()
        var now = 0L
        installLoader(loader) { now }
        Feel.receive(context, null)

        now = 301L
        loader.complete(FeelMoment.Receive)
        assertTrue(loader.played.isEmpty())
    }

    @Test fun failedSoundRetriesAtNextUseThenPlays() {
        val loader = FakeSoundLoader()
        loader.failedImmediately += FeelMoment.Receive
        installLoader(loader)
        assertEquals(1, loader.calls[FeelMoment.Receive])

        Feel.receive(context, null)
        assertEquals(2, loader.calls[FeelMoment.Receive])
        loader.complete(FeelMoment.Receive, success = false)
        Feel.receive(context, null)
        assertEquals(3, loader.calls[FeelMoment.Receive])
        Feel.receive(context, null) // A request during the third attempt still gets the 300 ms window.
        assertEquals(3, loader.calls[FeelMoment.Receive])
        loader.complete(FeelMoment.Receive)
        assertEquals(listOf(FeelMoment.Receive), loader.played)
    }

    @Test fun failedSoundStopsAfterThreeAttemptsUntilRestart() {
        val loader = FakeSoundLoader()
        loader.failedImmediately += FeelMoment.Receive
        installLoader(loader)
        repeat(2) {
            loader.failedImmediately += FeelMoment.Receive
            Feel.receive(context, null)
        }
        assertEquals(3, loader.calls[FeelMoment.Receive])

        Feel.receive(context, null)
        assertEquals(3, loader.calls[FeelMoment.Receive])
        assertFalse(FeelMoment.Receive in loader.callbacks)
        assertTrue(loader.played.isEmpty())
    }

    @Test fun silentModeSwitchedOnWhileLoadingDropsSound() {
        val loader = FakeSoundLoader()
        installLoader(loader)
        var audible = true
        Feel.canPlayOverride = { audible }
        Feel.receive(context, null)

        audible = false
        loader.complete(FeelMoment.Receive)
        assertTrue(loader.played.isEmpty())
    }

    @Test fun hapticDoesNotWaitAndLoadedSoundRechecksForeground() {
        val loader = FakeSoundLoader()
        installLoader(loader)
        val haptics = mutableListOf<Int>()
        val view = object : View(context) {
            override fun performHapticFeedback(feedbackConstant: Int): Boolean {
                haptics += feedbackConstant
                return true
            }
        }
        Feel.send(context, view)
        assertEquals(listOf(HapticFeedbackConstants.CLOCK_TICK), haptics)
        assertTrue(loader.played.isEmpty())

        Feel.setAppForeground(false)
        loader.complete(FeelMoment.Send)
        assertTrue(loader.played.isEmpty())
    }

    @Test fun readySoundReplacesOlderPendingRequest() {
        val loader = FakeSoundLoader()
        installLoader(loader)
        Feel.receive(context, null)
        loader.complete(FeelMoment.Send)

        Feel.send(context, null)
        assertEquals(listOf(FeelMoment.Send), loader.played)
        loader.complete(FeelMoment.Receive)
        assertEquals(listOf(FeelMoment.Send), loader.played)
    }

    @Test fun releasedLoaderDropsPendingSound() {
        val loader = FakeSoundLoader()
        installLoader(loader)
        Feel.receive(context, null)
        val lateCallback = loader.callbacks.getValue(FeelMoment.Receive)

        Feel.release()
        assertTrue(loader.released)
        val replacement = FakeSoundLoader()
        installLoader(replacement)
        lateCallback(true)
        assertTrue(loader.played.isEmpty())
        assertTrue(replacement.played.isEmpty())
    }

    @Test fun soundGateBlocksSilentVibrateAndDnd() {
        assertTrue(canPlayFeelSound(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_ALL))
        assertTrue(canPlayFeelSound(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN))
        assertFalse(canPlayFeelSound(AudioManager.RINGER_MODE_SILENT, NotificationManager.INTERRUPTION_FILTER_ALL))
        assertFalse(canPlayFeelSound(AudioManager.RINGER_MODE_VIBRATE, NotificationManager.INTERRUPTION_FILTER_ALL))
        assertFalse(canPlayFeelSound(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_PRIORITY))
        assertFalse(canPlayFeelSound(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_ALARMS))
        assertFalse(canPlayFeelSound(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_NONE))
    }

    @Test fun hapticsMatchSpecAndReceiveHasNone() {
        assertNull(hapticFor(FeelMoment.Receive, sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, hapticFor(FeelMoment.Send, sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, hapticFor(FeelMoment.Land, sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, hapticFor(FeelMoment.Claim, sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(HapticFeedbackConstants.CONFIRM, hapticFor(FeelMoment.CheckOff, sdkInt = Build.VERSION_CODES.R))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, hapticFor(FeelMoment.CheckOff, sdkInt = Build.VERSION_CODES.Q))
    }

    @Test fun soundsOffSilencesAudioButKeepsHaptic() {
        val played = mutableListOf<FeelMoment>()
        val haptics = mutableListOf<Int>()
        val view = object : View(context) {
            override fun performHapticFeedback(feedbackConstant: Int): Boolean {
                haptics += feedbackConstant
                return true
            }
        }
        Feel.playOverride = { played += it }
        Feel.canPlayOverride = { true }

        Feel.setSounds(context, false)
        assertFalse(Feel.soundsEnabled)
        Feel.send(context, view)
        assertTrue(played.isEmpty())
        assertEquals(listOf(HapticFeedbackConstants.CLOCK_TICK), haptics)

        Feel.setSounds(context, true)
        Feel.checkOff(context, view)
        assertEquals(listOf(FeelMoment.CheckOff), played)
        assertEquals(2, haptics.size)
    }

    @Test fun silentPhonePreventsSoundPlayback() {
        val played = mutableListOf<FeelMoment>()
        Feel.playOverride = { played += it }
        Feel.canPlayOverride = { false }
        Feel.setSounds(context, true)
        Feel.receive(context, null)
        assertTrue(played.isEmpty())
    }

    @Test fun receiveTrackerUsesServerSeqAndIgnoresUnsentAndSelf() {
        val tracker = ReceiveSoundTracker()
        val m1 = ChatMessage("m1", "missed", true, "u2", 5L, 1_000L)
        val m2 = ChatMessage("m2", "new1", true, "u2", 6L, 2_000L)
        val m3 = ChatMessage("m3", "new2", true, "u3", 7L, 2_100L)
        val self = ChatMessage("m4", "mine", true, "u1", 8L, 3_000L)
        val unsent = ChatMessage("m5", "unsent", true, "u2", null, 3_500L)

        // Not caught up yet -> silent.
        assertFalse(tracker.shouldPlay(null, listOf(m1, m2), me = "u1"))
        // Caught up at revision 5 -> missed msg (seq 5) stays silent.
        assertFalse(tracker.shouldPlay(5L, listOf(m1), me = "u1"))
        // Unsent message (seq null) never counts.
        assertFalse(tracker.shouldPlay(5L, listOf(m1, unsent), me = "u1"))
        // Several new messages from others (seq 6, 7 > 5) -> sounds once.
        assertTrue(tracker.shouldPlay(5L, listOf(m1, m2, m3), me = "u1"))
        // Re-check same batch -> silent.
        assertFalse(tracker.shouldPlay(5L, listOf(m1, m2, m3), me = "u1"))
        // Own message (seq 8 > 7) -> silent and advances highest seq.
        assertFalse(tracker.shouldPlay(5L, listOf(m1, m2, m3, self), me = "u1"))
        // Even if liveFrom stays 5, seq 6/7 are below highest seen 8.
        assertFalse(tracker.shouldPlay(5L, listOf(m1, m2, m3, self), me = "u1"))
    }

    @Test fun householdLiveFromStaysSilentOnMissedTwoRoundSyncFailedSyncAndRotation() {
        val log = mutableListOf<Pair<String, JSONObject>>()
        var failSync = true
        var maxPerRound = 1
        var ids = 0
        fun maya(text: String) = "m${++ids}".also { log += "u2" to saying(it, text)!! }
        var syncCalls = 0
        fun answer(after: Long): JSONObject {
            syncCalls++
            if (failSync) throw IOException("offline")
            val slice = log.withIndex().filter { it.index + 1 > after }.take(maxPerRound)
            val changes = slice.map { (at, change) ->
                JSONObject().put("seq", at + 1).put("actor", change.first).put("payload", JSONObject(change.second.toString()))
            }
            return JSONObject().put("house", "l1").put("revision", log.size).put("changes", JSONArray(changes))
        }

        val app = openShared("shared-u1-l1.db")
        app.household.askSync = { _, after, _ -> answer(after) }
        app.household.listen = { _, _, _, _, _, _, _ -> Quiet }
        val tracker = ReceiveSoundTracker()

        // 1. Failed first sync -> liveFrom stays null (silent).
        maya("missed while offline 1")
        maya("missed while offline 2")
        controller!!.start().resume().visible()
        idle()
        assertNull("failed sync must keep liveFrom null", app.household.liveFrom)
        assertFalse(tracker.shouldPlay(app.household.liveFrom, app.talk.messages, "u1"))

        // 2. Catch-up in TWO rounds (maxPerRound = 1): round 1 has more=true -> liveFrom still null.
        failSync = false
        maxPerRound = 1
        app.household.sync()
        idle()
        assertNull("round 1 with more=true must keep liveFrom null", app.household.liveFrom)
        assertFalse(tracker.shouldPlay(app.household.liveFrom, app.talk.messages, "u1"))
        // Round 2 finishes catch-up -> liveFrom becomes revision 2.
        idle()
        assertEquals(2L, app.household.liveFrom)
        // Missed messages (seq 1, 2) arrived with catch-up -> silent.
        assertFalse(tracker.shouldPlay(app.household.liveFrom, app.talk.messages, "u1"))

        // 3. New message arrives while live -> sounds once.
        maya("live now!")
        app.household.sync()
        repeat(3) { idle() }
        assertTrue(
            "expected live msg to sound (syncCalls=$syncCalls, log=${log.size}, items=${app.items.size}, liveFrom=${app.household.liveFrom}, msgs=${app.talk.messages.map { "${it.id}:${it.by}:${it.seq}" }})",
            tracker.shouldPlay(app.household.liveFrom, app.talk.messages, "u1")
        )

        // 4. Turning the phone with a message that already sounded -> silent.
        app.household.pause(turning = true)
        assertNull("pause must clear liveFrom", app.household.liveFrom)
        val rotatedTracker = ReceiveSoundTracker()
        maxPerRound = 10
        app.household.resume()
        repeat(2) { idle() }
        assertEquals(3L, app.household.liveFrom)
        assertFalse(rotatedTracker.shouldPlay(app.household.liveFrom, app.talk.messages, "u1"))
    }

    @Test fun allFiveRawResourcesExistAndAreKept() {
        FeelMoment.entries.forEach { moment ->
            context.resources.openRawResource(moment.resId).use { stream ->
                assertTrue("expected non-empty wav for ${moment.name}", stream.readBytes().size > 1000)
            }
        }
        assertEquals(5, FeelMoment.entries.size)
    }
}
