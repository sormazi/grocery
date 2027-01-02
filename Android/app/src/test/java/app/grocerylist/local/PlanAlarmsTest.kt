package app.grocerylist.local

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Dinner reminders on the phone (RFC 006, "Reminders"): when it wakes, what it asks the server, and what it shows. */
@RunWith(RobolectricTestRunner::class)
class PlanAlarmsTest {
    private val context get() = Fixture.context
    private val house get() = context.getSharedPreferences("house", 0)
    private val stored get() = context.getSharedPreferences("plan_reminders", 0)
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private val realSend = Outbox.send
    private val realZone = TimeZone.getDefault()
    private val realSync = PlanAlarms.syncMs
    private val ny = ZoneId.of("America/New_York")
    private var now = 0L

    /** What the server has for each list, and how it behaves. */
    private val server = HashMap<String, MutableList<JSONObject>>()
    private val asked = CopyOnWriteArrayList<String>()
    private var answer: (String) -> Unit = {}
    private var notMember = emptySet<String>()

    @Before fun setUp() {
        assertNull("left by another test", Household.visible)
        TimeZone.setDefault(TimeZone.getTimeZone(ny))
        conversations = true
        flag("on")
        PlanAlarms.clock = { now }
        Outbox.send = { { list, after, ops ->
            asked += list
            answer(list)
            val log = server.getOrPut(list) { mutableListOf() }
            if (list in notMember) JSONObject() else {
                ops.objects().forEach { op -> if (log.none { it.getJSONObject("payload").getString("id") == op.getString("id") }) log += row(log.size + 1, "u1", op) }
                JSONObject().put("house", list).put("revision", log.size).put("changes", JSONArray(log.filter { it.getLong("seq") > after }))
            }
        } }
        signIn()
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        now = t("2027-01-13", "12:00")
    }
    @After fun clean() {
        controller?.run { pause().stop().destroy() }
        settle()
        Outbox.send = realSend
        PlanAlarms.clock = System::currentTimeMillis
        PlanAlarms.syncMs = realSync
        PlanAlarms.beforePost = {}
        TimeZone.setDefault(realZone)
        conversations = BuildConfig.CONVERSATION
        Flags.resetForTests()
        Household.behind.clear()
        manager.cancelAll()
        listOf("house", "plan_reminders", "flags", "grocery_ui", "GroceryActivity").forEach { context.getSharedPreferences(it, 0).edit().clear().commit() }
        shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.clear()
        Fixture.reset()
    }

