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

    private fun guestOp(seq: Int, payload: String, guestId: String = "g1", guestName: String = "pat") =
        JSONObject().put("seq", seq).put("actor", GUEST)
            .put("payload", JSONObject(payload).put("guest", JSONObject().put("id", guestId).put("name", guestName)))

    private fun claim(id: String, seq: Int, actor: String) =
        """{"kind":"list","id":"c$seq","time":$seq,"rows":[{"id":"$id","name":"x","done":false,"action":"claim","source":"manual"}]}"""

    private fun delete(id: String, seq: Int) =
        """{"kind":"list","id":"c$seq","time":$seq,"rows":[{"id":"$id","name":"x","done":false,"action":"delete","source":"manual"}]}"""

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

    @Test fun aHolderWhoLeftDoesNotCount() {
        freshDb("plan-left.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray().put(op(1, "u1", plan)).put(op(2, "u2", claim("i1", 2, "u2"))))
            val chat = db.chatList("u1")
            val items = db.listItems()
            assertEquals("u2", chat.holders(items, "u1")["i1"]?.member)
            // u2 is no longer in the house: the claim does not count.
            assertNull(chat.holders(items, "u1", members = setOf("u1"))["i1"])
        }
    }

    @Test fun aGuestCanHoldOne() {
        freshDb("plan-guest.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray().put(op(1, "u1", plan)).put(guestOp(2, claim("i1", 2, GUEST))))
            val chat = db.chatList("u1")
            val items = db.listItems()
            val holder = chat.holders(items, "u1")["i1"]
            assertTrue(holder?.isGuest == true)
            assertEquals("g1", holder?.guest)
            assertEquals("pat", holder?.name)
            // A guest is never "a member who left".
            assertEquals("g1", chat.holders(items, "u1", members = setOf("u1"))["i1"]?.guest)
        }
    }

    @Test fun twoPeopleTakingTheSameThingOfflineLastOneWins() {
        freshDb("plan-twice.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray()
                .put(op(1, "u1", plan))
                // i1: u1 then u2. i2: u2 then u1. Each phone's claim arrives in its own order.
                .put(op(2, "u1", claim("i1", 2, "u1")))
                .put(op(3, "u2", claim("i1", 3, "u2")))
                .put(op(4, "u2", claim("i2", 4, "u2")))
                .put(op(5, "u1", claim("i2", 5, "u1"))))
            val holders = db.chatList("u1").holders(db.listItems(), "u1")
            assertEquals("u2", holders["i1"]?.member)
            assertEquals("u1", holders["i2"]?.member)
        }
    }

    @Test fun anEditByAnOlderAppKeepsThePlan() {
        // An older app rewords the message but knows nothing of "plan": the plan stays.
        val edit = """{"kind":"list","id":"c2","time":2,"rows":[{"id":"p1","name":"tacos for 6, saturday 8 pm. who's getting what?","done":false,"action":"edit","source":"typed"}]}"""
        freshDb("plan-oldedit.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray().put(op(1, "u1", plan)).put(op(2, "u1", edit)))
            assertTrue("p1" in db.chatList("u1").plans)
            val message = db.conversation("u1").first { it.id == "p1" }
            assertEquals(Plan("tacos", 5, 1767398400000L), message.plan)
            assertEquals("tacos for 6, saturday 8 pm. who's getting what?", message.text)
        }
    }

    @Test fun aDeletedPlanIsStillNotClaimable() {
        freshDb("plan-deleted.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray()
                .put(op(1, "u1", plan))
                .put(op(2, "u1", delete("p1", 2)))
                .put(op(3, "u2", claim("p1", 3, "u2"))))
            val chat = db.chatList("u1")
            assertTrue(db.conversation("u1").none { it.id == "p1" })
            // The plan is gone from the chat, and a claim on its id still takes none of its things.
            assertTrue("p1" in chat.plans)
            val holders = chat.holders(db.listItems(), "u1")
            assertNull(holders["i1"])
            assertNull(holders["i2"])
            assertNull(holders["p1"])
        }
    }

    @Test fun anOlderItemWithTheSameNameIsNotAPLANThing() {
        val older = """{"kind":"list","id":"c3","time":3,"rows":[{"id":"old","name":"6 limes","done":true,"action":"check","source":"manual"}]}"""
        freshDb("plan-oldname.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(JSONArray().put(op(1, "u1", plan)).put(op(2, "u1", older)))
            val chat = db.chatList("u1")
            // "old" was never part of the plan: it is not counted, claimed or shown.
            assertEquals(setOf("i1", "i2"), planThingIds("p1", chat.made).toSet())
            val items = db.listItems()
            val holders = chat.holders(items, "u1")
            val count = planCount(planThingIds("p1", chat.made).mapNotNull { id ->
                items.firstOrNull { it.id == id }?.let { PlanThing(it.id, it.name, holders[it.id]?.member, it.done) }
            })
            assertEquals(2, count.total)
            assertEquals(0, count.taken)
        }
    }

    @Test fun plansOfEverySizeCountTheirThings() {
        for (count in listOf(1, 10, 11, 40)) {
            val rows = JSONArray().put(JSONObject("""{"id":"p$count","name":"tacos for 5, friday 7 pm. who's getting what?","done":false,"action":"add","source":"typed","say":true,"text":"tacos for 5, friday 7 pm. who's getting what?","plan":{"what":"tacos","for":5,"at":1767398400000}}"""))
            for (i in 1..count) {
                rows.put(JSONObject("""{"id":"p$count-t$i","name":"thing $i","done":false,"action":"add","source":"chat","from":["p$count"]}"""))
            }
            val payload = """{"kind":"list","id":"c$count","time":1,"rows":$rows}"""
            freshDb("plan-size-$count.db").use { memory ->
                val db = memory.writableDatabase
                db.receive(JSONArray().put(op(1, "u1", payload)))
                val chat = db.chatList("u1")
                val ids = planThingIds("p$count", chat.made)
                assertEquals("$count things", count, ids.size)
                val items = db.listItems()
                val holders = chat.holders(items, "u1")
                val planCount = planCount(ids.mapNotNull { id ->
                    items.firstOrNull { it.id == id }?.let { PlanThing(it.id, it.name, holders[it.id]?.member, it.done) }
                })
                assertEquals(count, planCount.total)
                assertEquals("0 of $count taken", takenLine(planCount))
            }
        }
    }

    @Test fun bringingLineJoinsNames() {
        assertEquals("you're bringing 6 limes and 2 bags ice", bringingLine(listOf("6 limes", "2 bags ice")))
        assertNull(bringingLine(emptyList()))
    }
}
