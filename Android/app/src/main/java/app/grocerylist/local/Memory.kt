package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.Executors

internal fun normalized(name: String) = name.trim().lowercase().replace(Regex("\\s+"), " ")

internal data class Change(val item: Item, val action: String, val source: String, val previous: String? = null)

internal class Memory(private val context: Context) : SQLiteOpenHelper(context, "memory.db", null, 2) {
    companion object {
        val queue = Executors.newSingleThreadExecutor()
        private const val DAY = 86400000L
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE events (
            id INTEGER PRIMARY KEY, item_id TEXT NOT NULL, name TEXT NOT NULL,
            action TEXT NOT NULL, source TEXT NOT NULL, at_ms INTEGER NOT NULL, previous TEXT)""")
        db.execSQL("""CREATE UNIQUE INDEX once_per_item ON events(item_id,action)
            WHERE action IN ('add','undo','delete','accept')""")
        onUpgrade(db,1,2)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.createInventory()
            db.saveList(GroceryData(context).legacyItems())
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        val prefs = context.getSharedPreferences("grocery", Context.MODE_PRIVATE)
        if (prefs.contains("items")) prefs.edit().remove("items").apply()
    }

    fun suggestions(open: Set<String>, now: Long): List<String> {
        val dates = mutableMapOf<String, MutableList<Long>>()
        val suppressed = open.toMutableSet()
        readableDatabase.rawQuery("""SELECT s.name,e.action,e.at_ms FROM events e JOIN stock s ON e.stock_id=s.id
            WHERE e.action='purchase'
            UNION ALL SELECT name,action,at_ms FROM events WHERE action IN ('dismiss','undo')
            ORDER BY at_ms""", null).use { rows ->
            while (rows.moveToNext()) {
                val name = rows.getString(0)
                val time = rows.getLong(2)
                if (rows.getString(1) == "purchase") dates.getOrPut(name) { mutableListOf() }.add(time)
                else if (now - time < 7 * DAY) suppressed.add(name)
            }
        }
        return dates.mapNotNull { (name, times) ->
            if (name in suppressed) return@mapNotNull null
            val gaps = times.zipWithNext { a, b -> b - a }.filter { it >= DAY }.sorted()
            if (gaps.size < 3) return@mapNotNull null
            val median = (gaps[(gaps.size - 1) / 2] + gaps[gaps.size / 2]) / 2
            val due = times.last() + median
            if (due > now) null else name to due
        }.sortedBy { it.second }.take(3).map { it.first }
    }
}

internal fun SQLiteDatabase.recordChanges(changes: List<Change>, now: Long) {
    for (change in changes) {
        val (item, action, source, previous) = change
        execSQL("INSERT OR IGNORE INTO events(item_id,name,action,source,at_ms,previous) VALUES(?,?,?,?,?,?)",
            arrayOf<Any?>(item.id, normalized(item.name), action, source, now, previous?.let(::normalized)))
    }
}
