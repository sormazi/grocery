package app.grocerylist.local

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.Executor

/** What a push shows, when it stays quiet, and which list a tap opens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PushTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val home = "11111111-1111-1111-1111-111111111111"
    private val trip = "22222222-2222-2222-2222-222222222222"
    private val prefs get() = Fixture.context.getSharedPreferences("house", 0)
    private val manager get() = Fixture.context.getSystemService(NotificationManager::class.java)
    private var controller: ActivityController<GroceryActivity>? = null

    @Before fun signedIn() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
        prefs.edit().putString("uid", "me").putString("lists", """[
            {"id":"$home","name":"home","temporary":false,"owner":"me"},
            {"id":"$trip","name":"trip","temporary":false,"owner":"leo"}]""").commit()
        shadowOf(Fixture.context as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    @After fun clean() {
        controller?.run { pause().stop().destroy() }
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        listOf(home, trip).forEach { Fixture.context.deleteDatabase("shared-me-$it.db") }
        prefs.edit().clear().commit()
        Fixture.reset()
    }

    private fun push(text: String, list: String = home, user: String = "me", at: Long = 1_000_000) =
        Push(Fixture.context).show(mapOf("user" to user, "house" to list, "list" to "home", "text" to text), at)
    private fun shown(list: String = home): Notification? = manager.activeNotifications.singleOrNull { it.tag == list }?.notification
    private fun listShown(list: String = home): Notification? =
        manager.activeNotifications.firstOrNull { it.tag == list && it.id == 5 }?.notification
    private fun messageShown(list: String = home): Notification? =
        manager.activeNotifications.firstOrNull { it.tag == list && it.id == 6 }?.notification
    private fun messagePush(messages: List<Pair<String, String>>, changes: String? = null,
                            text: String = "maya: hi", list: String = home, user: String = "me",
                            at: Long = 1_000_000): Boolean {
        val array = JSONArray()
        messages.forEach { (who, words) -> array.put(JSONObject().put("who", who).put("text", words)) }
        val data = mutableMapOf("user" to user, "house" to list, "list" to "home", "text" to text,
            "messages" to array.toString())
        if (changes != null) data["changes"] = changes
        return Push(Fixture.context).show(data, at)
    }
    @Suppress("DEPRECATION")
    private fun messagesOf(notification: Notification): List<Pair<String?, String?>> {
        val raw = notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw)
            .map { it.senderPerson?.name?.toString() to it.text?.toString() }
    }
    @Suppress("DEPRECATION")
    private fun sendersOf(notification: Notification): List<android.app.Person?> {
        val raw = notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw).map { it.senderPerson }
    }
    private fun timesOf(notification: Notification): List<Long> {
        val raw = notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw).map { it.timestamp }
    }
    private fun shortcuts() = Fixture.context.getSystemService(ShortcutManager::class.java).dynamicShortcuts
    private fun open(intent: Intent) {
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java, intent).setup()
        settle { !controller!!.get().inventoryBusy }
    }
    private fun settle(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }
    private fun link(list: String) = Intent(Intent.ACTION_VIEW, Uri.parse("grocerylist://list/$list"))

    @Test fun changesToOneListShareOneNotification() {
        assertTrue(push("leo added milk"))
        assertTrue(push("leo added eggs", at = 1_030_000))
        assertTrue(push("ann added tea", trip))
        assertEquals(2, manager.activeNotifications.size)
        val home = shown()!!
        assertEquals("home", home.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("leo added eggs", home.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(listOf("leo added eggs", "leo added milk"),
            home.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)!!.map { it.toString() })
    }

    @Test fun aBurstSoundsOnceAndALaterChangeSoundsAgain() {
        fun quiet() = shown()!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        push("one"); assertFalse(quiet())
        push("two", at = 1_100_000); assertTrue(quiet())
        // Measured from the last sound, so a steady trickle can't stay silent forever.
        push("three", at = 1_130_000); assertFalse(quiet())
    }

    @Test fun staysQuietForOtherAccountsMutedListsAndSignedOutPhones() {
        assertFalse(push("leo added milk", user = "someone else"))
        Push(Fixture.context).mute(home, true)
        assertFalse(push("leo added milk"))
        assertTrue(push("leo added milk", trip))
        Push(Fixture.context).mute(home, false)
        assertTrue(push("leo added milk"))
        manager.cancelAll()
        prefs.edit().clear().commit()
        assertFalse(push("leo added milk"))
        assertFalse(Push(Fixture.context).show(emptyMap()))
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test fun tappingOpensThatListAndClearsItsNotification() {
        push("leo added milk", trip)
        push("leo added eggs", home)
        open(shadowOf(shown(trip)!!.contentIntent).savedIntent)
        assertEquals(trip, controller!!.get().household.house)
        assertEquals("shared-me-$trip.db", controller!!.get().listFile)
        assertNull(shown(trip))
        assertNotNull(shown(home))
        // The open list is already live on screen.
        assertFalse(push("leo added rice", trip))
        controller!!.pause().stop()
        assertTrue(push("leo added rice", trip))
        controller!!.restart().start().resume()
        assertNull(shown(trip))
    }

    @Test fun aLinkToAnUnknownListChangesNothing() {
        open(link("33333333-3333-3333-3333-333333333333"))
        assertNull(controller!!.get().household.house)
        assertEquals("memory.db", controller!!.get().listFile)
    }

    @Test fun tappingWhileTheAppIsOpenSwitchesList() {
        open(Intent(Intent.ACTION_MAIN))
        assertEquals("memory.db", controller!!.get().listFile)
        controller!!.newIntent(link(home))
        settle { prefs.getString("house", null) == home }
        assertEquals("shared-me-$home.db", prefs.getString("file", null))
    }

    @Test fun theSwitchMutesOneList() {
        open(link(home))
        val app = controller!!.get()
        app.runOnUiThread { app.setContent { ListAlerts(app, home) } }
        settle { true }
        screen.onNodeWithText("[x]", substring = true).assertIsOn().performClick()
        assertTrue(app.household.push.muted(home))
        assertFalse(app.household.push.muted(trip))
        screen.onNodeWithText("[ ]", substring = true).assertIsOff().performClick()
        assertFalse(app.household.push.muted(home))
    }

    @Test fun oldPushWithoutMessagesIsUnchanged() {
        assertTrue(push("leo added milk"))
        val n = listShown()!!
        assertEquals("shared-list-changes", n.channelId)
        assertNull(messageShown())
        assertEquals("leo added milk", n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
    }

    @Test fun unreadableMessagesFallBackToText() {
        val bad = listOf("not json", "[]", "{}", """[{"who":"maya"}]""", """[{"who":1,"text":"hi"}]""", """[{"who":"maya","text":""}]""")
        for ((i, value) in bad.withIndex()) {
            manager.cancelAll()
            val data = mapOf("user" to "me", "house" to home, "list" to "home", "text" to "leo added milk", "messages" to value)
            assertTrue(Push(Fixture.context).show(data, 1_000_000L + i))
            assertNull(messageShown())
            assertEquals("leo added milk", listShown()!!.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        }
    }

    @Test fun messagesShowSendersWordsTitleAndTile() {
        assertTrue(messagePush(listOf("maya" to "see you at 8", "leo" to "ok")))
        assertNull(listShown())
        val n = messageShown()!!
        val channel = manager.getNotificationChannel(n.channelId)
        assertEquals("Messages", channel.name)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertTrue(n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.contains("home") == true)
        assertEquals("home", n.extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString())
        assertTrue(n.extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION))
        assertEquals(Notification.CATEGORY_MESSAGE, n.category)
        assertEquals(home, n.shortcutId)
        assertEquals(listOf("maya" to "see you at 8", "leo" to "ok"), messagesOf(n))
        val people = sendersOf(n)
        assertEquals(listOf("maya", "leo"), people.map { it?.name?.toString() })
        assertTrue(people.all { it?.icon != null })
        assertTrue(people.none { it?.isImportant == true })
        assertTrue(shortcuts().any { it.id == home })
        val public = n.publicVersion!!
        assertEquals("new message", public.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertFalse(public.extras.toString().contains("home"))
    }

    @Test fun messageAndListChangeGiveTwoNotifications() {
        assertTrue(messagePush(listOf("maya" to "hi"), changes = "leo added milk", text = "maya: hi\nleo added milk"))
        assertEquals(2, manager.activeNotifications.count { it.tag == home })
        assertNotNull(messageShown())
        assertNotNull(listShown())
        assertEquals(listOf("maya" to "hi"), messagesOf(messageShown()!!))
        assertEquals("leo added milk", listShown()!!.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertEquals("shared-list-changes", listShown()!!.channelId)
    }

    @Test fun listChangesOffAtFirstCreationCopiesToMessages() {
        manager.createNotificationChannel(NotificationChannel("shared-list-changes", "Shared list changes",
            NotificationManager.IMPORTANCE_NONE))
        assertFalse(messagePush(listOf("maya" to "hi")))
        val messages = manager.notificationChannels.first { it.name == "Messages" }
        assertEquals(NotificationManager.IMPORTANCE_NONE, messages.importance)
        assertNull(messageShown())
    }

    @Test fun onlyMessagesOnStillRegistersAndShows() {
        manager.createNotificationChannel(NotificationChannel("shared-list-changes", "Shared list changes",
            NotificationManager.IMPORTANCE_NONE))
        manager.createNotificationChannel(NotificationChannel("shared-list-messages", "Messages",
            NotificationManager.IMPORTANCE_HIGH))
        assertTrue(Push(Fixture.context).allowed)
        assertTrue(messagePush(listOf("maya" to "hi"), changes = "leo added milk"))
        assertNotNull(messageShown())
        assertNull(listShown())
    }

    @Test fun everyMessageAlertsAndKeepsSixLinesAcrossPushes() {
        for (i in 0 until 8) {
            assertTrue(messagePush(listOf("maya" to "m$i"), at = 1_000_000L + i))
            assertEquals(0, messageShown()!!.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        }
        assertEquals((2..7).map { "maya" to "m$it" }, messagesOf(messageShown()!!))
    }

    @Test fun muteClearsBothKinds() {
        messagePush(listOf("maya" to "hi"), changes = "leo added milk")
        assertNotNull(messageShown())
        assertNotNull(listShown())
        Push(Fixture.context).mute(home, true)
        assertNull(messageShown())
        assertNull(listShown())
    }

    @Test fun tappingMessageOpensTheListAndOpenListStaysQuiet() {
        messagePush(listOf("maya" to "hi"))
        open(shadowOf(messageShown()!!.contentIntent).savedIntent)
        assertEquals(home, controller!!.get().household.house)
        assertNull(messageShown())
        assertFalse(messagePush(listOf("leo" to "ok"), list = home))
        assertTrue(messagePush(listOf("leo" to "ok"), list = trip))
    }

    @Test fun signOutClearsBothAndAllShortcuts() {
        messagePush(listOf("maya" to "hi"), changes = "leo added milk")
        assertTrue(shortcuts().any { it.id == home })
        Push(Fixture.context).forget(HouseApi(Fixture.context))
        assertNull(messageShown())
        assertNull(listShown())
        assertTrue(shortcuts().isEmpty())
    }

    @Test fun registerAndShowRemoveShortcutsForListsTheAccountLost() {
        messagePush(listOf("maya" to "hi"), list = home)
        assertTrue(shortcuts().any { it.id == home })
        prefs.edit().putString("lists", "[]").commit()
        Push(Fixture.context).register(HouseApi(Fixture.context), Executor { it.run() })
        assertTrue(shortcuts().isEmpty())
        messagePush(listOf("maya" to "hi"), list = home)
        prefs.edit().putString("lists", """[{"id":"$trip","name":"trip","temporary":false,"owner":"leo"}]""").commit()
        assertTrue(messagePush(listOf("leo" to "ok"), list = trip))
        assertTrue(shortcuts().none { it.id == home })
        assertTrue(shortcuts().any { it.id == trip })
    }

    @Test fun olderMessagesKeepTheirTimes() {
        assertTrue(messagePush(listOf("maya" to "old"), at = 1_000_000))
        assertTrue(messagePush(listOf("leo" to "new"), at = 1_030_000))
        assertEquals(listOf(1_000_000L, 1_030_000L), timesOf(messageShown()!!))
        assertTrue(messagePush(listOf("maya" to "again"), at = 1_060_000))
        assertEquals(listOf(1_000_000L, 1_030_000L, 1_060_000L), timesOf(messageShown()!!))
    }

    @Test fun shortcutsStayWithinThePhoneLimitAndNeverBlockMessages() {
        val third = "33333333-3333-3333-3333-333333333333"
        prefs.edit().putString("lists", """[
            {"id":"$home","name":"home","temporary":false,"owner":"me"},
            {"id":"$trip","name":"trip","temporary":false,"owner":"leo"},
            {"id":"$third","name":"school","temporary":false,"owner":"leo"}]""").commit()
        val sm = Fixture.context.getSystemService(ShortcutManager::class.java)
        shadowOf(sm).setMaxShortcutCountPerActivity(2)
        assertTrue(messagePush(listOf("maya" to "one"), list = home, at = 1_000_000))
        assertTrue(messagePush(listOf("maya" to "two"), list = trip, at = 1_030_000))
        assertTrue(messagePush(listOf("maya" to "three"), list = third, at = 1_060_000))
        assertNotNull(messageShown(third))
        assertTrue(shortcuts().size <= 2)
        assertTrue(shortcuts().any { it.id == third })
    }

    @Test fun creatingPushRemovesShortcutsForListsThatAreGone() {
        assertTrue(messagePush(listOf("maya" to "hi"), list = home))
        assertTrue(shortcuts().any { it.id == home })
        prefs.edit().putString("lists", "[]").commit()
        Push(Fixture.context)
        assertTrue(shortcuts().isEmpty())
    }

    @Test fun messagesVibrateByDefault() {
        assertTrue(messagePush(listOf("maya" to "hi")))
        val messages = manager.getNotificationChannel("shared-list-messages")!!
        assertEquals(NotificationManager.IMPORTANCE_HIGH, messages.importance)
        assertTrue(messages.shouldVibrate())
    }

    @Test fun loweredListChannelKeepsMessagesQuiet() {
        manager.createNotificationChannel(NotificationChannel("shared-list-changes", "Shared list changes",
            NotificationManager.IMPORTANCE_LOW))
        assertTrue(messagePush(listOf("maya" to "hi")))
        val messages = manager.getNotificationChannel("shared-list-messages")!!
        assertEquals(NotificationManager.IMPORTANCE_LOW, messages.importance)
        assertFalse(messages.shouldVibrate())
    }

    @Test fun silentListChannelKeepsMessagesSilentAndStill() {
        manager.createNotificationChannel(NotificationChannel("shared-list-changes", "Shared list changes",
            NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) })
        assertTrue(messagePush(listOf("maya" to "hi")))
        val messages = manager.getNotificationChannel("shared-list-messages")!!
        assertEquals(NotificationManager.IMPORTANCE_HIGH, messages.importance)
        assertNull(messages.sound)
        assertFalse(messages.shouldVibrate())
    }

    @Test fun allowedUsesListChannelUntilMessagesExists() {
        manager.createNotificationChannel(NotificationChannel("shared-list-changes", "Shared list changes",
            NotificationManager.IMPORTANCE_NONE))
        assertNull(manager.getNotificationChannel("shared-list-messages"))
        assertFalse(Push(Fixture.context).allowed)
        manager.createNotificationChannel(NotificationChannel("shared-list-messages", "Messages",
            NotificationManager.IMPORTANCE_HIGH))
        assertTrue(Push(Fixture.context).allowed)
    }

    @Test fun senderLettersAreLikeTheApp() {
        assertEquals("Ma", senderLetters("maya"))
        assertEquals("M", senderLetters("m"))
        assertEquals("Le", senderLetters("Leo"))
    }
}
