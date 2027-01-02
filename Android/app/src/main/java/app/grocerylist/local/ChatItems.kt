package app.grocerylist.local

// Friends plan in a shared list, and the things to buy are somewhere in between. This finds them, on the phone.
// A plain mention counts at once. A question ("wine?") only counts once someone else goes along with it.

/** One line of a list as it was said. [by] is who added it. */
internal data class Said(val id: String, val by: String?, val text: String)

/** Fewer than this is quicker to read in the chat than to make a list of. */
internal const val ENOUGH_TO_BUY = 3

private const val PEOPLE = "i|we|you|u|they|someone|somebody|anyone|anybody|everyone|yall|you guys"
private const val GET = "get|grab|buy|pick ?up|bring|order|add|make|have|do"

/** "whatever you like" goes for everything that was asked, also after a change of subject. */
private val anyOfThem = Regex("\\b(?:whatever|whichever|anything|any|either|both)\\b(?: (?:one|of them))?(?: (?:(?:youd|you|u|yall)(?: guys| would| all)?(?: (?:want|like|prefer|think|feel like|love|pick|choose|get))?|is|are|works?|sounds|goes|would)\\b|$)|^(?:up to you|you (?:pick|choose|decide)|your (?:call|choice|pick)|all of (?:them|it|the above)|if you (?:want|like))\\b")
private val fineWith = Regex("^(?:no (?:problem|worries|preference|objections?)|not a problem|i (?:dont|do not) (?:mind|care)|dont (?:mind|care)|why not|cant go wrong)\\b")
/** Says yes whatever comes next. */
private val yes = Regex("^(?:(?:yes+|yea+h*|yep|yup|yess+|ya+s*|sure(?: thing)?|ok(?:ay)?|k+|definitely|def|absolutely|totally|ofc|of course|for sure|hell yeah|agreed|deal|bet|alright|aight)\\b ?)+")
/** Says yes only when the rest is talk: "nice biscuits" and "good culture" are things to buy. */
private val praise = Regex("^(?:please|pls|perfect|great|love|sounds|good|nice|yum+y?|mm+|same|me too|im (?:down|in|good with)|cool|fine|works|lets|id (?:like|love)|awesome|amazing|100|go for|get (?:it|them|both|some)|do it|ooh+|that(?:d| would) be|that (?:works|sounds)|i (?:like|love|want) (?:it|that|them|those)|i would)\\b")
/** Yes on its own, though nothing about it looks like talk. */
private val goAhead = Regex("^(?:go for it|(?:lets )?do it|me(?: too| please)?|(?:lets )?get (?:it|them|both|some)|im (?:down|in)|same(?: here)?|(?:much |really |def |definitely )?needed)$")
private val no = Regex("^(?:no+|nope|nah+|never ?mind|nvm|forget (?:it|that)|pass|ew+|yuck|gross|rather not|not (?:really|that|for me|a fan|now|this time)|maybe not|dont (?:get|buy|bring|need|want|like)|i (?:dont|do not)|we (?:dont|do not)|skip|hate|i hate|too (?:much|expensive|many))\\b")
private val aside = Regex("^(?:(?:actually|oh|ooh+|omg|well|hm+|honestly|wait|i think|i guess|tbh|haha|lol)\\b ?)+")
private val against = Regex("\\b(?:no|not|dont|never|skip|without|hate|awful|gross|enough|instead of|allergic|cant|isnt|arent)\\b")
private val haveNone = Regex("\\b(?:(?:have|got|theres|there is|are|were|were all|im) (?:no|out of|low on)|ran out of|run(?:ning)? (?:out of|low on)|out of|low on|(?:dont|do not) have (?:any |enough )?|there(?:s| is| are)? ?(?:isnt|arent|not) (?:any|enough)(?: more)?)(?:\\s+|$)")
private val haveSome = Regex("\\b(?:(?:i|we) (?:already |still )?(?:have|got|bought|grabbed|picked up|brought|ordered)|already (?:have|got|bought|ordered)|(?:ive|weve) (?:already )?(?:got|bought)|(?:im|ill|i will|i can) (?:bring|bringing)|(?:is|are) (?:covered|sorted|taken care of))\\b(?! to\\b)")
private val isThere = Regex("^(?:do|did) (?:$PEOPLE) (?:still |already )?(?:have|got|get|buy|bring|grab)\\b|^(?:is|are) there\\b|^any\\b(?=.*\\bleft\\b)")
private val proposal = Regex("^(?:(?:should|shall|can|could) (?:we|i|us) (?:also |maybe |just )?(?:$GET)|(?:do|does|would) (?:$PEOPLE) (?:also |even |still )?(?:want|need|like)(?: to (?:$GET))?|(?:what|how) (?:about|bout)|(?:does )?(?:anyone|anybody|everyone|you|u|yall)(?: guys)? (?:want|need|like|for)|(?:want|wanna)(?: to)?(?: (?:$GET))?|maybe(?: (?:we (?:should|could|can)))?(?: (?:$GET)\\b)?|thoughts on|is .* (?:ok|okay|fine|good)$)\\b")
private val request = Regex("^(?:.*\\b)?(?:needs?|wants?|get|grab|buy|pick ?up|bring|order|forget|add|lets do|lets have|craving|id like|id love)\\b(?: (?:to|the|some) (?=(?:$GET)\\b))?(?: (?:$GET)\\b)?(?: (?:me|us|him|her|them|everyone)\\b)?")
private const val SOON = "(?: (?:too|also|asap|now|please|pls|badly|urgently|soon|again|already|tonight|today|tomorrow|(?:for|by|at|before) .*))*$"
/** "chicken is needed" and "chicken has to be bought": what is needed comes first. */
private val isNeeded = Regex("^(?:(?:is|are) (?=.*\\b(?:needed|required|necessary)\\b))?(.+?)(?: (?:(?:is|are|will be|still|also|really|badly|urgently|definitely|def|much|very)\\b ?)*(?:needed|required|necessary|a must|a necessity|a must have|what (?:we|i) need)| (?:(?:needs?|has|have|got) to|should|must|gotta) (?:also |really )?(?:be|get) (?:bought|gotten|picked up|ordered|restocked|replaced|added))$SOON")
/** "milk is gone" and "we're missing milk". Only for products: "the party is over" and "sam is missing" are talk. */
private val hasRunOut = Regex("^(?!my .*missing)(.+?) (?:(?:is|are|has|have|just|already|completely|totally|basically) )*(?:(?:all |almost |nearly |about )?(?:ran out|run out|running (?:low|out)|low|finished|gone|empty|used up|missing)|(?:all|almost|nearly|about|completely) out)$SOON")
private val couldUse = Regex("^(?:(?:we|i|were|we are|im) )?(?:(?:really|still|also) )?(?:must have|could (?:really |also )?use|missing) (?!been\\b)(.+)$")
private val putOn = Regex("^(?:(?:can|could) (?:you|u|someone) )?(?:please |pls )?put (?=.* on (?:the|our|this|my) (?:shopping |grocery )?list\\b)")
/** Only these are said about things from a store and hardly anything else. "we need approval" and "add dark mode" are talk. */
private val shops = Regex("\\b(?:buy|pick ?up)\\b")
/** Needed, but not from a store. */
private val noProduct = Regex("^(?:(?:a|an|the|some|any|more|your|my|our|much|lots of|little|bit of) )*(?:help|hand|break|nap|space|patience|advice|answers?|reply|replies|confirmation|payment|address|luck|work|effort|changes?|info|update|vacation|holiday|love|hugs?|quiet|silence|shower|bath|ride|lift|seat|uber|friends?|volunteers?|id|password)$")
/** Common words that name nothing to buy, whether they are said, asked ("ready?") or answered. */
internal val chatter = """
    test tests testing tested trying checking working works going coming leaving waiting looking thinking saying doing playing watching sleeping driving cooking cleaning eating
    tired hungry sleepy bored sick busy free late early ready drunk cold hot old worried excited annoyed confused stuck lost done safe alone married pregnant nervous angry mad sad happy
    monday tuesday wednesday thursday friday saturday sunday mon tue tues wed thu thurs fri sat sun weekend week month year day days hour hours minute minutes min mins am pm noon midnight
    party uber lyft taxi karaoke pool movie movies game games beach gym school class work office church hotel airport concert club bar date trip vacation holiday meeting exam homework project plan plans dinner lunch breakfast brunch
    seriously literally honestly anyway anyways exactly whatever perhaps probably possibly possible impossible true false real joking kidding serious weird crazy funny cute pretty beautiful boring fun better worse best worst
    again soon tonight today tomorrow yesterday now later before after outside inside upstairs downstairs downtown here there where home away back everything nothing something someone everyone nobody
    question answer reason problem issue thing things idea ideas feature features app phone update message text call photo photos picture pictures video videos music song songs link number address code screenshot
    hello hey bye thanks please sorry welcome first second last next same different new both just only still already almost also even too very so really actually maybe not
    he she we they you i me us him her them it its is are was were be been do does did have has had the a an and or but if of to in on at for from with about
    good bad nice great cool okay ok fine sure yes no well much many more less enough big small long short
""".trim().split(Regex("\\s+")).toSet()
private val elsewhere = Regex("\\b(?:need|want|going|have) to (?!(?:$GET|restock)\\b)|\\b(?:last (?:night|week|time)|yesterday)\\b|^same (?:for|with|goes|as)\\b|^i needed\\b|\\b(?:if|when|like) (?:i|you|u|we|they|someone) (?:say|said|type|typed|write|wrote|tell|told|ask|asked)\\b|\\bmissing (?:you|u|out)\\b")
/** Names no product: "something to drink". */
private val vague = Regex("^(?:something|anything|stuff|things?|everything|nothing|it|that|this|them|those|these|one|ones|some|more|food|snacks? ideas?|what|both|either|all|other(?:s| stuff| things)?|to (?:eat|drink|go|snack))\\b(?! (?:bagels?|bars?|seasoning))")
private val lead = Regex("^(?:(?:and|so|also|but|oh|ooh|btw|please|pls|lol|haha|then|just|maybe|like|or|plus|even|definitely|babe|guys|dude|some|more|a few|a couple(?: of)?|a lot of|lots of|any|the|a|an|another|extra(?= (?:chips|ice|cups|napkins))|actually|with|for) )+")
private val tail = Regex("(?: (?:please|pls|plz|too|also|as ?well|lol|haha+|instead|then|maybe|tho|though|btw|tonight|tomorrow|today|now|again|right|left|yall|guys|babe|if (?:you|they|u|theres|there|we|possible|its|theyre).*|(?:on|to|onto) (?:the|our|this|my) (?:shopping |grocery )?list|for (?:me|us|you|everyone|breakfast|lunch|dinner|tonight|tomorrow|today|sure|later|now|the (?:party|night|weekend|trip|table))|(?:would|will|could) be (?:\\w+ ?){1,3}|sounds? (?:\\w+ ?){1,2}|(?:is|are) (?:good|great|fine|ok|okay|perfect|nice)|(?:when|while|on) (?:you|ur|your|the way|we).*|when.*))+$")
private val flavours = Regex("\\bsalt and (?:vinegar|pepper)\\b|\\bblack and white\\b|\\b(?:sour cream|cream) and\\b|\\bfish and chips\\b|\\bhead and shoulders\\b")
private val yesFace = Regex("[\\x{1F44D}\\x{2764}\\x{1F60D}\\x{1F64C}\\x{1F44C}\\x{1F4AF}\\x{1F525}\\x{1F60B}\\x{1F924}\\x{2705}\\x{1F970}\\x{1F389}\\x{1F929}]")
private val noFace = Regex("[\\x{1F44E}\\x{1F922}\\x{1F92E}\\x{274C}\\x{1F645}]")
/** Ends of what is said. "dr. pepper" and "1.5 l" go on. */
private val clause = Regex("[^?!;,\\n]+?(?:[?!;,\\n]+|(?<=\\p{L}{3})\\.+(?=\\s|$)|$)")

