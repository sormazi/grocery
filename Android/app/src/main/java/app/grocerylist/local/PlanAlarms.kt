package app.grocerylist.local

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

// Dinner reminders on the phone. The contract is docs/rfcs/006-plan-a-meal.md, "Reminders". PlanReminders.kt decides,
// this file wakes the phone, asks the server once more, remembers and shows. Nothing here writes to a log.

private const val LOOK = "app.grocerylist.local.LOOK_AT_PLANS"
/** If Android ends the app while it looks, it looks again after this. */
private const val AGAIN_MS = 15 * 60_000L

/** What this phone remembers about plans. It is not in a backup and is never sent. */
private class PlanMemory(context: Context) {
    private val prefs = context.getSharedPreferences("plan_reminders", Context.MODE_PRIVATE)
    val account: String? get() = prefs.getString("account", null)
    val empty get() = prefs.all.isEmpty()
    private fun read(key: String) = JSONObject(prefs.getString(key, null) ?: "{}")

    private fun key(id: PlanReminderId) = "${id.list}/${id.message}"
    fun learned(id: PlanReminderId): PlanDayLearned? =
        read("learned").optJSONArray(key(id))?.let { PlanDayLearned(LocalDate.parse(it.getString(0)), it.getLong(1)) }

    /** Every sent reminder with the day of its plan. */
    val sent: Set<String> get() = read("sent").keys().asSequence().toSet()

    /** Saves what was learned, and removes what is over. Two days more than needed, because the time zone can change. */
    fun learn(uid: String, learned: Map<PlanReminderId, PlanDayLearned>, today: LocalDate) {
        val days = read("learned")
        learned.forEach { (id, it) -> days.put(key(id), JSONArray().put(it.day.toString()).put(it.at)) }
        val keys = read("sent")
        val oldest = today.minusDays(2)
        days.keys().asSequence().toList().filter { LocalDate.parse(days.getJSONArray(it).getString(0)) < oldest }.forEach(days::remove)
        keys.keys().asSequence().toList().filter { LocalDate.parse(keys.getString(it)) < oldest }.forEach(keys::remove)
        val now = Triple(uid, days.toString(), keys.toString())
        if (now != Triple(account, prefs.getString("learned", null), prefs.getString("sent", null)))
            prefs.edit().putString("account", uid).putString("learned", now.second).putString("sent", now.third).commit()
    }

    /** On disk when this returns true. */
    fun send(key: String, day: LocalDate) = prefs.edit().putString("sent", read("sent").put(key, day.toString()).toString()).commit()
    fun clear() { prefs.edit().clear().commit() }
}

/** A plan in this phone's own copy of a list. */
private class SeenPlan(val id: PlanReminderId, val plan: Plan, val things: List<PlanThing>, val learnedAt: Long)
/** [unread] are lists that couldn't be read just now. */
private class SeenPlans(val plans: List<SeenPlan>, val unread: Set<String>)

internal object PlanAlarms {
    /** 5 is a list's changes and 6 its messages. Each plan has its own, by tag. */
    const val NOTE = 7
    /** Replaced in tests. */
    internal var clock: () -> Long = System::currentTimeMillis
    /**
     * How long the server may take, for all lists together. The contract allows 10 seconds, and a receiver has about as
     * long for everything. A job would have more time, but Android can hold a job back for hours while the phone sleeps.
     */
    internal var syncMs = 7_000L
    /** For tests: the app ends here. */
    internal var beforePost: () -> Unit = {}

    private val queued = AtomicBoolean()
    /** While the server is asked. The end of that sets the alarm. */
    @Volatile private var looking = false

    /** The app or the phone has started. Also takes everything away when the flag went off. */
    fun start(context: Context) {
        val app = context.applicationContext
        Memory.queue.execute { refresh(app, starting = true) }
    }

    /** A list's own copy, the account or the clock changed. Several at once are one. */
    fun changed(context: Context) {
        if (!planMealOn() || !queued.compareAndSet(false, true)) return
        val app = context.applicationContext
        Memory.queue.execute { queued.set(false); refresh(app) }
    }

    private fun account(context: Context) = context.getSharedPreferences("house", 0).getString("uid", null)
    private fun lists(context: Context): Set<String> =
        summaries(context.getSharedPreferences("house", 0).getString("lists", null) ?: "[]").mapNotNullTo(HashSet()) { it.id }
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    private fun tag(id: PlanReminderId) = "plan/${id.list}/${id.message}"

