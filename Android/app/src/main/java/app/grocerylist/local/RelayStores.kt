package app.grocerylist.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import kotlin.math.round

internal fun nearRequest(lat: Double, lon: Double, kinds: Set<String>): JSONObject =
    // About 100 meters. Kinds of store are sent, never the items.
    JSONObject().put("op", "near").put("lat", round(lat * 1000) / 1000).put("lon", round(lon * 1000) / 1000)
        .put("kinds", JSONArray(kinds.sorted()))

internal fun parseSearch(json: JSONObject): Search {
    val rows = json.getJSONArray("stores")
    return Search(List(rows.length()) { rows.getJSONObject(it) }.map {
        Spot(it.getString("id"), it.getDouble("lat"), it.getDouble("lon"))
    }.filter { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }.distinctBy(Spot::id).take(20), json.optBoolean("full"))
}

internal fun parseShop(json: JSONObject): Shop {
    val kinds = json.getJSONArray("kinds")
    return Shop(json.getString("name").take(80), List(kinds.length()) { kinds.getString(it) }.toSet(), json.getString("credit"))
}

/** Our own server, which holds the map provider's key and the spending cap. */
internal object RelayStores : StoreSource {
    override fun near(lat: Double, lon: Double, kinds: Set<String>) = parseSearch(send(nearRequest(lat, lon, kinds)))
    override fun describe(id: String) = parseShop(send(JSONObject().put("op", "describe").put("id", id)))

    private fun send(request: JSONObject): JSONObject {
        val body = request.toString().toByteArray()
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "grocery-stores"
        if (!keys.containsAlias(alias)) KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
            initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).setDigests(KeyProperties.DIGEST_SHA256)
                .setAttestationChallenge(ByteArray(32).also(SecureRandom()::nextBytes)).build())
            generateKeyPair()
        }
        val time = System.currentTimeMillis().toString()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.getKey(alias, null) as PrivateKey)
            update(time.toByteArray())
            update(body)
            Base64.encodeToString(sign(), Base64.NO_WRAP)
        }
        val connection = URL(BuildConfig.STORES_URL).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5000
            connection.readTimeout = 8000
            connection.doOutput = true
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("X-Time", time)
            connection.setRequestProperty("X-Signature", signature)
            connection.setRequestProperty("X-Attestation", keys.getCertificateChain(alias).joinToString(",") {
                Base64.encodeToString(it.encoded, Base64.NO_WRAP)
            })
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            check(connection.responseCode == 200) { "stores ${connection.responseCode}" }
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }
}
