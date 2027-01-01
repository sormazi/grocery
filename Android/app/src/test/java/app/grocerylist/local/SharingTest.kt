package app.grocerylist.local

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.ViewModelProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset

private const val HOUR = 3_600_000L

/** Stands in for the sharing database and records exactly what would leave the phone. */
private class FakeServer : SharingServer {
    val calls = mutableListOf<Pair<String, JSONObject>>()
    var down = false
    override fun call(function: String, body: JSONObject) {
        if (down) throw IOException("offline")
        calls.add(function to JSONObject(body.toString()))
    }
    val rows get() = calls.filter { it.first == "share" }.flatMap { it.second.optJSONArray("purchases")?.objects().orEmpty() }
    val fixes get() = calls.filter { it.first == "share" }.flatMap { it.second.optJSONArray("corrections")?.objects().orEmpty() }
    val products get() = rows.map { it.getString("product") }
}

@RunWith(RobolectricTestRunner::class)
class SharingTest {
    private val server = FakeServer()
    /** Wednesday 2026-12-23, noon UTC. */
    private val now = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
    private fun sharing() = Sharing(Fixture.context, server, ZoneOffset.UTC)
    private fun settle() { Sharing.network.submit {}.get(); shadowOf(Looper.getMainLooper()).idle() }
    @After fun clean() { settle(); Fixture.reset() }

    @Test fun matchesCommonWaysOfWritingAnItem() {
        val products = Products(Fixture.context)
        mapOf("milk" to "milk", "Milk x2" to "milk", "2% milk" to "milk", "organic egg" to "eggs", "eggs (12)" to "eggs",
            "2 lbs ground beef" to "ground beef", "milk 1 gallon" to "milk", "almond milk" to "almond milk",
            "tomatoes" to "tomatoes", "tomato" to "tomatoes", "cherry" to "cherries", "peach" to "peaches"
        ).forEach { (typed, product) -> assertEquals(typed, product, products.match(typed)) }
    }

    @Test fun dropsNamesNotesAndHealthItems() {
        val products = Products(Fixture.context)
        listOf("call dr smith", "milk for sarah's baby", "pregnancy test", "ibuprofen", "prenatal vitamins", "adult diapers",
            "tampons", "wine", "insulin", "", "12").forEach { assertNull(it, products.match(it)) }
    }

    @Test fun nothingIsKeptOrSentWithoutAYes() {
        val sharing = sharing()
        sharing.bought("t1", listOf("milk"), now)
        sharing.decline()
        sharing.bought("t2", listOf("milk"), now)
        sharing.flush(now + 100 * HOUR); settle()
        assertTrue(server.calls.isEmpty())
    }

    @Test fun sendsOnlyProductWeekAndRandomIds() {
        val sharing = sharing()
        sharing.accept(now)
        sharing.bought("t1", listOf("Milk x2", "milk", "call dr smith"), now)
        sharing.flush(now + 25 * HOUR); settle()
        val (function, body) = server.calls.single()
        assertEquals("share", function)
        assertEquals(setOf("secret", "purchases"), body.keys().asSequence().toSet())
        assertTrue(body.getString("secret").matches(Regex("[0-9a-f]{64}")))
        val row = server.rows.single()
        assertEquals(setOf("id", "product", "week"), row.keys().asSequence().toSet())
        assertEquals("milk", row.getString("product"))
        assertEquals("2026-12-21", row.getString("week"))
    }

    @Test fun waitsADaySoUndoneTripsAreNeverSent() {
        val sharing = sharing()
        sharing.accept(now)
        sharing.bought("t1", listOf("milk"), now)
        sharing.bought("t2", listOf("eggs"), now)
        sharing.flush(now + 23 * HOUR); settle()
        assertTrue(server.calls.isEmpty())
        sharing.undone("t1")
        sharing.flush(now + 25 * HOUR); settle()
        assertEquals(listOf("eggs"), server.products)
    }

    @Test fun keepsUnsentPurchasesUntilTheServerAnswersThenSendsThemOnce() {
        sharing().run { accept(now); bought("t1", listOf("milk"), now) }
        server.down = true
        sharing().flush(now + 25 * HOUR); settle()
        server.down = false
        sharing().run { flush(now + 26 * HOUR); settle(); flush(now + 27 * HOUR); settle() }
        assertEquals(listOf("milk"), server.products)
    }

