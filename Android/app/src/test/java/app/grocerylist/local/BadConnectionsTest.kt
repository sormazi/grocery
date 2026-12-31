package app.grocerylist.local

import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.Random
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Bad connections on one shared list. The server mirrors `grocery_v2`, and the phone uses the real journal code. */
@RunWith(RobolectricTestRunner::class)
class BadConnectionsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val files = mutableListOf<String>()
    private var fileNumber = 0

    private fun file(label: String): String = "bad-$label-${fileNumber++}.db".also(files::add)

    @After fun clean() {
        files.forEach(context::deleteDatabase)
        val prefs = context.getSharedPreferences("grocery", 0).edit()
        files.forEach { prefs.remove("sorted:$it") }
        prefs.commit()
    }

    @Test fun everyBadConnectionAndRestartEndsWithTheSameList() {
        val server = PretendServer(Random(7))
        val created = Collections.synchronizedSet(mutableSetOf<String>())
        val house = "list-faults"
        val phones = Array(3) { i ->
            PretendPhone("phone-${i + 1}", file("faults-${i + 1}"), context, server, house, created)
        }
        val pool = Executors.newFixedThreadPool(3)
        try {
            // Three phones write together. One answer is slow, another request is dropped, another answer is lost.
            val gate = CountDownLatch(1)
            val starts = phones.mapIndexed { i, phone ->
                pool.submit {
                    gate.await()
                    phone.write(listOf(Change(Item("item-${i + 1}"), "add", "typed")))
                    phone.fault = when (i) {
                        0 -> Fault.SLOW
                        1 -> Fault.DROP_REQUEST
                        else -> Fault.DROP_ANSWER
                    }
                    try {
                        phone.sync()
                    } catch (_: IOException) {
                        // The request or its answer was lost.
                    }
                }
            }
            gate.countDown()
            starts.forEach { it.get() }
            // The dropped and lost requests still have their changes waiting locally.
            assertEquals(1, phones[1].pendingCount())
            assertEquals(1, phones[2].pendingCount())

            // A repeated change is accepted once, and a live connection can drop before reconnecting.
            phones[1].write(listOf(Change(Item("item-4"), "add", "typed")))
            phones[1].fault = Fault.REPEAT
            phones[1].sync()
            phones[2].write(listOf(Change(Item("item-5"), "add", "typed")))
            phones[2].fault = Fault.DROP_LIVE
            phones[2].sync()
            server.dropLive(phones[0].id)
            phones[0].needsWork(server, house)

            // Kill a phone after the server commits, and another before the request reaches the server.
            val old = phones[1]
            old.write(listOf(Change(Item("item-6"), "add", "typed")))
            old.fault = Fault.DROP_ANSWER
            old.killOnSend = true
            assertThrows(Killed::class.java) { old.sync() }
            phones[1] = PretendPhone(old.name, old.file, context, server, house, created)

            val beforeServer = phones[2]
            beforeServer.write(listOf(Change(Item("item-7"), "add", "typed")))
            beforeServer.fault = Fault.DROP_REQUEST
            beforeServer.killOnSend = true
            assertThrows(Killed::class.java) { beforeServer.sync() }
            phones[2] = PretendPhone(beforeServer.name, beforeServer.file, context, server, house, created)

            // A real change after the restart, while the other phones are offline, then everyone comes back.
            phones[0].online = false
            phones[0].write(listOf(Change(Item("item-8"), "add", "typed")))
            phones[1].online = false
            settle(phones, server, house, created)
            phones.forEach { it.online = true }
            settle(phones, server, house, created)
            verify(403L, phones, server, house, created)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun pretendServerMatchesEveryJournalInJournalsJson() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "supabase/tests/journals.json") }.first(File::exists)
        val journals = JSONArray(file.readText()).objects()
        assertTrue("journals.json has the shared cases", journals.size >= 14)
        val server = PretendServer(Random(1))
        journals.forEachIndexed { index, journal ->
            val house = "journal-${index + 1}"
            journal.getJSONArray("ops").objects().forEach { op ->
                server.rpc(op.getString("actor"), house, 0, JSONArray().put(op.getJSONObject("payload")), Fault.NORMAL)
            }
            val expected = journal.getJSONArray("items").objects().map {
                Item(it.getString("name"), it.getBoolean("done"), it.getString("id"))
            }
            val about = journal.optString("about").takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
            assertEquals("journal ${index + 1} of ${journals.size}$about", expected, server.groceryItems(house))
        }
    }

    @Test fun closedAppSendsWaitingChangesThroughOutbox() {
        val server = PretendServer(Random(11))
        val created = Collections.synchronizedSet(mutableSetOf<String>())
        val house = "list-outbox"
        val phoneName = "outbox-phone"
        val phoneId = UUID.nameUUIDFromBytes(phoneName.toByteArray()).toString()
        val dbFile = "shared-$phoneId-$house.db"
        val phone = PretendPhone(phoneName, dbFile, context, server, house, created).also { files += dbFile }
        val prefs = context.getSharedPreferences("house", 0)
        val jobs = context.getSystemService(JobScheduler::class.java)
        val realSend = Outbox.send
        try {
            phone.write(listOf(Change(Item("item-1"), "add", "typed")))
            phone.write(listOf(Change(Item("item-2"), "add", "typed")))
            val sent = created.toList()
            prefs.edit().putString("uid", phoneId).commit()
            var failing = true
            Outbox.send = { _: Context ->
                { list: String, after: Long, ops: JSONArray ->
                    if (failing) throw IOException("offline")
                    server.rpc(phoneId, list, after, ops, Fault.NORMAL)
                }
            }
            Outbox.schedule(context)
            Memory.queue.submit {}.get()
            assertNotNull("a closed app with waiting changes plans the send job", jobs.getPendingJob(Outbox.JOB))
            fun runJob() {
                Robolectric.buildService(SendJob::class.java).create().get()
                    .onStartJob(ReflectionHelpers.callConstructor(JobParameters::class.java))
                Household.network.submit {}.get()
                Memory.queue.submit {}.get()
            }
            // Offline: the background send fails and nothing is lost.
            runJob()
            assertTrue(server.journalOpIds(house).isEmpty())
            assertEquals(2, phone.pendingCount())
            // Online later: the job is planned again and sends both changes once.
            failing = false
            Outbox.schedule(context)
            Memory.queue.submit {}.get()
            runJob()
            assertEquals(sent.sorted(), server.journalOpIds(house).sorted())
            assertEquals("still waiting until the list opens", 2, phone.pendingCount())
            phone.sync()
            assertEquals(0, phone.pendingCount())
            assertEquals(server.groceryItems(house), phone.items())
        } finally {
            Outbox.send = realSend
            jobs.cancel(Outbox.JOB)
            prefs.edit().remove("uid").commit()
        }
    }

    @Test fun fixedSeedRandomRunsSurviveBadConnectionsAndSeveralPhones() {
        val pool = Executors.newFixedThreadPool(3)
        try {
            val seeds = System.getenv("G307_SEEDS")?.split(",")?.mapNotNull { it.trim().toLongOrNull() }?.takeIf { it.isNotEmpty() }
                ?: listOf(30701L, 30702L, 30703L, 30704L, 30705L, 30706L, 30707L, 30708L,
                    30709L, 30710L, 30711L, 30712L, 30713L, 30714L, 30715L, 30716L,
                    30717L, 30718L, 30719L, 30720L, 30721L, 30722L, 30723L, 30724L)
            for (seed in seeds) {
                try {
                    randomRun(seed, pool)
                } catch (e: Throwable) {
                    throw AssertionError("seed=$seed failed: ${e.message}", e)
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun randomRun(seed: Long, pool: ExecutorService) {
        val random = Random(seed)
        // The server's slow answers must not change what the phones choose next.
        val server = PretendServer(Random(seed * 31 + 17))
        val created = Collections.synchronizedSet(mutableSetOf<String>())
        val house = "list-$seed"
        val phones = Array(3) { i ->
            PretendPhone("phone-${i + 1}-$seed", file("seed-$seed-${i + 1}"), context, server, house, created)
        }
        try {
            var item = 1
            val steps = 10 + random.nextInt(6)
            repeat(steps) { step ->
                if (random.nextInt(4) == 0) {
                    val phone = phones[random.nextInt(3)]
                    phone.online = !phone.online
                }
                val writers = if (random.nextInt(4) == 0) (0..2).toList() else {
                    (0..2).filter { random.nextBoolean() }.ifEmpty { listOf(random.nextInt(3)) }
                }
                val plans = writers.map { index ->
                    val phone = phones[index]
                    val op = planAction(random, phone) { "item-${item++}" }
                    val fault = when (random.nextInt(100)) {
                        in 0..54 -> Fault.NORMAL
                        in 55..64 -> Fault.SLOW
                        in 65..73 -> Fault.DROP_REQUEST
                        in 74..82 -> Fault.DROP_ANSWER
                        in 83..91 -> Fault.REPEAT
                        else -> Fault.DROP_LIVE
                    }
                    val kill = phone.online && random.nextInt(18) == 0
                    Triple(index, op, Triple(fault, kill, phone.online))
                }
                val gate = CountDownLatch(1)
                val jobs = plans.map { (index, op, settings) ->
                    pool.submit {
                        gate.await()
                        val phone = phones[index]
                        phone.writeOp(op)
                        phone.fault = settings.first
                        phone.killOnSend = settings.second
                        try {
                            phone.sync()
                        } catch (_: IOException) {
                            // Offline or dropped. The pending row stays on this phone.
                        } catch (_: Killed) {
                            phones[index] = PretendPhone(phone.name, phone.file, context, server, house, created)
                        } catch (e: Throwable) {
                            throw e
                        }
                    }
                }
                gate.countDown()
                jobs.forEach {
                    try {
                        it.get()
                    } catch (e: ExecutionException) {
                        throw e.cause ?: e
                    }
                }
            }
            phones.forEach {
                it.online = true
                it.fault = Fault.NORMAL
                it.killOnSend = false
            }
            settle(phones, server, house, created)
            verify(seed, phones, server, house, created)
        } catch (e: Throwable) {
            throw AssertionError("${e.message}\nserver journal:\n${server.journal(house)}", e)
        }
    }

    private fun planAction(random: Random, phone: PretendPhone, nextName: () -> String): JSONObject {
        val items = phone.items()
        val done = items.filter(Item::done)
        val roll = random.nextInt(100)
        val lastBuy = phone.lastBuy
        if (lastBuy != null && roll in 89..95) return operation("undo").put("trip", lastBuy)
        if (done.isNotEmpty() && roll in 82..88) {
            return operation("buy").put("rows", JSONArray(done.map(Item::json)))
        }
        if (items.isEmpty() || roll < 32) return listOperation(listOf(Change(Item(nextName()), "add", "typed")))
        val item = items[random.nextInt(items.size)]
        return listOperation(listOf(when {
            roll < 52 -> Change(item.copy(done = !item.done), if (item.done) "uncheck" else "check", "manual")
            roll < 65 -> Change(item.copy(name = nextName()), "edit", "manual", item.name)
            roll < 77 -> Change(item, "delete", "manual")
            roll < 82 -> Change(item, "undo", "manual")
            roll < 91 -> Change(item, "claim", "manual")
            else -> Change(item, "unclaim", "manual")
        }))
    }

    private fun settle(phones: Array<PretendPhone>, server: PretendServer, house: String, created: MutableSet<String>) {
        var rounds = 0
        while (true) {
            var worked = false
            val revision = server.revision(house)
            for (i in phones.indices) {
                val phone = phones[i]
                if (!phone.alive || !phone.online) continue
                phone.fault = Fault.NORMAL
                phone.killOnSend = false
                if (phone.needsWork(revision)) {
                    try {
                        phone.sync()
                    } catch (_: Killed) {
                        phones[i] = PretendPhone(phone.name, phone.file, context, server, house, created)
                    }
                    worked = true
                }
            }
            if (!worked) break
            check(++rounds <= 500) { "phones did not settle" }
        }
    }

    private fun verify(seed: Long, phones: Array<PretendPhone>, server: PretendServer, house: String, created: Set<String>) {
        val expected = server.groceryItems(house)
        val serverIds = server.journalOpIds(house)
        assertEquals("seed=$seed server lost or repeated a change", created.sorted(), serverIds.sorted())
        assertEquals("seed=$seed duplicate change on server", created.size, serverIds.size)
        val revision = server.revision(house)
        for (phone in phones) {
            assertEquals("seed=$seed ${phone.name} still has pending changes", 0, phone.pendingCount())
            assertEquals("seed=$seed ${phone.name} cursor", revision, phone.cursor())
            assertEquals("seed=$seed ${phone.name} journal", created.sorted(), phone.journalOpIds().sorted())
            assertEquals("seed=$seed ${phone.name} list differs from grocery_items", expected, phone.items())
        }
    }
}

private enum class Fault { NORMAL, SLOW, DROP_REQUEST, DROP_ANSWER, REPEAT, DROP_LIVE }

private class Killed : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

/** One journal per list, with the append and replay rules of `grocery_v2` and `grocery_items`. */
private class PretendServer(private val random: Random) {
    class Live(val phone: String) {
        @Volatile var dropped = false
        @Volatile var changed = false
        fun drop() { dropped = true }
        fun notifyChange() { if (!dropped) changed = true }
    }

    private data class Entry(val seq: Long, val actor: String, val op: JSONObject)

    private val lock = Any()
    private val journals = linkedMapOf<String, MutableList<Entry>>()
    private val connections = mutableMapOf<String, Live>()

    fun revision(house: String): Long = synchronized(lock) { journals[house]?.size?.toLong() ?: 0L }

    fun journalOpIds(house: String): List<String> = synchronized(lock) {
        journals[house].orEmpty().map { it.op.getString("id") }
    }

    fun journal(house: String): String = synchronized(lock) {
        JSONArray(journals[house].orEmpty().map { entry ->
            JSONObject().put("seq", entry.seq).put("actor", entry.actor).put("payload", entry.op)
        }).toString()
    }

    fun connect(phone: String): Live = synchronized(lock) {
        Live(phone).also { connections[phone] = it }
    }

    fun dropLive(phone: String) = synchronized(lock) {
        connections[phone]?.drop()
    }

    fun rpc(phone: String, house: String, after: Long, ops: JSONArray, fault: Fault): JSONObject {
        if (fault == Fault.DROP_REQUEST) throw IOException("request dropped")
        val response = synchronized(lock) {
            if (fault == Fault.REPEAT) {
                process(phone, house, after, ops)
                process(phone, house, after, ops)
            } else {
                process(phone, house, after, ops)
            }
        }
        if (fault == Fault.DROP_ANSWER) throw IOException("answer dropped")
        if (fault == Fault.SLOW) Thread.sleep(2L + random.nextInt(8))
        return response
    }

    private fun process(phone: String, house: String, after: Long, ops: JSONArray): JSONObject {
        val log = journals.getOrPut(house) { mutableListOf() }
        require(after >= 0 && after <= log.size) { "bad batch: after_seq=$after revision=${log.size}" }
        require(ops.length() <= 50) { "bad batch: too many ops" }
        var added = false
        for (i in 0 until ops.length()) {
            val op = ops.getJSONObject(i)
            val kind = op.optString("kind")
            require(kind in setOf("list", "buy", "undo", "stock", "import", "feedback")) { "bad change: $kind" }
            val id = op.getString("id")
            if (log.none { it.op.getString("id") == id }) {
                log += Entry(log.size.toLong() + 1, phone, JSONObject(op.toString()))
                added = true
            }
        }
        if (added) connections.values.forEach(Live::notifyChange)
        val changes = JSONArray()
        for (entry in log) {
            if (entry.seq > after && entry.seq <= after + 100) {
                changes.put(JSONObject().put("seq", entry.seq).put("actor", entry.actor).put("payload", entry.op))
            }
        }
        return JSONObject().put("house", house).put("revision", log.size.toLong()).put("changes", changes)
    }

    /** Mirrors the order and actions of `public.grocery_items` in `supabase/guest/schema.sql`. */
    fun groceryItems(house: String): List<Item> = synchronized(lock) {
        val log = journals[house].orEmpty()
        data class Row(val name: String, val done: Boolean, val seq: Long, val n: Int)
        val firsts = mutableMapOf<String, String>()
        for (entry in log) {
            if (entry.op.optString("kind") !in setOf("list", "import")) continue
            val rows = entry.op.optJSONArray("rows") ?: continue
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.optString("action", "add") != "add") continue
                firsts.putIfAbsent(row.getString("id"), "${entry.seq}:${i + 1}")
            }
        }
        val undone = mutableSetOf<String>()
        for (entry in log) {
            if (entry.op.optString("kind") == "undo" && entry.op.has("trip")) undone += entry.op.getString("trip")
        }
        val live = linkedMapOf<String, Row>()
        val trips = mutableMapOf<String, Pair<String, Map<String, Row>>>()
        for (entry in log) {
            val op = entry.op
            val kind = op.optString("kind")
            if (kind !in setOf("list", "import", "buy", "undo")) continue
            if (kind == "undo") {
                if (!op.has("trip")) continue
                val trip = op.getString("trip")
                val batch = trips[trip]
                if (batch != null && batch.first == entry.actor) {
                    live.putAll(batch.second)
                    trips.remove(trip)
                }
                continue
            }
            val batch = linkedMapOf<String, Row>()
            val added = linkedMapOf<String, Row>()
            val rows = op.optJSONArray("rows") ?: JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val key = row.getString("id")
                val item = live[key]
                val label = normalized(row.optString("name"))
                if (kind == "buy") {
                    if (item?.done == true) {
                        batch[key] = item
                        live.remove(key)
                    }
                } else {
                    when (row.optString("action", "add")) {
                        "add" -> if (firsts[key] == "${entry.seq}:${i + 1}" && (kind == "list" ||
                                (live + added).values.none { it.name == label })) {
                            added[key] = Row(label, row.optBoolean("done", false), entry.seq, i + 1)
                        }
                        "delete", "undo" -> live.remove(key)
                        "edit" -> if (item != null) live[key] = item.copy(name = label)
                        "check", "uncheck" -> if (item != null) live[key] = item.copy(done = row.getBoolean("done"))
                    }
                }
            }
            live.putAll(added)
            if (kind == "buy" && op.has("id") && op.getString("id") in undone) {
                trips[op.getString("id")] = entry.actor to batch.toMap()
            }
        }
        live.entries.sortedWith(compareByDescending<Map.Entry<String, Row>> { it.value.seq }.thenBy { it.value.n })
            .map { (id, row) -> Item(row.name, row.done, id) }
    }
}

