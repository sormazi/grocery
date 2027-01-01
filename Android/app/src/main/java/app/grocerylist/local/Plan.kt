package app.grocerylist.local

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// Planning a meal together: the contract is docs/rfcs/006-plan-a-meal.md. A plan is fields on an ordinary message,
// its things are ordinary items that name the message in "from", and the count, the sentence and the offer are all
// worked out here, on the phone. Nothing in this file reads the clock or the time zone: callers pass now and zone.

/** A meal someone is planning: what, for how many people, and when it starts, in milliseconds. */
internal data class Plan(val what: String, val people: Int, val at: Long)

/** The plan on a journal row, or null when the row has none. Only a shared message can carry one. */
internal fun planOf(row: JSONObject): Plan? = planIn(row)

/**
 * The plan after an edit row is applied. A valid plan on the edit replaces the whole plan, any other edit keeps it,
 * and a message that was not shared as a plan never becomes one.
 */
internal fun planAfter(plan: Plan?, edit: JSONObject): Plan? {
    if (plan == null || edit.optString("action", "add") != "edit") return plan
    return planIn(edit) ?: plan
}

/** A plan may be shared or changed only while its start is between now and one year from now. */
private fun Plan.inWindow(now: Long, zone: ZoneId): Boolean {
    val limit = Instant.ofEpochMilli(now).atZone(zone).plusYears(1).toInstant().toEpochMilli()
    return at in now..limit
}

/** Sharing also needs at least one thing and no more than forty. Changing later doesn't look at the number. */
internal fun Plan.shareable(things: Int, now: Long, zone: ZoneId) = things in 1..40 && inWindow(now, zone)
internal fun Plan.changeable(now: Long, zone: ZoneId) = inWindow(now, zone)

private fun wholeNumber(value: Any?, min: Double, max: Double): Long? {
    if (value !is Number) return null
    val number = value.toDouble()
    if (number % 1.0 != 0.0 || number < min || number > max) return null
    return number.toLong()
}

private fun planIn(row: JSONObject): Plan? {
    if (!row.optBoolean("say") || row.optString("source") == RESTORED) return null
    val plan = row.optJSONObject("plan") ?: return null
    val what = (plan.opt("what") as? String)?.trim() ?: return null
    if (what.isEmpty() || what.length > 60 || what.any { it.isISOControl() || it == '\u2028' || it == '\u2029' }) return null
    val people = wholeNumber(plan.opt("for"), 1.0, 50.0) ?: return null
    val at = wholeNumber(plan.opt("at"), -9.3e18, 9.3e18) ?: return null
    return Plan(what, people.toInt(), at)
}

/** The plan as the "plan" field of a row. */
internal fun Plan.json() = JSONObject().put("what", what).put("for", people).put("at", at)

private val weekdaysFull = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
private val weekdaysShort = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
private val monthsShort = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/** "tacos for 5, friday 7 pm. who's getting what?" — always English, whatever the phone's language. */
internal fun Plan.sentence(now: Long, zone: ZoneId): String {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val start = Instant.ofEpochMilli(at).atZone(zone)
    val date = start.toLocalDate()
    val whenText = if (ChronoUnit.DAYS.between(today, date) < 7) {
        weekdaysFull[date.dayOfWeek.value - 1]
    } else {
        "${weekdaysShort[date.dayOfWeek.value - 1]} ${monthsShort[date.monthValue - 1]} ${date.dayOfMonth},"
    }
    val hour = start.hour.let { val h = it % 12; if (h == 0) 12 else h }
    val suffix = if (start.hour < 12) "am" else "pm"
    val time = if (start.minute == 0) "$hour $suffix" else "$hour:${start.minute.toString().padStart(2, '0')} $suffix"
    return "$what for $people, $whenText $time. who's getting what?"
}

/** One of a plan's things, as the caller reads it from the list. Deleted things are left out before this. */
internal data class PlanThing(val id: String, val name: String, val holder: String?, val done: Boolean)

