package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors

internal fun normalized(name: String) = name.trim().lowercase().replace(Regex("\\s+"), " ")

/** Raise when [roomFor] changes enough to sort existing items again. [roomBefore] must then give the guesses of the release before. */
private const val SORTED = 2

/** [from] is the messages an item on the shopping list came from. It is empty for one that was only spoken, and null for everything that isn't on that list. */
internal data class Change(val item: Item, val action: String, val source: String, val previous: String? = null, val from: List<String>? = null, val was: String? = null)

internal class Memory(private val context: Context, private val file:String = activeFile(context)) :
    SQLiteOpenHelper(context, file, null, 5) {
    companion object {
        fun activeFile(context: Context) = context.getSharedPreferences("house",0)
            .getString("file",null) ?: PERSONAL_FILE
        val queue = Executors.newSingleThreadExecutor()
    }

    private var written: SQLiteDatabase? = null
    override fun getWritableDatabase(): SQLiteDatabase = super.getWritableDatabase().also { written = it }

    /** Every change of a shared list's own copy ends here, whoever made it, so this is where its dinner reminders are set again. */
    override fun close() {
        val changed = isSharedFile(file) && planMealOn() && written?.let { db ->
            runCatching { db.isOpen && android.database.DatabaseUtils.longForQuery(db, "SELECT total_changes()", null) > 0 }.getOrDefault(false)
        } == true
        written = null
        super.close()
        if (changed) PlanAlarms.changed(context)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE events (
            id INTEGER PRIMARY KEY, item_id TEXT NOT NULL, name TEXT NOT NULL,
            action TEXT NOT NULL, source TEXT NOT NULL, at_ms INTEGER NOT NULL, previous TEXT)""")
        db.execSQL("""CREATE UNIQUE INDEX once_per_item ON events(item_id,action)
            WHERE action IN ('add','undo','delete','accept')""")
        onUpgrade(db,1,5)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.createInventory()
            if (file == PERSONAL_FILE) db.saveList(GroceryData(context).legacyItems())
        }
        if (old < 3) {
            db.execSQL("CREATE TABLE journal(op TEXT PRIMARY KEY,seq INTEGER UNIQUE,actor TEXT,payload TEXT NOT NULL)")
        }
        // Shared caches are rebuilt from their journal and are never backed up.
        if (old < 4 && !isSharedFile(file)) db.protectHistory()
        if (old < 5) {
            // When the server got a change, and whether it still waits for its undo.
            db.execSQL("ALTER TABLE journal ADD COLUMN at INTEGER")
            db.execSQL("ALTER TABLE journal ADD COLUMN held INTEGER NOT NULL DEFAULT 0")
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        val prefs = context.getSharedPreferences("grocery", Context.MODE_PRIVATE)
        val personal = !isSharedFile(file)
        if (file == PERSONAL_FILE && prefs.contains("items")) prefs.edit().remove("items").apply()
        // Once for each release that sorts differently: after this, every room is either today's guess or someone's choice.
        val key = if (file == PERSONAL_FILE) "sorted" else "sorted:$file"
        val version = prefs.getInt(key, 0)
        if (db.isReadOnly || version >= SORTED) return
        runCatching {
            if (personal) db.sortAgain(version) else {
                db.beginTransaction()
                try { db.rebuild(); db.setTransactionSuccessful() } finally { db.endTransaction() }
            }
        }.onSuccess { prefs.edit().putInt(key, SORTED).apply() }
    }

    /** From what was bought in this list. Purchases copied in from a personal list don't count. */
    fun suggestions(open: Set<String>, now: Long, started: Long, elsewhere: Set<String> = readableDatabase.copied().sales,
                    usual: Usual = Usual.of(context)): List<Nudge> {
        val history = mutableMapOf<String, Pattern>()
        val listed = open.mapTo(HashSet(), ::productKey)
        val home = readableDatabase.inventory().withoutChat().map(Stock::name).filterNot { productKey(it) in listed }.toSet()
        readableDatabase.rawQuery("""SELECT s.name,e.action,e.at_ms,e.trip_id||':'||s.id FROM events e JOIN stock s ON e.stock_id=s.id
            WHERE e.action='purchase'
            UNION ALL SELECT name,action,at_ms,NULL FROM events WHERE action IN ('dismiss','undo','accept','shown')
            ORDER BY at_ms""", null).use { rows ->
            while (rows.moveToNext()) {
                val name = rows.getString(0)
                if (name !in home || rows.getString(3) in elsewhere) continue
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
        val ready = history.filterValues { it.shown >= started || now - it.shown >= DAY_MS }
        val own = ready.mapNotNull { (name, pattern) -> pattern.predict(name, now) }
        return (own + borrowed(history, ready.keys, own, open, now, usual)).sortedByDescending { it.score }.take(3)
    }

    /** For things bought only two or three times: how often other people buy them. One for each listed product at most. */
    private fun borrowed(history: Map<String, Pattern>, ready: Set<String>, own: List<Nudge>, open: Set<String>, now: Long, usual: Usual): List<Nudge> {
        val taken = (own.map(Nudge::name) + open).mapNotNullTo(HashSet(), usual::product)
        return history.keys.groupBy(usual::product).mapNotNull { (product, names) ->
            if (product == null || product in taken) return@mapNotNull null
            // Once one of them has a rhythm of its own, that is the one that speaks.
            if (names.any { history.getValue(it).days().size > 3 }) return@mapNotNull null
            // "whole milk" isn't due when "organic milk" was bought yesterday.
            val latest = names.mapNotNull { history.getValue(it).dates.lastOrNull() }.maxOrNull() ?: return@mapNotNull null
            val name = names.first { history.getValue(it).dates.lastOrNull() == latest }
            if (name in ready) history.getValue(name).borrow(name, now, usual.days(product)) else null
        }
    }
}

internal data class Nudge(val name: String, val days: Int, val score: Double, val ago: Int = days,
    /** From how often other people buy it, so it must not say what this person usually does. */
    val borrowed: Boolean = false)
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
        return if (score >= .60) Nudge(name, Math.round(typical).toInt(), score, Math.round(age).toInt()) else null
    }

    /** The different days it was bought on. */
    fun days() = dates.map { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay() }.distinct().sorted()

    /** A first guess from the [usual] gap of other people, until there are four different days to learn from. Never ahead of a real pattern. */
    fun borrow(name: String, now: Long, usual: Int): Nudge? {
        val days = days()
        if (days.size !in 2..3 || now - rejected < 7 * DAY_MS) return null
        // Someone slower than others keeps their own pace.
        val gap = maxOf(usual.toDouble(), days.zipWithNext { a,b -> b-a }.average())
        val age = (now - dates.last()).toDouble()/DAY_MS
        return if (age < gap * 1.2 || age > gap * 2.5) null
            else Nudge(name, Math.round(gap).toInt(), .59, Math.round(age).toInt(), borrowed = true)
    }
}

internal fun SQLiteDatabase.recordChanges(changes: List<Change>, now: Long) {
    for (change in changes) {
        val (item, action, source, previous) = change
        execSQL("INSERT OR IGNORE INTO events(item_id,name,action,source,at_ms,previous) VALUES(?,?,?,?,?,?)",
            arrayOf<Any?>(item.id, normalized(item.name), action, source, now, previous?.let(::normalized)))
    }
}
