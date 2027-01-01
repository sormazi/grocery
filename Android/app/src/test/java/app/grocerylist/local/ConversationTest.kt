package app.grocerylist.local

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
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

    @Test fun yourOwnTileIsOnWhatYouGet() {
        made()
        act { claim(items.first { it.id in this.chat.made && it.name == "chicken" }, true) }
        settle()
        val mine = app.household.getter("u1")!!
        assertEquals("the same letters as at the top", app.household.symbol("u1"), mine.symbol)
        assertEquals("Av", mine.symbol)
        assertEquals("you're getting it", mine.isGetting)
        picture("mine")
        folded.performClick()
        settle()
        screen.onNodeWithContentDescription("you're getting it", useUnmergedTree = true).assertIsDisplayed()
        picture("mine-open")
    }

    @Test fun theConversationAndThePaper() {
        made()
        picture("folded")
        for (label in listOf("chat", "to buy", "stores", "home")) screen.onNodeWithText(label).assertDoesNotExist()
        screen.onNodeWithText("message").assertIsDisplayed()
        fun top(text: String) = screen.onNodeWithContentDescription(text, substring = true).fetchSemanticsNode().boundsInRoot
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
        screen.onNodeWithContentDescription("send").performClick()
        until { !app.inventoryBusy && app.items.any { it.name == "ice" } }
        settle()
        screen.onNodeWithContentDescription("you: we need ice", substring = true).assertIsDisplayed()
        folded.assertContentDescriptionContains("4 to get", substring = true)
    }

    @Test fun paperDescriptionKeepsCountAfterSomethingLands() {
        made()
        val box = screen.onNode(hasSetTextAction())
        box.performTextInput("we need ice")
        screen.onNodeWithContentDescription("send").performClick()
        until { !app.inventoryBusy && app.items.any { it.name == "ice" } }
        settle()
        // Button still names the shopping list and remaining count even after the polite announcement fires.
        folded.assertContentDescriptionEquals("shopping list, 4 to get, open")
        screen.onNodeWithContentDescription("ice added").assertExists()
    }

    @Test fun oneThingIsEnoughForThePaper() {
        start("u2" to "where are you?", "u1" to "on my way", "u2" to "lol", "u2" to "chips")
        settle()
        // One tap puts it there, and the button says what it is about.
        screen.onNodeWithText("> to buy: chips").assertIsDisplayed()
        screen.onNodeWithText("add").performClick()
        until { !app.inventoryBusy && app.chat.exists }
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
        screen.onNodeWithContentDescription("maya: only if there's chips", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        screen.onNodeWithText("save").assertDoesNotExist()
        screen.onNodeWithText("put on the list: chips").performClick()
        until { !app.inventoryBusy && app.items.any { it.name == "chips" } }
        settle()
        screen.onNodeWithContentDescription("maya: only if there's chips", substring = true)
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "chips on the list"))
        folded.assertContentDescriptionContains("4 to get", substring = true)
    }

    @Test fun whatAMessageIsCalledOnTheList() {
        assertEquals(listOf("rice"), namedIn("do we need rice?"))
        assertEquals(listOf("cheese"), namedIn("cheese?"))
        assertEquals(listOf("chips"), namedIn("only if there's chips"))
        assertEquals(listOf("chicken"), namedIn("chicken is needed"))
        assertEquals(listOf("zorbo flakes"), namedIn("zorbo flakes"))
        assertEquals(listOf("birthday candles for mum"), namedIn("birthday candles for mum"))
        assertEquals(listOf("hot dogs"), namedIn("hot dogs"))
        assertEquals(listOf("milk", "eggs"), namedIn("get milk and eggs on the way"))
        for (name in listOf("zorblax", "rice", "zorbo flakes")) assertEquals(listOf(name), namedIn("we need $name"))
        for (name in listOf("first aid kit", "cooking oil")) assertEquals(listOf(name), namedIn(name))
        // Only talk, so the window has nothing to put on the list.
        for (text in listOf("Leaving in 10 mins, see you soon!", "leaving in 10 mins", "where are you?", "on my way", "movie at 8?", "meeting moved to 3pm", "flight lands at 9:40",
            "omw, be there in 5", "traffic is terrible, running late", "sounds good", "it's mir-ium", "no it's perfect", "did you feed the dog?", "see you at the bar", "dog is sick", "remind me later", "we need help", "don't get lost", "want to come over", "bring a friend")) {
            assertEquals(text, emptyList<String>(), namedIn(text))
        }
    }

    @Test fun aMessageThatIsOnlyTalkOffersNothing() {
        start("u2" to "movie at 8?", "u1" to "who's in?", "u2" to "leaving in 10 mins, see you soon!", "u2" to "only if there's chips")
        val window = { text: String -> screen.onNode(hasContentDescription("maya: $text", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).performSemanticsAction(SemanticsActions.OnClick); settle() }
        window("leaving in 10 mins, see you soon!")
        screen.onNodeWithText("reply").assertIsDisplayed()
        screen.onNodeWithText("put on the list", substring = true).assertDoesNotExist()
        screen.onNode(isDialog()).performTouchInput { click(androidx.compose.ui.geometry.Offset(5f, height - 5f)) }
        settle()
        window("only if there's chips")
        screen.onNodeWithText("put on the list: chips").assertIsDisplayed()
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

    /** Taps [word] where it is written in a message, as a finger does. */
    private fun tap(message: String, word: String) {
        val node = screen.onNode(
            hasAnyAncestor(hasContentDescription(message, substring = true)) and
                hasText(word, substring = true) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true
        )
        val found = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(found) }
        val box = found[0].getBoundingBox(found[0].layoutInput.text.text.indexOf(word) + 1)
        node.performTouchInput { click(Offset(box.center.x, box.center.y + (height - found[0].size.height) / 2f)) }
        screen.waitForIdle()
        until { !app.inventoryBusy }
        settle()
    }
    private val onPaper get() = app.items.filter { it.id in app.chat.made }.map { it.name }

    @Test fun whatIsAgreedLandsByItself() {
        start("u2" to "movie at 8?", "u1" to "who's coming tonight?", "u2" to "me too", "u2" to "wine?")
        assertTrue("nobody made a list", !app.chat.exists)
        val box = screen.onNode(hasSetTextAction())
        fun send(text: String) {
            box.performTextInput(text)
            val button = screen.onAllNodesWithContentDescription("send")
            if (button.fetchSemanticsNodes().isNotEmpty()) button[0].performClick() else box.performImeAction()
            until { !app.inventoryBusy && app.items.any { it.name == text } }
            settle()
        }
        send("good idea")
        assertEquals(listOf("wine"), onPaper)
        folded.assertContentDescriptionContains("1 to get", substring = true)
        // Talk puts nothing on it, and neither does a question of your own.
        send("im going to build better chat than zuck")
        send("ice?")
        assertEquals(listOf("wine"), onPaper)
        // One undo takes back what was said and what it put there.
        send("ill bring chips")
        assertEquals(setOf("wine", "chips"), onPaper.toSet())
        act { undo() }
        settle()
        assertEquals(listOf("wine"), onPaper)
        assertFalse(app.items.any { it.name == "ill bring chips" })
    }

    @Test fun aTapOnAWordPutsItOnAndTakesItOff() {
        start("u2" to "movie at 8?", "u1" to "who's in?", "u2" to "we had red wine and zorblax last time")
        val line = "maya: we had red wine and zorblax last time"
        tap(line, "wine")
        assertEquals(listOf("red wine"), onPaper)
        // It may be no product at all, so the message asks first.
        tap(line, "zorblax")
        assertEquals(listOf("red wine"), onPaper)
        screen.onNodeWithText("put on the list: zorblax").performClick()
        until { !app.inventoryBusy && onPaper.size == 2 }
        settle()
        assertEquals(setOf("red wine", "zorblax"), onPaper.toSet())
        picture("tapped")
        // On, off and on again: a list takes each id only once.
        repeat(2) {
            tap(line, "red")
            assertEquals(listOf("zorblax"), onPaper)
            tap(line, "wine")
            assertEquals(setOf("red wine", "zorblax"), onPaper.toSet())
        }
        tap(line, "red")
        screen.onNodeWithContentDescription(line, substring = true).assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "zorblax on the list"))
        act { undo() }
        settle()
        assertEquals(setOf("red wine", "zorblax"), onPaper.toSet())
        // The message is still there, and another word opens it.
        screen.onAllNodesWithText("message").assertCountEquals(1)
        assertEquals(setOf("red wine", "zorblax"), Memory(app, shared).use { it.readableDatabase.listItems() }.map { it.name }.filter { it.length < 12 && "?" !in it }.toSet())
        tap(line, "last")
        screen.onNodeWithText("delete").assertIsDisplayed()
    }

    @Test fun aRenamedThingIsNotPutOnTwice() {
        start("u2" to "movie at 8?", "u1" to "who's in?", "u2" to "we should have chips there")
        val line = "maya: we should have chips there"
        tap(line, "chips")
        act { edit(items.first { it.name == "chips" }, "tortilla chips") }
        settle()
        val node = app.items.first { it.name == "we should have chips there" }.id
        act { putOn("chips", node) }
        assertEquals(listOf("tortilla chips"), onPaper)
        assertEquals("tortilla chips is already on the list.", app.status)
    }

    @Test fun whatAWordIsAbout() {
        fun at(text: String, word: String) = wordAt(marked(text, emptyList(), false), text.indexOf(word))
        assertEquals(Word("red wine", false), at("bring red wine, and ice", "red"))
        assertEquals(Word("ice", false), at("bring red wine, and ice", "ice"))
        assertEquals(Word("zorblax", false, known = false), at("zorblax or whatever", "zorblax"))
        for (word in listOf("how", "about", "where", "see", "time", "message", "like")) assertNull(word, at("how about where you can see the time of each message like on whatsapp", word))
        // Nothing goes on by itself for a word that is not a product we know.
        for (text in listOf("the car broke down", "sam says it starts at 8", "grandma called", "way behind")) for (word in text.split(" ")) assertFalse(word, at(text, word)?.known ?: false)
        assertNull(at("see you at 8", "8"))
        assertNull(at("movie, wine", ","))
        assertNull(at("", "x"))
        val on = marked("salsa? sure", listOf("salsa"), false)
        assertEquals(Word("salsa", true), wordAt(on, 2))
        assertEquals("the tick too", Word("salsa", true), wordAt(on, on.text.indexOf('✓')))
        assertNull(wordAt(on, on.text.indexOf("sure")))
        // Bought: it left the list.
        assertFalse(wordAt(marked("salsa? sure", listOf("salsa"), true), 2)?.on ?: false)
    }

    @Test fun aMessageWithACommaIsOneMessage() {
        start("u2" to "movie at 8?", "u1" to "who's in?", "u2" to "me too", "u1" to "sounds good")
        val box = screen.onNode(hasSetTextAction())
        for (text in listOf("OK, see you at 8", "chips, salsa, ice")) {
            box.performTextInput(text)
            screen.onNodeWithContentDescription("send").performClick()
            until { !app.inventoryBusy && app.items.any { it.name == text.lowercase() } }
        }
        settle()
        screen.onNodeWithContentDescription("you: OK, see you at 8", substring = true).assertIsDisplayed()
        // What it asks for is still three things.
        assertEquals(setOf("chips", "salsa", "ice"), onPaper.toSet())
        assertEquals(6 + 3, app.items.size)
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
        screen.onNodeWithContentDescription("send").performClick()
        until { !app.inventoryBusy && app.items.any { it.name == "ice" } }
        settle()
        screen.onNodeWithContentDescription("you: we need ice", substring = true).assertIsDisplayed()
        // Reading what was said before. Putting that on the list doesn't jump.
        screen.onNode(hasScrollToIndexAction()).performScrollToIndex(25)
        settle()
        val old = app.items.first { it.name == "where are you now 3?" }
        act { makeList(listOf(ChatPick("limes", listOf(old.id)))) }
        settle()
        screen.onNodeWithContentDescription("you: we need ice", substring = true).assertDoesNotExist()
    }

    @Test fun everyoneIsAnElement() {
        start("u2" to "movie at 8?", "u3" to "only if there's chips", "u1" to "salsa?", "u4" to "i'll get the wine", "u2" to "i'll bring ice", "u1" to "i'll get the chicken", "u2" to "classic you")
        app.runOnUiThread { app.household.members = listOf("u1" to "avi", "u2" to "maya", "u3" to "maya", "u4" to "mark"); app.household.remember(app.household.members) }
        act { makeList(chatPicks) }
        settle()
        picture("elements")
        // Two people with the same name are two people: "My" is beside what one of them said, and "Ma" is the other.
        assertEquals(1, screen.onAllNodesWithText("My", useUnmergedTree = true).fetchSemanticsNodes().size)
        screen.onNodeWithText("+2", useUnmergedTree = true).assertIsDisplayed()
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

    @Test fun aTapOnTheTilesSaysWhoTheyAre() {
        evening()
        app.runOnUiThread { app.household.members = listOf("u1" to "avi", "u2" to "maya", "u3" to "alexandra") }
        settle()
        screen.onNodeWithContentDescription("with maya, alexandra", substring = true).assertIsDisplayed().performClick()
        settle()
        screen.onNodeWithText("alexandra").assertIsDisplayed()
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

    @Test fun editPreservesDraftOnCancelSaveAndRemoteDelete() {
        made()
        val box = screen.onNode(hasSetTextAction())
        box.performTextInput("half typed")
        settle()

        fun openEdit(text: String) {
            screen.onNodeWithContentDescription(text, substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
            settle()
            screen.onNodeWithText("edit").performClick()
            settle()
        }

        // Point 7: save without changing closes editing and restores the draft
        openEdit("you: chicken is needed")
        screen.onNodeWithText("editing message").assertIsDisplayed()
        screen.onNodeWithContentDescription("save edit").performClick()
        settle()
        screen.onNodeWithText("editing message").assertDoesNotExist()
        box.assertTextEquals("half typed")

        // Point 5 (cancel): restores the draft
        openEdit("you: chicken is needed")
        screen.onNodeWithContentDescription("cancel edit").performClick()
        settle()
        screen.onNodeWithText("editing message").assertDoesNotExist()
        box.assertTextEquals("half typed")

        // Point 5 (save): saves the edit and restores the draft
        openEdit("you: chicken is needed")
        box.performTextClearance()
        box.performTextInput("chicken is definitely needed")
        screen.onNodeWithContentDescription("save edit").performClick()
        until { !app.inventoryBusy && app.talk.messages.any { it.text == "chicken is definitely needed" } }
        settle()
        screen.onNodeWithText("editing message").assertDoesNotExist()
        box.assertTextEquals("half typed")

        // Point 6: if the message is deleted while editing, editing closes and restores the draft
        openEdit("you: chicken is definitely needed")
        val target = app.talk.messages.first { it.text == "chicken is definitely needed" }
        act { talk.delete(target) }
        settle()
        screen.onNodeWithText("editing message").assertDoesNotExist()
        box.assertTextEquals("half typed")
    }

    private val chatLines get() = Memory(Fixture.context, shared).use { it.writableDatabase.conversation("u1").map(ChatMessage::text) }
    private fun hears(vararg clear: String, unsure: List<String> = emptyList()) { act { heard(Inference(clear.toList(), unsure)) }; settle() }
    private val audio get() = screen.onAllNodesWithText("audio goes to google gemini", substring = true, useUnmergedTree = true)

    @Test fun whatIsSpokenGoesOnThePaperAndNotInTheChat() {
        made()
        val said = chatLines
        val before = onPaper
        hears("milk", "eggs")
        assertEquals(before.toSet() + setOf("milk", "eggs"), onPaper.toSet())
        assertEquals("nothing was said", said, chatLines)
        // The paper tells screen readers that it added the item; otherwise the spoken item appears nowhere.
        screen.onNode(hasContentDescription("milk", substring = true) and !hasContentDescription("milk added")).assertDoesNotExist()
        screen.onNodeWithContentDescription("milk added").assertExists()
        // The other phones read the same from what is sent.
        Memory(Fixture.context, shared).use { assertTrue(it.readableDatabase.chatList().made.keys.containsAll(app.items.filter { row -> row.name in setOf("milk", "eggs") }.map(Item::id))) }
        act { undo() }
        assertEquals("one undo for what was said at once", before.toSet(), onPaper.toSet())
        assertEquals(said, chatLines)
    }

    @Test fun aRepeatChangesTheAmountAndAMessageIsNoRepeat() {
        made()
        act { add("ice?") }
        hears("milk", "ice?")
        assertTrue("$onPaper", "ice?" in onPaper)
        hears("2 milk")
        assertEquals(listOf("2 milk"), onPaper.filter { "milk" in it })
        act { heard(Inference(listOf("milk"), emptyList())) } // it goes away by itself
        assertEquals(listOf("2 milk"), onPaper.filter { "milk" in it })
        assertEquals("2 milk is already on the list.", app.status)
    }

    @Test fun aSpokenThingPutBackStaysOnThePaper() {
        made()
        val said = chatLines
        hears("milk")
        act { delete(items.first { it.name == "milk" }) }
        assertFalse("milk" in onPaper)
        act { undo() }
        assertTrue("milk" in onPaper)
        assertEquals(said, chatLines)
    }

    @Test fun thePhonesOwnDictationGoesOnThePaperToo() {
        made()
        val said = chatLines
        act { add("milk next eggs", spoken = true) }
        assertTrue("$onPaper", onPaper.containsAll(listOf("milk", "eggs")))
        assertEquals(said, chatLines)
    }

    @Test fun speakingToTheOpenPaper() {
        made()
        folded.performClick()
        settle()
        val mic = screen.onAllNodesWithContentDescription("Dictate items")
        mic.onLast().assertIsDisplayed()
        picture("mic")
        val voice = Voice()
        app.runOnUiThread { app.currentVoice = voice }
        settle()
        audio.onLast().assertIsDisplayed()
        picture("mic-listening")
        screen.onAllNodesWithContentDescription("Stop recording").onLast().performClick()
        settle()
        assertTrue("done speaking, so it is sent", voice.stopped && !voice.cancelled)
        screen.onAllNodesWithContentDescription("Adding what you said").onLast().assertIsNotEnabled()
        // Folded up while it is being read: it still lands.
        screen.onNodeWithText("fold up").performClick()
        settle()
        assertFalse(voice.cancelled)
    }

    @Test fun foldingThePaperOrLeavingStopsTheRecording() {
        made()
        for (leave in listOf<() -> Unit>({ screen.onNodeWithText("fold up").performClick() }, { app.onBackPressedDispatcher.onBackPressed() }, { controller!!.pause().stop() })) {
            folded.performClick()
            settle()
            val voice = Voice()
            app.runOnUiThread { app.currentVoice = voice }
            settle()
            assertFalse(voice.cancelled)
            app.runOnUiThread(leave)
            settle()
            assertTrue("nothing is sent", voice.cancelled && !voice.stopped)
            app.runOnUiThread { app.currentVoice = null }
            settle()
        }
        controller!!.start().resume()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun whatWasNotClearIsAskedOnThePaper() {
        made()
        folded.performClick()
        settle()
        hears(unsure = listOf("cilantro", "leeks"))
        screen.onAllNodesWithContentDescription("Add cilantro").onLast().assertIsDisplayed()
        app.runOnUiThread { app.currentVoice = Voice() }
        settle()
        audio.onLast().assertIsDisplayed()
        picture("mic-small")
        app.runOnUiThread { app.currentVoice = null }
        screen.onAllNodesWithContentDescription("Add cilantro").onLast().performClick()
        until { !app.inventoryBusy && "cilantro" in onPaper }
        screen.onAllNodesWithContentDescription("Dismiss leeks").onLast().performClick()
        settle()
        assertTrue(app.review.isEmpty() && "leeks" !in onPaper && "cilantro" !in chatLines)
    }

    @Test fun replyFromMenuAndSwipeWorkOnOwnShortAndOtherMessages() {
        made()
        // No mic button in conversation MessageBox (Item 6)
        screen.onNodeWithText("mic").assertDoesNotExist()

        // Send a short own message "ok"
        val box = screen.onNode(hasSetTextAction())
        box.performTextInput("ok")
        screen.onNodeWithContentDescription("send").performClick()
        until { !app.inventoryBusy && app.talk.messages.any { it.text == "ok" } }
        settle()

        // Swipe right in the EMPTY LEFT SPACE of the "ok" row (far left of the right-aligned short bubble)
        val okNode = screen.onNodeWithContentDescription("you: ok", substring = true).fetchSemanticsNode()
        val rowY = okNode.boundsInRoot.center.y
        assertTrue("ok bubble should sit on the right half", okNode.boundsInRoot.left > 200f)
        screen.onRoot().performTouchInput {
            down(Offset(40f, rowY))
            moveBy(Offset(200f, 0f))
            up()
        }
        settle()
        screen.onNodeWithText("replying to you").assertIsDisplayed()
        box.performTextInput("followup")
        screen.onNodeWithContentDescription("send").performClick()
        until { !app.inventoryBusy && app.talk.messages.any { it.text == "followup" } }
        settle()
        val okId = app.talk.messages.first { it.text == "ok" }.id
        assertEquals(okId, app.talk.messages.first { it.text == "followup" }.re)

        // Menu > reply on Maya's message
        screen.onNodeWithContentDescription("maya: classic you", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        screen.onNodeWithText("reply").performClick()
        settle()
        screen.onNodeWithText("replying to maya").assertIsDisplayed()
        box.performTextInput("got it")
        screen.onNodeWithContentDescription("send").performClick()
        until { !app.inventoryBusy && app.talk.messages.any { it.text == "got it" } }
        settle()
        val mayaId = app.talk.messages.first { it.text == "classic you" }.id
        assertEquals(mayaId, app.talk.messages.first { it.text == "got it" }.re)

        // Swipe right on Maya's message too
        val mayaNode = screen.onNode(
            hasContentDescription("maya: classic you", substring = true) and
                !hasContentDescription("replying to", substring = true)
        ).fetchSemanticsNode()
        screen.onRoot().performTouchInput {
            down(Offset(mayaNode.boundsInRoot.left + 20f, mayaNode.boundsInRoot.center.y))
            moveBy(Offset(200f, 0f))
            up()
        }
        settle()
        screen.onNodeWithText("replying to maya").assertIsDisplayed()
    }

    @Test fun replyAndEditSurviveRotation() {
        made()
        val box = screen.onNode(hasSetTextAction())

        // Reply survives rotation
        screen.onNodeWithContentDescription("maya: classic you", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        screen.onNodeWithText("reply").performClick()
        settle()
        box.performTextInput("draft reply")
        settle()
        controller!!.recreate()
        until { !app.inventoryBusy && app.talk.messages.isNotEmpty() }
        settle()
        screen.onNodeWithText("replying to maya").assertExists()
        screen.onNode(hasSetTextAction()).assertTextEquals("draft reply")
        screen.onNodeWithContentDescription("cancel reply").performClick()
        settle()

        // Edit survives rotation
        screen.onNodeWithContentDescription("you: chicken is needed", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        screen.onNodeWithText("edit").performClick()
        settle()
        screen.onNode(hasSetTextAction()).performTextClearance()
        screen.onNode(hasSetTextAction()).performTextInput("roasted chicken")
        settle()
        controller!!.recreate()
        until { !app.inventoryBusy && app.talk.messages.isNotEmpty() }
        settle()
        screen.onNodeWithText("editing message").assertExists()
        screen.onNode(hasSetTextAction()).assertTextEquals("roasted chicken")
    }
}