// Who is getting it. "i'll get the wine" is about whoever says it, and so is "sure" after "can you get milk?".
private const val FETCH = "get|grab|bring|buy|pick ?up|order|cover|handle|getting|grabbing|bringing|buying|picking up|ordering|covering|handling"
/** Only about things that were already mentioned, or that are clearly food: "i'll make guac", but "i'll take the bus". */
private const val MAKE = "make|bake|cook|do|take|making|baking|cooking|doing|taking"
private val mine = Regex("^(?:(?:(?:no|nah|nope|well|and|so|then|also|cool|great|perfect|no worries|dont worry) )*)(?:ill|i will|i shall|ima|imma|im|i am|i can|i could|let me|lemme)(?: (?:also|just|definitely|def|totally|probably|happily|try to|gonna|going to|happy to|be))* (?:($FETCH)|($MAKE))\\b ?")
private val dibs = Regex("^(?:i call |i have |calling )?dibs(?: on)?\\b ?")
private val onMe = Regex("^(.+?)(?: is| are)? on me$")
/** Bare answers that only mean something when someone was asked to get it. */
private val illDoIt = Regex("^(?:me|i can|i will|ill|i could|on it|im on it|will do|i got (?:it|this|that|you|u)|i can do (?:it|that)|happy to|np|no problem|got you|gotcha|can do|consider it done)$")
private val itself = Regex("^(?:it|that|this|one|some|them|those|these|both|both of them|all of (?:it|them|that))$")
private val several = Regex("^(?:them|those|these|both|both of them|all of (?:it|them|that))$")
/** "can you get milk?" and "who's bringing ice?" */
private val call = Regex("^(?:hey |hi |babe |guys |also |and |ok |please |pls )*(?:(?:can|could|will|would) (?:you|u|yall|you guys|someone|somebody|anyone|anybody|one of you|either of you)|(?:does|do) (?:someone|somebody|anyone|anybody|you) (?:want|mind)(?: to)?|(?:who|whos|who is|who can|who will|who wants to|whos gonna|anyone|anybody|someone|somebody)) (?:please |pls |maybe |also )*(?:$FETCH)\\b ?")
/** "should i get wine?": a yes means the one who asked gets it. */
private val offer = Regex("^(?:(?:should|shall|can|could) i|(?:do (?:you|u|yall|we) )?(?:want|need) me to)(?: (?:also|just|maybe))* (?:$FETCH|make|bake|cook)\\b ?")
private val cannot = Regex("^(?:(?:sorry|ugh|oh no|damn|shoot|so|but|guys) )*(?:(?:i|ill) )?(?:cant|cannot|can not|wont|will not|couldnt|could not|am not able to|not able to|dont think i can|do not think i can|dont think ill|wont be able to)\\b ?(?:be able to\\b ?)?|^(?:(?:sorry|so|but) )*im not (?:able to|gonna|going to|bringing|getting)\\b ?")
private val notComing = Regex("^(?:make it|come|go|be there|join)\\b(?! to (?:$FETCH))")
private val afterAll = Regex("^(?:(?:anymore|any more|after all|now|today|tonight|tomorrow|sorry|lol|do it|do that|guys|actually|this time|though|tho)\\b ?)*$")
/** What follows "i'll get" when nothing is fetched: "home", "there", "ready", "my brother", "an uber". */
private val notThings = Regex("^(?:(?:the|a|an|my|our|your|some|you|u) )*(?:home|there|here|back|ready|dressed|going|started|off|out|up|in|on|to|into|at|by|around|over|down|away|sick|late|sleep|rest|lost|better|married|tickets?|cab|uber|lyft|taxi|bus|train|ride|car|door|keys?|kids?|baby|dog|brother|sister|mom|dad|mum|wife|husband|boyfriend|girlfriend|bf|gf|partner|roommate|friends?|cousins?|people|someone|somebody|everyone|him|her|you|u|job|money|time|call|text|message|bill|check|dishes|laundry|trash|garbage)\\b(?! (?:made|bags?|food|treats?|formula|wipes|paper|soap))")
private val whereOrWhen = Regex(" (?:from|at|after|before|by|around|in|on|myself|later|tomorrow|tonight|today|first thing|when|while|if|unless|so|because|cause|since)\\b.*$")
/** Whether anyone could have said who gets what. Most lists have none of it, and reading a long one takes a moment. */
private val someone = Regex("\\b(?:i|ill|im|ima|imma|lemme|let me|me|dibs|can|could|will|would|who|whos|anyone|anybody|someone|somebody)\\b")

