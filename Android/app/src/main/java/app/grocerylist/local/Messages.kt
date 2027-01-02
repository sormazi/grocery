package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.text.BreakIterator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// What people say on a shared list: how it is saved and how it is read back. The contract is docs/rfcs/005-messages.md.

private const val LONGEST = 2_000
private const val EMOJI = 32
/** How far a sender's clock may be ahead of this phone before its time is not shown. */
private const val AHEAD = 120_000L
internal const val RESTORED = "restore"

/** Other apps end a line with these too. */
private val lineBreaks = Regex("\\r\\n|[\\r\\u000B\\u000C\\u0085]")

/** Without control characters, which the database refuses. A refused change would hold up everything behind it. */
internal fun String.withoutControls() = replace(lineBreaks, "\n").filter { !it.isISOControl() || it in "\n\t" }

/** What someone typed, as it may be saved: nothing changed but the ends, control characters and the length. */
internal fun typed(text: String): String {
    val clean = text.withoutControls().trim()
    if (clean.length <= LONGEST) return clean
    // Never half an emoji.
    val letters = BreakIterator.getCharacterInstance().apply { setText(clean) }
    return clean.substring(0, if (letters.isBoundary(LONGEST)) LONGEST else letters.preceding(LONGEST)).trimEnd()
}

private fun row(id: String, name: String, action: String) =
    JSONObject().put("id", id).put("name", name).put("say", true).put("action", action).put("source", "typed")

/**
 * A message, and in the same change what goes on the shopping list because of it, which comes after it.
 * Null when nothing was typed. [re] is the message this answers.
 */
internal fun saying(id: String, text: String, re: String? = null, also: List<Change> = emptyList(), plan: Plan? = null): JSONObject? {
    val clean = typed(text)
    if (normalized(clean).isEmpty()) return null
    val message = row(id, normalized(clean), "add").put("done", false).put("text", clean)
        .apply { if (re != null) put("re", re); if (plan != null) put("plan", plan.json()) }
    val rest = listOperation(also).getJSONArray("rows").objects()
    return operation("list").put("rows", JSONArray(listOf(message) + rest))
}

/** Null when nothing changed. A change of capitals only counts. */
internal fun editing(message: ChatMessage, text: String, plan: Plan? = null): JSONObject? {
    val clean = typed(text)
    val changedPlan = plan?.takeIf { message.plan != null && it != message.plan }
    if (normalized(clean).isEmpty() || clean == message.text && changedPlan == null) return null
    return operation("list").put("rows", JSONArray().put(row(message.id, normalized(clean), "edit").put("text", clean)
        .apply { changedPlan?.let { put("plan", it.json()) } }))
}

internal fun deleting(message: ChatMessage) =
    operation("list").put("rows", JSONArray().put(row(message.id, normalized(message.text), "delete")))

/** An empty [emoji] takes this person's reaction back. The name is a fixed word, so a reaction never copies a message. */
internal fun reacting(message: ChatMessage, emoji: String) =
    operation("list").put("rows", JSONArray().put(row(message.id, "reaction", "react").put("emoji", emoji)))

/**
 * A line in the conversation. [said] is false for lines from before messages were marked, from older apps and from the browser.
 * [by] is null when nobody can be named: a restored message.
 * [seq] is null until it is sent. [time] is from the sender's phone, and never later than when the server got it, if that is known.
 */
internal data class ChatMessage(val id: String, val text: String, val said: Boolean, val by: String?, val seq: Long?, val time: Long,
    val re: String? = null, val edited: Boolean = false, val reactions: Map<String, String> = emptyMap(), val plan: Plan? = null) {
    /** Null while the sender's clock is ahead of this phone's. */
    fun shownTime(now: Long) = time.takeIf { it <= now + AHEAD }
}

/** Reads the conversation from the changes, in their order. What older apps check off or buy stays in it: only a delete takes a message out. */
internal class Conversation(private val me: String?) {
    private val messages = LinkedHashMap<String, ChatMessage>()
    /** Added once, so a repeated id never comes back. */
    private val ids = HashSet<String>()
    /** Oldest first. */
    val all get() = messages.values.toList()

