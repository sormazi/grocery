package app.grocerylist.local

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
class TalkTest {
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

    @Test fun whatIsTypedArrivesAsTyped() {
        maya("Movie at 8?")
        open()
        assertTrue(talk.send("  Ok, see you at 8!\nBring Leo  "))
        assertEquals("shown at once", listOf("Movie at 8?", "Ok, see you at 8!\nBring Leo"), words())
        assertNull("not sent yet", talk.messages.last().seq)
        idle()
        assertEquals("Ok, see you at 8!\nBring Leo", log.last().second.getJSONArray("rows").getJSONObject(0).getString("text"))
        assertEquals(2L, talk.messages.last().seq)
        assertEquals("ok, see you at 8! bring leo", app.items.first().name)
        assertFalse("nothing to send", talk.send(" \n "))
    }

    @Test fun aReplySaysWhatItAnswers() {
        val question = maya("Movie at 8?")
        open()
        talk.send("Yes", message("Movie at 8?")); idle()
        assertEquals(question, message("Yes").re)
        assertEquals(question, sent("add").last().getString("re"))
    }

    @Test fun offlineItWaitsAndKeepsItsOrder() {
        maya("Movie at 8?")
        open()
        offline = true
        listOf("One", "Two", "Three").forEach { talk.send(it) }; idle()
        assertEquals(listOf("Movie at 8?", "One", "Two", "Three"), words())
        assertTrue(talk.messages.drop(1).all { it.seq == null })
        offline = false
        app.household.sync(); idle()
        assertEquals(listOf(2L, 3L, 4L), talk.messages.drop(1).map { it.seq })
        assertEquals(listOf("Movie at 8?", "One", "Two", "Three"), words())
    }

    @Test fun theTextBoxKeepsWordsFromTheFirstMessageOn() {
        open()
        app.add("Where are you, Maya?"); idle()
        assertEquals(listOf("Where are you, Maya?"), words())
        assertTrue(talk.messages.single().said)
        app.add("ok, milk, eggs"); idle()
        assertEquals("groceries are still two items", listOf("eggs", "milk"), app.items.map { it.name }.filter { it == "milk" || it == "eggs" }.sorted())
    }

    @Test fun whatItAsksForLandsInTheSameChange() {
        maya("Where are you?"); maya("lol, on my way"); open()
        log += "u1" to saying("mine", "I'm on my way")!!; app.household.sync(); idle()
        assertTrue(app.chat.isConversation(app.items))
        val before = log.size
        talk.send("We need Ice"); idle()
        assertEquals("one change", before + 1, log.size)
        assertEquals(listOf("ice"), app.items.filter { it.id in app.chat.made }.map { it.name })
        assertEquals("We need Ice", talk.messages.last().text)
        app.undo(); idle()
        assertTrue("one undo takes back both", app.items.none { it.name == "ice" || it.name == "we need ice" })
        assertFalse("We need Ice" in words())
        assertEquals("the message is marked as one", 1, sent("undo").count { it.optBoolean("say") })
        talk.send("Just talking"); idle()
        assertNull("nothing landed, so there is nothing to undo", app.undoLabel)
    }

    /** What was sent as a message is one, whatever its words look like. */
    @Test fun plainSentencesKeepItAConversation() {
        maya("Where are you?"); maya("lol, on my way"); open()
        log += "u1" to saying("mine", "I'm on my way")!!; app.household.sync(); idle()
        assertTrue(app.chat.isConversation(app.items))
        for (line in listOf("Leo has the projector", "Door code 4411", "Parking behind the building", "Second floor", "Apartment 12", "Gate B", "Blue door")) {
            talk.send(line)
            assertTrue("$line, at once", app.chat.isConversation(app.items))
            idle()
            assertTrue("$line, saved", app.chat.isConversation(app.items))
            maya("$line, got it".take(12)); app.household.sync(); idle()
            assertTrue("$line, answered", app.chat.isConversation(app.items))
        }
        assertTrue(app.chat.made.isEmpty())
        assertTrue("nobody shops for a message", app.chat.toBuy(app.items).isEmpty())
        close(); open()
        assertTrue("opened again", app.chat.isConversation(app.items))
    }

