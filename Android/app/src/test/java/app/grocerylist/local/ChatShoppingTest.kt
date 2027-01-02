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
    /** These are the headings of a chat list without the paper. ConversationTest has the other one. */
    @Before fun off() { conversations = false }
    @After fun clean() {
        conversations = BuildConfig.CONVERSATION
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

    @Test fun whatIsNotAnItemIsNotOfferedAgain() {
        evening()
        screen.onNodeWithText("make a list").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("> these aren't items").assertExists()
        screen.onNode(isToggleable() and hasText("wine")).assertIsOn().performClick()
        screen.onNodeWithText("> unticked aren't items").performClick()
        settle()
        assertEquals(listOf("chips", "ice"), offered)
        act { undo() }
        assertEquals(setOf("chips", "wine", "ice"), offered.toSet())
        act { notItems(chatPicks.filter { it.name == "wine" }) }
        // The next thing anyone says reads the whole chat again.
        act { add("lol") }
        until { offered == listOf("chips", "ice") }
        assertTrue("the chat stays", app.items.any { it.name == "wine?" })
        act { makeList(chatPicks) }
        act { add("we need wine") }
        until { "wine" in shopping }
    }

    /** The list on screen and the saved one have to agree, or the purchase is refused. */
    @Test fun whatAMessagePutOnTheListCanBeBought() {
        evening()
        act { makeList(chatPicks) }
        act { add("we need milk") }
        act { toggle(items.single { it.name == "milk" }) }
        act { confirmPurchases() }
        until { app.stock.any { it.name == "milk" } }
        assertNotEquals("last change wasn't saved. try again.", app.status)
    }

    @Test fun whatIsRemembered() {
        val prefs = Fixture.context.getSharedPreferences("house", 0)
        val known = ChatPick("apple", listOf("l1"))
        val unknown = ChatPick("tified", listOf("l1"))
        val milk = ChatPick("milk", listOf("l2"))
        NotItems(prefs).add(listOf(known, unknown))
        val later = listOf(known, unknown, milk, known.copy(lines = listOf("l1", "l3")), unknown.copy(lines = listOf("l9")))
        assertEquals("a product can be needed later", listOf(milk, later[3]), NotItems(prefs).leftOut(later))
        NotItems(prefs).remove(listOf(unknown))
        assertTrue(unknown in NotItems(prefs).leftOut(later))
    }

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
        screen.onNode(isToggleable() and hasText("wine")).assertIsOn().performClick()
        screen.onNode(isToggleable() and hasText("wine")).assertIsOff()
        screen.onAllNodesWithText("make a list").onLast().performClick()
        until { !app.inventoryBusy && app.chat.exists }
        screen.waitForIdle()
        assertEquals(setOf("chips", "ice"), shopping.toSet())
        screen.onNodeWithText("to buy").assertIsDisplayed()
        // Its place is taken by what was just done, for a moment.
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
        screen.waitForIdle()
        screen.onNodeWithText("> to buy: wine").assertIsDisplayed()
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

    /** Avi's list on test14 and test15: only what was on it before a line was said could be claimed. */
    private fun docnight() {
        start("u2" to "where are you?", "u1" to "on my way", "u2" to "lol", "u1" to "chips", "u1" to "wine", "u2" to "salsa")
        act { makeList(chatPicks.filter { it.name != "salsa" }) }
        assertEquals(setOf("chips", "wine"), shopping.toSet())
    }
    private fun getter(name: String) = app.items.firstOrNull { it.name == name && it.id in app.chat.made }?.let { app.getters[it.id] }
    private fun settle() { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10)); screen.waitForIdle() }

    @Test fun whatIsSaidGoesOnTheListAtOnce() {
        docnight()
        act { add("ok ill get the wine") }
        act { add("im testing features") }
        act { add("if you say ill get the wine") }
        act { add("itll say you") }
        assertEquals("talk adds nothing", setOf("chips", "wine"), shopping.toSet())
        assertEquals("u1", getter("wine"))
        for ((line, name) in listOf("ill get chicken also" to "chicken", "ill get rice too" to "rice", "i'll get bread as well" to "bread")) {
            app.runOnUiThread { app.add(line) }
            assertTrue("$name is there before it is saved", name in shopping)
            until { !app.inventoryBusy }
            assertEquals(name, 1, shopping.count { it == name })
            assertEquals(name, "u1", getter(name))
            assertTrue("the line stays", app.items.any { it.name == line && it.id !in app.chat.made })
        }
        act { add("just testing") }
        assertEquals("neither added nor offered", listOf("salsa"), offered)
        act { add("ill get chips") }
        assertEquals("u1", getter("chips"))
        assertEquals("not twice", 1, shopping.count { it == "chips" })
        for ((line, name) in listOf("eggs are needed" to "eggs", "we need milk" to "milk", "butter" to "butter")) {
            act { add(line) }
            assertTrue(name, name in shopping)
            assertNull(name, getter(name))
        }
        assertEquals("what maya said is still offered", listOf("salsa"), offered)
    }

    /** Everything typed into the box one after the other, the way it was on the phone. */
    @Test fun typedOneAfterTheOther() {
        start("u2" to "where are you?", "u1" to "on my way", "u2" to "lol", "u1" to "chips", "u1" to "wine", "u2" to "salsa")
        act { makeList(chatPicks.filter { it.name != "salsa" }) }
        settle()
        val box = screen.onNode(hasSetTextAction())
        box.performClick()
        fun send(line: String) {
            box.performTextInput(line)
            box.performImeAction()
            until { !app.inventoryBusy && app.items.any { it.name == line } }
        }
        listOf("ok ill get the wine", "im testing features", "if you say ill get the wine", "itll say you", "ill get chicken also", "ill get chips").forEach(::send)
        settle()
        System.getenv("CLAIM_OLD")?.let {
            println("OLD offered=$offered focused, bar=" + screen.onAllNodes(hasText("to buy: ", substring = true)).fetchSemanticsNodes().size)
            send("chicken is needed"); send("ill get the chicken"); settle()
            println("OLD offered=$offered focused, bar=" + screen.onAllNodes(hasText("to buy: ", substring = true)).fetchSemanticsNodes().size)
            return
        }
        assertEquals("u1", getter("chicken"))
        send("chicken is needed")
        send("ill get the chicken")
        settle()
        assertEquals(setOf("chicken", "chips", "wine"), shopping.toSet())
        assertEquals(3, shopping.size)
        assertEquals("u1", getter("chicken"))
        screen.onAllNodesWithContentDescription("you're getting it", useUnmergedTree = true).assertCountEquals(3)
        picture("typed")
    }

    @Test fun undoTakesBackTheLineAndTheItem() {
        docnight()
        val before = app.items.toSet()
        act { add("ill get chicken also") }
        assertTrue("chicken" in shopping)
        act { undo() }
        assertEquals(before, app.items.toSet())
        act { add("ill get chicken also") }
        assertTrue("again", "chicken" in shopping)
        act { delete(items.first { it.name == "chicken" }) }
        assertFalse("removed stays removed", "chicken" in shopping || "chicken" in offered)
    }

    @Test fun aQuestionStillWaitsForAnAnswer() {
        docnight()
        act { add("cheese?") }
        assertFalse("cheese" in shopping)
        says("u2", "grapes?")
        act { restock("nothing"); remote(Memory(this, shared).use { it.readableDatabase.listItems() }, revision) }
        until { app.items.any { it.name == "grapes?" } }
        act { add("yes") }
        assertTrue("grapes" in shopping)
        assertFalse("nobody answered avi", "cheese" in shopping)
    }

    @Test fun theOfferStaysWhileTheBoxHasFocus() {
        docnight()
        settle()
        screen.onNodeWithText("> to buy: ", substring = true).assertIsDisplayed()
        screen.onNode(hasSetTextAction()).performClick()
        settle()
        screen.onNode(hasSetTextAction()).assertIsFocused()
        screen.onNodeWithText("> to buy: ", substring = true).assertIsDisplayed()
        screen.onNode(hasSetTextAction()).performTextInput("ill get chicken also")
        screen.onNode(hasSetTextAction()).performImeAction()
        until { !app.inventoryBusy && "chicken" in shopping }
        screen.waitForIdle()
        screen.onNodeWithText("chicken is on the list.").assertIsDisplayed()
        picture("said")
        settle()
        screen.onNodeWithText("> to buy: ", substring = true).assertIsDisplayed()
        picture("said-later")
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
