package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.util.UUID

// A shared list that is used as a chat can have a shopping list in it. Its items are ordinary items of the same list
// that remember the lines they came from, so every version of the app, the browser page and the server handle them as
// they are. Nothing about the chat itself changes.

/** Who holds an item: either a member UUID or a browser guest (told apart by guest id, never by name). */
internal data class ClaimHolder(val member: String? = null, val guest: String? = null, val name: String? = null) {
    val isGuest get() = guest != null
    /** Key used for counting how many items someone is getting. */
    val key: String get() = guest?.let { "$GUEST:$it" } ?: member.orEmpty()
}

/** RFC 003: 1..24 characters after trimming, no control characters, none of / : @ < >. Anything else is no name. */
internal fun validGuestName(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.length in 1..24 } ?: return null
    return trimmed.takeIf { it.none { c -> c.isISOControl() || c in "/:@<>" } }
}

/** A single claim or unclaim row on a specific item or line id, in journal order. */
internal class IdTap(val order: Int, val on: Boolean, val holder: ClaimHolder?)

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
    /** What each item was called when it was added, by product. */
    private val keys: Map<String, String> = emptyMap(),
    /** Earlier ids each item links back to via `was` and `from` (first add of each id only). */
    private val links: Map<String, Set<String>> = emptyMap(),
    /** Every `claim` and `unclaim` row by target item/line id, in journal order. */
    private val idTaps: Map<String, List<IdTap>> = emptyMap(),
    /** Monotonic order counter so local taps sort after earlier journal rows. */
    private val tapClock: Int = 0,
    /** Lines whose writer sent them as a message, also those deleted since. Older ones have to be told by their words. */
    private val sent: Set<String> = emptySet(),
    /** Restored messages (`source = "restore"` and `say = true`), which carry no author. */
    private val restored: Set<String> = emptySet(),
    /** Message lines whose own change already carried an explicit claim/unclaim row (not read again by readChat). */
    private val ownClaimLines: Set<String> = emptySet(),
    /** Guest author info for added items/lines, by id (only for GUEST actor). */
    private val guestAuthors: Map<String, Pair<String, String?>> = emptyMap()
) {
    /** Someone made the list, so new things from the chat are offered one by one from now on. */
    val exists get() = made.isNotEmpty()

    /** Guest author `(guestId, validName)` for an item/line id, if added by a browser guest. */
    fun guestAuthor(id: String): Pair<String, String?>? = guestAuthors[id]

    fun with(changes: List<Change>): ChatList {
        val newLinks = changes.associate { change ->
            val earlier = buildSet {
                change.was?.takeIf { it.isNotEmpty() }?.let(::add)
                change.from?.let(::addAll)
            }
            change.item.id to earlier
        }.filterValues { it.isNotEmpty() }
        return ChatList(
            made + changes.associate { it.item.id to it.from.orEmpty() },
            bought, said, settled,
            taken + changes.flatMap { new -> new.from.orEmpty().map { it to productKey(new.item.name) } },
            keys + changes.associate { it.item.id to productKey(it.item.name) },
            links + newLinks, idTaps, tapClock, sent, restored, ownClaimLines, guestAuthors
        )
    }

    /** Cycle-safe transitive closure of [id] through `was` and `from` links. */
    private fun reach(id: String): Set<String> {
        val visited = HashSet<String>()
        val stack = ArrayDeque<String>()
        stack.add(id)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (!visited.add(cur)) continue
            links[cur]?.forEach { earlier -> if (earlier !in visited) stack.add(earlier) }
        }
        return visited
    }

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

    internal fun chat(items: List<Item>, me: String?): List<Said> {
        val byId = items.associateBy(Item::id)
        return said.keys.mapNotNull { id -> byId[id]?.takeIf { id !in made && !it.done } }.map { Said(it.id, said[it.id] ?: me, it.name) }
    }

    /** What was said about who gets what. Lines that already carry an explicit claim row are skipped. */
    fun read(items: List<Item>, me: String?): Reading =
        chat(items, me).filter { it.id !in ownClaimLines }.let { if (maybeClaimed(it)) readChat(it) else Reading() }

    /**
     * Who is holding each open item (by item id, NOT by product), following `was` and `from` links.
     * A claim by someone no longer in [members] (when non-null) does not count.
     * An explicit `claim`/`unclaim` row wins over a `readChat` reading of the same line.
     */
    fun holders(
        items: List<Item>,
        me: String?,
        reading: Reading = read(items, me),
        members: Set<String>? = null
    ): Map<String, ClaimHolder> {
        if (reading.claims.isEmpty() && idTaps.isEmpty()) return emptyMap()
        val order = said.keys.withIndex().associate { it.value to it.index }
        val lines = reading.claims.mapTo(HashSet(), Claim::line)
        fun at(claim: Claim) = order[claim.line] ?: -1
        return buildMap {
            for (item in items) {
                if (!exists && item.id in lines) continue
                val reachable = reach(item.id)
                val lastTap = reachable.asSequence()
                    .flatMap { idTaps[it].orEmpty().asSequence() }
                    .filter { tap ->
                        if (!tap.on) true
                        else {
                            val h = tap.holder ?: return@filter false
                            h.isGuest || members == null || h.member in members
                        }
                    }
                    .maxByOrNull(IdTap::order)
                // Explicit rows take priority over older readChat inferences for the same item/line.
                val names = setOf(this@ChatList.keys[item.id] ?: productKey(item.name), productKey(item.name))
                val inferred = reading.claims
                    .filter { claim ->
                        (claim.key in names || item.id in claim.about || claim.line in reachable) &&
                            (members == null || claim.by in members)
                    }
                    .maxByOrNull(::at)
                if (lastTap != null) {
                    if (lastTap.on && lastTap.holder != null) put(item.id, lastTap.holder)
                    continue
                }
                if (inferred != null) {
                    put(item.id, ClaimHolder(member = inferred.by))
                }
            }
        }
    }

    /** String-keyed view of [holders] (member UUID, or `"$GUEST:$guestId"` for browser guests). */
    fun getters(
        items: List<Item>,
        me: String?,
        reading: Reading = read(items, me),
        members: Set<String>? = null
    ): Map<String, String> = holders(items, me, reading, members).mapValues { it.value.key }

    /** Lines like "i'll get the milk" about something that is on the list. They are said to someone, and not one more thing to buy. */
    fun claimLines(items: List<Item>, reading: Reading): Set<String> {
        if (exists) return emptySet()
        val lines = reading.claims.mapTo(HashSet(), Claim::line)
        val things = items.filter { it.id !in lines }
        return reading.claims.filter { claim -> things.any { it.id in claim.about || productKey(it.name) == claim.key } }.mapTo(HashSet(), Claim::line)
    }

    /** The list as it is right after a tap on [item], before that is saved. */
    fun tapped(item: Item, on: Boolean, me: String? = null): ChatList {
        val next = tapClock + 1
        val tap = IdTap(next, on, if (on) ClaimHolder(member = me) else null)
        return ChatList(
            made, bought, said, settled, taken, keys, links,
            idTaps + (item.id to (idTaps[item.id].orEmpty() + tap)),
            next, sent, restored, ownClaimLines, guestAuthors
        )
    }

    /**
     * If [line] claims something (e.g. "i'll get the wine"), builds the explicit `claim` row
     * to append to the same change AFTER any `add` row of that item.
     * Targets: (1) an item being added in [adding], (2) an open item matching the claim,
     * (3) an earlier chat line matching the claim, or (4) [line] itself when none exists yet.
     */
    fun claimRowFor(line: Item, text: String, me: String?, items: List<Item>, adding: List<Change>): Change? {
        val claim = readChat(chat(items, me) + Said(line.id, me, text)).claims.firstOrNull { it.line == line.id } ?: return null
        val target = adding.firstOrNull { productKey(it.item.name) == claim.key }?.item
            ?: items.firstOrNull { (!exists || it.id in made) && !it.done && (it.id in claim.about || productKey(it.name) == claim.key) }
            ?: items.firstOrNull { !it.done && productKey(it.name) == claim.key }
            ?: line
        return Change(target, "claim", "chat")
    }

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
    fun hearing(lines: List<Item>, asMessage: Boolean = false) = ChatList(
        made, bought, said + lines.associate { it.id to null }, settled, taken,
        keys + lines.associate { it.id to productKey(it.name) }, links, idTaps, tapClock,
        if (asMessage) sent + lines.map(Item::id) else sent, restored, ownClaimLines, guestAuthors
    )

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
    val links = HashMap<String, MutableSet<String>>()
    val idTaps = HashMap<String, MutableList<IdTap>>()
    var tapOrder = 0
    val sent = HashSet<String>()
    val restored = HashSet<String>()
    val ownClaimLines = HashSet<String>()
    val guestAuthors = HashMap<String, Pair<String, String?>>()
    rawQuery("SELECT payload,actor,seq FROM journal ORDER BY seq IS NULL,seq,rowid", null).use { rows ->
        while (rows.moveToNext()) {
            val op = JSONObject(rows.getString(0))
            val actor = rows.getString(1)
            val guestObj = op.optJSONObject("guest")
            val changes = op.optJSONArray("rows")?.objects().orEmpty()
            val opHasClaim = changes.any { it.optString("action", "add") in setOf("claim", "unclaim") }
            when (op.getString("kind")) {
                "list", "import" -> for (row in changes) {
                    val id = row.getString("id")
                    when (row.optString("action", "add")) {
                        "add" -> if (id !in said) {
                            val isRestored = row.optString("source") == RESTORED
                            said[id] = actor ?: me.takeIf { rows.isNull(2) && !isRestored }
                            names[id] = row.getString("name")
                            if (row.optBoolean("say")) {
                                sent += id
                                if (isRestored) restored += id
                                if (opHasClaim) ownClaimLines += id
                            }
                            if (actor == GUEST && guestObj != null) {
                                val gId = guestObj.optString("id")
                                val gName = validGuestName(guestObj.opt("name") as? String)
                                if (gId.isNotEmpty()) guestAuthors[id] = gId to gName
                            }
                            keys[id] = productKey(row.getString("name"))
                            val earlier = links.getOrPut(id) { LinkedHashSet() }
                            (row.opt("was") as? String)?.takeIf { it.isNotEmpty() }?.let(earlier::add)
                            row.optJSONArray("from")?.let { from ->
                                val list = List(from.length()) { from.getString(it) }
                                earlier.addAll(list)
                                made[id] = list
                                taken[id] = list.map { it to productKey(row.getString("name")) }
                            }
                        }
                        "edit" -> names[id] = row.getString("name")
                        // Claims are recorded by target id in journal order, never by product.
                        "claim", "unclaim" -> {
                            val isClaim = row.getString("action") == "claim"
                            val holder = when {
                                !isClaim -> null
                                actor == GUEST -> {
                                    val gId = guestObj?.optString("id").orEmpty()
                                    val gName = validGuestName(guestObj?.opt("name") as? String)
                                    ClaimHolder(guest = gId, name = gName)
                                }
                                else -> ClaimHolder(member = actor ?: me)
                            }
                            idTaps.getOrPut(id) { ArrayList() }.add(IdTap(++tapOrder, isClaim, holder))
                        }
                        "undo" -> if (made.remove(id) != null) taken -= id
                        "delete" -> if (id in made) settled[productKey(names[id] ?: continue)] = said.size
                    }
                }
                "buy" -> {
                    trips[op.getString("id")] = changes.map { it.getString("id") }.filter { it in made && it !in bought }.map { id ->
                        val key = productKey(names.getValue(id))
                        bought += id
                        (id to settled[key]).also { settled[key] = said.size }
                    }
                }
                "undo" -> {
                    trips.remove(op.getString("trip"))?.asReversed()?.forEach { (id, earlier) ->
                        bought -= id
                        val key = productKey(names.getValue(id))
                        if (earlier == null) settled -= key else settled[key] = earlier
                    }
                }
            }
        }
    }
    return ChatList(made, bought, said, settled, taken.values.flatten().toSet(), keys, links, idTaps, tapOrder, sent, restored, ownClaimLines, guestAuthors)
}
