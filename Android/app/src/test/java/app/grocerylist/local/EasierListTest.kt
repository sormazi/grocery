package app.grocerylist.local

import android.os.Looper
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

/** The everyday trip in the real activity: adding, checking, finishing and taking things back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class EasierListTest {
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
    private fun start(vararg names: String, stock: List<Stock> = emptyList()) {
        Fixture.open { _, db -> db.saveList(names.map { Item(it) }); stock.forEach(db::putStock) }
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java)
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        controller.setup()
        idle()
    }
    private fun idle() {
        screen.waitUntil(20_000) {
            Memory.queue.submit {}.get()
            shadowOf(Looper.getMainLooper()).idle()
            !app.inventoryBusy
        }
        screen.waitForIdle()
    }
    private fun add(text: String) { app.runOnUiThread { app.add(text) }; idle() }
    private fun check(name: String) { screen.onNodeWithContentDescription("Check $name").performClick(); idle() }
    private fun tap(text: String) { screen.onNodeWithText(text).performClick(); idle() }
    private val names get() = app.items.map { it.name }
    private val saved get() = Fixture.open { _, db -> db.listItems() }
    private fun top(name: String) = screen.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top

    // Finishing

    @Test fun oneButtonFinishesTheTrip() {
        start("milk", "eggs")
        screen.onNodeWithText("done shopping").assertDoesNotExist()
        check("milk")
        screen.onNodeWithText("done shopping").assertIsDisplayed()
        tap("done shopping")
        assertEquals(listOf("eggs"), names)
        assertEquals(listOf("milk"), app.stock.map { it.name })
        screen.onNodeWithText("1 item moved home.").assertIsDisplayed()
        screen.onNodeWithText("done shopping").assertDoesNotExist()
        tap("undo purchase")
        assertEquals(listOf("milk" to true, "eggs" to false), app.items.map { it.name to it.done })
    }

    @Test fun nothingElseIsSaidWhileShopping() {
        start("milk", "eggs", stock = listOf(Stock("s1", "tea", "kitchen", "have")))
        controller.pause().stop().destroy()
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("historyNoticeSeen", false).commit()
        controller = Robolectric.buildActivity(GroceryActivity::class.java).setup()
        idle()
        screen.onNodeWithText("list history", substring = true).assertIsDisplayed()
        check("milk")
        screen.onNodeWithText("list history", substring = true).assertDoesNotExist()
    }

    // Taking back

    @Test fun undoAfterACheckUnchecksAndKeepsTheItem() {
        start("eggs")
        add("milk")
        screen.onNodeWithText("undo add").assertExists()
        check("milk")
        screen.onNodeWithText("undo add").assertDoesNotExist()
        tap("undo check")
        assertEquals(listOf("milk" to false, "eggs" to false), app.items.map { it.name to it.done })
        assertEquals(app.items, saved)
        assertNull(app.undoLabel)
    }

    @Test fun undoTakesBackTheLastCheckOnly() {
        start("milk", "eggs")
        check("milk")
        check("eggs")
        tap("undo check")
        assertEquals(listOf("milk" to true, "eggs" to false), app.items.map { it.name to it.done })
    }

    @Test fun undoAfterAnEditBringsTheWordsBack() {
        start("milk")
        app.runOnUiThread { app.edit(app.items[0], "oat milk") }
        idle()
        tap("undo change")
        assertEquals(listOf("milk"), names)
    }

    // Amounts and repeats

    @Test fun addingTheSameThingTwiceKeepsOneLine() {
        start("eggs")
        add("milk")
        add("Milk")
        assertEquals(listOf("milk", "eggs"), names)
        screen.onNodeWithText("milk is already on your list.").assertIsDisplayed()
        assertEquals(1, saved.count { it.name == "milk" })
    }

    @Test fun addingAnAmountChangesTheLineThatIsThere() {
        start("milk")
        val id = app.items.single().id
        add("2 milk, bread")
        assertEquals(listOf("bread", "2 milk"), names)
        assertEquals(id, app.items.last().id)
        assertEquals(app.items, saved)
        tap("undo add")
        assertEquals(listOf("milk"), names)
        assertEquals(app.items, saved)
    }

    @Test fun aPlainNameLeavesTheAmountAlone() {
        start("2 milk")
        add("milk")
        assertEquals(listOf("2 milk"), names)
    }

    @Test fun whatIsAlreadyInTheCartCanBeAddedAgain() {
        start("milk", "eggs")
        check("milk")
        add("milk")
        assertEquals(listOf("milk" to false, "milk" to true, "eggs" to false), app.items.map { it.name to it.done })
    }

    @Test fun talkCanRepeatItself() {
        start("lol")
        add("lol")
        assertEquals(listOf("lol", "lol"), names)
    }

    @Test fun anAmountIsTheSameThingAtHome() {
        start("2 milk", "3 avocados", stock = listOf(Stock("s1", "milk", "kitchen", "low"), Stock("s2", "avocado", "kitchen", "out")))
        check("2 milk")
        check("3 avocados")
        tap("done shopping")
        assertEquals(listOf("s2" to "avocado", "s1" to "milk"), app.stock.map { it.id to it.name })
        assertTrue(app.stock.all { it.level == "have" && it.count == 1 })
        tap("undo purchase")
        assertEquals(mapOf("milk" to "low", "avocado" to "out"), app.stock.associate { it.name to it.level })
        assertEquals("", app.status)
    }

    @Test fun aNewThingComesHomeWithoutItsAmount() {
        start("2 milk", "milk x3")
        app.runOnUiThread { app.items.forEach(app::toggle) }
        idle()
        tap("done shopping")
        assertEquals(listOf("milk"), app.stock.map { it.name })
        tap("undo purchase")
        assertTrue(app.stock.isEmpty())
        assertEquals("", app.status)
    }

    @Test fun whatIsOnTheListInAnyAmountIsNotSaidToRunLow() {
        val stock = listOf(Stock("s1", "milk", "kitchen", "low"))
        assertTrue(lowItems(emptyList(), stock, listOf(Item("2 milk"))).isEmpty())
        start("2 milk", stock = stock)
        app.runOnUiThread { app.restock("milk") }
        idle()
        assertEquals(listOf("2 milk"), names)
    }

    /** Older versions replay the same changes. What is on the list must come out the same. */
    @Test fun aSharedListKeepsOneHomeItemForEveryAmount() {
        start()
        val state = HouseholdState()
        fun buy(id: String, item: Item, time: Long) {
            state.apply(operation("list").put("rows", org.json.JSONArray().put(item.json().put("action", "add"))), "u1")
            state.apply(operation("buy").put("id", id).put("time", time).put("rows", org.json.JSONArray().put(item.json())), "u1")
        }
        buy("t1", Item("milk", true, "a"), 1)
        buy("t2", Item("2 milk", true, "b"), 2)
        assertEquals(listOf("a" to "milk"), state.stock.values.map { it.id to it.name })
        assertEquals(2, state.sales.size)
        assertTrue(state.list.isEmpty())
        state.apply(operation("undo").put("trip", "t2"), "u1")
        assertEquals(listOf("2 milk"), state.list.map { it.name })
        assertEquals(1, state.sales.size)
    }

    // Grouping

    @Test fun theListIsSortedByRoomAsInHome() {
        start("sponges", "milk", "toothpaste", "bread")
        assertTrue(top("kitchen") < top("milk"))
        assertTrue(top("milk") < top("bread"))
        assertTrue(top("bread") < top("bathroom"))
        assertTrue(top("bathroom") < top("toothpaste"))
        assertTrue(top("toothpaste") < top("cleaning"))
        assertTrue(top("cleaning") < top("sponges"))
    }

    @Test fun aRoomSomeoneChoseAtHomeCountsOnTheList() {
        start("milk", "sponges", stock = listOf(Stock("s1", "sponges", "pets", "have")))
        screen.onNodeWithText("pets").assertIsDisplayed()
        screen.onNodeWithText("cleaning").assertDoesNotExist()
    }

    @Test fun aNewItemIsShownWhereverItGoes() {
        start(*Array(25) { "milk ${'a' + it}" })
        add("sponges")
        screen.onNodeWithText("sponges").assertIsDisplayed()
    }

    // Typing

    @Test fun whatWasBoughtBeforeIsOneTapAway() {
        start("eggs", stock = listOf(Stock("s1", "milk", "kitchen", "have"), Stock("s2", "eggs", "kitchen", "have")))
        screen.onNode(hasSetTextAction()).performTextInput("mi")
        screen.onNodeWithText("milk").performClick()
        idle()
        assertEquals(listOf("milk", "eggs"), names)
        screen.onNode(hasSetTextAction()).performTextInput("eg")
        assertEquals("only the line on the list", 1, screen.onAllNodesWithText("eggs").fetchSemanticsNodes().size)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-mdpi", fontScale = 1.5f)
    fun everythingForATripFitsASmallScreenWithLargeText() {
        start("milk", "sponges", "eggs")
        check("milk")
        listOf("done shopping", "undo check", "kitchen", "eggs", "stores", "settings").forEach { screen.onNodeWithText(it).assertIsDisplayed() }
        screen.onNode(hasSetTextAction()).assertIsDisplayed()
        assertTrue(screen.onNodeWithText("done shopping").fetchSemanticsNode().size.height >= 48)
    }

    @Test @Config(qualifiers = "w320dp-h480dp-mdpi", fontScale = 1.5f)
    fun suggestionsFitASmallScreenWithLargeText() {
        start("eggs", stock = listOf(Stock("s1", "milk", "kitchen", "have"), Stock("s2", "mint", "kitchen", "have"), Stock("s3", "miso paste", "kitchen", "have")))
        screen.onNode(hasSetTextAction()).performTextInput("mi")
        screen.waitForIdle()
        screen.onNodeWithText("milk").assertIsDisplayed()
        screen.onNode(hasSetTextAction()).assertIsDisplayed()
        screen.onNodeWithText("miso paste").performScrollTo().performClick()
        idle()
        assertEquals("miso paste", names.first())
    }
}