    @Test fun sharesPastPurchasesOnlyWhenGiven() {
        val sharing = sharing()
        sharing.accept(now)
        // The later one was already shared as it happened.
        sharing.addPast(listOf(PastPurchase("t0", "eggs", now - 21 * 24 * HOUR), PastPurchase("t1", "milk", now + HOUR)), now)
        sharing.flush(now + 25 * HOUR); settle()
        assertEquals("2026-11-30", server.rows.single().getString("week"))
    }

    @Test fun sendsLongHistoriesInBatches() {
        val sharing = sharing()
        sharing.accept(now)
        sharing.addPast(List(450) { PastPurchase("t$it", "eggs", now - 24 * HOUR) }, now)
        sharing.flush(now + 25 * HOUR)
        repeat(4) { settle() } // each batch starts after the one before it is confirmed
        assertEquals(0, sharing.waiting)
        assertEquals(listOf(200, 200, 50), server.calls.map { it.second.getJSONArray("purchases").length() })
        assertEquals(450, server.rows.map { it.getString("id") }.toSet().size)
    }

    @Test fun stoppingDeletesWithTheSameSecretAndForgetsUnsent() {
        val sharing = sharing()
        sharing.accept(now)
        sharing.bought("t1", listOf("milk"), now)
        sharing.flush(now + 25 * HOUR); settle()
        sharing.bought("t2", listOf("eggs"), now)
        sharing.stop(); settle()
        assertFalse(sharing.on)
        assertFalse(sharing.deleting)
        assertEquals(listOf("share", "forget"), server.calls.map { it.first })
        assertEquals(server.calls[0].second.getString("secret"), server.calls[1].second.getString("secret"))
        sharing.accept(now)
        sharing.bought("t3", listOf("rice"), now)
        sharing.flush(now + 25 * HOUR); settle()
        assertEquals(listOf("milk", "rice"), server.products)
        assertNotEquals(server.calls[0].second.getString("secret"), server.calls[2].second.getString("secret"))
    }

    @Test fun addingPastPurchasesCanBeUndoneBeforeTheyAreSent() {
        val sharing = sharing()
        val history = listOf(PastPurchase("t0", "eggs", now - 24 * HOUR), PastPurchase("t0", "call dr smith", now - 24 * HOUR))
        sharing.accept(now)
        assertEquals(1, sharing.countPast(history))
        sharing.addPast(history, now)
        sharing.bought("t1", listOf("milk"), now)
        sharing.undoPast(now + HOUR)
        assertFalse(sharing.pastAdded)
        sharing.flush(now + 25 * HOUR); settle()
        assertEquals(listOf("milk"), server.products)
    }

    @Test fun anUndoneStopDeletesNothingAndLosesNothing() {
        val sharing = sharing()
        sharing.accept(now)
        sharing.bought("t1", listOf("milk"), now)
        sharing.flush(now + 25 * HOUR); settle()
        sharing.bought("t2", listOf("eggs"), now)
        sharing.stop(undoable = true); settle()
        assertFalse(sharing.on)
        assertEquals(1, server.calls.size)
        sharing.undoStop()
        assertTrue(sharing.on)
        assertFalse(sharing().deleting)
        sharing.flush(now + 25 * HOUR); settle()
        assertEquals(listOf("milk", "eggs"), server.products)
        sharing.stop(undoable = true)
        sharing.flush(now); settle()
        assertEquals("forget", server.calls.last().first)
        sharing.undoStop()
        assertFalse(sharing.on)
    }

    @Test fun aStopLeftOpenIsFinishedNextTime() {
        sharing().run { accept(now); bought("t1", listOf("milk"), now); flush(now + 25 * HOUR); settle(); stop(undoable = true) }
        sharing().run { assertFalse(on); assertTrue(deleting); flush(now); settle(); assertFalse(deleting) }
        assertEquals("forget", server.calls.last().first)
    }

    @Test fun stoppingBeforeAnythingWasSentNeedsNoServer() {
        val sharing = sharing()
        sharing.accept(now)
        server.down = true
        sharing.stop()
        assertFalse(sharing.deleting)
    }

    @Test fun deletionThatFailsIsRetriedAndBlocksSharingAgain() {
        sharing().run {
            accept(now); bought("t1", listOf("milk"), now); flush(now + 25 * HOUR); settle()
            server.down = true
            stop(); settle()
            assertTrue(deleting)
            assertTrue(deleteFailed)
            accept(now)
            assertFalse(on)
        }
        server.down = false
        sharing().run { flush(now); settle(); assertFalse(deleting) }
        assertEquals("forget", server.calls.last().first)
    }

