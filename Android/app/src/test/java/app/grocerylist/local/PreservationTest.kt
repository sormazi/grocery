package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

internal const val DAY = 86400000L

/** Synthetic databases written with the frozen DDL that earlier releases shipped. */
/** A phone that has answered the permissions and seen the whole tutorial. */
internal fun android.content.SharedPreferences.Editor.onboarded() = putInt("setup", Setup.Done.ordinal).allLessonsShown()

internal object Fixture {
    val context: Context get() = ApplicationProvider.getApplicationContext()

    private const val EVENTS_V1 = """CREATE TABLE events (
            id INTEGER PRIMARY KEY, item_id TEXT NOT NULL, name TEXT NOT NULL,
            action TEXT NOT NULL, source TEXT NOT NULL, at_ms INTEGER NOT NULL, previous TEXT)"""
    private const val ONCE = """CREATE UNIQUE INDEX once_per_item ON events(item_id,action)
            WHERE action IN ('add','undo','delete','accept')"""

    fun raw(version: Int, name: String = "memory.db", fill: SQLiteDatabase.() -> Unit) {
        context.deleteDatabase(name)
        context.openOrCreateDatabase(name, 0, null).use { db ->
            db.execSQL(EVENTS_V1)
            db.execSQL(ONCE)
            if (version >= 2) {
                db.execSQL("CREATE TABLE checklist(id TEXT PRIMARY KEY, name TEXT NOT NULL, done INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE stock(id TEXT PRIMARY KEY, name TEXT UNIQUE NOT NULL, room TEXT NOT NULL, level TEXT NOT NULL)")
                for (column in listOf("trip_id", "stock_id", "value")) db.execSQL("ALTER TABLE events ADD COLUMN $column TEXT")
                db.execSQL("CREATE UNIQUE INDEX trip_entry ON events(trip_id,stock_id) WHERE action='purchase'")
                db.execSQL("CREATE INDEX stock_history ON events(stock_id,action,at_ms)")
            }
            if (version >= 3) db.execSQL("CREATE TABLE journal(op TEXT PRIMARY KEY,seq INTEGER UNIQUE,actor TEXT,payload TEXT NOT NULL)")
            db.fill()
            db.version = version
        }
    }

    fun SQLiteDatabase.event(id: Long, item: String, name: String, action: String, at: Long, source: String = "manual",
                             previous: String? = null, trip: String? = null, stock: String? = null, value: String? = null) =
        execSQL("INSERT INTO events(id,item_id,name,action,source,at_ms,previous,trip_id,stock_id,value) VALUES(?,?,?,?,?,?,?,?,?,?)",
            arrayOf<Any?>(id, item, name, action, source, at, previous, trip, stock, value))

    /** Every state the product distinguishes, with gaps in row ids and a stock item that was removed later. */
    fun SQLiteDatabase.household() {
        execSQL("INSERT INTO checklist(id,name,done) VALUES('i-eggs','eggs',0),('i-soap','Dish  Soap',1),('i-tea','tea',0)")
        execSQL("INSERT INTO stock VALUES('s-milk','milk','bathroom','low'),('s-oats','oats','kitchen','have')")
        for (n in 0L..5L) event(10 + n, "m$n", "milk", "purchase", (100 + n * 7) * DAY, trip = "t$n", stock = "s-milk", value = "have")
        event(17, "o0", "oats", "purchase", 120 * DAY, trip = "t9", stock = "s-oats", value = "have")
        event(18, "g0", "ghee", "purchase", 121 * DAY, trip = "t9", stock = "s-ghee", value = "have")
        event(19, "s-ghee", "ghee", "remove", 122 * DAY, previous = "have", stock = "s-ghee")
        event(20, "s-milk", "milk", "category", 123 * DAY, previous = "kitchen", stock = "s-milk", value = "bathroom")
        event(21, "s-milk", "milk", "status", 124 * DAY, previous = "have", stock = "s-milk", value = "low")
        event(25, "i-tea", "tea", "add", 125 * DAY, source = "gemini")
        event(26, "i-soap", "dish soap", "add", 126 * DAY, source = "formatted")
        event(27, "i-soap", "dish soap", "edit", 126 * DAY, previous = "soap")
        event(28, "i-soap", "dish soap", "check", 127 * DAY)
        event(29, "x", "gum", "delete", 128 * DAY)
        event(30, "n1", "oats", "dismiss", 90 * DAY, source = "suggestion")
        event(31, "i-eggs", "eggs", "add", 129 * DAY, source = "typed")
    }