    @Test fun deletingAMessageDoesNotEndTheConversation() {
        maya("Leo has the projector"); maya("Second floor"); open()
        log += "u1" to saying("mine", "Door code 4411")!!; app.household.sync(); idle()
        assertTrue(app.chat.isConversation(app.items))
        talk.delete(message("Door code 4411"))
        assertTrue("at once", app.chat.isConversation(app.items))
        idle(); pass(60)
        assertTrue("and once it is gone", app.chat.isConversation(app.items))
    }

    @Test fun aFewMessagesLeaveAGroceryListAList() {
        maya("Leo has the projector"); maya("Second floor")
        open()
        app.add("milk, eggs, bread, rice, apples, butter, cheese, onions"); idle()
        app.add("Where are you, Maya?"); idle()
        assertEquals(3, talk.messages.count { it.said })
        assertFalse(app.chat.isConversation(app.items))
        assertEquals(8, app.chat.toBuy(app.items).size)
    }

    @Test fun onlyYourOwnWordsChange() {
        maya("Movie at 8?")
        open()
        talk.send("see you at 8"); idle()
        assertFalse(talk.canEdit(message("Movie at 8?")))
        assertFalse(talk.edit(message("Movie at 8?"), "Movie at 9?"))
        assertFalse("nothing changed", talk.edit(message("see you at 8"), " see you at 8 "))
        assertTrue("capitals count", talk.edit(message("see you at 8"), "See you at 8")); idle()
        assertTrue(message("See you at 8").edited)
        assertEquals("See you at 8", sent("edit").single().getString("text"))
    }

    @Test fun aDeleteOnlyGoesOnceItCantBeUndone() {
        open()
        talk.send("Oops"); idle()
        talk.delete(message("Oops"))
        assertTrue(words().isEmpty())
        assertEquals("Oops", talk.deleted?.text)
        idle(); app.household.sync(); idle()
        assertTrue("a sync doesn't take it along", sent("delete").isEmpty())
        talk.undoDelete(); idle()
        assertNull(talk.deleted)
        assertEquals(listOf("Oops"), words())
        assertEquals(listOf("oops"), app.items.map { it.name })
        pass(60)
        assertTrue("and it never goes", sent("delete").isEmpty())

        talk.delete(message("Oops")); idle()
        pass(60)
        assertNull("the undo line is gone", talk.deleted)
        assertEquals(1, sent("delete").size)
        assertTrue(words().isEmpty())
    }

    @Test fun theNextMessageLetsADeleteGo() {
        open()
        talk.send("Oops"); idle()
        talk.delete(message("Oops")); idle()
        talk.send("Better"); idle()
        assertNull(talk.deleted)
        assertEquals(1, sent("delete").size)
        assertEquals(listOf("Better"), words())
    }

    @Test fun twoDeletesInARowUndoOnlyTheLast() {
        open()
        talk.send("One"); talk.send("Two"); idle()
        talk.delete(message("One")); talk.delete(message("Two")); idle()
        talk.undoDelete(); idle()
        assertEquals(listOf("Two"), words())
        assertEquals(1, sent("delete").size)
    }

    @Test fun leavingTheAppLetsADeleteGo() {
        open()
        talk.send("Oops"); idle()
        talk.delete(message("Oops")); idle()
        controller!!.pause().stop(); idle()
        assertNull(talk.deleted)
        controller!!.restart().start().resume(); idle()
        assertEquals(1, sent("delete").size)
    }

    @Test fun aMessageArrivingDoesNotEndTheUndo() {
        open()
        talk.send("Oops"); idle()
        talk.delete(message("Oops")); idle()
        maya("Hi"); app.household.sync(); idle()
        assertEquals(listOf("Hi"), words())
        talk.undoDelete(); idle()
        assertEquals(listOf("Oops", "Hi"), words())
    }

    @Test fun onlyTheWriterAndTheOwnerCanDelete() {
        maya("Movie at 8?")
        open()
        assertTrue("your list", talk.canDelete(message("Movie at 8?")))
        close()
        owner = "u2"
        open()
        assertFalse(talk.canDelete(message("Movie at 8?")))
        talk.delete(message("Movie at 8?")); idle()
        assertEquals(listOf("Movie at 8?"), words())
        talk.send("Yes"); idle()
        assertTrue(talk.canDelete(message("Yes")))
    }

