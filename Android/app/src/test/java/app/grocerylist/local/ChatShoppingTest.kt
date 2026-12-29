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
        Fixture.context.getSharedPreferences("house", 0).edit().putString("uid", "u1").putString("house", "l1").putString("file", shared)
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
}