/** [by] said in [line] that they'd get, or can't get, the product [key], which was also said in the lines [about]. An empty key is everything. */
internal class Claim(val key: String, val about: Set<String>, val by: String, val line: String)

/** What a chat comes to: the things to buy, who is getting which, and who backed out. */
internal class Reading(val picks: List<ChatPick> = emptyList(), val claims: List<Claim> = emptyList(), val dropped: List<Claim> = emptyList())

private enum class Stand { Asked, Wanted, Refused }

private class Idea(var name: String, val by: String?, var stand: Stand, val missing: Boolean = false) {
    val lines = linkedSetOf<String>()
    /** Someone was asked to get it, and whoever says yes does. */
    var call = false
    /** Whoever asked would get it themselves. */
    var offer = false
    var taker: String? = null
    var takenIn = ""
    /** Nobody has changed the subject since it was asked, so a bare "yes" is about this. */
    var current = true
    val key get() = productKey(name)
    val words get() = stemmed(name).split(" ").toSet()
}

/** Everything the chat agreed to buy, in the order it came up. [chat] runs from the oldest line to the newest. */
internal fun chatPicks(chat: List<Said>): List<ChatPick> = readChat(chat).picks

private val us = setOf("i", "me", "you", "we", "us")
private val needed = Regex("\\b(?:need|want|get|buy|grab|bring|out of)(?: (?:some|more|a|an|the))* ([^ ]+(?: [^ ]+)?)$")
private val clock = Regex("\\b(?:\\d{1,2}:\\d\\d|\\d+ ?(?:am|pm|mins?|minutes?|hrs?|hours?|days?|weeks?))\\b")

