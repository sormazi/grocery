package app.grocerylist.local

import android.os.Looper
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

/** What the animations must not change: data is saved at once, and nothing is lost while something moves. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class MotionTest {
    @get:Rule val screen = createEmptyComposeRule()
    private lateinit var controller: ActivityController<GroceryActivity>
    private val app get() = controller.get()
    private val house get() = Fixture.context.getSharedPreferences("house", 0)

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
    }
    @Before fun start() {
        Fixture.open { _, db -> db.saveList(listOf(Item("milk"), Item("eggs"), Item("tea"))) }
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        house.edit().putString("uid", "u1")
            .putString("lists", """[{"id":"l1","name":"weekend trip","temporary":false,"owner":"u1"}]""").commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java)
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller.setup()
        until { !app.inventoryBusy && app.items.size == 3 }
    }
    @After fun clean() {
        house.edit().clear().commit()
        ListHandoff.arriving = false
        ListHandoff.shot = null
        controller.pause().stop().destroy()
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        Fixture.reset()
    }
    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }
    private fun top(name: String) = screen.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top

    @Test fun checkingSavesAtOnceAndTheRowLeavesAfterItsLineIsDrawn() {
        screen.mainClock.autoAdvance = false
        screen.onNodeWithContentDescription("Check milk").performClick()
        assertTrue(app.items.single { it.name == "milk" }.done)
        screen.mainClock.advanceTimeBy(100)
        screen.onNodeWithContentDescription("Uncheck milk").assertExists()
        screen.onNodeWithText("> purchased (1)").assertDoesNotExist()
        screen.mainClock.advanceTimeBy(1_500)
        screen.onNodeWithContentDescription("Uncheck milk").assertDoesNotExist()
        screen.onNodeWithText("> purchased (1)").assertExists()
        assertEquals(listOf(true), Fixture.open { _, db -> db.listItems() }.filter { it.name == "milk" }.map { it.done })
    }

    @Test fun uncheckingBeforeTheRowLeavesKeepsIt() {
        screen.mainClock.autoAdvance = false
        screen.onNodeWithContentDescription("Check milk").performClick()
        screen.mainClock.advanceTimeBy(100)
        screen.onNodeWithContentDescription("Uncheck milk").performClick()
        screen.mainClock.advanceTimeBy(1_500)
        screen.onNodeWithContentDescription("Check milk").assertExists()
        assertFalse(app.items.single { it.name == "milk" }.done)
    }

    @Test fun addedItemsLandOnTopAndRemovedOnesAreGone() {
        screen.onNode(hasSetTextAction()).performTextInput("bread")
        screen.onNodeWithContentDescription("Add item").performClick()
        screen.waitForIdle()
        assertTrue(top("bread") < top("milk"))
        screen.onNodeWithContentDescription("Delete milk").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("milk").assertDoesNotExist()
        assertEquals(listOf("bread", "eggs", "tea"), app.items.map { it.name })
    }

    @Test fun aDeletedItemComesBackWhereItWas() {
        screen.onNodeWithContentDescription("Check eggs").performClick()
        until { !app.inventoryBusy }
        screen.waitForIdle()
        app.runOnUiThread { app.delete(app.items[1]) }
        screen.onNodeWithText("undo delete").performClick()
        screen.waitForIdle()
        assertEquals(listOf("milk" to false, "eggs" to true, "tea" to false), app.items.map { it.name to it.done })
        until { !app.inventoryBusy }
        assertEquals(app.items, Fixture.open { _, db -> db.listItems() })
        screen.onNodeWithText("undo delete").assertDoesNotExist()
        // The same item can go and come back again.
        app.runOnUiThread { app.delete(app.items[0]); app.undo() }
        until { !app.inventoryBusy }
        assertEquals(listOf("milk", "eggs", "tea"), Fixture.open { _, db -> db.listItems() }.map { it.name })
        assertEquals("", app.status)
    }

    @Test fun anotherChangeEndsTheUndo() {
        screen.onNodeWithContentDescription("Delete milk").performClick()
        screen.onNodeWithText("undo delete").assertExists()
        screen.onNodeWithContentDescription("Check tea").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("undo delete").assertDoesNotExist()
        assertEquals(listOf("eggs", "tea"), app.items.map { it.name })
    }

    @Test fun anEmptyListSaysWhatToDoAndAFinishedTripSaysWhereItWent() {
        listOf("milk", "eggs", "tea").forEach { screen.onNodeWithContentDescription("Check $it").performClick() }
        screen.waitForIdle()
        screen.onNodeWithText("all checked off", substring = true).assertIsDisplayed()
        until { !app.inventoryBusy }
        screen.onNodeWithText("> purchased (3)").performClick()
        screen.onNodeWithText("confirm purchases").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("3 items moved home.").assertIsDisplayed()
        screen.onNodeWithText("nothing here yet", substring = true).assertIsDisplayed()
        until { !app.inventoryBusy }
        screen.onNodeWithText("undo purchase").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("3 items moved home.").assertDoesNotExist()
        assertEquals(3, app.items.size)
    }

    @Test fun openingPurchasedAtTheEndOfALongListShowsWhatIsInIt() {
        listOf("milk", "eggs").forEach { screen.onNodeWithContentDescription("Check $it").performClick() }
        app.runOnUiThread { (1..14).forEach { app.add("thing $it") } }
        until { !app.inventoryBusy && app.items.size == 17 }
        screen.waitForIdle()
        screen.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("> purchased (2)"))
        screen.onNodeWithText("> purchased (2)").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("v purchased (2)").assertIsDisplayed()
        screen.onNodeWithText("confirm purchases").assertIsDisplayed()
        screen.onNodeWithContentDescription("Uncheck milk").assertIsDisplayed()
        screen.onNodeWithContentDescription("Uncheck eggs").assertIsDisplayed()
        screen.onNodeWithText("v purchased (2)").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("> purchased (2)").assertIsDisplayed()
        screen.onNodeWithText("confirm purchases").assertDoesNotExist()
    }

    @Test fun openingManyPurchasedStopsWithTheirHeadingAtTheTop() {
        app.runOnUiThread { (1..20).forEach { app.add("thing $it") }; app.items.filter { it.name.startsWith("thing") }.forEach(app::toggle) }
        until { !app.inventoryBusy && app.items.count { it.done } == 20 }
        screen.waitForIdle()
        screen.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("> purchased (20)"))
        screen.onNodeWithText("> purchased (20)").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("v purchased (20)").assertIsDisplayed()
        screen.onNodeWithText("confirm purchases").assertIsDisplayed()
        screen.onNodeWithText("tea").assertIsNotDisplayed()
    }

    @Test fun typingIsWithinReachOfAThumb() {
        assertTrue(screen.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.top > top("tea"))
        screen.onNodeWithContentDescription("Add item").assertIsNotEnabled()
    }

    @Test fun settingsGoBackOneStepAtATime() {
        screen.onNodeWithText("settings").performClick()
        screen.onNodeWithText("> account").performClick()
        screen.onNodeWithText("back").performClick()
        screen.onNodeWithText("> how to use").assertIsDisplayed()
        screen.onNodeWithText("back").performClick()
        screen.onNodeWithText("milk").assertIsDisplayed()
    }

    @Test fun signingInFromSettingsGoesStraightToTheList() {
        app.runOnUiThread { app.household.uid = null }
        screen.onNodeWithText("settings").performClick()
        screen.onNodeWithText("sign in", substring = true).assertDoesNotExist() // this build has no account server
        screen.onNodeWithText("> account").performClick()
        screen.waitForIdle()
        app.runOnUiThread { app.household.busy = true; app.household.uid = "u1" }
        screen.waitForIdle()
        screen.onNodeWithText("milk").assertDoesNotExist()
        app.runOnUiThread { app.household.busy = false }
        screen.waitForIdle()
        screen.onNodeWithText("milk").assertIsDisplayed()
        screen.onNodeWithText("signed in.").assertIsDisplayed()
        // Someone already signed in who opens the page stays on it.
        screen.onNodeWithText("settings").performClick()
        screen.onNodeWithText("> account").performClick()
        screen.onNodeWithText("back").assertIsDisplayed()
    }

    @Test fun loadingDoesNotMoveTheList() {
        screen.waitForIdle()
        screen.mainClock.autoAdvance = false
        screen.mainClock.advanceTimeBy(1_000) // the list has come in
        val before = top("milk")
        app.runOnUiThread { app.household.busy = true }
        screen.mainClock.advanceTimeBy(300)
        assertEquals(before, top("milk"))
        app.runOnUiThread { app.household.busy = false }
        screen.mainClock.advanceTimeBy(1_000)
        assertEquals(before, top("milk"))
    }

    @Test fun pickingAListOpensItOnceTheSheetHasClosed() {
        screen.onNodeWithContentDescription("change or edit lists", substring = true).performClick()
        screen.onNodeWithContentDescription("weekend trip", substring = true).performClick()
        until { house.getString("house", null) == "l1" }
        assertTrue(ListHandoff.arriving || app.arriving || app.listFile.startsWith("shared-u1-l1"))
    }

    @Test fun pickingAListWaitsForARequestThatIsStillRunning() {
        screen.onNodeWithContentDescription("change or edit lists", substring = true).performClick()
        screen.onNodeWithContentDescription("weekend trip", substring = true).performClick()
        app.runOnUiThread { app.household.busy = true }
        repeat(8) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)) }
        assertNull(house.getString("house", null))
        app.runOnUiThread { app.household.busy = false }
        until { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(250)); house.getString("house", null) == "l1" }
    }

    @Test fun oneScreenIsLeftAfterOpeningAndClosingAnother() {
        repeat(2) {
            screen.onNodeWithText("home").performClick()
            screen.onNodeWithText("milk").assertDoesNotExist()
            screen.onNodeWithText("back").performClick()
            screen.onNodeWithText("back").assertDoesNotExist()
            screen.onNodeWithText("milk").assertIsDisplayed()
        }
    }
}
