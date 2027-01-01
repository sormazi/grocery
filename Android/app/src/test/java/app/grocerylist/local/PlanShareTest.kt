package app.grocerylist.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.KeyPairGenerator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** The phone's half of docs/rfcs/006-plan-a-meal.md: the "when" row, the plan on a message, and the draft on this phone. */
@RunWith(RobolectricTestRunner::class)
class PlanShareTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("America/New_York")
    /** Wednesday, January 13, 2027, 3 pm in New York. */
    private val now = ZonedDateTime.of(2027, 1, 13, 15, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val at = ZonedDateTime.of(2027, 1, 15, 19, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Before fun cleanPrefs() = MealDrafts.clear(context)
    @After fun clean() {
        MealDrafts.clear(context)
        PlanJobs.call = HttpDraftCall
        PlanJobs.address = draftUrl()
        PlanJobs.device = PlanDraft::deviceKey
    }

    @Test fun theWhenRowReadsBackWhatItShows() {
        val text = whenText(at, zone)
        assertEquals("fri jan 15, 7 pm", text)
        assertEquals(at, whenAt(text, now, zone))
        listOf("tomorrow 12:30", "fri 7:00 pm", "2027-01-15 19:00", "jan 15 2027 7pm", "today 8:00 am").forEach {
            assertNotNull("'$it' is a day and a time", whenAt(it, now, zone))
        }
        listOf("", "soon", "7pm", "friday", "next week 7pm", "32 jan 7pm").forEach {
            assertNull("'$it' is not", whenAt(it, now, zone))
        }
        // The meridiem time is the one that counts.
        assertEquals(19, Instant.ofEpochMilli(whenAt("jan 15 7pm", now, zone)!!).atZone(zone).hour)
    }

    @Test fun theMakingFieldIsOneLineAndShort() {
        assertEquals("tacos for five", planWhat("  tacos   for\nfive "))
        assertEquals("x".repeat(60), planWhat("x".repeat(60)))
        assertNull(planWhat("   "))
        assertNull(planWhat("x".repeat(61)))
        assertEquals("tacos", planWhat("tacos\u0000"))
    }

    @Test fun theOfferIsInTheSameWords() {
        assertEquals("plan tacos for friday?",
            PlanOffer("tacos", LocalDate.of(2027, 1, 15)).prompt(now, zone))
        assertEquals("plan tacos for tomorrow?",
            PlanOffer("tacos", LocalDate.of(2027, 1, 14)).prompt(now, zone))
        assertEquals("plan tacos for today?",
            PlanOffer("tacos", LocalDate.of(2027, 1, 13)).prompt(now, zone))
    }

    @Test fun oneChangeIsThePlanThenItsThings() {
        val plan = Plan("tacos", 5, at)
        val things = listOf(
            Change(Item("limes", false, "i1"), "add", "chat", from = listOf("m1")),
            Change(Item("ice", false, "i2"), "add", "chat", from = listOf("m1")))
        val op = saying("m1", plan.sentence(now, zone), also = things, plan = plan)!!
        val rows = op.getJSONArray("rows").objects()
        assertEquals(listOf("m1", "i1", "i2"), rows.map { it.getString("id") })
        assertEquals(plan.json().toString(), rows[0].getJSONObject("plan").toString())
        assertEquals(listOf("m1"), rows[1].getJSONArray("from").let { (0 until it.length()).map(it::getString) })
        assertEquals(listOf("m1"), rows[2].getJSONArray("from").let { (0 until it.length()).map(it::getString) })
    }

    @Test fun theJournalReplaysThePlanThroughEditsAndDeletes() {
        val file = "shared-u1-l1.db"
        val plan = Plan("tacos", 5, at)
        val message = saying("m1", plan.sentence(now, zone), plan = plan)!!
        fun <T> db(use: (android.database.sqlite.SQLiteDatabase) -> T) = Memory(context, file).use { use(it.writableDatabase) }
        val read = { db { it.conversation("u1") } }
        try {
            db { it.record(message) }
            assertEquals(plan, read().single().plan)
            // An edit with a plan replaces it; an older app's edit without one keeps it.
            val newer = editing(read().single(), "pizza for 4", Plan("pizza", 4, at + 60_000))!!
            db { it.record(newer) }
            assertEquals(Plan("pizza", 4, at + 60_000), read().single().plan)
            val older = operation("list").put("rows", JSONArray().put(JSONObject().put("id", "m1").put("name", "pizza for 4")
                .put("say", true).put("action", "edit").put("source", "typed")
                .put("text", "pizza for 4, fri 8 pm. who's getting what?")))
            db { it.record(older) }
            assertEquals(Plan("pizza", 4, at + 60_000), read().single().plan)
            db { it.record(deleting(read().single())) }
            assertTrue(read().isEmpty())
        } finally {
            Memory.queue.submit {}.get()
            context.deleteDatabase(file)
        }
    }

    @Test fun anEditOnlyWritesThePlanWhenItChanged() {
        val message = ChatMessage("m1", "tacos", true, "u1", 1, now, plan = Plan("tacos", 5, at))
        assertNull(editing(message, "tacos", Plan("tacos", 5, at)))
        val op = editing(message, "tacos", Plan("pizza", 4, at))!!
        assertEquals(at, op.getJSONArray("rows").getJSONObject(0).getJSONObject("plan").getLong("at"))
        // A message that was not shared as a plan never gains one by an edit.
        val plain = ChatMessage("m2", "hi", true, "u1", 1, now)
        assertNull(editing(plain, "hi", Plan("tacos", 5, at)))
        val kept = editing(plain, "hello", Plan("tacos", 5, at))!!.getJSONArray("rows").getJSONObject(0)
        assertFalse(kept.has("plan"))
    }

    @Test fun theDraftSurvivesAndForgets() {
        val draft = MealDraft("tacos", 5, at, listOf(MealThing("my own", false, true), MealThing("limes", true, false)),
            failed = true, showing = true, writing = true, offerId = "m1")
        MealDrafts.save(context, "l1", draft)
        // A new read, as after a restart, gets the same draft.
        assertEquals(draft, MealDrafts.load(context, "l1"))
        assertNull(MealDrafts.load(context, "l2"))
        MealDrafts.dismiss(context, "l1", "m1")
        assertTrue(MealDrafts.seen(context, "l1", "m1"))
        assertFalse(MealDrafts.seen(context, "l1", "m2"))
        MealDrafts.remove(context, "l1")
        assertNull(MealDrafts.load(context, "l1"))
        assertTrue(MealDrafts.seen(context, "l1", "m1"))
        MealDrafts.clear(context)
        assertFalse(MealDrafts.seen(context, "l1", "m1"))
        // A draft past its day is not brought back.
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, now - 1, emptyList()))
        assertNotNull(MealDrafts.load(context, "l1"))
        // Junk in preferences is no draft.
        context.getSharedPreferences("plan_drafts", 0).edit().putString("draft:l1", "{").commit()
        assertNull(MealDrafts.load(context, "l1"))
    }

    @Test fun oneRequestAtATimeAndItKeepsWhatWasTyped() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        PlanJobs.call = DraftCall { _, _, _ -> 200 to """{"items":["limes","Limes","see://x"]}""".toByteArray() }
        PlanJobs.address = "https://voice.example/draft"
        PlanJobs.device = { pair.private to null }
        val typed = MealThing("my own", done = true, typed = true)
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, at, listOf(typed), writing = true, showing = true))
        val before = PlanJobs.finished.value
        assertTrue(PlanJobs.request(context, "l1", "tacos", 5, at))
        assertFalse("a second request while one runs is refused", PlanJobs.request(context, "l1", "tacos", 5, at))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (PlanJobs.finished.value == before && System.nanoTime() < deadline) Thread.sleep(20)
        assertEquals(before + 1, PlanJobs.finished.value)
        val done = MealDrafts.load(context, "l1")!!
        assertFalse(done.writing)
        assertFalse(done.failed)
        assertEquals(listOf(typed, MealThing("limes", false, false)), done.things)
        // A request for other answers doesn't touch this draft.
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, at, emptyList(), writing = true))
        val mark = PlanJobs.finished.value
        PlanJobs.request(context, "l1", "pizza", 4, at + 60_000)
        val deadline2 = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (PlanJobs.finished.value == mark && System.nanoTime() < deadline2) Thread.sleep(20)
        assertEquals(MealDraft("tacos", 5, at, emptyList(), writing = true), MealDrafts.load(context, "l1"))
    }

    @Test fun aFailedDraftSaysSoAndKeepsTheTypedOnes() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        PlanJobs.call = DraftCall { _, _, _ -> 500 to ByteArray(0) }
        PlanJobs.address = "https://voice.example/draft"
        PlanJobs.device = { pair.private to null }
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, at, listOf(MealThing("mine", false, true)), writing = true))
        val before = PlanJobs.finished.value
        PlanJobs.request(context, "l1", "tacos", 5, at)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (PlanJobs.finished.value == before && System.nanoTime() < deadline) Thread.sleep(20)
        val done = MealDrafts.load(context, "l1")!!
        assertTrue(done.failed)
        assertFalse(done.writing)
        assertEquals(listOf(MealThing("mine", false, true)), done.things)
    }
}
