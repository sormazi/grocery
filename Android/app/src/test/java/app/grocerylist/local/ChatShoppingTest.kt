package app.grocerylist.local

import android.os.Looper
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Making a shopping list from the chat of a shared list, in the real activity. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ChatShoppingTest {
    @get:Rule val screen = createEmptyComposeRule()
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val shared = "shared-u1-l1.db"

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
    }
    @After fun clean() {
        controller?.pause()?.stop()?.destroy()
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        Fixture.context.deleteDatabase(shared)
        Fixture.context.getSharedPreferences("house", 0).edit().clear().commit()
        Fixture.reset()
    }

    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }
    private var seq = 0
    private fun says(by: String, vararg lines: String) = Memory(Fixture.context, shared).use { memory ->
        memory.writableDatabase.receive(JSONArray(lines.map {
            JSONObject().put("seq", ++seq).put("actor", by).put("payload", listOperation(listOf(Change(Item(it), "add", "typed"))))
        }))
    }
    private fun act(block: GroceryActivity.() -> Unit) { app.runOnUiThread { app.block() }; until { !app.inventoryBusy } }
    private fun start(vararg chat: Pair<String, String>) {
        chat.forEach { (by, line) -> says(by, line) }
        Fixture.context.getSharedPreferences("house", 0).edit().putString("uid", "u1").putString("names", """{"u1":"avi","u2":"maya"}""").putString("house", "l1").putString("file", shared)
            .putString("lists", """[{"id":"l1","name":"doc night","temporary":false,"owner":"u1"}]""").commit()
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java)
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller!!.setup()
        until { !app.inventoryBusy && app.authors.isNotEmpty() }
    }
    private val offered get() = app.chatPicks.map { it.name }
    private val shopping get() = app.items.filter { it.id in app.chat.made }.map { it.name }

    private fun evening() = start("u1" to "where are you?", "u2" to "on my way", "u2" to "lol", "u1" to "chips?", "u1" to "wine?", "u2" to "whatever you like", "u1" to "ice")

    @Test fun makingItKeepsTheChat() {
        evening()
        assertEquals(listOf("chips", "wine", "ice"), offered)
        val before = app.items
        act { makeList(chatPicks.filter { it.name != "wine" }) }
        assertEquals(listOf("chips", "ice"), shopping)
        assertEquals(before, app.items.filter { it.id !in app.chat.made })
        assertEquals("left out this time, offered again", listOf("wine"), offered)
        act { undo() }
        assertEquals(emptyList<String>(), shopping)
        assertEquals(listOf("chips", "wine", "ice"), offered)
    }

    @Test fun theOfferTheListAndTheChatOnScreen() {
        evening()
        fun top(text: String) = screen.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
        screen.onNodeWithText("make a list").performClick()
        screen.waitForIdle()
        assertTrue("the preview is open", screen.onAllNodesWithText("make a list").fetchSemanticsNodes().size == 2)
        screen.onNodeWithText("[x] wine").performClick()
        screen.onNodeWithText("[ ] wine").assertExists()
        screen.onAllNodesWithText("make a list").onLast().performClick()
        until { !app.inventoryBusy && app.chat.exists }
        screen.waitForIdle()
        assertEquals(setOf("chips", "ice"), shopping.toSet())
        screen.onNodeWithText("to buy").assertIsDisplayed()
        // Its place is taken by what was just done, for a moment.
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
        screen.waitForIdle()
        screen.onNodeWithText("1 new to buy").assertIsDisplayed()
        assertTrue(top("to buy") < top("chat"))
        screen.onNodeWithContentDescription("doc night, 2 open", substring = true).assertExists()
        screen.onNodeWithContentDescription("Check chips?").assertDoesNotExist()
        screen.onNodeWithContentDescription("Check chips").performClick()
        until { !app.inventoryBusy && app.items.any { it.done } }
        screen.onNodeWithText("done shopping").performClick()
        until { !app.inventoryBusy && app.stock.isNotEmpty() }
        screen.waitForIdle()
        assertTrue("the chat stays", app.items.any { it.name == "chips?" })
        screen.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "bought")).assertTextContains("chips?")
    }

    @Test fun oneLineCanNameSeveralThings() {
        start("u2" to "where are you?", "u1" to "on my way", "u2" to "lol", "u2" to "we need napkins and ice", "u2" to "salsa")
        assertEquals(listOf("napkins", "ice", "salsa"), offered)
        act { makeList(chatPicks.filter { it.name != "ice" }) }
        assertEquals("still to be offered", listOf("ice"), offered)
    }

    @Test fun groceriesWithAFewJokesKeepTheirRooms() {
        start(*(listOf("milk", "eggs", "bread", "rice", "shampoo", "bleach", "butter", "cheese", "apples", "tea") + listOf("lol", "thanks", "on my way")).map { "u2" to it }.toTypedArray())
        assertEquals(emptyList<String>(), offered)
        screen.onNodeWithText("kitchen").assertExists()
    }

    @Test fun anAnswerIsNotARepeat() {
        start("u2" to "where are you?", "u1" to "on my way", "u2" to "lol", "u2" to "chips?", "u2" to "ice", "u2" to "salsa")
        assertEquals(emptyList<String>(), offered)
        act { add("chips") }
        assertEquals("it is a message too", 2, app.items.count { productKey(it.name) == productKey("chips") })
        until { offered.size == 3 }
        assertEquals(listOf("chips", "ice", "salsa"), offered)
    }

    @Test fun aDeletedItemComesBackToTheShoppingList() {
        evening()
        act { makeList(chatPicks) }
        act { delete(items.first { it.id in chat.made && it.name == "wine" }) }
        assertEquals(listOf("chips", "ice"), shopping)
        act { undo() }
        assertEquals(setOf("chips", "ice", "wine"), shopping.toSet())
    }

    @Test fun theStoreAlertNamesEachThingOnce() {
        evening()
        act { makeList(chatPicks) }
        assertEquals(setOf("chips", "wine", "ice"), Reminders(app).openItems(app.items).names.keys)
    }

    @Test fun aRepeatInANormalListIsStillOne() {
        start("u1" to "milk", "u2" to "eggs")
        act { add("milk") }
        assertEquals(1, app.items.count { it.name == "milk" })
        assertEquals(emptyList<String>(), offered)
    }

    private fun picture(name: String) {
        val dir = System.getenv("CLAIM_PICTURES") ?: return
        screen.waitForIdle()
        java.io.File(dir, "$name.png").outputStream().use {
            val view = app.window.decorView
            android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                .also { shot -> view.draw(android.graphics.Canvas(shot)) }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun namesOnWhatPeopleAreGetting() {
        start("u1" to "where are you?", "u2" to "on my way", "u2" to "lol", "u1" to "chips?", "u1" to "wine?", "u2" to "ok i'll get the wine", "u2" to "chips sounds good", "u1" to "ice")
        screen.onNodeWithText("make a list").performClick()
        screen.waitForIdle()
        screen.onAllNodesWithContentDescription("maya is getting it", useUnmergedTree = true).assertCountEquals(1)
        screen.onAllNodesWithText("make a list").onLast().performClick()
        until { !app.inventoryBusy && app.chat.exists }
        assertEquals(setOf("wine"), app.items.filter { it.id in app.getters }.map { it.name }.toSet())
        screen.waitForIdle()
        screen.onNodeWithText("2 up for grabs").assertIsDisplayed()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
        picture("list")
        val ice = app.items.first { it.name == "ice" && it.id in app.chat.made }
        act { claim(ice, true) }
        assertEquals("u1", app.getters[ice.id])
        screen.waitForIdle()
        screen.onNodeWithText("you're getting ice.").assertIsDisplayed()
        screen.onNodeWithText("1 up for grabs").assertIsDisplayed()
        screen.onAllNodesWithContentDescription("you're getting it", useUnmergedTree = true).assertCountEquals(1)
        act { claim(items.first { it.name == "chips" && it.id in chat.made }, true) }
        screen.waitForIdle()
        screen.onNodeWithText("all taken").assertIsDisplayed()
        act { claim(ice, false) }
        assertNull(app.getters[ice.id])
        assertTrue("nothing left the list", ice in app.items)
        says("u2", "actually i can't")
        act { restock("nothing"); remote(Memory(this, shared).use { it.readableDatabase.listItems() }, revision) }
        until { app.getters.size == 1 }
    }

    @Test fun whatIsNeededLaterIsOfferedToo() {
        start("u2" to "where are you?", "u1" to "on my way", "u2" to "lol", "u1" to "chips", "u2" to "salsa", "u1" to "ice", "u1" to "chicken is needed")
        screen.waitForIdle()
        screen.onNodeWithText("4 to buy").assertIsDisplayed()
        screen.onNodeWithText("make a list").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("[x] chicken").performClick()
        screen.onAllNodesWithText("make a list").onLast().performClick()
        until { !app.inventoryBusy && app.chat.exists }
        assertEquals(setOf("chips", "salsa", "ice"), shopping.toSet())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
        act { add("rice is needed") }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
        screen.waitForIdle()
        assertEquals(setOf("chicken", "rice"), app.chatPicks.map { it.name }.toSet())
        screen.onNodeWithText("2 new to buy").assertIsDisplayed()
    }

    @Test fun aLineAboutTheMilkIsNotGroceries() {
        start("u1" to "milk", "u2" to "shampoo", "u1" to "eggs", "u2" to "i'll get the milk")
        until { app.claimLines.isNotEmpty() }
        screen.waitForIdle()
        screen.onAllNodesWithContentDescription("maya is getting it", useUnmergedTree = true).assertCountEquals(1)
        fun top(text: String) = screen.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
        assertTrue("talk is above the rooms", top("i'll get the milk") < top("kitchen"))
        picture("normal")
    }

    @Test @Config(qualifiers = "w320dp-h700dp-xhdpi", fontScale = 1.5f)
    fun aLongNameFitsOnASmallScreenWithLargeText() {
        start("u1" to "where are you?", "u2" to "on my way", "u2" to "lol", "u1" to "strawberry cheesecake ice cream", "u2" to "salsa", "u2" to "ok i'll get the ice cream", "u1" to "chips", "u1" to "i'll get the chips")
        act { makeList(chatPicks) }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
        screen.waitForIdle()
        val name = screen.onNodeWithContentDescription("maya is getting it", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val x = screen.onNodeWithContentDescription("Delete strawberry cheesecake ice cream").fetchSemanticsNode().boundsInRoot
        assertTrue("$name runs into $x", name.right <= x.left)
        val free = screen.onNodeWithText("1 up for grabs").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(screen.onNodeWithText("to buy").fetchSemanticsNode().boundsInRoot.right <= free.left)
        picture("small")
    }
}