    fun SQLiteDatabase.table(sql: String): List<List<String?>> = rawQuery(sql, null).use { rows ->
        buildList { while (rows.moveToNext()) add((0 until rows.columnCount).map(rows::getString)) }
    }
    const val EVENTS = "SELECT id,item_id,name,action,source,at_ms,previous,trip_id,stock_id,value FROM events ORDER BY id"
    fun SQLiteDatabase.contents() = listOf(table(EVENTS),
        table("SELECT id,name,done FROM checklist ORDER BY rowid"), table("SELECT * FROM stock ORDER BY id"))

    fun <T> open(name: String = "memory.db", body: (Memory, SQLiteDatabase) -> T): T =
        Memory(context, name).use { body(it, it.writableDatabase) }
    private val network = java.net.ProxySelector.getDefault()
    /** A build with the real addresses must not reach them from a test. Every connection is refused until [online]. */
    fun offline() = java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
        override fun select(uri: java.net.URI?) = listOf(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", 1)))
        override fun connectFailed(uri: java.net.URI?, address: java.net.SocketAddress?, error: java.io.IOException?) = Unit
    })
    fun online() = java.net.ProxySelector.setDefault(network)

    fun reset() { context.databaseList().forEach { context.deleteDatabase(it) } }
}

/** Upgrading in place must never alter what an earlier release stored. */
@RunWith(RobolectricTestRunner::class)
class PreservationTest {
    @After fun clean() = Fixture.reset()

    @Test fun populatedV115AndV116Upgrade() = with(Fixture) {
        raw(3) { household() }
        val before = context.openOrCreateDatabase("memory.db", 0, null).use { it.contents() }
        val now = 143 * DAY
        repeat(2) {
            open { memory, db ->
                assertEquals(before, db.contents())
                assertEquals(listOf("milk"), memory.suggestions(emptySet(), now, now).map { it.name })
                assertEquals(listOf(6, 1), db.inventory().map { it.count })
            }
        }
    }

    @Test fun populatedV113Upgrade() = with(Fixture) {
        raw(2) { household() }
        val before = context.openOrCreateDatabase("memory.db", 0, null).use { it.contents() }
        open { _, db -> assertEquals(before, db.contents()) }
    }

    @Test fun v112ImportsLegacyListAndKeepsEvents() = with(Fixture) {
        context.getSharedPreferences("grocery", 0).edit()
            .putString("items", """[{"id":"a","name":"Milk","done":true},{"id":"b","name":"eggs"}]""")
            .putString("stores", """[{"id":"st","name":"shop","lat":1.0,"lon":2.0}]""").commit()
        raw(1) {
            execSQL("INSERT INTO events VALUES(4,'a','milk','add','typed',5,NULL),(9,'a','milk','purchase','manual',6,NULL)")
        }
        open { _, db ->
            assertEquals(listOf(Item("milk", true, "a"), Item("eggs", false, "b")), db.listItems())
            assertEquals(listOf(listOf("4", "add", "5"), listOf("9", "purchase", "6")), db.table("SELECT id,action,at_ms FROM events ORDER BY id"))
            assertEquals("milk", db.inventory().single().name)
        }
        val prefs = context.getSharedPreferences("grocery", 0)
        assertFalse(prefs.contains("items"))
        assertTrue(prefs.contains("stores"))
    }

    @Test fun confirmUndoAndEraseKeepTheirMeaning() = with(Fixture) {
        raw(3) { household() }
        open { _, db ->
            val before = db.contents()
            val trip = Trip("trip", db.listItems(), db.inventory())
            db.confirm(trip)
            assertEquals(1, db.inventory().single { it.name == "dish soap" }.count)
            assertEquals(listOf("i-eggs", "i-tea"), db.listItems().map { it.id })
            db.revert(trip)
            assertEquals(before, db.contents())
            db.delete("events", null, null)
            assertEquals(before.drop(1), db.contents().drop(1))
        }
    }

    @Test fun interruptedWriteRollsBack() = with(Fixture) {
        raw(3) { household() }
        open { _, db ->
            val before = db.contents()
            db.beginTransaction()
            db.saveList(emptyList())
            db.delete("events", null, null)
            db.endTransaction()
            assertEquals(before, db.contents())
        }
    }
}
