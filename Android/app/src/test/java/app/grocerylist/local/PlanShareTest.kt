package app.grocerylist.local

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.security.KeyPairGenerator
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
        // PlanJobs.finish posts to the main thread; a test that ends before it runs leaves Compose's
        // update stuck for every later class in this process. Run what is pending first.
        shadowOf(Looper.getMainLooper()).idle()
        MealDrafts.clear(context)
        PlanJobs.call = HttpDraftCall
        PlanJobs.address = draftUrl()
        PlanJobs.device = PlanDraft::deviceKey
    }

    @Test fun theWhenIsPickedAndMustStillBeAhead() {
        // The day and time come from the pickers, so what is picked is what is kept.
        assertEquals(at, planAt(LocalDate.of(2027, 1, 15), 19, 0, now, zone))
        assertEquals("fri jan 15, 7 pm", whenText(planAt(LocalDate.of(2027, 1, 15), 19, 0, now, zone)!!, zone))
        assertNotNull("later today is fine", planAt(LocalDate.of(2027, 1, 13), 16, 0, now, zone))
        assertNull("a picked time that has passed is refused", planAt(LocalDate.of(2027, 1, 13), 14, 0, now, zone))
        assertNull("over a year off is refused", planAt(LocalDate.of(2028, 1, 20), 19, 0, now, zone))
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

    /** The worker only asks the server; the draft is read, compared and saved on the main thread. */
    private fun untilFinished(mark: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (PlanJobs.finished.value == mark && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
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
        untilFinished(before)
        assertEquals(before + 1, PlanJobs.finished.value)
        val done = MealDrafts.load(context, "l1")!!
        assertFalse(done.writing)
        assertFalse(done.failed)
        assertTrue("the paper stays open", done.showing)
        assertEquals(listOf(typed, MealThing("limes", false, false)), done.things)
        // A request for other answers doesn't touch this draft.
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, at, emptyList(), writing = true))
        val mark = PlanJobs.finished.value
        PlanJobs.request(context, "l1", "pizza", 4, at + 60_000)
        untilFinished(mark)
        assertEquals(MealDraft("tacos", 5, at, emptyList(), writing = true), MealDrafts.load(context, "l1"))
    }

    @Test fun anAnswerThatArrivesAfterTheDraftMovedOnIsDropped() {
        // The worker asks the server; by the time it answers the person may have folded up and typed.
        PlanJobs.finish(context, "l1", "tacos", 5, at, listOf("limes"))
        assertNull("no draft, nothing saved", MealDrafts.load(context, "l1"))
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, at + 60_000, emptyList(), writing = true))
        PlanJobs.finish(context, "l1", "tacos", 5, at, listOf("limes"))
        assertEquals(MealDraft("tacos", 5, at + 60_000, emptyList(), writing = true), MealDrafts.load(context, "l1"))
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, at, listOf(MealThing("mine", true, true)), writing = true, showing = true))
        PlanJobs.finish(context, "l1", "tacos", 5, at, listOf("limes"))
        val done = MealDrafts.load(context, "l1")!!
        assertFalse(done.writing)
        assertFalse(done.failed)
        assertEquals(listOf(MealThing("mine", true, true), MealThing("limes", false, false)), done.things)
    }

    @Test fun aFailedDraftSaysSoAndKeepsTheTypedOnes() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        PlanJobs.call = DraftCall { _, _, _ -> 500 to ByteArray(0) }
        PlanJobs.address = "https://voice.example/draft"
        PlanJobs.device = { pair.private to null }
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, at, listOf(MealThing("mine", false, true)), writing = true))
        val before = PlanJobs.finished.value
        PlanJobs.request(context, "l1", "tacos", 5, at)
        untilFinished(before)
        val done = MealDrafts.load(context, "l1")!!
        assertTrue(done.failed)
        assertFalse(done.writing)
        assertEquals(listOf(MealThing("mine", false, true)), done.things)
    }

    @Test fun twoPhonesPlanEditsKeepThePlanInEitherOrder() {
        val plan = Plan("tacos", 5, at)
        val message = saying("m1", plan.sentence(now, zone), plan = plan)!!
        val current = ChatMessage("m1", plan.sentence(now, zone), true, "u1", 1, now, plan = plan)
        val editPlan = editing(current, "pizza for 4", Plan("pizza", 4, at + 60_000))!!
        val editWords = "pizza for 4, fri 7 pm. who's getting what?"
        val editText = operation("list").put("rows", JSONArray().put(JSONObject().put("id", "m1")
            .put("name", normalized(editWords)).put("say", true).put("action", "edit").put("source", "typed")
            .put("text", editWords)))
        fun lastPlan(first: JSONObject, second: JSONObject): Plan? {
            val conv = Conversation("u1")
            conv.apply(message, "u1", 1, null)
            conv.apply(first, "u1", 2, null)
            conv.apply(second, "u1", 3, null)
            return conv.all.single().plan
        }
        val pizza = Plan("pizza", 4, at + 60_000)
        assertEquals("the plan edit last wins", pizza, lastPlan(editPlan, editText))
        assertEquals("the plan edit first still wins", pizza, lastPlan(editText, editPlan))
    }

    @Test fun undoAfterSharingTakesBackTheMessageAndItsThings() {
        val file = "shared-u1-l1.db"
        val plan = Plan("tacos", 5, at)
        val sentence = plan.sentence(now, zone)
        fun <T> db(use: (android.database.sqlite.SQLiteDatabase) -> T) = Memory(context, file).use { use(it.writableDatabase) }
        try {
            val share = saying("m1", sentence, also = listOf(
                Change(Item("limes", false, "i1"), "add", "chat", from = listOf("m1")),
                Change(Item("ice", false, "i2"), "add", "chat", from = listOf("m1"))), plan = plan)!!
            db { it.record(share) }
            assertEquals(3, db { it.listItems().size })
            assertEquals(1, db { it.conversation("u1").size })
            // What app.undo() writes for the share's change: every added row back, the message marked say.
            val undo = operation("list").put("rows", JSONArray()
                .put(JSONObject().put("id", "m1").put("name", normalized(sentence)).put("say", true)
                    .put("action", "undo").put("source", "manual"))
                .put(JSONObject().put("id", "i1").put("name", "limes").put("action", "undo").put("source", "manual"))
                .put(JSONObject().put("id", "i2").put("name", "ice").put("action", "undo").put("source", "manual")))
            db { it.record(undo) }
            assertTrue("the message is gone", db { it.conversation("u1") }.isEmpty())
            assertTrue("the things are gone", db { it.listItems().isEmpty() })
        } finally {
            Memory.queue.submit {}.get()
            context.deleteDatabase(file)
        }
    }

    @Test fun anAnswerKeepsAtMostEightyThingsAndAllThatWereTyped() {
        val typed = (1..3).map { MealThing("mine $it", false, true) }
        MealDrafts.save(context, "l1", MealDraft("tacos", 5, at, typed, writing = true, showing = true))
        val items = (1..90).map { "thing $it" }
        PlanJobs.finish(context, "l1", "tacos", 5, at, items)
        val raw = org.json.JSONObject(context.getSharedPreferences("plan_drafts", 0).getString("draft:l1", "{}"))
        assertEquals("saved, not only read back", 80, raw.getJSONArray("things").length())
        val done = MealDrafts.load(context, "l1")!!
        assertEquals(80, done.things.size)
        assertEquals(typed, done.things.take(3))
        assertEquals("thing 77", done.things.last().name)
    }
}
