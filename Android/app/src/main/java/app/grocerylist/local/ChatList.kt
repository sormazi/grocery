package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.util.UUID

// A shared list that is used as a chat can have a shopping list in it. Its items are ordinary items of the same list
// that remember the lines they came from, so every version of the app, the browser page and the server handle them as
// they are. Nothing about the chat itself changes.

/** The chat of a shared list and what was made from it, read from the list's history. */
internal class ChatList(
    /** The item ids that came from the chat, and the lines each came from. */
    val made: Map<String, List<String>> = emptyMap(),
    /** Those of [made] that were bought. */
    val bought: Set<String> = emptySet(),
    /** Every line and item in the order it was added, and who added it. Null is this phone, not sent yet. */
    private val said: Map<String, String?> = emptyMap(),
    /** How many had been said when a product was last bought or removed. What was said before that is settled. */
    private val settled: Map<String, Int> = emptyMap(),
    /** What each line already gave, by product. A line can name more than went on the list. */
    private val taken: Set<Pair<String, String>> = emptySet(),
    private val undone: Int = 0
) {
    /** Someone made the list, so new things from the chat are offered one by one from now on. */
    val exists get() = made.isNotEmpty()

    fun with(changes: List<Change>) = ChatList(made + changes.associate { it.item.id to it.from }, bought, said, settled,
        taken + changes.flatMap { new -> new.from.map { it to productKey(new.item.name) } }, undone)

    /** Whether everything a chat line asked for is bought or in the cart. */
    fun isBought(line: String, items: List<Item>): Boolean {
        val from = made.filterValues { line in it }.keys
        val done = items.filter(Item::done).mapTo(HashSet(), Item::id)
        return from.isNotEmpty() && from.any { it in bought || it in done } && items.none { it.id in from && !it.done }
    }

    /** The members talk here, so what is typed is a message, even when it repeats something. */
    fun isTalk(items: List<Item>) = exists || items.map { normalized(it.name) }.let { lines ->
        // A few jokes between the groceries don't make it a chat.
        val talk = chatIn(lines)
        talk.size >= 3 && lines.count { it in talk } * 3 >= lines.size
    }

    /** How many things are still to buy, or lines to read when nobody made a list. */
    fun open(items: List<Item>) = items.count { !it.done && (!exists || it.id in made) }

    /** What there is to shop for: the shopping list, or everything when nobody made one. */
    fun toBuy(items: List<Item>) = items.filter { if (exists) it.id in made else !isChat(it.name) }

    /** What the chat agreed on that is not on the shopping list yet. */
    fun picks(items: List<Item>, me: String?): List<ChatPick> {
        val byId = items.associateBy(Item::id)
        val order = said.keys.withIndex().associate { it.value to it.index }
        val chat = said.keys.mapNotNull { id -> byId[id]?.takeIf { id !in made && !it.done } }.map { Said(it.id, said[it.id] ?: me, it.name) }
        if (!isTalk(items)) return emptyList()
        val listed = items.filter { it.id in made && !it.done }.mapTo(HashSet()) { productKey(it.name) }
        val found = chatPicks(chat).filter { productKey(it.name) !in listed }.mapNotNull { pick ->
            val key = productKey(pick.name)
            val since = settled[key] ?: 0
            pick.copy(lines = pick.lines.filter { (it to key) !in taken && order.getValue(it) >= since }).takeIf { it.lines.isNotEmpty() }
        }
        return if (exists || found.size >= ENOUGH_TO_BUY) found else emptyList()
    }

    /**
     * The changes that put [picks] on the list. Two phones that do this at the same moment give an item the same id, and
     * a list takes each id once. After an undo the ids are new, so that it can be done again.
     */
    fun changes(picks: List<ChatPick>, list: String): List<Change> = picks.map { pick ->
        val id = UUID.nameUUIDFromBytes("$list:${pick.lines.first()}:${productKey(pick.name)}:$undone".toByteArray()).toString()
        Change(Item(normalized(pick.name), false, id), "add", "chat", from = pick.lines)
    }
}

/** Empty for lists on this phone only: they have no history to read, and nobody to chat with. */
internal fun SQLiteDatabase.chatList(): ChatList {
    val made = LinkedHashMap<String, List<String>>()
    val said = LinkedHashMap<String, String?>()
    val names = HashMap<String, String>()
    val settled = HashMap<String, Int>()
    /** Trips by id: what they bought from the chat, and what was settled before. */
    val trips = HashMap<String, List<Pair<String, Int?>>>()
    val bought = HashSet<String>()
    val taken = HashMap<String, List<Pair<String, String>>>()
    var undone = 0
    rawQuery("SELECT payload,actor FROM journal ORDER BY seq IS NULL,seq,rowid", null).use { rows ->
        while (rows.moveToNext()) {
            val op = JSONObject(rows.getString(0))
            val changes = op.optJSONArray("rows")?.objects().orEmpty()
            when (op.getString("kind")) {
                "list", "import" -> for (row in changes) {
                    val id = row.getString("id")
                    when (row.optString("action", "add")) {
                        "add" -> if (id !in said) {
                            said[id] = rows.getString(1)
                            names[id] = row.getString("name")
                            row.optJSONArray("from")?.let { from -> made[id] = List(from.length()) { from.getString(it) }.also { lines -> taken[id] = lines.map { it to productKey(row.getString("name")) } } }
                        }
                        "edit" -> names[id] = row.getString("name")
                        "undo" -> if (made.remove(id) != null) { taken -= id; undone++ }
                        "delete" -> if (id in made) settled[productKey(names[id] ?: continue)] = said.size
                    }
                }
                "buy" -> trips[op.getString("id")] = changes.map { it.getString("id") }.filter { it in made && it !in bought }.map { id ->
                    val key = productKey(names.getValue(id))
                    bought += id
                    (id to settled[key]).also { settled[key] = said.size }
                }
                "undo" -> trips.remove(op.getString("trip"))?.asReversed()?.forEach { (id, before) ->
                    bought -= id
                    val key = productKey(names.getValue(id))
                    if (before == null) settled -= key else settled[key] = before
                }
            }
        }
    }
    return ChatList(made, bought, said, settled, taken.values.flatten().toSet(), undone)
}
