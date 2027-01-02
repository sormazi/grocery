package app.grocerylist.local

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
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
import org.robolectric.annotation.Config
import java.security.KeyPairGenerator
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Planning a meal on a real shared list, with a server made up here: the offer, the draft on this phone,
 * what sign-out and leaving do to it, and what sharing then undoing takes back. The flag is forced on
 * except where a test turns it off.
 */
@RunWith(RobolectricTestRunner::class)
// Its own sandbox: the drafts, flags and list-switches it exercises must not leak into the other suites.
@Config(sdk = [34])
class PlanFlowTest {
    private val context get() = Fixture.context
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val talk get() = app.talk
    private val shared = "shared-u1-l1.db"
    private var offline = false
    /** What the server has: every change with who made it. */
    private val log = CopyOnWriteArrayList<Pair<String, JSONObject>>()
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

    @Before fun setUp() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }.apply { isAccessible = true }.set(null, null)
        conversations = true
        Flags.resetForTests()
        Flags.start(context, System.currentTimeMillis(), Flags.knownFlags, null, { null }, {}, 99, true, "plan_meal=on")
        MealDrafts.clear(context)
    }
    @After fun clean() {
        close()
        conversations = BuildConfig.CONVERSATION
        Flags.resetForTests()
        MealDrafts.clear(context)
        context.deleteDatabase(shared)
        context.getSharedPreferences("house", 0).edit().clear().commit()
        context.getSharedPreferences("flags", 0).edit().clear().commit()
        ListHandoff.arriving = false
        ListHandoff.shot = null
        ListHandoff.said = ""
        PlanJobs.call = HttpDraftCall
        PlanJobs.address = draftUrl()
        PlanJobs.device = PlanDraft::deviceKey
        Fixture.reset()
    }

    private fun idle() = repeat(8) {
        Memory.queue.submit {}.get()
        Household.network.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun close() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        idle()
    }
    private fun act(block: () -> Unit) { app.runOnUiThread { block() }; idle() }
    private fun answer(after: Long, ops: JSONArray): JSONObject {
        if (offline) throw java.io.IOException("offline")
        ops.objects().forEach { op -> if (log.none { it.second.getString("id") == op.getString("id") }) log += "u1" to JSONObject(op.toString()) }
        val changes = log.withIndex().filter { it.index + 1 > after }.map { (at, change) ->
            JSONObject().put("seq", at + 1).put("actor", change.first).put("payload", JSONObject(change.second.toString()))
        }
        return JSONObject().put("house", "l1").put("revision", log.size).put("changes", JSONArray(changes))
    }
    private fun open() {
        context.getSharedPreferences("house", 0).edit().putString("uid", "u1").putString("names", """{"u1":"avi","u2":"maya"}""").putString("house", "l1")
            .putString("file", shared).putString("lists", """[{"id":"l1","name":"doc night","temporary":false,"owner":"u1"}]""").commit()
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java).create()
        app.household.askSync = { _, after, ops -> answer(after, ops) }
        app.household.listen = { _, _, _, _, _, _, _ -> Quiet }
        controller!!.start().resume().visible()
        idle()
    }
    private object Quiet : WebSocket {
        override fun cancel() {}
        override fun close(code: Int, reason: String?) = true
        override fun queueSize() = 0L
        override fun request() = Request.Builder().url("https://example.com").build()
        override fun send(text: String) = true
        override fun send(bytes: ByteString) = true
    }
    private var ids = 0
    private fun maya(text: String): String = "m${++ids}".also { log += "u2" to saying(it, text)!! }
    /** Enough said between two people that the list reads as a conversation. */
    private fun talking() {
        maya("Where are you?"); maya("lol, on my way"); open()
        log += "u1" to saying("mine", "I'm on my way")!!
        app.household.sync(); idle()
        assertTrue(app.chat.isConversation(app.items))
    }
    private fun fakeDraft() {
        PlanJobs.call = DraftCall { _, _, _ -> 200 to """{"items":["limes","ice"]}""".toByteArray() }
        PlanJobs.address = "https://voice.example/draft"
        PlanJobs.device = { pair.private to null }
    }
    private fun draft() = app.plans.draft

    @Test fun aMealJustSentOffersToPlanIt() {
        talking()
        act { talk.send("tacos tomorrow?") }
        val line = app.plans.line()
        assertTrue(line is PlanLine.Offer)
        assertEquals("plan tacos for tomorrow?",
            (line as PlanLine.Offer).offer.prompt(System.currentTimeMillis(), java.time.ZoneId.systemDefault()))
    }

    @Test fun withTheFlagOffNothingIsOfferedOrInTheMenu() {
        Flags.resetForTests()
        // Off even in a build that forces plan_meal on.
        Flags.start(context, System.currentTimeMillis(), Flags.knownFlags, null, { null }, {}, 99, true, "plan_meal=off")
        talking()
        MealDrafts.save(context, "l1", MealDraft("tacos", 4, System.currentTimeMillis() + 172_800_000, emptyList(), showing = false))
        act { talk.send("tacos for friday?") }
        assertFalse("the menu entry is hidden", app.plans.menu())
        assertNull("no offer and no draft bar", app.plans.line())
    }

    @Test fun signingOutForgetsTheDraft() {
        talking()
        val at = System.currentTimeMillis() + 172_800_000
        MealDrafts.save(context, "l1", MealDraft("tacos", 4, at, listOf(MealThing("limes", false, false))))
        act { app.plans.reload() }
        assertNotNull(app.plans.draft)
        act { app.household.signedOut() }
        assertNull("sign-out clears every draft", MealDrafts.load(context, "l1"))
        assertTrue(context.getSharedPreferences("plan_drafts", 0).all.isEmpty())
    }

    @Test fun beingRemovedFromTheListForgetsTheDraft() {
        talking()
        MealDrafts.save(context, "l1", MealDraft("tacos", 4, System.currentTimeMillis() + 172_800_000, emptyList()))
        act { app.plans.reload() }
        assertNotNull(app.plans.draft)
        // The server answers without the list: this phone was removed or it is gone.
        app.household.askSync = { _, _, _ -> JSONObject() }
        app.household.sync(); idle()
        assertNull("a list this phone left keeps no draft", MealDrafts.load(context, "l1"))
    }

    @Test fun aRotationMidDraftKeepsItAndAKilledRequestReadsAsFailed() {
        talking()
        val at = System.currentTimeMillis() + 172_800_000
        fakeDraft()
        // The request is still running when the screen goes: what is saved must survive the turn.
        val gate = CountDownLatch(1)
        PlanJobs.call = DraftCall { _, _, _ -> gate.await(10, TimeUnit.SECONDS); 200 to """{"items":["limes"]}""".toByteArray() }
        MealDrafts.save(context, "l1", MealDraft("tacos", 4, at, emptyList(), writing = true, showing = true))
        assertTrue(PlanJobs.request(context, "l1", "tacos", 4, at))
        // A new Plans, as a recreated activity makes, still sees the draft as writing.
        act { app.plans.reload() }
        assertTrue(draft()!!.writing)
        gate.countDown()
        waitForDraft()
        act { app.plans.reload() }
        val done = draft()!!
        assertFalse(done.writing)
        assertFalse(done.failed)
        assertEquals(listOf(MealThing("limes", false, false)), done.things)
        // And a draft whose request died with the process reads as failed on the next open.
        MealDrafts.save(context, "l1", MealDraft("tacos", 4, at, emptyList(), writing = true, showing = true))
        act { app.plans.reload() }
        val lost = draft()!!
        assertFalse(lost.writing)
        assertTrue(lost.failed)
        act { app.plans.dismissDraft() }
    }

    @Test fun tryAgainKeepsTheThingsThatWereTyped() {
        talking()
        PlanJobs.call = DraftCall { _, _, _ -> 500 to ByteArray(0) }
        PlanJobs.address = "https://voice.example/draft"
        PlanJobs.device = { pair.private to null }
        val at = System.currentTimeMillis() + 172_800_000
        act { app.plans.draftList("tacos", 4, at) }
        waitForDraft()
        act { app.plans.reload() }
        val failed = draft()!!
        assertTrue(failed.failed)
        act { app.plans.addThing("limes") }
        assertEquals(listOf(MealThing("limes", false, true)), draft()!!.things)
        act { app.plans.retryDraft() }
        waitForDraft()
        act { app.plans.reload() }
        val kept = draft()!!
        assertTrue("the retry asked and failed again", kept.failed)
        assertFalse(kept.writing)
        assertEquals("what was typed survives the retry", listOf(MealThing("limes", false, true)), kept.things)
        fakeDraft()
        act { app.plans.retryDraft() }
        waitForDraft()
        act { app.plans.reload() }
        assertEquals("a good answer keeps them and adds its own",
            listOf(MealThing("limes", false, true), MealThing("limes", false, false), MealThing("ice", false, false)), draft()!!.things)
    }

    @Test fun sharingThenUndoingTakesBackTheMessageAndItsThings() {
        talking()
        fakeDraft()
        val at = System.currentTimeMillis() + 172_800_000
        act { app.plans.draftList("tacos", 4, at) }
        // The answer lands on the main thread; the paper reads it back on reload, as it does on screen.
        waitForDraft()
        act { app.plans.reload() }
        assertNotNull(draft())
        assertFalse(draft()!!.writing)
        assertEquals(2, draft()!!.things.size)
        act { app.plans.share() }
        assertTrue("the plan is a message", talk.messages.any { it.plan == Plan("tacos", 4, at) })
        assertTrue("the things are items", app.items.any { it.name == "limes" } && app.items.any { it.name == "ice" })
        act { app.undo() }
        assertTrue("undo takes the message back", talk.messages.none { it.plan != null })
        assertTrue("undo takes the things back", app.items.none { it.name == "limes" || it.name == "ice" })
        assertNull("the draft is gone", MealDrafts.load(context, "l1"))
    }

    /** The answer comes from another thread. It may already be here, so look at the request and not at the counter. */
    private fun waitForDraft() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (PlanJobs.running() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertFalse("the answer came", PlanJobs.running())
        idle()
    }

    @Test fun aFinishedListSurvivesFoldingUp() {
        talking()
        fakeDraft()
        val at = System.currentTimeMillis() + 172_800_000
        act { app.plans.draftList("tacos", 4, at) }
        act { app.plans.closeDraft() }
        waitForDraft()
        act { app.plans.openDraft() }
        val opened = draft()!!
        assertFalse("opening does not put it back to writing", opened.writing)
        assertEquals(listOf(MealThing("limes", false, false), MealThing("ice", false, false)), opened.things)
        assertEquals(opened.things, MealDrafts.load(context, "l1")!!.things)
    }

    @Test fun foldingUpAsTheAnswerArrivesKeepsTheList() {
        talking()
        val at = System.currentTimeMillis() + 172_800_000
        MealDrafts.save(context, "l1", MealDraft("tacos", 4, at, emptyList(), writing = true, showing = true))
        act { app.plans.reload() }
        // The answer is saved, and the paper is not on screen to read it back.
        PlanJobs.finish(context, "l1", "tacos", 4, at, listOf("limes", "ice"))
        act { app.plans.closeDraft() }
        val saved = MealDrafts.load(context, "l1")!!
        assertFalse(saved.showing)
        assertFalse(saved.writing)
        assertEquals(listOf(MealThing("limes", false, false), MealThing("ice", false, false)), saved.things)
        act { app.plans.addThing("salsa") }
        assertEquals(listOf("limes", "ice", "salsa"), MealDrafts.load(context, "l1")!!.things.map { it.name })
    }

    /** A shared plan on the conversation, made the way the paper shares it. */
    private fun sharedPlan(at: Long = System.currentTimeMillis() + 172_800_000): ChatMessage {
        talking()
        fakeDraft()
        act { app.plans.draftList("tacos", 4, at) }
        waitForDraft()
        act { app.plans.share() }
        return talk.messages.first { it.plan != null }
    }

    @Test fun changingThePlanThenUndoingTakesItBack() {
        val at = System.currentTimeMillis() + 172_800_000
        val plan = sharedPlan(at)
        val later = at + 86_400_000
        act { app.plans.startChange(plan) }
        act { app.plans.finishQuestions(true, "pizza", 6, later) }
        val changed = talk.messages.first { it.id == plan.id }
        assertEquals(Plan("pizza", 6, later), changed.plan)
        act { app.undo() }
        val back = talk.messages.first { it.id == plan.id }
        assertEquals("undo takes the plan back", Plan("tacos", 4, at), back.plan)
        assertEquals("and its sentence", Plan("tacos", 4, at).sentence(System.currentTimeMillis(), java.time.ZoneId.systemDefault()), back.text)
        assertTrue(app.items.any { it.id == plan.id && it.name == normalized(back.text) })
    }

    @Test fun undoAfterAnotherChangeIsAboutThatChange() {
        val at = System.currentTimeMillis() + 172_800_000
        val plan = sharedPlan(at)
        val later = at + 86_400_000
        act { app.plans.startChange(plan) }
        act { app.plans.finishQuestions(true, "pizza", 6, later) }
        assertEquals(Plan("pizza", 6, later), talk.messages.first { it.id == plan.id }.plan)
        // Something else changes words after the plan: undo is about that, never the plan.
        val limes = app.items.first { it.name == "limes" }
        act { app.edit(limes, "guac") }
        act { app.undo() }
        assertEquals("the rename goes back", "limes", app.items.first { it.id == limes.id }.name)
        assertEquals("the plan stays changed", Plan("pizza", 6, later), talk.messages.first { it.id == plan.id }.plan)
        act { app.undo() }
        assertEquals("and stays changed", Plan("pizza", 6, later), talk.messages.first { it.id == plan.id }.plan)
    }

    @Test fun savingAPlanThatDidNotChangeWritesNothing() {
        val at = System.currentTimeMillis() + 172_800_000
        val plan = sharedPlan(at)
        app.household.sync(); idle()
        val sent = log.size
        act { app.plans.startChange(plan) }
        act { app.plans.finishQuestions(true, "tacos", 4, at) }
        app.household.sync(); idle()
        assertEquals("nothing changed, nothing was written", sent, log.size)
        assertEquals(Plan("tacos", 4, at), talk.messages.first { it.id == plan.id }.plan)
    }

    /** After a turn the list and the chat load again; wait for the conversation, not a fixed number of idles. */
    private fun waitConversation() {
        repeat(40) {
            idle()
            if (app.items.any { it.name == "limes" } && app.chat.isConversation(app.items)) return
        }
        error("no conversation after the turn: items=${app.items.size} limes=${app.items.any { it.name == "limes" }} " +
            "conversation=${app.chat.isConversation(app.items)} exists=${app.chat.exists} house=${app.household.house} shown=${app.plans.shown()}")
    }

    @Test fun thePaperStaysOpenWhenThePhoneTurns() {
        val plan = sharedPlan()
        val before = app.plans.view(plan)!!
        act { app.plans.openPaper(plan) }
        assertEquals(plan.id, app.plans.paperId)
        assertEquals(before.rows.map { it.item.id }, app.plans.keptOpen)
        // A turn makes a new activity; what was saved brings the paper back.
        controller!!.recreate()
        waitConversation()
        idle()
        val after = app.plans
        assertEquals("the paper is still open", plan.id, after.paperId)
        assertEquals(before.rows.map { it.item.id }, after.view(plan)?.rows?.map { it.item.id })
    }

    @Test fun thePaperWaitsUntilThePlanCanBeShownAgain() {
        val plan = sharedPlan()
        act { app.plans.openPaper(plan) }
        // The phone turns while plans cannot be shown: the paper waits instead of being lost.
        Flags.resetForTests()
        Flags.start(context, System.currentTimeMillis(), Flags.knownFlags, null, { null }, {}, 99, true, "plan_meal=off")
        controller!!.recreate()
        idle()
        assertNull("nothing is restored while plans are off", app.plans.paperId)
        // Only the flag keeps plans hidden now: the conversation itself is back.
        waitConversation()
        Flags.resetForTests()
        Flags.start(context, System.currentTimeMillis(), Flags.knownFlags, null, { null }, {}, 99, true, "plan_meal=on")
        // The restore runs again when what it waits on changes, not only when the conversation does.
        act { app.toggle(app.items.first { it.name == "limes" }) }
        assertEquals("the paper comes back once plans are shown", plan.id, app.plans.paperId)
    }

    @Test fun thePaperStaysOpenOverTwoTurns() {
        val plan = sharedPlan()
        act { app.plans.openPaper(plan) }
        repeat(2) { turn ->
            controller!!.recreate()
            waitConversation()
            idle()
            assertEquals("the paper is still open after turn ${turn + 1}", plan.id, app.plans.paperId)
        }
    }

    @Test fun aThingAddedOnThePaperKeepsItsPlaceOverATurn() {
        val plan = sharedPlan()
        act { app.plans.openPaper(plan) }
        act { app.plans.addFromPaper("guac") }
        val added = app.items.first { it.name == "guac" }
        assertTrue(added.id in app.plans.keptOpen)
        controller!!.recreate()
        waitConversation()
        idle()
        assertEquals(plan.id, app.plans.paperId)
        assertTrue("the added thing kept its place", added.id in app.plans.keptOpen)
        assertTrue(app.plans.view(plan)!!.rows.any { it.item.id == added.id && !it.taken })
    }

    @Test fun aClosedPaperStaysClosedOverATurn() {
        val plan = sharedPlan()
        act { app.plans.openPaper(plan) }
        act { app.plans.closePaper() }
        assertNull(app.plans.paperId)
        controller!!.recreate()
        waitConversation()
        idle()
        assertNull("a closed paper does not come back", app.plans.paperId)
    }

    @Test fun aNewStartWithoutSavedStateOpensNoPaper() {
        val plan = sharedPlan()
        act { app.plans.openPaper(plan) }
        // Closed for good and started again: no saved state, so the paper does not unfold by itself.
        close()
        open()
        waitConversation()
        idle()
        assertNull("a fresh start opens no paper", app.plans.paperId)
    }

    @Test fun aPaperStillWaitingForItsListSurvivesAnotherSave() {
        val plan = sharedPlan()
        val before = app.plans.view(plan)!!
        act { app.plans.openPaper(plan) }
        val saved = android.os.Bundle()
        act { app.plans.save(saved) }
        // What a new activity makes while its list is still loading: the paper is only kept.
        val waiting = Plans(app)
        waiting.restore(saved)
        assertNull("the paper waits for the list", waiting.paperId)
        // Turning again before the data arrives must not forget it.
        val again = android.os.Bundle()
        waiting.save(again)
        assertEquals(plan.id, again.getString("plan.paper.id"))
        assertEquals("l1", again.getString("plan.paper.list"))
        assertEquals(before.rows.map { it.item.id }.joinToString(","), again.getString("plan.paper.kept"))
        waiting.restoreSavedPaper()
        assertEquals("the kept paper still comes back", plan.id, waiting.paperId)
    }

    @Test fun thePaperIsKeptOnlyForItsOwnList() {
        val plan = sharedPlan()
        act { app.plans.openPaper(plan) }
        val bundle = android.os.Bundle()
        act { app.plans.save(bundle) }
        assertEquals("l1", bundle.getString("plan.paper.list"))
        assertEquals(plan.id, bundle.getString("plan.paper.id"))
        act { app.plans.closePaper() }
        // The same paper offered back under another list's id stays closed.
        val foreign = android.os.Bundle()
        foreign.putString("plan.paper.id", plan.id)
        foreign.putString("plan.paper.list", "another-list")
        act {
            app.plans.restore(foreign)
            app.plans.restoreSavedPaper()
        }
        assertNull("the paper comes back only in its own list", app.plans.paperId)
    }

    @Test fun closingTheQuestionsKeepsOnlyANewTime() {
        talking()
        val at = System.currentTimeMillis() + 172_800_000
        val later = at + 3_600_000
        MealDrafts.save(context, "l1", MealDraft("tacos", 4, at, listOf(MealThing("limes", false, false)), showing = true))
        act { app.plans.reload() }
        act { app.plans.change() }
        act { app.plans.finishQuestions(false, "pasta", 6, later) }
        val kept = MealDrafts.load(context, "l1")!!
        assertEquals("a new meal waits for draft the list", "tacos", kept.what)
        assertEquals("a new number waits for draft the list", 4, kept.people)
        assertEquals("a new time is kept", later, kept.at)
        assertEquals(listOf(MealThing("limes", false, false)), kept.things)
    }
}
