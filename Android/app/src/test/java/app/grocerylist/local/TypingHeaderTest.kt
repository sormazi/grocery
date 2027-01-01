package app.grocerylist.local

import android.os.Looper
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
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
import java.time.Duration

/** Checks that the typing polite live-region node is visible outside ListHeader's clearAndSetSemantics Row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi", sdk = [34])
class TypingHeaderTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var controller: ActivityController<GroceryActivity>? = null
    private var wasConversations = false

    private object Quiet : WebSocket {
        override fun cancel() {}
        override fun close(code: Int, reason: String?) = true
        override fun queueSize() = 0L
        override fun request() = Request.Builder().url("https://example.com").build()
        override fun send(text: String) = true
        override fun send(bytes: ByteString) = true
    }

    private fun idle() {
        Memory.queue.submit {}.get()
        Household.network.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Before fun setup() {
        wasConversations = conversations
        conversations = true
    }

    @After fun clean() {
        conversations = wasConversations
        controller?.pause()?.stop()?.destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun typingAnnouncementLivesOutsideClearAndSetSemantics() {
        val shared = "typing-header-test.db"
        context.deleteDatabase(shared)
        context.getSharedPreferences("house", 0).edit()
            .putString("uid", "u1")
            .putString("names", """{"u1":"avi","u2":"maya"}""")
            .putString("house", "l1")
            .putString("file", shared)
            .putString("lists", """[{"id":"l1","name":"doc night","temporary":false,"owner":"u1"}]""")
            .commit()
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true)
            .putBoolean("historyNoticeSeen", true)
            .commit()

        var deliverPresent: ((Set<String>) -> Unit)? = null
        var deliverTyping: ((JSONObject?) -> Unit)? = null

        val built = Robolectric.buildActivity(GroceryActivity::class.java).create()
        controller = built
        val app = built.get()
        app.household.members = listOf("u1" to "avi", "u2" to "maya")
        val memberList = JSONArray()
            .put(JSONObject().put("id", "u1").put("name", "avi"))
            .put(JSONObject().put("id", "u2").put("name", "maya"))
        app.household.askSync = { _, _, _ -> JSONObject().put("house", "l1").put("revision", 0).put("changes", JSONArray()).put("members", memberList) }
        app.household.askSeen = { _, _, _ -> JSONObject().put("sharing", true).put("people", JSONArray()) }
        app.household.listen = { _, _, present, _, _, _, typing ->
            deliverPresent = present
            deliverTyping = typing
            Quiet
        }
        built.start().resume().visible()
        idle()

        app.household.saw(1L)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        idle()

        deliverPresent?.invoke(setOf("u1", "u2"))
        deliverTyping?.invoke(JSONObject("""{"id":"u2","on":true}"""))
        idle()
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()

        org.junit.Assert.assertEquals("expected u2 typing", listOf("u2"), app.household.typingNow)
        org.junit.Assert.assertTrue("expected sharing=true", app.household.seen?.sharing == true)
        org.junit.Assert.assertTrue("expected maya in members=${app.household.members}", app.household.members.any { it.first == "u2" })
        val liveRegionMatcher = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and
            SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("maya is typing"))
        val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true).fetchSemanticsNodes()
        org.junit.Assert.assertTrue("expected polite typing node, found=${nodes.map { it.config.getOrNull(SemanticsProperties.ContentDescription) }}", nodes.any { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("maya is typing") })
        compose.onNode(liveRegionMatcher, useUnmergedTree = true).assertExists()
    }
}
