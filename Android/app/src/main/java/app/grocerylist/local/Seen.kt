package app.grocerylist.local

import org.json.JSONObject

/** Who added an item, and which change of the list that was. */
internal data class Added(val by: String, val seq: Long)

/** How far the other members of a list have seen it. An empty answer means the list is gone. */
internal data class Seen(val sharing: Boolean, val others: Map<String, Long> = emptyMap()) {
    /** Up to here everyone has seen the list. Null when nobody else shares what they have seen. */
    val byAll get() = others.values.minOrNull()

    fun line(seq: Long, names: Map<String, String>): String? {
        if (others.isEmpty()) return null
        val who = others.filterValues { it >= seq }.keys
        val known = who.mapNotNull(names::get)
        return when {
            who.isEmpty() -> "not seen yet"
            who.size <= 3 && known.size == who.size -> "seen by ${known.joinToString()}"
            else -> "seen by ${who.size} of ${others.size}"
        }
    }

    companion object {
        fun from(answer: JSONObject): Seen? = if (!answer.has("sharing")) null else Seen(
            answer.getBoolean("sharing"),
            // Someone who doesn't share is not waited for.
            answer.optJSONArray("others")?.objects().orEmpty().filter { it.getBoolean("sharing") }
                .associate { it.getString("id") to it.getLong("seq") }
        )
    }
}

/** Your open items from the newest to the oldest. One that is still being sent has no place in the list's history yet. */
private fun yours(items: List<Item>, added: Map<String, Added>, me: String?) =
    items.filter { !it.done && added[it.id]?.by == me }.sortedByDescending { added.getValue(it.id).seq }

/** The one item that says "seen": your newest that everyone has seen. They saw your older ones too. */
internal fun seenItem(items: List<Item>, added: Map<String, Added>, me: String?, seen: Seen?): String? {
    val all = seen?.byAll ?: return null
    return if (me == null) null else yours(items, added, me).firstOrNull { added.getValue(it.id).seq <= all }?.id
}

/** Whether news about what others have seen could change anything on screen. */
internal fun awaitingEyes(items: List<Item>, added: Map<String, Added>, me: String?, seen: Seen?): Boolean {
    val all = seen?.byAll ?: return false
    return me != null && (yours(items, added, me).firstOrNull() ?: return false).let { added.getValue(it.id).seq > all }
}
