package app.grocerylist.local

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HouseTest {
    @Test fun sharedPurchases() {
        val state = HouseholdState()
        val milk = Item("milk")
        val eggs = Item("eggs")
        fun change(item:Item, action:String, actor:String) =
            state.apply(listOperation(listOf(Change(item,action,"typed"))),actor)
        change(milk,"add","a")
        change(eggs,"add","b")
        change(milk.copy(name="oat milk"),"edit","a")
        change(milk.copy(done=true),"check","b")
        assertEquals(listOf(eggs,milk.copy(done=true,name="oat milk")),state.list)
        fun purchase() = operation("buy").put("rows",JSONArray().put(milk.json()))
        val first = purchase()
        state.apply(first,"a")
        state.apply(purchase(),"b")
        assertEquals(1,state.sales.size)
        assertEquals("oat milk",state.stock.values.single().name)
        val undo = operation("undo").put("trip",first.getString("id"))
        state.apply(undo,"b")
        assertEquals(1,state.sales.size)
        state.apply(undo,"a")
        assertTrue(state.sales.isEmpty() && state.stock.isEmpty())
        assertEquals(2,state.list.size)
        change(eggs,"delete","b")
        change(eggs,"check","a")
        assertEquals(1,state.list.size)
    }

    /** Undoing a delete or a removal has to come out the same on every phone, whichever version it runs. */
    @Test fun undoneDeletesComeBackOnEveryPhone() {
        val state = HouseholdState()
        val milk = Item("milk", true)
        fun change(item: Item, action: String) = state.apply(listOperation(listOf(Change(item, action, "manual"))), "a")
        change(milk, "add")
        change(milk, "delete")
        change(milk, "add")
        assertTrue("an id is only ever added once", state.list.isEmpty())
        val back = Item(milk.name, milk.done)
        change(back, "add")
        assertEquals(listOf(back), state.list)

        val tea = Stock("s", "tea", "kitchen", "low")
        val put = listOperation(emptyList()).put("stock", JSONArray().put(tea.json()))
        state.apply(put, "a")
        state.apply(operation("stock").put("stock", "s"), "a")
        assertTrue(state.stock.isEmpty())
        repeat(2) { state.apply(put, "a") }
        assertEquals(listOf(tea), state.stock.values.toList())
        assertEquals(listOf(back), state.list)
    }

    /** A phone that only knows the first four rooms drops an item in any other room from its screen. */
    @Test fun olderPhonesGetARoomTheyKnow() {
        val first = setOf("kitchen", "bathroom", "cleaning", "other")
        for (room in rooms) {
            val row = Stock("s", "thing", room, "have").json()
            assertTrue(room, row.getString("room") in first)
            val state = HouseholdState()
            state.apply(listOperation(emptyList()).put("stock", JSONArray().put(row)), "a")
            assertEquals(room, state.stock.values.single().room)

            val patch = JSONObject().putRoom(room)
            assertTrue(room, patch.getString("room") in first)
            state.apply(operation("stock").put("stock", "s").put("patch", patch), "a")
            assertEquals(room, state.stock.values.single().room)
        }
    }

    @Test fun roomsFromOtherVersionsAreUnderstood() {
        fun shared(name: String, room: String) = HouseholdState().also {
            val row = JSONObject().put("name", name).put("id", "s").put("room", room).put("level", "have")
            it.apply(listOperation(emptyList()).put("stock", JSONArray().put(row)), "a")
        }
        assertEquals("an older guess is sorted again", "medicine", shared("ibuprofen", "bathroom").stock.values.single().room)
        assertEquals("anything else was chosen", "cleaning", shared("ibuprofen", "cleaning").stock.values.single().room)
        assertEquals("a room this version lacks", "other", shared("ibuprofen", "garage").stock.values.single().room)
        val state = shared("ibuprofen", "bathroom")
        state.apply(operation("stock").put("stock", "s").put("patch", JSONObject().put("room", "bathroom")), "a")
        assertEquals("set by hand on an older phone", "bathroom", state.stock.values.single().room)
    }

    @Test fun imports() {
        val state=HouseholdState()
        val first=Item("milk")
        val stock=Stock("s","milk","kitchen","have")
        val sale=org.json.JSONObject().put("stock","s").put("row","r").put("time",42).put("trip","t")
        val batch=operation("import").put("stock",JSONArray().put(stock.json()))
            .put("rows",JSONArray().put(first.json()).put(Item(" Milk ").json()))
            .put("sales",JSONArray().put(sale))
        repeat(2) { state.apply(batch,"a") }
        assertEquals(1,state.stock.size)
        assertEquals(1,state.sales.size)
        assertEquals(1,state.list.size)
    }

    @Test fun arrival() {
        assertFalse(closeEnough(120f,10f,200,1f))
        assertFalse(closeEnough(39f,55f,200,1f))
        assertFalse(closeEnough(30f,10f,11000,1f))
        assertFalse(closeEnough(20f,10f,200,9f))
        assertTrue(closeEnough(35f,10f,200,1f))
    }
}
