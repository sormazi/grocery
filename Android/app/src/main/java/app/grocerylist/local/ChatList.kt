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
    /** Every `claim` and `unclaim` row by target item/line id, in unified journal order. */
    private val idTaps: Map<String, List<IdTap>> = emptyMap(),
    /** Unified journal order for every `add` row (same clock as [idTaps]). */
    private val saidOrder: Map<String, Int> = emptyMap(),
    /** Monotonic order counter so local taps and additions sort after earlier journal rows. */
    private val tapClock: Int = 0,
    /** Lines whose writer sent them as a message, also those deleted since. Older ones have to be told by their words. */
    private val sent: Set<String> = emptySet(),
    /** Restored messages (`source = "restore"` and `say = true`), which carry no author. */
    private val restored: Set<String> = emptySet(),
    /** Message lines whose own change already carried an explicit claim/unclaim row (not read again by readChat). */
    private val ownClaimLines: Set<String> = emptySet(),
    /** Guest author info for added items/lines, by id (only for GUEST actor). */
    private val guestAuthors: Map<String, Pair<String, String?>> = emptyMap(),
    /** Messages that carry a valid plan, also ones deleted since. Nobody can claim one of these. */
    val plans: Set<String> = emptySet()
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
        var nextOrder = tapClock
        val newOrder = changes.associate { it.item.id to ++nextOrder }
        return ChatList(
            made + changes.associate { it.item.id to it.from.orEmpty() },
            bought, said, settled,
            taken + changes.flatMap { new -> new.from.orEmpty().map { it to productKey(new.item.name) } },
            keys + changes.associate { it.item.id to productKey(it.item.name) },
            links + newLinks, idTaps, saidOrder + newOrder, nextOrder, sent, restored, ownClaimLines, guestAuthors, plans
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
     * Explicit `claim`/`unclaim` rows and older `readChat` claims/drops share one journal order.
     * A reading counts only when the line (or a line it is about) is in the item's `from`/`was` chain,
     * or when the item was already open when the line was said.
     * A claim by someone no longer in [members] (when non-null) does not count.
     * Answers for every open item (matching SQL `grocery_claims`). Use [getters] for what is shown on the paper.
     */
    fun holders(
        items: List<Item>,
        me: String?,
        reading: Reading = read(items, me),
        members: Set<String>? = null
    ): Map<String, ClaimHolder> {
        if (reading.claims.isEmpty() && reading.dropped.isEmpty() && idTaps.isEmpty()) return emptyMap()
        val lines = reading.claims.mapTo(HashSet(), Claim::line)
        fun orderOf(lineId: String) = saidOrder[lineId] ?: -1
        fun appliesTo(claim: Claim, item: Item, reachable: Set<String>): Boolean {
            if (claim.line in reachable) return true
            val names = setOf(keys[item.id] ?: productKey(item.name), productKey(item.name))
            val itemOrd = saidOrder[item.id] ?: Int.MAX_VALUE
            val claimOrd = orderOf(claim.line)
            return claimOrd > itemOrd && (claim.key in names || item.id in claim.about)
        }
        return buildMap {
            for (item in items) {
                if (!exists && item.id in lines) continue
                val reachable = reach(item.id)
                val events = mutableListOf<Triple<Int, Boolean, ClaimHolder?>>()
                for (id in reachable) {
                    // A claim on the plan message itself would take all its things. It is ignored while plans are shown.
                    if (id in plans && planMealOn()) continue
                    for (tap in idTaps[id].orEmpty()) {
                        if (!tap.on) {
                            events += Triple(tap.order, false, null)
                        } else {
                            val h = tap.holder ?: continue
                            if (h.isGuest || members == null || h.member in members) {
                                events += Triple(tap.order, true, h)
                            }
                        }
                    }
                }
                for (claim in reading.claims) {
                    if (members != null && claim.by !in members) continue
                    if (appliesTo(claim, item, reachable)) {
                        events += Triple(orderOf(claim.line), true, ClaimHolder(member = claim.by))
                    }
                }
                if (events.isEmpty()) continue
                // Replay in unified journal order (explicit taps win ties against readings of the same line).
                var current: ClaimHolder? = null
                var currentOrder = Int.MIN_VALUE
                val ordered = events.sortedBy { it.first }
                for ((ord, on, holder) in ordered) {
                    current = if (on) holder else null
                    currentOrder = ord
                }
                val winner = current ?: continue
                // A later backing-out line from the current holder frees the item.
                val winnerBy = winner.member
                val droppedAfter = winnerBy != null && reading.dropped.any { drop ->
                    if (drop.by != winnerBy) return@any false
                    val dropOrd = orderOf(drop.line)
                    if (dropOrd < currentOrder) return@any false
                    val names = setOf(this@ChatList.keys[item.id] ?: productKey(item.name), productKey(item.name))
                    drop.key.isEmpty() || drop.key in names || item.id in drop.about || drop.about.any { it in reachable }
                }
                if (!droppedAfter) put(item.id, winner)
            }
        }
    }

    /** String-keyed view of [holders] for the shopping list / screen (skips chat lines once a list exists). */
    fun getters(
        items: List<Item>,
        me: String?,
        reading: Reading = read(items, me),
        members: Set<String>? = null
    ): Map<String, String> = holders(items, me, reading, members)
        .filterKeys { !exists || it in made }
        .mapValues { it.value.key }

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
            saidOrder, next, sent, restored, ownClaimLines, guestAuthors, plans
        )
    }

    /**
     * Explicit `claim` / `unclaim` rows to append to the same change when [me] writes [line].
     * - Claims are read from `chat(items, me) + line` ONLY (never polluting "it" with held items).
     *   Emits one `claim` row per claim whose `by == me`, after any `add` row of the item.
     * - Backing out ("actually i can't", "i can't get the wine", "i can't make it") matches against
     *   what [holders] says [me] holds, in a separate read so held items never affect claim targets.
     *   "actually i can't" frees what [me] took last (including tapped items); "i can't make it"
     *   frees everything [me] holds.
     */
    fun claimRowsFor(line: Item, text: String, me: String?, items: List<Item>, adding: List<Change>, re: String? = null): List<Change> {
        if (me == null) return emptyList()
        // "i'll get this" as a reply to a plan claims nothing. pick something is the way.
        if (planMealOn() && re != null && re in plans && normalized(text).replace("'", "").replace("’", "") in setOf("ill get this", "i will get this")) return emptyList()
        val chatLines = chat(items, me)
        val clauses = if (Regex("\\b(?:but|however)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            text.split(Regex("\\b(?:but|however)\\b", RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.isNotEmpty() }
        } else listOf(text)
        val claimReading = readChat(chatLines + clauses.map { Said(line.id, me, it) })
        val out = mutableListOf<Change>()
        val claimedIds = HashSet<String>()
        for (claim in claimReading.claims) {
            if (claim.line != line.id || claim.by != me) continue
            val target = adding.firstOrNull { productKey(it.item.name) == claim.key }?.item
                ?: items.firstOrNull { (!exists || it.id in made) && !it.done && (it.id in claim.about || productKey(it.name) == claim.key) }
                ?: items.firstOrNull { !it.done && productKey(it.name) == claim.key }
                ?: line
            if (planMealOn() && target.id in plans) continue
            if (claimedIds.add(target.id)) out += Change(target, "claim", "chat")
        }

        // For backing out, read drops against held items (paper items only once a list exists),
        // without affecting claimReading.
        val currentHolders = holders(items, me)
        val myHeldItems = items.filter { !it.done && (!exists || it.id in made) && currentHolders[it.id]?.member == me }
        val drops = if (myHeldItems.isNotEmpty()) {
            // Order held items by when they were last claimed so "actually i can't" frees the latest one.
            val orderedHeld = myHeldItems.sortedBy { item ->
                val reachable = reach(item.id)
                val lastTapOrder = reachable.asSequence()
                    .flatMap { idTaps[it].orEmpty().asSequence() }
                    .filter { it.on && it.holder?.member == me }
                    .maxOfOrNull(IdTap::order) ?: -1
                val lastSayOrder = saidOrder[item.id] ?: -1
                maxOf(lastTapOrder, lastSayOrder)
            }
            val syntheticHeld = orderedHeld.map { Said(it.id, me, "i'll get ${it.name}") }
            // Include the real chat lines after syntheticHeld so "i can't get it" after Maya asks for
            // milk resolves to milk (which you don't hold -> frees nothing), while "i can't make it"
            // still has an empty key and frees everything you hold.
            val realDrops = claimReading.dropped.filter { it.line == line.id && it.by == me }
            val dropRead = readChat(syntheticHeld + chatLines + clauses.map { Said(line.id, me, it) }).dropped
                .filter { it.line == line.id && it.by == me }
            if (realDrops.any { it.key.isNotEmpty() } && realDrops.none { d ->
                    myHeldItems.any { item ->
                        val names = setOf(this@ChatList.keys[item.id] ?: productKey(item.name), productKey(item.name))
                        d.key in names || item.id in d.about || d.about.any { it in reach(item.id) }
                    }
                }
            ) emptyList()
            else {
                // If the last thing someone else asked for is something you don't hold,
                // a nameless back-out (except "i can't make it", key empty) frees nothing.
                val lastFromOther = chatLines.lastOrNull { it.by != null && it.by != me }
                val lastOtherKey = lastFromOther?.let { other ->
                    readChat(listOf(other)).picks.lastOrNull()?.let { productKey(it.name) }
                }
                val otherIsUnheld = lastOtherKey != null && myHeldItems.none { item ->
                    productKey(item.name) == lastOtherKey || (this@ChatList.keys[item.id] ?: productKey(item.name)) == lastOtherKey
                }
                dropRead.filter { d ->
                    if (d.key.isEmpty()) true // "i can't make it" always frees everything
                    else if (!otherIsUnheld) true
                    else clauses.any { c -> d.key in normalized(c) }
                }
            }
        } else emptyList()

        if (drops.isNotEmpty()) {
            val released = HashSet<String>()
            for (drop in drops) {
                for (item in myHeldItems) {
                    if (item.id in released) continue
                    val names = setOf(this@ChatList.keys[item.id] ?: productKey(item.name), productKey(item.name))
                    val matches = drop.key.isEmpty() || drop.key in names || item.id in drop.about || drop.about.any { it in reach(item.id) }
                    if (matches) {
                        released += item.id
                        out += Change(item, "unclaim", "chat")
                    }
                }
            }
        }
        return out
    }

    /** Convenience wrapper for single claim row targeting tests. */
    fun claimRowFor(line: Item, text: String, me: String?, items: List<Item>, adding: List<Change>): Change? =
        claimRowsFor(line, text, me, items, adding).firstOrNull { it.action == "claim" }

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
    fun hearing(lines: List<Item>, asMessage: Boolean = false): ChatList {
        var nextOrder = tapClock
        val newOrder = lines.associate { it.id to ++nextOrder }
        return ChatList(
            made, bought, said + lines.associate { it.id to null }, settled, taken,
            keys + lines.associate { it.id to productKey(it.name) }, links, idTaps, saidOrder + newOrder, nextOrder,
            if (asMessage) sent + lines.map(Item::id) else sent, restored, ownClaimLines, guestAuthors, plans
        )
    }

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
    val saidOrder = HashMap<String, Int>()
    var entryOrder = 0
    val sent = HashSet<String>()
    val restored = HashSet<String>()
    val ownClaimLines = HashSet<String>()
    val guestAuthors = HashMap<String, Pair<String, String?>>()
    val plans = HashMap<String, Plan>()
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
                            planOf(row)?.let { plans[id] = it }
                            val isRestored = row.optString("source") == RESTORED
                            said[id] = actor ?: me.takeIf { rows.isNull(2) && !isRestored }
                            saidOrder[id] = ++entryOrder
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
                        "edit" -> {
                            names[id] = row.getString("name")
                            plans[id]?.let { plans[id] = planAfter(it, row) ?: it }
                        }
                        // Claims are recorded by target id in unified journal order, never by product.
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
                            idTaps.getOrPut(id) { ArrayList() }.add(IdTap(++entryOrder, isClaim, holder))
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
    return ChatList(made, bought, said, settled, taken.values.flatten().toSet(), keys, links, idTaps, saidOrder, entryOrder, sent, restored, ownClaimLines, guestAuthors, plans.keys)
}
