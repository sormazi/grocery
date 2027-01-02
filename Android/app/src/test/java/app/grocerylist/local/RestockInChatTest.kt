package app.grocerylist.local

import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The restock card in a shared list that people talk in. Coffee and olive oil are both due. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class RestockInChatTest {
    @get:Rule val screen = createEmptyComposeRule()
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val context get() = Fixture.context
    private val shared = "shared-u1-l1.db"

    @Before fun on() {
        // The factory keeps the first Application of the process, which belongs to another test.
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }.apply { isAccessible = true }.set(null, null)
        conversations = true
    }
    @After fun clean() {
        close()
        conversations = BuildConfig.CONVERSATION
        context.getSharedPreferences("house", 0).edit().clear().commit()
        Fixture.reset()
    }

    private fun close() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }
    /** Long enough to have read the card. */
    private fun settle() {
        screen.mainClock.advanceTimeBy(2_000)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        screen.waitForIdle()
        Memory.queue.submit {}.get()
    }

    private fun seed() {
        val now = System.currentTimeMillis()
        var seq = 0
        fun row(by: String, op: JSONObject) = JSONObject().put("seq", ++seq).put("actor", by).put("payload", op)
        val due = listOf("coffee", "olive oil")
        val bought = listOperation(emptyList())
            .put("stock", JSONArray(due.mapIndexed { i, name -> Stock("s$i", name, "kitchen", "have").json() }))
            .put("sales", JSONArray(due.indices.flatMap { i -> listOf(61, 49, 37, 25, 13).map { days ->
                JSONObject().put("row", "r$i-$days").put("stock", "s$i").put("trip", "t$i-$days").put("time", now - days * 86_400_000L)
            } }))
        val talk = listOf("u2" to "movie at 8?", "u1" to "sounds good", "u2" to "lol", "u1" to "on my way")
        Memory(context, shared).use { memory ->
            memory.writableDatabase.receive(JSONArray().put(row("u1", bought))
                .apply { talk.forEachIndexed { i, (by, text) -> put(row(by, saying("m$i", text)!!)) } })
        }
        context.getSharedPreferences("house", 0).edit().putString("uid", "u1").putString("names", """{"u1":"avery","u2":"maya"}""")
            .putString("house", "l1").putString("file", shared)
            .putString("lists", """[{"id":"l1","name":"movie night","temporary":false,"owner":"u1"}]""").commit()
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
    }
    private fun open() {
        controller = Robolectric.buildActivity(GroceryActivity::class.java)
        controller!!.setup()
        ready()
    }
    private fun start() { seed(); open() }
    private fun ready() { until { !app.inventoryBusy && app.talk.messages.isNotEmpty() }; settle() }
    private fun turn() { controller!!.configurationChange(); ready() }
    private fun restart() { close(); open() }

    private val card get() = screen.onNodeWithContentDescription("restock card", substring = true)
    private val offered get() = app.suggestions.map { it.name }
    private val both = listOf("coffee", "olive oil")

    // Turning must not use up a suggestion

    @Test fun whatWasReadButNotAnsweredIsStillOffered() {
        start()
        assertEquals(both, offered)
        card.performClick()
        settle()
        screen.onNodeWithText("usually every 12 days. it has been 13.").assertExists()
        repeat(2) { turn(); assertEquals("turned", both, offered) }
        card.assertContentDescriptionContains("coffee and olive oil", substring = true)
        restart()
        assertEquals("app restarted", both, offered)
    }

    @Test fun aFoldedCardSurvivesTurningAndIsLetGoAtTheNextStart() {
        start()
        card.performClick()
        settle()
        card.performClick()
        settle()
        turn()
        assertEquals("the same visit", both, offered)
        restart()
        assertEquals("let go for a day", listOf("olive oil"), offered)
    }

    private fun secondList() {
        val second = "shared-u1-l2.db"
        context.getDatabasePath(shared).copyTo(context.getDatabasePath(second), overwrite = true)
        val prefs = context.getSharedPreferences("house", 0)
        val lists = org.json.JSONArray(prefs.getString("lists", "[]"))
            .put(org.json.JSONObject().put("id", "l2").put("name", "picnic").put("temporary", false).put("owner", "u1"))
        prefs.edit().putString("lists", lists.toString()).commit()
    }

    private fun chooseList(id: String, file: String) {
        app.runOnUiThread { app.household.selectList(id) }
        until { app.listFile == file && !app.inventoryBusy && app.talk.messages.isNotEmpty() }
        settle()
    }

    @Test fun switchingListsStartsANewVisitTurningDoesNot() {
        seed()
        secondList()
        open()
        card.performClick()
        settle()
        card.performClick()
        settle()
        turn()
        assertEquals("turning keeps the same visit", both, offered)
        chooseList("l2", "shared-u1-l2.db")
        assertEquals("a new list starts a new visit", both, offered)
        chooseList("l1", shared)
        assertEquals("the folded suggestion stays away on returning", listOf("olive oil"), offered)
    }

    @Test fun rowsOfOlderVersionsAreStillRead() {
        seed()
        val now = System.currentTimeMillis()
        Memory(context, shared).use { memory ->
            memory.writableDatabase.recordChanges(listOf(Change(Item("coffee"), "shown", "suggestion")), now - 3_600_000)
            memory.writableDatabase.recordChanges(listOf(Change(Item("olive oil"), "shown", "suggestion")), now - 90_000_000)
        }
        open()
        assertEquals(listOf("olive oil"), offered)
    }

    // The message box and the card's two buttons stay on screen

    private val box get() = screen.onNode(hasSetTextAction())
    private fun place(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().let {
        Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
    }
    private fun allOnScreen(where: String) {
        val whole = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val buttons = listOf("add to list", "still have it").map { place(screen.onNodeWithText(it).assertIsDisplayed()) }
        val message = place(box.assertIsDisplayed())
        (buttons + message).forEach { assertTrue("$where: $it is outside $whole", it.top >= whole.top && it.bottom <= whole.bottom && it.left >= whole.left && it.right <= whole.right) }
        buttons.forEach {
            assertTrue("$where: too low to tap", it.height >= 48 * app.resources.displayMetrics.density - 1)
            assertTrue("$where: under the message box", it.bottom <= message.top)
        }
    }
    private fun roomForAll() {
        start()
        app.runOnUiThread { app.household.offline = false }
        settle()
        card.performClick()
        settle()
        allOnScreen("nothing else")
        app.runOnUiThread { app.household.offline = true }
        settle()
        allOnScreen("offline")
        screen.onNodeWithText("add to list").performClick()
        until { !app.inventoryBusy && app.items.any { it.name == "coffee" } }
        settle()
        assertNotNull(app.undoLabel)
        allOnScreen("offline and undo")
        turn()
        allOnScreen("turned")
    }

    // 48 dp less than the phone, for Android's own bars.
    @Test @Config(qualifiers = "w320dp-h592dp-xhdpi", fontScale = 1.5f) fun uprightWithLargeText() = roomForAll()
    @Test @Config(qualifiers = "w640dp-h272dp-land-xhdpi", fontScale = 1.5f) fun sidewaysWithLargeText() = roomForAll()
    @Test @Config(qualifiers = "w320dp-h592dp-xhdpi") fun upright() = roomForAll()
    @Test @Config(qualifiers = "w843dp-h363dp-land-xhdpi") fun sideways() = roomForAll()

    @Test @Config(qualifiers = "w640dp-h272dp-land-xhdpi", fontScale = 1.5f) fun theListsNameComesBackWhenTheCardIsFolded() {
        start()
        val name = screen.onNode(hasContentDescription("change or edit lists", substring = true))
        name.assertIsDisplayed()
        card.performClick()
        settle()
        card.performClick()
        settle()
        name.assertIsDisplayed()
        box.assertIsDisplayed()
    }

    // Say it once

    @Test fun whatWasAddedIsSaidOnceWithItsUndo() {
        start()
        card.performClick()
        settle()
        screen.onNodeWithText("add to list").performClick()
        until { !app.inventoryBusy && app.status.isNotEmpty() }
        screen.waitForIdle()
        screen.onAllNodesWithText("coffee is on the list.").assertCountEquals(1)
        screen.onNodeWithText("undo").assertIsDisplayed()
    }

    // Both products can be read on the folded card

    private fun folded(vararg names: String): androidx.compose.ui.text.TextLayoutResult {
        start()
        app.runOnUiThread {
            app.setContent {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(130.dp)) { Summary(names.map { LowItem(it, "") }) }
            }
        }
        screen.waitForIdle()
        val found = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        screen.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(found) }
        return found.single()
    }

    @Test @Config(qualifiers = "w320dp-h592dp-xhdpi", fontScale = 1.5f) fun twoNamesGoOverTwoLines() {
        val text = folded("coffee", "olive oil")
        assertEquals("coffee and olive oil", text.layoutInput.text.text)
        assertEquals(2, text.lineCount)
        assertFalse(text.hasVisualOverflow)
    }

    @Test @Config(qualifiers = "w320dp-h592dp-xhdpi", fontScale = 1.5f) fun longNamesSayHowManyMore() {
        val text = folded("coffee", "extra virgin olive oil in the big tin")
        assertEquals("coffee + 1 more", text.layoutInput.text.text)
        assertFalse(text.hasVisualOverflow)
    }
}
