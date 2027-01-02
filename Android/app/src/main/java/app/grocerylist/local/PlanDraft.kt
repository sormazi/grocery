package app.grocerylist.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.util.Base64
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

// Asking the voice server to draft a shopping list for a meal: docs/rfcs/006-plan-a-meal.md, "Drafting".
// Only the meal and the number of people are sent, and they are never logged.

/** The most of an answer that is ever read. */
private const val DRAFT_LIMIT = 16 * 1024

/** The /draft address for a voice URL, or null when this build has no voice server. */
internal fun draftAddress(voiceUrl: String): String? =
    voiceUrl.takeIf { it.endsWith("/infer") }?.removeSuffix("/infer")?.plus("/draft")

internal fun draftUrl() = draftAddress(BuildConfig.VOICE_URL)

/** The exact bytes sent: only the meal and the number of people, nothing else. */
internal fun draftBody(meal: String, people: Int): ByteArray =
    JSONObject().put("meal", meal).put("people", people).toString().toByteArray(Charsets.UTF_8)

/** What the signature covers, byte for byte as relay/worker.mjs checks it: x-time, a line, /draft, a line, then the body. */
internal fun signedPayload(time: String, body: ByteArray): ByteArray =
    (time + "\n/draft\n").toByteArray(Charsets.UTF_8) + body

/** The same cleaning the server does, repeated on the phone: trim, lower case, then the same drops, then twenty at most. */
internal fun cleanDraft(items: JSONArray): List<String> {
    val seen = HashSet<String>()
    val result = mutableListOf<String>()
    for (i in 0 until items.length()) {
        val raw = items.opt(i) as? String ?: continue
        val text = raw.trim().lowercase(Locale.ROOT)
        if (text.isEmpty() || text.length > 40) continue
        if (text.any { it.isISOControl() || it == '\u2028' || it == '\u2029' } ||
            text.contains("://") || text.contains("www.")) continue
        if (seen.add(text)) {
            result += text
            if (result.size == 20) break
        }
    }
    return result
}

/** One POST and its answer. Implementations return at most [DRAFT_LIMIT] bytes and never follow redirects. */
internal fun interface DraftCall {
    fun post(url: String, headers: Map<String, String>, body: ByteArray): Pair<Int, ByteArray>
}

internal object HttpDraftCall : DraftCall {
    override fun post(url: String, headers: Map<String, String>, body: ByteArray): Pair<Int, ByteArray> {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 6_000
            connection.readTimeout = 12_000
            connection.doOutput = true
            connection.requestMethod = "POST"
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            if (code != 200) return code to ByteArray(0)
            val input = connection.inputStream
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8_192)
            while (out.size() < DRAFT_LIMIT) {
                val count = input.read(buffer, 0, minOf(buffer.size, DRAFT_LIMIT - out.size()))
                if (count < 0) break
                out.write(buffer, 0, count)
            }
            input.close()
            return code to out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }
}

internal object PlanDraft {
    /**
     * One request, no retry. The items, or null for "no draft": every failure and an empty list mean the same.
     * [device] is the signing key and its attestation, replaceable so tests need no keystore or network.
     */
    fun draft(meal: String, people: Int,
        address: String? = draftUrl(),
        call: DraftCall = HttpDraftCall,
        device: () -> Pair<PrivateKey, String?> = ::deviceKey): List<String>? {
        val dish = meal.trim()
        if (address == null || dish.isEmpty() || dish.length > 60 || people !in 1..50 ||
            dish.any { it.isISOControl() || it == '\u2028' || it == '\u2029' }) return null
        val (key, attestation) = try { device() } catch (_: Exception) { return null }
        val body = draftBody(dish, people)
        val time = System.currentTimeMillis().toString()
        val signature = try {
            Signature.getInstance("SHA256withECDSA").run {
                initSign(key)
                update(signedPayload(time, body))
                Base64.getEncoder().encodeToString(sign())
            }
        } catch (_: Exception) { return null }
        val headers = buildMap {
            put("Content-Type", "application/json")
            put("X-Time", time)
            put("X-Signature", signature)
            if (attestation != null) put("X-Attestation", attestation)
        }
        val (code, bytes) = try { call.post(address, headers, body) } catch (_: Exception) { return null }
        if (code != 200 || bytes.size > DRAFT_LIMIT) return null
        val items = try {
            JSONObject(String(bytes, Charsets.UTF_8)).optJSONArray("items")
        } catch (_: Exception) { null } ?: return null
        return cleanDraft(items).takeIf { it.isNotEmpty() }
    }

    /** The app's own key, created the way Voice.kt creates it when it is missing. Never grocery-voice. */
    internal fun deviceKey(): Pair<PrivateKey, String?> {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "grocery-attested"
        if (!keys.containsAlias(alias)) KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
            initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setAttestationChallenge(SecureRandom().generateSeed(32)).build())
            generateKeyPair()
        }
        val chain = keys.getCertificateChain(alias)
            ?.joinToString(",") { Base64.getEncoder().encodeToString(it.encoded) }
        return keys.getKey(alias, null) as PrivateKey to chain
    }
}
