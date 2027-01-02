package app.grocerylist.local

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

/**
 * Screenshots of the main screens at 320 dp, with normal text and 1.5x text, in every theme the app has.
 *
 * Roborazzi draws with Robolectric on the machine that runs it, so a picture from a Mac is not the same as one
 * from GitHub. The tests only run in the screenshots workflow on GitHub Actions, never on a laptop. Reference
 * images live in app/src/test/screenshots. Record the first set on GitHub after PR 61 (shared lists) is on main,
 * then let Avi approve them before they are committed.
 *
 * The app has one theme: the black one in GroceryScreen.kt. Add another name here when a theme is added, and
 * every screen is captured in it too. The settings picture leaves out the version line, which changes each release.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xhdpi")
class ScreenshotTest {
    @get:Rule val screen = createEmptyComposeRule()
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val context get() = Fixture.context
    private val house get() = context.getSharedPreferences("house", 0)
    private val ui get() = context.getSharedPreferences("grocery_ui", 0)
    private val themes = listOf("black")
    private val dated = listOf("items", "paper", "plan-questions", "draft", "draft-long", "plan-paper")
    private val shared = "shared-u1-l1.db"
    private val inviteCode = "36b3e1ae-0229-4139-911d-65b1d4c43555"
    private var sharingServer: SharingServer? = null

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
        Fixture.offline()
        Fixture.reset()
        listOf("house", "grocery_ui", "grocery", "GroceryActivity", "sharing").forEach {
            context.getSharedPreferences(it, 0).edit().clear().commit()
        }
        ui.edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        versionLine = null
        sharingServer = Sharing.server
        Sharing.server = object : SharingServer {
            override fun call(function: String, body: JSONObject) = Unit
        }
    }

    @After fun clean() {
        controller?.run { pause().stop().destroy() }
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        Sharing.server = sharingServer
        versionLine = "version ${BuildConfig.VERSION_NAME}"
        Fixture.reset()
        Fixture.online()
        listOf("house", "grocery_ui", "grocery", "GroceryActivity", "sharing").forEach {
            context.getSharedPreferences(it, 0).edit().clear().commit()
        }
    }

    private fun row(seq: Int, actor: String, op: JSONObject) =
        JSONObject().put("seq", seq).put("actor", actor).put("payload", op)

    private fun add(item: Item) = listOperation(listOf(Change(item, "add", "typed")))

    /** A shared list with two members, three open items and one checked item, so the real list is drawn. */
    private fun seedSharedList() {
        val milk = Item("milk", id = "i-milk")
        val bread = Item("bread", id = "i-bread")
        val eggs = Item("eggs", id = "i-eggs")
        val tea = Item("tea", id = "i-tea")
        val changes = JSONArray()
            .put(row(1, "u1", add(milk)))
            .put(row(2, "u2", add(bread)))
            .put(row(3, "u2", add(eggs)))
            .put(row(4, "u1", add(tea)))
            .put(row(5, "u1", listOperation(listOf(Change(tea.copy(done = true), "check", "manual")))))
        Memory(context, shared).use { it.writableDatabase.receive(changes) }
        house.edit().putString("uid", "u1").putString("house", "l1").putString("file", shared)
            .putString("names", """{"u1":"maya","u2":"sam"}""")
            .putString("lists", """[{"id":"l1","name":"friday shop","temporary":false,"owner":"u1"}]""").commit()
    }

    /** A shared plan in a conversation, with some things taken and one long name that must wrap. */
    private fun seedPlanChat() {
        val at = System.currentTimeMillis() + 172_800_000
        fun item(id: String, name: String) = JSONObject().put("id", id).put("name", name).put("done", false)
            .put("action", "add").put("source", "chat").put("from", JSONArray().put("p1"))
        val rows = JSONArray()
            .put(JSONObject().put("id", "p1").put("name", "tacos for 5, friday 7 pm. who's getting what?").put("done", false)
                .put("action", "add").put("source", "typed").put("say", true)
                .put("text", "tacos for 5, friday 7 pm. who's getting what?")
                .put("plan", JSONObject().put("what", "tacos").put("for", 5).put("at", at)))
            .put(item("i1", "6 limes")).put(item("i2", "2 bags ice"))
            .put(item("i3", "a really long thing name that has to wrap onto two lines"))
            .put(item("i4", "salsa"))
        val changes = JSONArray()
            .put(row(1, "u1", JSONObject().put("kind", "list").put("id", "c1").put("time", 1).put("rows", rows)))
            .put(row(2, "u2", JSONObject().put("kind", "list").put("id", "c2").put("time", 2).put("rows",
                JSONArray().put(JSONObject().put("id", "i1").put("name", "6 limes").put("done", false)
                    .put("action", "claim").put("source", "manual")))))
            .put(row(3, "u1", JSONObject().put("kind", "list").put("id", "c3").put("time", 3).put("rows",
                JSONArray().put(JSONObject().put("id", "i2").put("name", "2 bags ice").put("done", false)
                    .put("action", "claim").put("source", "manual")))))
        Memory(context, shared).use { it.writableDatabase.receive(changes) }
        house.edit().putString("uid", "u1").putString("house", "l1").putString("file", shared)
            .putString("names", """{"u1":"maya","u2":"sam"}""")
            .putString("lists", """[{"id":"l1","name":"friday shop","temporary":false,"owner":"u1"}]""").commit()
    }

    private fun launch(intent: Intent? = null) {
        controller = if (intent == null) Robolectric.buildActivity(GroceryActivity::class.java)
        else Robolectric.buildActivity(GroceryActivity::class.java, intent)
        controller!!.setup()
        screen.waitUntil(20_000) {
            Memory.queue.submit {}.get()
            shadowOf(Looper.getMainLooper()).idle()
            screen.onAllNodes(isRoot()).fetchSemanticsNodes().isNotEmpty()
        }
        screen.waitForIdle()
    }

    private fun settle() {
        repeat(3) {
            Memory.queue.submit {}.get()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            screen.waitForIdle()
        }
    }

    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    /** Make an invite screen draw without a server, for its picture only. */
    private fun forceConfigured(household: Household) {
        val apiField = Household::class.java.getDeclaredField("api").apply { isAccessible = true }
        val api = apiField.get(household)
        val configured = api.javaClass.getDeclaredField("configured").apply { isAccessible = true }
        configured.setBoolean(api, true)
    }

    private fun enablePlans() {
        conversations = true
        Flags.resetForTests()
        Flags.start(context, System.currentTimeMillis(), Flags.knownFlags, null, { null }, {}, 99, true, "plan_meal=on")
    }

    private fun launchConversation() {
        seedSharedList()
        enablePlans()
        Memory(context, shared).use { database ->
            database.writableDatabase.receive(JSONArray()
                .put(row(6, "u2", saying("chat-1", "where are you?")!!))
                .put(row(7, "u1", saying("chat-2", "on my way, 12 minutes")!!))
                .put(row(8, "u2", saying("chat-3", "lol")!!))
                .put(row(9, "u1", saying("chat-4", "shall we get some bread as well?")!!)))
        }
        launch()
        until { !app.inventoryBusy && app.chat.isConversation(app.items) }
        app.runOnUiThread {
            app.household.members = listOf("u1" to "maya", "u2" to "sam", "u3" to "lee", "u4" to "jo")
        }
        until { app.talk.messages.any { it.id == "chat-4" } }
    }

    private fun finishConversation() {
        app.runOnUiThread { app.plans.closeDraft() }
        conversations = BuildConfig.CONVERSATION
        Flags.resetForTests()
    }

    /** Draws one screen at one text size in one theme and captures it. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shot(ground: String, text: String, scale: Float) {
        // Screenshots are recorded and compared on GitHub's Linux machine only.
        assumeTrue("Screenshots run in the screenshots workflow on GitHub Actions only",
            System.getenv("GITHUB_ACTIONS") == "true" && System.getenv("GROCERY_SCREENSHOTS") == "1")
        // Messages show when they came, and a plan its date, so these differ each time. They are for looking at, not comparing.
        if (ground in dated) assumeTrue("Only drawn when recording", System.getProperty("roborazzi.test.record") == "true")
        RuntimeEnvironment.setFontScale(scale)
        for (theme in themes) {
            when (ground) {
                "list" -> {
                    seedSharedList()
                    launch()
                    until { !app.inventoryBusy && app.items.any { it.name == "milk" } }
                    app.runOnUiThread { app.household.members = listOf("u1" to "maya", "u2" to "sam") }
                    screen.onNodeWithText("milk").assertIsDisplayed()
                }
                "items" -> {
                    launchConversation()
                }
                "paper" -> {
                    launchConversation()
                    screen.onNode(hasContentDescription("shopping list,", substring = true)).performClick()
                    screen.onNodeWithText("fold up").assertIsDisplayed()
                }
                "lists" -> {
                    seedSharedList()
                    launch()
                    until { !app.inventoryBusy && app.items.any { it.name == "milk" } }
                    screen.onNode(hasContentDescription("change or edit lists", substring = true)).performClick()
                    screen.onNode(isSelected() and hasContentDescription("friday shop", substring = true)).assertIsDisplayed()
                }
                "long-names" -> {
                    seedSharedList()
                    Memory(context, shared).use { it.writableDatabase.receive(JSONArray()
                        .put(row(6, "u2", add(Item("extra virgin cold pressed olive oil in the big tin", id = "i-oil"))))
                        .put(row(7, "u2", add(Item("donaudampfschifffahrtsgesellschaftskuchen", id = "i-cake"))))) }
                    launch()
                    until { !app.inventoryBusy && app.items.any { it.id == "i-cake" } }
                    screen.onNodeWithText("donaudampfschifffahrtsgesellschaftskuchen").assertExists()
                }
                "plan-questions" -> {
                    launchConversation()
                    app.runOnUiThread { app.plans.open(PlanOffer("tacos", LocalDate.now().plusDays(7))) }
                    settle()
                    // Two of the four members.
                    screen.onNodeWithContentDescription("one less").performClick()
                    screen.onNodeWithContentDescription("one less").performClick()
                    screen.onNodeWithText("2").assertIsDisplayed()
                    screen.onNodeWithText("draft the list").assertIsDisplayed()
                }
                "draft", "draft-long" -> {
                    launchConversation()
                    val at = LocalDate.now().plusDays(7).atTime(19, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    MealDrafts.save(context, "l1", MealDraft(
                        if (ground == "draft-long") "grandma's slow cooked lasagne" else "dinner", 2, at,
                        listOf(MealThing("rosetta apples", false, false), MealThing("24 oz pasta", true, false)),
                        writing = false, showing = true
                    ))
                    app.runOnUiThread { app.plans.reload() }
                    until { app.plans.draft?.showing == true && app.plans.shown() }
                    screen.onNodeWithText("rosetta apples").assertIsDisplayed()
                    // The name keeps its own line beside the actions when they fit, and takes the
                    // whole width with the actions in a row under it when they do not.
                    val meal = if (ground == "draft-long") "grandma's slow cooked lasagne" else "dinner"
                    val title = screen.onNodeWithText(meal, useUnmergedTree = true).getBoundsInRoot()
                    val change = screen.onNodeWithText("change", useUnmergedTree = true).getBoundsInRoot()
                    val under = change.top >= title.bottom
                    check(under == (scale == 1.5f || ground == "draft-long")) {
                        "the actions belong under the name at 1.5x and for a long meal, beside it otherwise"
                    }
                }
                "item-window" -> {
                    seedSharedList()
                    launch()
                    until { !app.inventoryBusy && app.items.any { it.name == "milk" } }
                    screen.onNodeWithText("milk").performClick()
                    screen.onNodeWithText("edit item").assertIsDisplayed()
                }
                "share" -> {
                    seedSharedList()
                    launch()
                    until { !app.inventoryBusy && app.items.any { it.name == "milk" } }
                    screen.onNodeWithText("settings").performClick()
                    screen.onNodeWithText("> help wingding improve · off").performClick()
                    screen.onNodeWithText("help wingding get better?").assertIsDisplayed()
                }
                "invite" -> {
                    seedSharedList()
                    launch(Intent(Intent.ACTION_VIEW, Uri.parse("$INVITE_URL$inviteCode")))
                    forceConfigured(app.household)
                    app.runOnUiThread {
                        app.household.card = InviteCard("friday party", "maya", 3, 4, null)
                        app.household.cardState = InviteState.Ready
                    }
                    screen.waitForIdle()
                    screen.onNodeWithText("invited you to", substring = true).assertIsDisplayed()
                }
                "settings" -> {
                    seedSharedList()
                    launch()
                    until { !app.inventoryBusy && app.items.any { it.name == "milk" } }
                    screen.onNodeWithText("settings").performClick()
                    screen.onNodeWithText("> account").assertIsDisplayed()
                }
                "plan-paper" -> {
                    seedPlanChat()
                    Flags.resetForTests()
                    Flags.start(context, System.currentTimeMillis(), Flags.knownFlags, null, { null }, {}, 99, true, "plan_meal=on")
                    conversations = true
                    launch()
                    until { !app.inventoryBusy && app.items.any { it.name == "6 limes" } && app.talk.messages.any { it.plan != null } }
                    app.runOnUiThread { app.plans.openPaper(app.talk.messages.first { it.plan != null }) }
                    screen.onNodeWithText("fold up").assertIsDisplayed()
                    // A name that would get less than half the row drops "i'll get this" under it; a short one keeps it beside.
                    val long = "a really long thing name that has to wrap onto two lines"
                    val longName = screen.onNodeWithText(long, useUnmergedTree = true).getBoundsInRoot()
                    val longClaim = screen.onNodeWithContentDescription("i'll get this, $long", useUnmergedTree = true).getBoundsInRoot()
                    check(longClaim.top >= longName.bottom) { "a name this long puts i'll get this under it" }
                    if (scale == 1f) {
                        val shortName = screen.onNodeWithText("salsa", useUnmergedTree = true).getBoundsInRoot()
                        val shortClaim = screen.onNodeWithContentDescription("i'll get this, salsa", useUnmergedTree = true).getBoundsInRoot()
                        check(shortClaim.top < shortName.bottom && shortClaim.bottom > shortName.top) { "a short name keeps i'll get this beside it" }
                    }
                    screen.waitForIdle()
                }
                else -> error("unknown screen $ground")
            }
            settle()
            captureScreenRoboImage("${if (ground in dated) "dated" else theme}/$ground-320dp-$text.png")
            if (ground in dated) finishConversation()
            controller?.run { pause().stop().destroy() }
            controller = null
            Memory.queue.submit {}.get()
            shadowOf(Looper.getMainLooper()).idle()
            Fixture.reset()
            listOf("house", "grocery_ui", "grocery", "GroceryActivity", "sharing").forEach {
                context.getSharedPreferences(it, 0).edit().clear().commit()
            }
            ui.edit().onboarded().commit()
            context.getSharedPreferences("GroceryActivity", 0).edit()
                .putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
            Flags.resetForTests()
            conversations = BuildConfig.CONVERSATION
        }
    }

    @Test fun listNormal() = shot("list", "normal", 1f)
    @Test fun listLarge() = shot("list", "1.5x", 1.5f)
    @Test fun itemsNormal() = shot("items", "normal", 1f)
    @Test fun itemsLarge() = shot("items", "1.5x", 1.5f)
    @Test fun paperNormal() = shot("paper", "normal", 1f)
    @Test fun paperLarge() = shot("paper", "1.5x", 1.5f)
    @Test fun listsNormal() = shot("lists", "normal", 1f)
    @Test fun listsLarge() = shot("lists", "1.5x", 1.5f)
    @Test fun longNamesNormal() = shot("long-names", "normal", 1f)
    @Test fun longNamesLarge() = shot("long-names", "1.5x", 1.5f)
    @Test fun planQuestionsNormal() = shot("plan-questions", "normal", 1f)
    @Test fun planQuestionsLarge() = shot("plan-questions", "1.5x", 1.5f)
    @Test fun draftNormal() = shot("draft", "normal", 1f)
    @Test fun draftLarge() = shot("draft", "1.5x", 1.5f)
    @Test fun draftLongNormal() = shot("draft-long", "normal", 1f)
    @Test fun draftLongLarge() = shot("draft-long", "1.5x", 1.5f)
    @Test fun itemWindowNormal() = shot("item-window", "normal", 1f)
    @Test fun itemWindowLarge() = shot("item-window", "1.5x", 1.5f)
    @Test fun shareNormal() = shot("share", "normal", 1f)
    @Test fun shareLarge() = shot("share", "1.5x", 1.5f)
    @Test fun inviteNormal() = shot("invite", "normal", 1f)
    @Test fun inviteLarge() = shot("invite", "1.5x", 1.5f)
    @Test fun settingsNormal() = shot("settings", "normal", 1f)
    @Test fun settingsLarge() = shot("settings", "1.5x", 1.5f)
    @Test fun planPaperNormal() = shot("plan-paper", "normal", 1f)
    @Test fun planPaperLarge() = shot("plan-paper", "1.5x", 1.5f)
}
