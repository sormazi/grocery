package app.grocerylist.local

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class PlanRemindersTest {
    private val ny = ZoneId.of("America/New_York")
    private val id = PlanReminderId("list-1", "message-1")
    private val evening = PlanReminderKind.EveningBefore
    private val day = PlanReminderKind.Day
    private val all = PlanReminderAllowance(true, true, true, true)

    private fun t(date: String, time: String, zone: ZoneId = ny): Long =
        ZonedDateTime.of(LocalDate.parse(date), java.time.LocalTime.parse(time), zone).toInstant().toEpochMilli()

    private fun plan(time: String = "19:00", date: String = "2027-01-15", zone: ZoneId = ny) =
        Plan("test-meal", 5, t(date, time, zone))

    private fun open(vararg names: String) = names.mapIndexed { i, n -> PlanThing("o$i", n, null, false) }
    private fun mine(vararg names: String) = names.mapIndexed { i, n -> PlanThing("m$i", n, "me", false) }
    private val things = listOf(PlanThing("a", "test-a", null, false), PlanThing("b", "test-b", "me", false))

    private val early = t("2027-01-13", "12:00")

    private fun next(
        p: Plan? = plan(), now: Long = early, learned: Long = early, sent: Set<String> = emptySet(),
        zone: ZoneId = ny, items: List<PlanThing> = things, me: String? = "me"
    ) = nextPlanReminder(id, p, now, zone, learned, sent, items, me)

    private fun show(
        kind: PlanReminderKind, now: Long, p: Plan? = plan(), learned: Long = early,
        sent: Set<String> = emptySet(), zone: ZoneId = ny, items: List<PlanThing> = things,
        allowed: PlanReminderAllowance = all, deleting: Boolean = false, me: String? = "me"
    ) = planReminderToShow(id, kind, p, deleting, now, zone, learned, sent, items, me, allowed)

    private fun sameText(expected: String?, actual: String?) = assertTrue("unexpected reminder text", expected == actual)

    @Test fun bothMomentsAndBothEndsOfTheirWindows() {
        val w = planReminderWindows(plan(), ny)
        assertEquals(2, w.size)
        assertEquals(PlanReminderWindow(evening, LocalDate.parse("2027-01-15"), t("2027-01-14", "18:00"), t("2027-01-14", "22:00")), w[0])
        assertEquals(PlanReminderWindow(day, LocalDate.parse("2027-01-15"), t("2027-01-15", "10:00"), t("2027-01-15", "19:00")), w[1])
        for (window in w) {
            assertNull(show(window.kind, window.start - 1))
            assertNotNull(show(window.kind, window.start))
            assertNotNull(show(window.kind, window.end - 1))
            assertNull(show(window.kind, window.end))
        }
        assertEquals(w[0].start, next()!!.at)
        assertEquals(w[0].start, t("2027-01-14", "18:00"))
        assertNull(next(now = w[1].end))
    }

    @Test fun mealTimesDecideWhetherTheDayReminderExistsAndItsWord() {
        for (time in listOf("00:30", "10:59")) {
            val p = plan(time)
            assertEquals(listOf(evening), planReminderWindows(p, ny).map { it.kind })
            assertNull(show(day, t("2027-01-15", "10:00"), p))
        }
        val eleven = plan("11:00")
        assertEquals(listOf(evening, day), planReminderWindows(eleven, ny).map { it.kind })
        for ((time, word) in listOf("11:00" to "today", "16:59" to "today", "17:00" to "tonight")) {
            sameText("test-meal $word: you're bringing test-b", planReminderText(plan(time), day, things, "me", ny))
        }
    }

    @Test fun aMealJustAfterMidnightHasOnlyTheEveningBefore() {
        val p = plan("00:30")
        val first = next(p)!!
        assertEquals(evening, first.kind)
        assertEquals(t("2027-01-14", "18:00"), first.at)
        assertNull(next(p, now = t("2027-01-14", "18:00"), sent = setOf(first.key)))
    }

    @Test fun learningOfThePlanLateSkipsThatReminder() {
        val p = plan()
        val e = t("2027-01-14", "18:00")
        val d = t("2027-01-15", "10:00")
        for (learned in listOf(t("2027-01-14", "17:59"), e)) {
            assertEquals(evening, next(p, now = learned, learned = learned)!!.kind)
        }
        val lateEvening = t("2027-01-14", "18:01")
        assertEquals(PlanReminderWake(day, d, planReminderKey(id, day, p, ny)), next(p, now = lateEvening, learned = lateEvening))
        assertNull(show(evening, lateEvening, p, learned = lateEvening))
        assertNull(show(evening, e + 1, p, learned = e + 1))

        for (learned in listOf(t("2027-01-15", "09:59"), d)) {
            assertEquals(day, next(p, now = learned, learned = learned)!!.kind)
        }
        val lateDay = t("2027-01-15", "10:01")
        assertNull(next(p, now = lateDay, learned = lateDay))
        assertNull(show(day, lateDay, p, learned = lateDay))
    }

    @Test fun lateWakeInsideAnOpenWindowHappensNow() {
        val late = t("2027-01-14", "21:00")
        val wake = next(now = late)!!
        assertEquals(evening, wake.kind)
        assertEquals(late, wake.at)
        assertEquals(day, next(now = t("2027-01-14", "22:00"))!!.kind)
    }

    @Test fun editingTheHourKeepsTheDayAndEditingTheDayAllowsNewReminders() {
        val first = plan("19:00")
        val learned = planDayLearned(null, first, early, ny)
        val sent = planReminderWindows(first, ny).map { planReminderKey(id, it.kind, first, ny) }.toSet()

        val hour = plan("20:00")
        assertEquals(learned, planDayLearned(learned, hour, t("2027-01-15", "12:00"), ny))
        assertEquals(planReminderKey(id, evening, first, ny), planReminderKey(id, evening, hour, ny))
        assertEquals(planReminderKey(id, day, first, ny), planReminderKey(id, day, hour, ny))
        assertNull(next(hour, sent = sent))

        val other = plan("19:00", "2027-01-16")
        val movedAt = t("2027-01-14", "19:00")
        val newLearned = planDayLearned(learned, other, movedAt, ny)
        assertEquals(PlanDayLearned(LocalDate.parse("2027-01-16"), movedAt), newLearned)
        assertNotEquals(planReminderKey(id, evening, first, ny), planReminderKey(id, evening, other, ny))
        assertEquals(t("2027-01-15", "18:00"), next(other, now = movedAt, learned = newLearned.at, sent = sent)!!.at)

        // Back to the first day after its reminder went out: it doesn't go out again.
        val firstEvening = setOf(planReminderKey(id, evening, first, ny))
        val firstNow = t("2027-01-14", "18:00")
        assertNotNull(show(evening, firstNow, first))
        assertNull(show(evening, t("2027-01-14", "19:30"), first, sent = firstEvening))
        assertEquals(day, next(first, now = t("2027-01-14", "19:30"), sent = firstEvening)!!.kind)
        assertNull(next(first, sent = sent))
    }

    @Test fun keysSeparateListMessageKindAndDayAndAvoidCollisions() {
        val p = plan()
        val keys = listOf(
            planReminderKey(id, evening, p, ny),
            planReminderKey(id, day, p, ny),
            planReminderKey(PlanReminderId("list-2", "message-1"), day, p, ny),
            planReminderKey(PlanReminderId("list-1", "message-2"), day, p, ny),
            planReminderKey(id, day, plan("19:00", "2027-01-16"), ny),
        )
        assertEquals(keys.size, keys.toSet().size)
        assertNotEquals(
            planReminderKey(PlanReminderId("a:1", "b"), day, p, ny),
            planReminderKey(PlanReminderId("a", "1:a:b"), day, p, ny)
        )
        assertNotEquals(
            planReminderKey(PlanReminderId("a1", "2"), day, p, ny),
            planReminderKey(PlanReminderId("a", "12"), day, p, ny)
        )
        val key = planReminderKey(id, day, p, ny)
        val restored = String(key.toByteArray(Charsets.UTF_8), Charsets.UTF_8)
        assertNull(show(day, t("2027-01-15", "10:00"), p, sent = setOf(restored)))
    }

    @Test fun anotherTimeZoneUsesItsOwnLocalTime() {
        val p = plan("19:00") // midnight UTC on January 16
        val utc = ZoneId.of("UTC")
        val w = planReminderWindows(p, utc)
        assertEquals(LocalDate.parse("2027-01-16"), w[0].day)
        assertEquals(t("2027-01-15", "18:00", utc), w[0].start)
        assertEquals(listOf(evening), w.map { it.kind }) // midnight: no day reminder

        val tokyo = ZoneId.of("Asia/Tokyo")
        assertEquals(listOf(evening), planReminderWindows(p, tokyo).map { it.kind }) // 9 am January 16

        val la = ZoneId.of("America/Los_Angeles")
        val western = planReminderWindows(p, la)
        assertEquals(t("2027-01-14", "18:00", la), western[0].start)
        assertEquals(t("2027-01-15", "10:00", la), western[1].start)
        sameText("test-meal today: you're bringing test-b", planReminderText(p, day, things, "me", la))
        sameText("test-meal tonight: you're bringing test-b", planReminderText(p, day, things, "me", ny))
    }

    @Test fun clocksChangeInNewYork() {
        // March 14, 2027: clocks move forward. November 7, 2027: clocks move back.
        for (date in listOf("2027-03-14", "2027-11-07")) {
            val d = LocalDate.parse(date)
            val previous = d.minusDays(1).toString()
            val following = d.plusDays(1).toString()
            for (mealDay in listOf(date, following)) {
                val mealPrevious = LocalDate.parse(mealDay).minusDays(1).toString()
                val p = plan("19:00", mealDay)
                val w = planReminderWindows(p, ny)
                assertEquals(t(mealPrevious, "18:00"), w[0].start)
                assertEquals(t(mealPrevious, "22:00"), w[0].end)
                assertEquals(t(mealDay, "10:00"), w[1].start)
                val hours = (w[1].start - w[0].start) / 3_600_000
                val expected = if (mealDay == date) (if (date == "2027-03-14") 15 else 17) else 16
                assertEquals(expected.toLong(), hours)
            }
            val p = plan("19:00", previous)
            assertEquals(t(d.minusDays(2).toString(), "18:00"), planReminderWindows(p, ny)[0].start)
        }
    }

    @Test fun wordsForEveryNumberAndTheSameNameTwice() {
        val p = plan()
        val cases = listOf(
            emptyList<String>() to null,
            listOf("Test  A") to "Test  A",
            listOf("test-a", "test-a") to "test-a and test-a",
            listOf("test-a", "TEST-B", "test-c") to "test-a, TEST-B and test-c",
            listOf("test-a", "test-a", "test-c", "test-d") to "test-a, test-a, test-c and 1 more",
            listOf("test-a", "test-b", "test-c", "test-d", "test-e") to "test-a, test-b, test-c and 2 more",
        )
        for ((names, listed) in cases) {
            sameText(
                listed?.let { "test-meal tomorrow: $it still need someone" },
                planReminderText(p, evening, open(*names.toTypedArray()), "me", ny)
            )
            sameText(
                listed?.let { "test-meal tonight: you're bringing $it" },
                planReminderText(p, day, mine(*names.toTypedArray()), "me", ny)
            )
        }
    }

    @Test fun takenCrossedOutBoughtAndOtherPeoplesThings() {
        val items = listOf(
            PlanThing("1", "same", null, true),
            PlanThing("2", "same", null, false),
            PlanThing("2", "same", null, false),
            PlanThing("3", "test-c", "me", true),
            PlanThing("4", "test-d", "me", false),
            PlanThing("5", "test-e", "other", false),
        )
        sameText("test-meal tomorrow: same still need someone", planReminderText(plan(), evening, items, "me", ny))
        sameText("test-meal tonight: you're bringing test-d", planReminderText(plan(), day, items, "me", ny))

        val none = listOf(PlanThing("1", "test-a", "other", false), PlanThing("2", "test-b", "me", true))
        assertNull(planReminderText(plan(), evening, none, "me", ny))
        assertNull(planReminderText(plan(), day, none, "me", ny))
        assertNull(next(items = none))
        assertNull(show(evening, t("2027-01-14", "18:00"), items = none))
        assertNull(show(day, t("2027-01-15", "10:00"), items = none))
        assertNull(planReminderText(plan(), day, things, null, ny))
        assertNotNull(planReminderText(plan(), evening, things, "other", ny))
    }

    @Test fun finalCheckRequiresEverything() {
        val now = t("2027-01-15", "10:00")
        val ok = show(day, now)!!
        assertEquals(planReminderKey(id, day, plan(), ny), ok.key)
        sameText("test-meal tonight: you're bringing test-b", ok.text)

        assertNull(show(day, now, p = null))
        assertNull(show(day, now, deleting = true))
        assertNull(show(day, now, sent = setOf(ok.key)))
        assertNull(show(day, now, items = emptyList()))
        for (allowed in listOf(
            all.copy(signedIn = false), all.copy(member = false),
            all.copy(notificationsOn = false), all.copy(flagOn = false)
        )) assertNull(show(day, now, allowed = allowed))

        // A reminder for the evening isn't shown on the day, and a deleted plan schedules nothing.
        assertNull(show(evening, now))
        assertNull(next(p = null))
        // Editing the meal to the morning removes the day reminder before posting.
        assertNull(show(day, now, p = plan("10:59")))
    }
}
