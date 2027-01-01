package app.grocerylist.local

// Shared lists double as a chat. Those lines stay on the list, but nothing should learn from them, sort them or shop
// for them. Everything here runs on the phone. When in doubt a line is an item: a chat line treated as an item is
// clutter, but an item treated as chat could be missed at the store.

private fun set(words: String) = words.trim().split(Regex("\\s+")).toSet()

private val laughs = Regex("a?(ha+){2,}h?|(he){2,}|lo+l+|lmf?ao+|rofl|omg|wtf|idk|btw|brb|tbh|smh|ngl|hi{2,}|he+y{2,}|bye{2,}")
/** A line made only of these is talk. Drawn-out spellings ("yesss", "sooo") are shortened first. */
private val smallTalk = set("""
    ok okay k kk yes yeah yea yep yup ya no nope nah sure fine cool nice great awesome amazing perfect good bad love true same wow yay ugh oh ooh ah aw hmm hm huh
    hi hey hello sup bye goodbye cya thanks thank thx ty please pls plz sorry welcome congrats cheers dude bro man guys all everyone everybody there babe
    you u ur me my i we it that this too so very much again now then later soon today tonight tomorrow morning night job idea point done
    and but or for to at the a is are am not what who why how when where which wait really maybe obviously exactly absolutely definitely np omw lets go
""")
/** At least one word that is talk by itself, so "the" or "all" alone is not. */
private val replies = set("""
    ok okay k kk yes yeah yea yep yup ya no nope nah sure fine cool nice great awesome amazing perfect good love true same wow yay ugh hmm hm huh
    hi hey hello sup bye goodbye cya thanks thank thx ty please pls plz sorry welcome congrats cheers what who why how when where wait really maybe
    obviously exactly absolutely definitely np omw done
""")
private val openers = set("ok okay yes yeah yea yep yup nope nah sorry thanks thx ty wow haha omg ugh hmm hey aight ya alright")
private val itDoes = set("will can should would has says works work looks")
/** "so when are you coming" reads the same without the first word. */
private val fillers = set("so and but also")
private val subjects = set("i im ive ill id we weve you u youre youve youll he hes she shes they theyre theyll")
private val verbs = set("""
    am are is was were be been do does did dont doesnt didnt cant couldnt wont wouldnt shouldnt can could should would will have has had havent got
    think thought know knew want wanna gonna going go went come coming came see saw said say tell told love like hate miss feel forgot remember hope
    leave leaving left bring bringing made make making found find get getting take took need work working live guess mean finish finished already just
    late early home here there ready call text msg ask send pick meet talk try tried wait stop eat sleep wat r add tired hungry sick lost so not never always really still also both all
""")
private val contractions = set("itll itd thatll thatd therell wholl im ive hes shes theyre youre youve youll thats whats wheres whos hows theres heres isnt arent wasnt doesnt didnt cant couldnt wouldnt")
private val asks = set("who whos what whats wat when where wheres why how hows did does do is are was were")
private val politeAsks = set("can could will would should shall have has")
private val asked = subjects + set("it that this there anyone anybody someone everyone everybody your my the our is are was were do does did many much time about")
private val phrases = Regex("\\b(on my way|be right back|be there|see (you|u|ya)|(good|gn|gm) (night|morning|job|luck)|well done|miss (you|u)|love (you|u|this|it)|" +
    "running late|let me know|no (worries|problem|way|idea)|lets (go|do|eat|meet|party)|never ?mind|just kidding|call me|text me|hurry up|my bad|same here|got it|sounds good|have (a|fun)|take (care|your time)|happy birthday|(call|text|msg|tell|ask|give|send|let|keep) (me|him|her|them|us))\\b")
private val wanted = Regex("\\b(need|get|grab|buy|pick ?up|bring|out of|low on|forget|want|order|(can|could|would|please|pls) (you )?add)\\b(?! (it|that|this|you|u|me|there|here|home|back|ready|help|some (sleep|rest)))")
/** "chicken is needed" is as much an item as "we need chicken". */
private val needed = Regex("^(?!.*\\b(?:not|no|isnt|arent|never)\\b).*\\bneeded\\b")
private val errand = Regex("\\b(need|want|going|have) to (?!(get|buy|grab|pick|order|restock)\\b)")
/** After these the words are about the item: "the oolong i like". */
private val likings = set("like want love need use drink eat get always")
private val smiley = Regex("[;:]-?[)(dp]+(?![a-z])")
/** "milk if they have it" is an item with a note. */
private val notes = set("if unless whatever whichever or")
/** Paper goods are named after what they say: "thank you cards", "good luck balloon". */
private val printed = Regex("\\b(cards?|notes?|banners?|balloons?|stickers?|signs?|gifts?|presents?|candles?|dolls?|surprise|toys?|books?|games?|dvd|magnets?|mugs?|tags?|envelopes?|bags?|stamps?)\\b")
private val brands = Regex("^(i cant believe its not|thats it\\b)")

