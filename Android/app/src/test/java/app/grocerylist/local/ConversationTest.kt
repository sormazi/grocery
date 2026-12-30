package app.grocerylist.local

import android.os.Looper
import androidx.compose.ui.geometry.Offset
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

/** A shared list that people talk in, shown as a conversation with the shopping list on paper. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ConversationTest {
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
    @Before fun on() { conversations = true }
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

    private fun evening() = start("u2" to "movie at 8?", "u2" to "only if there's chips", "u1" to "salsa?", "u2" to "no never again", "u1" to "sauvignon blanc?",
        "u2" to "whatever you'd like", "u2" to "i'll get the wine", "u1" to "chicken is needed", "u2" to "classic you")
    private fun settle() { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10)); screen.waitForIdle() }
    private fun made() { evening(); act { makeList(chatPicks) }; settle() }
    private val folded get() = screen.onNode(hasContentDescription("shopping list,", substring = true))
    private fun picture(name: String) {
        val dir = System.getenv("PAPER_PICTURES") ?: return
        screen.waitForIdle()
        java.io.File(dir, "$name.png").outputStream().use {
            val view = app.window.decorView
            android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                .also { shot -> view.draw(android.graphics.Canvas(shot)) }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun nothingChangesWhenItIsOff() {
        conversations = false
        start("u1" to "where are you?", "u2" to "on my way", "u2" to "lol", "u1" to "chips?", "u1" to "wine?", "u2" to "whatever you like", "u1" to "ice")
        act { makeList(chatPicks) }
        settle()
        screen.onNodeWithText("to buy").assertIsDisplayed()
        screen.onNodeWithText("stores").assertIsDisplayed()
        folded.assertDoesNotExist()
    }

    @Test fun aPlainSharedListStaysAList() {
        start("u1" to "milk", "u2" to "eggs", "u1" to "bread you like", "u2" to "thank you cards", "u2" to "2 avocados", "u1" to "is there rice?", "u1" to "oat milk", "u1" to "tea")
        screen.onNodeWithContentDescription("Check milk").assertIsDisplayed()
        screen.onNodeWithText("add an item").assertIsDisplayed()
    }

    @Test fun talkingToYourselfIsNotAConversation() {
        start("u1" to "salsa?", "u1" to "wine?", "u1" to "chicken is needed")
        screen.onNodeWithContentDescription("Check salsa?").assertIsDisplayed()
    }

    @Test fun theConversationAndThePaper() {
        made()
        picture("folded")
        for (label in listOf("chat", "to buy", "stores", "home")) screen.onNodeWithText(label).assertDoesNotExist()
        screen.onNodeWithText("message").assertIsDisplayed()
        fun top(text: String) = screen.onNodeWithContentDescription(text).fetchSemanticsNode().boundsInRoot
        assertTrue("oldest first", top("you: chicken is needed").top < top("maya: classic you").top)
        assertTrue("yours are on the right", top("you: chicken is needed").left > top("maya: classic you").left)
        folded.assertIsDisplayed().performClick()
        settle()
        screen.onNodeWithText("done shopping").assertDoesNotExist()
        screen.onNode(isToggleable() and hasText("wine")).performClick()
        until { !app.inventoryBusy && app.items.any { it.done } }
        settle()
        picture("open")
        screen.onNodeWithText("done shopping").performClick()
        until { !app.inventoryBusy && app.stock.isNotEmpty() }
        settle()
        assertTrue("the conversation stays", app.items.any { it.name == "i'll get the wine" })
        screen.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "bought")).assertContentDescriptionContains("i'll get the wine", substring = true)
        assertTrue("folded again", screen.onAllNodesWithText("fold up").fetchSemanticsNodes().isEmpty())
        picture("bought")
    }

    @Test fun thePaperStaysWhereItIsPut() {
        made()
        val from = folded.fetchSemanticsNode().boundsInRoot
        folded.performTouchInput { down(center); repeat(10) { moveBy(Offset(-20f, 40f)) }; up() }
        screen.waitForIdle()
        val to = folded.fetchSemanticsNode().boundsInRoot
        assertTrue("$from to $to", to.left < from.left - 100 && to.top > from.top + 200)
        assertTrue("a drag doesn't open it", screen.onAllNodesWithText("fold up").fetchSemanticsNodes().isEmpty())
        picture("dragged")
        folded.performTouchInput { down(center); repeat(40) { moveBy(Offset(100f, -100f)) }; up() }
        screen.waitForIdle()
        val end = folded.fetchSemanticsNode().boundsInRoot
        assertTrue("never off the screen: $end", end.right <= app.window.decorView.width && end.top >= 0)
        val kept = app.getSharedPreferences("grocery_ui", 0).getString("paper:l1", null)
        assertNotNull(kept)
    }

    @Test fun whatYouSayShowsAndLands() {
        made()
        val box = screen.onNode(hasSetTextAction())
        box.performTextInput("we need ice")
        box.performImeAction()
        until { !app.inventoryBusy && app.items.any { it.name == "ice" } }
        settle()
        screen.onNodeWithContentDescription("you: we need ice").assertIsDisplayed()
        folded.assertContentDescriptionContains("4 to get", substring = true)
    }

    @Test fun oneThingIsEnoughForThePaper() {
        start("u2" to "where are you?", "u1" to "on my way", "u2" to "lol", "u2" to "chips")
        settle()
        screen.onNodeWithText("1 to buy").assertIsDisplayed()
        act { makeList(chatPicks) }
        settle()
        folded.assertContentDescriptionContains("1 to get", substring = true)
    }

    @Test fun theOtherPagesAreBehindTheName() {
        made()
        screen.onNodeWithContentDescription("doc night, ", substring = true).performClick()
        settle()
        screen.onNodeWithText("home").performScrollTo().performClick()
        settle()
        screen.onNodeWithText("back").assertIsDisplayed()
    }

    @Test fun groceriesWithAFewQuestionsStayAList() {
        start("u1" to "milk", "u1" to "eggs", "u2" to "bread", "u2" to "butter", "u1" to "paper towels", "u1" to "dish soap", "u2" to "cheese?", "u1" to "wine?", "u2" to "rice?")
        screen.onNodeWithContentDescription("Check cheese?").assertIsDisplayed()
        folded.assertDoesNotExist()
        for (item in listOf("cheese?", "zorbo flakes?", "red bell pepper?", "milk")) assertFalse(item, isMessage(item))
        for (line in listOf("movie at 8?", "do we need rice?", "i'll get the wine", "lol")) assertTrue(line, isMessage(line))
    }

    @Test fun whatWasCheckedBeforeIsOnThePaper() {
        start("u1" to "milk", "u2" to "chips")
        act { toggle(items.first { it.name == "milk" }) }
        says("u2", "where are you?", "do we need rice?")
        says("u1", "on my way", "yes please")
        act { restock("nothing"); remote(Memory(this, shared).use { it.readableDatabase.listItems() }, revision) }
        settle()
        folded.assertContentDescriptionContains("all in the cart", substring = true)
        screen.onNodeWithText("to buy", substring = true).assertIsDisplayed()
        folded.performClick()
        settle()
        screen.onNodeWithText("done shopping").assertIsDisplayed()
        screen.onNode(isToggleable() and hasText("milk")).performClick()
        until { !app.inventoryBusy && app.items.none { it.done } }
        settle()
        screen.onNode(isToggleable() and hasText("milk")).assertIsOff()
    }

    @Test fun aMissedThingCanBePutOnTheList() {
        made()
        screen.onNodeWithContentDescription("maya: only if there's chips").performClick()
        settle()
        screen.onNodeWithText("save").assertDoesNotExist()
        screen.onNodeWithText("> put on the list: chips").performClick()
        until { !app.inventoryBusy && app.items.any { it.name == "chips" } }
        settle()
        screen.onNodeWithContentDescription("maya: only if there's chips")
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "chips on the list"))
        folded.assertContentDescriptionContains("4 to get", substring = true)
    }

    @Test fun whatAMessageIsCalledOnTheList() {
        assertEquals(listOf("rice"), namedIn("do we need rice?"))
        assertEquals(listOf("cheese"), namedIn("cheese?"))
        assertEquals(listOf("chips"), namedIn("only if there's chips"))
        assertEquals(listOf("chicken"), namedIn("chicken is needed"))
        assertEquals(listOf("zorbo flakes"), namedIn("zorbo flakes"))
        assertEquals(listOf("where are you?"), namedIn("where are you?"))
    }

    @Test fun theOpenPaperStaysOpenWhenThePhoneTurns() {
        made()
        folded.performClick()
        settle()
        controller!!.recreate()
        until { !app.inventoryBusy && app.items.isNotEmpty() }
        settle()
        screen.onNodeWithText("fold up").assertIsDisplayed()
    }

    @Test fun aMessageWithACommaIsOneMessage() {
        start("u2" to "movie at 8?", "u1" to "who's in?", "u2" to "me too", "u1" to "sounds good")
        val box = screen.onNode(hasSetTextAction())
        for (text in listOf("OK, see you at 8", "chips, salsa, ice")) {
            box.performTextInput(text)
            box.performImeAction()
            until { !app.inventoryBusy && app.items.any { it.name == text.lowercase() } }
        }
        settle()
        assertEquals(6, app.items.size)
        screen.onNodeWithContentDescription("you: ok, see you at 8").assertIsDisplayed()
        // What it asks for is still three things.
        assertEquals(setOf("chips", "salsa", "ice"), app.chatPicks.map { it.name }.toSet())
        act { makeList(chatPicks) }
        settle()
        assertEquals(9, app.items.size)
        folded.assertContentDescriptionContains("3 to get", substring = true)
    }

    /** In a plain list a comma still separates items, also in a shared one. */
    @Test fun aPlainListStillSplits() {
        start("u2" to "milk", "u1" to "eggs")
        val box = screen.onNode(hasSetTextAction())
        box.performTextInput("chips, salsa, ice")
        box.performImeAction()
        until { !app.inventoryBusy && app.items.size == 5 }
    }

    /** A message that puts something on the list used to stay below the edge of a long chat. */
    @Test fun yourMessageShowsInALongChat() {
        val talk = (1..14).flatMap { listOf("u1" to "where are you now $it?", "u2" to "on my way") }
        start(*talk.toTypedArray(), "u2" to "chips")
        act { makeList(chatPicks) }
        settle()
        val box = screen.onNode(hasSetTextAction())
        box.performTextInput("we need ice")
        box.performImeAction()
        until { !app.inventoryBusy && app.items.any { it.name == "ice" } }
        settle()
        screen.onNodeWithContentDescription("you: we need ice").assertIsDisplayed()
        // Reading what was said before. Putting that on the list doesn't jump.
        screen.onNode(hasScrollToIndexAction()).performScrollToIndex(25)
        settle()
        val old = app.items.first { it.name == "where are you now 3?" }
        act { makeList(listOf(ChatPick("limes", listOf(old.id)))) }
        settle()
        screen.onNodeWithContentDescription("you: we need ice").assertDoesNotExist()
    }

    @Test fun everyoneIsAnElement() {
        start("u2" to "movie at 8?", "u3" to "only if there's chips", "u1" to "salsa?", "u4" to "i'll get the wine", "u2" to "i'll bring ice", "u1" to "i'll get the chicken", "u2" to "classic you")
        app.runOnUiThread { app.household.members = listOf("u1" to "avi", "u2" to "maya", "u3" to "maya", "u4" to "mark"); app.household.remember(app.household.members) }
        act { makeList(chatPicks) }
        settle()
        picture("elements")
        // Two people with the same name are two people: "My" is at the top and beside what they said.
        assertEquals(2, screen.onAllNodesWithText("My", useUnmergedTree = true).fetchSemanticsNodes().size)
        for (symbol in listOf("Ma", "My", "Mk")) assertTrue(symbol, screen.onAllNodesWithText(symbol, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        folded.performClick()
        settle()
        screen.onNodeWithContentDescription("mark is getting it", useUnmergedTree = true).assertIsDisplayed()
        picture("elements-open")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun elementsOnASmallScreenWithLargeText() {
        start("u2" to "movie at 8?", "u3" to "only if there's chips", "u4" to "i'll get the wine", "u1" to "i'll get the chicken")
        app.runOnUiThread { app.household.members = listOf("u1" to "avi", "u2" to "maya", "u3" to "maya", "u4" to "mark"); app.household.remember(app.household.members) }
        act { makeList(chatPicks) }
        settle()
        picture("elements-small")
        folded.assertIsDisplayed()
    }

    @Test fun markedWords() {
        assertEquals("nice ice\u00A0✓ cream", marked("nice ice cream", listOf("ice"), false).text)
        assertEquals("Chips\u00A0✓ and wine?\u00A0✓", marked("Chips and wine?", listOf("wine", "chips"), false).text)
        assertEquals("i'll get it", marked("i'll get it", listOf("wine"), false).text)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun aSlipOnASmallScreenWithLargeText() {
        made()
        picture("small")
        val slip = folded.fetchSemanticsNode().boundsInRoot
        assertTrue("$slip", slip.height >= 48 * 2 && slip.height < 80 * 2)
        folded.performClick()
        settle()
        screen.onNode(isToggleable() and hasText("chicken")).performScrollTo().performClick()
        until { !app.inventoryBusy && app.items.any { it.done } }
        settle()
        screen.onNodeWithText("done shopping").assertIsDisplayed()
        picture("small-open")
    }
}