    private fun hears(context: Context, list: String) = Push(context).run { allowed && !muted(list) } &&
        manager(context).getNotificationChannel(LIST_CHANGES)?.importance != NotificationManager.IMPORTANCE_NONE

    private fun clear(context: Context) {
        val memory = PlanMemory(context)
        if (memory.empty) return
        setAlarm(context, null)
        manager(context).run { activeNotifications.filter { it.id == NOTE }.forEach { cancel(it.tag, NOTE) } }
        memory.clear()
    }

    /** Reads every plan, remembers new ones, takes away what is gone and sets the one alarm. On [Memory.queue]. */
    private fun refresh(context: Context, starting: Boolean = false, refused: Set<String> = emptySet()) {
        val uid = account(context)
        if (!planMealOn() || uid == null) return clear(context)
        if (PlanMemory(context).account.let { it != null && it != uid }) clear(context)
        val seen = read(context, uid, starting)
        val there = seen.plans.filter { it.id.list !in refused }.mapTo(HashSet()) { tag(it.id) }
        manager(context).run {
            activeNotifications.filter { it.id == NOTE && it.tag !in there && seen.unread.none { list -> it.tag.startsWith("plan/$list/") } }
                .forEach { cancel(it.tag, NOTE) }
        }
        if (looking) return
        val now = clock()
        val sent = PlanMemory(context).sent
        setAlarm(context, seen.plans.filter { it.id.list !in refused }.mapNotNull { next(context, it, now, sent, uid) }.minOrNull())
    }

    /** An open window of a list that keeps quiet is passed over, or the phone would wake again and again until it closes. */
    private fun next(context: Context, seen: SeenPlan, now: Long, sent: Set<String>, uid: String): Long? {
        fun after(sent: Set<String>) = nextPlanReminder(seen.id, seen.plan, now, ZoneId.systemDefault(), seen.learnedAt, sent, seen.things, uid)
        val first = after(sent) ?: return null
        return if (first.at > now || hears(context, seen.id.list)) first.at else after(sent + first.key)?.at
    }