    private fun fix(words: String, mine: Boolean = true) = sharing().run {
        accept(now)
        corrected("a", words, ChatRule.Proposed, mine, now)
        flush(now + 25 * HOUR); settle()
        server.fixes.last()
    }

    @Test fun aCorrectionCarriesTheWordsTheRuleAndTheWeek() {
        val row = fix(" Longer targetting ")
        assertEquals(setOf("id", "rule", "words", "week"), row.keys().asSequence().toSet())
        assertEquals("longer targetting", row.getString("words"))
        assertEquals("proposed", row.getString("rule"))
        assertEquals("2026-12-21", row.getString("week"))
        assertNotEquals("a", row.getString("id"))
        assertTrue(server.rows.isEmpty())
    }

    @Test fun someoneElsesWordsNeverLeaveThePhone() {
        val row = fix("tified", mine = false)
        assertTrue(row.isNull("words"))
        assertEquals("proposed", row.getString("rule"))
    }

    @Test fun privateLookingWordsAreLeftOut() {
        listOf("tified", "o'brien gate", "one two three four five").forEach { assertEquals(it, it, sendable(it)) }
        listOf("call 555 1234", "sam@example.com", "www.example.com", "one two three four five six", "x".repeat(41), "", "café",
            "ibuprofen", "my insulin", "pregnancy test", "tampons for sam",
            "hemorrhoid cream", "yeast infection", "antidepressants", "chemo", "rehab", "my therapist", "period stuff",
            "self-harm", "self harm", "cutting again", "mental breakdown", "psych ward", "iud", "morning after", "uti", "biopsy", "dialysis",
            "lupus", "crohn's", "crohns", "parkinson's", "suboxone", "cocaine", "weed", "aa meeting", "test results", "dr's note", "anti depressants").forEach { assertNull(it, sendable(it)) }
    }

    @Test fun purchasesAndCorrectionsNeverTravelTogether() {
        val sharing = sharing()
        sharing.accept(now)
        sharing.bought("t1", listOf("milk"), now)
        sharing.corrected("a", "tified", ChatRule.Named, true, now)
        sharing.flush(now + 25 * HOUR)
        repeat(3) { settle() }
        assertEquals(listOf(setOf("secret", "purchases"), setOf("secret", "corrections")), server.calls.map { it.second.keys().asSequence().toSet() })
        assertEquals(0, sharing.waiting)
    }

    @Test fun aStopReachesEveryOpenScreen() {
        Sharing.server = server
        try {
            val first = Sharing.of(Robolectric.buildActivity(GroceryActivity::class.java).get())
            val second = Robolectric.buildActivity(GroceryActivity::class.java).get().sharing
            assertSame(first, second)
            first.accept(now)
            first.stop(); settle()
            second.bought("t1", listOf("milk"), now)
            second.corrected("a", "tified", ChatRule.Named, true, now)
            second.flush(now + 25 * HOUR); settle()
            assertEquals(0, second.waiting)
            assertTrue(server.calls.isEmpty())
        } finally { Sharing.server = null }
    }

    @Test fun noCorrectionIsKeptWithoutAYesOrAfterAnUndo() {
        val sharing = sharing()
        sharing.corrected("a", "tified", ChatRule.Named, true, now)
        sharing.accept(now)
        sharing.corrected("b", "tified", ChatRule.Named, true, now)
        sharing.corrected("b", "tified", ChatRule.Named, true, now)
        assertEquals(1, sharing.waiting)
        sharing.flush(now + 23 * HOUR); settle()
        sharing.uncorrected("b")
        sharing.flush(now + 25 * HOUR); settle()
        assertTrue(server.calls.isEmpty())
    }

    @Test fun stoppingForgetsUnsentCorrectionsAndUndoingItKeepsThem() {
        val sharing = sharing()
        sharing.accept(now)
        sharing.corrected("a", "tified", ChatRule.Named, true, now)
        sharing.stop(undoable = true)
        assertEquals(0, sharing.waiting)
        sharing.undoStop()
        assertEquals(1, sharing.waiting)
        sharing.dropUnsent()
        assertEquals(0, sharing.waiting)
        sharing.corrected("a", "tified", ChatRule.Named, true, now)
        sharing.flush(now + 25 * HOUR); settle()
        sharing.stop(); settle()
        assertEquals(listOf("share", "forget"), server.calls.map { it.first })
        assertFalse(sharing.deleting)
    }

