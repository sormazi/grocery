package app.grocerylist.local

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * What was said on the open shared list, and what this phone can do with it. The screen only shows it: how messages are
 * saved, sent and held back is decided here and in Messages.kt.
 */
internal class Talk(private val app: GroceryActivity) {
    private val household get() = app.household

    /** Oldest first, with what was just sent. One whose seq is null isn't sent yet. */
    var messages by mutableStateOf(emptyList<ChatMessage>())
        private set
    /** Deleted just now, and can still come back. */
    var deleted by mutableStateOf<ChatMessage?>(null)
        private set
    private var held: String? = null
    private var undoUntil = 0L
    private var offers = 0
    private var said: String? = null

    /** Said by others while this list was not on screen. What arrives while someone is looking isn't missed. */
    private val missed: List<ChatMessage> get() = household.missed?.let { (from, to) -> unread(messages, household.uid, from).filter { (it.seq ?: 0) <= to } }.orEmpty()
    val firstUnread: String? get() = missed.firstOrNull()?.id
    val unread: Int get() = missed.size

    /** Nobody can be named for a restored message, so nobody can reword it either. */
    fun canEdit(message: ChatMessage) = message.by != null && message.by == household.uid
    fun canDelete(message: ChatMessage) = canEdit(message) || household.uid.let { it != null && it == (household.ownerId ?: household.activeList.ownerId) }

    /** What the list's history says, read again after every change. */
    fun read(all: List<ChatMessage>) { messages = all }
    /** Your own message is what the list scrolls to. */
    fun justSaid(id: String) = id == said

    /** False when there is nothing to send. What the message asks for goes on the shopping list in the same change. */
    fun send(text: String, re: ChatMessage? = null): Boolean {
        if (household.house == null) return false
        val clean = typed(text)
        val line = Item(normalized(clean))
        if (line.name.isEmpty()) return false
        val landing = app.landing(listOf(line), app.items, asMessage = true)
        val claimRows = app.chat.claimRowsFor(line, clean, household.uid, app.items, landing.changes, re?.id)
        val rows = if (claimRows.isNotEmpty()) landing.changes + claimRows else landing.changes
        val op = saying(line.id, clean, re?.id, rows) ?: return false
        said = line.id
        household.caughtUp()
        val put = landing.changes.map(Change::item)
        // One undo takes back both. A message that put nothing on the list is deleted like any other.
        app.update(listOf(line) + put + app.items, landing.changes, if (put.isEmpty()) emptySet() else (put + line).mapTo(HashSet(), Item::id), op = op)
        messages = messages + ChatMessage(line.id, clean, true, household.uid, null, op.getLong("time"), re?.id)
        app.landed(landing, asMessage = true)
        return true
    }

    /** False when nothing changed. */
    fun edit(message: ChatMessage, text: String): Boolean {
        val now = messages.firstOrNull { it.id == message.id } ?: return false
        if (!canEdit(now)) return false
        val op = editing(now, text) ?: return false
        val clean = typed(text)
        app.update(app.items.map { if (it.id == now.id) it.copy(name = normalized(clean)) else it }, emptyList(), op = op)
        messages = messages.map { if (it.id == now.id) it.copy(text = clean, edited = true) else it }
        return true
    }

    /** It is saved at once, and only goes out when it can't be undone any more. */
    fun delete(message: ChatMessage) {
        val now = messages.firstOrNull { it.id == message.id } ?: return
        if (!canDelete(now)) return
        val op = deleting(now)
        // Lets go of the one before.
        app.update(app.items.filterNot { it.id == now.id }, emptyList(), op = op, held = true)
        messages = messages - now
        offerUndo(now, op.getString("id"))
    }
    private fun offerUndo(message: ChatMessage, op: String, wait: Long = app.readingTime()) {
        deleted = message
        held = op
        undoUntil = SystemClock.elapsedRealtime() + wait
        val turn = ++offers
        app.window.decorView.postDelayed({ if (held == op && turn == offers) settle() }, wait)
    }

    /** Keeps a pending delete undo alive across configuration changes (e.g. rotating the phone). */
    fun save(out: Bundle) {
        val op = held ?: return
        val msg = deleted ?: return
        if (undoUntil <= SystemClock.elapsedRealtime()) return
        out.putString("talk.held", op)
        out.putLong("talk.undoUntil", undoUntil)
        out.putString("talk.del.id", msg.id)
        out.putString("talk.del.text", msg.text)
        out.putBoolean("talk.del.said", msg.said)
        out.putString("talk.del.by", msg.by)
        if (msg.seq != null) out.putLong("talk.del.seq", msg.seq)
        out.putLong("talk.del.time", msg.time)
    }

    fun restore(saved: Bundle) {
        val op = saved.getString("talk.held") ?: return
        val remaining = saved.getLong("talk.undoUntil", 0L) - SystemClock.elapsedRealtime()
        if (remaining <= 0L) {
            app.release()
            return
        }
        val id = saved.getString("talk.del.id") ?: return
        val text = saved.getString("talk.del.text") ?: return
        val msg = ChatMessage(
            id = id,
            text = text,
            said = saved.getBoolean("talk.del.said", true),
            by = saved.getString("talk.del.by"),
            seq = if (saved.containsKey("talk.del.seq")) saved.getLong("talk.del.seq") else null,
            time = saved.getLong("talk.del.time", 0L)
        )
        offerUndo(msg, op, remaining)
    }

    fun undoDelete() {
        val op = held ?: return
        val message = deleted ?: return
        forget()
        app.reread({ takeBack(op) }) { back ->
            if (back == false) app.say("too late to undo.")
            // Still held back. Another delete meanwhile has let it go.
            else if (back == null && held == null && household.active) offerUndo(message, op)
        }
    }

    /** The undo line goes away, and the delete goes to the others. */
    fun settle() {
        if (held == null) return
        forget()
        app.release()
    }
    /** For when the app leaves the screen, which lets held changes go by itself. */
    fun forget() { held = null; deleted = null; undoUntil = 0L }

    /** Every change of a message says that it is one, so nobody is told that an item was removed. */
    fun mark(op: JSONObject) {
        val ids = messages.filter { it.said }.mapTo(HashSet()) { it.id }
        op.getJSONArray("rows").objects().filter { it.getString("id") in ids }.forEach { it.put("say", true) }
    }
    fun gone(items: List<Item>) {
        val ids = items.mapTo(HashSet(), Item::id)
        messages = messages.filterNot { it.id in ids }
    }

    /** An empty [emoji] takes yours back. */
    fun react(message: ChatMessage, emoji: String) {
        val me = household.uid ?: return
        val now = messages.firstOrNull { it.id == message.id } ?: return
        if (household.house == null || now.reactions[me].orEmpty() == emoji) return
        app.save(reacting(now, emoji))
        messages = messages.map { if (it.id == now.id) it.copy(reactions = if (emoji.isEmpty()) it.reactions - me else it.reactions + (me to emoji)) else it }
    }
}
