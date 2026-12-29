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
private val goAhead = Regex("^(?:go for it|(?:lets )?do it|me(?: too| please)?|(?:lets )?get (?:it|them|both|some)|im (?:down|in)|same(?: here)?)$")
private val no = Regex("^(?:no+|nope|nah+|never ?mind|nvm|forget (?:it|that)|pass|ew+|yuck|gross|rather not|not (?:really|that|for me|a fan|now|this time)|maybe not|dont (?:get|buy|bring|need|want|like)|i (?:dont|do not)|we (?:dont|do not)|skip|hate|i hate|too (?:much|expensive|many))\\b")
private val aside = Regex("^(?:(?:actually|oh|ooh+|omg|well|hm+|honestly|wait|i think|i guess|tbh|haha|lol)\\b ?)+")
private val against = Regex("\\b(?:no|not|dont|never|skip|without|hate|awful|gross|enough|instead of|allergic|cant)\\b")
private val haveNone = Regex("\\b(?:(?:have|got|theres|there is|are|were|were all|im) (?:no|out of|low on)|ran out of|run(?:ning)? (?:out of|low on)|out of|low on|(?:dont|do not) have (?:any |enough )?)\\s*")
private val haveSome = Regex("\\b(?:(?:i|we) (?:already |still )?(?:have|got|bought|grabbed|picked up|brought|ordered)|already (?:have|got|bought|ordered)|(?:ive|weve) (?:already )?(?:got|bought)|(?:im|ill|i will|i can) (?:bring|bringing)|(?:is|are) (?:covered|sorted|taken care of))\\b(?! to\\b)")
private val isThere = Regex("^(?:do|did) (?:$PEOPLE) (?:still |already )?(?:have|got|get|buy|bring|grab)\\b|^(?:is|are) there\\b|^any\\b(?=.*\\bleft\\b)")
private val proposal = Regex("^(?:(?:should|shall|can|could) (?:we|i|us) (?:also |maybe |just )?(?:$GET)|(?:do|does|would) (?:$PEOPLE) (?:also |even |still )?(?:want|need|like)(?: to (?:$GET))?|(?:what|how) (?:about|bout)|(?:does )?(?:anyone|anybody|everyone|you|u|yall)(?: guys)? (?:want|need|like|for)|(?:want|wanna)(?: to)?(?: (?:$GET))?|maybe(?: (?:we (?:should|could|can)))?(?: (?:$GET)\\b)?|thoughts on|is .* (?:ok|okay|fine|good)$)\\b")
private val request = Regex("^(?:.*\\b)?(?:need|want|get|grab|buy|pick ?up|bring|order|forget|add|lets do|lets have|craving|id like|id love)(?: (?:to|the|some) (?=(?:$GET)\\b))?(?: (?:$GET)\\b)?(?: (?:me|us|him|her|them|everyone)\\b)?")
private val elsewhere = Regex("\\b(?:need|want|going|have) to (?!(?:$GET|restock)\\b)|\\b(?:last (?:night|week|time)|yesterday)\\b|^same (?:for|with|goes|as)\\b")
/** Names no product: "something to drink". */
private val vague = Regex("^(?:something|anything|stuff|things?|everything|nothing|it|that|this|them|those|these|one|ones|some|more|food|snacks? ideas?|what|both|either|all|other(?:s| stuff| things)?|to (?:eat|drink|go|snack))\\b(?! (?:bagels?|bars?|seasoning))")
private val lead = Regex("^(?:(?:and|so|also|but|oh|ooh|btw|please|pls|lol|haha|then|just|maybe|like|or|plus|even|definitely|babe|guys|dude|some|more|a few|a couple(?: of)?|a lot of|lots of|any|the|a|an|another|extra(?= (?:chips|ice|cups|napkins))|actually|with|for) )+")
private val tail = Regex("(?: (?:please|pls|plz|too|also|as well|lol|haha+|instead|then|maybe|tho|though|btw|tonight|tomorrow|today|now|again|right|left|yall|guys|babe|if (?:you|they|u|theres|there|we|possible|its|theyre).*|for (?:me|us|you|everyone|tonight|tomorrow|today|sure|later|now|the (?:party|night|weekend|trip|table))|(?:would|will|could) be (?:\\w+ ?){1,3}|sounds? (?:\\w+ ?){1,2}|(?:is|are) (?:good|great|fine|ok|okay|perfect|nice)|(?:when|while|on) (?:you|ur|your|the way|we).*|when.*))+$")
private val flavours = Regex("\\bsalt and (?:vinegar|pepper)\\b|\\bblack and white\\b|\\b(?:sour cream|cream) and\\b|\\bfish and chips\\b|\\bhead and shoulders\\b")
private val yesFace = Regex("[\\x{1F44D}\\x{2764}\\x{1F60D}\\x{1F64C}\\x{1F44C}\\x{1F4AF}\\x{1F525}\\x{1F60B}\\x{1F924}\\x{2705}\\x{1F970}\\x{1F389}\\x{1F929}]")
private val noFace = Regex("[\\x{1F44E}\\x{1F922}\\x{1F92E}\\x{274C}\\x{1F645}]")
/** Ends of what is said. "dr. pepper" and "1.5 l" go on. */
private val clause = Regex("[^?!;,\\n]+?(?:[?!;,\\n]+|(?<=\\p{L}{3})\\.+(?=\\s|$)|$)")

