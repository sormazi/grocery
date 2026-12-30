package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import java.util.UUID

internal val levels = listOf("have", "low", "out")
internal data class Stock(val id: String, val name: String, val room: String, val level: String,
                          val count: Int = 0, val last: Long = 0)
internal data class Trip(val id: String, val before: List<Item>, val stock: List<Stock>)

internal fun SQLiteDatabase.createInventory() {
    execSQL("CREATE TABLE checklist(id TEXT PRIMARY KEY, name TEXT NOT NULL, done INTEGER NOT NULL)")
    execSQL("CREATE TABLE stock(id TEXT PRIMARY KEY, name TEXT UNIQUE NOT NULL, room TEXT NOT NULL, level TEXT NOT NULL)")
    execSQL("ALTER TABLE events ADD COLUMN trip_id TEXT")
    execSQL("ALTER TABLE events ADD COLUMN stock_id TEXT")
    execSQL("ALTER TABLE events ADD COLUMN value TEXT")
    execSQL("CREATE UNIQUE INDEX trip_entry ON events(trip_id,stock_id) WHERE action='purchase'")
    execSQL("CREATE INDEX stock_history ON events(stock_id,action,at_ms)")
    // Only explicit legacy confirmations have purchase events.
    rawQuery("SELECT DISTINCT name FROM events WHERE action='purchase'", null).use {
        while (it.moveToNext()) {
            val name = it.getString(0)
            val id = UUID.randomUUID().toString()
            putStock(Stock(id, name, roomFor(name), "have"))
            execSQL("UPDATE events SET stock_id=? WHERE name=? AND action='purchase'", arrayOf(id,name))
        }
    }
}

internal fun SQLiteDatabase.saveList(items: List<Item>) {
    delete("checklist", null, null)
    compileStatement("INSERT INTO checklist(id,name,done) VALUES(?,?,?)").use { stmt ->
        for (item in items) {
            stmt.bindString(1,item.id)
            stmt.bindString(2,item.name)
            stmt.bindLong(3,if (item.done) 1L else 0L)
            stmt.executeInsert()
        }
    }
}

/** Rows the screen had not loaded yet, such as a restore that just committed, are kept below. */
internal fun SQLiteDatabase.savePersonal(shown: Set<String>, value: List<Item>) {
    val known = shown + value.map(Item::id)
    saveList(value + listItems().filter { it.id !in known })
}

internal fun SQLiteDatabase.listItems() = rawQuery("SELECT name,done,id FROM checklist ORDER BY rowid",null).use {
    buildList { while (it.moveToNext()) add(Item(it.getString(0),it.getInt(1)!=0,it.getString(2))) }
}

internal fun SQLiteDatabase.inventory() = rawQuery("""
    SELECT s.id,s.name,s.room,s.level,count(e.id),max(e.at_ms)
    FROM stock s LEFT JOIN events e ON e.stock_id=s.id AND e.action='purchase'
    GROUP BY s.id ORDER BY s.name""",null).use {
    buildList { while (it.moveToNext()) add(Stock(it.getString(0),it.getString(1),it.getString(2),
        it.getString(3),it.getInt(4),it.getLong(5))) }
}

internal fun SQLiteDatabase.putStock(s: Stock) {
    execSQL("INSERT OR REPLACE INTO stock(id,name,room,level) VALUES(?,?,?,?)",
        arrayOf(s.id,s.name,s.room,s.level))
}

private fun SQLiteDatabase.event(s: Stock, action: String, previous: String?, value: String?,
                                 item: String = s.id, trip: String? = null, now: Long = System.currentTimeMillis()) {
    execSQL("""INSERT INTO events(item_id,name,action,source,at_ms,previous,trip_id,stock_id,value)
        VALUES(?,?,?,'manual',?,?,?,?,?)""", arrayOf<Any?>(item,s.name,action,now,previous,trip,s.id,value))
}

/** What buying [item] leaves at home: the home item it already is in another amount, or a new one without the amount. */
private fun List<Stock>.bought(item: Item, learned: Map<String, String>) = of(item.name)?.copy(level="have")
    ?: productName(item.name).let { Stock(item.id,it,roomFor(it,learned),"have") }

/** Home items without their purchase totals, so an erased history does not count as a changed item. */
private fun Iterable<Stock>.rows() = map { it.copy(count = 0, last = 0) }.toSet()

internal fun SQLiteDatabase.confirm(trip: Trip) {
    check(listItems() == trip.before)
    // The screen can be behind the database. Replacing an item it never showed would orphan its purchases.
    check(inventory().rows() == trip.stock.rows())
    val now = System.currentTimeMillis()
    val learned = learned()
    val old = trip.stock.associateBy { it.id }
    for (item in trip.before.filter { it.done }.distinctBy { productKey(it.name) }) {
        val stock = trip.stock.bought(item,learned)
        val prior = old[stock.id]
        // v1.12 allowed confirming while the checked row stayed on the list.
        val confirmed = rawQuery("""SELECT action FROM events WHERE item_id=? AND action IN ('purchase','check')
            ORDER BY id DESC LIMIT 1""", arrayOf(item.id)).use { it.moveToFirst() && it.getString(0)=="purchase" }
        if (confirmed) continue
        putStock(stock)
        event(stock,"purchase",prior?.level,"have",item.id,trip.id,now)
    }
    saveList(trip.before.filterNot(Item::done))
}

private fun SQLiteDatabase.has(sql: String, vararg args: String) = rawQuery(sql, args).use { it.moveToFirst() }

internal fun SQLiteDatabase.revert(trip: Trip) {
    check(listItems() == trip.before.filterNot(Item::done))
    val learned = learned()
    val old = trip.stock.associateBy { it.id }
    // Exactly what confirm left behind. Anything else arrived later and is not this trip's to undo.
    val expected = trip.stock.associateByTo(mutableMapOf(), Stock::id)
    val merges = has("SELECT 1 FROM sqlite_master WHERE type='table' AND name='retired'")
    val bought = trip.before.filter { it.done }.distinctBy { productKey(it.name) }.map { trip.stock.bought(it,learned) }
    for (stock in bought) {
        if (!has("SELECT 1 FROM events WHERE trip_id=? AND stock_id=? AND action='purchase'", trip.id, stock.id)) continue
        expected[stock.id] = stock
        if (stock.id in old) continue
        // Undo deletes this item, so it must not hold restored history or stand in for a restored item.
        check(!has("SELECT 1 FROM events WHERE stock_id=? AND trip_id IS NOT ?", stock.id, trip.id))
        check(!merges || !has("SELECT 1 FROM retired WHERE kind='stock' AND target=?", stock.id))
    }
    check(inventory().rows() == expected.values.rows())
    delete("events","trip_id=?",arrayOf(trip.id))
    for (stock in bought) old[stock.id]?.let { putStock(it) } ?: delete("stock","id=?",arrayOf(stock.id))
    saveList(trip.before)
}

internal fun SQLiteDatabase.correct(old: Stock, new: Stock?) {
    if (new == null) {
        delete("stock","id=?",arrayOf(old.id))
        event(old,"remove",old.level,null)
        return
    }
    require(new.name.isNotBlank() && new.room in rooms && new.level in levels)
    execSQL("UPDATE stock SET name=?,room=?,level=? WHERE id=?", arrayOf(new.name,new.room,new.level,old.id))
    if (old.name != new.name) event(new,"rename",old.name,new.name)
    if (old.room != new.room) event(new,"category",old.room,new.room)
    if (old.level != new.level) event(new,"status",old.level,new.level)
}
