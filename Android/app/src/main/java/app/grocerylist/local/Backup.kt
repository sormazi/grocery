package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// Backup of the personal list, with copies of stores and shared lists alongside. Format and merge rules are described in BACKUP.md.

internal class BackupError(val display: String) : Exception(display)

internal data class Event(
    val uid: String, val id: Long, val item: String, val name: String, val action: String, val source: String,
    val at: Long, val previous: String?, val trip: String?, val stock: String?, val value: String?
)
/** Something deliberately removed here. [into] is set when a home item was merged into another one. */
internal data class Retired(val kind: String, val id: String, val into: String?)
internal data class Snapshot(
    val checklist: List<Item>, val stock: List<Stock>, val events: List<Event>, val retired: List<Retired>
)
internal data class RestoreCounts(
    val list: Int, val home: Int, val history: Int, val purchases: Int,
    val present: Int, val kept: Int, val erased: Int
) { val changes get() = list + home + history }

/** Schema 4, for the lists that are only on this phone: stable event identity plus a record of what was removed, maintained by SQLite itself. */
internal fun SQLiteDatabase.protectHistory() {
    execSQL("ALTER TABLE events ADD COLUMN uid TEXT")
    execSQL("UPDATE events SET uid=lower(hex(randomblob(16)))")
    execSQL("CREATE UNIQUE INDEX event_uid ON events(uid)")
    execSQL("""CREATE TRIGGER event_identity AFTER INSERT ON events WHEN NEW.uid IS NULL
        BEGIN UPDATE events SET uid=lower(hex(randomblob(16))) WHERE id=NEW.id; END""")
    execSQL("CREATE TABLE retired(kind TEXT NOT NULL,id TEXT NOT NULL,target TEXT,PRIMARY KEY(kind,id))")
    execSQL("""CREATE TRIGGER retire_event AFTER DELETE ON events
        BEGIN INSERT OR REPLACE INTO retired(kind,id) VALUES('event',OLD.uid); END""")
    // saveList rewrites every row, so an id only stays retired when it was not written back.
    for (table in listOf("checklist", "stock")) {
        execSQL("""CREATE TRIGGER retire_$table AFTER DELETE ON $table
            BEGIN INSERT OR REPLACE INTO retired(kind,id) VALUES('$table',OLD.id); END""")
        execSQL("""CREATE TRIGGER revive_$table AFTER INSERT ON $table
            BEGIN DELETE FROM retired WHERE kind='$table' AND id=NEW.id; END""")
    }
}

/** Call on Memory.queue. One transaction gives one consistent view. */
internal fun SQLiteDatabase.snapshot(): Snapshot {
    beginTransaction()
    try {
        val stock = rawQuery("SELECT id,name,room,level FROM stock ORDER BY rowid", null).use {
            buildList { while (it.moveToNext()) add(Stock(it.getString(0), it.getString(1), it.getString(2), it.getString(3))) }
        }
        val events = rawQuery("""SELECT uid,id,item_id,name,action,source,at_ms,previous,trip_id,stock_id,value
            FROM events ORDER BY id""", null).use {
            buildList {
                while (it.moveToNext()) add(Event(it.getString(0), it.getLong(1), it.getString(2), it.getString(3),
                    it.getString(4), it.getString(5), it.getLong(6), it.getString(7), it.getString(8), it.getString(9), it.getString(10)))
            }
        }
        val retired = rawQuery("SELECT kind,id,target FROM retired ORDER BY kind,id", null).use {
            buildList { while (it.moveToNext()) add(Retired(it.getString(0), it.getString(1), it.getString(2))) }
        }
        return Snapshot(listItems(), stock, events, retired).also { setTransactionSuccessful() }
    } finally { endTransaction() }
}

private const val KIND = "grocery-personal"
private const val FORMAT = 1
private val retiredKinds = setOf("event", "checklist", "stock")

/** The rows of one list on this phone. */
internal fun Snapshot.json(): JSONObject = JSONObject()
    .put("checklist", JSONArray(checklist.map { it.json() }))
    .put("stock", JSONArray(stock.map { it.json() }))
    .put("events", JSONArray(events.map {
        JSONObject().put("uid", it.uid).put("id", it.id).put("item", it.item).put("name", it.name)
            .put("action", it.action).put("source", it.source).put("at", it.at)
            .put("previous", it.previous).put("trip", it.trip).put("stock", it.stock).put("value", it.value)
    }))
    .put("retired", JSONArray(retired.map { JSONObject().put("kind", it.kind).put("id", it.id).put("into", it.into) }))

