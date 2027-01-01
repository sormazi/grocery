package app.grocerylist.local
import app.grocerylist.local.old.HouseholdState as OldHouseholdState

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
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** From the text box to what the others get, on a phone that is connected to a server made up here. */
@RunWith(RobolectricTestRunner::class)
class ChatTogetherTest {
    private val context get() = Fixture.context
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val talk get() = app.talk
    private val shared = "shared-u1-l1.db"
    private var owner = "u1"
    private var offline = false
    /** What the server has: every change with who made it. */
    private val log = CopyOnWriteArrayList<Pair<String, JSONObject>>()

    @Before fun setUp() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }.apply { isAccessible = true }.set(null, null)
        conversations = true
    }
    @After fun clean() {
        close()
        conversations = BuildConfig.CONVERSATION
        context.deleteDatabase(shared)
        context.getSharedPreferences("house", 0).edit().clear().commit()
        Fixture.reset()
    }

    private fun idle() = repeat(8) {
        Memory.queue.submit {}.get()
        Household.network.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun pass(seconds: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds)); idle() }
    private fun close() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        idle()
    }
    private fun answer(after: Long, ops: JSONArray): JSONObject {
        if (offline) throw IOException("offline")
        ops.objects().forEach { op -> if (log.none { it.second.getString("id") == op.getString("id") }) log += "u1" to JSONObject(op.toString()) }
        val changes = log.withIndex().filter { it.index + 1 > after }.map { (at, change) ->
            JSONObject().put("seq", at + 1).put("actor", change.first).put("payload", JSONObject(change.second.toString()))
        }
        return JSONObject().put("house", "l1").put("revision", log.size).put("changes", JSONArray(changes))
    }
    private fun open() {
        context.getSharedPreferences("house", 0).edit().putString("uid", "u1").putString("names", """{"u1":"avi","u2":"maya"}""").putString("house", "l1")
            .putString("file", shared).putString("lists", """[{"id":"l1","name":"doc night","temporary":false,"owner":"$owner"}]""").commit()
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
    private fun words() = talk.messages.map { it.text }
    private fun message(text: String) = talk.messages.single { it.text == text }
    private fun sent(action: String) = log.flatMap { it.second.getJSONArray("rows").objects() }.filter { it.optString("action") == action }

    private fun conversation() {
        maya("Where are you?"); maya("lol, on my way"); open()
        log += "u1" to saying("mine", "I'm on my way")!!
        app.household.sync(); idle()
    }
    private fun serverMessages(): List<ChatMessage> {
        val c = Conversation("u1")
        log.toList().forEachIndexed { i, e -> c.apply(JSONObject(e.second.toString()), e.first, (i + 1).toLong(), null) }
        return c.all
    }
    private fun summary(ms: List<ChatMessage>) = ms.map { listOf(it.id, it.text, it.re, it.edited, it.reactions).toString() }
    private fun paper() = app.items.filter { it.id in app.chat.made && !it.done }.map { it.name }.sorted()

    @Test fun offlineReplyEditDeleteAndReactArriveOnceAfterReconnect() {
        conversation()
        talk.send("First note"); talk.send("Second note"); idle()
        offline = true
        talk.send("Reply offline", message("Where are you?")); idle()
        assertTrue(talk.edit(message("First note"), "First note changed")); idle()
        talk.react(message("Where are you?"), "👍"); idle()
        talk.delete(message("Second note")); idle(); pass(60)
        close(); open()
        val before = summary(talk.messages)
        offline = false
        app.household.sync(); idle()
        app.household.sync(); idle()
        assertEquals(before, summary(talk.messages))
        assertEquals(summary(serverMessages()), summary(talk.messages))
        assertEquals(message("Where are you?").id, message("Reply offline").re)
        assertTrue(message("First note changed").edited)
        assertEquals(mapOf("u1" to "👍"), message("Where are you?").reactions)
        assertFalse("Second note" in words())
        assertEquals(talk.messages.size, talk.messages.map { it.id }.toSet().size)
        assertTrue(talk.messages.all { it.seq != null })
    }

    @Test fun offlineNewMessageEditedAndDeletedBeforeReconnect() {
        conversation()
        offline = true
        talk.send("Draft one"); talk.send("Draft two"); idle()
        assertTrue(talk.edit(message("Draft one"), "Draft one edited")); idle()
        talk.react(message("Draft two"), "😂"); idle()
        talk.delete(message("Draft two")); idle()
        talk.undoDelete(); idle()
        talk.send("Draft three"); idle()
        talk.delete(message("Draft three")); idle(); pass(60)
        offline = false
        app.household.sync(); idle()
        assertEquals(summary(serverMessages()), summary(talk.messages))
        assertTrue("Draft one edited" in words())
        assertTrue("Draft two" in words())
        assertFalse("Draft three" in words())
        assertEquals(talk.messages.size, talk.messages.map { it.id }.toSet().size)
        close(); open()
        assertEquals(summary(serverMessages()), summary(talk.messages))
    }

    @Test fun rotateWhileADeleteCanStillBeUndone() {
        conversation()
        talk.send("Keep? delete?", null); idle()
        talk.delete(message("Keep? delete?")); idle()
        assertNotNull(talk.deleted)
        controller!!.recreate()
        app.household.askSync = { _, after, ops -> answer(after, ops) }
        app.household.listen = { _, _, _, _, _, _, _ -> Quiet }
        idle()
        println("A5-ROTATE deletedMessages=" + words() + " undoBanner=" + (talk.deleted?.text) + " serverDeletes=" + sent("delete").size)
        assertFalse("Keep? delete?" in words())
        assertEquals("Keep? delete?", talk.deleted?.text)
        assertEquals(0, sent("delete").size)
        talk.undoDelete(); idle()
        assertNull(talk.deleted)
        assertEquals(app.status, 1, words().count { it == "Keep? delete?" })
        pass(60)
        app.household.sync(); idle()
        assertEquals(0, sent("delete").size)
        assertEquals(1, serverMessages().map { it.text }.count { it == "Keep? delete?" })
        assertEquals(summary(serverMessages()), summary(talk.messages))

        // After turning the phone again, the delete goes out once when its time is over.
        talk.delete(message("Keep? delete?")); idle()
        controller!!.recreate()
        app.household.askSync = { _, after, ops -> answer(after, ops) }
        app.household.listen = { _, _, _, _, _, _, _ -> Quiet }
        idle()
        assertEquals("Keep? delete?", talk.deleted?.text)
        pass(60)
        assertNull(talk.deleted)
        app.household.sync(); idle()
        assertEquals(1, sent("delete").size)
        assertFalse("Keep? delete?" in words())
        assertEquals(summary(serverMessages()), summary(talk.messages))
    }

    @Test fun editAndDeleteAMessageThatAddedAnItem() {
        conversation()
        talk.send("We need Ice"); idle()
        assertEquals(listOf("ice"), paper())
        assertTrue(talk.edit(message("We need Ice"), "We need lemon")); idle()
        println("A5-PAPER after edit=" + paper())
        talk.delete(message("We need lemon")); idle()
        println("A5-PAPER after delete=" + paper())
        talk.undoDelete(); idle()
        println("A5-PAPER after undo=" + paper())
        talk.delete(message("We need lemon")); idle(); pass(60)
        close(); open()
        println("A5-PAPER reopened=" + paper() + " messages=" + words())
        assertFalse("We need lemon" in words())
        assertEquals(paper().size, paper().toSet().size)
    }

    @Test fun lastPublicReplayReadsTheCombinedJournal() {
        conversation()
        talk.send("We need Ice"); talk.send("Milk please"); idle()
        talk.send("Reply", message("We need Ice")); idle()
        talk.edit(message("Reply"), "Reply edited"); idle()
        talk.react(message("We need Ice"), "👍"); idle()
        app.add("milk next eggs", spoken = true); idle()
        talk.delete(message("Milk please")); idle(); pass(60)
        val old = OldHouseholdState()
        val today = HouseholdState()
        log.toList().forEach { (actor, op) ->
            old.apply(JSONObject(op.toString()), actor)
            today.apply(JSONObject(op.toString()), actor)
        }
        println("A5-OLD old=" + old.list.map { it.id + ":" + it.name + ":" + it.done })
        println("A5-OLD new=" + today.list.map { it.id + ":" + it.name + ":" + it.done })
        assertEquals(today.list.toList(), old.list.toList())
    }

    @Test fun speakingWhileAReplyIsHalfWritten() {
        conversation()
        app.add("milk next eggs", spoken = true); idle()
        println("A5-VOICE paper=" + paper() + " messages=" + words())
        assertTrue(paper().containsAll(listOf("milk", "eggs")))
        assertFalse(words().any { it.contains("milk next eggs") || it == "milk" || it == "eggs" })
        close(); open()
        assertTrue(paper().containsAll(listOf("milk", "eggs")))
        assertEquals(summary(serverMessages()), summary(talk.messages))
    }
}
