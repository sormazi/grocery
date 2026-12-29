package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The shopping list inside a chat, as every member's phone reads it from the shared history. */
@RunWith(RobolectricTestRunner::class)
class ChatListTest {
    private val file = "shared-u-chat.db"
    private var seq = 0L
    @Before @After fun reset() { Fixture.reset(); Fixture.context.deleteDatabase(file) }

    private fun <T> db(block: SQLiteDatabase.() -> T): T = Memory(Fixture.context, file).use { it.writableDatabase.block() }
    private fun arrives(op: JSONObject, by: String) = db {
        receive(JSONArray().put(JSONObject().put("seq", ++seq).put("actor", by).put("payload", op)))
    }
    private fun say(by: String, text: String) = Item(text).also { arrives(listOperation(listOf(Change(it, "add", "typed"))), by) }
    private val items get() = db { listItems() }
    private val chat get() = db { chatList() }
    private val offered get() = chat.picks(items, "a").map { it.name }
    private fun make(by: String = "a") = listOperation(chat.changes(chat.picks(items, "a"), "list")).also { arrives(it, by) }
    private fun shopping() = chat.let { c -> items.filter { it.id in c.made }.map { it.name } }
    private fun row(name: String) = chat.let { c -> items.first { it.name == name && it.id in c.made } }
    private fun change(item: Item, action: String, by: String = "a") = arrives(listOperation(listOf(Change(item, action, "manual"))), by)
    private fun buy(vararg names: String): String {
        val rows = names.map { row(it).copy(done = true) }
        rows.forEach { change(it, "check") }
        val op = operation("buy").put("rows", JSONArray(rows.map { it.json() }))
        arrives(op, "a")
        return op.getString("id")
    }
    private fun plan() {
        say("a", "where are you?"); say("m", "on my way"); say("m", "lol")
        say("a", "chips?"); say("m", "chips"); say("a", "wine?")
        say("a", "ice")
    }

    @Test fun offeredOnceThereIsEnough() {
        plan()
        assertEquals("two things are not a list yet", emptyList<String>(), offered)
        say("m", "whatever you like")
        assertEquals(listOf("chips", "wine", "ice"), offered)
    }

    @Test fun aNormalListIsLeftAlone() {
        listOf("milk", "eggs", "bread", "rice", "lol").forEach { say("a", it) }
        assertEquals(emptyList<String>(), offered)
    }

    @Test fun everyoneGetsTheListAndTheChatStays() {
        plan(); say("m", "sure")
        val before = items
        make()
        assertEquals(listOf("chips", "wine", "ice"), shopping())
        assertEquals("nothing in the chat moved", before, items.filter { it.id !in chat.made })
        assertEquals("nothing left to offer", emptyList<String>(), offered)
        say("m", "salsa")
        assertEquals("one new thing is enough from now on", listOf("salsa"), offered)
        say("m", "chips!!")
        assertEquals("already on it", listOf("salsa"), offered)
    }

    @Test fun twoPhonesAtOnceMakeOneList() {
        plan(); say("m", "sure")
        val other = listOperation(chat.changes(chat.picks(items, "m"), "list"))
        make()
        arrives(other, "m")
        assertEquals(listOf("chips", "wine", "ice"), shopping())
    }

    @Test fun undoingItOffersItAgain() {
        plan(); say("m", "sure"); make()
        arrives(listOperation(items.filter { it.id in chat.made }.map { Change(it, "undo", "manual") }), "a")
        assertEquals(emptyList<String>(), shopping())
        assertEquals(listOf("chips", "wine", "ice"), offered)
        make()
        assertEquals(listOf("chips", "wine", "ice"), shopping())
    }

    @Test fun boughtShowsInTheChatAndIsNotOfferedAgain() {
        plan(); say("m", "sure"); make()
        say("m", "more chips")
        val line = items.first { it.name == "chips?" }.id
        assertFalse(chat.isBought(line, items))
        val trip = buy("chips")
        assertTrue(chat.isBought(line, items))
        assertTrue("the line is still there", items.any { it.id == line })
        assertEquals("said before it was bought", emptyList<String>(), offered)
        assertEquals(listOf("chips"), db { inventory() }.map { it.name })
        arrives(operation("undo").put("trip", trip), "a")
        assertFalse("still in the cart is not on the way home, unchecking it says so", chat.isBought(line, items.map { it.copy(done = false) }))
        assertTrue("chips" in shopping())
        buy("chips")
        say("m", "chips")
        assertEquals("asked for again", listOf("chips"), offered)
    }

    @Test fun removedStaysRemoved() {
        plan(); say("m", "sure"); make()
        val wine = row("wine")
        change(wine, "delete")
        assertEquals(emptyList<String>(), offered)
        assertFalse("not bought", chat.isBought(items.first { it.name == "wine?" }.id, items))
    }

    @Test fun olderAppsReadTheSameItems() {
        plan(); say("m", "sure")
        val op = make()
        assertEquals("a kind of change the server knows", "list", op.getString("kind"))
        assertTrue(op.getJSONArray("rows").objects().all { it.getString("action") == "add" && it.getString("name").isNotEmpty() && it.has("id") && it.has("done") })
    }
}
