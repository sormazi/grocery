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
        assertEquals(mapOf("chilli crisp" to "kitchen", "tissues" to "bathroom", "motor oil" to "other",
            "milk" to "kitchen", "asdfgh" to "other"), rooms())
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
}
