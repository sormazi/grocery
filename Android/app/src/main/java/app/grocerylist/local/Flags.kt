// A flag may only hide a way in. It never changes how saved changes are read or replayed.
// GROCERY_CONVERSATION stays a build setting.
package app.grocerylist.local

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLConnection
import java.security.MessageDigest
import java.util.UUID

internal data class FlagRule(val min: Int, val percent: Int)

internal object Flags {
    /** Names this app knows and may ask about. Empty until a feature uses one, so no request is made yet. */
    internal val knownFlags: Set<String> = setOf("plan_meal")

    private const val PREFS = "flags"
    private const val KEY_FILE = "file"
    private const val KEY_SAVED = "saved"
    private const val KEY_INSTALL = "install"
    internal const val HOUR = 3_600_000L
    internal const val SEVEN_DAYS = 7 * 24 * HOUR
    internal const val MAX_BYTES = 10 * 1024

    @Volatile private var active: Map<String, Boolean> = emptyMap()
    @Volatile private var started = false

    /** A flag read for this app start. It never changes while a screen is open. */
    fun on(name: String): Boolean = active[name] == true

    /** Reads the saved copy once when the app starts; a new file counts from the next start. */
    fun start(context: Context) {
        start(context, System.currentTimeMillis(), knownFlags, flagsUrl(BuildConfig.PRIVACY_URL),
            ::fetchFlags, ::startOnPhone, BuildConfig.VERSION_CODE, BuildConfig.DEBUG, BuildConfig.FLAGS_FORCE)
    }

    /**
     * The fetch thread runs on a phone only. Robolectric names its build "robolectric", so every
     * GroceryActivity a test makes stays off the live server; a phone never has that name.
     */
    internal fun startOnPhone(task: () -> Unit) {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        Thread(task, "flags").start()
    }

    internal fun start(
        context: Context,
        now: Long,
        known: Set<String>,
        url: String?,
        fetch: (String) -> String?,
        run: (() -> Unit) -> Unit,
        versionCode: Int = BuildConfig.VERSION_CODE,
        debug: Boolean = BuildConfig.DEBUG,
        forced: String = BuildConfig.FLAGS_FORCE
    ) {
        if (started) return
        started = true
        active = snapshot(context, now, known, versionCode, debug, forced)
        if (known.isEmpty() || url == null || !url.startsWith("https://") || !shouldFetch(savedAt(context), now)) return
        run {
            val text = runCatching { fetch(url) }.getOrNull() ?: return@run
            saveGood(context, text, now)
        }
    }

    internal fun resetForTests() {
        started = false
        active = emptyMap()
    }

    internal fun snapshot(
        context: Context,
        now: Long,
        known: Set<String>,
        versionCode: Int,
        debug: Boolean,
        forced: String
    ): Map<String, Boolean> {
        if (known.isEmpty()) return emptyMap()
        val overrides = forcedFlags(forced, debug)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getLong(KEY_SAVED, 0L)
        val rules = if (saved in 1..now && now - saved <= SEVEN_DAYS)
            prefs.getString(KEY_FILE, null)?.let(::parseFlags) else null
        val install = installNumber(context)
        return known.associateWith { name ->
            overrides[name] ?: rules?.get(name)?.let { allows(it, versionCode, bucket(install, name)) } ?: false
        }
    }

    internal fun allows(rule: FlagRule, versionCode: Int, bucket: Int): Boolean =
        versionCode >= rule.min && bucket < rule.percent

    /** First four bytes of SHA-256(install + ":" + flag), unsigned big-endian, modulo 100. */
    internal fun bucket(install: String, flag: String): Int {
        val digest = MessageDigest.getInstance("SHA-256").digest("$install:$flag".toByteArray(Charsets.UTF_8))
        val number = ((digest[0].toLong() and 0xff) shl 24) or
            ((digest[1].toLong() and 0xff) shl 16) or
            ((digest[2].toLong() and 0xff) shl 8) or
            (digest[3].toLong() and 0xff)
        return (number % 100).toInt()
    }

    internal fun parseFlags(text: String): Map<String, FlagRule>? {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return null
        return runCatching {
            val root = JSONObject(text)
            require(root.has("v") && root.opt("v") == 1)
            val flags = root.optJSONObject("flags") ?: throw IllegalArgumentException()
            val rules = mutableMapOf<String, FlagRule>()
            for (name in flags.keys()) {
                val entry = flags.optJSONObject(name) ?: throw IllegalArgumentException()
                val min = integer(entry.opt("min"))?.takeIf { it >= 0 } ?: throw IllegalArgumentException()
                val percent = integer(entry.opt("percent"))?.takeIf { it in 0..100 } ?: throw IllegalArgumentException()
                rules[name] = FlagRule(min, percent)
            }
            rules
        }.getOrNull()
    }

    private fun integer(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
        else -> null
    }

    internal fun forcedFlags(raw: String, debug: Boolean): Map<String, Boolean> {
        if (!debug || raw.isBlank()) return emptyMap()
        return buildMap {
            for (part in raw.split(',')) {
                val pieces = part.split('=', limit = 2)
                if (pieces.size != 2) continue
                val name = pieces[0].trim()
                if (name.isEmpty()) continue
                when (pieces[1].trim()) {
                    "on" -> put(name, true)
                    "off" -> put(name, false)
                }
            }
        }
    }

    internal fun flagsUrl(privacyUrl: String): String? = runCatching {
        val uri = URI(privacyUrl)
        if (uri.scheme != "https" || uri.rawAuthority.isNullOrBlank()) null
        else "https://${uri.rawAuthority}/flags.json"
    }.getOrNull()

    internal fun shouldFetch(saved: Long, now: Long): Boolean =
        saved <= 0L || saved > now || now - saved >= HOUR

    internal fun saveGood(context: Context, text: String, now: Long): Boolean {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES || parseFlags(text) == null) return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_FILE, text).putLong(KEY_SAVED, now).commit()
    }

    private fun savedAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_SAVED, 0L)

    internal fun installNumber(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_INSTALL, null)?.let { return it }
        val install = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_INSTALL, install).commit()
        return install
    }

    internal fun fetchFlags(
        urlText: String,
        open: (URL) -> URLConnection = { it.openConnection() }
    ): String? {
        val url = runCatching { URL(urlText) }.getOrNull() ?: return null
        if (url.protocol != "https") return null
        val connection = runCatching { open(url) as? HttpURLConnection }.getOrNull() ?: return null
        return try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            if (connection.responseCode != 200) return null
            val body = connection.inputStream.use { readAtMost(it, MAX_BYTES) } ?: return null
            String(body, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    internal fun readAtMost(input: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (out.size() + count > limit) return null
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }
}
