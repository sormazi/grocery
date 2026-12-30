package app.grocerylist.local

import org.junit.Assert.*
import org.junit.Test

class AmountTest {
    @Test fun theAmountIsNotPartOfTheProduct() {
        mapOf(
            "2 milk" to "milk", "2x milk" to "milk", "2 x milk" to "milk", "milk x2" to "milk", "milk (2)" to "milk",
            "1.5 lb ground beef" to "ground beef", "1/2 lb butter" to "butter", "1 1/2 lb butter" to "butter", "500g flour" to "flour",
            "2 bags of ice" to "ice", "3 cans tuna" to "tuna", "two milk" to "milk", "a dozen eggs" to "eggs", "dozen eggs" to "eggs",
            "6 pack of beer" to "beer", "  2   Milk " to "milk"
        ).forEach { (typed, product) -> assertEquals(typed, product, productName(typed)) }
    }

    @Test fun numbersThatBelongToTheProductStay() {
        listOf("7 up", "7up", "2% milk", "3 musketeers", "9 volt battery", "5 hour energy", "12 grain bread", "1000 island dressing",
            "409 cleaner", "2", "2 lb", "v8", "one a day", "milk", "eggs", "wd 40", "gallon of milk", "50/50 mix").forEach {
            assertEquals(it, productName(it))
        }
    }

    @Test fun aContainerThatIsPartOfTheProductStays() {
        assertEquals("can opener", productName("1 can opener"))
        assertEquals("box cutters", productName("2 box cutters"))
        assertEquals("6 pack", productName("6 pack"))
    }

    @Test fun oneProductHasOneKey() {
        assertTrue(sameProduct("milk", "2 milk"))
        assertTrue(sameProduct("avocado", "3 avocados"))
        assertTrue(sameProduct("Dish  Soap", "dish soap"))
        assertFalse(sameProduct("milk", "2% milk"))
        assertFalse(sameProduct("milk", "oat milk"))
        assertFalse(sameProduct("🍞", "🥚"))
        assertFalse(sameProduct("7 up", "up"))
    }

    @Test fun typingOffersWhatWasBoughtBefore() {
        val stock = listOf(Stock("1", "milk", "kitchen", "have", 3), Stock("2", "oat milk", "kitchen", "have", 9),
            Stock("3", "mint", "kitchen", "have", 8), Stock("4", "bread", "kitchen", "have", 1), Stock("5", "miso", "kitchen", "have", 1), Stock("6", "mirin", "kitchen", "have", 0))
        assertEquals(listOf("mint", "milk", "miso"), completions("mi", stock, emptyList()))
        assertEquals(listOf("2 milk"), completions("2 mil", stock.filter { it.name == "milk" }, emptyList()))
        assertEquals("only the last of several", listOf("eggs, bread"), completions("eggs, br", stock, emptyList()))
        assertEquals("not what is on the list", listOf("mint", "miso", "mirin"), completions("mi", stock, listOf(Item("2 milk"))))
        assertEquals("bought again", listOf("bread"), completions("bre", stock, listOf(Item("bread", done = true))))
        assertTrue(completions("", stock, emptyList()).isEmpty())
        assertTrue(completions("eggs, ", stock, emptyList()).isEmpty())
        assertTrue("nothing left to type", completions("bread", stock, emptyList()).isEmpty())
    }

    @Test fun theListIsGroupedByRoom() {
        val names = listOf("sponges", "milk", "see you at 5", "toothpaste", "bread")
        val rows = names.map { Item(it) }
        val rooms = mapOf("sponges" to "cleaning", "milk" to "kitchen", "toothpaste" to "bathroom", "bread" to "kitchen", "see you at 5" to "other")
        assertEquals(listOf(null to listOf("see you at 5"), "kitchen" to listOf("milk", "bread"), "bathroom" to listOf("toothpaste"), "cleaning" to listOf("sponges")),
            grouped(rows, setOf("see you at 5")) { rooms.getValue(it) }.map { (room, items) -> room to items.map(Item::name) })
    }

    @Test fun oneRoomNeedsNoHeading() {
        val rows = listOf(Item("milk"), Item("hello"), Item("bread"))
        assertEquals(listOf(null to rows), grouped(rows, setOf("hello")) { "kitchen" })
        assertTrue(grouped(emptyList(), emptySet()) { "kitchen" }.isEmpty())
    }
}