/** Older versions ignore [stores], [lists] and the private lists in [own]. */
internal fun Snapshot.encode(created: Long, stores: List<Store>? = null, lists: List<ListCopy>? = null, own: List<PrivateCopy>? = null): ByteArray = json()
    .put("kind", KIND).put("format", FORMAT).put("id", UUID.randomUUID().toString()).put("created", created)
    .put("private", own?.let { rows -> JSONArray(rows.map(PrivateCopy::json)) })
    .put("stores", stores?.let { rows -> JSONArray(rows.map {
        JSONObject().put("id", it.id).put("name", it.name).put("lat", it.lat).put("lon", it.lon)
    }) })
    .put("lists", lists?.let { rows -> JSONArray(rows.map {
        JSONObject().put("id", it.id).put("name", it.name).put("temporary", it.temporary).put("data", JSONObject(it.data))
    }) })
    .toString().toByteArray()

/** Strict: anything unexpected is rejected before the database is touched. */
internal fun decodeSnapshot(content: ByteArray): Pair<Snapshot, Long> {
    try {
        val root = JSONObject(String(content))
        if (root.getString("kind") != KIND) throw BackupError("this is not a personal wingding backup")
        if (root.getInt("format") > FORMAT) throw BackupError("this backup needs a newer version of wingding")
        require(root.getInt("format") == FORMAT)
        return snapshotOf(root) to root.getLong("created")
    } catch (e: BackupError) {
        throw e
    } catch (_: Exception) {
        throw BackupError(DAMAGED)
    }
}

internal fun <T> damaged(read: () -> T): T = try { read() } catch (_: Exception) { throw BackupError(DAMAGED) }

internal fun snapshotOf(root: JSONObject): Snapshot {
    fun JSONObject.text(key: String) = getString(key).also { require(it.isNotEmpty()) }
    fun JSONObject.maybe(key: String) = if (isNull(key)) null else getString(key)
    val checklist = root.getJSONArray("checklist").objects().map { Item(it.text("name"), it.getBoolean("done"), it.text("id")) }
    val events = root.getJSONArray("events").objects().map {
        Event(it.text("uid"), it.getLong("id"), it.text("item"), it.getString("name"), it.text("action"), it.getString("source"),
            it.getLong("at"), it.maybe("previous"), it.maybe("trip"), it.maybe("stock"), it.maybe("value"))
    }
    val chosen = events.filter { it.action == "category" }.map(Event::stock).toSet()
    val stock = root.getJSONArray("stock").objects().map {
        it.text("room")
        val name = it.text("name")
        Stock(it.text("id"), name, if (it.text("id") in chosen) it.room() else it.roomOf(name), it.text("level"))
    }
    val retired = root.getJSONArray("retired").objects().map { Retired(it.text("kind"), it.text("id"), it.maybe("into")) }
    fun <T, K> distinct(rows: List<T>, key: (T) -> K) = require(rows.distinctBy(key).size == rows.size)
    distinct(checklist, Item::id)
    distinct(stock, Stock::id)
    distinct(stock, Stock::name)
    distinct(events, Event::uid)
    distinct(retired) { it.kind to it.id }
    require(events.zipWithNext().all { (a, b) -> a.id < b.id } && events.all { it.id in 1 until (1L shl 53) && it.at >= 0 })
    require(retired.all { it.kind in retiredKinds })
    return Snapshot(checklist, stock, events, retired)
}

internal fun decodeStores(content: ByteArray): List<Store> = try {
    JSONObject(String(content)).optJSONArray("stores")?.objects().orEmpty().map {
        Store(it.getString("name"), it.getDouble("lat"), it.getDouble("lon"), it.getString("id")).also { store ->
            require(store.id.isNotEmpty() && store.lat in -90.0..90.0 && store.lon in -180.0..180.0)
        }
    }
} catch (_: Exception) { throw BackupError(DAMAGED) }

/** Replays each list, so one that would fail later is rejected here. */
internal fun decodeLists(content: ByteArray): List<ListCopy> = try {
    JSONObject(String(content)).optJSONArray("lists")?.objects().orEmpty().map {
        val data = it.getJSONObject("data")
        HouseholdState().apply(JSONObject(data.toString()).put("id", "check").put("kind", "list").put("time", 0), null)
        ListCopy(it.getString("id"), it.getString("name"), it.getBoolean("temporary"), data.toString()).also { copy ->
            require(copy.id.isNotEmpty() && copy.name.isNotBlank())
        }
    }.also { rows -> require(rows.distinctBy(ListCopy::id).size == rows.size) }
} catch (_: Exception) { throw BackupError(DAMAGED) }

