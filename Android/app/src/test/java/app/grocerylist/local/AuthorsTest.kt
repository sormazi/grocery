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

/** The initial on items other members added to a shared list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class AuthorsTest {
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

    private fun add(vararg items: Item) = listOperation(items.map { Change(it, "add", "typed") })
    private fun row(seq: Int, actor: String, op: JSONObject) = JSONObject().put("seq", seq).put("actor", actor).put("payload", op)
    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    private val mine = Item("shampoo")
    private val theirs = Item("toothpaste")
    private val guests = Item("paper cups")
    private val gone = Item("sunscreen")

    private fun start(names: String? = """{"u1":"avi","u2":"maya"}""") {
        val changes = JSONArray().put(row(1, "u1", add(mine))).put(row(2, "u2", add(theirs)))
            .put(row(3, GUEST, add(guests))).put(row(4, "u9", add(gone)))
        Memory(Fixture.context, shared).use { it.writableDatabase.receive(changes) }
        Fixture.context.getSharedPreferences("house", 0).edit().putString("uid", "u1").putString("house", "l1").putString("file", shared)
            .putString("names", names).putString("lists", """[{"id":"l1","name":"doc night","temporary":false,"owner":"u1"}]""").commit()
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java)
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller!!.setup()
        until { !app.inventoryBusy && app.authors.isNotEmpty() }
    }
    private fun badge(name: String) = screen.onNodeWithContentDescription("added by $name", useUnmergedTree = true)

    @Test fun theFirstAddCountsWhateverHappensLater() {
        Memory(Fixture.context, shared).use {
            val db = it.writableDatabase
            val copied = Item("rice")
            db.receive(JSONArray().put(row(1, "u2", add(theirs)))
                .put(row(2, "u1", listOperation(listOf(Change(theirs.copy(name = "floss"), "edit", "typed"), Change(theirs.copy(done = true), "check", "typed")))))
                .put(row(3, "u1", add(theirs)))
                .put(row(4, "u3", operation("import").put("rows", JSONArray().put(copied.json())))))
            db.enqueue(add(mine))
            assertEquals(mapOf(theirs.id to Added("u2", 1), copied.id to Added("u3", 4)), db.authors())
        }
    }

    @Test fun onlyOtherPeoplesItemsHaveAnInitial() {
        start()
        badge("maya").assertIsDisplayed()
        badge("someone with the link").assertIsDisplayed()
        badge("avi").assertDoesNotExist()
        badge("someone who left").assertDoesNotExist() // Not claimed until the members are known.
        app.runOnUiThread { app.household.members = listOf("u1" to "avi", "u2" to "maya") }
        until { true }
        badge("someone who left").assertIsDisplayed()
        app.runOnUiThread { app.add("new thing") }
        until { app.items.any { it.name == "new thing" } && !app.inventoryBusy }
        assertNull(app.household.adder(app.authors[app.items.first { it.name == "new thing" }.id]?.by))
    }

    @Test fun namesStayAfterSomeoneLeaves() {
        start(null)
        badge("maya").assertDoesNotExist()
        app.runOnUiThread { app.household.remember(listOf("u2" to "maya")); app.household.members = listOf("u1" to "avi") }
        until { true }
        badge("maya").assertIsDisplayed()
        assertTrue(Fixture.context.getSharedPreferences("house", 0).getString("names", "")!!.contains("maya"))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun aLongItemKeepsItsInitialAndDeleteOnASmallScreen() {
        RuntimeEnvironment.setFontScale(1.5f)
        start()
        app.runOnUiThread { app.remote(app.items.map { if (it.id == theirs.id) it.copy(name = "the toothpaste with the really long name") else it }, app.revision) }
        until { !app.inventoryBusy }
        badge("maya").assertIsDisplayed().assertWidthIsAtLeast(androidx.compose.ui.unit.Dp(24f))
        screen.onNodeWithContentDescription("Delete the toothpaste with the really long name").assertIsDisplayed()
    }
}
