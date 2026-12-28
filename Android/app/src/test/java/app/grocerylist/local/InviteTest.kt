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

    @Test fun openingAnInviteAsksToJoinOnceAndKeepsIt() {
        start("grocerylist://join/$code")
        screen.onNodeWithText("join list?").assertIsDisplayed()
        screen.onNodeWithText("not now").performClick()
        screen.onNodeWithText("join list?").assertDoesNotExist()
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
        screen.onNodeWithText("join list?").assertDoesNotExist()
        assertEquals(list, controller!!.get().household.house)
        assertEquals("", controller!!.get().household.invite)
        screen.onNodeWithText("invited to a list", substring = true).assertDoesNotExist()
    }
    @Test fun tappingTheirOwnLinkInTheOpenListSaysSo() {
        onTheList(open = true)
        start(null)
        controller!!.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("$INVITE_URL$code")))
        screen.waitForIdle()
        screen.onNodeWithText("join list?").assertDoesNotExist()
        screen.onNodeWithText("you're already on this list.").assertIsDisplayed()
    }
    @Test fun someoneWhoLeftIsAskedAgain() {
        onTheList(open = false)
        Fixture.context.getSharedPreferences("house", 0).edit().putString("lists", "[]").commit()
        start("$INVITE_URL$code")
        screen.onNodeWithText("join list?").assertIsDisplayed()
    }
    @Test fun aNormalStartAsksNothing() {
        start(null)
        screen.onNodeWithText("join list?").assertDoesNotExist()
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
        }
    }
}
