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
class ChatTogetherUiTest {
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

    private val chatLines get() = Memory(Fixture.context, shared).use { it.writableDatabase.conversation("u1") }
    private val box get() = screen.onNode(hasSetTextAction())
    private fun menu(text: String) {
        screen.onNode(hasContentDescription(text, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
    }
    private fun rotate() {
        controller!!.recreate()
        until { !app.inventoryBusy && app.talk.messages.isNotEmpty() }
        settle()
    }
    private fun msg(text: String) = app.talk.messages.single { it.text == text }

    @Test fun replyEditDeleteAndReactWithThePhoneTurnedBetween() {
        made()
        menu("maya: classic you")
        rotate()
        // The menu may close on rotation; reopen it if it did.
        if (screen.onAllNodesWithText("reply").fetchSemanticsNodes().isEmpty()) menu("maya: classic you")
        screen.onNodeWithText("reply").performClick(); settle()
        box.performTextInput("yes indeed"); settle()
        rotate()
        screen.onNodeWithContentDescription("send").performClick()
        until { !app.inventoryBusy && app.talk.messages.any { it.text == "yes indeed" } }
        settle()
        assertEquals(msg("classic you").id, msg("yes indeed").re)

        menu("you: yes indeed")
        screen.onNodeWithText("edit").performClick(); settle()
        box.performTextClearance(); box.performTextInput("yes, indeed"); settle()
        rotate()
        screen.onNodeWithContentDescription("save edit").performClick()
        until { !app.inventoryBusy && app.talk.messages.any { it.text == "yes, indeed" } }
        settle()
        assertTrue(msg("yes, indeed").edited)
        assertEquals(msg("classic you").id, msg("yes, indeed").re)

        menu("maya: whatever you")
        screen.onNodeWithContentDescription("react with 👍").performClick(); settle()
        rotate()
        assertEquals(mapOf("u1" to "👍"), msg("whatever you'd like").reactions)
        screen.onNodeWithContentDescription("👍, your reaction, tap to remove").assertExists()

        menu("you: yes, indeed")
        screen.onNodeWithText("delete").performClick()
        until { !app.inventoryBusy }
        screen.waitForIdle()
        controller!!.recreate()
        until { !app.inventoryBusy && app.talk.messages.isNotEmpty() }
        screen.waitForIdle()
        println("A5-UI after delete rotation deleted=" + (app.talk.deleted?.text) + " messages=" + app.talk.messages.map { it.text }.joinToString(" | "))
        assertEquals("yes, indeed", app.talk.deleted?.text)
        screen.onNodeWithText("message deleted").assertExists()
        screen.onNodeWithText("undo").assertExists().performClick()
        until { !app.inventoryBusy && app.talk.messages.any { it.text == "yes, indeed" } }
        screen.onNodeWithText("message deleted").assertDoesNotExist()
        act { talk.delete(msg("yes, indeed")) }
        settle()
        assertTrue(app.talk.messages.none { it.text == "yes, indeed" || it.text == "yes indeed" })
        val saved = chatLines
        assertEquals(saved.map { it.id }, app.talk.messages.map { it.id })
        assertEquals(saved.size, saved.map { it.id }.toSet().size)
    }

    @Test fun speakingOnThePaperKeepsAHalfWrittenReply() {
        made()
        menu("maya: classic you")
        screen.onNodeWithText("reply").performClick(); settle()
        box.performTextInput("half written"); settle()
        folded.performClick(); settle()
        act { heard(Inference(listOf("milk", "eggs"), emptyList())) }; settle()
        screen.onNodeWithText("fold up").performClick(); settle()
        box.assertTextEquals("half written")
        screen.onNodeWithText("replying to maya").assertExists()
        act { add("bread next butter", spoken = true) }; settle()
        box.assertTextEquals("half written")
        rotate()
        box.assertTextEquals("half written")
        screen.onNodeWithContentDescription("send").performClick()
        until { !app.inventoryBusy && app.talk.messages.any { it.text == "half written" } }
        settle()
        assertEquals(msg("classic you").id, msg("half written").re)
        val names = shopping
        listOf("milk", "eggs", "bread", "butter").forEach { n -> assertEquals(n + " in " + names, 1, names.count { it == n }) }
        assertTrue(app.talk.messages.none { it.text in setOf("milk", "eggs", "bread", "butter") })
    }

    @Test fun editingThenSwipingToReplyRestoresTheDraftAfterRotation() {
        made()
        box.performTextInput("original draft"); settle()
        menu("you: chicken is needed")
        screen.onNodeWithText("edit").performClick(); settle()
        box.performTextClearance(); box.performTextInput("changed chicken"); settle()
        rotate()
        act { talk.delete(msg("chicken is needed")) }; settle()
        box.assertTextEquals("original draft")
        screen.onNodeWithText("editing message").assertDoesNotExist()
        rotate()
        box.assertTextEquals("original draft")
    }
}
