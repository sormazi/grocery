package app.grocerylist.local

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class PlanTest {
    private val zone = ZoneId.of("America/New_York")
    /** Wednesday, January 13, 2027, 3 pm in New York. */
    private val now = ZonedDateTime.of(2027, 1, 13, 15, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val monday = LocalDate.of(2027, 1, 18)

    private fun row(plan: JSONObject? = null, say: Boolean = true, source: String = "typed", action: String = "add") =
        JSONObject().put("id", "m").put("name", "dinner").put("say", say).put("action", action)
            .put("source", source).apply { if (plan != null) put("plan", plan) }

    private fun planJson(what: String = "tacos", people: Any = 5, at: Any = now + 86_400_000) =
        JSONObject().put("what", what).put("for", people).put("at", at)

    @Test fun readsAPlan() {
        assertEquals(Plan("tacos", 5, now + 86_400_000), planOf(row(planJson())))
        // Ends of every limit.
        assertEquals(Plan("x", 1, -9_000_000_000_000_000_000L), planOf(row(planJson("x", 1, -9.0e18))))
        assertEquals(Plan("x", 50, 9_007_199_254_740_991L), planOf(row(planJson("x", 50, 9_007_199_254_740_991.0))))
        assertEquals(Plan("tacos", 5, now), planOf(row(JSONObject().put("what", " tacos ").put("for", 5).put("at", now))))
        // Emoji are letters here: only control characters and line breaks are refused.
        assertEquals(Plan("tacos 🌮", 2, now), planOf(row(planJson("tacos 🌮", 2, now))))
        // Extra fields are ignored.
        assertNotNull(planOf(row(planJson().put("extra", true))))
    }

    @Test fun refusesWhatIsNotAPlan() {
        // what
        assertNull(planOf(row(planJson(" "))))
        assertNull(planOf(row(planJson("x".repeat(61)))))
        assertNotNull(planOf(row(planJson("x".repeat(60)))))
        assertNull(planOf(row(JSONObject().put("what", "tacos\nsunday").put("for", 5).put("at", now))))
        assertNull(planOf(row(JSONObject().put("what", "tacos").put("for", 5).put("at", now))))
        assertNull(planOf(row(JSONObject().put("what", JSONObject.NULL).put("for", 5).put("at", now))))
        assertNull(planOf(row(JSONObject().put("for", 5).put("at", now))))
        // for
        assertNull(planOf(row(planJson("tacos", "5", now))))
        assertNull(planOf(row(planJson("tacos", 5.5, now))))
        assertNull(planOf(row(planJson("tacos", JSONObject.NULL, now))))
        assertNull(planOf(row(planJson("tacos", 0, now))))
        assertNull(planOf(row(planJson("tacos", 51, now))))
        assertNull(planOf(row(JSONObject().put("what", "tacos").put("at", now))))
        // at
        assertNull(planOf(row(planJson("tacos", 5, "soon"))))
        assertNull(planOf(row(planJson("tacos", 5, 5.5))))
        assertNull(planOf(row(JSONObject().put("what", "tacos").put("for", 5))))
        // the row itself
        assertNull(planOf(row(planJson(), say = false)))
        assertNull(planOf(row(planJson(), source = "restore")))
        assertNull(planOf(row().put("plan", "tacos")))
        assertNull(planOf(JSONObject()))
    }

    @Test fun editsReplaceKeepAndNeverStartAPlan() {
        val first = Plan("tacos", 5, now)
        val second = planJson("pizza", 4, now + 1000)
        fun edit(plan: JSONObject?, say: Boolean = true, source: String = "typed") = JSONObject()
            .put("id", "m").put("name", "dinner").put("say", say).put("action", "edit")
            .put("source", source).apply { if (plan != null) put("plan", plan) }
        assertEquals(Plan("pizza", 4, now + 1000), planAfter(first, edit(second)))
        // Any other edit keeps the plan.
        assertEquals(first, planAfter(first, edit(null)))
        assertEquals(first, planAfter(first, edit(planJson("pizza", 51, now))))
        assertEquals(first, planAfter(first, edit(JSONObject().put("what", "pizza").put("for", 4))))
        assertEquals(first, planAfter(first, edit(second, say = false)))
        assertEquals(first, planAfter(first, edit(second, source = "restore")))
        // A message that was not shared as a plan never becomes one.
        assertNull(planAfter(null, edit(second)))
        // Not an edit row: nothing changes.
        assertEquals(first, planAfter(first, row(second, action = "delete")))
    }

    @Test fun limitsForSharingAndChanging() {
        val limit = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone).plusYears(1).toInstant().toEpochMilli()
        val plan = Plan("tacos", 5, now)
        assertTrue(plan.shareable(1, now, zone))
        assertTrue(plan.shareable(40, now, zone))
        assertFalse(plan.shareable(0, now, zone))
        assertFalse(plan.shareable(41, now, zone))
        assertTrue(plan.changeable(now, zone))
        // Both ends of the window.
        assertTrue(Plan("t", 1, now).shareable(1, now, zone))
        assertTrue(Plan("t", 1, limit).changeable(now, zone))
        assertFalse(Plan("t", 1, now - 1).shareable(1, now, zone))
        assertFalse(Plan("t", 1, limit + 1).changeable(now, zone))
    }

    @Test fun theSentence() {
        fun at(day: Int, hour: Int, minute: Int = 0) =
            ZonedDateTime.of(2027, 1, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("tacos for 5, friday 7 pm. who's getting what?",
            Plan("tacos", 5, at(15, 19)).sentence(now, zone))
        assertEquals("tacos for 5, fri jan 22, 7:30 pm. who's getting what?",
            Plan("tacos", 5, at(22, 19, 30)).sentence(now, zone))
        // Six days away is still a weekday.
        assertEquals("tacos for 5, tuesday 7 pm. who's getting what?",
            Plan("tacos", 5, at(19, 19)).sentence(now, zone))
        // Seven days away is a date.
        assertEquals("tacos for 5, wed jan 20, 7 pm. who's getting what?",
            Plan("tacos", 5, at(20, 19)).sentence(now, zone))
        // Midnight and noon.
        assertTrue(Plan("t", 1, at(15, 0)).sentence(now, zone).contains("12 am"))
        assertTrue(Plan("t", 1, at(15, 12)).sentence(now, zone).contains("12 pm"))
        assertTrue(Plan("t", 1, at(15, 13, 5)).sentence(now, zone).contains("1:05 pm"))
    }

    @Test fun theSentenceIsEnglishOnAnyPhone() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val at = ZonedDateTime.of(2027, 1, 15, 19, 0, 0, 0, zone).toInstant().toEpochMilli()
            assertEquals("tacos for 5, friday 7 pm. who's getting what?", Plan("tacos", 5, at).sentence(now, zone))
        } finally {
            Locale.setDefault(old)
        }
    }

    @Test fun theNightTheClocksChange() {
        // Clocks go forward on March 14, 2027 and back on November 7, 2027 in New York.
        val spring = ZonedDateTime.of(2027, 3, 14, 19, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("tacos for 1, sun mar 14, 7:30 pm. who's getting what?", Plan("tacos", 1, spring).sentence(now, zone))
        val fall = ZonedDateTime.of(2027, 11, 7, 19, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("tacos for 1, sun nov 7, 7:30 pm. who's getting what?", Plan("tacos", 1, fall).sentence(now, zone))
        // Saturday night, March 13, 2027, 11:30 pm: the clocks go forward at 2 am.
        val dstNow = ZonedDateTime.of(2027, 3, 13, 23, 30, 0, 0, zone).toInstant().toEpochMilli()
        fun dstAt(day: Int) = ZonedDateTime.of(2027, 3, day, 19, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("tacos for 1, sunday 7 pm. who's getting what?", Plan("tacos", 1, dstAt(14)).sentence(dstNow, zone))
        assertEquals("tacos for 1, friday 7 pm. who's getting what?", Plan("tacos", 1, dstAt(19)).sentence(dstNow, zone))
        assertEquals("tacos for 1, sat mar 20, 7 pm. who's getting what?", Plan("tacos", 1, dstAt(20)).sentence(dstNow, zone))
    }

    @Test fun theCount() {
        fun thing(id: String, name: String, holder: String? = null, done: Boolean = false) =
            PlanThing(id, name, holder, done)
        val limes = thing("a", "6 limes")
        val limes2 = thing("b", "6 limes")
        val ice = thing("c", "2 bags ice", holder = "maya")
        val cheese = thing("d", "cheese", done = true)
        val count = planCount(listOf(limes, limes2, ice, cheese))
        // Two "6 limes" are two things.
        assertEquals(4, count.total)
        assertEquals(2, count.taken)
        assertEquals(mapOf("maya" to listOf("2 bags ice")), count.bringing)
        assertEquals(listOf("6 limes", "6 limes"), count.waiting)
        // A held thing that is bought is taken but nobody is bringing it.
        val bought = planCount(listOf(thing("e", "limes", holder = "maya", done = true)))
        assertEquals(1, bought.taken)
        assertTrue(bought.bringing.isEmpty())
        // The same id twice is still one thing.
        assertEquals(1, planCount(listOf(limes, limes)).total)
    }

    @Test fun theOffer() {
        fun offer(text: String) = mealOffer(text, now, zone, setOf(monday))
        fun at(month: Int, day: Int) = LocalDate.of(2027, month, day)
        // Offered.
        assertEquals(PlanOffer("tacos", at(1, 15)), offer("dinner at mine friday, tacos?"))
        assertEquals(PlanOffer("pizza", at(1, 13)), offer("pizza tonight?"))
        assertEquals(PlanOffer("bbq", at(1, 16)), offer("bbq on saturday"))
        assertEquals(PlanOffer("brunch", at(1, 17)), offer("Who's in for brunch Sunday"))
        assertEquals(PlanOffer("potluck", at(1, 15)), offer("let's do a potluck on friday"))
        assertEquals(PlanOffer("ramen", at(1, 14)), offer("ramen tomorrow anyone?"))
        assertEquals(PlanOffer("lunch", at(1, 13)), offer("Lunch today at 4?"))
        assertEquals(PlanOffer("picnic", at(1, 23)), offer("picnic jan 23"))
        assertEquals(PlanOffer("lasagna", at(1, 14)), offer("i'm making lasagna on thursday"))
        assertEquals(PlanOffer("dinner", at(1, 24)), offer("Birthday dinner 24 January"))
        assertEquals(PlanOffer("tacos", at(1, 15)), offer("TACO NIGHT FRIDAY!!"))
        assertEquals(PlanOffer("cookout", at(1, 17)), offer("cookout sunday, bring chairs"))
        assertEquals(PlanOffer("burgers", at(1, 16)), offer("burgers saturday?"))
        assertEquals(PlanOffer("breakfast", at(1, 13)), offer("breakfast wednesday?"))
        assertEquals(PlanOffer("curry", at(1, 14)), offer("can we do curry tomorrow night"))
        assertEquals(PlanOffer("chili", at(1, 15)), offer("chilies friday"))
        assertEquals(PlanOffer("soup", at(1, 14)), offer("soup tomorrow"))
        // Quiet.
        listOf(
            "see you friday", "we had tacos friday", "dinner was so good", "pizza?",
            "went to brunch sunday", "get limes tomorrow", "what time is dinner",
            "were you at the bbq saturday", "picnic jan 2", "can you pick up milk today",
            "dinner was great, tacos again friday?", "happy friday",
            "meet at the pizzeria tomorrow", "barbecue sauce", "potluck monday",
            "can you get chicken today", "wrap the gifts tomorrow", "ham and turkey for monday",
            "order the birthday cake friday"
        ).forEach { assertNull("'$it' should stay quiet", offer(it)) }
    }

    @Test fun theOfferKnowsDatesAndLimits() {
        fun offer(text: String, day: LocalDate? = null) =
            mealOffer(text, now, zone, day?.let(::setOf) ?: emptySet())
        // A date without a year that passed within 180 days is over; older ones mean the next one.
        assertNull(offer("picnic dec 30"))
        assertEquals(LocalDate.of(2027, 6, 1), offer("picnic june 1")?.day)
        // Today named by its weekday is today.
        assertEquals(LocalDate.of(2027, 1, 13), offer("tacos wednesday")?.day)
        // No "1/24" and no short weekday names.
        assertNull(offer("tacos 1/24"))
        assertNull(offer("tacos sat"))
        // An open plan on that day keeps it quiet.
        assertNull(offer("tacos friday", LocalDate.of(2027, 1, 15)))
        // A dish beats a meal word wherever it is.
        assertEquals("tacos", offer("dinner at mine friday, tacos?")?.making)
        // Another time of day: "today" is still the same calendar day.
        val late = ZonedDateTime.of(2027, 1, 13, 23, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(LocalDate.of(2027, 1, 13), mealOffer("pizza tonight?", late, zone, emptySet())?.day)
    }
}
