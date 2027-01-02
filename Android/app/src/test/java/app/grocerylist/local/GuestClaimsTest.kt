package app.grocerylist.local

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** RFC 003: claims by item id, `was` chains, left members, explicit chat claim rows, guest names, and journals.json 25-34. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GuestClaimsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun freshDb(name: String): Memory {
        context.deleteDatabase(name)
        return Memory(context, name)
    }

    private fun loadJournals(): JSONArray {
        val file = generateSequence(File(System.getProperty("user.dir")!!)) { it.parentFile }
            .map { File(it, "supabase/tests/journals.json") }.first(File::exists)
        return JSONArray(file.readText())
    }

    @Test fun journalsCases25To34MatchSqlClaims() {
        val journals = loadJournals()
        var checked = 0
        for (i in 0 until journals.length()) {
            val testCase = journals.getJSONObject(i)
            if (!testCase.has("claims")) continue
            checked++
            val about = testCase.getString("about")
            val expectedObj = testCase.getJSONObject("claims")
            val ops = testCase.getJSONArray("ops")
            val receiveArray = JSONArray()
            for (j in 0 until ops.length()) {
                val entry = ops.getJSONObject(j)
                receiveArray.put(
                    JSONObject()
                        .put("seq", (j + 1).toLong())
                        .put("actor", entry.getString("actor"))
                        .put("payload", entry.getJSONObject("payload"))
                )
            }
            freshDb("journals-claims-$i.db").use { memory ->
                val db = memory.writableDatabase
                db.receive(receiveArray)
                val items = db.listItems()
                val actual = db.chatList().holders(items, me = null)
                val expectedIds = expectedObj.keys().asSequence().toSet()
                assertEquals("case #${i + 1} ($about) keys", expectedIds, actual.keys)
                for (itemId in expectedIds) {
                    val exp = expectedObj.getJSONObject(itemId)
                    val got = actual.getValue(itemId)
                    if (exp.has("guest")) {
                        assertEquals("case #${i + 1} ($about) guest id", exp.getString("guest"), got.guest)
                        val expName = if (exp.has("name")) exp.getString("name") else null
                        assertEquals("case #${i + 1} ($about) guest name", expName, got.name)
                    } else {
                        assertEquals("case #${i + 1} ($about) member", exp.getString("member"), got.member)
                    }
                }
            }
        }
        assertTrue("expected at least 10 claims cases in journals.json, found $checked", checked >= 10)
    }

    @Test fun guestNameValidationAndIdentity() {
        assertEquals("leo", validGuestName("  leo  "))
        assertEquals("a".repeat(24), validGuestName("a".repeat(24)))
        assertNull(validGuestName(null))
        assertNull(validGuestName("   "))
        assertNull(validGuestName("a".repeat(25)))
        assertNull(validGuestName("leo\na"))
        assertNull(validGuestName("leo\u0007a"))
        assertNull(validGuestName("leo/a"))
        assertNull(validGuestName("leo:a"))
        assertNull(validGuestName("leo@a"))
        assertNull(validGuestName("leo<a>"))

        // Two guests with the same display name stay distinct by guest.id.
        val g1 = ClaimHolder(guest = "g-1", name = "leo")
        val g2 = ClaimHolder(guest = "g-2", name = "leo")
        assertNotEquals(g1.key, g2.key)
        assertTrue(g1.key.contains("g-1"))
    }

    @Test fun twoSameNamedItemsHaveIndependentClaims() {
        val m1 = "10000000-0000-4000-8000-000000000001"
        val ops = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[
                    {"id":"i1","name":"milk","done":false,"action":"add","source":"typed"},
                    {"id":"i2","name":"milk","done":false,"action":"add","source":"typed"}
                ]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[
                    {"id":"i1","name":"milk","done":false,"action":"claim","source":"manual"}
                ]}
            """.trimIndent())))
        freshDb("two-milk.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(ops)
            val holders = db.chatList().holders(db.listItems(), me = null)
            assertEquals(m1, holders["i1"]?.member)
            assertNull(holders["i2"])
        }
    }

    @Test fun leftMemberClaimDoesNotCountAndEarlierMemberWins() {
        val m1 = "10000000-0000-4000-8000-000000000001"
        val m2 = "10000000-0000-4000-8000-000000000002"
        val ops = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"i1","name":"wine","done":false,"action":"add","source":"typed"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"i1","name":"wine","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 3).put("actor", m2).put("payload", JSONObject("""
                {"kind":"list","id":"c3","time":3,"rows":[{"id":"i1","name":"wine","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
        freshDb("left-member.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(ops)
            // Both members present -> m2 wins.
            assertEquals(m2, db.chatList().holders(db.listItems(), me = null, members = setOf(m1, m2))["i1"]?.member)
            // m2 left -> m2's claim doesn't count, m1 wins.
            assertEquals(m1, db.chatList().holders(db.listItems(), me = null, members = setOf(m1))["i1"]?.member)
            // Both left -> nobody holds it.
            assertNull(db.chatList().holders(db.listItems(), me = null, members = setOf("someone-else"))["i1"])
        }
    }

    @Test fun deleteUndoneTwiceCarriesClaimViaWas() {
        val m1 = "10000000-0000-4000-8000-000000000001"
        val ops = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"i1","name":"cheese","done":false,"action":"add","source":"typed"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"i1","name":"cheese","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 3).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c3","time":3,"rows":[{"id":"i1","name":"cheese","done":false,"action":"delete","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 4).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c4","time":4,"rows":[{"id":"i2","name":"cheese","done":false,"action":"add","source":"manual","was":"i1"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 5).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c5","time":5,"rows":[{"id":"i2","name":"cheese","done":false,"action":"delete","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 6).put("actor", m1).put("payload", JSONObject("""
                {"kind":"list","id":"c6","time":6,"rows":[{"id":"i3","name":"cheese","done":false,"action":"add","source":"manual","was":"i2"}]}
            """.trimIndent())))
        freshDb("was-twice.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(ops)
            assertEquals(m1, db.chatList().holders(db.listItems(), me = null)["i3"]?.member)
        }
    }

    @Test fun chatClaimRowTargetsItemOrLineAndSkipsNonClaims() {
        val existingWine = Item("wine", false, "w1")
        val chat = ChatList(made = mapOf("w1" to emptyList()))
        val msgLine = Item("i'll get the wine", false, "msg1")
        val claimRow = chat.claimRowFor(msgLine, "i'll get the wine", "u1", listOf(existingWine), emptyList())
        assertNotNull(claimRow)
        assertEquals("claim", claimRow!!.action)
        assertEquals("w1", claimRow.item.id)

        // When adding the item in the same change, targets that new item's id.
        val addedIce = Change(Item("ice", false, "ice-new"), "add", "chat", from = listOf("msg2"))
        val msgLine2 = Item("i'll get ice", false, "msg2")
        val claimRow2 = ChatList().claimRowFor(msgLine2, "i'll get ice", "u1", emptyList(), listOf(addedIce))
        assertEquals("ice-new", claimRow2?.item?.id)

        // When no item exists yet, targets the message line itself.
        val msgLine3 = Item("i'll get snacks", false, "msg3")
        val claimRow3 = ChatList().claimRowFor(msgLine3, "i'll get snacks", "u1", emptyList(), emptyList())
        assertEquals("msg3", claimRow3?.item?.id)

        // Line claiming nothing produces no claim row.
        val chatter = Item("on my way!", false, "msg4")
        assertNull(ChatList().claimRowFor(chatter, "on my way!", "u1", listOf(existingWine), emptyList()))
    }

    @Test fun tapThenOlderAppWordsGiveLaterPerson() {
        val a = "10000000-0000-4000-8000-000000000001"
        val m = "10000000-0000-4000-8000-000000000002"
        val ops = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", a).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", a).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"w1","name":"wine","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 3).put("actor", m).put("payload", JSONObject("""
                {"kind":"list","id":"c3","time":3,"rows":[{"id":"l1","name":"no i'll get the wine","done":false,"action":"add","source":"typed"}]}
            """.trimIndent())))
        freshDb("tap-then-words.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(ops)
            assertEquals(m, db.chatList().getters(db.listItems(), me = a)["w1"])
        }
    }

    @Test fun backingOutInWordsWritesUnclaimRowsOnlyForOwnItems() {
        val a = "10000000-0000-4000-8000-000000000001"
        val m = "10000000-0000-4000-8000-000000000002"
        val ops = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", a).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[
                    {"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]},
                    {"id":"i1","name":"ice","done":false,"action":"add","source":"chat","from":["p1"]}
                ]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", a).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"w1","name":"wine","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 3).put("actor", m).put("payload", JSONObject("""
                {"kind":"list","id":"c3","time":3,"rows":[{"id":"i1","name":"ice","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
        freshDb("drop-unclaim.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(ops)
            val items = db.listItems()
            val chat = db.chatList(a)
            val dropOwn = chat.claimRowsFor(Item("i can't get the wine", false, "d1"), "i can't get the wine", a, items, emptyList())
            assertEquals(listOf("unclaim" to "w1"), dropOwn.map { it.action to it.item.id })
            val dropOther = chat.claimRowsFor(Item("i can't get the ice", false, "d2"), "i can't get the ice", a, items, emptyList())
            assertTrue("backing out of someone else's item writes nothing", dropOther.isEmpty())
        }
    }

    @Test fun tileCountExcludesChatLinesOnceListExists() {
        val m = "10000000-0000-4000-8000-000000000002"
        val ops = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", m).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"line1","name":"wine?","done":false,"action":"add","source":"typed"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", m).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"line1","name":"wine?","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 3).put("actor", m).put("payload", JSONObject("""
                {"kind":"list","id":"c3","time":3,"rows":[{"id":"item1","name":"wine","done":false,"action":"add","source":"chat","from":["line1"]}]}
            """.trimIndent())))
        freshDb("tile-count.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(ops)
            val items = db.listItems()
            val getters = db.chatList().getters(items, me = null)
            // Only the shopping list item counts on the tile, not the chat line it came from.
            assertEquals(mapOf("item1" to m), getters)
        }
    }

    @Test fun claimRowsTableAndMixedLineRoundTripThroughHolders() {
        val me = "10000000-0000-4000-8000-000000000001"
        val maya = "10000000-0000-4000-8000-000000000002"

        fun runCase(dbName: String, initial: JSONArray, text: String, check: (List<Change>, Map<String, ClaimHolder>) -> Unit) {
            freshDb(dbName).use { memory ->
                val db = memory.writableDatabase
                db.receive(initial)
                val items = db.listItems()
                val chat = db.chatList(me)
                val line = Item(normalized(text), false, "new-line")
                val rows = chat.claimRowsFor(line, text, me, items, emptyList())
                val op = saying(line.id, text, null, rows)!!
                val nextSeq = initial.length() + 1L
                db.receive(JSONArray().put(JSONObject().put("seq", nextSeq).put("actor", me).put("payload", op)))
                val afterHolders = db.chatList(me).holders(db.listItems(), me)
                check(rows, afterHolders)
            }
        }

        // 1. "i'll get the wine and ice" -> claims BOTH wine and ice
        val list1 = JSONArray().put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
            {"kind":"list","id":"c1","time":1,"rows":[
                {"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]},
                {"id":"i1","name":"ice","done":false,"action":"add","source":"chat","from":["p1"]}
            ]}
        """.trimIndent())))
        runCase("tbl-1.db", list1, "i'll get the wine and ice") { rows, holders ->
            assertEquals(setOf("w1", "i1"), rows.filter { it.action == "claim" }.map { it.item.id }.toSet())
            assertEquals(me, holders["w1"]?.member)
            assertEquals(me, holders["i1"]?.member)
        }

        // 2. "yes please" after maya asked "should i get the ice?" -> NO row written; maya holds ice
        val list2 = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"i1","name":"ice","done":false,"action":"add","source":"chat","from":["p1"]}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", maya).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"m1","name":"should i get the ice?","done":false,"action":"add","source":"typed","say":true,"text":"should i get the ice?"}]}
            """.trimIndent())))
        runCase("tbl-2.db", list2, "yes please") { rows, holders ->
            assertTrue("expected no row when confirming maya's offer, got $rows", rows.isEmpty())
            assertEquals(maya, holders["i1"]?.member)
        }

        // 3. "i'll get it" after "can you get the milk?" while holding wine -> claims milk, NOT wine
        val list3 = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[
                    {"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]},
                    {"id":"k1","name":"milk","done":false,"action":"add","source":"chat","from":["p1"]}
                ]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"w1","name":"wine","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 3).put("actor", maya).put("payload", JSONObject("""
                {"kind":"list","id":"c3","time":3,"rows":[{"id":"m1","name":"can you get the milk?","done":false,"action":"add","source":"typed","say":true,"text":"can you get the milk?"}]}
            """.trimIndent())))
        runCase("tbl-3.db", list3, "i'll get it") { rows, holders ->
            assertEquals(listOf("claim" to "k1"), rows.map { it.action to it.item.id })
            assertEquals(me, holders["k1"]?.member)
            assertEquals(me, holders["w1"]?.member)
        }

        // 4. "actually i can't" after tapping wine -> unclaim wine
        val list4 = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"w1","name":"wine","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
        runCase("tbl-4.db", list4, "actually i can't") { rows, holders ->
            assertEquals(listOf("unclaim" to "w1"), rows.map { it.action to it.item.id })
            assertNull(holders["w1"])
        }

        // 5. "i can't make it" frees everything you hold
        val list5 = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[
                    {"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]},
                    {"id":"i1","name":"ice","done":false,"action":"add","source":"chat","from":["p1"]}
                ]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[
                    {"id":"w1","name":"wine","done":false,"action":"claim","source":"manual"},
                    {"id":"i1","name":"ice","done":false,"action":"claim","source":"manual"}
                ]}
            """.trimIndent())))
        runCase("tbl-5.db", list5, "i can't make it") { rows, holders ->
            assertEquals(setOf("w1", "i1"), rows.filter { it.action == "unclaim" }.map { it.item.id }.toSet())
            assertNull(holders["w1"])
            assertNull(holders["i1"])
        }

        // 6. Mixed line: "i can't get the wine but i'll get ice" -> unclaim wine AND claim ice
        val list6 = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[
                    {"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]},
                    {"id":"i1","name":"ice","done":false,"action":"add","source":"chat","from":["p1"]}
                ]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"w1","name":"wine","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
        runCase("tbl-6.db", list6, "i can't get the wine but i'll get ice") { rows, holders ->
            assertEquals(setOf("unclaim" to "w1", "claim" to "i1"), rows.map { it.action to it.item.id }.toSet())
            assertNull(holders["w1"])
            assertEquals(me, holders["i1"]?.member)
        }
    }

    @Test fun namelessBackOutAfterOtherAsksUnheldItemFreesNothing() {
        val me = "10000000-0000-4000-8000-000000000001"
        val maya = "10000000-0000-4000-8000-000000000002"

        fun assertFreesNothing(dbName: String, initial: JSONArray, text: String) {
            freshDb(dbName).use { memory ->
                val db = memory.writableDatabase
                db.receive(initial)
                val items = db.listItems()
                val chat = db.chatList(me)
                val line = Item(normalized(text), false, "reply-1")
                val rows = chat.claimRowsFor(line, text, me, items, emptyList())
                assertTrue("$dbName ($text) should free nothing, got $rows", rows.isEmpty())
                val op = saying(line.id, text, null, rows)!!
                db.receive(JSONArray().put(JSONObject().put("seq", initial.length() + 1L).put("actor", me).put("payload", op)))
                val afterHolders = db.chatList(me).holders(db.listItems(), me)
                assertEquals("$dbName ($text) should keep wine", me, afterHolders["w1"]?.member)
            }
        }

        val withTap = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"w1","name":"wine","done":false,"action":"claim","source":"manual"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 3).put("actor", maya).put("payload", JSONObject("""
                {"kind":"list","id":"c3","time":3,"rows":[{"id":"m1","name":"can you get the milk?","done":false,"action":"add","source":"typed","say":true,"text":"can you get the milk?"}]}
            """.trimIndent())))

        assertFreesNothing("r1-tap-sorry.db", withTap, "sorry i can't")
        assertFreesNothing("r1-tap-it.db", withTap, "i can't get it")

        val withWords = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["p1"]}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"l1","name":"i'll get the wine","done":false,"action":"add","source":"typed","say":true,"text":"i'll get the wine"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 3).put("actor", maya).put("payload", JSONObject("""
                {"kind":"list","id":"c3","time":3,"rows":[{"id":"m1","name":"can you get the milk?","done":false,"action":"add","source":"typed","say":true,"text":"can you get the milk?"}]}
            """.trimIndent())))

        assertFreesNothing("r1-words-sorry.db", withWords, "sorry i can't")
        assertFreesNothing("r1-words-it.db", withWords, "i can't get it")
    }

    @Test fun backingOutAfterOlderAppWordClaimUnclaimsPaperItem() {
        val me = "10000000-0000-4000-8000-000000000001"
        val initial = JSONArray()
            .put(JSONObject().put("seq", 1).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c1","time":1,"rows":[{"id":"l1","name":"i'll get the wine","done":false,"action":"add","source":"typed","say":true,"text":"i'll get the wine"}]}
            """.trimIndent())))
            .put(JSONObject().put("seq", 2).put("actor", me).put("payload", JSONObject("""
                {"kind":"list","id":"c2","time":2,"rows":[{"id":"w1","name":"wine","done":false,"action":"add","source":"chat","from":["l1"]}]}
            """.trimIndent())))

        freshDb("r2-paper-unclaim.db").use { memory ->
            val db = memory.writableDatabase
            db.receive(initial)
            val items = db.listItems()
            val chat = db.chatList(me)
            val text = "i can't get it"
            val line = Item(normalized(text), false, "d1")
            val rows = chat.claimRowsFor(line, text, me, items, emptyList())
            assertEquals(listOf("unclaim" to "w1"), rows.map { it.action to it.item.id })
            val op = saying(line.id, text, null, rows)!!
            db.receive(JSONArray().put(JSONObject().put("seq", 3L).put("actor", me).put("payload", op)))
            val afterHolders = db.chatList(me).holders(db.listItems(), me)
            assertNull("wine on the paper should be freed", afterHolders["w1"])
        }
    }

    private object QuietSocket : WebSocket {
        override fun cancel() {}
        override fun close(code: Int, reason: String?) = true
        override fun queueSize() = 0L
        override fun request() = Request.Builder().url("https://example.com").build()
        override fun send(text: String) = true
        override fun send(bytes: ByteString) = true
    }

    private fun idleQueues() {
        Memory.queue.submit {}.get()
        Household.network.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun talkSendAndAddNamesBothWriteClaimRows() {
        val me = "u1"
        val shared = "shared-$me-l1.db"
        context.deleteDatabase(shared)
        context.getSharedPreferences("house", 0).edit()
            .putString("uid", me)
            .putString("names", """{"u1":"avi","u2":"maya"}""")
            .putString("house", "l1")
            .putString("file", shared)
            .putString("lists", """[{"id":"l1","name":"party","temporary":false,"owner":"u1"}]""")
            .commit()
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit()
            .putBoolean("walkthroughSeen", true)
            .putBoolean("historyNoticeSeen", true)
            .commit()

        val built = Robolectric.buildActivity(GroceryActivity::class.java).create()
        val app = built.get()
        app.household.askSync = { _, _, _ -> JSONObject().put("house", "l1").put("revision", 0).put("changes", JSONArray()) }
        app.household.listen = { _, _, _, _, _, _, _ -> QuietSocket }
        built.start().resume().visible()
        idleQueues()

        try {
            // 1. Conversation: Talk.send("i'll get wine and ice") writes claim rows in the same op.
            assertTrue(app.talk.send("i'll get wine and ice"))
            idleQueues()
            Memory(context, shared).use { memory ->
                val db = memory.readableDatabase
                val ops = db.rawQuery("SELECT payload FROM journal ORDER BY rowid", null).use { c ->
                    buildList { while (c.moveToNext()) add(JSONObject(c.getString(0))) }
                }
                val claimRows = ops.last().getJSONArray("rows").objects().filter { it.optString("action") == "claim" }
                assertTrue("Talk.send should write claim rows in same change", claimRows.isNotEmpty())
            }

            // 2. Ordinary text box: GroceryActivity.add("i'll get chips") writes claim row.
            app.add("i'll get chips")
            idleQueues()
            Memory(context, shared).use { memory ->
                val db = memory.readableDatabase
                val ops = db.rawQuery("SELECT payload FROM journal ORDER BY rowid", null).use { c ->
                    buildList { while (c.moveToNext()) add(JSONObject(c.getString(0))) }
                }
                val allClaimRows = ops.flatMap { it.optJSONArray("rows")?.objects().orEmpty() }
                    .filter { it.optString("action") == "claim" && it.optString("name").contains("chips") }
                assertTrue("GroceryActivity.add should write claim row for chips", allClaimRows.isNotEmpty())
            }
        } finally {
            built.pause().stop().destroy()
            idleQueues()
        }
    }
}
