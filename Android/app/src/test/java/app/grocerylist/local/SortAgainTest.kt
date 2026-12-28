package app.grocerylist.local

import app.grocerylist.local.Fixture.event
import app.grocerylist.local.Fixture.table
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Items sorted by an earlier release move once to where they belong. Rooms people chose never move. */
@RunWith(RobolectricTestRunner::class)
class SortAgainTest {
    @After fun clean() = Fixture.reset()

    private fun rooms() = Fixture.open { _, db -> db.inventory().associate { it.name to it.room } }

    @Test fun guessesFromAnEarlierReleaseAreCorrected() {
        Fixture.raw(3) {
            execSQL("""INSERT INTO stock VALUES('a','chilli crisp','other','out'),('b','tissues','other','have'),
                ('c','motor oil','kitchen','have'),('d','milk','kitchen','low'),('e','asdfgh','other','have')""")
            event(1, "a1", "chilli crisp", "purchase", DAY, trip = "t", stock = "a", value = "have")
        }
        assertEquals(mapOf("chilli crisp" to "kitchen", "tissues" to "bathroom", "motor oil" to "household",
            "milk" to "kitchen", "asdfgh" to "kitchen"), rooms())
        Fixture.open { _, db ->
            assertEquals(listOf("out", "have", "have", "low", "have"), db.table("SELECT level FROM stock ORDER BY id").map { it[0] })
            assertEquals("no history is invented", listOf(listOf("purchase")), db.table("SELECT action FROM events"))
        }
    }

    @Test fun roomsSetByHandStay() {
        Fixture.raw(3) {
            // Moved away and back again, so the room matches the old guess but was still chosen.
            execSQL("INSERT INTO stock VALUES('a','tissues','other','have'),('b','ice cream','cleaning','have')")
            event(1, "a", "tissues", "category", DAY, previous = "bathroom", stock = "a", value = "other")
            // No event for the second one: its history was erased.
        }
        assertEquals(mapOf("tissues" to "other", "ice cream" to "cleaning"), rooms())
    }

    @Test fun aRoomSetAfterwardsStaysEvenOnceHistoryIsErased() {
        Fixture.raw(3) { execSQL("INSERT INTO stock VALUES('a','tissues','other','have')") }
        assertEquals("bathroom", rooms()["tissues"])
        Fixture.open { _, db ->
            val now = db.inventory().single()
            db.correct(now, now.copy(room = "other"))
            db.delete("events", null, null)
        }
        assertEquals("other", rooms()["tissues"])
    }

    @Test fun undoStillRemovesAnItemItSorted() {
        val before = listOf(Item("laogangma chilli crisp", true, "a"))
        val trip = Trip("t", before, emptyList())
        Fixture.open { _, db ->
            db.saveList(before)
            db.confirm(trip)
            assertEquals("kitchen", db.inventory().single().room)
            db.revert(trip)
            assertEquals(emptyList<Stock>(), db.inventory())
            assertEquals(before, db.listItems())
        }
    }

    /** The release before this one knew four rooms and marked the phone as sorted. */
    private fun sortedBefore() = Fixture.context.getSharedPreferences("grocery", 0).edit().putInt("sorted", 1).commit()

    @Test fun itemsMoveToTheRoomsAddedSince() {
        sortedBefore()
        Fixture.raw(3) {
            execSQL("""INSERT INTO stock VALUES('a','ibuprofen','bathroom','low'),('b','dog food','other','have'),('c','lip balm','bathroom','have'),
                ('d','baby food','kitchen','have'),('e','aa batteries','other','have'),('f','soap','bathroom','have')""")
        }
        assertEquals(mapOf("ibuprofen" to "medicine", "dog food" to "pets", "lip balm" to "self-care", "baby food" to "baby",
            "aa batteries" to "household", "soap" to "bathroom"), rooms())
    }

    @Test fun roomsChosenBeforeTheNewOnesStay() {
        sortedBefore()
        Fixture.raw(3) {
            execSQL("INSERT INTO stock VALUES('a','ibuprofen','bathroom','have'),('b','lip balm','other','have')")
            event(1, "a", "ibuprofen", "category", DAY, previous = "kitchen", stock = "a", value = "bathroom")
            // History erased, but no release that sorted this phone would have guessed "other".
        }
        assertEquals(mapOf("ibuprofen" to "bathroom", "lip balm" to "other"), rooms())
    }

    @Test fun aSharedListIsSortedAgainToo() {
        Fixture.raw(3, "shared-u-l.db") {
            execSQL("INSERT INTO stock VALUES('a','ibuprofen','bathroom','have')")
            val item = Item("ibuprofen", true, "a")
            enqueue(listOperation(listOf(Change(item, "add", "typed"))))
            enqueue(operation("buy").put("rows", org.json.JSONArray().put(item.json())))
        }
        assertEquals("medicine", Fixture.open("shared-u-l.db") { _, db -> db.inventory().single().room })
    }

    @Test fun roomsSetByHandTeachNewItemsAndUndoAgrees() {
        Fixture.open { _, db ->
            db.putStock(Stock("z", "zorblax", "kitchen", "have"))
            val z = db.inventory().single()
            db.correct(z, z.copy(room = "medicine"))
            val before = listOf(Item("zorblax forte", true, "a"))
            val trip = Trip("t", before, db.inventory())
            db.saveList(before)
            db.confirm(trip)
            assertEquals("medicine", db.inventory().single { it.id == "a" }.room)
            db.revert(trip)
            assertEquals(listOf("zorblax"), db.inventory().map { it.name })
            assertEquals(before, db.listItems())
        }
    }

    /** Buying writes the room twice, now and when the journal is replayed. Both have to agree, also on what others chose. */
    @Test fun aSharedListLearnsFromEveryone() {
        Fixture.open("shared-u-l.db") { _, db ->
            db.enqueue(listOperation(emptyList()).put("stock", org.json.JSONArray().put(Stock("z", "zorblax", "kitchen", "have").json())))
            db.enqueue(operation("stock").put("stock", "z").put("patch", org.json.JSONObject().putRoom("pets")))
            val item = Item("zorblax forte", true, "a")
            db.enqueue(listOperation(listOf(Change(item, "add", "typed"))))
            db.rebuild()
            db.confirm(Trip("t", db.listItems(), db.inventory()))
            db.enqueue(operation("buy").put("rows", org.json.JSONArray().put(item.json())))
            val now = db.inventory()
            assertEquals("pets", now.single { it.id == "a" }.room)
            db.rebuild()
            assertEquals(now.map { it.name to it.room }, db.inventory().map { it.name to it.room })
        }
    }
}