private const val DAMAGED = "backup file is damaged"

/** PBKDF2-HMAC-SHA256 and AES-256-GCM from the platform. The whole header is authenticated. */
internal object Archive {
    const val FILE_LIMIT = 8 shl 20
    private const val CONTENT_LIMIT = 32 shl 20
    private const val ROUNDS = 600_000
    private const val HEADER = 41
    private val magic = "GROCERYB".toByteArray()
    /** An online copy without a phrase: this and gzip, nothing secret. Never written to a file. */
    private val open = "GROCERYU".toByteArray()
    private val random = SecureRandom()

    const val MIN_PHRASE = 12
    fun clean(phrase: String): String = Normalizer.normalize(phrase, Normalizer.Form.NFKC).trim()
    /** 24 characters, about 119 bits, without look-alikes. */
    fun suggestPhrase(): String {
        val letters = "abcdefghjkmnpqrstuvwxyz23456789"
        return List(6) { String(CharArray(4) { letters[random.nextInt(letters.length)] }) }.joinToString("-")
    }

    private fun cipher(mode: Int, phrase: String, header: ByteArray): Cipher {
        val rounds = ByteBuffer.wrap(header, 9, 4).int
        val spec = PBEKeySpec(clean(phrase).toCharArray(), header.copyOfRange(13, 29), rounds, 256)
        try {
            val key = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, key, GCMParameterSpec(128, header, 29, 12))
                updateAAD(header)
            }
        } finally { spec.clearPassword() }
    }

    fun seal(content: ByteArray, phrase: String): ByteArray {
        require(clean(phrase).length >= MIN_PHRASE)
        val packed = zip(content)
        if (content.size > CONTENT_LIMIT || packed.size > FILE_LIMIT - 64) throw BackupError("too much history to back up")
        val header = ByteBuffer.allocate(HEADER).put(magic).put(1).putInt(ROUNDS)
            .put(ByteArray(28).also(random::nextBytes)).array()
        return header + cipher(Cipher.ENCRYPT_MODE, phrase, header).doFinal(packed)
    }

    private fun zip(content: ByteArray) =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(content) } }.toByteArray()

    fun pack(content: ByteArray): ByteArray = open + zip(content)
    fun packed(copy: ByteArray) = copy.size > open.size && copy.copyOf(open.size).contentEquals(open)
    fun unpack(copy: ByteArray): ByteArray = unzip(copy.copyOfRange(open.size, copy.size))

    fun check(file: ByteArray) {
        if (file.size > FILE_LIMIT) throw BackupError("file is too large to be a wingding backup")
        if (file.size < HEADER + 16 || !file.copyOf(magic.size).contentEquals(magic)) throw BackupError("this is not a wingding backup")
        if (file[8] > 1) throw BackupError("this backup needs a newer version of wingding")
        if (file[8] != 1.toByte() || ByteBuffer.wrap(file, 9, 4).int !in ROUNDS..5_000_000) throw BackupError(DAMAGED)
    }

    fun open(file: ByteArray, phrase: String): ByteArray {
        check(file)
        val packed = try {
            cipher(Cipher.DECRYPT_MODE, phrase, file.copyOf(HEADER)).doFinal(file, HEADER, file.size - HEADER)
        } catch (_: GeneralSecurityException) {
            throw BackupError("wrong recovery phrase or damaged file")
        }
        return unzip(packed)
    }

    private fun unzip(packed: ByteArray): ByteArray =
        try { GZIPInputStream(ByteArrayInputStream(packed)).use { it.readAtMost(CONTENT_LIMIT) } }
            catch (_: java.io.IOException) { null } ?: throw BackupError(DAMAGED)
}

/** Null when the stream holds more than [limit] bytes. */
internal fun InputStream.readAtMost(limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(65536)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > limit) return null
        out.write(buffer, 0, n)
    }
}

/** Dry run inside a rolled-back transaction, so the preview is exactly what confirming would do. */
internal fun SQLiteDatabase.previewRestore(archive: Snapshot): Pair<Snapshot, RestoreCounts> {
    beginTransaction()
    try {
        val base = snapshot()
        return base to merge(base, archive)
    } finally { endTransaction() }
}

