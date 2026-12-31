package app.grocerylist.local

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneOffset

/** docs/rfcs/005-messages.md. What the journals can say is in supabase/tests/journals.json. */
@RunWith(RobolectricTestRunner::class)
class MessagesTest {
    private val context get() = Fixture.context
    private val file = "shared-u1-l1.db"
    private fun <T> db(use: (android.database.sqlite.SQLiteDatabase) -> T) = Memory(context, file).use { use(it.writableDatabase) }
    private fun signIn() = context.getSharedPreferences("house", 0).edit().putString("uid", "u1")
        .putString("lists", """[{"id":"l1","name":"home","temporary":false,"owner":"u1"}]""").commit()
    @After fun clean() {
        Memory.queue.submit {}.get()
        context.deleteDatabase(file)
        context.getSharedPreferences("house", 0).edit().clear().commit()
        Fixture.reset()
    }
    private fun JSONObject.row(at: Int = 0) = getJSONArray("rows").getJSONObject(at)
    private fun got(seq: Int, actor: String, op: JSONObject, at: Long? = null) =
        JSONArray().put(JSONObject().put("seq", seq).put("actor", actor).put("payload", op).apply { if (at != null) put("at", at) })

    @Test fun theWordsStayAsTyped() {
        val text = "Ok, see you at 8!\n\thttps://x.example/AbC?v=Q 🎉"
        val op = saying("m1", "  $text \n", re = "m0", also = listOf(Change(Item("Milk", false, "i1"), "add", "chat", from = listOf("m1"))))!!
        assertEquals(text, op.row().getString("text"))
        assertEquals(normalized(text), op.row().getString("name"))
        assertEquals("its item comes after it", listOf("m1", "i1"), op.getJSONArray("rows").objects().map { it.getString("id") })
        db { it.record(op) }
        val message = db { it.conversation("u1") }.single()
        assertEquals(text, message.text)
        assertEquals("m0", message.re)
        assertEquals("u1", message.by)
        assertNull("not sent yet", message.seq)
        assertNull(saying("m2", " \n\u0000 "))
    }

    @Test fun nothingTheDatabaseRefusesIsSaved() {
        assertEquals("ab\nc\td", typed("a\u0000b\r\nc\td\u0007"))
        assertEquals(listOf("milk", "eggs"), splitItems("mi\u0000lk,eggs\u0000", false))
        assertEquals("words stay apart", listOf("milk", "eggs", "tea"), splitItems("milk\u000Beggs\rtea", false))
        assertEquals("a pasted list too", listOf("milk", "eggs"), splitItems("- milk\n- eg\u0000gs", false))
        assertEquals("milk\neggs", typed("milk\u000Beggs"))
        assertEquals(2_000, typed("a".repeat(2_500)).length)
        // Joined emoji such as families stay whole on a phone too, but Java's own rules split them.
        assertEquals("never half an emoji", "a".repeat(1_999), typed("a".repeat(1_999) + "🎉"))
        assertEquals("a".repeat(1_998) + "🎉", typed("a".repeat(1_998) + "🎉b"))
    }

    @Test fun onlyARealEditIsSaved() {
        val message = ChatMessage("m1", "ok", true, "u1", 1, 0)
        assertNull(editing(message, " ok "))
        assertNull(editing(message, " "))
        assertEquals("OK", editing(message, "OK")!!.row().getString("text"))
        assertTrue(listOf(editing(message, "OK")!!, deleting(message), reacting(message, "👍")).all { it.row().getBoolean("say") })
        assertFalse("ok" in reacting(message, "👍").toString())
    }

    @Test fun aHeldDeleteCanBeTakenBackAndOtherwiseGoes() {
        val said = saying("m1", "Hello")!!
        db { it.receive(got(1, "u1", said)) }
        val delete = deleting(db { it.conversation("u1") }.single())
        db { it.record(delete, held = true) }
        assertTrue("gone here", db { it.conversation("u1").isEmpty() && it.listItems().isEmpty() })
        assertEquals("and not sent", 0, db { it.pending().length() })
        assertTrue(db { it.takeBack(delete.getString("id")) })
        assertEquals("back in both", listOf("hello") to 1, db { it.listItems().map(Item::name) to it.conversation("u1").size })
        db { it.record(delete, held = true) }
        assertTrue(db { it.release() })
        assertEquals(1, db { it.pending().length() })
        assertFalse("too late", db { it.takeBack(delete.getString("id")) })
        assertFalse(db { it.release() })
    }

    /** The app said the message was deleted, so dying before the undo went away must not bring it back. */
    @Test fun aHeldDeleteGoesOnceTheScreenIsGone() {
        signIn()
        db { it.receive(got(1, "u1", saying("m1", "Hello")!!)); it.record(deleting(it.conversation("u1").single()), held = true) }
        val real = Outbox.send
        try {
            Outbox.send = null
            Outbox.schedule(context)
            Memory.queue.submit {}.get()
        } finally { Outbox.send = real }
        assertEquals(1, db { it.pending().length() })
    }

