package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.util.UUID

internal val rooms = listOf("kitchen", "bathroom", "cleaning", "other")
internal val levels = listOf("have", "low", "out")
private val rules = listOf(
    "cleaning" to Regex("""\b(detergent|cleaner|bleach|sponges?|dish soap|laundry|trash bags?|paper towels?|wipes?)\b"""),
    "bathroom" to Regex("""\b(shampoo|conditioner|toothpaste|toothbrush(es)?|soap|toilet paper|deodorant|body wash|floss|razors?)\b"""),
    "kitchen" to Regex("""\b(milk|oats|eggs?|bread|butter|rice|pasta|salt|sugar|flour|fruit|apples?|bananas?|cheese|tea|coffee|beans|biscuits?|yogurt|chicken|oil|juice|tomatoes|onions?|potatoes|garlic|water|cereal|beef|fish|pepper|spinach|carrots?)\b""")
)
internal fun roomFor(name: String) = rules.firstOrNull { it.second.containsMatchIn(name) }?.first ?: "other"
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

private fun SQLiteDatabase.putStock(s: Stock) {
    execSQL("INSERT OR REPLACE INTO stock(id,name,room,level) VALUES(?,?,?,?)",
        arrayOf(s.id,s.name,s.room,s.level))
}

private fun SQLiteDatabase.event(s: Stock, action: String, previous: String?, value: String?,
                                 item: String = s.id, trip: String? = null, now: Long = System.currentTimeMillis()) {
    execSQL("""INSERT INTO events(item_id,name,action,source,at_ms,previous,trip_id,stock_id,value)
        VALUES(?,?,?,'manual',?,?,?,?,?)""", arrayOf<Any?>(item,s.name,action,now,previous,trip,s.id,value))
}

internal fun SQLiteDatabase.confirm(trip: Trip, context: Context) {
    check(listItems() == trip.before)
    val now = System.currentTimeMillis()
    val old = trip.stock.associateBy { it.name }
    for (item in trip.before.filter { it.done }.distinctBy { normalized(it.name) }) {
        val name = normalized(item.name)
        val prior = old[name]
        val stock = prior?.copy(level="have") ?: Stock(UUID.randomUUID().toString(),name,roomFor(name),"have")
        // v1.12 allowed confirming while the checked row stayed on the list.
        val confirmed = rawQuery("""SELECT action FROM events WHERE item_id=? AND action IN ('purchase','check')
            ORDER BY id DESC LIMIT 1""", arrayOf(item.id)).use { it.moveToFirst() && it.getString(0)=="purchase" }
        if (confirmed) continue
        putStock(stock)
        event(stock,"purchase",prior?.level,"have",item.id,trip.id,now)
        queueCloudChange(context, "inventory_upsert", stock.id,
            JSONObject().put("name", stock.name).put("room", stock.room).put("level", stock.level), now)
        queueCloudChange(context, "purchase", purchaseEntityId(trip.id, item.id),
            JSONObject().put("trip_id", trip.id).put("item_id", item.id).put("name", name), now)
    }
    saveList(trip.before.filterNot(Item::done))
    trip.before.filter(Item::done).forEach { item ->
        queueCloudChange(context, "list_delete", item.id,
            JSONObject().put("name", item.name).put("checked", item.done), now)
    }
}

internal fun SQLiteDatabase.revert(trip: Trip, context: Context) {
    check(listItems() == trip.before.filterNot(Item::done))
    delete("events","trip_id=?",arrayOf(trip.id))
    val old = trip.stock.associateBy { it.name }
    for (item in trip.before.filter { it.done }) {
        val name = normalized(item.name)
        val prior = old[name]
        if (prior != null) {
            putStock(prior)
            queueCloudChange(context, "inventory_upsert", prior.id,
                JSONObject().put("name", prior.name).put("room", prior.room).put("level", prior.level))
        } else {
            val current = rawQuery("SELECT id,name,room,level FROM stock WHERE name=?", arrayOf(name)).use { rows ->
                if (rows.moveToFirst()) Stock(rows.getString(0), rows.getString(1), rows.getString(2), rows.getString(3)) else null
            }
            delete("stock","name=?",arrayOf(name))
            current?.let { queueCloudChange(context, "inventory_delete", it.id,
                JSONObject().put("name", it.name).put("room", it.room).put("level", it.level)) }
        }
        queueCloudChange(context, "purchase_delete", purchaseEntityId(trip.id, item.id),
            JSONObject().put("trip_id", trip.id).put("item_id", item.id).put("name", name))
    }
    saveList(trip.before)
    trip.before.forEachIndexed { index, item ->
        queueCloudChange(context, "list_upsert", item.id,
            JSONObject().put("name", item.name).put("checked", item.done).put("position", index))
    }
}

internal fun SQLiteDatabase.correct(old: Stock, new: Stock?, context: Context) {
    if (new == null) {
        delete("stock","id=?",arrayOf(old.id))
        event(old,"remove",old.level,null)
        queueCloudChange(context, "inventory_delete", old.id,
            JSONObject().put("name", old.name).put("room", old.room).put("level", old.level))
        return
    }
    require(new.name.isNotBlank() && new.room in rooms && new.level in levels)
    execSQL("UPDATE stock SET name=?,room=?,level=? WHERE id=?", arrayOf(new.name,new.room,new.level,old.id))
    if (old.name != new.name) event(new,"rename",old.name,new.name)
    if (old.room != new.room) event(new,"category",old.room,new.room)
    if (old.level != new.level) event(new,"status",old.level,new.level)
    queueCloudChange(context, "inventory_upsert", new.id,
        JSONObject().put("name", new.name).put("room", new.room).put("level", new.level))
}
