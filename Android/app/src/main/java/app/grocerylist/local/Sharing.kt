package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Opt-in purchase sharing. Off until someone taps share. Setup and the server side are in sharing/.

/** The products that may be shared. Whatever is not on this list never leaves the phone. */
internal class Products(context: Context) {
    private val byWords = context.resources.openRawResource(R.raw.products).bufferedReader().useLines { lines ->
        lines.filter { it.isNotBlank() && !it.startsWith("#") }
            .flatMap { it.substringAfter(':').split(',').map(String::trim) }
            .associateBy(::words)
    }

    /** The longest product the name ends with, so "organic whole milk" is milk and "milk for sarah" is nothing. */
    fun match(name: String): String? {
        val words = words(name).dropLastWhile { it in units || it.first().isDigit() || it.matches(count) }
        return words.indices.firstNotNullOfOrNull { byWords[words.drop(it)] }
    }

    private fun words(name: String) = name.lowercase().replace(brackets, " ").split(separators).filter(String::isNotEmpty).map(::singular)

    private fun singular(word: String) = when {
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 4 && plural.containsMatchIn(word) -> word.dropLast(2)
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private companion object {
        val brackets = Regex("""\([^)]*\)""")
        val separators = Regex("[^a-z0-9]+")
        val plural = Regex("(ch|sh|ss|x|o)es$")
        val count = Regex("x[0-9]+")
        val units = setOf("x", "lb", "oz", "ounce", "pound", "gallon", "liter", "litre", "l", "ml", "g", "kg", "pack", "dozen", "ct")
    }
}

internal interface SharingServer { fun call(function: String, body: JSONObject) }

private class SupabaseSharing(private val url: String, private val key: String) : SharingServer {
    private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()
    override fun call(function: String, body: JSONObject) {
        val request = Request.Builder().url("$url/rest/v1/rpc/$function").header("apikey", key)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { if (!it.isSuccessful) throw IOException("sharing ${it.code}") }
    }
}

internal data class PastPurchase(val trip: String, val name: String, val at: Long)

internal fun SQLiteDatabase.pastPurchases() =
    rawQuery("SELECT trip_id,name,at_ms FROM events WHERE action='purchase' ORDER BY id", null).use {
        buildList { while (it.moveToNext()) add(PastPurchase(it.getString(0).orEmpty(), it.getString(1), it.getLong(2))) }
    }

/** Call on the main thread. Purchases wait here for a day, so a trip that is undone is never sent. */
internal class Sharing(
    private val context: Context, private val server: SharingServer? = Companion.server,
    private val zone: ZoneId = ZoneId.systemDefault()
) {
    companion object {
        /** One queue for the whole process: a delete always runs after any send that started before it. */
        val network = Executors.newSingleThreadExecutor()
        var server: SharingServer? = if (BuildConfig.SHARING_URL.isBlank()) null
            else SupabaseSharing(BuildConfig.SHARING_URL, BuildConfig.SHARING_KEY)
        private const val WAIT_MS = 86_400_000L
        private const val BATCH = 200
    }

    private val prefs = context.getSharedPreferences("sharing", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val products by lazy { Products(context) }
    private var sending = false
    val configured get() = server != null

    var on by mutableStateOf(configured && prefs.getBoolean("on", false))
        private set
    /** A delete the server has not confirmed yet. Sharing cannot start again before it has. */
    var deleting by mutableStateOf(prefs.getBoolean("deleting", false))
        private set
    var asking by mutableStateOf(false)
        private set
    var state by mutableStateOf(prefs.getString("state", null))
        private set
    /** Unsent purchases, kept while a stop can still be undone. */
    private var held by mutableStateOf<String?>(null)
    val canUndoStop get() = held != null
    /** The last delete did not reach the server. */
    var deleteFailed by mutableStateOf(false)
        private set
    private var forgetting = false
    /** When past purchases may be sent, or 0 if they were not added. */
    private var pastReady by mutableLongStateOf(prefs.getLong("pastReady", 0))
    val pastAdded get() = pastReady > 0
    fun canUndoPast(now: Long = System.currentTimeMillis()) = now < pastReady
    val waiting get() = outbox().size

    private fun outbox() = JSONArray(prefs.getString("outbox", "[]")).objects()
    private fun keep(rows: List<JSONObject>) = prefs.edit().putString("outbox", JSONArray(rows).toString()).apply()

    fun offer() {
        if (configured && !on && !deleting && !prefs.getBoolean("asked", false)) asking = true
    }

    fun decline() {
        prefs.edit().putBoolean("asked", true).apply()
        asking = false
    }

    fun accept(now: Long = System.currentTimeMillis()) {
        if (!configured || deleting) return
        val secret = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        prefs.edit().putBoolean("asked", true).putBoolean("on", true).putString("secret", secret)
            .putLong("since", now).remove("state").remove("pastReady").remove("outbox").apply()
        state = null
        pastReady = 0
        on = true
        asking = false
    }

    /** Goes with purchases sent from now on. */
    fun choose(state: String?) {
        if (!on) return
        prefs.edit().putString("state", state).apply()
        this.state = state
    }

    /** How many purchases from before the yes could be shared. Later ones are already shared as they happen. */
    fun countPast(history: List<PastPurchase>) = match(before(history)).size

    fun addPast(history: List<PastPurchase>, now: Long = System.currentTimeMillis()) {
        if (!on || pastAdded) return
        add(before(history), now, past = true)
        rememberPast(now + WAIT_MS)
    }

    fun undoPast(now: Long = System.currentTimeMillis()) {
        if (!on || !canUndoPast(now)) return
        keep(outbox().filterNot { it.optBoolean("past") })
        rememberPast(0)
    }

    private fun rememberPast(ready: Long) {
        prefs.edit().putLong("pastReady", ready).apply()
        pastReady = ready
    }

    private fun before(history: List<PastPurchase>) = prefs.getLong("since", 0).let { since -> history.filter { it.at < since } }

    private fun match(purchases: List<PastPurchase>) =
        purchases.filterNot { isChat(it.name) }.mapNotNull { buy -> products.match(buy.name)?.let { Triple(buy.trip, it, week(buy.at)) } }.distinct()

    fun bought(trip: String, names: List<String>, now: Long = System.currentTimeMillis()) {
        if (on) add(names.map { PastPurchase(trip, it, now) }, now)
    }

    private fun add(purchases: List<PastPurchase>, now: Long, past: Boolean = false) {
        val rows = match(purchases)
        if (rows.isNotEmpty()) keep(outbox() + rows.map { (trip, product, week) ->
            JSONObject().put("id", UUID.randomUUID().toString()).put("product", product).put("week", week)
                .put("trip", trip).put("ready", now + WAIT_MS).put("past", past)
        })
    }

    private fun week(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()

    fun undone(trip: String) {
        if (on) keep(outbox().filterNot { it.getString("trip") == trip })
    }

    fun dropUnsent() = prefs.edit().remove("outbox").apply()

    /**
     * Stops now. What was sent is deleted from the server, retrying each time the app opens until it answers.
     * An undoable stop waits for the next flush before deleting.
     */
    fun stop(undoable: Boolean = false) {
        if (!on) return
        held = if (undoable) prefs.getString("outbox", "[]") else null
        on = false
        deleting = true
        deleteFailed = false
        prefs.edit().putBoolean("on", false).putBoolean("deleting", true).remove("outbox").apply()
        if (!undoable) flush()
    }

    fun undoStop() {
        val outbox = held ?: return
        held = null
        prefs.edit().putBoolean("on", true).remove("deleting").putString("outbox", outbox).apply()
        deleting = false
        on = true
    }

    fun flush(now: Long = System.currentTimeMillis()) {
        val server = server ?: return
        if (deleting) return forget(server)
        if (!on || sending) return
        val rows = outbox().filter { it.getLong("ready") <= now }.take(BATCH)
        if (rows.isEmpty()) return
        sending = true
        // Remembered before the attempt: a request that seems to fail may still have been stored.
        prefs.edit().putBoolean("sent", true).apply()
        val body = JSONObject().put("secret", prefs.getString("secret", null)).put("state", state ?: JSONObject.NULL)
            .put("purchases", JSONArray(rows.map { row ->
                JSONObject().apply { for (key in listOf("id", "product", "week")) put(key, row.getString(key)) }
            }))
        network.execute {
            val result = runCatching { server.call("share_purchases", body) }
            main.post {
                sending = false
                if (result.isFailure || !on) return@post
                val done = rows.map { it.getString("id") }.toSet()
                keep(outbox().filterNot { it.getString("id") in done })
                flush(now)
            }
        }
    }

    private fun forget(server: SharingServer) {
        held = null
        if (!prefs.getBoolean("sent", false)) return forgotten()
        if (forgetting) return
        forgetting = true
        deleteFailed = false
        val body = JSONObject().put("secret", prefs.getString("secret", null))
        network.execute {
            val result = runCatching { server.call("forget_purchases", body) }
            main.post {
                forgetting = false
                if (result.isSuccess) forgotten() else deleteFailed = true
            }
        }
    }

    private fun forgotten() {
        prefs.edit().remove("deleting").remove("sent").remove("secret").remove("since").remove("state").remove("pastReady").apply()
        state = null
        pastReady = 0
        deleting = false
    }
}
