package app.grocerylist.local

import org.json.JSONObject

internal const val TYPING = "typing"
internal const val TYPING_SEND_INTERVAL_MS = 4_000L
internal const val TYPING_EXPIRE_MS = 6_000L

/**
 * Strictly parses a `typing` broadcast payload: must contain only `{"id": "<string>", "on": <boolean>}`.
 * Anything else (missing keys, extra keys, wrong types, blank id) is ignored.
 */
internal fun parseTyping(payload: JSONObject?): Pair<String, Boolean>? {
    if (payload == null || payload.length() != 2) return null
    val id = payload.opt("id") as? String ?: return null
    val on = payload.opt("on") as? Boolean ?: return null
    if (id.isBlank()) return null
    return id to on
}

/** Formats the header subtitle line when members are typing. */
internal fun typingLine(symbols: List<String>, compact: Boolean = false): String = when (symbols.size) {
    0 -> ""
    1 -> if (compact) "${symbols[0]} typing" else "${symbols[0]} is typing"
    2 -> if (compact) "${symbols[0]}, ${symbols[1]} typing" else "${symbols[0]}, ${symbols[1]} are typing"
    else -> if (compact) "${symbols.size} typing" else "${symbols.size} are typing"
}

/**
 * In-memory typing state (never saved, never logged). Uses [clock] so unit tests can drive the 4 s and 6 s rules.
 */
internal class TypingState(private val clock: () -> Long = System::currentTimeMillis) {
    private val lastSeen = LinkedHashMap<String, Long>()
    private val pulseCounts = HashMap<String, Int>()
    private var sentOn = false
    private var lastSentAt = Long.MIN_VALUE

    /** Members currently typing, oldest start first. */
    val active: List<String> get() = lastSeen.keys.toList()

    /** Monotonic pulse count for [id], used for the subtle 1.04 bump on repeated signals. */
    fun pulse(id: String): Int = pulseCounts[id] ?: 0

    /** Applies a validated incoming signal. Ignores self, non-present members, and when sharing is off. */
    fun receive(id: String, on: Boolean, me: String?, present: Set<String>, sharing: Boolean): Boolean {
        if (!sharing || id == me || id !in present) return false
        return if (on) {
            lastSeen[id] = clock()
            pulseCounts[id] = (pulseCounts[id] ?: 0) + 1
            true
        } else {
            lastSeen.remove(id) != null
        }
    }

    /** Removes members whose last signal is at least [TYPING_EXPIRE_MS] old. */
    fun expire(): Boolean {
        val now = clock()
        val removed = lastSeen.entries.removeAll { now - it.value >= TYPING_EXPIRE_MS }
        return removed
    }

    /** Milliseconds until the next active entry expires, or null when empty. */
    fun nextExpiryDelayMs(): Long? {
        val oldest = lastSeen.values.minOrNull() ?: return null
        return (TYPING_EXPIRE_MS - (clock() - oldest)).coerceAtLeast(0L)
    }

    fun onMessageFrom(id: String): Boolean = lastSeen.remove(id) != null

    fun onPresence(present: Set<String>): Boolean = lastSeen.keys.removeAll { it !in present }

    fun clear() {
        lastSeen.clear()
    }

    /**
     * Enforces the 4 s send throttle and single `on: false` rule.
     * Never sends `on: true` when alone or when [sharing] ("show seen") is off.
     */
    fun shouldSend(on: Boolean, hasOtherPresent: Boolean, sharing: Boolean): Boolean {
        if (!on) {
            if (!sentOn) return false
            sentOn = false
            lastSentAt = Long.MIN_VALUE
            return true
        }
        if (!hasOtherPresent || !sharing) return false
        val now = clock()
        if (sentOn && now - lastSentAt < TYPING_SEND_INTERVAL_MS) return false
        sentOn = true
        lastSentAt = now
        return true
    }

    fun resetSent() {
        sentOn = false
        lastSentAt = Long.MIN_VALUE
    }
}