    @Test fun onlySoMuchWaitsOnThePhone() {
        val sharing = sharing()
        sharing.accept(now)
        repeat(103) { sharing.corrected("c$it", if (it < 3) "old" else "new", ChatRule.Named, true, now) }
        assertEquals(100, sharing.waiting)
        sharing.addPast(List(1_010) { PastPurchase("t$it", "eggs", now - 24 * HOUR) }, now)
        assertEquals(1_100, sharing.waiting)
        sharing.flush(now + 25 * HOUR)
        repeat(9) { settle() }
        assertEquals(0, sharing.waiting)
        assertEquals(List(100) { "new" }, server.fixes.map { it.getString("words") })
        assertTrue(server.calls.all { (_, body) -> (body.optJSONArray("corrections")?.length() ?: 0) <= 50 && (body.optJSONArray("purchases")?.length() ?: 0) <= 200 })
    }

    @Test fun offersOnceAndOnlyWhenAServerIsSet() {
        assertFalse(Sharing(Fixture.context, null, ZoneOffset.UTC).run { offer(); asking })
        val sharing = sharing()
        sharing.offer()
        assertTrue(sharing.asking)
        sharing.decline()
        sharing.offer()
        assertFalse(sharing.asking)
        assertFalse(sharing().run { offer(); asking })
    }
}

