package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Executors

internal fun normalized(name: String) = name.trim().lowercase().replace(Regex("\\s+"), " ")
internal fun purchaseEntityId(tripId: String, itemId: String) =
    UUID.nameUUIDFromBytes("grocery-purchase:$tripId:$itemId".toByteArray(StandardCharsets.UTF_8)).toString()

internal data class Change(val item: Item, val action: String, val source: String, val previous: String? = null)

internal class Memory(private val context: Context) : SQLiteOpenHelper(context, "memory.db", null, 3) {
    companion object {
        val queue = Executors.newSingleThreadExecutor()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE events (
            id INTEGER PRIMARY KEY, item_id TEXT NOT NULL, name TEXT NOT NULL,
            action TEXT NOT NULL, source TEXT NOT NULL, at_ms INTEGER NOT NULL, previous TEXT)""")
        db.execSQL("""CREATE UNIQUE INDEX once_per_item ON events(item_id,action)
            WHERE action IN ('add','undo','delete','accept')""")
        onUpgrade(db,1,3)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.createInventory()
            db.saveList(GroceryData(context).legacyItems())
        }
        if (old < 3) createSyncTables(db)
    }

    private fun createSyncTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE sync_outbox (
            id TEXT PRIMARY KEY, household_id TEXT NOT NULL, user_id TEXT NOT NULL,
            action TEXT NOT NULL, entity_id TEXT NOT NULL, payload TEXT NOT NULL, created_at INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX sync_outbox_order ON sync_outbox(household_id,user_id,created_at,id)")
        db.execSQL("""CREATE TABLE sync_clock (
            household_id TEXT NOT NULL, user_id TEXT NOT NULL, entity_id TEXT NOT NULL, last_at INTEGER NOT NULL,
            PRIMARY KEY(household_id,user_id,entity_id))""")
    }


    override fun onOpen(db: SQLiteDatabase) {
        val prefs = context.getSharedPreferences("grocery", Context.MODE_PRIVATE)
        if (prefs.contains("items")) prefs.edit().remove("items").apply()
    }

    fun suggestions(open: Set<String>, now: Long, started: Long): List<Nudge> {
        val history = mutableMapOf<String, Pattern>()
        readableDatabase.rawQuery("""SELECT COALESCE((SELECT s.name FROM stock s WHERE s.id=e.stock_id),e.name),e.action,e.at_ms
            FROM events e WHERE e.action='purchase'
            UNION ALL SELECT name,action,at_ms FROM events WHERE action IN ('dismiss','undo','accept','shown')
            ORDER BY at_ms""", null).use { rows ->
            while (rows.moveToNext()) {
                val name = rows.getString(0)
                if (name in open) continue
                val pattern = history.getOrPut(name) { Pattern() }
                val time = rows.getLong(2)
                when (rows.getString(1)) {
                    "purchase" -> pattern.dates.add(time)
                    "shown" -> pattern.shown = time
                    "accept" -> pattern.accepted = time
                    else -> pattern.rejected = time
                }
            }
        }
        return history.mapNotNull { (name, pattern) -> if (pattern.shown < started && now - pattern.shown < DAY_MS) null else pattern.predict(name, now) }
            .sortedByDescending { it.score }.take(3)
    }
}

internal data class Nudge(val name: String, val days: Int, val score: Double)
private const val DAY_MS = 86400000L

internal class Pattern {
    val dates = mutableListOf<Long>()
    var shown = 0L
    var accepted = 0L
    var rejected = 0L

    fun predict(name: String, now: Long): Nudge? {
        if (dates.size < 4 || now - rejected < 7 * DAY_MS) return null
        val gaps = dates.takeLast(9).zipWithNext { a,b -> (b-a).toDouble()/DAY_MS }.filter { it >= 1 }.sorted()
        if (gaps.size < 3) return null
        val typical = (gaps[(gaps.size-1)/2] + gaps[gaps.size/2])/2
        val age = (now - dates.last()).toDouble()/DAY_MS
        val early = rejected > accepted && now - rejected < 90 * DAY_MS
        val learned = accepted > rejected && dates.last() >= accepted && accepted > 0
        if (age < typical * (if (early) 1.2 else 1.0) || age > typical * 2.5) return null
        val variation = gaps.map { kotlin.math.abs(it - typical) / typical }.average()
        val score = .77 + .03 * (gaps.size-3) - variation * .65 -
            (age/typical - 1) * .12 + (if (early) -.08 else if (learned) .05 else 0.0)
        return if (score >= .60) Nudge(name, Math.round(typical).toInt(), score) else null
    }
}

internal fun SQLiteDatabase.recordChanges(changes: List<Change>, now: Long, context: Context) {
    val positions = listItems().mapIndexed { index, item -> item.id to index }.toMap()
    for (change in changes) {
        val (item, action, source, previous) = change
        execSQL("INSERT OR IGNORE INTO events(item_id,name,action,source,at_ms,previous) VALUES(?,?,?,?,?,?)",
            arrayOf<Any?>(item.id, normalized(item.name), action, source, now, previous?.let(::normalized)))
        val cloudAction = when (action) {
            "add", "check", "uncheck", "edit" -> "list_upsert"
            "delete", "undo" -> "list_delete"
            else -> null
        } ?: continue
        queueCloudChange(context, cloudAction, item.id, JSONObject()
            .put("name", item.name).put("checked", item.done).put("position", positions[item.id] ?: 0), now)
    }
}

internal fun SQLiteDatabase.queueCloudChange(
    context: Context, action: String, entityId: String, values: JSONObject, at: Long = System.currentTimeMillis()
) {
    val prefs = context.getSharedPreferences("cloud-household", Context.MODE_PRIVATE)
    val household = prefs.getString("householdId", null) ?: return
    val user = prefs.getString("userId", null) ?: return
    val last = rawQuery("SELECT last_at FROM sync_clock WHERE household_id=? AND user_id=? AND entity_id=?",
        arrayOf(household, user, entityId)).use { if (it.moveToFirst()) it.getLong(0) else Long.MIN_VALUE }
    val timestamp = if (last == Long.MIN_VALUE) at else maxOf(at, last + 1)
    val event = UUID.randomUUID().toString()
    val payload = JSONObject(values.toString()).put("entity_id", entityId).put("at_ms", timestamp)
    execSQL("INSERT INTO sync_outbox(id,household_id,user_id,action,entity_id,payload,created_at) VALUES(?,?,?,?,?,?,?)",
        arrayOf(event, household, user, action, entityId, payload.toString(), timestamp))
    execSQL("""INSERT INTO sync_clock(household_id,user_id,entity_id,last_at) VALUES(?,?,?,?)
        ON CONFLICT(household_id,user_id,entity_id) DO UPDATE SET last_at=excluded.last_at""",
        arrayOf(household, user, entityId, timestamp))
}
