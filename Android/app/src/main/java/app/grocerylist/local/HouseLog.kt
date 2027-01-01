package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun operation(kind: String) = JSONObject().put("kind",kind)
    .put("id",UUID.randomUUID().toString()).put("time",System.currentTimeMillis())

internal fun Item.json() = JSONObject().put("name",name).put("id",id).put("done",done)
internal fun Stock.json() = JSONObject().put("name",name).put("id",id).putRoom(room).put("level",level)

/** Versions with only the first four rooms hide items in any other, so they get the nearest one they know. */
private val olderRoom = mapOf("self-care" to "bathroom", "medicine" to "bathroom", "baby" to "bathroom", "pets" to "other", "household" to "other")
internal fun JSONObject.putRoom(room: String): JSONObject = put("room",olderRoom[room] ?: room).put("place",room)
/** The room as [putRoom] wrote it, by this version or another one. */
internal fun JSONObject.room() = listOf(optString("place"),getString("room")).firstOrNull { it in rooms } ?: "other"
/** The room of a stored item. One that an earlier version only guessed is sorted again. */
internal fun JSONObject.roomOf(name: String, learned: Map<String,String> = emptyMap()) =
    if (!has("place") && wasGuessed(name,getString("room"))) roomFor(name,learned) else room()

internal fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
internal fun listOperation(changes: List<Change>) = operation("list").put("rows",JSONArray(changes.map {
    it.item.json().put("action",it.action).put("source",it.source)
        .apply {
            if (it.from != null) put("from",JSONArray(it.from))
            if (it.was != null) put("was",it.was)
        }
}))

internal fun SQLiteDatabase.enqueue(op: JSONObject) {
    execSQL("INSERT OR IGNORE INTO journal(op,payload) VALUES(?,?)", arrayOf(op.getString("id"),op.toString()))
}

internal fun SQLiteDatabase.cursor() = rawQuery("SELECT coalesce(max(seq),0) FROM journal",null).use {
    it.moveToFirst()
    it.getLong(0)
}

/** The most one request carries: 50 changes, as the server allows, and no more than a slow connection can finish in time. */
private const val BATCH = 50
private const val BATCH_LETTERS = 1_000_000

/** Changes that still have to be sent, in order, in requests of a good size. Held ones are left out. */
internal fun SQLiteDatabase.batches(): List<JSONArray> = rawQuery(
    "SELECT payload FROM journal WHERE seq IS NULL AND held=0 ORDER BY rowid",null
).use { rows -> buildList {
    var letters = 0
    while (rows.moveToNext()) {
        val payload = rows.getString(0)
        letters += payload.length
        if (isEmpty() || last().length() == BATCH || letters > BATCH_LETTERS) { add(JSONArray()); letters = payload.length }
        last().put(JSONObject(payload))
    }
} }

internal fun SQLiteDatabase.pending() = batches().firstOrNull() ?: JSONArray()

// Only replay after another phone has committed. Pending local changes follow server order.
internal fun SQLiteDatabase.receive(changes: JSONArray): Boolean {
    var remote = false
    for (row in changes.objects()) {
        val payload = row.getJSONObject("payload")
        val id = payload.getString("id")
        if (rawQuery("SELECT 1 FROM journal WHERE op=?",arrayOf(id)).use { !it.moveToFirst() }) remote = true
        execSQL("INSERT OR REPLACE INTO journal(op,seq,actor,payload,at) VALUES(?,?,?,?,?)",
            arrayOf<Any?>(id,row.getLong("seq"),row.getString("actor"),payload.toString(),row.optLong("at").takeIf { it>0 }))
    }
    if (!remote) return false
    rebuild()
    return true
}

/** When each member last changed this list, by their own phone's clock. */
internal fun SQLiteDatabase.lastChanges(): Map<String,Long> = rawQuery("""SELECT actor,payload FROM journal
    WHERE seq IN (SELECT max(seq) FROM journal WHERE actor IS NOT NULL GROUP BY actor)""",null).use { rows ->
    buildMap { while (rows.moveToNext()) put(rows.getString(0),JSONObject(rows.getString(1)).getLong("time")) }
}

/** Who added each item and when, by item id. Changes this phone hasn't sent yet are left out: they are its own. */
internal fun SQLiteDatabase.authors(): Map<String,Added> =
    rawQuery("SELECT payload,actor,seq FROM journal WHERE actor IS NOT NULL ORDER BY seq",null).use { changes ->
        buildMap {
            while (changes.moveToNext()) {
                val op = JSONObject(changes.getString(0))
                if (op.getString("kind") !in setOf("list","import")) continue
                op.optJSONArray("rows")?.objects()?.forEach {
                    if (it.optString("action","add") == "add") putIfAbsent(it.getString("id"),Added(changes.getString(1),changes.getLong(2)))
                }
            }
        }
    }

