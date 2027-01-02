package app.grocerylist.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The plan in the chat: its things, the count, and claims on the plan message itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlanChatTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before fun flagOn() {
        conversations = true
        Flags.resetForTests()
        Flags.start(context, System.currentTimeMillis(), Flags.knownFlags, null, { null }, {}, 99, true, "plan_meal=on")
    }

    @After fun reset() {
        conversations = BuildConfig.CONVERSATION
        Flags.resetForTests()
    }

    private fun freshDb(name: String): Memory {
        context.deleteDatabase(name)
        return Memory(context, name)
    }

    private fun op(seq: Int, actor: String, payload: String) =
        JSONObject().put("seq", seq).put("actor", actor).put("payload", JSONObject(payload))

    private val plan = """{"kind":"list","id":"c1","time":1,"rows":[
      {"id":"p1","name":"tacos for 5, friday 7 pm. who's getting what?","done":false,"action":"add","source":"typed","say":true,"text":"tacos for 5, friday 7 pm. who's getting what?","plan":{"what":"tacos","for":5,"at":1767398400000}},
      {"id":"i1","name":"6 limes","done":false,"action":"add","source":"chat","from":["p1"]},
      {"id":"i2","name":"6 limes","done":false,"action":"add","source":"chat","from":["p1"]},
      {"id":"old","name":"6 limes","done":false,"action":"add","source":"manual"}]}"""

    @Test fun aClaimOnThePlanMessageIsIgnored() {
        val claim = """{"kind":"list","id":"c2","time":2,"rows":[{"id":"p1","name":"tacos","done":false,"action":"claim","source":"manual"}]}"""
        freshDb("plan-claim.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray().put(op(1, "u1", plan)).put(op(2, "u2", claim)))
            val chat = db.chatList("u1")
            assertTrue("p1" in chat.plans)
            val holders = chat.holders(db.listItems(), "u1")
            assertNull(holders["i1"])
            assertNull(holders["i2"])
            assertNull(holders["p1"])
        }
    }

    @Test fun withTheFlagOffAClaimOnTheMessageCountsAsBefore() {
        Flags.resetForTests()
        Flags.start(context, System.currentTimeMillis(), Flags.knownFlags, null, { null }, {}, 99, true, "")
        val claim = """{"kind":"list","id":"c2","time":2,"rows":[{"id":"p1","name":"tacos","done":false,"action":"claim","source":"manual"}]}"""
        freshDb("plan-claim-off.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray().put(op(1, "u1", plan)).put(op(2, "u2", claim)))
            val holders = db.chatList("u1").holders(db.listItems(), "u1")
            assertEquals("u2", holders["i1"]?.member)
        }
    }

    @Test fun aReplyOfIllGetThisToThePlanClaimsNothing() {
        freshDb("plan-reply.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray().put(op(1, "u1", plan)))
            val chat = db.chatList("u1")
            val line = Item("i'll get this", false, "r1")
            assertTrue(chat.claimRowsFor(line, "i'll get this", "u2", db.listItems(), emptyList(), "p1").isEmpty())
            val own = Item("tacos for 5, friday 7 pm. who's getting what?", false, "p1")
            assertTrue(chat.claimRowsFor(own, own.name, "u1", db.listItems(), emptyList()).none { it.item.id == "p1" })
        }
    }

    @Test fun twoThingsWithTheSameNameAreCountedById() {
        val claim = """{"kind":"list","id":"c2","time":2,"rows":[{"id":"i1","name":"6 limes","done":false,"action":"claim","source":"manual"}]}"""
        val older = """{"kind":"list","id":"c3","time":3,"rows":[{"id":"old","name":"6 limes","done":true,"action":"check","source":"manual"}]}"""
        freshDb("plan-names.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray().put(op(1, "u1", plan)).put(op(2, "u2", claim)).put(op(3, "u1", older)))
            val chat = db.chatList("u1")
            val items = db.listItems()
            val ids = planThingIds("p1", chat.made)
            assertEquals(setOf("i1", "i2"), ids.toSet())
            val holders = chat.holders(items, "u1")
            val things = ids.mapNotNull { id -> items.firstOrNull { it.id == id } }.map {
                PlanThing(it.id, it.name, holders[it.id]?.member, it.done)
            }
            val count = planCount(things)
            assertEquals(2, count.total)
            assertEquals(1, count.taken)
            assertEquals("1 of 2 taken", takenLine(count))
        }
    }

    @Test fun bringingLineJoinsNames() {
        assertEquals("you're bringing 6 limes and 2 bags ice", bringingLine(listOf("6 limes", "2 bags ice")))
        assertNull(bringingLine(emptyList()))
    }
}
