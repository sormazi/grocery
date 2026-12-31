package app.grocerylist.local

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

// Shared lists inside a backup. They live on the server and come back by signing in. A copy is for when that no longer works.

/** [data] holds rows, stock and sales the way a list change does, so any version can replay it. */
internal data class ListCopy(val id: String, val name: String, val temporary: Boolean, val data: String) {
    fun withoutPurchases() = copy(data = JSONObject(data).put("sales", JSONArray()).toString())
}

/** The server refuses a change a little above this. */
private const val COPY_LIMIT = 1_000_000

private fun houseCall(command: String, house: String?, after: Long = 0, ops: JSONArray = JSONArray(), options: JSONObject = JSONObject()) =
    JSONObject().put("options", options).put("command", command).put("house", house).put("after_seq", after).put("ops", ops)

/** Messages come from the conversation, because an older app may have bought one off the list. Newest first, like every change. */
private fun HouseholdState.content(conversation: List<ChatMessage>) = JSONObject()
    .put("rows", JSONArray(rows(conversation).map { it.put("action", "add").put("source", RESTORED) }))
    // Copied from a personal list, and still not a reason to suggest them after a restore.
    .put("stock", JSONArray(stock.values.map { it.json().apply { if (it.id in copied) put("copied", true) } }))
    .put("sales", JSONArray(sales.map { (key, it) -> JSONObject().put("row", it.row).put("time", it.time).put("stock", it.stock).put("trip", it.trip)
        .apply { if (key in copiedSales) put("copied", true) } }))

private fun HouseholdState.rows(conversation: List<ChatMessage>): List<JSONObject> {
    val messages = conversation.filter(ChatMessage::said).asReversed()
    val shown = messages.mapTo(HashSet(), ChatMessage::id)
    val kept = conversation.mapTo(HashSet(), ChatMessage::id)
    val rest = ArrayDeque(messages)
    fun ChatMessage.saved() = Item(normalized(text), false, id).json().put("say", true).put("text", text).put("at", time)
    return buildList {
        for (item in list) {
            // Deleted, and back only because an older app bought it and undid that. It must not come back as an item.
            if (item.id in said && item.id !in kept) continue
            if (item.id !in shown) { add(item.json()); continue }
            // Those that are not on the list any more go where they were.
            while (rest.isNotEmpty() && rest.first().id != item.id) add(rest.removeFirst().saved())
            rest.removeFirstOrNull()?.let { add(it.saved().put("done", item.done)) }
        }
        rest.forEach { add(it.saved()) }
    }
}

private class Entry(val op: JSONObject, val actor: String?, val seq: Long? = null, val at: Long? = null)

/** One list as it is now: what this phone has of it, newer changes from the server, then changes not sent yet. Null when no longer a member. */
private fun current(context: Context, file: String, id: String, server: BackupServer?): JSONObject? {
    val sent = mutableListOf<Entry>()
    val waiting = mutableListOf<Entry>()
    var cursor = 0L
    val cached = context.getDatabasePath(file).exists()
    if (cached) Memory(context, file).use { memory ->
        memory.readableDatabase.rawQuery("SELECT payload,actor,seq,at FROM journal ORDER BY seq IS NULL,seq,rowid", null).use {
            while (it.moveToNext()) {
                val entry = Entry(JSONObject(it.getString(0)), it.getString(1), at = if (it.isNull(3)) null else it.getLong(3))
                if (it.isNull(2)) waiting += entry else { sent += entry; cursor = it.getLong(2) }
            }
        }
    }
    // The phone's own copy is left alone: the screen would not notice a change made behind it.
    if (server != null) try {
        do {
            val response = server.call("grocery_v2", houseCall("sync", id, cursor))
            if (!response.has("house")) return null
            val changes = response.getJSONArray("changes").objects()
            changes.forEach { sent += Entry(it.getJSONObject("payload"), it.getString("actor"), at = it.optLong("at").takeIf { at -> at > 0 }) }
            cursor = changes.lastOrNull()?.getLong("seq") ?: break
        } while (cursor < response.getLong("revision"))
    } catch (e: AccountError) { if (!cached) throw e }
    else if (!cached) throw BackupError("connect to the internet to include your shared lists.")
    val known = sent.mapTo(mutableSetOf()) { it.op.getString("id") }
    val state = HouseholdState()
    val conversation = Conversation(null)
    (sent + waiting.filterNot { it.op.getString("id") in known }).forEach {
        state.apply(it.op, it.actor)
        conversation.apply(it.op, it.actor, null, it.at)
    }
    return state.content(conversation.all)
}

