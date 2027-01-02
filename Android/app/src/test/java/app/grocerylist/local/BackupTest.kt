package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import app.grocerylist.local.Fixture.event
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val phrase = "correct horse battery"
    @After fun clean() = Fixture.reset()

    private fun populated() = Fixture.run { raw(3) { household() } }
    private fun snap() = Fixture.open { _, db -> db.snapshot() }
    private fun archive() = snap().encode(7)
    private fun restore(content: ByteArray) = Fixture.open { _, db ->
        val snapshot = decodeSnapshot(content).first
        val (base, preview) = db.previewRestore(snapshot)
        assertEquals("a preview must not write", base, db.snapshot())
        assertEquals(preview, db.restore(snapshot, base))
        preview
    }
    private fun wipe() { Fixture.context.deleteDatabase("memory.db") }
    private fun contents() = Fixture.run { open { _, db -> db.contents() } }
    private fun <T> edit(body: SQLiteDatabase.() -> T) = Fixture.open { _, db -> db.body() }
    private fun fails(text: String, body: () -> Unit) {
        val error = assertThrows(BackupError::class.java) { body() }
        assertTrue(error.display, text in error.display)
    }

    @Test fun everyRowSurvivesOnANewPhone() {
        populated()
        val before = contents()
        val whole = snap()
        fun due() = Fixture.open { memory, _ -> memory.suggestions(emptySet(), 143 * DAY, 143 * DAY) }
        val nudges = due()
        val file = Archive.seal(archive(), phrase)
        wipe()
        val counts = restore(Archive.open(file, phrase))
        assertEquals(before, contents())
        assertEquals(whole, snap())
        assertEquals(nudges, due())
        assertTrue(nudges.isNotEmpty())
        assertEquals(RestoreCounts(3, 2, 18, 8, 0, 0, 0), counts)
        assertEquals(6, edit { inventory() }.single { it.name == "milk" }.count)
    }

    @Test fun repeatedRestoreChangesNothing() {
        populated()
        val content = archive()
        val before = snap()
        repeat(2) { assertEquals(0, restore(content).changes); assertEquals(before, snap()) }
        wipe()
        assertEquals(23, restore(content).changes)
        val once = snap()
        assertEquals(0, restore(content).changes)
        assertEquals(once, snap())
    }

    @Test fun localEditsWinAndOfflineAdditionsStayFirst() {
        populated()
        val content = archive()
        edit {
            val rows = listItems()
            saveList(listOf(Item("rice", false, "new")) + rows.map { if (it.id == "i-eggs") it.copy(name = "brown eggs", done = true) else it })
            val milk = inventory().single { it.name == "milk" }
            correct(milk, milk.copy(name = "whole milk", level = "out"))
        }
        val before = snap()
        val counts = restore(content)
        assertEquals(0, counts.changes)
        assertEquals(2, counts.kept)
        assertEquals(before, snap())
    }

    @Test fun removedRowsAndErasedHistoryStayGone() {
        populated()
        val content = archive()
        edit {
            saveList(listItems().filterNot { it.id == "i-tea" })
            correct(inventory().single { it.name == "oats" }, null)
            delete("events", null, null)
        }
        val before = snap()
        val counts = restore(content)
        assertEquals(0, counts.changes)
        assertEquals(20, counts.erased)
        assertEquals(before, snap())

        // The newer archive carries the removals, so an older one cannot undo them on the next phone.
        val newer = archive()
        wipe()
        restore(newer)
        assertEquals(0, restore(content).changes)
        assertEquals(before, snap())
    }

    @Test fun confirmedAndUndoneTrips() {
        populated()
        val open = archive()
        val trip = edit { Trip("trip", listItems(), inventory()).also { confirm(it) } }
        val confirmed = archive()
        assertEquals(0, restore(open).changes)
        assertEquals(listOf("i-eggs", "i-tea"), edit { listItems() }.map { it.id })
        assertEquals(1, edit { inventory() }.single { it.name == "dish soap" }.count)

        edit { revert(trip) }
        val before = snap()
        assertEquals(0, restore(confirmed).changes)
        assertEquals(before, snap())
        // Confirming again after an undo is a new purchase, not a revived one.
        edit { confirm(trip.copy(id = "again", before = listItems())) }
        assertEquals(1, edit { inventory() }.single { it.name == "dish soap" }.count)
        restore(confirmed)
        assertEquals(1, edit { inventory() }.single { it.name == "dish soap" }.count)
    }

    @Test fun twoPhonesWithTheSameRowNumbersMerge() {
        populated()
        val first = archive()
        wipe()
        Fixture.run {
            raw(3) {
                execSQL("INSERT INTO checklist VALUES('b-jam','jam',0)")
                execSQL("INSERT INTO stock VALUES('b-milk','milk','kitchen','out')")
                event(10, "b0", "milk", "purchase", 50 * DAY, trip = "b", stock = "b-milk")
            }
        }
        val own = snap()
        val counts = restore(first)
        assertEquals(1, counts.kept)
        val merged = snap()
        assertEquals(own.checklist + decodeSnapshot(first).first.checklist, merged.checklist)
        assertEquals(own.events.single(), merged.events.first())
        assertEquals(19, merged.events.size)
        val milk = edit { inventory() }.single { it.name == "milk" }
        assertEquals(listOf("b-milk", "kitchen", "out", "7"), listOf(milk.id, milk.room, milk.level, "${milk.count}"))

        // Renaming the merged item must not let the archived copy come back as a second item.
        edit { correct(milk, milk.copy(name = "cream")) }
        val renamed = snap()
        assertEquals(0, restore(first).changes)
        assertEquals(renamed, snap())
    }

    @Test fun purchasesSurviveWhenTwoArchivedItemsMeetInOne() {
        Fixture.run {
            raw(3) {
                execSQL("INSERT INTO stock VALUES('a','milk','kitchen','have'),('b','cream','kitchen','have')")
                event(1, "1", "milk", "purchase", DAY, trip = "t", stock = "a")
                event(2, "2", "cream", "purchase", DAY, trip = "t", stock = "b")
            }
        }
        val content = archive()
        wipe()
        edit { execSQL("INSERT INTO stock VALUES('a','cream','kitchen','have')") }
        val counts = restore(content)
        assertEquals(listOf(2, 2), listOf(counts.history, counts.purchases))
        assertEquals(setOf("a", "b"), snap().events.map { it.stock }.toSet())
        assertEquals(0, restore(content).changes)
    }

    @Test fun failureHalfwayLeavesEverythingAsItWas() {
        populated()
        val content = archive()
        wipe()
        edit {
            saveList(listOf(Item("rice", false, "new")))
            execSQL("CREATE TRIGGER disk_full BEFORE INSERT ON checklist WHEN NEW.id='i-tea' BEGIN SELECT RAISE(ABORT,'full'); END")
        }
        val before = snap()
        edit { assertThrows(Exception::class.java) { restore(decodeSnapshot(content).first, before) } }
        assertEquals(before, snap())
    }

    @Test fun onlyThePreviewedStateIsRestored() {
        populated()
        val content = archive()
        wipe()
        edit {
            val snapshot = decodeSnapshot(content).first
            val (base, _) = previewRestore(snapshot)
            saveList(listOf(Item("late", false, "late")))
            fails("try again") { restore(snapshot, base) }
            assertEquals(listOf("late"), listItems().map { it.name })
        }
    }

    @Test fun editsMadeBeforeTheScreenReloadsKeepRestoredRows() {
        populated()
        val content = archive()
        wipe()
        val shown = Item("rice", false, "new")
        edit { saveList(listOf(shown)) }
        restore(content)
        edit { savePersonal(setOf("new"), listOf(shown.copy(done = true))) }
        assertEquals(listOf("new", "i-eggs", "i-soap", "i-tea"), edit { listItems() }.map { it.id })
        edit { savePersonal(listItems().map { it.id }.toSet(), listOf(shown)) }
        assertEquals(listOf("new"), edit { listItems() }.map { it.id })
    }

    /** Six milk purchases in a backup, and checked milk on the list of a phone that has none in home. */
    private fun milkArchive(): ByteArray {
        Fixture.run {
            raw(3) {
                execSQL("INSERT INTO stock VALUES('s-milk','milk','kitchen','low')")
                for (n in 0L..5L) event(1 + n, "m$n", "milk", "purchase", (100 + n * 7) * DAY, trip = "t$n", stock = "s-milk", value = "have")
            }
        }
        return archive().also { wipe(); edit { saveList(listOf(typed)) } }
    }
    private val typed = Item("milk", true, "typed")
    private fun milk() = edit { inventory() }.single { it.name == "milk" }

    @Test fun confirmWithTheOldHomeListKeepsRestoredHistory() {
        val content = milkArchive()
        val shown = edit { inventory() }
        restore(content)
        val before = snap()
        edit { assertThrows(IllegalStateException::class.java) { confirm(Trip("t", listOf(typed), shown)) } }
        assertEquals(before, snap())
        assertEquals("s-milk" to 6, milk().id to milk().count)
        edit { confirm(Trip("t", listOf(typed), inventory())) }
        assertEquals("s-milk" to 7, milk().id to milk().count)
    }

    @Test fun undoWithTheOldHomeListKeepsRestoredHistory() {
        val content = milkArchive()
        val trip = edit { Trip("t", listOf(typed), inventory()).also { confirm(it) } }
        // The home item looks the same after this restore. Only its history grew.
        restore(content)
        val before = snap()
        edit { assertThrows(IllegalStateException::class.java) { revert(trip) } }
        assertEquals(before, snap())
        assertEquals(7, milk().count)
    }

    @Test fun undoStopsWhenOtherHomeItemsOrMergesArrived() {
        val trip = Trip("t", listOf(typed), emptyList())
        for (sql in listOf("INSERT INTO stock VALUES('s-oats','oats','kitchen','have')",
            "UPDATE stock SET level='out' WHERE id='typed'",
            "INSERT INTO events(item_id,name,action,source,at_ms,trip_id,stock_id) VALUES('m0','milk','purchase','manual',1,'t0','typed')",
            "INSERT INTO retired VALUES('stock','s-milk','typed')")) {
            wipe()
            edit { saveList(listOf(typed)); confirm(trip); execSQL(sql) }
            val before = snap()
            edit { assertThrows(sql, IllegalStateException::class.java) { revert(trip) } }
            assertEquals(before, snap())
        }
    }

    @Test fun ordinaryConfirmAndUndoStillWork() {
        populated()
        // One known item, one new one listed twice, and totals that went stale when history was erased.
        edit { saveList(listOf(Item("milk", true, "a"), Item("jam", true, "b"), Item("Jam", true, "c"), Item("tea", false, "d"))) }
        val before = contents()
        val trip = edit { Trip("t", listItems(), inventory()) }
        edit { confirm(trip) }
        assertEquals(listOf("have" to 7, "have" to 1), listOf(milk(), edit { inventory() }.single { it.name == "jam" }).map { it.level to it.count })
        edit { revert(trip) }
        assertEquals(before, contents())
        edit { delete("events", null, null); confirm(trip) }
        assertEquals(1, milk().count)
    }

    @Test fun wrongPhraseTamperingAndTruncation() {
        populated()
        val file = Archive.seal(archive(), phrase)
        assertFalse(String(file, Charsets.ISO_8859_1).contains("milk"))
        assertFalse(file.contentEquals(Archive.seal(archive(), phrase)))
        Archive.open(file, " $phrase ")
        fails("wrong recovery phrase") { Archive.open(file, "correct horse batterz") }
        // Salt, nonce, body and tag are all authenticated.
        for (at in listOf(13, 30, 60, file.size - 1)) {
            val bad = file.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            fails("damaged") { Archive.open(bad, phrase) }
        }
        fails("damaged") { Archive.open(file.copyOf(file.size - 5), phrase) }
        fails("damaged") { Archive.check(file.copyOf().also { it[9] = 0x7f }) }
        fails("damaged") { Archive.check(file.copyOf().also { it[10] = 0; it[11] = 0 }) }
        fails("newer") { Archive.check(file.copyOf().also { it[8] = 2 }) }
        fails("not a wingding") { Archive.check("hello".toByteArray()) }
        fails("not a wingding") { Archive.check(ByteArray(0)) }
        fails("too large") { Archive.check(ByteArray(Archive.FILE_LIMIT + 1)) }
        assertThrows(IllegalArgumentException::class.java) { Archive.seal(archive(), "short") }
    }

    @Test fun malformedContentIsRejected() {
        populated()
        val good = archive()
        fun broken(change: JSONObject.() -> Unit) = JSONObject(String(good)).apply(change).toString().toByteArray()
        fun JSONObject.rows(key: String) = getJSONArray(key)
        for (bad in listOf(
            "[]".toByteArray(), good.copyOf(good.size / 2),
            broken { remove("events") },
            broken { rows("events").getJSONObject(1).put("uid", rows("events").getJSONObject(0).getString("uid")) },
            broken { rows("events").getJSONObject(0).put("id", 9999) },
            broken { rows("events").getJSONObject(0).put("at", "soon") },
            broken { rows("stock").getJSONObject(0).put("name", "oats") },
            broken { rows("checklist").put(rows("checklist").getJSONObject(0)) },
            broken { put("retired", JSONArray().put(JSONObject().put("kind", "store").put("id", "x"))) }
        )) fails("damaged") { decodeSnapshot(bad) }
        fails("newer") { decodeSnapshot(broken { put("format", 2) }) }
        // A shared-list import payload is not a backup.
        val shared = edit { exportPersonal() }.toString().toByteArray()
        fails("personal wingding backup") { decodeSnapshot(shared) }
    }

    @Test fun sharedListsAndDeviceStateStayOut() {
        populated()
        val name = "shared-u-l.db"
        Fixture.run {
            raw(3, name) { execSQL("INSERT INTO journal(op,payload) VALUES('p','{\"id\":\"p\",\"time\":1,\"kind\":\"list\",\"secret\":\"party\"}')") }
            open(name) { _, db ->
                assertEquals(1, db.pending().length())
                db.enqueue(listOperation(listOf(Change(Item("cake"), "add", "typed"))))
                db.rebuild()
                assertEquals(0, db.table("SELECT name FROM sqlite_master WHERE name='retired' OR type='trigger'").size)
            }
            context.getSharedPreferences("house", 0).edit().putString("session", "token-value").putString("uid", "user-value").commit()
            context.getSharedPreferences("grocery", 0).edit().putString("stores", "[{\"name\":\"corner-shop\"}]").commit()
        }
        val journal = Fixture.run { open(name) { _, db -> db.table("SELECT * FROM journal") } }
        val content = archive()
        val text = String(content)
        for (secret in listOf("party", "cake", "token-value", "user-value", "corner-shop", "journal")) assertFalse(secret, secret in text)
        wipe()
        restore(content)
        assertEquals(journal, Fixture.run { open(name) { _, db -> db.table("SELECT * FROM journal") } })
        assertEquals("user-value", Fixture.context.getSharedPreferences("house", 0).getString("uid", null))
        assertEquals(0, edit { pending() }.length())
    }

    @Test fun newActivityAfterUpgradeGetsAnIdentity() {
        populated()
        edit { recordChanges(listOf(Change(Item("jam", false, "j"), "add", "typed")), 200 * DAY) }
        val events = snap().events
        assertEquals(19, events.map { it.uid }.filter { it.length == 32 }.distinct().size)
        // Erasing frees row numbers for reuse. Identity must not follow them.
        edit { delete("events", null, null); recordChanges(listOf(Change(Item("tea", false, "t"), "add", "typed")), 201 * DAY) }
        assertEquals(1L, snap().events.single().id)
        assertFalse(snap().events.single().uid in events.map { it.uid })
    }

    @Test fun yearsOfHistoryFit() {
        populated()
        edit {
            beginTransaction()
            for (n in 0 until 40000) execSQL("INSERT INTO events(item_id,name,action,source,at_ms) VALUES(?,?,?,?,?)",
                arrayOf<Any?>(java.util.UUID.randomUUID().toString(), "item ${n % 300}", "check", "manual", n * 1000000L))
            setTransactionSuccessful()
            endTransaction()
        }
        val before = snap()
        val file = Archive.seal(archive(), phrase)
        wipe()
        restore(Archive.open(file, phrase))
        assertEquals(before, snap())
    }

    @Test fun suggestedPhrases() {
        val phrases = List(50) { Archive.suggestPhrase() }
        assertEquals(50, phrases.toSet().size)
        assertTrue(phrases.all { it.matches(Regex("([a-z2-9]{4}-){5}[a-z2-9]{4}")) })
    }

    /** Copies from before the newer rooms are sorted into them, except where someone chose. Newer copies come back as they were. */
    @Test fun roomsComeBackFromOldAndNewCopies() {
        Fixture.raw(3) {
            execSQL("""INSERT INTO stock VALUES('a','ibuprofen','bathroom','have'),('b','dog food','other','have'),
                ('c','lip balm','bathroom','have'),('d','milk','cleaning','have')""")
            event(1, "c", "lip balm", "category", DAY, previous = "other", stock = "c", value = "bathroom")
        }
        Fixture.context.getSharedPreferences("grocery", 0).edit().putInt("sorted", 2).commit()
        val root = JSONObject(String(archive()))
        for (row in root.getJSONArray("stock").objects()) row.remove("place")
        val old = root.toString().toByteArray()
        fun rooms() = edit { inventory().associate { it.name to it.room } }
        wipe()
        restore(old)
        val sorted = mapOf("ibuprofen" to "medicine", "dog food" to "pets", "lip balm" to "bathroom", "milk" to "cleaning")
        assertEquals(sorted, rooms())

        edit { inventory().single { it.name == "dog food" }.let { correct(it, it.copy(room = "household")) }; delete("events", null, null) }
        val new = archive()
        wipe()
        restore(new)
        assertEquals(sorted + ("dog food" to "household"), rooms())
    }
}