/**
 * How the plan's things stand, counted by id, never by name: two "6 limes" are two things.
 * Taken means someone holds it, or it is crossed out or bought. [bringing] is what each holder is bringing,
 * and [waiting] is what still needs someone.
 */
internal data class PlanCount(val total: Int, val taken: Int, val bringing: Map<String, List<String>>, val waiting: List<String>)

internal fun planCount(things: List<PlanThing>): PlanCount {
    val unique = things.distinctBy(PlanThing::id)
    return PlanCount(
        total = unique.size,
        taken = unique.count { it.holder != null || it.done },
        bringing = unique.filter { it.holder != null && !it.done }.groupBy({ it.holder!! }, { it.name }),
        waiting = unique.filter { it.holder == null && !it.done }.map(PlanThing::name)
    )
}

/** What a message offers to plan, when it looks like a meal with a day. */
internal data class PlanOffer(val making: String, val day: LocalDate)

/** "plan tacos for friday?" — the offer above the message box, in the same words as the plan's sentence. */
internal fun PlanOffer.prompt(now: Long, zone: ZoneId): String {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(today, day)
    val whenText = when {
        day == today -> "today"
        day == today.plusDays(1) -> "tomorrow"
        days < 7 -> weekdaysFull[day.dayOfWeek.value - 1]
        else -> "${weekdaysShort[day.dayOfWeek.value - 1]} ${monthsShort[day.monthValue - 1]} ${day.dayOfMonth}"
    }
    return "plan $making for $whenText?"
}

private val mealWords = setOf("dinner", "lunch", "brunch", "breakfast", "bbq", "barbecue", "cookout", "potluck", "picnic")
private val pastWords = setOf("was", "were", "had", "went")
private val weekdays = mapOf(
    "monday" to 1, "tuesday" to 2, "wednesday" to 3, "thursday" to 4,
    "friday" to 5, "saturday" to 6, "sunday" to 7
)
private val weekdayShort = mapOf(
    "mon" to 1, "tue" to 2, "wed" to 3, "thu" to 4, "fri" to 5, "sat" to 6, "sun" to 7
)
private val months = mapOf(
    "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3,
    "apr" to 4, "april" to 4, "may" to 5, "jun" to 6, "june" to 6, "jul" to 7, "july" to 7,
    "aug" to 8, "august" to 8, "sep" to 9, "sept" to 9, "september" to 9, "oct" to 10, "october" to 10,
    "nov" to 11, "november" to 11, "dec" to 12, "december" to 12
)

/** Dishes people plan around, with the words they are said in. The first form is how the app writes it. */
private val dishes: List<Pair<String, List<List<String>>>> = listOf(
    "tacos" to forms("taco", "tacos"), "pizza" to forms("pizza", "pizzas"),
    "burgers" to forms("burger", "burgers"), "pasta" to forms("pasta"),
    "lasagna" to forms("lasagna", "lasagne"), "curry" to forms("curry", "curries"),
    "ramen" to forms("ramen"), "sushi" to forms("sushi"), "salad" to forms("salad", "salads"),
    "soup" to forms("soup", "soups"), "stew" to forms("stew", "stews"),
    "chili" to forms("chili", "chilis", "chilies", "chilli", "chillies"), "fajitas" to forms("fajita", "fajitas"),
    "quesadillas" to forms("quesadilla", "quesadillas"), "nachos" to forms("nacho", "nachos"),
    "sandwiches" to forms("sandwich", "sandwiches"), "kebabs" to forms("kebab", "kebabs"), "stir fry" to forms("stir fry"),
    "fried rice" to forms("fried rice"), "dumplings" to forms("dumpling", "dumplings"),
    "pho" to forms("pho"), "pad thai" to forms("pad thai"), "tikka masala" to forms("tikka masala"),
    "bolognese" to forms("bolognese"), "meatballs" to forms("meatball", "meatballs"),
    "fish and chips" to forms("fish and chips"),
    "pancakes" to forms("pancake", "pancakes"), "waffles" to forms("waffle", "waffles"),
    "crepes" to forms("crepe", "crepes"), "wontons" to forms("wonton", "wontons"),
    "gyros" to forms("gyro", "gyros"), "hot dogs" to forms("hot dog", "hot dogs"),
    "egg rolls" to forms("egg roll", "egg rolls"), "shawarma" to forms("shawarma"),
    "enchiladas" to forms("enchilada", "enchiladas"), "empanadas" to forms("empanada", "empanadas"),
    "paella" to forms("paella"), "risotto" to forms("risotto"), "gnocchi" to forms("gnocchi"),
    "pierogies" to forms("pierogi", "pierogies"), "mac and cheese" to forms("mac and cheese"),
    "grilled cheese" to forms("grilled cheese"), "french toast" to forms("french toast")
)