/** The real activity: asking during setup, and the switch in settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SharingScreenTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val server = FakeServer()
    private lateinit var controller: ActivityController<GroceryActivity>
    private val app get() = controller.get()

    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
    }
    @After fun clean() {
        controller.pause().stop().destroy()
        Memory.queue.submit {}.get()
        Sharing.network.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        Sharing.server = null
        Fixture.reset()
    }
    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }
    private fun start(configured: Boolean = true, newUser: Boolean = false, intent: Intent? = null) {
        Sharing.server = if (configured) server else null
        Fixture.open { _, db -> if (!newUser) db.saveList(listOf(Item("milk", true), Item("eggs"))) }
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java, intent)
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", !newUser).putBoolean("historyNoticeSeen", true).commit()
        controller.setup()
        until { !app.inventoryBusy }
    }
    private fun buy() {
        app.confirmPurchases()
        until { !app.inventoryBusy }
    }

    private val question = "help wingding get better?"
    private val offer = "help wingding get better? optional."
    /** The one line above the list, after a purchase. */
    private fun ask() {
        buy()
        screen.onNodeWithText(offer).assertIsDisplayed()
        screen.onNodeWithText("details").performClick()
        screen.onNodeWithText(question).assertIsDisplayed()
    }

    @Test fun nobodyIsAskedBeforeTheirFirstPurchase() {
        start(newUser = true)
        screen.onNodeWithText("add an item", substring = true).assertExists()
        screen.onNodeWithText(offer).assertDoesNotExist()
        screen.onNodeWithText(question).assertDoesNotExist()
        assertFalse(app.sharing.on)
    }

    @Test fun theOfferNeverCoversTheListAndDismissingItIsANo() {
        start()
        screen.onNodeWithText(offer).assertDoesNotExist()
        buy()
        screen.onNodeWithText(offer).assertIsDisplayed()
        screen.onNodeWithText("eggs").assertIsDisplayed()
        screen.onNodeWithContentDescription("Dismiss $offer").performClick()
        until { !app.sharing.asking }
        screen.onNodeWithText(offer).assertDoesNotExist()
        assertFalse(app.sharing.on)
        app.sharing.offer()
        assertFalse(app.sharing.asking)
    }

    @Test fun purchasesBeforeAnAnswerAreNotKept() {
        start()
        ask()
        assertEquals(0, app.sharing.waiting)
        screen.onNodeWithText("share", substring = false).performClick()
        until { app.sharing.on }
        assertEquals(0, app.sharing.waiting)
    }

    @Test fun yesAndNoAreEquallyEasyToTap() {
        start()
        ask()
        val no = screen.onNodeWithText("no thanks").assertIsDisplayed().assertHasClickAction().getBoundsInRoot()
        val yes = screen.onNodeWithText("share", substring = false).assertIsDisplayed().assertHasClickAction().getBoundsInRoot()
        assertEquals(no.width.value, yes.width.value, 1f)
        assertEquals(no.height.value, yes.height.value, 1f)
        assertEquals(no.top.value, yes.top.value, 1f)
    }

    @Test fun waitsWhileAnInviteIsOpen() {
        start(intent = Intent(Intent.ACTION_VIEW, Uri.parse("grocerylist://join/" + java.util.UUID.randomUUID())))
        assertTrue(app.household.invite.isNotBlank())
        buy()
        screen.onNodeWithText(offer).assertDoesNotExist()
    }

    @Test fun goingBackIsNotAYes() {
        start()
        ask()
        app.runOnUiThread { app.onBackPressedDispatcher.onBackPressed() }
        until { !app.sharing.asking }
        assertFalse(app.sharing.on)
    }

    /** From settings, without a purchase first. */
    private fun share() {
        screen.onNodeWithText("settings").performClick()
        screen.onNodeWithText("> help wingding improve · off").performClick()
        screen.onNodeWithText(question).assertIsDisplayed()
        screen.onNodeWithText("share", substring = false).performClick()
        until { app.sharing.on }
    }

    @Test fun confirmsAYesAndSaysWhatHappensNext() {
        start()
        share()
        screen.onNodeWithText("sharing is on").assertIsDisplayed()
        screen.onNodeWithText("sent a day later", substring = true).assertIsDisplayed()
        screen.onNodeWithText("back").performClick()
        screen.onNodeWithText("settings").assertIsDisplayed()
        assertTrue(app.sharing.on)
    }

    @Test fun saysHowToChangeANo() {
        start()
        ask()
        screen.onNodeWithText("no thanks").performClick()
        screen.onNodeWithText("not sharing. change it in settings.").assertIsDisplayed()
    }

    @Test fun offersPastPurchasesOnlyWhenThereAreSome() {
        start()
        share()
        until { app.sharing.on }
        screen.onNodeWithText("past purchase", substring = true).assertDoesNotExist()
    }

    @Test fun pastPurchasesNeedTheirOwnTapAndCanBeUndone() {
        start()
        buy()
        Thread.sleep(5) // the yes comes after the trip
        share()
        assertEquals(0, app.sharing.waiting)
        until { screen.onAllNodesWithText("> also share 1 past purchase (optional)").fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("> also share 1 past purchase (optional)").performScrollTo().performClick()
        assertEquals(1, app.sharing.waiting)
        screen.onNodeWithText("undo").performScrollTo().performClick()
        assertEquals(0, app.sharing.waiting)
    }

    @Test fun undoingATripTakesItsPurchasesBack() {
        start()
        app.sharing.accept()
        buy()
        assertEquals(1, app.sharing.waiting)
        app.undo()
        until { !app.inventoryBusy }
        assertEquals(0, app.sharing.waiting)
    }

    private fun stopFromSettings() {
        start()
        share()
        screen.onNodeWithText("back").performClick()
        screen.onNodeWithText("> help wingding improve · on").performClick()
        screen.onNodeWithText("stop and delete").performScrollTo().performClick()
        screen.onNodeWithText("sharing is off").assertIsDisplayed()
        assertFalse(app.sharing.on)
    }

    @Test fun settingsCanUndoAStop() {
        stopFromSettings()
        screen.onNodeWithText("undo").performClick()
        screen.onNodeWithText("sharing is on").assertIsDisplayed()
        assertTrue(app.sharing.on)
    }

    @Test fun leavingAfterAStopDeletesAndReturnsToSettings() {
        stopFromSettings()
        screen.onNodeWithText("back").performClick()
        until { !app.sharing.deleting }
        screen.onNodeWithText("> help wingding improve · off").assertIsDisplayed()
    }

    @Test fun aFailedDeleteCanBeRetried() {
        start()
        share()
        app.sharing.bought("t1", listOf("milk"), 0)
        app.sharing.flush()
        until { app.sharing.waiting == 0 }
        server.down = true
        app.sharing.stop()
        until { app.sharing.deleteFailed }
        screen.onNodeWithText("not deleted yet", substring = true).assertIsDisplayed()
        server.down = false
        screen.onNodeWithText("try again").performClick()
        until { !app.sharing.deleting }
        screen.onNodeWithText("what you shared is deleted", substring = true).assertIsDisplayed()
    }

    @Test fun buildsWithoutAServerNeverMentionIt() {
        start(configured = false)
        buy()
        screen.onNodeWithText(question, substring = true).assertDoesNotExist()
        screen.onNodeWithText("settings").performClick()
        screen.onNodeWithText("help wingding", substring = true).assertDoesNotExist()
    }
}