    @Test fun oneReactionEach() {
        maya("Movie at 8?")
        open()
        talk.react(message("Movie at 8?"), "👍")
        assertEquals("at once", mapOf("u1" to "👍"), message("Movie at 8?").reactions)
        idle()
        talk.react(message("Movie at 8?"), "👍"); idle()
        assertEquals("the same one again is no change", 1, sent("react").size)
        log += "u2" to reacting(message("Movie at 8?"), "🍿")
        app.household.sync(); idle()
        assertEquals(mapOf("u1" to "👍", "u2" to "🍿"), message("Movie at 8?").reactions)
        talk.react(message("Movie at 8?"), ""); idle()
        assertEquals(mapOf("u2" to "🍿"), message("Movie at 8?").reactions)
    }

    @Test fun onlyWhatWasMissedIsNew() {
        maya("Before")
        open()
        assertEquals("a first look isn't a pile of news", 0, talk.unread)
        maya("While looking"); app.household.sync(); idle()
        assertEquals(0, talk.unread)
        controller!!.pause().stop(); idle()
        val first = maya("Missed one"); maya("Missed two")
        controller!!.restart().start().resume(); idle()
        assertEquals(2, talk.unread)
        assertEquals(first, talk.firstUnread)
        maya("Live"); app.household.sync(); idle()
        assertEquals("what arrives now isn't missed", 2, talk.unread)
        talk.send("Hi"); idle()
        assertNull("answering reads them", talk.firstUnread)
        close()
        val next = maya("After a restart")
        open()
        assertEquals(next, talk.firstUnread)
        assertEquals(1, talk.unread)
    }

    @Test fun nothingIsReadWhileItIsOff() {
        conversations = false
        maya("Movie at 8?")
        open()
        app.add("On my way, Maya"); idle()
        assertTrue(talk.messages.isEmpty())
        assertFalse("and nothing new is written", log.last().second.getJSONArray("rows").getJSONObject(0).has("text"))
    }

    /** The list on screen and the saved one have to agree, or the purchase is refused. */
    @Test fun whatAMessagePutOnTheListCanBeBought() {
        maya("Where are you?"); maya("lol, on my way"); open()
        log += "u1" to saying("mine", "I'm on my way")!!; app.household.sync(); idle()
        talk.send("We need Ice"); idle()
        app.toggle(app.items.single { it.name == "ice" }); idle()
        app.confirmPurchases(); idle()
        assertEquals("1 item moved home.", app.moved)
        assertTrue(app.stock.any { it.name == "ice" })
        assertTrue("We need Ice" in words())
    }

    @Test fun aFailedSaveDoesNotKeepADeleteFromTheOthers() {
        maya("Hi")
        open()
        talk.send("Oops"); idle()
        talk.delete(message("Oops")); idle()
        Memory(context, shared).use { it.writableDatabase.execSQL("CREATE TRIGGER broken BEFORE INSERT ON journal WHEN NEW.payload LIKE '%reaction%' BEGIN SELECT RAISE(ABORT,'full'); END") }
        talk.react(message("Hi"), "👍"); idle()
        assertEquals("last change wasn't saved. try again.", app.status)
        assertTrue("it isn't shown as saved", message("Hi").reactions.isEmpty())
        assertNull(talk.deleted)
        assertEquals(1, sent("delete").size)
        assertEquals(listOf("Hi"), words())
    }
    @Test fun anUndoThatCouldNotBeSavedCanBeTriedAgain() {
        open()
        talk.send("Oops"); idle()
        talk.delete(message("Oops")); idle()
        val stop = "CREATE TRIGGER broken BEFORE DELETE ON journal BEGIN SELECT RAISE(ABORT,'full'); END"
        Memory(context, shared).use { it.writableDatabase.execSQL(stop) }
        talk.undoDelete(); idle()
        assertEquals("Oops", talk.deleted?.text)
        Memory(context, shared).use { it.writableDatabase.execSQL("DROP TRIGGER broken") }
        talk.undoDelete(); idle()
        assertEquals(listOf("Oops"), words())
        pass(60)
        assertTrue(sent("delete").isEmpty())
    }