private val reactions = Regex("[\\x{1F600}-\\x{1F64F}\\x{1F910}-\\x{1F92F}\\x{1F970}-\\x{1F97A}\\x{1F440}-\\x{1F450}\\x{1F493}-\\x{1F49F}\\x{2764}\\x{1F4AF}\\x{1F525}\\x{1F389}\\x{1F38A}\\x{1F643}\\x{1F937}\\x{1F926}\\x{1F480}\\x{1F62D}]")
private val decoration = Regex("[\\p{Z}\\p{P}\\x{FE0F}\\x{200D}\\x{2640}\\x{2642}\\x{1F3FB}-\\x{1F3FF}]")
private val drawnOut = Regex("(.)\\1{2,}")

/** Clearly something said to someone, whatever else is on the list. */
internal fun isChat(name: String): Boolean {
    val line = normalized(name)
    val bare = line.replace(decoration, "")
    if (bare.isEmpty()) return line.any { it in "?!" }
    if (bare.replace(reactions, "").isEmpty()) return true
    // "yesss" and "sooo", but "cool" and "too" as they are.
    val said = nameWords(line).map { it.replace(drawnOut, "$1") }
    val words = said.dropWhile { it in fillers }.ifEmpty { said }
    if (words.isEmpty()) return false
    val text = words.joinToString(" ")
    if (brands.containsMatchIn(text) || printed.containsMatchIn(text)) return false
    val product = productAt(line)
    val first = words[0]
    val second = words.getOrNull(1)

    if (words.all { it in smallTalk || laughs.matches(it) } && words.any { it in replies || laughs.matches(it) }) return true
    if (first == "it" && second in itDoes) return true
    // The product comes first and the rest is about it: "milk if they have it", "bread you like", "eggs lol".
    val talk = words.indexOfFirst { it in subjects || it in contractions }
    if (product != null && (words.any { it in notes } || product <= 1 && (talk < 0 || talk > product) &&
            words.none { it == "is" || it == "are" || it == "was" || it == "were" })) return false
    if (first in asks && second != null && (second in asked || line.endsWith("?") && words.size > 2)) return true
    // A request is still something to buy: "can you get milk", "we need napkins".
    if (wanted.containsMatchIn(text) && !errand.containsMatchIn(text)) return false
    if (product != null && needed.containsMatchIn(text)) return false
    if (product == null && (phrases.containsMatchIn(text) || words.any(laughs::matches) || smiley.containsMatchIn(line) || first in openers && words.size > 1)) return true
    if (first in politeAsks && second in asked) return true
    if (talk in 0..1 && words.size > 1 && (words[talk] in contractions || words.drop(talk + 1).any { it in verbs || it.endsWith("ing") })) return true
    if (product == null && words.none { it in notes } && words.zipWithNext().any { (who, does) -> who in subjects && does in verbs && does !in likings }) return true
    return words.size > 2 && words.drop(1).dropLast(1).any { it == "is" || it == "are" || it == "was" || it == "were" }
}

private val inSentences = subjects + contractions + set("youd wed theyd hed shed is are was were needed please pls")

/**
 * Whether [name] reads like something said to the others, also when it names something to buy: "i'll get the wine". Not
 * "salsa?", which people also write on a list. Only for telling a conversation from a list. The line can still be an item.
 */
internal fun isMessage(name: String): Boolean {
    if (isChat(name)) return true
    val words = nameWords(normalized(name))
    if (normalized(name).endsWith("?") && words.size > 2 && !isJustAProduct(normalized(name).trimEnd('?', ' '))) return true
    val text = words.joinToString(" ")
    return words.size > 1 && !brands.containsMatchIn(text) && !printed.containsMatchIn(text) && words.any { it in inSentences }
}

/**
 * The lines of one list that are chat. When a list is mostly used to talk, longer lines that name nothing we know
 * count too, such as "avi and sam at 8".
 */
internal fun chatIn(names: Collection<String>): Set<String> {
    val clear = names.filterTo(mutableSetOf(), ::isChat)
    val rest = names.toSet() - clear
    val (products, unknown) = rest.partition { productAt(it) != null }
    if (clear.size < 3 || clear.size < products.size) return clear
    return clear + unknown.filter { nameWords(it).size > 2 && !printed.containsMatchIn(it) && !wanted.containsMatchIn(it) }
}

/** Home items without the chat. One that someone sorted, or marked low or out, is an item whatever it is called. */
internal fun List<Stock>.withoutChat(): List<Stock> {
    val chat = chatIn(map(Stock::name))
    return filterNot { it.name in chat && it.level == "have" && it.room == roomFor(it.name) }
}

/** Whether [word] is only ever part of a sentence, and no thing by itself. */
internal fun isTalkWord(word: String) = word in inSentences || word in asks || word in verbs || word in politeAsks || word in asked || word in smallTalk || word in openers || isChat(word)
