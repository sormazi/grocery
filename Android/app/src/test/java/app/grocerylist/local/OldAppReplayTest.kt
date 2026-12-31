package app.grocerylist.local

import app.grocerylist.local.old.HouseholdState as OldHouseholdState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Journals written by today's app, replayed by the last public release, 1.17-test8. */
class OldAppReplayTest {
    private fun today() = HouseholdState()
    private fun old() = OldHouseholdState()
    private fun replay(state: Any, ops: List<JSONObject>, actor: String = "a"): Pair<List<Item>, Map<String, Stock>> = when (state) {
        is HouseholdState -> { ops.forEach { state.apply(it, actor) }; state.list.toList() to state.stock.toMap() }
        is OldHouseholdState -> { ops.forEach { state.apply(it, actor) }; state.list.toList() to state.stock.toMap() }
        else -> error("unknown replay")
    }

    @Test fun lastPublicReleaseReadsJournalsWrittenByToday() {
        val milk = Item("Milk", false, "10000000-0000-0000-0000-000000000001")
        val eggs = Item("2 eggs", false, "10000000-0000-0000-0000-000000000002")
        val bread = Item("bread", false, "10000000-0000-0000-0000-000000000003")
        val ops = mutableListOf<JSONObject>()

        // A list change made by today's app, with the 'from' field a made-from-chat item has.
        val add = listOperation(listOf(
            Change(milk, "add", "manual"),
            Change(eggs, "add", "typed"),
            Change(bread, "add", "chat", from = listOf("line-1"))
        ))
        // Unknown fields a newer version may add to a change or a row.
        add.put("futureField", JSONObject().put("v", 2))
        add.getJSONArray("rows").getJSONObject(0).put("unknownRowField", "ignored")
        ops += add

        // Taps on "i'll get this" are list changes too. The last public release skips the actions it does not know.
        ops += listOperation(listOf(Change(milk, "claim", "manual")))
        ops += listOperation(listOf(Change(milk, "unclaim", "manual")))
        ops += listOperation(listOf(Change(bread, "claim", "manual"))).apply {
            getJSONArray("rows").getJSONObject(0).put("who", "a")
        }
        // Edit with unknown fields.
        ops += listOperation(listOf(Change(bread.copy(name = "sourdough bread"), "edit", "manual"))).apply {
            put("unknown", JSONArray().put(1).put(2))
        }
        ops += listOperation(listOf(Change(bread.copy(name = "sourdough bread", done = true), "check", "manual")))

        // Buy and undo it. The item comes back with its name and position.
        val buy = operation("buy").put("rows", JSONArray().put(bread.copy(name = "sourdough bread", done = true).json()))
            .put("device", "phone")
        ops += buy
        ops += operation("undo").put("trip", buy.getString("id")).put("note", "ignored")

        // Home items use the rooms today's app writes: place holds the real room, room the old fallback.
        val soap = Stock("20000000-0000-0000-0000-000000000001", "soap", "medicine", "have").json()
            .put("extra", true)
        val pills = Stock("20000000-0000-0000-0000-000000000002", "pills", "self-care", "low").json()
        ops += operation("import").put("rows", JSONArray()).put("stock", JSONArray().put(soap).put(pills))
            .put("sales", JSONArray()).put("unknown", "value")
        ops += operation("stock").put("stock", soap.getString("id"))
            .put("patch", JSONObject().put("name", "soap").putRoom("baby").put("level", "low").put("unknown", 1))
        ops += listOperation(listOf(Change(eggs.copy(name = "3 eggs"), "edit", "manual")))

        val (oldItems, oldStock) = replay(old(), ops)
        val (todayItems, todayStock) = replay(today(), ops)

        val expected = listOf(
            Item("milk", false, milk.id),
            Item("3 eggs", false, eggs.id),
            Item("sourdough bread", true, bread.id)
        )
        assertEquals("the last public release keeps every item, once, unchanged by claims and unknown fields", expected, oldItems)
        assertEquals("today's app agrees", expected, todayItems)
        assertEquals("the undone purchase keeps the item as it was bought", listOf(false, false, true), oldItems.map(Item::done))
        assertEquals("home items keep their real place", "baby", oldStock[soap.getString("id")]?.room)
        assertEquals("home items keep their real place", "self-care", oldStock[pills.getString("id")]?.room)
        assertEquals("old and today agree on the items at home", todayStock.keys, oldStock.keys)
    }

    @Test fun claimsAndUnknownFieldsDoNotChangeAList() {
        val tea = Item("tea", false, "30000000-0000-0000-0000-000000000001")
        val add = listOperation(listOf(Change(tea, "add", "typed")))
        val ops = listOf(
            add,
            listOperation(listOf(Change(tea, "claim", "manual"))).apply {
                put("future", true)
                getJSONArray("rows").getJSONObject(0).put("futureRow", JSONArray())
            },
            listOperation(listOf(Change(tea, "unclaim", "manual"))),
            // An action today's app does not know yet.
            listOperation(listOf(Change(tea, "react", "chat"))).apply {
                getJSONArray("rows").getJSONObject(0).put("emoji", "star")
            }
        )
        val (oldItems, _) = replay(old(), ops)
        val (todayItems, _) = replay(today(), ops)
        assertEquals(listOf(tea), oldItems)
        assertEquals(listOf(tea), todayItems)
    }

    @Test fun lastPublicReleaseReadsEveryJournalInJournalsJson() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "supabase/tests/journals.json") }.first(File::exists)
        val journals = JSONArray(file.readText()).objects()
        assertTrue("journals.json has the shared cases", journals.size >= 14)
        journals.forEachIndexed { index, journal ->
            val old = OldHouseholdState()
            val today = HouseholdState()
            journal.getJSONArray("ops").objects().forEach { op ->
                val payload = op.getJSONObject("payload")
                val actor = op.getString("actor")
                old.apply(payload, actor)
                today.apply(payload, actor)
            }
            val oldItems = old.list.toList()
            val todayItems = today.list.toList()
            val about = journal.optString("about").takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
            val label = "journal ${index + 1} of ${journals.size}$about"
            if (index == 0 || index == 13) {
                // 1.17-test8 puts undone purchases in a different place. The items are the same.
                assertEquals("$label: same items without order", todayItems.sortedBy { it.id }, oldItems.sortedBy { it.id })
            } else {
                assertEquals("$label: same items in order", todayItems, oldItems)
            }
        }
    }
}