private fun forms(vararg said: String) = said.map { it.split(' ') }

private val tokensPattern = Regex("[a-z]+|[0-9]+(?:st|nd|rd|th)?")
private val numberPattern = Regex("[0-9]+")

private fun tokens(text: String) = tokensPattern.findAll(text.lowercase()).map { it.value }.toList()

private fun dayNumber(token: String): Int? =
    numberPattern.find(token)?.value?.toIntOrNull()?.takeIf { it in 1..31 }

private fun at(month: Int, day: Int, year: Int): LocalDate? = try {
    LocalDate.of(year, month, day)
} catch (_: java.time.DateTimeException) { null }

/** The latest month-day on or before [today], the first one after it, and whether the latest is too recent to mean next year. */
private fun monthDay(month: Int, day: Int, today: LocalDate): LocalDate? {
    var previous: LocalDate? = null
    for (year in today.year downTo today.year - 8) {
        val date = at(month, day, year)
        if (date != null && date <= today) { previous = date; break }
    }
    val last = previous ?: return null
    if (last == today) return today
    if (ChronoUnit.DAYS.between(last, today) <= 180) return null
    for (year in today.year..today.year + 8) {
        val date = at(month, day, year)
        if (date != null && date > today) return date
    }
    return null
}

/**
 * Whether a message reads like a meal with a day, worked out only from what was sent and what this phone knows.
 * [planned] are the days that already have an open plan. Null for anything that doesn't clearly ask for one.
 */
internal fun mealOffer(text: String, now: Long, zone: ZoneId, planned: Set<LocalDate>): PlanOffer? {
    val words = tokens(text)
    if (words.any { it in pastWords }) return null

    var making: String? = null
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    // A dish wins over a meal word, wherever it is: "tacos for dinner" plans tacos.
    outer@ for (i in words.indices) {
        for ((name, forms) in dishes) {
            if (forms.any { form -> i + form.size <= words.size && words.subList(i, i + form.size) == form }) {
                making = name
                break@outer
            }
        }
    }
    if (making == null) making = words.firstOrNull { it in mealWords }
    if (making == null) return null

    val found = (0 until words.size).asSequence().mapNotNull { dayAt(words, it, today) }.firstOrNull()
        ?: return null
    if (found in planned) return null
    return PlanOffer(making, found)
}

/** The day a message names at [i], or null. Whole words only: "1/24" and "sat" are not days here. */
private fun dayAt(words: List<String>, i: Int, today: LocalDate): LocalDate? {
    val word = words[i]
    val next = words.getOrNull(i + 1)
    if (word == "today" || word == "tonight") return today
    if (word == "tomorrow") return today.plusDays(1)
    weekdays[word]?.let { return today.plusDays(((it - today.dayOfWeek.value + 7) % 7).toLong()) }
    months[word]?.let { month ->
        next?.let { dayNumber(it)?.let { day -> return monthDay(month, day, today) } }
    }
    dayNumber(word)?.let { day ->
        next?.let { months[it]?.let { month -> return monthDay(month, day, today) } }
    }
    return null
}