internal fun SQLiteDatabase.rebuild() {
    val state = replay()
    saveList(state.list)
    delete("stock",null,null)
    delete("events","action='purchase'",null)
    state.stock.values.forEach { putStock(it) }
    state.sales.values.forEach { sale ->
        execSQL("""INSERT OR IGNORE INTO events(item_id,name,action,source,at_ms,trip_id,stock_id)
            VALUES(?,?,'purchase','household',?,?,?)""",
            arrayOf<Any>(sale.row,sale.name,sale.time,sale.trip,sale.stock))
    }
}

private fun SQLiteDatabase.replay(): HouseholdState {
    val state = HouseholdState()
    rawQuery("SELECT payload,actor FROM journal ORDER BY seq IS NULL,seq,rowid",null).use { rows ->
        while (rows.moveToNext()) {
            val op = JSONObject(rows.getString(0))
            state.apply(op,rows.getString(1))
        }
    }
    return state
}

/** The rooms people chose in this list. A shared list has them in its journal, a personal one in its history. */
internal fun SQLiteDatabase.learned(): Map<String,String> {
    if (rawQuery("SELECT 1 FROM journal LIMIT 1",null).use { it.moveToFirst() }) return replay().learned
    return rawQuery("SELECT name,value FROM events WHERE action='category' ORDER BY at_ms,id",null).use { rows ->
        buildMap { while (rows.moveToNext()) { remove(rows.getString(0)); if (rows.getString(1) in rooms) put(rows.getString(0),rows.getString(1)) } }
    }
}

/** Home items and purchases someone copied in from a personal list. */
internal class Copied(val stock: Set<String>, val sales: Set<String>)

/** Empty for the personal list, which has no journal. Looks for a copy first, because replaying a long journal takes a moment. */
internal fun SQLiteDatabase.copied(): Copied {
    val any = rawQuery("SELECT 1 FROM journal WHERE instr(payload,'\"import\"') OR instr(payload,'\"copied\"') LIMIT 1",null).use { it.moveToFirst() }
    return if (any) replay().run { Copied(copied.toSet(),copiedSales.toSet()) } else Copied(emptySet(),emptySet())
}

internal data class PersonalImportPreview(
    val file:String, val version:String, val payload:String,
    val listItems:Int, val homeItems:Int, val purchases:Int, val overlaps:Int
)

internal fun SQLiteDatabase.importVersion() = rawQuery(
    "SELECT count(*),coalesce(max(seq),0) FROM journal",null
).use { it.moveToFirst(); "${it.getLong(0)}:${it.getLong(1)}" }

internal fun SQLiteDatabase.preview(file:String,data:JSONObject):PersonalImportPreview {
    val state = replay()
    val items = state.list.size
    val stock = state.stock.size
    val purchases = state.sales.size
    state.apply(data,null)
    val added = state.list.size-items
    val stocked = state.stock.size-stock
    val bought = state.sales.size-purchases
    val total = listOf("rows","stock","sales").sumOf { data.getJSONArray(it).length() }
    return PersonalImportPreview(file,importVersion(),data.toString(),added,stocked,bought,total-added-stocked-bought)
}

internal data class Sale(val row:String,val name:String,val time:Long,val trip:String,val stock:String)
/** [after] is null for a message, which is no use at home. */
private data class Bought(val item:Item,val before:Stock?,val after:Stock?,val actor:String?,val copied:Boolean)

internal class HouseholdState {
    val list = mutableListOf<Item>()
    val stock = mutableMapOf<String,Stock>()
    val sales = mutableMapOf<String,Sale>()
    /** Rooms people chose, by item name, the latest last. */
    val learned = mutableMapOf<String,String>()
    /** Home items and purchases (trip:item) copied from a personal list. An item leaves once it is bought or marked here. */
    val copied = mutableSetOf<String>()
    val copiedSales = mutableSetOf<String>()
    private val bought = mutableMapOf<String,List<Bought>>()
    private val seen = mutableSetOf<String>()
    /** Messages. An older app can buy one, and it stays out of home and of what was bought. */
    val said = mutableSetOf<String>()
    /** Where each item belongs: the newest change first, and within it the order it was written. grocery_items sorts the same way. */
    private val places = mutableMapOf<String,Int>()
    private val aliases = mutableMapOf<String,String>()

    private fun readStock(row:JSONObject): Stock {
        val name = normalized(row.getString("name"))
        val key = row.getString("id")
        val match = stock.values.find { it.name == name }
        if (match != null) {
            aliases[key] = match.id
            return match
        }
        return Stock(key,name,row.roomOf(name,learned),row.getString("level")).also { stock[key]=it }
    }