private enum class Stand { Asked, Wanted, Refused }

private class Idea(var name: String, val by: String?, var stand: Stand, val missing: Boolean = false) {
    val lines = linkedSetOf<String>()
    /** Nobody has changed the subject since it was asked, so a bare "yes" is about this. */
    var current = true
    val key get() = productKey(name)
    val words get() = stemmed(name).split(" ").toSet()
}

/** Everything the chat agreed to buy, in the order it came up. [chat] runs from the oldest line to the newest. */
internal fun chatPicks(chat: List<Said>): List<ChatPick> {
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
    fun note(line: Said, name: String, asking: Boolean, missing: Boolean = false) {
        val known = about(name)
        if (known == null || known.stand == Stand.Refused && asking) {
            if (known != null) ideas.remove(known)
            ideas += Idea(name, line.by, if (asking) Stand.Asked else Stand.Wanted, missing).also { it.lines += line.id }
            return
        }
        known.lines += line.id
        // Asking about what someone else asked for is going along with it: "chips?" "some chips?"
        if (!asking || known.by != line.by && !missing) known.stand = Stand.Wanted
        if (stemmed(name).length > stemmed(known.name).length) known.name = name
    }
    fun answer(line: Said, good: Boolean, all: Boolean = false) {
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
            size > 0 && !vague.containsMatchIn(name) && !(isChat(name) && !known) && size <= (if (known) 7 else if (sure) 4 else 3)
        }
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
                // "ok chips" names something, so the rest still counts.
                answer(line, true)
                said = said.substring(start.value.length).trim()
            }
            if (!asking && goAhead.containsMatchIn(said)) {
                answer(line, true)
                continue
            }
            // "sam's" answers where, not what.
            if (Regex("['’]s\\W*$").containsMatchIn(match.value) && productAt(said) == null) continue
            said = said.replace(aside, "").ifEmpty { said }
            if (said.isEmpty()) continue
            val none = haveNone.find(said)
            val stock = isThere.find(said)
            val idea = proposal.find(said)
            val ask = request.find(said)
            when {
                none != null && !asking -> things(said.substring(none.range.last + 1), false, true).forEach { note(line, it, false) }
                stock != null && asking -> {
                    ideas.forEach { it.current = false }
                    things(said.substring(stock.range.last + 1), true, true).forEach { note(line, it, asking = true, missing = true) }
                }
                haveSome.containsMatchIn(said) && !asking ->
                    mentioned(said).ifEmpty { ideas.filter { it.stand == Stand.Asked && it.current && productAt(said) == null } }.forEach { it.stand = Stand.Refused }
                no.containsMatchIn(said) && !said.startsWith("dont forget") && (mentioned(said).isNotEmpty() || !item || productAt(said) == null || nameWords(said).size < 2) -> {
                    val named = mentioned(said)
                    // "no" to "do we have milk?" means it is needed.
                    if (named.isEmpty()) answer(line, false) else named.forEach { it.stand = Stand.Refused }
                }
                idea != null && (asking || !item || said.startsWith("maybe")) -> things(said.substring(idea.range.last + 1), true, true).let { named ->
                    if (named.isEmpty()) ideas.forEach { it.current = false }
                    named.forEach { note(line, it, asking = true) }
                }
                ask != null && !against.containsMatchIn(said.removePrefix("dont forget")) && productNotBefore(said, ask) ->
                    things(said.substring(ask.range.last + 1), false, true).forEach { note(line, it, false) }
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
                else -> things(said, asking, false).let { named ->
                    if (named.isEmpty() && !asking && praise.containsMatchIn(said)) answer(line, true)
                    named.forEach { note(line, it, asking) }
                }
            }
        }
    }
    return ideas.filter { it.stand == Stand.Wanted }.groupBy(Idea::key).values.map { same ->
        ChatPick(same.first().name, same.flatMap(Idea::lines).distinct())
    }
}

/** "get well soon card" and "chips to bring": what is asked for comes after the asking. */
private fun productNotBefore(said: String, ask: MatchResult) =
    said.length > ask.range.last + 1 && !Regex("\\bget well\\b").containsMatchIn(said) && ask.value.count { it == ' ' } < 8
