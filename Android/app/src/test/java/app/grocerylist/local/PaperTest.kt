package app.grocerylist.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for G-306 playful paper helpers (printing, leftToGet, TalkBack announcements, swing gate). */
class PaperTest {
    private fun msg(id: String, by: String, at: Long) = ChatMessage(id, "hi", true, by, 1L, at)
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

    @Test fun checkingItemWhilePrintingShowsFullWord() {
        // Still printing & unchecked -> partial word
        assertEquals("pop", printedText("popcorn", printing = true, done = false, progress = 0.4f))
        // Checked while still printing -> full word immediately, never half a word
        assertEquals("popcorn", printedText("popcorn", printing = true, done = true, progress = 0.4f))
        // Not printing -> full word
        assertEquals("popcorn", printedText("popcorn", printing = false, done = false, progress = 0.4f))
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

    @Test fun swingRequires4MessagesFrom2PeopleIn20sAnd10MinuteCooldown() {
        val now = 1_000_000L

        // Only 3 messages -> no swing
        val gate1 = PaperSwingGate()
        val three = listOf(msg("1", "u1", now - 5_000), msg("2", "u2", now - 3_000), msg("3", "u1", now - 1_000))
        assertFalse(gate1.shouldSwing(three, now, touching = false, paperOpen = false, animationsOn = true))

        // 4 messages from 1 person -> no swing
        val gate2 = PaperSwingGate()
        val onePerson = (1..4).map { msg("$it", "u1", now - it * 1_000L) }
        assertFalse(gate2.shouldSwing(onePerson, now, touching = false, paperOpen = false, animationsOn = true))

        // 4 messages from 2 people, one older than 20s -> no swing
        val gate3 = PaperSwingGate()
        val tooOld = listOf(msg("1", "u1", now - 25_000), msg("2", "u2", now - 5_000), msg("3", "u1", now - 3_000), msg("4", "u2", now - 1_000))
        assertFalse(gate3.shouldSwing(tooOld, now, touching = false, paperOpen = false, animationsOn = true))

        // Touching / finger down blocks swing and marks handled
        val busy = listOf(msg("1", "u1", now - 15_000), msg("2", "u2", now - 10_000), msg("3", "u1", now - 5_000), msg("4", "u2", now - 1_000))
        assertFalse(PaperSwingGate().shouldSwing(busy, now, touching = true, paperOpen = false, animationsOn = true))
        assertFalse(PaperSwingGate().shouldSwing(busy, now, touching = false, paperOpen = true, animationsOn = true))
        assertFalse(PaperSwingGate().shouldSwing(busy, now, touching = false, paperOpen = false, animationsOn = false))

        // Valid -> swings once
        val gate = PaperSwingGate()
        assertTrue(gate.shouldSwing(busy, now, touching = false, paperOpen = false, animationsOn = true))
        // 9m59s later -> blocked by cooldown
        val almostTen = now + SWING_COOLDOWN_MS - 1_000L
        val busy2 = listOf(msg("5", "u1", almostTen - 5_000), msg("6", "u2", almostTen - 4_000), msg("7", "u1", almostTen - 2_000), msg("8", "u2", almostTen - 1_000))
        assertFalse(gate.shouldSwing(busy2, almostTen, touching = false, paperOpen = false, animationsOn = true))
        // At 10 minutes -> swings again
        val ten = now + SWING_COOLDOWN_MS
        val busy3 = listOf(msg("9", "u1", ten - 5_000), msg("10", "u2", ten - 4_000), msg("11", "u1", ten - 2_000), msg("12", "u2", ten - 1_000))
        assertTrue(gate.shouldSwing(busy3, ten, touching = false, paperOpen = false, animationsOn = true))
    }

    @Test fun swingGateIgnoresMessagesThatArrivedWhilePaperWasOpen() {
        val gate = PaperSwingGate()
        val now = 2_000_000L
        val busyWhileOpen = listOf(
            msg("a", "u1", now - 6_000),
            msg("b", "u2", now - 4_000),
            msg("c", "u1", now - 2_000),
            msg("d", "u2", now - 1_000)
        )
        // Messages arrive while paper is open -> marked handled, no swing.
        gate.markHandled(busyWhileOpen)
        // Reopening small paper with the same messages never swings.
        assertFalse(gate.shouldSwing(busyWhileOpen, now, touching = false, paperOpen = false, animationsOn = true))
    }
}
