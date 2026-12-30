package app.grocerylist.local

// "2 milk", "milk x2" and "milk" are one product in different amounts. Lists keep the words as typed. Home, restock
// ideas and the check for repeats go by the product.

private const val NUMBER = """(?:\d+\s+\d/\d|\d+/\d|\d+(?:[.,]\d+)?)"""
private const val WORD = "(?:an?\\s+)?dozen|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
private const val MEASURE = "kg|kgs|g|gr|grams?|mg|lbs?|pounds?|oz|ounces?|ml|cl|l|liters?|litres?|gal|gallons?|qts?|quarts?|pts?|pints?|cups?"
private const val CONTAINER = "packs?|packets?|packages?|pkgs?|bags?|box|boxes|cans?|tins?|jars?|bottles?|cartons?|tubs?|tubes?|" +
    "bunch|bunches|loaf|loaves|heads?|cases?|rolls?|bars?|sticks?|pieces?|pcs?|slices?|trays?|dozen"

private val times = Regex("^\\d{1,3}\\s*[x×]\\s*(?=\\p{L})")
private val measured = Regex("^$NUMBER\\s*(?:$MEASURE)\\.?\\s+(?:of\\s+)?(?=\\S)")
private val counted = Regex("^(?:\\d{1,2}(?:[.,]\\d+)?|\\d+\\s+\\d/\\d|\\d/\\d|$WORD)\\s+(?:of\\s+)?(?=\\p{L})")
private val contained = Regex("^(?:$CONTAINER)\\s+(of\\s+)?(?!(?:open|cutt|hold|seal|stopp|warm|cool)ers?\\b|(?:clip|rack|cap|lid|tie|brush|spring|tray|stool)(?:e?s)?\\b)(?=\\S)")
private val after = Regex("(?:\\s+[x×]\\s?\\d{1,3}|\\s*\\(\\s*[x×]?\\s*\\d{1,3}\\s*[x×]?\\s*\\))$")
/** After these the number says which product it is: "9 volt battery", "12 grain bread", "5 hour energy". */
private val kind = Regex("^(?:v|volts?|hours?|hrs?|ply|percent|grains?|inch|in|ft|foot|feet|way|minutes?|mins?|days?|years?|spices?|ingredients?|alarm|watts?|w|star|layer|bean|cheese|seed)\\b")

/** What an item is, without how many: "2 bags of ice" is "ice". A number that belongs to the name stays, as in "7 up". */
internal fun productName(name: String): String {
    val line = normalized(name)
    val bare = line.replace(after, "").ifEmpty { line }
    for (start in listOf(times, measured)) start.find(bare)?.let { return bare.substring(it.value.length) }
    val rest = counted.find(bare)?.let { bare.substring(it.value.length) } ?: return bare
    if (kind.containsMatchIn(rest)) return bare
    // "3 musketeers", but "6 pack" is an amount of whatever follows.
    if (startsWithKnownNumber(bare) && !contained.containsMatchIn(rest)) return bare
    if (Regex("(?:$MEASURE|$CONTAINER)").matches(rest)) return bare
    val inside = contained.find(rest) ?: return rest
    // "2 can opener" is not a can of opener.
    return if (inside.groupValues[1].isEmpty() && startsWithKnownPair(rest)) rest else rest.substring(inside.value.length)
}

/** The same for every way of writing one product: amount, plural and spacing don't count. */
internal fun productKey(name: String): String {
    // Replaying a shared list asks for the same few names thousands of times.
    if (keys.size > 5_000) keys.clear()
    return keys.getOrPut(name) { productName(name).let { product -> stemmed(product).ifEmpty { product } } }
}
private val keys = java.util.concurrent.ConcurrentHashMap<String, String>()

internal fun sameProduct(one: String, other: String) = productKey(one) == productKey(other)

/** The home item for [name]. One written exactly like it comes before one that is the same product. */
internal fun Collection<Stock>.of(name: String): Stock? {
    val product = productName(name)
    val key = productKey(name)
    return find { it.name == product } ?: find { it.name == normalized(name) } ?: find { productKey(it.name) == key }
}

/** The items in the order they are shown: talk first, then by room as in home. One room needs no heading. */
internal fun grouped(items: List<Item>, chat: Set<String>, room: (String) -> String): List<Pair<String?, List<Item>>> {
    if (items.isEmpty()) return emptyList()
    val (talk, things) = items.partition { normalized(it.name) in chat }
    val sorted = things.groupBy { room(it.name) }
    if (sorted.size < 2) return listOf(null to items)
    return listOfNotNull((null to talk).takeIf { talk.isNotEmpty() }) + rooms.mapNotNull { name -> sorted[name]?.let { name to it } }
}

/** What the text being typed may become, from what this list bought before. */
internal fun completions(draft: String, stock: List<Stock>, items: List<Item>): List<String> {
    val typed = draft.substringAfterLast(',').trimStart()
    val head = draft.dropLast(typed.length)
    val query = productName(typed)
    if (query.isEmpty() || query.none(Char::isLetterOrDigit)) return emptyList()
    val amount = normalized(typed).let { if (it.endsWith(query)) it.dropLast(query.length) else return emptyList() }
    val listed = items.filterNot(Item::done).mapTo(HashSet()) { productKey(it.name) }
    return stock.asSequence().filter { it.name != query && (it.name.startsWith(query) || " $query" in it.name) }
        .filter { productKey(it.name) !in listed }
        .sortedWith(compareBy<Stock> { !it.name.startsWith(query) }.thenByDescending { it.count }.thenByDescending { it.last }.thenBy { it.name })
        .take(3).map { head + amount + it.name }.toList()
}
