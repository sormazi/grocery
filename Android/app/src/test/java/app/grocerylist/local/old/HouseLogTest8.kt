package app.grocerylist.local.old

// The replay part of HouseLog.kt from the last public release, v1.17-test8
// (commit bd74fd61bf57b22725ef2327b9f481685bc4576c). Do not update it to match today's app.
// It imports the same Item, Stock, normalized, rooms, roomFor and wasGuessed, which did not change
// their behavior for these journals.

import app.grocerylist.local.Item
import app.grocerylist.local.Stock
import app.grocerylist.local.normalized
import app.grocerylist.local.objects
import app.grocerylist.local.roomFor
import app.grocerylist.local.rooms
import app.grocerylist.local.wasGuessed
import org.json.JSONObject

private val olderRoom = mapOf("self-care" to "bathroom", "medicine" to "bathroom", "baby" to "bathroom", "pets" to "other", "household" to "other")
private fun JSONObject.room() = listOf(optString("place"),getString("room")).firstOrNull { it in rooms } ?: "other"
private fun JSONObject.roomOf(name: String, learned: Map<String,String> = emptyMap()) =
    if (!has("place") && wasGuessed(name,getString("room"))) roomFor(name,learned) else room()

internal data class Sale(val row:String,val name:String,val time:Long,val trip:String,val stock:String)
private data class Bought(val item:Item,val before:Stock?,val after:Stock,val position:Int,val actor:String?,val copied:Boolean)

internal class HouseholdState {
    val list = mutableListOf<Item>()
    val stock = mutableMapOf<String,Stock>()
    val sales = mutableMapOf<String,Sale>()
    val learned = mutableMapOf<String,String>()
    val copied = mutableSetOf<String>()
    val copiedSales = mutableSetOf<String>()
    private val bought = mutableMapOf<String,List<Bought>>()
    private val seen = mutableSetOf<String>()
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
                    when (row.optString("action","add")) {
                        "add" -> if (seen.add(key) && (op.getString("kind") != "import" ||
                            (list+additions).none { normalized(it.name)==name })) additions.add(Item(name,row.optBoolean("done"),key))
                        "delete","undo" -> if (index>=0) list.removeAt(index)
                        "edit" -> if (index>=0) list[index]=list[index].copy(name=name)
                        "check","uncheck" -> if (index>=0) list[index]=list[index].copy(done=row.getBoolean("done"))
                    }
                }
                list.addAll(0,additions)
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
                    val name = normalized(item.name)
                    val prior = stock.values.find { it.name == name }
                    val updated = prior?.copy(level="have") ?: Stock(item.id,name,roomFor(name,learned),"have")
                    stock[updated.id]=updated
                    val first = copied.remove(updated.id)
                    sales.putIfAbsent(id + ":" + updated.id,Sale(item.id,name,time,id,updated.id))
                    batch.add(Bought(item,prior,updated,index,actor,first))
                }
                bought[id]=batch
            }
            "undo" -> {
                val trip = op.getString("trip")
                val batch = bought[trip] ?: return
                if (actor!=null && batch.any { it.actor != actor }) return
                bought.remove(trip)
                for (change in batch.asReversed()) {
                    list.add(minOf(change.position,list.size),change.item)
                    val key = change.after.id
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