/** Every shared list of the signed-in account. Blocks: call it on [Household.network]. Without [server], only what is on this phone. */
internal fun sharedCopies(context: Context, server: BackupServer?): List<ListCopy> {
    val house = context.getSharedPreferences("house", Context.MODE_PRIVATE)
    val user = house.getString("uid", null) ?: return emptyList()
    val listed = try { server?.call("grocery_v2", houseCall("status", null))?.optJSONArray("lists") } catch (_: AccountError) { null }
    return summaries((listed ?: house.getString("lists", null) ?: "[]").toString()).mapNotNull { list ->
        val id = list.id ?: return@mapNotNull null
        current(context, "shared-$user-$id.db", id, server)?.let { ListCopy(id, list.name, list.temporary, it.toString()) }
    }
}

/** For a backup file. Without a connection, what this phone already has is enough. */
internal fun sharedCopiesForFile(context: Context): List<ListCopy> {
    val api = CloudBackup.server?.invoke(context) ?: HouseApi(context).takeIf { it.configured }
    return try { sharedCopies(context, api) } catch (_: IOException) { sharedCopies(context, null) }
}

private fun house(context: Context) = context.getSharedPreferences("house", Context.MODE_PRIVATE)
internal fun listsHere(context: Context): Set<String> =
    summaries(house(context).getString("lists", null) ?: "[]").mapNotNullTo(mutableSetOf(), ListSummary::id)

/** Lists of a backup that this account is not in, except those already brought back as a new list. */
internal fun missingLists(context: Context, saved: List<ListCopy>): List<ListCopy> {
    val here = listsHere(context)
    val prefs = house(context)
    return saved.filter { it.id !in here && !(prefs.getBoolean("backDone:${it.id}", false) && prefs.getString("back:${it.id}", null) in here) }
}

private const val PART_ROWS = 500
private const val PART_LETTERS = 500_000

/** A long conversation doesn't fit in one change. The oldest rows go first, and home and purchases with them. */
internal fun parts(data: JSONObject): List<JSONObject> {
    val rows = data.getJSONArray("rows").objects().asReversed()
    if (rows.size <= PART_ROWS && data.toString().length <= PART_LETTERS) return listOf(data)
    val parts = mutableListOf(mutableListOf<JSONObject>())
    var letters = 0
    for (row in rows) {
        val size = row.toString().length
        letters += size
        if (parts.last().size == PART_ROWS || letters > PART_LETTERS && parts.last().isNotEmpty()) { parts += mutableListOf<JSONObject>(); letters = size }
        parts.last() += row
    }
    val rest = JSONObject(data.toString()).put("rows", JSONArray())
    if (rest.toString().length > COPY_LIMIT) rest.put("sales", JSONArray())
    return listOf(rest) + parts.filter { it.isNotEmpty() }.map { JSONObject().put("rows", JSONArray(it.asReversed())) }
}

/** Creates a new list from each copy. A second try continues with the same new list instead of making another. */
internal fun bringBack(context: Context, server: BackupServer, copies: List<ListCopy>) {
    val prefs = house(context)
    val here = summaries(server.call("grocery_v2", houseCall("status", null)).getJSONArray("lists").toString()).map(ListSummary::id)
    for (copy in copies) {
        val list = prefs.getString("back:${copy.id}", null)?.takeIf { it in here }
            ?: server.call("grocery_v2", houseCall("create", null,
                options = JSONObject().put("name", copy.name).put("temporary", copy.temporary))).getString("house").also {
                check(prefs.edit().putString("back:${copy.id}", it).remove("backDone:${copy.id}").commit())
            }
        for ((part, content) in parts(JSONObject(copy.data)).withIndex()) {
            // The same ids each time, so the server takes each part once. The first is the one that versions before this gave the whole copy.
            // The others go by what is in them, because a second try can be with a newer copy.
            val key = if (part == 0) "" else ":${UUID.nameUUIDFromBytes(content.toString().toByteArray())}"
            val op = content.put("kind", "list").put("time", System.currentTimeMillis())
                .put("id", UUID.nameUUIDFromBytes("${copy.id}:$list$key".toByteArray()).toString())
            if (!server.call("grocery_v2", houseCall("sync", list, ops = JSONArray().put(op))).has("house")) throw AccountError("could not complete request · try again")
        }
        check(prefs.edit().putBoolean("backDone:${copy.id}", true).commit())
    }
}
