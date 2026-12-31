package app.grocerylist.local

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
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
import java.io.File

/** Arriving from an invite link, and what a browser visitor sees of the list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class InviteTest {
    @get:Rule val screen = createEmptyComposeRule()
    private var controller: ActivityController<GroceryActivity>? = null
    private val code = "36b3e1ae-0229-4139-911d-65b1d4c43555"

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
    }
    @After fun clean() {
        controller?.run { pause().stop().destroy() }
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        Fixture.reset()
    }
    private fun start(link: String?) {
        Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        val intent = Intent(Intent.ACTION_VIEW, link?.let(Uri::parse))
        controller = Robolectric.buildActivity(GroceryActivity::class.java, intent).setup()
        screen.waitUntil(20_000) {
            Memory.queue.submit {}.get()
            shadowOf(Looper.getMainLooper()).idle()
            screen.onAllNodes(isRoot()).fetchSemanticsNodes().isNotEmpty()
        }
        screen.waitForIdle()
    }

    private fun invited() = screen.onNodeWithText("you're invited to", substring = true).assertIsDisplayed()
    private fun notInvited() = screen.onNodeWithText("you're invited to", substring = true).assertDoesNotExist()
    /** The server can't be reached here, so what it would say is put in once the app has given up. */
    private fun card(state: InviteState, card: InviteCard?) {
        val household = controller!!.get().household
        screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); household.cardState != InviteState.Loading }
        household.card = card
        household.cardState = state
        screen.waitForIdle()
    }
    @Test fun theInviteSaysWhoWhatAndHowBusyThenAsksToSignIn() {
        assumeTrue(BuildConfig.SUPABASE_URL.isNotBlank())
        start("$INVITE_URL$code")
        card(InviteState.Offline, null)
        screen.onNodeWithText("try again").assertIsDisplayed()
        card(InviteState.Ready, InviteCard("friday party", "avi", 3, 4, null))
        for (text in listOf("avi invited you to", "friday party", "3 people · 4 left to get", if (BuildConfig.GMAIL_SIGN_IN) "join with gmail" else "sign in to join.", SERVER_READS))
            screen.onNodeWithText(text, substring = true).assertExists(text)
        screen.onNodeWithText("join").assertDoesNotExist()
        screen.onNodeWithText("decline").performClick()
        assertEquals("", controller!!.get().household.invite)
        screen.onNodeWithText("friday party").assertDoesNotExist()
    }
    @Test fun someoneSignedInJoinsWithOneTap() {
        assumeTrue(BuildConfig.SUPABASE_URL.isNotBlank())
        Fixture.context.getSharedPreferences("house", 0).edit().putString("uid", "me").commit()
        start("$INVITE_URL$code")
        card(InviteState.Ready, InviteCard("friday party", "", 1, 0, null))
        screen.onNodeWithText("you're invited to", substring = true).assertExists()
        screen.onNodeWithText("join").assertIsDisplayed()
        screen.onNodeWithText("sign in to join.").assertDoesNotExist()
    }
    @Test fun aLinkThatEndedSaysSoAndGoesAway() {
        assumeTrue(BuildConfig.SUPABASE_URL.isNotBlank())
        start("$INVITE_URL$code")
        card(InviteState.Ended, null)
        screen.onNodeWithText("link ended", substring = true).assertIsDisplayed()
        screen.onNodeWithText("not now").assertDoesNotExist()
        screen.onNodeWithText("ok").performClick()
        assertEquals("", controller!!.get().household.invite)
    }
    @Test fun aNameFitsWhatTheServerTakes() {
        for (good in listOf("avi", "", "José & Ana", "x".repeat(24))) assertTrue(good, inviteNameFits(good))
        for (bad in listOf("x".repeat(25), "a/b", "a@b", "a:b", "<b>", "a\nb")) assertFalse(bad, inviteNameFits(bad))
    }
    @Test fun gmailIsAskedForTheAddressAndNothingElse() {
        val data = org.json.JSONObject(gmailRequest("n1")).getJSONArray("requests").getJSONObject(0).getJSONObject("data")
        assertEquals("n1", data.getString("nonce"))
        val claims = data.getJSONObject("dcql_query").getJSONArray("credentials").getJSONObject(0).getJSONArray("claims")
        assertEquals("""[{"path":["email"]},{"path":["email_verified"]},{"path":["hd"]}]""", claims.toString())
    }
    @Test fun openingAnInviteAsksToJoinOnceAndKeepsIt() {
        assumeTrue(BuildConfig.SUPABASE_URL.isNotBlank())
        start("grocerylist://join/$code")
        invited()
        screen.onNodeWithText("not now").performClick()
        notInvited()
        assertEquals("still there to review later", code, controller!!.get().household.invite)
        assertNull(controller!!.get().household.arrived)
    }
    private val list = "11111111-0229-4139-911d-65b1d4c43555"
    private fun onTheList(open: Boolean) = Fixture.context.getSharedPreferences("house", 0).edit().putString("uid", "me").putString(LINK + code, list)
        .apply { if (open) putString("house", list).putString("file", "shared-me-$list.db") }
        .putString("lists", """[{"id":"$list","name":"friday party","temporary":false,"owner":"me"}]""").commit()
    @Test fun someoneAlreadyOnTheListGoesStraightToIt() {
        onTheList(open = false)
        start("$INVITE_URL$code")
        notInvited()
        assertEquals(list, controller!!.get().household.house)
        assertEquals("", controller!!.get().household.invite)
        screen.onNodeWithText("invited to a list", substring = true).assertDoesNotExist()
    }
    @Test fun tappingTheirOwnLinkInTheOpenListSaysSo() {
        onTheList(open = true)
        start(null)
        controller!!.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("$INVITE_URL$code")))
        screen.waitForIdle()
        notInvited()
        screen.onNodeWithText("you're already on this list.").assertIsDisplayed()
    }
    @Test fun someoneWhoLeftIsAskedAgain() {
        onTheList(open = false)
        Fixture.context.getSharedPreferences("house", 0).edit().putString("lists", "[]").commit()
        start("$INVITE_URL$code")
        invited()
    }
    @Test fun aNormalStartAsksNothing() {
        start(null)
        notInvited()
    }
    /** Needs a build with a list server, such as -PSUPABASE_URL=https://test.supabase.co -PSUPABASE_PUBLISHABLE_KEY=sb_publishable_x. */
    private fun openLists(owner: String) {
        assumeTrue(BuildConfig.SUPABASE_URL.isNotBlank())
        Fixture.context.getSharedPreferences("house", 0).edit().putString("uid", "me").putString("house", list).putString("file", "shared-me-$list.db")
            .putString("lists", """[{"id":"$list","name":"friday party","temporary":false,"owner":"$owner"}]""").commit()
        start(null)
        screen.onNodeWithContentDescription("change or edit lists", substring = true).performClick()
        screen.waitForIdle()
    }
    private fun settle() = screen.waitUntil(20_000) {
        shadowOf(Looper.getMainLooper()).idle()
        !controller!!.get().household.busy
    }
    @Test fun theOwnerSeesWhatALinkAllowsAndCanTurnItOff() {
        openLists("me")
        settle()
        screen.onNodeWithText("invite").assertIsDisplayed()
        screen.onNodeWithText("if they join, they also see its home and history", substring = true).assertIsDisplayed()
        screen.onNodeWithText("> turn off link").assertDoesNotExist()
        controller!!.get().household.linkOn = true
        screen.onNodeWithText("> turn off link").performClick()
        screen.onNodeWithText("turn off link?").assertIsDisplayed()
        screen.onNodeWithText("cancel").performClick()
        screen.onNodeWithText("turn off link?").assertDoesNotExist()
        assertTrue(controller!!.get().household.linkOn)
    }
    /** The question itself can't be opened here: Robolectric hangs on a text field inside a dialog. */
    @Test fun theNameIsAskedOnceAndShownBesideTheLink() {
        Fixture.context.inviteName = ""
        openLists("me")
        settle()
        controller!!.get().household.linkOn = true
        screen.onNodeWithText("> your name · not shown").assertExists()
        Fixture.context.inviteName = "avi"
        screen.onNodeWithText("invite").performClick()
        screen.onNodeWithText("your name").assertDoesNotExist()
    }
    @Test fun aMemberCannotInvite() {
        openLists("someone")
        settle()
        screen.onNodeWithText("> new list").assertExists()
        screen.onNodeWithText("invite").assertDoesNotExist()
    }
    @Test fun findsTheInviteInPlaysText() {
        assertEquals(code, referredInvite("invite=$code"))
        assertEquals(code, referredInvite("utm_source=x&invite=$code"))
        for (other in listOf(null, "", "utm_source=google-play&utm_medium=organic", "invite=", "invite=abc", "noinvite=$code"))
            assertNull(other, referredInvite(other))
    }

    /** supabase/tests/guest.cjs checks the same file against the database, so the two cannot drift apart. */
    @Test fun theBrowserSeesTheSameListAsTheApp() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "supabase/tests/journals.json") }.first(File::exists)
        JSONArray(file.readText()).objects().forEach { journal ->
            val state = HouseholdState()
            journal.getJSONArray("ops").objects().forEach { state.apply(it.getJSONObject("payload"), it.getString("actor")) }
            assertEquals(journal.getJSONArray("items").objects().map { Triple(it.getString("id"), it.getString("name"), it.getBoolean("done")) },
                state.list.map { Triple(it.id, it.name, it.done) })
            // Only the app reads the conversation. The database has no use for it.
            val messages = journal.optJSONArray("messages")?.objects() ?: return@forEach
            val conversation = Conversation(null)
            journal.getJSONArray("ops").objects().forEachIndexed { at, op -> conversation.apply(op.getJSONObject("payload"), op.getString("actor"), at + 1L, null) }
            assertEquals(journal.getString("about"), messages.map { m -> listOf(m.getString("id"), m.getString("text"), m.optString("re"), m.optBoolean("edited"),
                m.optJSONObject("reactions")?.let { all -> all.keys().asSequence().associateWith(all::getString) }.orEmpty()) },
                conversation.all.map { listOf(it.id, it.text, it.re.orEmpty(), it.edited, it.reactions) })
            assertTrue("a message is no use at home", state.stock.isEmpty() && state.sales.isEmpty())
        }
    }
}