/**
 * What to call [text] on the list when someone puts it there themselves: "do we need rice?" is rice. All of it when it could
 * be a name we don't know ("zorbo flakes"), and nothing when it is only talk: "leaving in 10 mins, see you soon!". A word of
 * that can still be tapped.
 */
internal fun namedIn(text: String): List<String> =
    chatPicks(listOf(Said("", null, normalized(text).trimEnd('?', ' ')))).map(ChatPick::name).ifEmpty {
        chatPicks(listOf(Said("1", "1", text), Said("2", "2", "yes"))).map(ChatPick::name)
    }.ifEmpty {
        // "only if there's chips" ends in it.
        val words = normalized(text).trimEnd('?', '!', '.', ' ').split(" ")
        // "we need zorblax" is about zorblax, whatever that is.
        needed.find(words.joinToString(" "))?.groupValues?.get(1)?.takeIf { name ->
            !noProduct.matches(name) && !clock.containsMatchIn(name) && name.split(" ").none { it in chatter || isTalkWord(it) || isCommonWord(it) }
        }?.let { return@ifEmpty listOf(it) }
        // "first aid kit" and "cooking oil" are names, whatever their words look like.
        val name = words.joinToString(" ")
        val short = words.size < 4 && !isMessage(text) && (productAt(name) == 0 || words.size == 2 && namesAProduct(name))
        val talk = !short && !isJustAProduct(name) && (isMessage(text) || clock.containsMatchIn(normalized(text)) || nameWords(normalized(text)).let { all -> all.isEmpty() || all[0] in chatter || isTalkWord(all[0]) || all.any(us::contains) })
        listOfNotNull(if (talk) words.indices.map { words.drop(it).joinToString(" ") }.firstOrNull { isJustAProduct(it) && it.substringBefore(" ") !in chatter } else normalized(text))
    }

