package app.grocerylist.local

import org.junit.Assert.assertEquals
import org.junit.Test

class ElementsTest {
    private fun of(vararg names: String) = symbols(names.mapIndexed { at, name -> "u$at" to name }).values.joinToString(" ")

    @Test fun twoLettersOfTheirOwnName() {
        assertEquals("Av Ma Mi", of("avi", "Maya", "mike"))
        assertEquals("Mb As", of("mbulkin06", "as14"))
        assertEquals("Ma Mi Mk", of("maya", "mike", "mark"))
        assertEquals("M Ma", of("m", "maya"))
    }

    @Test fun theSameFirstName() {
        assertEquals("Ma My", of("maya", "maya"))
        assertEquals("a last name goes first", "Ma Mk", of("maya", "maya.kim"))
        assertEquals("Ma My M Mb", of("maya", "maya", "maya", "maya"))
        assertEquals("nobody shares one", 50, symbols((1..50).map { "u$it" to "maya" }).values.toSet().size)
    }

    @Test fun someoneNewChangesNobody() {
        val people = listOf("a" to "maya", "b" to "maya", "c" to "mia", "d" to "mark")
        assertEquals(symbols(people), symbols(people + ("e" to "mary")) - "e")
    }

    /** What someone said stays after they leave, and it must not look like someone else said it. */
    @Test fun whoeverLeftSharesWithNobody() {
        val people = listOf("a" to "maya", "b" to "mark", "c" to "mason")
        assertEquals(mapOf("a" to "Ma", "b" to "Mk", "c" to "Mn"), symbols(people, people.toMap()))
        val after = symbols(people.drop(1), people.toMap())
        assertEquals(mapOf("b" to "Ma", "c" to "Mn"), after - "a")
        assertEquals("My", after["a"])
        assertEquals("the same without them", after - "a", symbols(people.drop(1)))
    }

    @Test fun oddNames() = assertEquals("? \uD83E\uDD8A 7 72 \u00C9l", of("", "\uD83E\uDD8A", "7", "7", "\u00E9lo"))
}