/** A phone with its own SQLite file. It writes through the real journal and reconnects like the app. */
private class PretendPhone(
    val name: String,
    val file: String,
    private val context: Context,
    private val server: PretendServer,
    private val house: String,
    private val created: MutableSet<String>,
) {
    val id: String = UUID.nameUUIDFromBytes(name.toByteArray()).toString()
    @Volatile var online = true
    @Volatile var alive = true
    @Volatile var fault = Fault.NORMAL
    @Volatile var killOnSend = false
    private var connection: PretendServer.Live? = null
    private var needsSync = false
    private val lock = Any()
    /** The last purchase this phone made that it has not undone yet. */
    @Volatile var lastBuy: String? = null

    init { lastBuy = latestBuy() }

    private fun latestBuy(): String? = synchronized(lock) {
        var trip: String? = null
        Memory(context, file).use { memory ->
            memory.readableDatabase.rawQuery("SELECT payload FROM journal ORDER BY seq IS NULL,seq,rowid", null).use { rows ->
                while (rows.moveToNext()) {
                    val op = JSONObject(rows.getString(0))
                    when (op.optString("kind")) {
                        "buy" -> trip = op.optString("id")
                        "undo" -> if (op.optString("trip") == trip) trip = null
                    }
                }
            }
        }
        return trip
    }

    fun write(changes: List<Change>) = writeOp(listOperation(changes))

    fun writeOp(op: JSONObject) = synchronized(lock) {
        check(alive) { "phone is dead" }
        val kind = op.optString("kind")
        if (kind == "buy") lastBuy = op.getString("id")
        if (kind == "undo" && op.optString("trip") == lastBuy) lastBuy = null
        Memory(context, file).use { memory ->
            val db = memory.writableDatabase
            db.beginTransaction()
            try {
                created += op.getString("id")
                db.enqueue(op)
                db.rebuild()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun items(): List<Item> = synchronized(lock) {
        Memory(context, file).use { it.readableDatabase.listItems() }
    }

    fun cursor(): Long = synchronized(lock) {
        Memory(context, file).use { it.readableDatabase.cursor() }
    }

    fun pendingCount(): Int = synchronized(lock) {
        Memory(context, file).use { it.readableDatabase.pending().length() }
    }

    fun journalOpIds(): List<String> = synchronized(lock) {
        Memory(context, file).use { memory ->
            memory.readableDatabase.rawQuery("SELECT op FROM journal ORDER BY seq IS NULL,seq,rowid", null).use { rows ->
                buildList { while (rows.moveToNext()) add(rows.getString(0)) }
            }
        }
    }

    fun needsWork(server: PretendServer, house: String): Boolean = needsWork(server.revision(house))

    fun needsWork(revision: Long): Boolean = synchronized(lock) {
        if (!alive || !online) return false
        val live = connection
        needsSync || live == null || live.dropped || live.changed ||
            Memory(context, file).use { memory ->
                val db = memory.readableDatabase
                db.pending().length() > 0 || db.cursor() < revision
            }
    }

    fun sync() = synchronized(lock) {
        check(alive) { "phone is dead" }
        if (!online) throw IOException("offline")
        needsSync = false
        try {
            while (true) {
                val snapshot = Memory(context, file).use { memory ->
                    memory.readableDatabase.let { it.cursor() to it.pending() }
                }
                val useFault = fault.also { fault = Fault.NORMAL }
                val kill = killOnSend.also { killOnSend = false }
                val answer = runCatching { server.rpc(id, house, snapshot.first, snapshot.second, useFault) }
                if (kill) {
                    alive = false
                    connection?.drop()
                    connection = null
                    throw Killed()
                }
                val response = answer.getOrThrow()
                if (useFault == Fault.DROP_LIVE) connection?.drop()
                if (connection?.dropped == true) {
                    connection = null
                    needsSync = true
                }
                val more = Memory(context, file).use { memory ->
                    val db = memory.writableDatabase
                    db.beginTransaction()
                    try {
                        db.receive(response.getJSONArray("changes"))
                        val more = db.cursor() < response.getLong("revision") || db.pending().length() > 0
                        db.setTransactionSuccessful()
                        more
                    } finally {
                        db.endTransaction()
                    }
                }
                if (!more) break
            }
            if (connection == null) {
                connection = server.connect(id)
                // Joining the live channel asks for the list once, as the real subscription does.
                needsSync = true
            }
            if (connection?.changed == true) {
                connection?.changed = false
                needsSync = true
            }
        } catch (e: IOException) {
            throw e
        }
    }
}
