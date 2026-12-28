package app.grocerylist.local

import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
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

/** The real activity: renaming a list, the restock card and the kitchen page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ListsAndRestockTest {
    @get:Rule val screen = createEmptyComposeRule()
    private lateinit var controller: ActivityController<GroceryActivity>
    private val app get() = controller.get()

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
    }
    @After fun clean() {
        controller.pause().stop().destroy()
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        Fixture.reset()
    }

    /** Coffee every 12 days, last bought 13 days ago. Chilli crisp is marked out, tea is in stock. */
    private fun start() {
        val now = System.currentTimeMillis()
        Fixture.open { _, db ->
            db.putStock(Stock("s1", "coffee", "kitchen", "have"))
            db.putStock(Stock("s2", "chilli crisp", "kitchen", "out"))
            db.putStock(Stock("s3", "tea", "kitchen", "have"))
            listOf(61, 49, 37, 25, 13).forEachIndexed { n, days ->
                db.execSQL("""INSERT INTO events(item_id,name,action,source,at_ms,trip_id,stock_id,value)
                    VALUES(?,'coffee','purchase','manual',?,?,'s1','have')""", arrayOf<Any>("c$n", now - days * 86_400_000L, "t$n"))
            }
            db.saveList(listOf(Item("milk"), Item("eggs")))
        }
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().putBoolean("v116WhatsNewSeen", true).commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java)
        val prefs = Fixture.context.getSharedPreferences("GroceryActivity", 0)
        prefs.edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller.setup()
        until { !app.inventoryBusy && app.suggestions.isNotEmpty() }
    }
    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }
    private fun card() = screen.onNodeWithContentDescription("restock card", substring = true)

    @Test fun swipingUpOpensTheCardAndDownClosesIt() {
        start()
        screen.onNodeWithText("coffee and chilli crisp").assertDoesNotExist() // merged into the card's label
        card().assertContentDescriptionContains("coffee and chilli crisp", substring = true)
        screen.onNodeWithText("add to list").assertDoesNotExist()
        card().performTouchInput { swipe(center, center.copy(y = center.y - 300f)) }
        screen.onNodeWithText("usually every 12 days. it has been 13.").assertIsDisplayed()
        card().performTouchInput { swipe(center, center.copy(y = center.y + 300f)) }
        screen.onNodeWithText("add to list").assertDoesNotExist()
    }

    @Test fun addingAndKeepingMoveThroughTheCard() {
        start()
        card().performClick()
        screen.onNodeWithText("add to list").performClick()
        until { app.items.any { it.name == "coffee" } }
        screen.onNodeWithText("out at home.").assertIsDisplayed()
        screen.onNodeWithText("still have it").performClick()
        until { !app.inventoryBusy && app.stock.single { it.name == "chilli crisp" }.level == "have" }
        card().assertDoesNotExist()
        assertEquals(listOf("coffee", "milk", "eggs"), Fixture.open { _, db -> db.listItems() }.map { it.name })
    }

    @Test fun stillHaveItHidesAPredictionWithoutTouchingTheList() {
        start()
        card().performClick()
        screen.onNodeWithText("still have it").performClick()
        until { app.suggestions.isEmpty() }
        screen.onNodeWithText("out at home.").assertIsDisplayed()
        assertEquals(listOf("milk", "eggs"), app.items.map { it.name })
        Memory.queue.submit {}.get()
        assertTrue(Memory(Fixture.context).use { it.suggestions(emptySet(), System.currentTimeMillis(), 0) }.isEmpty())
    }

    @Test fun kitchenIsSearchableAndOutOfSettings() {
        start()
        screen.onNodeWithText("settings").performClick()
        screen.onNodeWithText("tea").assertDoesNotExist()
        screen.onNodeWithText("back").performClick()
        screen.onNodeWithText("home").performClick()
        screen.onNodeWithText("chilli crisp, out").assertIsDisplayed()
        screen.onNode(hasSetTextAction()).performTextInput("TEA")
        screen.onNodeWithText("coffee").assertDoesNotExist()
        screen.onNodeWithText("tea").performClick()
        screen.onNodeWithText("add to list").performClick()
        until { app.items.first().name == "tea" }
        screen.onNodeWithText("on your list").assertIsDisplayed()
    }

    @Test fun talkStaysOnTheListButOutOfHome() {
        start()
        app.runOnUiThread { app.add("lol, where are you?") }
        until { app.items.size == 4 && !app.inventoryBusy }
        screen.onNodeWithText("where are you?").assertIsDisplayed()
        app.runOnUiThread { app.items.filter { it.name != "eggs" }.forEach(app::toggle) }
        until { !app.inventoryBusy }
        app.runOnUiThread { app.confirmPurchases() }
        until { !app.inventoryBusy && app.stock.any { it.name == "milk" } }
        assertEquals("1 item moved home.", app.moved)
        screen.onNodeWithText("home").performClick()
        screen.onNodeWithText("milk").assertIsDisplayed()
        screen.onNodeWithText("lol").assertDoesNotExist()
        screen.onNode(hasSetTextAction()).performTextInput("where")
        screen.onNodeWithText("where are you?").assertIsDisplayed()
    }

    @Test fun personalListCanBeRenamedAndKeepsItsItems() {
        start()
        screen.onNodeWithContentDescription("change or edit lists", substring = true).performClick()
        screen.onNodeWithText("> list settings").performScrollTo().performClick()
        screen.onNode(hasText("personal") and hasSetTextAction()).performTextReplacement("our flat")
        screen.onNodeWithText("save").performClick()
        until { app.household.activeList.name == "our flat" }
        assertEquals("our flat", Fixture.context.personalName)
        assertEquals(listOf("milk", "eggs"), app.items.map { it.name })
        controller.recreate()
        until { !app.inventoryBusy }
        assertEquals("our flat", app.household.activeList.name)
    }

    @Test fun noticingStoresIsExplainedBeforeItTurnsOn() {
        Nearby.available = true
        try {
            start()
            app.runOnUiThread { app.setContent { androidx.compose.material3.Surface { NoticeStores(app) } } }
            screen.onNodeWithText("nearby stores").assertIsOff().performClick()
            screen.onNodeWithText("collects your location in the background, even when the app is closed", substring = true).assertIsDisplayed()
            screen.onNodeWithText("not now").performClick()
            assertFalse(Nearby(app).enabled)
            screen.onNodeWithText("nearby stores").performClick()
            screen.onNodeWithText("agree").performClick()
            screen.onNodeWithText("nearby stores").assertIsOn().performClick()
            assertFalse(Nearby(app).enabled)
        } finally { Nearby.available = BuildConfig.STORES_URL.isNotEmpty() }
    }

    @Test fun aNearbyAlertOpensToItsStore() {
        start()
        controller.newIntent(android.content.Intent(OPEN_ARRIVAL_LIST).putExtra(NEAR_NAME, "Corner Market")
            .putExtra(NEAR_TEXT, "2 of 2 may be here: milk, eggs").putExtra(NEAR_CREDIT, "Google Maps"))
        screen.onNodeWithText("Corner Market").assertIsDisplayed()
        screen.onNodeWithText("Google Maps").assertIsDisplayed()
        screen.onNodeWithContentDescription("Dismiss Corner Market").performClick()
        screen.onNodeWithText("Corner Market").assertDoesNotExist()
    }

    @Test fun aRemovedHomeItemComesBackWithItsPurchases() {
        start()
        val coffee = app.stock.single { it.name == "coffee" }
        screen.onNodeWithText("home").performClick()
        app.runOnUiThread { app.correctStock(coffee, null) }
        until { !app.inventoryBusy }
        assertTrue(app.stock.none { it.name == "coffee" })
        screen.onNodeWithText("undo remove coffee").performClick()
        until { !app.inventoryBusy }
        assertEquals(coffee, app.stock.single { it.name == "coffee" })
        screen.waitForIdle()
        screen.onNodeWithText("undo remove coffee").assertDoesNotExist()
    }

    @Test fun aRemovedStoreComesBack() {
        val shop = Store("corner shop", 40.0, -74.0)
        GroceryData(Fixture.context).stores = listOf(shop)
        start()
        screen.onNodeWithText("stores").performClick()
        screen.onNodeWithContentDescription("Remove corner shop").performClick()
        screen.waitForIdle()
        assertTrue(app.stores.isEmpty())
        screen.onNodeWithText("undo remove corner shop").performClick()
        screen.waitForIdle()
        assertEquals(listOf(shop), GroceryData(Fixture.context).stores)
        GroceryData(Fixture.context).stores = emptyList()
    }
}
