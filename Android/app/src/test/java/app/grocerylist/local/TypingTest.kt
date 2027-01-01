package app.grocerylist.local

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for G-308 typing indicator state, strict payload parsing, and subtitle formatting. */
class TypingTest {
    @Test fun parseTypingAcceptsOnlyExactShape() {
        assertEquals("u2" to true, parseTyping(JSONObject("""{"id":"u2","on":true}""")))
        assertEquals("u2" to false, parseTyping(JSONObject("""{"id":"u2","on":false}""")))
        assertNull(parseTyping(null))
        assertNull(parseTyping(JSONObject("""{"id":"u2"}""")))
        assertNull(parseTyping(JSONObject("""{"on":true}""")))
        assertNull(parseTyping(JSONObject("""{"id":"u2","on":true,"text":"hi"}""")))
        assertNull(parseTyping(JSONObject("""{"id":"u2","on":"true"}""")))
        assertNull(parseTyping(JSONObject("""{"id":123,"on":true}""")))
        assertNull(parseTyping(JSONObject("""{"id":"   ","on":true}""")))
    }

    @Test fun fourSecondSendThrottleAndSingleOff() {
        var now = 10_000L
        val state = TypingState { now }
        // First letter sends on: true
        assertTrue(state.shouldSend(on = true, hasOtherPresent = true, sharing = true))
        // Repeated keystrokes within 4s are suppressed
        now += 1_500L
        assertFalse(state.shouldSend(on = true, hasOtherPresent = true, sharing = true))
        now += 2_499L
        assertFalse(state.shouldSend(on = true, hasOtherPresent = true, sharing = true))
        // At 4s it sends on: true again
        now += 1L
        assertTrue(state.shouldSend(on = true, hasOtherPresent = true, sharing = true))
        // Clearing/sending emits on: false once only
        assertTrue(state.shouldSend(on = false, hasOtherPresent = true, sharing = true))
        assertFalse(state.shouldSend(on = false, hasOtherPresent = true, sharing = true))
    }

    @Test fun nothingSentWhenAloneOrSharingOff() {
        var now = 0L
        val state = TypingState { now }
        assertFalse(state.shouldSend(on = true, hasOtherPresent = false, sharing = true))
        assertFalse(state.shouldSend(on = true, hasOtherPresent = true, sharing = false))
        assertFalse(state.shouldSend(on = true, hasOtherPresent = false, sharing = false))
        // Untouched draft / never started -> never sends on: false
        assertFalse(state.shouldSend(on = false, hasOtherPresent = true, sharing = true))
    }

    @Test fun receivesIgnoresSelfForeignAndSharingOff() {
        var now = 0L
        val state = TypingState { now }
        val present = setOf("u1", "u2")
        assertFalse(state.receive("u1", true, me = "u1", present = present, sharing = true))
        assertFalse(state.receive("u9", true, me = "u1", present = present, sharing = true))
        assertFalse(state.receive("u2", true, me = "u1", present = present, sharing = false))
        assertTrue(state.active.isEmpty())
    }

    @Test fun sixSecondExpiryMessageLeaveAndDisconnect() {
        var now = 1_000L
        val state = TypingState { now }
        val present = setOf("u1", "u2", "u3", "u4")
        assertTrue(state.receive("u2", true, "u1", present, true))
        assertEquals(1, state.pulse("u2"))
        now += 2_000L
        assertTrue(state.receive("u2", true, "u1", present, true))
        assertEquals(2, state.pulse("u2"))
        // 5.999s after last signal: still active
        now += 5_999L
        assertFalse(state.expire())
        assertEquals(listOf("u2"), state.active)
        // 6.000s after last signal: expired
        now += 1L
        assertTrue(state.expire())
        assertTrue(state.active.isEmpty())

        // Message arrival clears sender
        state.receive("u2", true, "u1", present, true)
        assertTrue(state.onMessageFrom("u2"))
        assertTrue(state.active.isEmpty())

        // Leaving presence clears sender
        state.receive("u2", true, "u1", present, true)
        state.receive("u3", true, "u1", present, true)
        assertTrue(state.onPresence(setOf("u1", "u3")))
        assertEquals(listOf("u3"), state.active)

        // Disconnect clears all
        state.receive("u4", true, "u1", present, true)
        state.clear()
        assertTrue(state.active.isEmpty())
    }

    @Test fun typingLineFormatsOneTwoAndThreePeople() {
        assertEquals("", typingLine(emptyList()))
        assertEquals("Mb is typing", typingLine(listOf("Mb")))
        assertEquals("Mb typing", typingLine(listOf("Mb"), compact = true))
        assertEquals("Mb, Jo are typing", typingLine(listOf("Mb", "Jo")))
        assertEquals("Mb, Jo typing", typingLine(listOf("Mb", "Jo"), compact = true))
        assertEquals("3 are typing", typingLine(listOf("Mb", "Jo", "Le")))
        assertEquals("3 typing", typingLine(listOf("Mb", "Jo", "Le"), compact = true))
    }
}
