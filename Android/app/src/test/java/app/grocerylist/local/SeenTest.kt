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
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The one "seen" on a shared list, and what this phone tells the others. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SeenTest {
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

    private val old = Item("shampoo")
    private val new = Item("toothpaste")
    private val theirs = Item("paper cups")
    private val asked = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Boolean?>>()
    @Volatile private var maya = 1L
    @Volatile private var sam: Long? = 3L
    @Volatile private var sharing = true

    /** Answers like supabase/seen/schema.sql. */
    private fun answer(upto: Long, share: Boolean?): JSONObject {
        asked += upto to share
        share?.let { sharing = it }
        if (!sharing) return JSONObject().put("sharing", false)
        fun other(id: String, seq: Long?) = JSONObject().put("id", id).put("seq", seq ?: 0).put("sharing", seq != null)
        return JSONObject().put("sharing", true).put("others", JSONArray().put(other("u2", maya)).put(other("u3", sam)))
    }
    private fun start(ask: (Long, Boolean?) -> JSONObject = ::answer) {
        val changes = JSONArray().put(row(1, "u1", add(old))).put(row(2, "u1", add(new))).put(row(3, "u2", add(theirs)))
        Memory(Fixture.context, shared).use { it.writableDatabase.receive(changes) }
        Fixture.context.getSharedPreferences("house", 0).edit().putString("uid", "u1").putString("house", "l1").putString("file", shared)
            .putString("names", """{"u1":"avi","u2":"maya","u3":"sam"}""").putString("lists", """[{"id":"l1","name":"doc night","temporary":false,"owner":"u1"}]""").commit()
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java)
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller!!.create()
        app.household.askSeen = { _, upto, share -> ask(upto, share) }
        controller!!.start().postCreate(null).resume().visible()
        until { !app.inventoryBusy && app.latest == 3L }
    }
    /** Lets the short wait before asking pass. */
    private fun ask(done: () -> Boolean) = until {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        Household.network.submit {}.get()
        done()
    }
    private fun marks() = screen.onAllNodesWithContentDescription("seen by everyone", useUnmergedTree = true)

    @Test fun oneItemSaysSeenAndItMovesOn() {
        start()
        ask { app.household.seen != null }
        assertEquals("it says what was on screen", 3L, asked.last().first)
        assertEquals(old.id, seenItem(app.items, app.authors, "u1", app.household.seen))
        marks().assertCountEquals(1)
        maya = 3
        controller!!.pause().resume()
        app.runOnUiThread { app.household.shareSeen(true) }
        ask { app.household.seen?.byAll == 3L }
        assertEquals("only the newest", new.id, seenItem(app.items, app.authors, "u1", app.household.seen))
        until { marks().fetchSemanticsNodes().size == 1 }
    }

    @Test fun switchedOffNothingIsShown() {
        start()
        ask { app.household.seen != null }
        app.runOnUiThread { app.household.shareSeen(false) }
        ask { !sharing }
        assertEquals(Seen(false), app.household.seen)
        until { marks().fetchSemanticsNodes().isEmpty() }
    }

    @Test fun withoutTheServerTheListIsQuiet() {
        val tries = java.util.concurrent.atomic.AtomicInteger()
        start { _, _ -> tries.incrementAndGet(); throw AccountError("could not complete request") }
        ask { tries.get() == 1 }
        assertNull(app.household.seen)
        assertEquals("", app.household.message)
        marks().assertCountEquals(0)
    }

    @Test fun whoCounts() {
        val added = mapOf(old.id to Added("u1", 1), new.id to Added("u1", 2), theirs.id to Added("u2", 3))
        val items = listOf(theirs, new, old)
        fun mark(vararg others: Pair<String, Long>) = seenItem(items, added, "u1", Seen(true, mapOf(*others)))
        assertNull("one member hasn't opened it", mark("u2" to 3, "u3" to 0))
        assertEquals(old.id, mark("u2" to 1, "u3" to 3))
        assertEquals("never on someone else's item", new.id, mark("u2" to 3, "u3" to 3))
        assertNull("nobody else shares", mark())
        assertEquals(old.id, seenItem(listOf(new.copy(done = true), old), added, "u1", Seen(true, mapOf("u2" to 3))))
        assertTrue(awaitingEyes(items, added, "u1", Seen(true, mapOf("u2" to 1))))
        assertFalse(awaitingEyes(items, added, "u1", Seen(true, mapOf("u2" to 2))))
        sam = null
        assertEquals("someone who doesn't share is not waited for", mapOf("u2" to 1L), Seen.from(answer(0, null))!!.others)
        assertNull(Seen.from(JSONObject()))

        val names = mapOf("u2" to "maya", "u3" to "sam")
        val seen = Seen(true, mapOf("u2" to 2, "u3" to 0))
        assertEquals("seen by maya", seen.line(2, names))
        assertEquals("not seen yet", seen.line(3, names))
        assertEquals("seen by 1 of 2", seen.line(2, emptyMap()))
        assertEquals("seen by 4 of 5", Seen(true, (1..5).associate { "m$it" to it.toLong() }).line(2, names))
        assertNull(Seen(false).line(1, names))
    }
}
