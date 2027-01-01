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
    /** What each item was called when it was added, by product. A tap on "i'll get this" holds however it is reworded. */
    private val keys: Map<String, String> = emptyMap(),
    /** Who last tapped "i'll get this" or took it back, by product. */
    private val taps: Map<String, Tap> = emptyMap(),
    /** How many had been said when a product was last bought. Who was getting it is settled then. */
    private val fetched: Map<String, Int> = emptyMap(),
    /** Lines whose writer sent them as a message, also those deleted since. Older ones have to be told by their words. */
    private val sent: Set<String> = emptySet(),
    /** Restored messages (`source = "restore"` and `say = true`), which carry no author. */
    private val restored: Set<String> = emptySet()
) {
    /** [by] is null for this phone when it isn't sent yet. [at] is how many lines had been said. */
    internal class Tap(val by: String?, val on: Boolean, val at: Int)

    /** Someone made the list, so new things from the chat are offered one by one from now on. */
    val exists get() = made.isNotEmpty()

    fun with(changes: List<Change>) = ChatList(made + changes.associate { it.item.id to it.from.orEmpty() }, bought, said, settled,
        taken + changes.flatMap { new -> new.from.orEmpty().map { it to productKey(new.item.name) } },
        keys + changes.associate { it.item.id to productKey(it.item.name) }, taps, fetched, sent, restored)

    /** The product an item on the shopping list is, also after it was bought. */
    fun productOf(id: String): String? = keys[id]

    /** Whether everything a chat line asked for is bought or in the cart. */
    fun isBought(line: String, items: List<Item>): Boolean {
        val from = made.filterValues { line in it }.keys
        val done = items.filter(Item::done).mapTo(HashSet(), Item::id)
        return from.isNotEmpty() && from.any { it in bought || it in done } && items.none { it.id in from && !it.done }
    }

    /** Sent as a message, whatever its words look like. */
    fun isSent(id: String) = id in sent

    /** The members talk here, so what is typed is a message, even when it repeats something. */
    fun isTalk(items: List<Item>) = exists || isConversation(items) || items.let { lines ->
        // A few jokes between the groceries don't make it a chat.
        val talk = chatIn(lines.map { normalized(it.name) })
        val said = lines.filter { isSent(it.id) || normalized(it.name) in talk }
        said.distinctBy { normalized(it.name) }.size >= 3 && said.size * 3 >= lines.size
    }

    /**
     * Shown as messages, which have no checkboxes. So two or more people say things to each other, and that is at least
     * half of what is there: groceries with a few questions between them stay a list. Deleting a message doesn't end it.
     */
    fun isConversation(items: List<Item>) = conversations && (exists || items.filter { isSent(it.id) || isMessage(it.name) }.let { lines ->
        val ever = lines.mapTo(HashSet(), Item::id) + sent
        ever.size >= 3 && lines.size * 2 >= items.size && (ever.mapNotNullTo(HashSet()) { said[it] }.size > 1 || restored.any(ever::contains))
    })

    /** How many things are still to buy, or lines to read when nobody made a list. */
    fun open(items: List<Item>) = items.count { !it.done && (!exists || it.id in made) }

    /** What there is to shop for: the shopping list, or everything when nobody made one. */
    fun toBuy(items: List<Item>) = items.filter { if (exists) it.id in made else !isSent(it.id) && !isChat(it.name) }

    private fun chat(items: List<Item>, me: String?): List<Said> {
        val byId = items.associateBy(Item::id)
        return said.keys.mapNotNull { id -> byId[id]?.takeIf { id !in made && !it.done } }.map { Said(it.id, said[it.id] ?: me, it.name) }
    }

    /** What was said about who gets what. Empty for most lists, which only have things on them. */
    fun read(items: List<Item>, me: String?): Reading = chat(items, me).let { if (maybeClaimed(it)) readChat(it) else Reading() }

    /** Who is getting what: item ids and members. What was said or tapped last counts. */
    fun getters(items: List<Item>, me: String?, reading: Reading = read(items, me)): Map<String, String> {
        if (reading.claims.isEmpty() && taps.isEmpty()) return emptyMap()
        val order = said.keys.withIndex().associate { it.value to it.index }
        val lines = reading.claims.mapTo(HashSet(), Claim::line)
        fun at(claim: Claim) = order.getValue(claim.line)
        return buildMap {
            for (item in items) {
                if (exists && item.id !in made || !exists && item.id in lines) continue
                val names = setOf(this@ChatList.keys[item.id] ?: productKey(item.name), productKey(item.name))
                val since = names.maxOf { fetched[it] ?: 0 }
                fun isAbout(claim: Claim) = claim.key in names || item.id in claim.about
                val claim = reading.claims.filter { isAbout(it) && at(it) >= since }.maxByOrNull(::at)
                val tap = names.mapNotNull(taps::get).maxByOrNull(Tap::at)
                if (tap == null || claim != null && at(claim) >= tap.at) {
                    if (claim != null) put(item.id, claim.by)
                    continue
                }
                val who = (tap.by ?: me)?.takeIf { tap.on } ?: continue
                // Tapped, and then said that it won't work out.
                if (reading.dropped.none { it.by == who && at(it) >= tap.at && (it.key.isEmpty() || isAbout(it)) }) put(item.id, who)
            }
        }
    }

    /** Lines like "i'll get the milk" about something that is on the list. They are said to someone, and not one more thing to buy. */
    fun claimLines(items: List<Item>, reading: Reading): Set<String> {
        if (exists) return emptySet()
        val lines = reading.claims.mapTo(HashSet(), Claim::line)
        val things = items.filter { it.id !in lines }
        return reading.claims.filter { claim -> things.any { it.id in claim.about || productKey(it.name) == claim.key } }.mapTo(HashSet(), Claim::line)
    }

    /** The list as it is right after a tap, before that is saved. */
    fun tapped(item: Item, on: Boolean) = ChatList(made, bought, said, settled, taken, keys,
        taps + ((keys[item.id] ?: productKey(item.name)) to Tap(null, on, said.size)), fetched, sent, restored)

    /** What the chat agreed on that is not on the shopping list yet. */
    fun picks(items: List<Item>, me: String?): List<ChatPick> {
        if (!isTalk(items)) return emptyList()
        val order = said.keys.withIndex().associate { it.value to it.index }
        val chat = chat(items, me)
        val listed = items.filter { it.id in made && !it.done }.mapTo(HashSet()) { productKey(it.name) }
        val found = chatPicks(chat).filter { productKey(it.name) !in listed }.mapNotNull { pick ->
            val key = productKey(pick.name)
            val since = settled[key] ?: 0
            pick.copy(lines = pick.lines.filter { (it to key) !in taken && order.getValue(it) >= since }).takeIf { it.lines.isNotEmpty() }
        }
        // A conversation has no checkboxes, so even one thing needs a way onto the list.
        return if (exists || isConversation(items) || found.size >= ENOUGH_TO_BUY) found else emptyList()
    }

    /** The list with [lines] just said on this phone, before they are saved. [asMessage] is for the ones [Talk] sends. */
    fun hearing(lines: List<Item>, asMessage: Boolean = false) = ChatList(made, bought, said + lines.associate { it.id to null }, settled, taken,
        keys + lines.associate { it.id to productKey(it.name) }, taps, fetched, if (asMessage) sent + lines.map(Item::id) else sent, restored)

    /**
     * What [lines], said just now, put on the shopping list of a conversation, or on one that exists: what they name, and what they agree to.
     * [open] is what was already offered, and stays that way. So does anything that isn't a product we know: "itll say you"
     * can look like one, and nobody checks what goes on the list by itself.
     */
    fun asked(lines: List<Item>, items: List<Item>, me: String?, open: List<ChatPick>): List<ChatPick> {
        if (!exists && !isConversation(items)) return emptyList()
        val new = lines.mapTo(HashSet(), Item::id)
        val before = open.mapTo(HashSet()) { productKey(it.name) }
        return picks(items, me).filter { pick -> isJustAProduct(pick.name) }.filter { pick -> pick.lines.any(new::contains) || productKey(pick.name) !in before }
    }

    /**
     * The changes that put [picks] on the list. Two phones that do this at the same moment give an item the same id, and
     * a list takes each id once. Something that was on the list and no longer is in [items] gets the next id, so that it can
     * be put back. Only this item counts for that: a phone may not have heard yet what happened to the others.
     */
    fun changes(picks: List<ChatPick>, list: String, items: List<Item>): List<Change> = picks.map { pick ->
        val here = items.mapTo(HashSet(), Item::id)
        val id = generateSequence(0) { it + 1 }.map { again ->
            UUID.nameUUIDFromBytes("$list:${pick.lines.first()}:${productKey(pick.name)}:0${if (again == 0) "" else ":$again"}".toByteArray()).toString()
        }.first { it in here || it !in said && it !in made }
        Change(Item(normalized(pick.name), false, id), "add", "chat", from = pick.lines)
    }
}