    @Test fun turningThePhoneKeepsWhatIsNew() {
        maya("Before")
        open()
        controller!!.pause().stop(); idle()
        val first = maya("Missed")
        controller!!.restart().start().resume(); idle()
        assertEquals(first, talk.firstUnread)
        controller!!.recreate(); idle()
        assertEquals(first, talk.firstUnread)
        close()
        open()
        assertEquals("opened again, it was read", 0, talk.unread)
    }

    @Test fun ownMessagesMakeItAConversationAtOnceAndSaveSay() {
        maya("Movie at 8?")
        open()
        talk.send("Yes!"); idle()
        talk.send("On my way"); idle()
        assertTrue("1 from Maya + 2 unsent from you should already be a conversation", app.chat.isConversation(app.items))
        app.add("Second floor"); idle()
        val row = Memory(context, shared).use { mem ->
            mem.readableDatabase.rawQuery("SELECT payload FROM journal WHERE payload LIKE '%second floor%'", null).use { c ->
                assertTrue(c.moveToFirst())
                JSONObject(c.getString(0)).getJSONArray("rows").getJSONObject(0)
            }
        }
        assertTrue("plain line in conversation must carry say: true", row.optBoolean("say"))
    }

    @Test fun restoredConversationShowsAsConversationRightAway() {
        Memory(context, shared).use { mem ->
            val db = mem.writableDatabase
            val rows = JSONArray(
                listOf("m1" to "Movie tonight?", "m2" to "I'm in", "m3" to "Bring chips").map { (id, text) ->
                    JSONObject().put("id", id).put("name", normalized(text)).put("done", false)
                        .put("action", "add").put("source", RESTORED).put("say", true).put("text", text)
                }
            )
            db.receive(JSONArray().put(JSONObject().put("seq", 1).put("actor", "u1").put("payload", operation("list").put("rows", rows))))
        }
        open()
        assertTrue("restored conversation with say: true must show as a conversation", app.chat.isConversation(app.items))
    }

    @Test fun ordinaryListStaysAList() {
        Memory(context, shared).use { mem ->
            val db = mem.writableDatabase
            val rows = JSONArray(
                listOf("milk", "eggs", "bread").map { name ->
                    JSONObject().put("id", name).put("name", name).put("done", false).put("action", "add").put("source", "typed")
                }
            )
            db.receive(JSONArray().put(JSONObject().put("seq", 1).put("actor", "u1").put("payload", operation("list").put("rows", rows))))
        }
        open()
        assertFalse("ordinary grocery list must stay a list", app.chat.isConversation(app.items))
    }

    @Test fun deleteSurvivesRotationAndUndoRestoresWithoutSendingDelete() {
        open()
        talk.send("Oops"); idle()
        talk.delete(message("Oops")); idle()
        assertEquals("Oops", talk.deleted?.text)
        controller!!.recreate(); idle()
        assertEquals("Oops", talk.deleted?.text)
        talk.undoDelete(); idle()
        assertNull(talk.deleted)
        assertEquals(listOf("Oops"), words())
        pass(60)
        assertTrue("no delete should have been sent", sent("delete").isEmpty())
    }

    @Test fun typingSignalFlowsThroughListen() {
        open()
        var deliverPresent: ((Set<String>) -> Unit)? = null
        var deliverTyping: ((JSONObject?) -> Unit)? = null
        controller!!.pause().stop(); idle()
        app.household.askSeen = { _, _, _ -> JSONObject().put("sharing", true).put("people", org.json.JSONArray()) }
        app.household.listen = { _, _, present, _, _, _, typing ->
            deliverPresent = present
            deliverTyping = typing
            Quiet
        }
        controller!!.start().resume(); idle()
        app.household.saw(1L); pass(5)
        deliverPresent?.invoke(setOf("u1", "u2"))
        idle()
        assertNotNull("listen should receive the typing callback", deliverTyping)
        deliverTyping?.invoke(JSONObject("""{"id":"u2","on":true}"""))
        idle()
        assertEquals(listOf("u2"), app.household.typingNow)
        deliverTyping?.invoke(JSONObject("""{"id":"u2","on":false}"""))
        idle()
        assertTrue(app.household.typingNow.isEmpty())
    }
}
