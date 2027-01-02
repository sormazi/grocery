package app.grocerylist.local

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

// The decisions for dinner reminders (RFC 006, "Reminders"). Callers pass the time and the zone; this sets no alarm and posts nothing.

internal enum class PlanReminderKind(val id: String) {
    EveningBefore("evening-before"),
    Day("day")
}

/** The reminder starts at [start] and can still be sent until just before [end], in milliseconds. */
internal data class PlanReminderWindow(val kind: PlanReminderKind, val day: LocalDate, val start: Long, val end: Long) {
    fun contains(now: Long): Boolean = now >= start && now < end
}

internal data class PlanReminderId(val list: String, val message: String)

internal data class PlanReminderWake(val kind: PlanReminderKind, val at: Long, val key: String)

/** When this phone first learned of the plan's current local day. */
internal data class PlanDayLearned(val day: LocalDate, val at: Long)

internal fun Plan.day(zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

/** Keeps the first time while the day stays the same, even if the hour moves. A new day starts a new record. */
internal fun planDayLearned(previous: PlanDayLearned?, plan: Plan, now: Long, zone: ZoneId): PlanDayLearned {
    val day = plan.day(zone)
    return if (previous != null && previous.day == day) previous else PlanDayLearned(day, now)
}

internal fun planReminderWindows(plan: Plan, zone: ZoneId): List<PlanReminderWindow> {
    val meal = Instant.ofEpochMilli(plan.at).atZone(zone)
    val day = meal.toLocalDate()
    val before = day.minusDays(1)
    fun time(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    val windows = mutableListOf(
        PlanReminderWindow(PlanReminderKind.EveningBefore, day, time(before, 18), time(before, 22))
    )
    if (meal.toLocalTime() >= LocalTime.of(11, 0)) {
        windows += PlanReminderWindow(PlanReminderKind.Day, day, time(day, 10), plan.at)
    }
    return windows
}

/** Lengths keep identifiers that contain separators apart. The plan's hour isn't part of it. */
internal fun planReminderKey(id: PlanReminderId, kind: PlanReminderKind, plan: Plan, zone: ZoneId): String =
    planReminderKey(id, kind, plan.day(zone))

private fun planReminderKey(id: PlanReminderId, kind: PlanReminderKind, day: LocalDate): String =
    listOf(id.list, id.message, kind.id, day.toString()).joinToString(separator = "") { "${it.length}:$it" }
        .let { "plan-reminder:$it" }

private fun planReminderNames(names: List<String>): String = when {
    names.size == 1 -> names[0]
    names.size <= 3 -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    else -> names.take(3).joinToString(", ") + " and " + (names.size - 3) + " more"
}

/** The sentence for this person, or null when there is nothing to say. */
internal fun planReminderText(
    plan: Plan,
    kind: PlanReminderKind,
    things: List<PlanThing>,
    me: String?,
    zone: ZoneId
): String? {
    val count = planCount(things)
    val names = when (kind) {
        PlanReminderKind.EveningBefore -> count.waiting
        PlanReminderKind.Day -> me?.let { count.bringing[it] }.orEmpty()
    }
    if (names.isEmpty()) return null
    val listed = planReminderNames(names)
    return when (kind) {
        PlanReminderKind.EveningBefore -> "${plan.what} tomorrow: $listed still need someone"
        PlanReminderKind.Day -> {
            val hour = Instant.ofEpochMilli(plan.at).atZone(zone).hour
            val day = if (hour >= 17) "tonight" else "today"
            "${plan.what} $day: you're bringing $listed"
        }
    }
}

/**
 * The next time to wake for this plan. If a window is already open and its reminder hasn't been sent,
 * the time is [now], so a reminder delayed by a restart or brought back by undo is still delivered.
 */
internal fun nextPlanReminder(
    id: PlanReminderId,
    plan: Plan?,
    now: Long,
    zone: ZoneId,
    learnedAt: Long,
    sent: Set<String>,
    things: List<PlanThing>,
    me: String?
): PlanReminderWake? {
    if (plan == null) return null
    return planReminderWindows(plan, zone).asSequence()
        .filter { now < it.end && learnedAt <= it.start }
        .map { it to planReminderKey(id, it.kind, it.day) }
        .filter { (window, key) ->
            key !in sent && planReminderText(plan, window.kind, things, me, zone) != null
        }
        .map { (window, key) -> PlanReminderWake(window.kind, maxOf(now, window.start), key) }
        .minByOrNull { it.at }
}

/** What part 2 reads again right before posting. */
internal data class PlanReminderAllowance(
    val signedIn: Boolean,
    val member: Boolean,
    val notificationsOn: Boolean,
    val flagOn: Boolean
)

internal data class PlanReminderDecision(val key: String, val text: String)

/** Returns the key and sentence to post, or null to stay quiet. [plan] is null when it was deleted. */
internal fun planReminderToShow(
    id: PlanReminderId,
    kind: PlanReminderKind,
    plan: Plan?,
    waitingToBeDeleted: Boolean,
    now: Long,
    zone: ZoneId,
    learnedAt: Long,
    sent: Set<String>,
    things: List<PlanThing>,
    me: String?,
    allowed: PlanReminderAllowance
): PlanReminderDecision? {
    if (plan == null || waitingToBeDeleted) return null
    if (!allowed.signedIn || !allowed.member || !allowed.notificationsOn || !allowed.flagOn) return null
    val window = planReminderWindows(plan, zone).firstOrNull { it.kind == kind } ?: return null
    if (!window.contains(now) || learnedAt > window.start) return null
    val key = planReminderKey(id, kind, window.day)
    if (key in sent) return null
    val text = planReminderText(plan, kind, things, me, zone) ?: return null
    return PlanReminderDecision(key, text)
}