/** Whether [chat] can have a claim in it. */
internal fun maybeClaimed(chat: List<Said>) = chat.any { someone.containsMatchIn(normalized(it.text).replace(Regex("['’`]"), "")) }

internal fun readChat(chat: List<Said>): Reading {
    val talk = chatIn(chat.map { normalized(it.text) })
    val ideas = mutableListOf<Idea>()

    /** The idea that [name] is about. "red" answers "red wine?", and "red wine" answers "wine?". */
    fun about(name: String): Idea? {
        val key = productKey(name)
        ideas.lastOrNull { it.key == key }?.let { return it }
        val said = stemmed(name).split(" ").toSet()
        return ideas.lastOrNull { it.stand == Stand.Asked && it.words.let { asked -> asked.containsAll(said) || said.containsAll(asked) } }
    }
    fun mentioned(words: String): List<Idea> = " ${stemmed(words)} ".let { said -> ideas.filter { " ${stemmed(it.name)} " in said } }
    /** What was talked about last, so "i'll get it" has something to be about. */
    var recent = emptyList<Idea>()
    fun note(line: Said, name: String, asking: Boolean, missing: Boolean = false): Idea {
        val known = about(name)
        if (known == null || known.stand == Stand.Refused && asking) {
            if (known != null) ideas.remove(known)
            return Idea(name, line.by, if (asking) Stand.Asked else Stand.Wanted, missing).also { it.lines += line.id; ideas += it }
        }
        known.lines += line.id
        // Asking about what someone else asked for is going along with it: "chips?" "some chips?"
        if (!asking || known.by != line.by && !missing) known.stand = Stand.Wanted
        if (stemmed(name).length > stemmed(known.name).length) known.name = name
        return known
    }
    fun Idea.takes(line: Said, who: String? = line.by) {
        stand = Stand.Wanted
        taker = who
        takenIn = line.id
        call = false
    }
    fun answer(line: Said, good: Boolean, all: Boolean = false) {
        // "whatever" is not a yes to being asked to go and get it.
        if (good && !all) ideas.filter { it.current && it.by != line.by && it.taker == null }.forEach {
            if (it.call) it.takes(line) else if (it.offer && it.stand == Stand.Asked) it.takes(line, it.by)
        }
        ideas.filter { it.stand == Stand.Asked && it.by != line.by && (all || it.current) }
            .forEach { it.stand = if (good != it.missing) Stand.Wanted else Stand.Refused }
    }
    /** The things named in [words], or nothing when it names none. */
    fun things(words: String, asking: Boolean, sure: Boolean): List<String> {
        fun clean(part: String) = part.trim().replace(tail, "").replace(lead, "").replace(tail, "").trim()
        fun split(text: String, by: String, anyway: Boolean): List<String> {
            val parts = text.split(Regex(by)).map(::clean).filter(String::isNotEmpty)
            return if (parts.size > 1 && (anyway || parts.all { productAt(it) != null })) parts else listOf(text)
        }
        val whole = clean(words)
        val joined = oneWithAnd(whole) || flavours.containsMatchIn(whole)
        val parts = split(whole, " or ", asking).flatMap { if (joined) listOf(it) else split(it, " and | \\+ | plus ", false) }
        return parts.map(::clean).filter { name ->
            val size = nameWords(name).size
            val known = productAt(name) != null
            size > 0 && (nameWords(name).any { it !in chatter } || size > 1 && isJustAProduct(name)) && !name.startsWith("to ") && !vague.containsMatchIn(name) && !noProduct.matches(name) && !(isChat(name) && !known) && size <= (if (known) 7 else if (sure) 4 else 3)
        }
    }

    /** "the wine" is the red wine when that is the only wine anyone mentioned. */
    fun meant(name: String): Idea? {
        val key = productKey(name)
        ideas.lastOrNull { it.key == key }?.let { return it }
        val said = " " + stemmed(name)
        return ideas.filter { it.stand != Stand.Refused && (" " + stemmed(it.name)).endsWith(said) }.singleOrNull() ?: about(name)
    }
    /** What [words] say is being fetched. [sure] when the verb is about fetching. */
    fun fetched(words: String, sure: Boolean): List<Pair<String, Idea?>> {
        if (notThings.containsMatchIn(words)) return emptyList()
        val bare = words.replace(whereOrWhen, "").replace(Regex("^(?:my|our|your|ur|those|that|this|these) "), "")
        return things(bare.replace(Regex("^(?:me|us|everyone|you|u|yall) "), ""), false, true).map { it to meant(it) }.filter { (name, idea) ->
            // "i'll bring sam" is not about groceries, but "i'll bring the projector" could be.
            idea != null || productAt(name) != null || sure && Regex("^(?:(?:me|us|everyone|you|u|yall) )?(?:the|some|a|an|more|\\d+)\\b").containsMatchIn(words.trim())
        }
    }
    val dropped = mutableListOf<Claim>()
    fun drop(line: Said, idea: Idea?) {
        if (idea != null && idea.taker == line.by) idea.taker = null
        if (line.by != null) dropped += Claim(idea?.key.orEmpty(), idea?.lines.orEmpty().toSet(), line.by, line.id)
    }
    /** Handles "i'll get the wine", "dibs on dessert", "drinks are on me" and "i can't get the wine". False when [said] is none of these. */
    fun claims(line: Said, said: String): Boolean {
        cannot.find(said)?.let { start ->
            val rest = said.substring(start.value.length).trim()
            val held = ideas.filter { it.taker != null && it.taker == line.by }
            // Everyone in a browser looks the same, so one of them backing out only counts for what they name.
            val anyone = line.by != GUEST
            if (notComing.containsMatchIn(rest) || afterAll.matches(rest)) {
                if (!anyone) return false
                if (notComing.containsMatchIn(rest)) {
                    held.forEach { it.taker = null }
                    drop(line, null)
                    return true
                }
                if (recent.any { it.call && it.by != line.by && it.taker == null }) return false
                val last = held.maxByOrNull { idea -> chat.indexOfFirst { it.id == idea.takenIn } }?.takenIn
                held.filter { it.takenIn == last }.forEach { drop(line, it) }
                return held.isNotEmpty()
            }
            val verb = Regex("^(?:$FETCH|$MAKE)\\b ?").find(rest)
            if (verb == null && !Regex("(?:bringing|getting)\\s*$").containsMatchIn(start.value)) return false
            val what = rest.substring(verb?.value?.length ?: 0).trim()
            // It is still needed. Someone else can get it.
            if (itself.matches(what.replace(Regex(" (?:anymore|any more|after all|now|today|tonight|sorry)$"), ""))) {
                if (recent.any { it.call && it.by != line.by && it.taker == null }) return false
                recent.filter { it.taker == line.by }.ifEmpty { held.takeLast(1) }.ifEmpty { recent }.forEach { drop(line, it) }
                return true
            }
            val named = (fetched(what, false).mapNotNull { it.second } + mentioned(what)).distinct()
            named.forEach { drop(line, it) }
            return named.isNotEmpty()
        }
        val start = mine.find(said)
        val call = dibs.find(said)
        val treat = onMe.find(said)
        val what = when {
            start != null -> said.substring(start.value.length)
            call != null -> said.substring(call.value.length)
            treat != null -> treat.groupValues[1]
            illDoIt.matches(said) -> {
                val asked = ideas.filter { it.call && it.current && it.by != line.by && it.taker == null }
                asked.forEach { it.takes(line) }
                return asked.isNotEmpty()
            }
            else -> return false
        }.trim()
        val it = what.replace(tail, "").replace(whereOrWhen, "").trim()
        if (it.isEmpty() || itself.matches(it)) {
            if (it.isEmpty() && call == null) return false
            val about = if (several.matches(it)) (ideas.filter { idea -> idea.current && idea.by != line.by && (idea.call || idea.stand == Stand.Asked) } + recent).distinct() else recent
            about.filter { idea -> idea.stand != Stand.Refused }.forEach { idea -> idea.takes(line) }
            return about.isNotEmpty()
        }
        val named = fetched(what, start != null && start.groupValues[1].let { it.isNotEmpty() && it != "getting" } || call != null)
        // "beers on me" is a treat, but "it's on me" and "blame is on me" are not.
        if (treat != null && start == null && named.none { (name, idea) -> idea != null || productAt(name) != null }) return false
        recent = named.map { (name, idea) -> (idea ?: note(line, name, false)).also { got -> got.lines += line.id; got.takes(line) } }
        return true
    }

    for (line in chat) {
        val text = normalized(line.text)
        val lone = nameWords(text).isEmpty()
        if (lone) {
            if (noFace.containsMatchIn(text)) answer(line, false) else if (yesFace.containsMatchIn(text)) answer(line, true)
            continue
        }
        val item = text !in talk
        for (match in clause.findAll(text)) {
            val asking = match.value.trimEnd().endsWith("?")
            // Without apostrophes, so "don't" and "dont" are one word. Amounts and accents stay.
            var said = match.value.replace(Regex("['’`]"), "").replace("&", " and ").replace(Regex("[^\\p{L}\\p{N}\\p{M}%./+-]+"), " ").trim().trimEnd('.')
            if (said.isEmpty()) continue
            if (elsewhere.containsMatchIn(said)) continue
            if (!asking && (anyOfThem.containsMatchIn(said) && things(said.replace(anyOfThem, ""), false, false).isEmpty() || fineWith.containsMatchIn(said))) {
                answer(line, true, all = true)
                continue
            }
            if (!asking) yes.find(said)?.let { start ->
                val rest = said.substring(start.value.length).trim()
                // "ok i'll get the wine" is about the wine, not a yes to everything that was asked.
                if (claims(line, rest.replace(aside, ""))) said = "" else {
                    // "ok chips" names something, so the rest still counts.
                    answer(line, true)
                    said = rest
                }
            } ?: run { if (claims(line, said.replace(aside, ""))) said = "" }
            if (said.isEmpty()) continue
            if (!asking && goAhead.containsMatchIn(said)) {
                answer(line, true)
                continue
            }
            // "sam's" answers where, not what.
            if (Regex("['’]s\\W*$").containsMatchIn(match.value) && productAt(said) == null) continue
            said = said.replace(aside, "").ifEmpty { said }
            if (said.isEmpty()) continue
            said = said.replace(putOn, "add ")
            val lacking = isNeeded.find(said) ?: (hasRunOut.find(said) ?: couldUse.find(said))?.takeIf { productAt(it.groupValues[1]) != null }
            if (lacking != null) {
                if (against.containsMatchIn(said)) {
                    mentioned(said).forEach { it.stand = Stand.Refused }
                    continue
                }
                val what = lacking.groupValues[1]
                // "is chicken needed?" waits for a yes, like any other question.
                if (asking) ideas.forEach { it.current = false }
                if (!notThings.containsMatchIn(what)) {
                    things(what, asking, true).filter { productAt(it) != null }.map { note(line, it, asking) }.let { if (it.isNotEmpty()) recent = it }
                }
                continue
            }
            val calling = call.find(said)
            val offering = if (asking) offer.find(said) else null
            if (calling != null || offering != null) {
                val named = things(said.substring((calling ?: offering)!!.value.length).replace(Regex("^(?:(?:me|us|my|our|those|these) )+"), ""), true, true)
                    // "can you bring your laptop?" is not about shopping.
                    .filter { namesAProduct(it) || meant(it) != null || shops.containsMatchIn((calling ?: offering)!!.value) }
                if (named.isNotEmpty()) {
                    // Asking who gets it says that it is needed. Offering it waits for a yes.
                    ideas.forEach { it.current = false }
                    recent = named.map { name -> (meant(name) ?: note(line, name, offering != null)).also { idea ->
                        idea.current = true
                        idea.lines += line.id
                        if (calling != null) { idea.call = true; idea.stand = Stand.Wanted } else idea.offer = true
                    } }
                    continue
                }
            }
            val before = ideas.associateWith { it.lines.size }
            val none = haveNone.find(said)
            val stock = isThere.find(said)
            val idea = proposal.find(said)
            val ask = request.find(said)
            when {
                none != null && !asking -> things(said.substring(none.range.last + 1), false, true).filter { productAt(it) != null }.forEach { note(line, it, false) }
                stock != null && asking -> {
                    ideas.forEach { it.current = false }
                    things(said.substring(stock.range.last + 1), true, true).filter { namesAProduct(it) || about(it) != null }.forEach { note(line, it, asking = true, missing = true) }
                }
                haveSome.containsMatchIn(said) && !asking ->
                    mentioned(said).ifEmpty { ideas.filter { it.stand == Stand.Asked && it.current && productAt(said) == null } }.forEach { it.stand = Stand.Refused }
                no.containsMatchIn(said) && !said.startsWith("dont forget") && (mentioned(said).isNotEmpty() || !item || productAt(said) == null || nameWords(said).size < 2) -> {
                    val named = mentioned(said)
                    // "no" to "do we have milk?" means it is needed.
                    if (named.isEmpty()) answer(line, false) else named.forEach { it.stand = Stand.Refused }
                }
                idea != null && (asking || !item || said.startsWith("maybe")) -> things(said.substring(idea.range.last + 1), true, true).filter { namesAProduct(it) || about(it) != null || shops.containsMatchIn(idea.value) }.let { named ->
                    if (named.isEmpty()) ideas.forEach { it.current = false }
                    named.forEach { note(line, it, asking = true) }
                }
                ask != null && !against.containsMatchIn(said.removePrefix("dont forget")) && productNotBefore(said, ask) ->
                    things(said.substring(ask.range.last + 1), false, true).filter { namesAProduct(it) || about(it) != null || shops.containsMatchIn(ask.value) && !notThings.containsMatchIn(it) }.forEach { note(line, it, false) }
                !item || isChat(said) -> {
                    val named = mentioned(said)
                    when {
                        named.isNotEmpty() -> if (against.containsMatchIn(said)) named.forEach { it.stand = Stand.Refused }
                            else named.filter { it.stand == Stand.Asked && it.by != line.by && !asking }.forEach { it.stand = Stand.Wanted }
                        !asking && praise.containsMatchIn(said) -> answer(line, true)
                        // Another question, so the next "yes" is an answer to that one.
                        asking -> ideas.forEach { it.current = false }
                    }
                }
                // A question can have a spelling slip in it: "savugnon blanc?".
                // Nobody asked for it, so only a plain product counts: "just testing" and "i spilled the wine" are talk.
                else -> things(said, asking, false).filter { asking && (namesAProduct(it) || nearlyAProduct(it)) || isJustAProduct(it) || about(it) != null }.let { named ->
                    if (named.isEmpty() && !asking && praise.containsMatchIn(said)) answer(line, true)
                    named.forEach { note(line, it, asking) }
                }
            }
            ideas.filter { line.id in it.lines && before[it] != it.lines.size }.let { if (it.isNotEmpty()) recent = it }
        }
    }
    return Reading(ideas.filter { it.stand == Stand.Wanted }.groupBy(Idea::key).values.map { same ->
        ChatPick(same.first().name, same.flatMap(Idea::lines).distinct(), same.firstNotNullOfOrNull(Idea::taker))
    }, ideas.mapNotNull { idea -> idea.taker?.let { Claim(idea.key, idea.lines.toSet(), it, idea.takenIn) } }, dropped)
}

/** "get well soon card" and "chips to bring": what is asked for comes after the asking. */
private fun productNotBefore(said: String, ask: MatchResult) =
    said.length > ask.range.last + 1 && !Regex("\\bget well\\b").containsMatchIn(said) && ask.value.count { it == ' ' } < 8
