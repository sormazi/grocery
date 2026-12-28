package app.grocerylist.local

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

// More lists for one person. Like the personal list they live only on this phone and in its backups, each in a
// database of its own, with no server row, no members and no journal.

private const val PREFIX = "private-"
private val privateId = Regex("private-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

internal fun isPrivate(id: String?) = id != null && id.startsWith(PREFIX)
/** On the server, with members. The personal list and private lists are not. */
internal val ListSummary.shared get() = id != null && !isPrivate(id)

internal const val PERSONAL_FILE = "memory.db"
internal fun isSharedFile(file: String) = file.startsWith("shared-")
/** Where a list is kept. [user] is only needed for shared lists. */
internal fun listFile(id: String?, user: String?) = if (id == null) PERSONAL_FILE else if (isPrivate(id)) "$id.db" else "shared-$user-$id.db"
/** The private list kept in [file], or null. */
internal fun privateIn(file: String) = file.removeSuffix(".db").takeIf(::isPrivate)

private fun Context.names() = getSharedPreferences("private_lists", 0)
internal fun Context.privateLists(): List<ListSummary> = JSONArray(names().getString("lists", null) ?: "[]").objects()
    .map { ListSummary(it.getString("id"), it.getString("name"), it.getBoolean("temporary"), null) }
internal fun Context.savePrivateLists(lists: List<ListSummary>) = check(names().edit().putString("lists",
    JSONArray(lists.map { JSONObject().put("id", it.id).put("name", it.name).put("temporary", it.temporary) }).toString()).commit())
internal fun newPrivateList(name: String, temporary: Boolean) = ListSummary(PREFIX + UUID.randomUUID(), name, temporary, null, 0)

/** One private list in a backup. */
internal data class PrivateCopy(val id: String, val name: String, val temporary: Boolean, val content: Snapshot) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("temporary", temporary).put("content", content.json())
}

/** Call on [Memory.queue]. */
internal fun Context.privateCopies() = privateLists().map { list ->
    PrivateCopy(list.id!!, list.name, list.temporary, Memory(this, listFile(list.id, null)).use { it.writableDatabase.snapshot() })
}

/** Strict, like the rest of a backup. An id is also a file name, so only our own form is let in. */
internal fun decodePrivate(content: ByteArray): List<PrivateCopy> = damaged {
    JSONObject(String(content)).optJSONArray("private")?.objects().orEmpty().map {
        PrivateCopy(it.getString("id"), it.getString("name"), it.getBoolean("temporary"), snapshotOf(it.getJSONObject("content"))).also { copy ->
            require(privateId.matches(copy.id) && copy.name.isNotBlank())
        }
    }.also { rows -> require(rows.distinctBy(PrivateCopy::id).size == rows.size) }
}

/** Copies that would add something here: a list this phone doesn't have, or more in one it has. Call on [Memory.queue]. */
internal fun Context.missingPrivate(saved: List<PrivateCopy>): List<PrivateCopy> {
    val here = privateLists().map(ListSummary::id)
    return saved.filter { copy ->
        copy.id !in here || Memory(this, listFile(copy.id, null)).use { it.writableDatabase.previewRestore(copy.content).second.changes > 0 }
    }
}

/** Only adds, by the same rules as the personal list. Call on [Memory.queue]. */
internal fun Context.restorePrivate(copies: List<PrivateCopy>) = copies.forEach { copy ->
    val here = privateLists()
    val file = listFile(copy.id, null)
    // What a deleted list left behind must not decide what comes back.
    if (here.none { it.id == copy.id }) deleteDatabase(file)
    Memory(this, file).use { it.writableDatabase.run { restore(copy.content, snapshot()) } }
    if (here.none { it.id == copy.id }) savePrivateLists(here + ListSummary(copy.id, copy.name, copy.temporary, null))
}