    private fun setAlarm(context: Context, at: Long?) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val look = Intent(context, PlanAlarmReceiver::class.java).setAction(LOOK)
        if (at == null) {
            PendingIntent.getBroadcast(context, 0, look, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                ?.let { manager.cancel(it); it.cancel() }
        } else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at,
            PendingIntent.getBroadcast(context, 0, look, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
    }

    /** From this phone's own copies. A delete that can still be undone is in them already, so its plan isn't. */
    private fun read(context: Context, uid: String, starting: Boolean = false): SeenPlans {
        val zone = ZoneId.systemDefault()
        val now = clock()
        val memory = PlanMemory(context)
        // The flag was off until now: these plans are not news to this phone, so an open window still counts.
        val known = starting && memory.account == null
        val unread = HashSet<String>()
        val learned = HashMap<PlanReminderId, PlanDayLearned>()
        val plans = lists(context).flatMap { list ->
            val file = listFile(list, uid)
            if (!context.getDatabasePath(file).exists()) return@flatMap emptyList()
            runCatching {
                Memory(context, file).use { it.readableDatabase.plans(uid, members(context, list)) }.map { (message, plan, things) ->
                    val id = PlanReminderId(list, message)
                    val before = memory.learned(id)
                    val day = planDayLearned(before, plan, if (before == null && known) 0 else now, zone)
                    learned[id] = day
                    SeenPlan(id, plan, things, day.at)
                }
            }.getOrElse { unread += list; emptyList() }
        }
        memory.learn(uid, learned, Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
        return SeenPlans(plans, unread)
    }

    private fun members(context: Context, list: String) =
        context.getSharedPreferences("house", 0).getStringSet("members:$list", null)?.takeIf { it.isNotEmpty() }

    private fun SQLiteDatabase.plans(uid: String, members: Set<String>?): List<Triple<String, Plan, List<PlanThing>>> {
        // Most lists have none, and reading a long history takes a moment.
        if (rawQuery("SELECT 1 FROM journal WHERE instr(payload,'\"plan\"') LIMIT 1", null).use { !it.moveToFirst() }) return emptyList()
        val messages = conversation(uid).filter { it.plan != null }
        if (messages.isEmpty()) return emptyList()
        val chat = chatList(uid)
        // What was bought is no longer on the list. It is taken, so neither sentence would name it.
        val items = listItems()
        val holders = chat.holders(items, uid, members = members)
        return messages.map { message ->
            Triple(message.id, message.plan!!, items.filter { message.id in chat.made[it.id].orEmpty() }
                .map { PlanThing(it.id, it.name, holders[it.id]?.key, it.done) })
        }
    }

    /** The alarm went off. Blocks, for about [syncMs] at most: never on the main thread. */
    fun wake(context: Context) {
        val app = context.applicationContext
        val until = SystemClock.elapsedRealtime() + syncMs
        val uid = account(app)
        if (!planMealOn() || uid == null) return onQueue { refresh(app) }
        val refused = HashSet<String>()
        looking = true
        try {
            var due = emptySet<String>()
            onQueue {
                setAlarm(app, clock() + AGAIN_MS)
                val sent = PlanMemory(app).sent
                due = read(app, uid).plans.filter { seen -> next(app, seen, clock(), sent, uid)?.let { it <= clock() } == true }
                    .mapTo(LinkedHashSet()) { it.id.list }
            }
            // The list on the screen keeps itself up to date.
            for (list in due - setOfNotNull(Household.visible)) if (!sync(app, uid, list, until)) refused += list
            onQueue { show(app, uid, refused) }
        } finally {
            onQueue { looking = false; refresh(app, refused = refused) }
        }
    }

    private fun onQueue(body: () -> Unit) {
        try { Memory.queue.submit(body).get() } catch (_: ExecutionException) {}
    }

    /**
     * False when the server says that this person isn't a member. Anything else that goes wrong leaves the phone's own copy.
     * On the one network queue, and never interrupted: it may be renewing the sign-in.
     */
    private fun sync(context: Context, uid: String, list: String, until: Long): Boolean {
        val send = Outbox.send?.invoke(context) ?: return true
        val file = listFile(list, uid)
        val late = AtomicBoolean()
        val answer = Household.network.submit<Boolean> {
            fun gone() = account(context) != uid || !context.getDatabasePath(file).exists()
            if (late.get() || gone()) return@submit true
            Memory(context, file).use {
                val db = it.writableDatabase
                do {
                    val response = send(list, db.cursor(), db.pending())
                    if (!response.has("house")) return@submit false
                    if (gone()) return@submit true
                    db.beginTransaction()
                    try {
                        if (db.receive(response.getJSONArray("changes"))) Household.behind += list
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                } while (!late.get() && (db.cursor() < response.getLong("revision") || db.pending().length() > 0))
            }
            true
        }
        return try { answer.get((until - SystemClock.elapsedRealtime()).coerceAtLeast(0), TimeUnit.MILLISECONDS) }
        catch (_: TimeoutException) { late.set(true); true }
        catch (_: ExecutionException) { true }
    }

    /** Reads everything again. Only what [planReminderToShow] says is shown. */
    private fun show(context: Context, uid: String, refused: Set<String>) {
        if (account(context) != uid) return
        val zone = ZoneId.systemDefault()
        val memory = PlanMemory(context)
        for (seen in read(context, uid).plans) for (kind in PlanReminderKind.entries) {
            val list = seen.id.list
            val said = planReminderToShow(seen.id, kind, seen.plan, false, clock(), zone, seen.learnedAt, memory.sent, seen.things, uid,
                PlanReminderAllowance(account(context) == uid, list in lists(context) && list !in refused, hears(context, list), planMealOn())) ?: continue
            // First remembered, then shown: if the app ends in between, it is never said twice.
            if (!memory.send(said.key, seen.plan.day(zone))) continue
            beforePost()
            post(context, seen.id, said.text)
        }
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: PlanReminderId, text: String) {
        createListChannel(context)
        manager(context).notify(tag(id), NOTE, Notification.Builder(context, LIST_CHANGES)
            .setSmallIcon(R.drawable.ic_grocery)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(opensList(context, id.list)).setAutoCancel(true).build())
    }
}

/** The alarm, a restart, an update of the app, and a change of the clock or the time zone. */
class PlanAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val work: () -> Unit = when (intent.action) {
            LOOK -> { { PlanAlarms.wake(context) } }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> { { PlanAlarms.start(context) } }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> { { PlanAlarms.changed(context) } }
            else -> return
        }
        Flags.start(context.applicationContext)
        val pending: PendingResult? = goAsync()
        Thread({
            try {
                work()
                // Until what was asked for is done, or Android may end the app before the alarm is set.
                Memory.queue.submit {}.get()
            } finally { pending?.finish() }
        }, "plans").start()
    }
}