    private fun flag(value: String) {
        Flags.resetForTests()
        Flags.start(context, 1, Flags.knownFlags, null, { null }, {}, 99, true, "plan_meal=$value")
    }
    private fun signIn(user: String = "u1") = house.edit().putString("uid", user)
        .putString("lists", """[{"id":"l1","name":"home","temporary":false,"owner":"u1"},{"id":"l2","name":"trip","temporary":false,"owner":"u1"}]""").commit()
    private fun t(date: String, time: String, zone: ZoneId = ny) =
        ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), zone).toInstant().toEpochMilli()
    private fun file(list: String, user: String = "u1") = "shared-$user-$list.db"
    private fun row(seq: Int, by: String, op: JSONObject) = JSONObject().put("seq", seq).put("actor", by).put("payload", op)
    private fun idle() = repeat(4) {
        Memory.queue.submit {}.get()
        Household.network.submit {}.get()
    }

    private fun tacos(date: String = "2027-01-15", time: String = "19:00") = Plan("tacos", 5, t(date, time))
    private fun sharing(plan: Plan, id: String, vararg things: String) = saying(id, "tacos", plan = plan, also = things.mapIndexed { i, name ->
        Change(Item(name, false, "$id-$i"), "add", "chat", from = listOf(id))
    })!!
    private fun claiming(id: String, name: String) = listOperation(listOf(Change(Item(name, false, id), "claim", "manual")))
    private fun message(list: String = "l1", id: String = "m1") =
        Memory(context, file(list)).use { it.readableDatabase.conversation("u1") }.single { it.id == id }
    /** Someone's change is on the server, and this phone hasn't heard. */
    private fun others(op: JSONObject, by: String = "u2", list: String = "l1") {
        val log = server.getOrPut(list) { mutableListOf() }
        log += row(log.size + 1, by, op)
    }
    /** This phone syncs the list, as the app does when it is open. */
    private fun heard(list: String = "l1") {
        Memory(context, file(list)).use { memory ->
            val db = memory.writableDatabase
            val after = db.cursor()
            db.receive(JSONArray(server[list].orEmpty().filter { it.getLong("seq") > after }))
        }
        idle()
    }
    /** A change made on this phone, not sent yet. */
    private fun mine(op: JSONObject, list: String = "l1", held: Boolean = false) {
        Memory(context, file(list)).use { it.writableDatabase.record(op, held) }
        idle()
    }
    private fun shared(plan: Plan = tacos(), list: String = "l1", id: String = "m1") {
        others(sharing(plan, id, "limes", "ice"), list = list)
        others(claiming("$id-0", "limes"), "u1", list)
        heard(list)
    }
    private fun alarm(): Long? = alarms.also { assertTrue("one alarm for the whole app", it.size <= 1) }.singleOrNull()?.triggerAtTime
    private fun wakeAt(time: Long) { now = time; PlanAlarms.wake(context); idle() }
    private fun shown() = manager.activeNotifications.filter { it.id == PlanAlarms.NOTE }.map { it.notification.extras.getString(Notification.EXTRA_TEXT) }
    private val evening = t("2027-01-14", "18:00")
    private val day = t("2027-01-15", "10:00")
    private val eveningWords = "tacos tomorrow: ice still need someone"
    private val dayWords = "tacos tonight: you're bringing limes"

    // Both moments

    @Test fun bothRemindersComeAtTheirTimeAndOnce() {
        shared()
        assertEquals(evening, alarm())
        wakeAt(evening)
        assertEquals(listOf(eveningWords), shown())
        assertEquals("the plan's list was synced first", listOf("l1"), asked)
        assertEquals(day, alarm())
        manager.cancelAll()
        wakeAt(evening + 60_000)
        assertEquals("once", emptyList<String>(), shown())
        wakeAt(day)
        assertEquals(listOf(dayWords), shown())
        assertNull(alarm())
    }

    @Test fun theAlarmAndTheNotificationSayNoMoreThanTheyShould() {
        shared()
        val intent = shadowOf(alarms.single().operation).savedIntent
        assertNull("nothing but look now", intent.extras)
        assertNull(intent.data)
        assertEquals(AlarmManager.RTC_WAKEUP, alarms.single().type)
        assertTrue("also while the phone sleeps", alarms.single().isAllowWhileIdle)
        wakeAt(evening)
        val note = manager.activeNotifications.single { it.id == PlanAlarms.NOTE }.notification
        assertNull("only the sentence", note.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("shared-list-changes", note.channelId)
        assertEquals("l1", sharedListId(shadowOf(note.contentIntent).savedIntent))
    }

    @Test fun aLateAlarmStillCountsInsideItsWindowOnly() {
        shared()
        wakeAt(t("2027-01-14", "21:59"))
        assertEquals(listOf(eveningWords), shown())
        manager.cancelAll()
        shared(list = "l2")
        wakeAt(t("2027-01-14", "22:00"))
        assertEquals(emptyList<String>(), shown())
        wakeAt(t("2027-01-15", "18:59"))
        assertEquals(listOf(dayWords, dayWords), shown())
    }

    @Test fun aPlanLearnedTooLateSkipsThatReminder() {
        now = evening + 1
        shared()
        assertEquals(day, alarm())
        wakeAt(evening + 2)
        assertEquals(emptyList<String>(), shown())
    }

    @Test fun twoListsAtTheSameTimeHaveTheirOwnNotifications() {
        shared()
        shared(tacos().copy(what = "soup"), "l2")
        wakeAt(evening)
        assertEquals(setOf(eveningWords, "soup tomorrow: ice still need someone"), shown().toSet())
        assertEquals(setOf("l1", "l2"), asked.toSet())
        assertEquals(day, alarm())
    }

    // Changes

    @Test fun movingTheDayAllowsNewRemindersAndMovingTheHourDoesNot() {
        shared()
        wakeAt(evening)
        manager.cancelAll()
        others(editing(message(), "tacos later", tacos(time = "20:00"))!!); heard()
        wakeAt(evening + 60_000)
        assertEquals("the hour", emptyList<String>(), shown())
        others(editing(message(), "tacos saturday", tacos("2027-01-16"))!!); heard()
        assertEquals(t("2027-01-15", "18:00"), alarm())
        wakeAt(t("2027-01-15", "18:00"))
        assertEquals(listOf(eveningWords), shown())
    }

    @Test fun aDeletedPlanTakesItsReminderAlongAndUndoBringsBackOneThatWasNotSent() {
        shared()
        now = evening + 60_000
        val gone = deleting(message())
        mine(gone, held = true)
        assertNull(alarm())
        wakeAt(evening + 120_000)
        assertEquals(emptyList<String>(), shown())
        Memory(context, file("l1")).use { assertTrue(it.writableDatabase.takeBack(gone.getString("id"))) }; idle()
        assertEquals("at once, the window is open", now, alarm())
        wakeAt(now)
        assertEquals(listOf(eveningWords), shown())

        mine(deleting(message()))
        assertEquals("what is showing goes too", emptyList<String>(), shown())
        assertNull(alarm())
    }

    @Test fun anUndoAfterTheWindowBringsNothingBack() {
        shared()
        now = evening + 60_000
        val gone = deleting(message())
        mine(gone, held = true)
        now = t("2027-01-14", "22:00")
        Memory(context, file("l1")).use { it.writableDatabase.takeBack(gone.getString("id")) }; idle()
        assertEquals(day, alarm())
    }

    @Test fun aPlanSharedOnThisPhoneIsSetBeforeItIsSent() {
        Outbox.send = null
        mine(sharing(tacos(), "m1", "limes"))
        assertEquals(evening, alarm())
        wakeAt(evening)
        assertEquals(listOf("tacos tomorrow: limes still need someone"), shown())
    }

    @Test fun whatSomeoneWhoLeftWasGettingStillNeedsSomeone() {
        others(sharing(tacos(), "m1", "limes"))
        others(claiming("m1-0", "limes"), "u3")
        heard()
        assertNull("everything is taken", alarm())
        house.edit().putStringSet("members:l1", setOf("u1", "u2")).commit()
        PlanAlarms.changed(context); idle()
        assertEquals(evening, alarm())
    }

    // Restarts

    @Test fun aRestartBetweenTheKeyAndTheNotificationNeverSendsTwice() {
        shared()
        PlanAlarms.beforePost = { throw IllegalStateException("the app died") }
        wakeAt(evening)
        PlanAlarms.beforePost = {}
        assertEquals(emptyList<String>(), shown())
        PlanAlarms.start(context); idle()
        wakeAt(evening + 60_000)
        assertEquals(emptyList<String>(), shown())
        assertEquals(day, alarm())
    }

    @Test fun afterARestartTheAlarmIsSetAgainAndAnOpenWindowCounts() {
        shared()
        alarms.clear()
        now = evening + 60_000
        receive(Intent.ACTION_BOOT_COMPLETED)
        assertEquals(now, alarm())
        for (action in listOf(Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
            alarms.clear()
            receive(action)
            assertEquals(action, now, alarm())
        }
    }

    private fun receive(action: String) {
        PlanAlarmReceiver().onReceive(context, Intent(action))
        Thread.sleep(200)
        idle()
    }

    @Test fun plansFromBeforeTheFlagCountAsKnownOnlyAtTheStart() {
        flag("off")
        shared()
        now = evening + 60_000
        flag("on")
        PlanAlarms.start(context); idle()
        assertEquals("its window hasn't passed", now, alarm())
    }

    @Test fun aNewPhoneThatSignsInLateSkipsTheReminder() {
        house.edit().clear().commit()
        PlanAlarms.start(context); idle()
        now = evening + 60_000
        signIn()
        shared()
        assertEquals(day, alarm())
    }

    // The connection

    @Test fun whatOthersDidMeanwhileCounts() {
        shared()
        others(claiming("m1-1", "ice"))
        wakeAt(evening)
        assertEquals("everything is taken now", emptyList<String>(), shown())
        assertEquals("the open screen has to read it again", setOf("l1"), Household.behind.toSet())
        assertEquals(day, alarm())
    }

    @Test fun aPlanDeletedByItsMakerMeanwhileIsNotMentioned() {
        shared()
        others(deleting(message()))
        wakeAt(evening)
        assertEquals(emptyList<String>(), shown())
        assertNull(alarm())
    }

    @Test fun withoutAConnectionThePhonesOwnCopyIsUsed() {
        shared()
        answer = { throw IOException("offline") }
        wakeAt(evening)
        assertEquals(listOf(eveningWords), shown())
    }

    @Test fun aSlowServerIsNotWaitedForAndNotInterrupted() {
        shared()
        others(deleting(message()))
        PlanAlarms.syncMs = 300
        val slow = CountDownLatch(1)
        var interrupted = false
        answer = { try { slow.await(20, TimeUnit.SECONDS) } catch (_: InterruptedException) { interrupted = true } }
        now = evening
        val began = System.nanoTime()
        PlanAlarms.wake(context)
        assertTrue("about the limit", (System.nanoTime() - began) / 1_000_000 < 5_000)
        assertEquals(listOf(eveningWords), shown())
        slow.countDown()
        idle()
        assertFalse("it may be renewing the sign-in", interrupted)
        assertEquals("the late answer still arrives", emptyList<String>(), shown())
    }

    @Test fun someoneWhoIsNotAMemberHearsNothing() {
        shared()
        notMember = setOf("l1")
        wakeAt(evening)
        assertEquals(emptyList<String>(), shown())
        assertNull("and it doesn't keep waking", alarm())
    }

    @Test fun aSignOutWhileTheServerIsAskedKeepsQuiet() {
        shared()
        answer = { house.edit().clear().commit() }
        wakeAt(evening)
        assertEquals(emptyList<String>(), shown())
        assertNull(alarm())
        assertTrue(stored.all.isEmpty())
    }

    @Test fun theListIsDeletedWhileTheServerIsAsked() {
        shared()
        answer = { house.edit().putString("lists", "[]").commit() }
        wakeAt(evening)
        assertEquals(emptyList<String>(), shown())
    }

    // Who hears it

    @Test fun aMutedListIsQuietAndDoesNotKeepWaking() {
        shared()
        Push(context).mute("l1", true)
        wakeAt(evening)
        assertEquals(emptyList<String>(), shown())
        assertEquals(day, alarm())
        Push(context).mute("l1", false); idle()
        assertEquals("on again, and the window is open", now, alarm())
    }

    @Test fun notificationsOffForTheWholeAppIsQuietToo() {
        shared()
        shadowOf(manager).setNotificationsEnabled(false)
        wakeAt(evening)
        assertEquals(emptyList<String>(), shown())
        assertEquals(day, alarm())
        shadowOf(manager).setNotificationsEnabled(true)
    }

    @Test fun signingOutRemovesEverything() {
        shared()
        wakeAt(evening)
        assertFalse(stored.all.isEmpty())
        house.edit().clear().commit()
        PlanAlarms.changed(context); idle()
        assertEquals(emptyList<String>(), shown())
        assertNull(alarm())
        assertTrue(stored.all.isEmpty())
    }

    @Test fun anotherAccountStartsEmpty() {
        shared()
        wakeAt(evening)
        signIn("u2")
        PlanAlarms.changed(context); idle()
        assertEquals(emptyList<String>(), shown())
        assertNull("the other account's list isn't read", alarm())
        assertFalse("u1" in stored.all.toString())
    }

    @Test fun leavingAListRemovesItsReminders() {
        shared()
        wakeAt(evening)
        house.edit().putString("lists", "[]").commit()
        context.deleteDatabase(file("l1"))
        PlanAlarms.changed(context); idle()
        assertEquals(emptyList<String>(), shown())
        assertNull(alarm())
    }

    @Test fun flagOffSetsStoresAndShowsNothing() {
        flag("off")
        shared()
        PlanAlarms.start(context); idle()
        wakeAt(evening)
        assertNull(alarm())
        assertTrue(stored.all.isEmpty())
        assertEquals(emptyList<String>(), shown())
        assertTrue("nobody was asked", asked.isEmpty())
    }

    @Test fun turningTheFlagOffTakesEverythingAway() {
        shared()
        wakeAt(evening)
        flag("off")
        PlanAlarms.start(context); idle()
        assertNull(alarm())
        assertEquals(emptyList<String>(), shown())
        assertTrue(stored.all.isEmpty())
    }

    // With the app open

    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private fun settle() = repeat(6) { idle(); shadowOf(Looper.getMainLooper()).idle() }
    private fun open() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }.apply { isAccessible = true }.set(null, null)
        house.edit().putString("house", "l1").putString("file", file("l1")).commit()
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java).create()
        app.household.askSync = { _, _, _ -> throw IOException("offline") }
        controller!!.start().resume().visible()
        settle()
    }

    @Test fun theOpenListShowsWhatWasSyncedForAReminder() {
        shared()
        open()
        assertFalse(app.items.any { it.name == "salsa" })
        controller!!.pause().stop()
        others(listOperation(listOf(Change(Item("salsa", false, "s1"), "add", "typed"))))
        wakeAt(evening)
        assertEquals(listOf(eveningWords), shown())
        controller!!.restart().resume()
        settle()
        assertTrue("also without a connection", app.items.any { it.name == "salsa" })
        assertTrue(Household.behind.isEmpty())
    }

    @Test fun signingOutInTheAppRemovesEverything() {
        shared()
        open()
        wakeAt(evening)
        assertEquals(listOf(eveningWords), shown())
        app.runOnUiThread { app.household.signedOut() }
        settle()
        assertEquals(emptyList<String>(), shown())
        assertNull(alarm())
        assertTrue(stored.all.isEmpty())
    }

    // Clocks

    @Test fun anotherTimeZoneMovesTheAlarm() {
        shared()
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        receive(Intent.ACTION_TIMEZONE_CHANGED)
        assertEquals(t("2027-01-14", "18:00", ZoneId.of("America/Los_Angeles")), alarm())
    }

    @Test fun aClockSetBackWaitsAgain() {
        shared()
        now = evening + 60_000
        receive(Intent.ACTION_TIME_CHANGED)
        assertEquals(now, alarm())
        now = evening - 3_600_000
        receive(Intent.ACTION_TIME_CHANGED)
        assertEquals(evening, alarm())
    }

    /** March 14, 2027: the night has 23 hours in New York. */
    @Test fun theNightWhenTheClocksChange() {
        now = t("2027-03-10", "12:00")
        shared(Plan("tacos", 5, t("2027-03-14", "19:00")))
        assertEquals(t("2027-03-13", "18:00"), alarm())
        wakeAt(t("2027-03-13", "18:00"))
        assertEquals(t("2027-03-14", "10:00"), alarm())
        assertEquals(15 * 3_600_000L, alarm()!! - now)
    }

    @Test fun oldEntriesAreRemoved() {
        shared()
        wakeAt(evening)
        assertTrue("2027-01-15" in stored.all.toString())
        now = t("2027-01-20", "12:00")
        PlanAlarms.changed(context); idle()
        assertFalse("2027-01-15" in stored.all.toString())
    }

    @Test fun onlyItsOwnReceiverAndNotForOtherApps() {
        val info = context.packageManager.getReceiverInfo(android.content.ComponentName(context, PlanAlarmReceiver::class.java), 0)
        assertFalse(info.exported)
    }
}
