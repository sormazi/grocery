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
    val rows get() = calls.filter { it.first == "share_purchases" }.flatMap { it.second.getJSONArray("purchases").objects() }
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

    @Test fun sendsOnlyProductWeekStateAndRandomIds() {
        val sharing = sharing()
        sharing.accept("NY", emptyList(), now)
        sharing.bought("t1", listOf("Milk x2", "milk", "call dr smith"), now)
        sharing.flush(now + 25 * HOUR); settle()
        val (function, body) = server.calls.single()
        assertEquals("share_purchases", function)
        assertEquals(setOf("secret", "state", "purchases"), body.keys().asSequence().toSet())
        assertEquals("NY", body.getString("state"))
        assertTrue(body.getString("secret").matches(Regex("[0-9a-f]{64}")))
        val row = server.rows.single()
        assertEquals(setOf("id", "product", "week"), row.keys().asSequence().toSet())
        assertEquals("milk", row.getString("product"))
        assertEquals("2026-12-21", row.getString("week"))
    }

    @Test fun waitsADaySoUndoneTripsAreNeverSent() {
        val sharing = sharing()
        sharing.accept(null, emptyList(), now)
        sharing.bought("t1", listOf("milk"), now)
        sharing.bought("t2", listOf("eggs"), now)
        sharing.flush(now + 23 * HOUR); settle()
        assertTrue(server.calls.isEmpty())
        sharing.undone("t1")
        sharing.flush(now + 25 * HOUR); settle()
        assertEquals(listOf("eggs"), server.products)
        assertTrue(server.calls.single().second.isNull("state"))
    }

    @Test fun keepsUnsentPurchasesUntilTheServerAnswersThenSendsThemOnce() {
        sharing().run { accept("NY", emptyList(), now); bought("t1", listOf("milk"), now) }
        server.down = true
        sharing().flush(now + 25 * HOUR); settle()
        server.down = false
        sharing().run { flush(now + 26 * HOUR); settle(); flush(now + 27 * HOUR); settle() }
        assertEquals(listOf("milk"), server.products)
    }

    @Test fun sharesPastPurchasesOnlyWhenGiven() {
        val sharing = sharing()
        sharing.accept("NY", listOf(PastPurchase("t0", "eggs", now - 21 * 24 * HOUR)), now)
        sharing.flush(now + 25 * HOUR); settle()
        assertEquals("2026-11-30", server.rows.single().getString("week"))
    }

    @Test fun sendsLongHistoriesInBatches() {
        val sharing = sharing()
        sharing.accept("NY", List(450) { PastPurchase("t$it", "eggs", now - 24 * HOUR) }, now)
        sharing.flush(now + 25 * HOUR)
        repeat(4) { settle() } // each batch starts after the one before it is confirmed
        assertEquals(0, sharing.waiting)
        assertEquals(listOf(200, 200, 50), server.calls.map { it.second.getJSONArray("purchases").length() })
        assertEquals(450, server.rows.map { it.getString("id") }.toSet().size)
    }

    @Test fun stoppingDeletesWithTheSameSecretAndForgetsUnsent() {
        val sharing = sharing()
        sharing.accept("NY", emptyList(), now)
        sharing.bought("t1", listOf("milk"), now)
        sharing.flush(now + 25 * HOUR); settle()
        sharing.bought("t2", listOf("eggs"), now)
        sharing.stop(); settle()
        assertFalse(sharing.on)
        assertFalse(sharing.deleting)
        assertEquals(listOf("share_purchases", "forget_purchases"), server.calls.map { it.first })
        assertEquals(server.calls[0].second.getString("secret"), server.calls[1].second.getString("secret"))
        sharing.accept("NY", emptyList(), now)
        sharing.bought("t3", listOf("rice"), now)
        sharing.flush(now + 25 * HOUR); settle()
        assertEquals(listOf("milk", "rice"), server.products)
        assertNotEquals(server.calls[0].second.getString("secret"), server.calls[2].second.getString("secret"))
    }

    @Test fun deletionThatFailsIsRetriedAndBlocksSharingAgain() {
        sharing().run {
            accept("NY", emptyList(), now); bought("t1", listOf("milk"), now); flush(now + 25 * HOUR); settle()
            server.down = true
            stop(); settle()
            assertTrue(deleting)
            accept("NY", emptyList(), now)
            assertFalse(on)
        }
        server.down = false
        sharing().run { flush(now); settle(); assertFalse(deleting) }
        assertEquals("forget_purchases", server.calls.last().first)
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
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().putBoolean("v116WhatsNewSeen", true).commit()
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

    private val question = "share what you buy?"

    @Test fun asksNewPeopleWhenSetupEndsAndStaysOffUntilTapped() {
        start(newUser = true)
        screen.onNodeWithText("add an item", substring = true).assertExists()
        screen.onNodeWithText(question).assertDoesNotExist()
        screen.onNodeWithText("skip").performClick()
        screen.onNodeWithText(question).assertIsDisplayed()
        assertFalse(app.sharing.on)
        screen.onNodeWithText("no thanks").performClick()
        screen.onNodeWithText("settings").assertIsDisplayed()
        assertFalse(app.sharing.on)
    }

    @Test fun asksPeopleWhoAlreadyFinishedSetup() {
        start()
        screen.onNodeWithText(question).assertIsDisplayed()
        assertFalse(app.sharing.on)
    }

    @Test fun purchasesBeforeAnAnswerAreNotKept() {
        start()
        buy()
        screen.onNodeWithText(question).assertIsDisplayed()
        assertEquals(0, app.sharing.waiting)
        screen.onNodeWithText("share", substring = false).performClick()
        until { app.sharing.on }
        assertEquals(0, app.sharing.waiting)
    }

    @Test fun yesAndNoAreEquallyEasyToTap() {
        start()
        val no = screen.onNodeWithText("no thanks").assertIsDisplayed().assertHasClickAction().getBoundsInRoot()
        val yes = screen.onNodeWithText("share", substring = false).assertIsDisplayed().assertHasClickAction().getBoundsInRoot()
        assertEquals(no.width.value, yes.width.value, 1f)
        assertEquals(no.height.value, yes.height.value, 1f)
        assertEquals(no.top.value, yes.top.value, 1f)
    }

    @Test fun waitsWhenOpenedFromAStoreAlert() {
        start(intent = Intent(OPEN_ARRIVAL_LIST))
        screen.onNodeWithText(question).assertDoesNotExist()
        buy()
        screen.onNodeWithText(question).assertIsDisplayed()
    }

    @Test fun waitsWhileAnInviteIsOpen() {
        start(intent = Intent(Intent.ACTION_VIEW, Uri.parse("grocerylist://join/" + java.util.UUID.randomUUID())))
        assertTrue(app.household.invite.isNotBlank())
        screen.onNodeWithText(question).assertDoesNotExist()
    }

    @Test fun goingBackIsNotAYes() {
        start()
        screen.onNodeWithText(question).assertIsDisplayed()
        app.runOnUiThread { app.onBackPressedDispatcher.onBackPressed() }
        until { !app.sharing.asking }
        assertFalse(app.sharing.on)
    }

    @Test fun pastPurchasesNeedTheirOwnTick() {
        start()
        buy()
        screen.onNodeWithText("share", substring = false).performClick()
        until { app.sharing.on }
        assertEquals(0, app.sharing.waiting)
    }

    @Test fun tickingPastPurchasesQueuesThem() {
        start()
        buy()
        screen.onNodeWithText("also share purchases", substring = true).performScrollTo().performClick()
        screen.onNodeWithText("share", substring = false).performClick()
        until { app.sharing.on }
        assertEquals(1, app.sharing.waiting)
    }

    @Test fun undoingATripTakesItsPurchasesBack() {
        start()
        app.sharing.accept(null, emptyList(), 0)
        buy()
        assertEquals(1, app.sharing.waiting)
        app.undo()
        until { !app.inventoryBusy }
        assertEquals(0, app.sharing.waiting)
    }

    @Test fun settingsCanStopAndDelete() {
        start()
        app.sharing.accept(null, emptyList(), 0)
        screen.onNodeWithText("settings").performClick()
        screen.onNodeWithText("> purchase sharing · on").performClick()
        screen.onNodeWithText("stop and delete what i shared").performClick()
        until { !app.sharing.on }
        screen.onNodeWithText("share what you buy?").assertIsDisplayed()
    }

    @Test fun buildsWithoutAServerNeverMentionIt() {
        start(configured = false)
        buy()
        screen.onNodeWithText("share what you buy?").assertDoesNotExist()
        screen.onNodeWithText("settings").performClick()
        screen.onNodeWithText("purchase sharing", substring = true).assertDoesNotExist()
    }
}
