package app.grocerylist.local

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.getOrNull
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

/**
 * Permissions first, then the tutorial, then the list. The tutorial must describe the app as it is, so this does what
 * every lesson says. When it fails after a change to a feature, change the lesson in Onboarding.kt, not only this test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi", sdk = [34])
class TourTest {
    @get:Rule val screen = createEmptyComposeRule()
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val ui get() = Fixture.context.getSharedPreferences("grocery_ui", 0)
    private val phone get() = shadowOf(Fixture.context as android.app.Application)

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
        Fixture.offline()
    }
    @After fun clean() {
        close()
        Fixture.online()
        Fixture.reset()
    }
    private fun close() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }
    private fun open(intent: Intent? = null, items: List<Item> = emptyList()) {
        if (items.isNotEmpty()) Fixture.open { _, db -> db.saveList(items) }
        controller = Robolectric.buildActivity(GroceryActivity::class.java, intent).setup()
        until { !app.inventoryBusy }
        screen.waitForIdle()
    }
    private fun allowAll() = phone.grantPermissions(RECORD_AUDIO, POST_NOTIFICATIONS, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION)
    private fun tap(text: String) {
        screen.onNodeWithText(text).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        screen.waitForIdle()
    }
    /** What Android reports once its prompts are answered. */
    private fun answer(vararg allowed: String) {
        val asked = shadowOf(app).lastRequestedPermission
        assertNotNull("Android was not asked", asked)
        phone.grantPermissions(*allowed)
        app.runOnUiThread {
            app.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions,
                IntArray(asked.requestedPermissions.size) { if (asked.requestedPermissions[it] in allowed) 0 else -1 })
        }
        shadowOf(Looper.getMainLooper()).idle()
        screen.waitForIdle()
    }
    private fun heading(step: Int, of: Int, lesson: Lesson, new: Boolean = false) =
        screen.onNodeWithText((if (new) "new · " else "") + (if (of > 1) "$step/$of · " else "") + lesson.title).assertIsDisplayed()

    // Permissions

    @Test fun everythingIsAskedAtTheStartThenTheTutorialThenTheList() {
        open()
        screen.onNodeWithText("permissions").assertIsDisplayed()
        screen.onNodeWithText("add an item", substring = true).assertDoesNotExist()
        tap("continue")
        val asked = shadowOf(app).lastRequestedPermission.requestedPermissions.toSet()
        assertTrue(asked.containsAll(setOf(POST_NOTIFICATIONS, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)))
        assertEquals(BuildConfig.VOICE_URL.isNotEmpty(), RECORD_AUDIO in asked)
        // Android refuses all of them if this one is asked along with the others.
        assertFalse(ACCESS_BACKGROUND_LOCATION in asked)
        answer(*asked.toTypedArray())
        screen.onNodeWithText("even when the app is closed or not in use", substring = true).assertIsDisplayed()
        tap("continue")
        assertArrayEquals(arrayOf(ACCESS_BACKGROUND_LOCATION), shadowOf(app).lastRequestedPermission.requestedPermissions)
        answer(ACCESS_BACKGROUND_LOCATION)
        heading(1, Lesson.entries.size, Lesson.Add)
    }

    @Test fun storeAlertsKeepsSavedStoresSentenceWithoutStoresServer() {
        val was = Nearby.available
        try {
            Nearby.available = false
            open()
            tap("continue")
            answer(RECORD_AUDIO, POST_NOTIFICATIONS, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
            screen.onNodeWithText("Wingding collects your location in the background, even when the app is closed or not in use, to alert you when you arrive at a store you saved or asked to be reminded about once.").assertIsDisplayed()
        } finally { Nearby.available = was }
    }

    @Test fun storeAlertsNamesNearbyStoresWhenStoresServerAvailable() {
        val was = Nearby.available
        try {
            Nearby.available = true
            open()
            tap("continue")
            answer(RECORD_AUDIO, POST_NOTIFICATIONS, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
            screen.onNodeWithText("Wingding collects your location in the background, even when the app is closed or not in use, to alert you when you arrive at a store you saved or asked to be reminded about once and, if you turn on nearby stores, when a store near you may sell something on your lists.").assertIsDisplayed()
        } finally { Nearby.available = was }
    }

    @Test @Config(qualifiers = "w320dp-h480dp-mdpi", fontScale = 1.5f)
    fun storeAlertsSentenceAndBothButtonsAreReachableOnASmallScreenWithLargeText() {
        val was = Nearby.available
        try {
            Nearby.available = true
            open()
            tap("continue")
            answer(RECORD_AUDIO, POST_NOTIFICATIONS, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
            screen.onNodeWithText("Wingding collects your location in the background, even when the app is closed or not in use, to alert you when you arrive at a store you saved or asked to be reminded about once and, if you turn on nearby stores, when a store near you may sell something on your lists.")
                .performScrollTo().assertIsDisplayed()
            screen.onNodeWithText("choose ", substring = true).assertIsDisplayed()
            screen.onNodeWithText("continue").assertIsDisplayed().assertHasClickAction()
            screen.onNodeWithText("not now").assertIsDisplayed().assertHasClickAction()
        } finally { Nearby.available = was }
    }

    @Test fun turningEverythingDownStillLeadsToTheListAndIsNotAskedAgain() {
        open()
        tap("continue")
        answer()
        heading(1, Lesson.entries.size, Lesson.Add)
        tap("skip")
        screen.onNodeWithText("nothing here yet.").assertIsDisplayed()
        close()
        open()
        screen.onNodeWithText("permissions").assertDoesNotExist()
        screen.onNodeWithText("nothing here yet.").assertIsDisplayed()
    }

    @Test fun closingTheAppHalfwayComesBackToTheSameQuestion() {
        open()
        tap("continue")
        answer(RECORD_AUDIO, POST_NOTIFICATIONS, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        close()
        open()
        screen.onNodeWithText("store alerts").assertIsDisplayed()
        tap("not now")
        heading(1, Lesson.entries.size, Lesson.Add)
        // It was never finished, so it starts over.
        tap("next")
        close()
        open()
        heading(1, Lesson.entries.size, Lesson.Add)
    }

    // Who sees it

    @Test fun someoneWithAListWhoNeverSawItSeesAllOfIt() {
        allowAll()
        Fixture.context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("walkthroughSeen", true).commit()
        open(items = listOf(Item("milk")))
        Lesson.entries.forEachIndexed { index, lesson ->
            heading(index + 1, Lesson.entries.size, lesson)
            tap(if (index == Lesson.entries.lastIndex) "done" else "next")
        }
        screen.onNodeWithText("milk").assertIsDisplayed()
        close()
        open()
        screen.onNodeWithText("1/${Lesson.entries.size}", substring = true).assertDoesNotExist()
    }

    @Test fun anUpdateShowsOnlyWhatChanged() {
        allowAll()
        ui.edit().putStringSet("tourShown", Lesson.entries.map(Lesson::key).toSet() - Lesson.Stores.key + "stores: old words.").commit()
        open(items = listOf(Item("milk")))
        heading(1, 1, Lesson.Stores, new = true)
        tap("done")
        close()
        open()
        screen.onNodeWithText("new · stores").assertDoesNotExist()
    }

    @Test fun anAlertOpensTheListAndTheTutorialWaits() {
        allowAll()
        open(Intent(OPEN_ARRIVAL_LIST), listOf(Item("milk")))
        screen.onNodeWithText("milk").assertIsDisplayed()
        screen.onNodeWithText("skip").assertDoesNotExist()
        close()
        open()
        heading(1, Lesson.entries.size, Lesson.Add)
    }

    /** Closing it used to crash: the list read the step it was on after there was none. */
    @Test fun itClosesFromEveryStep() {
        allowAll()
        listOf(emptyList(), listOf(Item("milk"))).forEach { items ->
            Lesson.entries.indices.forEach { step ->
                ui.edit().clear().commit()
                open(items = items)
                repeat(step) { tap("next") }
                tap(if (step == Lesson.entries.lastIndex) "done" else "skip")
                screen.onNodeWithText("${step + 1}/", substring = true).assertDoesNotExist()
                screen.onNode(hasSetTextAction()).assertIsDisplayed()
                close()
            }
            // The phone's own back on the first step.
            ui.edit().clear().commit()
            open()
            app.runOnUiThread { app.onBackPressedDispatcher.onBackPressed() }
            screen.waitForIdle()
            screen.onNodeWithText("skip").assertDoesNotExist()
            assertFalse(app.isFinishing)
            close()
        }
    }

    /** About what is left of a 320 dp phone above its keyboard. */
    @Test @Config(qualifiers = "w320dp-h320dp-mdpi", fontScale = 1.5f)
    fun theBoxStaysInViewWhileTypingOnASmallScreen() {
        allowAll()
        ui.edit().onboarded().commit()
        open()
        screen.onNodeWithText("used wingding before?").assertExists()
        screen.onNode(hasSetTextAction()).performClick()
        screen.waitForIdle()
        screen.onNodeWithText("used wingding before?").assertDoesNotExist()
        val box = screen.onNode(hasSetTextAction()).fetchSemanticsNode()
        assertTrue("${box.boundsInRoot}", box.positionInRoot.y + box.size.height <= screen.onRoot().fetchSemanticsNode().size.height)
    }

    @Test fun anInviteComesBeforeTheSetupAndTheTutorial() {
        open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("grocerylist://join/36b3e1ae-0229-4139-911d-65b1d4c43555")))
        screen.onNodeWithText("you're invited to", substring = true).assertIsDisplayed()
        screen.onNodeWithText("continue").assertDoesNotExist()
        screen.onNodeWithText("skip").assertDoesNotExist()
        tap(if (BuildConfig.SUPABASE_URL.isBlank()) "ok" else "not now")
        screen.onNodeWithText("you're invited to", substring = true).assertDoesNotExist()
        tap("continue")
        answer()
        heading(1, Lesson.entries.size, Lesson.Add)
    }

    // Whether it is still true

    private fun ready(vararg items: Item) {
        allowAll()
        ui.edit().onboarded().commit()
        open(items = items.toList())
    }

    @Test fun everyLessonPointsAtItsFeature() {
        ready(Item("milk"))
        val whole = screen.onRoot().fetchSemanticsNode().boundsInRoot
        Lesson.entries.forEach { lesson ->
            val node = screen.onNodeWithTag(lesson.name, useUnmergedTree = true).fetchSemanticsNode("nothing to point at: $lesson")
            val spot = node.boundsInRoot
            assertTrue("$lesson is off the screen: $spot", spot.width > 0 && spot.height > 0 &&
                spot.top >= whole.top && spot.bottom <= whole.bottom && spot.left >= whole.left && spot.right <= whole.right)
            // The list's checkbox is a drawn glyph now, so find the same announced toggle by its role.
            if (lesson == Lesson.Check) assertTrue("No checkbox there", checkbox(node)) else
                lesson.sign?.let { assertTrue("$lesson: no \"$it\" there", words(node).any { word -> it in word }) }
        }
    }

    @Test @Config(qualifiers = "w320dp-h480dp-mdpi", fontScale = 1.5f)
    fun everyLessonCanBeReadAndPassedOnASmallScreenWithLargeText() {
        allowAll()
        open()
        Lesson.entries.forEachIndexed { index, lesson ->
            heading(index + 1, Lesson.entries.size, lesson)
            val button = if (index == Lesson.entries.lastIndex) "done" else "next"
            screen.onNodeWithText(button).assertIsDisplayed()
            tap(button)
        }
        screen.onNodeWithText("nothing here yet.").assertExists()
    }

    /** A new lesson doesn't compile here until someone says how to check it. */
    @Test fun theAppDoesWhatEachLessonSays() = Lesson.entries.forEach { lesson ->
        close()
        Fixture.reset()
        ready(Item("milk"))
        when (lesson) {
            Lesson.Add -> {
                Fixture.open { _, db -> db.putStock(Stock("s1", "yogurt", "kitchen", "have")) }
                close()
                open()
                screen.onNode(hasSetTextAction()).performTextInput("yo")
                tap("yogurt")
                until { app.items.any { it.name == "yogurt" } }
                screen.onNode(hasSetTextAction()).performTextInput("bread")
                screen.onNodeWithContentDescription("Add item").performClick()
                until { app.items.any { it.name == "bread" } }
                screen.onNode(hasSetTextAction()).performTextInput("- rice\n- tea")
                until { app.items.map { it.name }.containsAll(listOf("rice", "tea")) }
            }
            Lesson.Speak -> screen.onNodeWithContentDescription("Dictate items").assertHasClickAction().assertTextEquals("mic")
            Lesson.Check -> {
                screen.onNodeWithContentDescription("Check milk").performClick()
                until { app.items.single().done }
                tap("done shopping")
                until { app.items.isEmpty() }
            }
            Lesson.Lists -> {
                screen.onNodeWithContentDescription("change or edit lists", substring = true).performClick()
                screen.onNodeWithText("personal", substring = true).assertExists()
                // Creating and joining need the shared list server, which test builds may not have.
                if (app.household.configured) listOf("new list", "join with code").forEach {
                    screen.onNodeWithText(it, substring = true).assertExists()
                }
            }
            Lesson.Chat -> {
                val shared = "shared-u1-l1.db"
                val said = listOf("where are you?", "on my way", "lol", "chips", "ice", "wine?", "ok i'll get the wine").mapIndexed { at, line ->
                    org.json.JSONObject().put("seq", at + 1).put("actor", if (at % 2 == 0) "u1" else "u2")
                        .put("payload", listOperation(listOf(Change(Item(line), "add", "typed"))))
                }
                Memory(Fixture.context, shared).use { it.writableDatabase.receive(org.json.JSONArray(said)) }
                val house = Fixture.context.getSharedPreferences("house", 0)
                house.edit().putString("uid", "u1").putString("house", "l1").putString("file", shared)
                    .putString("lists", """[{"id":"l1","name":"doc night","temporary":false,"owner":"u1"}]""").commit()
                close()
                open()
                until { app.chatPicks.isNotEmpty() }
                assertEquals("u1", app.chatPicks.first { it.name == "wine" }.by)
                if (conversations) {
                    // What you agree to lands, and so does a word you tap.
                    app.runOnUiThread { app.add("sounds good") }
                    until { !app.inventoryBusy && app.items.any { it.name == "sounds good" } }
                    screen.onNodeWithText("> to buy: ", substring = true).assertIsDisplayed()
                    app.runOnUiThread { app.putOn("ice", app.items.first { it.name == "ice" }.id) }
                    until { !app.inventoryBusy && app.chat.exists }
                    screen.onNodeWithContentDescription("shopping list,", substring = true).assertIsDisplayed()
                } else {
                    screen.onNodeWithText("3 to buy").assertIsDisplayed()
                    screen.onNodeWithText("make a list").assertHasClickAction()
                }
                close()
                Fixture.context.deleteDatabase(shared)
                house.edit().clear().commit()
            }
            Lesson.Home -> {
                screen.onNodeWithContentDescription("Check milk").performClick()
                until { app.items.single().done }
                app.runOnUiThread(app::confirmPurchases)
                until { app.stock.isNotEmpty() }
                tap("home")
                screen.onAllNodesWithText("milk", substring = true).onFirst().assertExists()
            }
            Lesson.Restock -> {
                val now = System.currentTimeMillis()
                Fixture.open { _, db ->
                    db.putStock(Stock("s1", "coffee", "kitchen", "have"))
                    listOf(61, 49, 37, 25, 13).forEachIndexed { n, days ->
                        db.execSQL("""INSERT INTO events(item_id,name,action,source,at_ms,trip_id,stock_id,value)
                            VALUES(?,'coffee','purchase','manual',?,?,'s1','have')""", arrayOf<Any>("c$n", now - days * 86_400_000L, "t$n"))
                    }
                }
                close()
                open()
                until { app.suggestions.isNotEmpty() }
                screen.onNodeWithContentDescription("restock card", substring = true).assertExists()
            }
            Lesson.Stores -> {
                tap("stores")
                screen.onNodeWithText("save a store to get your list when you arrive.").assertExists()
                screen.onNodeWithText("> add by address").assertHasClickAction()
            }
            Lesson.Settings -> {
                tap("settings")
                screen.onNode(hasText("> sign in") or hasText("> account")).assertHasClickAction()
                screen.onNodeWithText("> backup", substring = true).assertHasClickAction()
                tap("> how to use")
                heading(1, Lesson.entries.size, Lesson.Add)
            }
        }
    }

    /**
     * Every control on the main pages, and whether the tutorial covers it. A new one fails here on purpose: give it a
     * lesson, or change one, then add it below. If it needs neither, adding it below is the decision.
     */
    @Test fun aNewControlNeedsADecisionAboutTheTutorial() {
        ready(Item("milk"))
        fun check(page: String, vararg known: String) {
            val names = screen.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { words(it).first() }
            assertTrue("$page has no controls", names.isNotEmpty())
            assertEquals("new on $page", emptyList<String>(), names.filterNot { name -> known.any { name.startsWith(it) } })
        }
        // The first two are the header, which says the list's name, and the box to type in.
        check("the list", "personal", "add an item", "Check milk", "milk", "Delete milk", "Add item", "Dictate items", "stores", "home", "settings",
            // One-line offers above the list.
            "set up", "Dismiss")
        tap("settings")
        check("settings", "back", "> sign in", "> account", "> backup", "> help wingding improve", "sounds", "> how to use", "> privacy policy", "> erase history")
        tap("back")
        tap("stores")
        tap("> alert settings")
        check("stores", "back", "> find nearby", "> add by address", "v alert settings", "> alert sound", "> do not disturb", "nearby stores")
        screen.onNodeWithText("test alert", substring = true).assertDoesNotExist()
    }

    /** Google Play wants the policy in the app itself, whatever this build has turned on. */
    @Test @Config(qualifiers = "w320dp-h480dp-mdpi", fontScale = 1.5f)
    fun thePrivacyPolicyIsAlwaysInSettings() {
        ready()
        tap("settings")
        screen.onNodeWithText("> privacy policy").performScrollTo().assertIsDisplayed()
        tap("> privacy policy")
        val page = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, page.action)
        assertEquals("https://getwingding.com/privacy", page.dataString)
        // Everything under it can still be reached.
        screen.onNodeWithText("version ", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun aPhoneWithoutABrowserSaysSo() {
        ready()
        tap("settings")
        phone.checkActivities(true)
        tap("> privacy policy")
        screen.onNodeWithText("couldn't open it. install a browser, then try again.").assertIsDisplayed()
    }

    private fun checkbox(node: SemanticsNode): Boolean =
        node.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox || node.children.any(::checkbox)

    private fun words(node: SemanticsNode): List<String> {
        val own = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text?.takeIf(String::isNotBlank))
        return own + node.children.flatMap(::words)
    }
}
