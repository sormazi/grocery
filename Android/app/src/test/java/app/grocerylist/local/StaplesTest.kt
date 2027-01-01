package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StaplesTest {
    private val day = 86_400_000L
    private val hour = 3_600_000L
    private val start = 1_800_000_000_000L
    @After fun clean() = Fixture.reset()

    private fun lines() = Fixture.context.resources.openRawResource(R.raw.usual).bufferedReader().use { it.readLines() }
    private fun shipped() = Usual(Usual.read(lines().asSequence()), lazy { Products(Fixture.context) })

    private fun SQLiteDatabase.buy(name: String, at: Long) {
        val id = java.util.UUID.randomUUID().toString()
        execSQL("INSERT INTO events(item_id,name,action,source,at_ms,trip_id,stock_id,value) VALUES(?,?,'purchase','manual',?,?,?,'have')",
            arrayOf<Any>(id, name, at, "t-" + id, "s-" + name))
    }

    private fun SQLiteDatabase.dismiss(name: String, d: Int) =
        execSQL("INSERT INTO events(item_id,name,action,source,at_ms) VALUES('d',?,'dismiss','suggestion',?)",
            arrayOf<Any>(name, start + d * day))

    private fun Memory.at(d: Int, usual: Usual, open: Set<String> = emptySet()) =
        suggestions(open, start + d * day, start + d * day, usual = usual)

    private fun <T> history(name: String, purchases: List<Long>, body: (Memory, SQLiteDatabase) -> T): T =
        Fixture.open { memory, db ->
            db.putStock(Stock("s-" + name, name, "kitchen", "have"))
            purchases.forEach { db.buy(name, it) }
            body(memory, db)
        }.also { Fixture.reset() }

    @Test fun everyLineIsAProductThatUsualFinds() {
        val lines = lines()
        assertTrue(lines.first().contains("Estimates"))
        val entries = lines.filter { it.isNotBlank() && !it.startsWith("#") }
        val map = Usual.read(lines.asSequence())
        assertTrue(entries.isNotEmpty())
        assertEquals("no repeated names", entries.size, map.size)
        val products = Products(Fixture.context)
        val usual = shipped()
        for ((name, days) in map) {
            assertEquals(name, products.match(name))
            assertEquals(name, usual.product(name))
            assertEquals(name, days, usual.days(name))
            assertTrue(name + ": " + days, days in 7..42)
        }
    }

    @Test fun twoPurchasesOnDifferentDaysBringAnEstimateAtTheRightTime() {
        val usual = shipped()
        history("greek yogurt", listOf(start, start + 10 * day)) { memory, _ ->
            assertTrue(memory.at(21, usual).isEmpty())
            val n = memory.at(22, usual).single()
            assertEquals(listOf("greek yogurt", 10, 12, true), listOf(n.name, n.days, n.ago, n.borrowed))
            assertEquals("often lasts about 10 days. it has been 12.", lowItems(listOf(n), emptyList(), emptyList()).single().why)
        }
    }

    @Test fun twoPurchasesOnTheSameDayBringNothing() {
        history("greek yogurt", listOf(start, start + hour)) { memory, _ ->
            for (d in 1..30) assertTrue("day " + d, memory.at(d, shipped()).isEmpty())
        }
    }

    @Test fun thePersonsOwnRhythmWins() {
        history("greek yogurt", listOf(0, 16, 32, 48).map { start + it * day }) { memory, _ ->
            assertTrue(memory.at(60, shipped()).isEmpty())
            val n = memory.at(64, shipped()).single()
            assertFalse(n.borrowed)
            assertEquals("usually every 16 days. it has been 16.", lowItems(listOf(n), emptyList(), emptyList()).single().why)
        }
    }

    @Test fun stillHaveItSilencesForAWeek() {
        history("oats", listOf(start, start + 30 * day)) { memory, db ->
            assertEquals("oats", memory.at(66, shipped()).single().name)
            db.dismiss("oats", 66)
            for (d in 66..72) assertTrue("day " + d, memory.at(d, shipped()).isEmpty())
            assertEquals("oats", memory.at(73, shipped()).single().name)
        }
    }

    @Test fun nothingOnTheOpenListIsSuggested() {
        history("coffee beans", listOf(start, start + 30 * day)) { memory, _ ->
            val n = memory.at(66, shipped())
            assertEquals(1, n.size)
            assertTrue(memory.at(66, shipped(), open = setOf(productKey("coffee beans"))).isEmpty())
            assertTrue(lowItems(n, emptyList(), listOf(Item("coffee beans"))).isEmpty())
        }
    }

    private data class Count(var onTime: Int = 0, var early: Int = 0, var never: Int = 0, var intervals: Int = 0) {
        fun row(name: String) = "| " + listOf(name, intervals, onTime, early, never).joinToString(" | ") + " |"
    }
    /** Each purchase after the second is hidden in turn. A suggestion is too early when it came before three quarters
     * of the actual interval had passed, otherwise on time. Each day is checked before a purchase made that day, including
     * the day of the hidden purchase. This shows how the rules behave, not that the estimates are right. */
    @Test fun replayMadeUpHistories() {
        // Day of each coffee purchase. The bulk buyer buys twice on each of those days.
        val histories = linkedMapOf(
            "steady" to listOf(0, 26, 52, 78, 104, 130),
            "slow" to listOf(0, 40, 80, 120, 160, 200),
            "irregular" to listOf(0, 25, 35, 60, 68, 95, 100),
            "bulk" to listOf(0, 20, 55, 90, 125, 160)
        )
        val shipped = shipped()
        val empty = Usual(emptyMap(), lazy { Products(Fixture.context) })
        val out = ArrayList<String>()
        val suggested = ArrayList<Int>()
        for ((title, usual) in listOf("Empty usual.txt" to empty, "Estimates in usual.txt" to shipped)) {
            out.add("**" + title + "**")
            out.add("")
            out.add("| History | Hidden purchases | On time | Too early | Never |")
            out.add("|---|---:|---:|---:|---:|")
            val total = Count()
            for ((name, days) in histories) {
                val count = Count()
                history("coffee", emptyList()) { memory, db ->
                    fun buy(i: Int) {
                        db.buy("coffee", start + days[i] * day)
                        if (name == "bulk") db.buy("coffee", start + days[i] * day + hour)
                    }
                    buy(0); buy(1)
                    for (hidden in 2 until days.size) {
                        var first: Int? = null
                        for (d in days[hidden - 1] + 1..days[hidden]) {
                            if (memory.at(d, usual).any { it.name == "coffee" }) { first = d; break }
                        }
                        count.intervals++
                        val f = first
                        if (f == null) count.never++
                        else if ((f - days[hidden - 1]) < 0.75 * (days[hidden] - days[hidden - 1])) count.early++
                        else count.onTime++
                        buy(hidden)
                    }
                }
                total.onTime += count.onTime; total.early += count.early; total.never += count.never; total.intervals += count.intervals
                out.add(count.row(name))
                assertEquals(count.intervals, count.onTime + count.early + count.never)
            }
            out.add(total.row("total"))
            out.add("")
            suggested.add(total.onTime + total.early)
        }
        File("build/staples-replay.md").writeText(out.joinToString("\n"))
        println(out.joinToString("\n"))
        assertTrue("estimates should bring more suggestions", suggested[1] > suggested[0])
    }
}
