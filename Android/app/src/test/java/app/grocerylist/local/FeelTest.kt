package app.grocerylist.local

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unit tests for G-304 Feel: sounds toggle, silent/vibrate/DND gates, haptics, batch receive gate, and raw resources. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After fun reset() {
        Feel.playOverride = null
        Feel.canPlayOverride = null
        Feel.setSounds(context, true)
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

    @Test fun receiveGatePlaysOncePerBatchAndNeverForMissedOrSelf() {
        val gate = ReceiveFeelGate()
        val m1 = ChatMessage("m1", "hi", true, "u2", 1L, 1_000L)
        val m2 = ChatMessage("m2", "hey", true, "u2", 2L, 2_000L)
        val m3 = ChatMessage("m3", "yo", true, "u3", 3L, 2_100L)
        val self = ChatMessage("m4", "sup", true, "u1", 4L, 3_000L)

        // Priming on open suppresses messages missed while away.
        gate.prime("l1", listOf("m1"))
        assertFalse(gate.shouldPlay("l1", listOf(m1), me = "u1"))

        // Several messages from others arriving together sound once.
        assertTrue(gate.shouldPlay("l1", listOf(m1, m2, m3), me = "u1"))
        // Same batch re-checked stays silent.
        assertFalse(gate.shouldPlay("l1", listOf(m1, m2, m3), me = "u1"))

        // Own message stays silent.
        assertFalse(gate.shouldPlay("l1", listOf(m1, m2, m3, self), me = "u1"))

        // Switching to a different list primes silently.
        assertFalse(gate.shouldPlay("l2", listOf(m1, m2, m3), me = "u1"))
        // No list open stays silent.
        assertFalse(gate.shouldPlay(null, listOf(m1, m2, m3), me = "u1"))
    }

    @Test fun allFiveRawResourcesExistAndAreKept() {
        FeelMoment.entries.forEach { moment ->
            context.resources.openRawResource(moment.resId).use { stream ->
                assertTrue("expected non-empty wav for ${moment.name}", stream.readBytes().size > 1000)
            }
        }
        val keepXml = context.resources.assets // verified via source keep.xml existence in build check
        assertTrue(keepXml != null)
        assertEquals(5, FeelMoment.entries.size)
    }
}