/** Applies everything or nothing, and only to the state that was previewed. */
internal fun SQLiteDatabase.restore(archive: Snapshot, previewed: Snapshot): RestoreCounts {
    beginTransaction()
    try {
        val base = snapshot()
        if (base != previewed) throw BackupError("your list changed. try again.")
        val counts = merge(base, archive)
        val after = snapshot()
        check(after.checklist.take(base.checklist.size) == base.checklist &&
            after.stock.containsAll(base.stock) && after.events.containsAllInOrder(base.events) &&
            after.checklist.size == base.checklist.size + counts.list &&
            after.stock.size == base.stock.size + counts.home &&
            after.events.size == base.events.size + counts.history)
        setTransactionSuccessful()
        return counts
    } finally { endTransaction() }
}

private fun List<Event>.containsAllInOrder(rows: List<Event>) =
    if (rows.isEmpty()) true else rows.map(Event::uid).toSet().let { ids -> filter { it.uid in ids } } == rows

private fun SQLiteStatement.insert(vararg values: Any?): Boolean {
    clearBindings()
    values.forEachIndexed { index, value ->
        when (value) {
            null -> bindNull(index + 1)
            is Long -> bindLong(index + 1, value)
            else -> bindString(index + 1, value as String)
        }
    }
    return executeInsert() != -1L
}

// Only ever adds rows. Whatever this phone holds, changed or removed wins over the archive.
private fun SQLiteDatabase.merge(base: Snapshot, archive: Snapshot): RestoreCounts {
    var list = 0; var home = 0; var history = 0; var purchases = 0
    var present = 0; var kept = 0; var erased = 0
    val retired = base.retired.associateTo(mutableMapOf()) { (it.kind to it.id) to it.into }
    val retire = compileStatement("INSERT OR IGNORE INTO retired(kind,id,target) VALUES(?,?,?)")
    fun addRetired(row: Retired) {
        retire.insert(row.kind, row.id, row.into)
        retired[row.kind to row.id] = row.into
    }

    val stock = base.stock.associateByTo(mutableMapOf(), Stock::id)
    val names = base.stock.associateByTo(mutableMapOf(), Stock::name)
    for (row in archive.stock) {
        val same = stock[row.id]
        val named = names[row.name]
        when {
            same != null -> if (same == row) present++ else kept++
            "stock" to row.id in retired -> if (retired["stock" to row.id] == null) erased++ else present++
            named != null -> {
                addRetired(Retired("stock", row.id, named.id))
                if (named.copy(id = row.id) == row) present++ else kept++
            }
            else -> {
                putStock(row)
                stock[row.id] = row
                names[row.name] = row
                home++
            }
        }
    }
    // A merged home item keeps collecting history under the surviving id.
    fun resolve(id: String): String {
        var current = id
        repeat(16) {
            if (current in stock) return current
            current = retired["stock" to current] ?: return current
        }
        return id
    }

    val known = base.events.mapTo(mutableSetOf(), Event::uid)
    // Original row ids survive on a fresh install. Elsewhere uid is the identity and archive order is kept.
    var next = base.events.lastOrNull()?.id
    val insert = compileStatement("""INSERT OR IGNORE INTO
        events(uid,id,item_id,name,action,source,at_ms,previous,trip_id,stock_id,value) VALUES(?,?,?,?,?,?,?,?,?,?,?)""")
    for (row in archive.events) {
        if (row.uid in known) { present++; continue }
        if ("event" to row.uid in retired) { erased++; continue }
        val id = next?.plus(1) ?: row.id
        fun add(stockId: String?) = insert.insert(row.uid, id, row.item, row.name, row.action, row.source, row.at,
            row.previous, row.trip, stockId, row.value)
        val target = row.stock?.let(::resolve)
        // Two archived items can meet in one local item. Keep the original link rather than lose the purchase.
        if (add(target) || (target != row.stock && add(row.stock))) {
            if (next != null) next = id
            history++
            if (row.action == "purchase") purchases++
        } else present++
    }

    val rows = base.checklist.associateByTo(mutableMapOf(), Item::id)
    val append = compileStatement("INSERT INTO checklist(id,name,done) VALUES(?,?,?)")
    for (row in archive.checklist) {
        val same = rows[row.id]
        when {
            same != null -> if (same == row) present++ else kept++
            "checklist" to row.id in retired -> erased++
            else -> {
                append.insert(row.id, row.name, if (row.done) 1L else 0L)
                rows[row.id] = row
                list++
            }
        }
    }

    val events = known + archive.events.map(Event::uid)
    for (row in archive.retired) {
        val live = when (row.kind) {
            "event" -> row.id in events
            "stock" -> row.id in stock
            else -> row.id in rows
        }
        if (!live && row.kind to row.id !in retired) addRetired(row)
    }
    return RestoreCounts(list, home, history, purchases, present, kept, erased)
}
