package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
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
    val state: String? get() = prefs.getString("state", null)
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

    fun accept(state: String?, past: List<PastPurchase>, now: Long = System.currentTimeMillis()) {
        if (!configured || deleting) return
        val secret = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        prefs.edit().putBoolean("asked", true).putBoolean("on", true).putString("secret", secret)
            .putString("state", state).remove("outbox").apply()
        on = true
        asking = false
        add(past, now)
    }

    fun bought(trip: String, names: List<String>, now: Long = System.currentTimeMillis()) {
        if (on) add(names.map { PastPurchase(trip, it, now) }, now)
    }

    private fun add(purchases: List<PastPurchase>, now: Long) {
        val rows = purchases.mapNotNull { buy -> products.match(buy.name)?.let { Triple(buy.trip, it, week(buy.at)) } }.distinct()
        if (rows.isNotEmpty()) keep(outbox() + rows.map { (trip, product, week) ->
            JSONObject().put("id", UUID.randomUUID().toString()).put("product", product).put("week", week)
                .put("trip", trip).put("ready", now + WAIT_MS)
        })
    }

    private fun week(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()

    fun undone(trip: String) {
        if (on) keep(outbox().filterNot { it.getString("trip") == trip })
    }

    fun dropUnsent() = prefs.edit().remove("outbox").apply()

    /** Stops now. What was sent is deleted from the server, retrying each time the app opens until it answers. */
    fun stop() {
        if (!on) return
        on = false
        val sent = prefs.getBoolean("sent", false)
        val edit = prefs.edit().putBoolean("on", false).remove("outbox").putBoolean("deleting", sent)
        if (!sent) edit.remove("secret").remove("state")
        edit.apply()
        deleting = sent
        flush()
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
        val body = JSONObject().put("secret", prefs.getString("secret", null))
        network.execute {
            if (runCatching { server.call("forget_purchases", body) }.isSuccess) main.post {
                if (!deleting) return@post
                prefs.edit().remove("deleting").remove("sent").remove("secret").remove("state").apply()
                deleting = false
            }
        }
    }
}