/** The "when" row's words: "fri jan 15, 7:00 pm". Always English, like the sentence. */
internal fun whenText(at: Long, zone: ZoneId): String {
    val start = Instant.ofEpochMilli(at).atZone(zone)
    val day = start.toLocalDate()
    val date = "${weekdaysShort[day.dayOfWeek.value - 1]} ${monthsShort[day.monthValue - 1]} ${day.dayOfMonth}"
    val hour = start.hour.let { val h = it % 12; if (h == 0) 12 else h }
    val suffix = if (start.hour < 12) "am" else "pm"
    val time = if (start.minute == 0) "$hour $suffix" else "$hour:${start.minute.toString().padStart(2, '0')} $suffix"
    return "$date, $time"
}

private val meridiemTime = Regex("(?<!\\d)(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)(?!\\d)")
private val clockTime = Regex("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?!\\d)")
private val isoDay = Regex("(?<!\\d)(\\d{4})-(\\d{1,2})-(\\d{1,2})(?!\\d)")

private class WhenTime(val hour: Int, val minute: Int, val found: String)

private fun timeIn(text: String): WhenTime? {
    meridiemTime.findAll(text).lastOrNull()?.let { match ->
        val hour = match.groupValues[1].toIntOrNull() ?: return@let
        val minute = match.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return@let
        val meridiem = match.groupValues[3].filter(Char::isLetter).first()
        if (hour !in 1..12 || minute !in 0..59) return@let
        val h = hour % 12 + if (meridiem == 'p') 12 else 0
        return WhenTime(h, minute, match.value)
    }
    clockTime.findAll(text).lastOrNull()?.let { match ->
        val hour = match.groupValues[1].toIntOrNull() ?: return@let
        val minute = match.groupValues[2].toIntOrNull() ?: return@let
        if (hour in 0..23 && minute in 0..59) return WhenTime(hour, minute, match.value)
    }
    return null
}

private fun dayIn(text: String, today: LocalDate): LocalDate? {
    isoDay.find(text)?.let { match ->
        val year = match.groupValues[1].toIntOrNull()
        val month = match.groupValues[2].toIntOrNull()
        val day = match.groupValues[3].toIntOrNull()
        if (year != null && month != null && day != null) return at(month, day, year)
    }
    val words = tokens(text)
    if (words.isEmpty()) return null
    if ("today" in words || "tonight" in words) return today
    if ("tomorrow" in words) return today.plusDays(1)
    // "jan 15 2027" and "15 jan 2027", where the year matters.
    for (i in words.indices) {
        val year = dayNumber(words[i])?.takeIf { words[i].length == 4 } ?: continue
        val month = words.mapNotNull { months[it] }.firstOrNull() ?: continue
        val day = words.mapNotNull { dayNumber(it)?.takeIf { n -> n in 1..31 } }.firstOrNull { it != year.toInt() }
        if (day != null) return at(month, day, year.toInt())
    }
    for (word in words) weekdayShort[word]?.let {
        return today.plusDays(((it - today.dayOfWeek.value + 7) % 7).toLong())
    }
    return (0 until words.size).asSequence().mapNotNull { dayAt(words, it, today) }.firstOrNull()
}

/**
 * The start a "when" row means, or null when it doesn't read as a day and a time.
 * "fri 7pm", "tomorrow 12:30", "jan 15 7:00 pm" and "2027-01-15 19:00" all work.
 */
internal fun whenAt(text: String, now: Long, zone: ZoneId): Long? {
    val time = timeIn(text) ?: return null
    val dayText = text.replaceFirst(time.found, " ").replace(Regex("[,.;:!?]+"), " ").trim()
    val day = dayIn(dayText, Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) ?: return null
    return try {
        day.atTime(time.hour, time.minute).atZone(zone).toInstant().toEpochMilli()
    } catch (_: java.time.DateTimeException) { null }
}
