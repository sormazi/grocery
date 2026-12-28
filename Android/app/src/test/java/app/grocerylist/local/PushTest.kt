package app.grocerylist.local

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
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
    private fun open(intent: Intent) {
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().putBoolean("v116WhatsNewSeen", true).commit()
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
}