    @Test fun aRequestStaysSmallEnoughForASlowConnection() {
        db { memory -> repeat(5) { memory.enqueue(operation("list").put("rows", JSONArray()).put("pad", "x".repeat(400_000))) } }
        assertEquals(listOf(2, 2, 1), db { it.batches().map(JSONArray::length) })
        db { memory -> memory.enqueue(operation("list").put("rows", JSONArray()).put("pad", "x".repeat(1_040_000))) }
        assertEquals("one that is larger goes alone", listOf(2, 2, 1, 1), db { it.batches().map(JSONArray::length) })
    }

    @Test fun aWrongClockDoesNotMoveTheDay() {
        val day = 86_400_000L
        val now = 20_000 * day
        fun said(id: String, time: Long) = saying(id, id)!!.put("time", time)
        db {
            it.receive(got(1, "u2", said("ahead", now + 4 * day), at = now - 2 * day))
            it.receive(got(2, "u1", said("offline", now - 3 * day), at = now - day))
            it.receive(got(3, "u1", said("today", now - 5), at = now))
            it.receive(got(4, "u2", said("old server", now + 4 * day)))
        }
        val all = db { it.conversation("u1") }
        assertEquals(listOf(now - 2 * day, now - 3 * day, now - 5, null), all.map { it.shownTime(now) })
        assertEquals(listOf(-2L, -2L, -1L, -1L).map { LocalDate.ofEpochDay(20_000 + it) }, days(all, now, ZoneOffset.UTC))
        assertEquals(listOf("old server"), unread(all, "u1", 3).map(ChatMessage::text))
        assertEquals("not my own", listOf("ahead", "old server"), unread(all, "u1", 0).map(ChatMessage::text))
    }

    @Test fun aBackupKeepsTheConversation() {
        signIn()
        val milk = Change(Item("milk", false, "i1"), "add", "typed")
        db {
            it.receive(got(1, "u1", saying("m1", "First, Hi")!!.put("time", 1_000)))
            it.receive(got(2, "u2", listOperation(listOf(milk))))
            it.receive(got(3, "u2", saying("m2", "Second")!!.put("time", 2_000)))
            val done = JSONObject().put("id", "m1").put("name", "first, hi").put("done", true)
            it.receive(got(4, "u2", listOperation(listOf(Change(Item("first, hi", true, "m1"), "check", "manual")))))
            it.receive(got(5, "u2", operation("buy").put("rows", JSONArray().put(done))))
        }
        val copy = JSONObject(sharedCopies(context, null).single().data)
        assertEquals("bought by an older app, and still there", listOf("m2", "i1", "m1"), copy.getJSONArray("rows").objects().map { it.getString("id") })
        assertEquals(0, copy.getJSONArray("stock").length())
        val back = Conversation("u9")
        back.apply(copy.put("kind", "list").put("id", "r").put("time", 9_000), "u9", 1, null)
        assertEquals(listOf("First, Hi" to 1_000L, "Second" to 2_000L), back.all.filter { it.said }.map { it.text to it.time })
        assertTrue("nobody is named", back.all.all { it.by == null })
        assertTrue(unread(back.all, "u1", 0).isEmpty())
    }

    @Test fun aDeletedMessageIsNotInABackup() {
        signIn()
        val secret = Item("secret", true, "m1")
        db {
            it.receive(got(1, "u1", saying("m1", "Secret")!!))
            it.receive(got(2, "u2", listOperation(listOf(Change(secret, "check", "manual"), Change(Item("milk", false, "i1"), "add", "typed")))))
            it.receive(got(3, "u2", operation("buy").put("id", "t1").put("rows", JSONArray().put(secret.json()))))
            it.receive(got(4, "u1", deleting(ChatMessage("m1", "Secret", true, "u1", 1, 0))))
            it.receive(got(5, "u2", operation("undo").put("trip", "t1")))
            // An id counts once, so this doesn't turn an item into a message.
            it.receive(got(6, "u2", listOperation(listOf(Change(Item("tea", false, "i2"), "add", "chat", from = listOf("m1"))))))
            it.receive(got(7, "u2", saying("i2", "Tea")!!))
        }
        val data = sharedCopies(context, null).single().data
        assertEquals(listOf("i2", "i1"), JSONObject(data).getJSONArray("rows").objects().map { it.getString("id") })
        assertFalse("secret" in data.lowercase())
    }

    @Test fun aLongConversationIsRestoredInParts() {
        val rows = List(1_200) { JSONObject().put("id", "m${1_199 - it}").put("name", "x".repeat(600)).put("say", true) }
        val stock = JSONArray().put(JSONObject().put("id", "s"))
        val parts = parts(JSONObject().put("rows", JSONArray(rows)).put("stock", stock).put("sales", JSONArray()))
        assertTrue(parts.all { it.getJSONArray("rows").length() <= 500 && it.toString().length < 520_000 })
        assertEquals(1, parts.count { it.has("stock") })
        val read = parts.flatMap { it.getJSONArray("rows").objects().map { row -> row.getString("id") }.asReversed() }
        assertEquals("oldest first, all of them once", List(1_200) { "m$it" }, read)
        val small = JSONObject().put("rows", JSONArray(rows.take(3))).put("stock", stock)
        assertSame(small, parts(small).single())
    }
}
