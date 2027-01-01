package app.grocerylist.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unit tests for G-306 playful paper helpers (printing, leftToGet, TalkBack announcements). */
class PaperTest {
    private fun line(id: String, name: String, done: Boolean = false) =
        PaperLine(Item(name, done, id), null)

    @Test fun leftToGetShowsAllCountWhenEverythingChecked() {
        assertEquals("all 0", leftToGet(emptyList()))
        assertEquals("2 to get", leftToGet(listOf(line("1", "milk"), line("2", "bread"))))
        assertEquals("1 to get", leftToGet(listOf(line("1", "milk", true), line("2", "bread"))))
        assertEquals("all 2", leftToGet(listOf(line("1", "milk", true), line("2", "bread", true))))
        assertEquals("all 5", leftToGet((1..5).map { line("$it", "item $it", true) }))
    }

    @Test fun printedCharsClampsAndRevealsMonotonically() {
        assertEquals(0, printedChars(7, -0.2f))
        assertEquals(0, printedChars(7, 0f))
        assertEquals(4, printedChars(7, 0.5f))
        assertEquals(7, printedChars(7, 1f))
        assertEquals(7, printedChars(7, 1.5f))
    }

    @Test fun paperAnnouncementsMatchSpec() {
        val ice = line("1", "ice")
        val popcorn = line("2", "popcorn")
        // Adding
        assertEquals("ice added", paperAnnouncement(listOf(ice), emptySet(), emptySet()))
        // Checking one
        assertEquals(
            "popcorn, checked",
            paperAnnouncement(listOf(ice, line("2", "popcorn", true)), setOf("1", "2"), emptySet())
        )
        // Checking last item
        assertEquals(
            "everything is checked off",
            paperAnnouncement(listOf(line("1", "ice", true), line("2", "popcorn", true)), setOf("1", "2"), setOf("2"))
        )
        // Already all checked -> no repeat
        assertNull(
            paperAnnouncement(listOf(line("1", "ice", true), line("2", "popcorn", true)), setOf("1", "2"), setOf("1", "2"))
        )
    }
}
