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

private const val COPY_LIMIT = 1_000_000

private fun houseCall(command: String, house: String?, after: Long = 0, ops: JSONArray = JSONArray(), options: JSONObject = JSONObject()) =
    JSONObject().put("options", options).put("command", command).put("house", house).put("after_seq", after).put("ops", ops)

private fun HouseholdState.content() = JSONObject()
    .put("rows", JSONArray(list.map { it.json().put("action", "add").put("source", "restore") }))
    // Copied from a personal list, and still not a reason to suggest them after a restore.
    .put("stock", JSONArray(stock.values.map { it.json().apply { if (it.id in copied) put("copied", true) } }))
    .put("sales", JSONArray(sales.map { (key, it) -> JSONObject().put("row", it.row).put("time", it.time).put("stock", it.stock).put("trip", it.trip)
        .apply { if (key in copiedSales) put("copied", true) } }))

private class Entry(val op: JSONObject, val actor: String?)

/** One list as it is now: what this phone has of it, newer changes from the server, then changes not sent yet. Null when no longer a member. */
private fun current(context: Context, file: String, id: String, server: BackupServer?): JSONObject? {
    val sent = mutableListOf<Entry>()
    val waiting = mutableListOf<Entry>()
    var cursor = 0L
    val cached = context.getDatabasePath(file).exists()
    if (cached) Memory(context, file).use { memory ->
        memory.readableDatabase.rawQuery("SELECT payload,actor,seq FROM journal ORDER BY seq IS NULL,seq,rowid", null).use {
            while (it.moveToNext()) {
                val entry = Entry(JSONObject(it.getString(0)), it.getString(1))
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
            changes.forEach { sent += Entry(it.getJSONObject("payload"), it.getString("actor")) }
            cursor = changes.lastOrNull()?.getLong("seq") ?: break
        } while (cursor < response.getLong("revision"))
    } catch (e: AccountError) { if (!cached) throw e }
    else if (!cached) throw BackupError("connect to the internet to include your shared lists.")
    val known = sent.mapTo(mutableSetOf()) { it.op.getString("id") }
    val state = HouseholdState()
    (sent + waiting.filterNot { it.op.getString("id") in known }).forEach { state.apply(it.op, it.actor) }
    return state.content()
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
        val data = if (copy.data.length > COPY_LIMIT) copy.withoutPurchases().data else copy.data
        // The same id each time, so the server takes it once.
        val op = JSONObject(data).put("kind", "list").put("time", System.currentTimeMillis())
            .put("id", UUID.nameUUIDFromBytes("${copy.id}:$list".toByteArray()).toString())
        if (!server.call("grocery_v2", houseCall("sync", list, ops = JSONArray().put(op))).has("house")) throw AccountError("could not complete request · try again")
        check(prefs.edit().putBoolean("backDone:${copy.id}", true).commit())
    }
}
