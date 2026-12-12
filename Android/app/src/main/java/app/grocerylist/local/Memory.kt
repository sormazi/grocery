package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.Executors

internal fun normalized(name: String) = name.trim().lowercase().replace(Regex("\\s+"), " ")

internal data class Change(val item: Item, val action: String, val source: String, val previous: String? = null)

internal class Memory(context: Context) : SQLiteOpenHelper(context, "memory.db", null, 1) {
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
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    fun record(changes: List<Change>, now: Long) {
        if (changes.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (change in changes) {
                val (item, action, source, previous) = change
                if (action == "purchase") {
                    val alreadyConfirmed = db.rawQuery("""SELECT action FROM events WHERE item_id=?
                        AND action IN ('purchase','check') ORDER BY id DESC LIMIT 1""", arrayOf(item.id)).use {
                        it.moveToFirst() && it.getString(0) == "purchase"
                    }
                    if (alreadyConfirmed) continue
                }
                db.execSQL("INSERT OR IGNORE INTO events(item_id,name,action,source,at_ms,previous) VALUES(?,?,?,?,?,?)",
                    arrayOf(item.id, normalized(item.name), action, source, now, previous?.let(::normalized)))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun suggestions(open: Set<String>, now: Long): List<String> {
        val dates = mutableMapOf<String, MutableList<Long>>()
        val suppressed = open.toMutableSet()
        readableDatabase.rawQuery("""SELECT name,action,at_ms FROM events
            WHERE action IN ('purchase','dismiss','undo') ORDER BY at_ms""", null).use { rows ->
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