/** Empty for lists on this phone only: they have no history to read, and nobody to chat with. */
internal fun SQLiteDatabase.chatList(me: String? = null): ChatList {
    val made = LinkedHashMap<String, List<String>>()
    val said = LinkedHashMap<String, String?>()
    val names = HashMap<String, String>()
    val settled = HashMap<String, Int>()
    /** Trips by id: what they bought from the chat, and what was settled before. */
    val trips = HashMap<String, List<Pair<String, Int?>>>()
    val bought = HashSet<String>()
    val taken = HashMap<String, List<Pair<String, String>>>()
    val keys = HashMap<String, String>()
    val taps = HashMap<String, ChatList.Tap>()
    val fetched = HashMap<String, Int>()
    val sent = HashSet<String>()
    val restored = HashSet<String>()
    /** What a trip settled about who gets what, so undoing it brings that back. */
    val before = HashMap<String, List<Triple<String, Int?, ChatList.Tap?>>>()
    rawQuery("SELECT payload,actor,seq FROM journal ORDER BY seq IS NULL,seq,rowid", null).use { rows ->
        while (rows.moveToNext()) {
            val op = JSONObject(rows.getString(0))
            val changes = op.optJSONArray("rows")?.objects().orEmpty()
            when (op.getString("kind")) {
                "list", "import" -> for (row in changes) {
                    val id = row.getString("id")
                    when (row.optString("action", "add")) {
                        "add" -> if (id !in said) {
                            val isRestored = row.optString("source") == RESTORED
                            said[id] = rows.getString(1) ?: me.takeIf { rows.isNull(2) && !isRestored }
                            names[id] = row.getString("name")
                            if (row.optBoolean("say")) {
                                sent += id
                                if (isRestored) restored += id
                            }
                            keys[id] = productKey(row.getString("name"))
                            row.optJSONArray("from")?.let { from -> made[id] = List(from.length()) { from.getString(it) }.also { lines -> taken[id] = lines.map { it to productKey(row.getString("name")) } } }
                        }
                        "edit" -> names[id] = row.getString("name")
                        // Versions from before this skip them.
                        "claim", "unclaim" -> taps[keys[id] ?: continue] = ChatList.Tap(rows.getString(1), row.getString("action") == "claim", said.size)
                        "undo" -> if (made.remove(id) != null) taken -= id
                        "delete" -> if (id in made) settled[productKey(names[id] ?: continue)] = said.size
                    }
                }
                "buy" -> {
                    before[op.getString("id")] = changes.mapNotNull { keys[it.getString("id")] }.distinct().map { key ->
                        Triple(key, fetched[key], taps.remove(key)).also { fetched[key] = said.size }
                    }
                    trips[op.getString("id")] = changes.map { it.getString("id") }.filter { it in made && it !in bought }.map { id ->
                        val key = productKey(names.getValue(id))
                        bought += id
                        (id to settled[key]).also { settled[key] = said.size }
                    }
                }
                "undo" -> {
                    before.remove(op.getString("trip"))?.forEach { (key, since, tap) ->
                        if (since == null) fetched -= key else fetched[key] = since
                        if (tap != null) taps.putIfAbsent(key, tap)
                    }
                    trips.remove(op.getString("trip"))?.asReversed()?.forEach { (id, earlier) ->
                        bought -= id
                        val key = productKey(names.getValue(id))
                        if (earlier == null) settled -= key else settled[key] = earlier
                    }
                }
            }
        }
    }
    return ChatList(made, bought, said, settled, taken.values.flatten().toSet(), keys, taps, fetched, sent, restored)
}