    /** [at] is when the server got it, or null when it didn't say. */
    fun apply(op: JSONObject, actor: String?, seq: Long?, at: Long?) {
        if (op.getString("kind") !in setOf("list", "import")) return
        val time = op.getLong("time").let { if (at == null) it else minOf(it, at) }
        val added = mutableListOf<ChatMessage>()
        for (row in op.optJSONArray("rows")?.objects().orEmpty()) {
            val id = row.getString("id")
            val old = messages[id]
            when (row.optString("action", "add")) {
                "add" -> if (ids.add(id) && !row.has("from")) {
                    val said = row.optBoolean("say")
                    val restored = row.optString("source") == RESTORED
                    added += ChatMessage(id, row.words(), said, if (restored) null else actor ?: me, seq,
                        if (restored) row.optLong("at", time) else time, row.optString("re").ifEmpty { null }, plan = planOf(row))
                }
                "edit" -> if (old != null) {
                    val words = row.words()
                    val plan = planAfter(old.plan, row)
                    if (words != old.text || plan != old.plan) messages[id] = old.copy(text = words, plan = plan, edited = true)
                }
                "delete", "undo" -> messages.remove(id)
                "react" -> {
                    val emoji = row.optString("emoji")
                    val who = actor ?: me
                    if (old != null && who != null && who != GUEST && emoji.length <= EMOJI)
                        messages[id] = old.copy(reactions = if (emoji.isEmpty()) old.reactions - who else old.reactions + (who to emoji))
                }
            }
        }
        // Rows are newest first.
        added.asReversed().forEach { messages[it.id] = it }
    }

    /** The words as typed, but only when they are the words that every other version shows. */
    private fun JSONObject.words(): String {
        val name = normalized(getString("name"))
        return optString("text").takeIf { it.isNotEmpty() && normalized(it) == name } ?: name
    }
}

/** Oldest first. Lines the shopping list was made from are in it, and the items made from them are not. */
internal fun SQLiteDatabase.conversation(me: String?): List<ChatMessage> {
    val conversation = Conversation(me)
    rawQuery("SELECT payload,actor,seq,at FROM journal ORDER BY seq IS NULL,seq,rowid", null).use {
        while (it.moveToNext()) conversation.apply(JSONObject(it.getString(0)), it.getString(1),
            if (it.isNull(2)) null else it.getLong(2), if (it.isNull(3)) null else it.getLong(3))
    }
    return conversation.all
}

/** The day each message stands under. A heading never goes back to an earlier day, and a time that isn't shown doesn't move it. */
internal fun days(messages: List<ChatMessage>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<LocalDate?> {
    var day: LocalDate? = null
    return messages.map { message ->
        val own = message.shownTime(now)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        if (own != null && day.let { it == null || own > it }) day = own
        day
    }
}

/** Messages from others after the last change this phone had [seen]. */
internal fun unread(messages: List<ChatMessage>, me: String?, seen: Long) =
    messages.filter { it.said && it.by != null && it.by != me && (it.seq ?: 0) > seen }

/** Saves a change of this phone and shows it. [held] keeps it here while it can still be undone. */
internal fun SQLiteDatabase.record(op: JSONObject, held: Boolean = false) {
    beginTransaction()
    try {
        enqueue(op)
        if (held) hold(op.getString("id"))
        rebuild()
        setTransactionSuccessful()
    } finally { endTransaction() }
}

/** Keeps a change here that was saved just now. */
internal fun SQLiteDatabase.hold(op: String) = execSQL("UPDATE journal SET held=1 WHERE op=? AND seq IS NULL", arrayOf(op))

/** Lets held changes go out with the next sync. True when there were any. */
internal fun SQLiteDatabase.release(): Boolean {
    val any = rawQuery("SELECT 1 FROM journal WHERE held=1 LIMIT 1", null).use { it.moveToFirst() }
    if (any) execSQL("UPDATE journal SET held=0 WHERE held=1")
    return any
}

/** Undoes a change that is still held. False when it already went out. */
internal fun SQLiteDatabase.takeBack(op: String): Boolean {
    beginTransaction()
    try {
        val gone = delete("journal", "op=? AND held=1", arrayOf(op)) > 0
        if (gone) rebuild()
        setTransactionSuccessful()
        return gone
    } finally { endTransaction() }
}