    fun apply(op:JSONObject, actor:String?) {
        val id = op.getString("id")
        val time = op.getLong("time")
        val rows = op.optJSONArray("rows")?.objects().orEmpty()
        when (op.getString("kind")) {
            "list", "import" -> {
                val additions = mutableListOf<Item>()
                for (row in rows) {
                    val key = row.getString("id")
                    val name = normalized(row.getString("name"))
                    val index = list.indexOfFirst { it.id == key }
                    val action = row.optString("action","add")
                    if (action == "add" && row.optBoolean("say") && key !in seen) said.add(key)
                    when (action) {
                        "add" -> if (seen.add(key) && (op.getString("kind") != "import" ||
                            (list+additions).none { normalized(it.name)==name })) additions.add(Item(name,row.optBoolean("done"),key))
                        "delete","undo" -> if (index>=0) list.removeAt(index)
                        "edit" -> if (index>=0) list[index]=list[index].copy(name=name)
                        "check","uncheck" -> if (index>=0) list[index]=list[index].copy(done=row.getBoolean("done"))
                    }
                }
                list.addAll(0,additions)
                additions.asReversed().forEach { places[it.id] = -places.size }
                val import = op.getString("kind") == "import"
                op.optJSONArray("stock")?.objects()?.forEach {
                    val before = stock.size
                    val item = readStock(it)
                    if (stock.size > before && (import || it.optBoolean("copied"))) copied.add(item.id)
                }
                op.optJSONArray("sales")?.objects()?.forEach {
                    val key = it.getString("stock")
                    val item = stock[aliases[key] ?: key] ?: return@forEach
                    val sale = Sale(it.getString("row"),item.name,it.getLong("time"),it.getString("trip"),item.id)
                    if (sales.putIfAbsent(sale.trip + ":" + item.id,sale) == null && (import || it.optBoolean("copied")))
                        copiedSales.add(sale.trip + ":" + item.id)
                }
            }
            "buy" -> {
                val batch = mutableListOf<Bought>()
                for (row in rows) {
                    val index = list.indexOfFirst { it.id == row.getString("id") && it.done }
                    if (index<0) continue
                    val item = list.removeAt(index)
                    if (item.id in said) { batch.add(Bought(item,null,null,actor,false)); continue }
                    val name = productName(item.name)
                    val prior = stock.values.of(item.name)
                    val updated = prior?.copy(level="have") ?: Stock(item.id,name,roomFor(name,learned),"have")
                    stock[updated.id]=updated
                    val first = copied.remove(updated.id)
                    sales.putIfAbsent(id + ":" + updated.id,Sale(item.id,updated.name,time,id,updated.id))
                    batch.add(Bought(item,prior,updated,actor,first))
                }
                bought[id]=batch
            }
            "undo" -> {
                val trip = op.getString("trip")
                val batch = bought[trip] ?: return
                if (actor!=null && batch.any { it.actor != actor }) return
                bought.remove(trip)
                for (change in batch.asReversed()) {
                    // Things added since the purchase stay above it.
                    val place = places[change.item.id] ?: 1
                    val below = list.indexOfFirst { (places[it.id] ?: 1) > place }
                    list.add(if (below<0) list.size else below,change.item)
                    val key = change.after?.id ?: continue
                    sales.remove(trip + ":" + key)
                    if (stock[key] === change.after) {
                        if (change.before == null) stock.remove(key) else stock[key]=change.before
                        if (change.copied) copied.add(key)
                    }
                }
            }
            "stock" -> {
                val key = op.getString("stock")
                val real = aliases[key] ?: key
                val prior = stock[real] ?: return
                val patch = op.optJSONObject("patch")
                if (patch == null) stock.remove(real) else {
                    val name = normalized(patch.optString("name",prior.name))
                    val updated=prior.copy(name=if (stock.values.any { it.name==name }) prior.name else name,
                        room=if (patch.has("room")) patch.room() else prior.room,level=patch.optString("level",prior.level))
                    stock[real]=updated
                    if (patch.has("level")) copied.remove(real)
                    if (patch.has("room")) {
                        learned.remove(updated.name)
                        learned[updated.name]=updated.room
                    }
                }
            }
        }
    }
}

internal fun SQLiteDatabase.exportPersonal(): JSONObject {
    val sales = JSONArray()
    rawQuery("""SELECT item_id,name,at_ms,stock_id,trip_id,id FROM events
        WHERE action='purchase' AND stock_id IN (SELECT id FROM stock)""",null).use {
        while (it.moveToNext()) {
            val trip = it.getString(4) ?: "legacy-" + it.getString(0) + "-" + it.getLong(2)
            sales.put(JSONObject().put("row",it.getString(0)).put("time",it.getLong(2))
                .put("stock",it.getString(3)).put("trip",trip))
        }
    }
    return operation("import").put("rows",JSONArray(listItems().map { it.json() }))
        .put("stock",JSONArray(inventory().map { it.json() })).put("sales",sales)
}
