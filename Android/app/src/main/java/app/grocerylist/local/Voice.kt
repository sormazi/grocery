package app.grocerylist.local

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import javax.net.ssl.HttpsURLConnection

internal data class Inference(val clear: List<String>, val review: List<String>)

internal class Voice {
    @Volatile var stopped = false
    @Volatile var cancelled = false

    fun infer(): Inference {
        val audio = capture()
        check(!cancelled)
        return send(audio, false)
    }

    private fun send(audio: ByteArray, retry: Boolean): Inference {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val legacy = "grocery-voice"
        val fresh = "grocery-attested"
        val alias = if (retry || keys.containsAlias(fresh) || !keys.containsAlias(legacy)) fresh else legacy
        if (!keys.containsAlias(alias)) {
            KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setAttestationChallenge(java.security.SecureRandom().generateSeed(32)).build())
                generateKeyPair()
            }
        }
        val timestamp = System.currentTimeMillis().toString()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.getKey(alias, null) as java.security.PrivateKey)
            update(timestamp.toByteArray())
            update(audio)
            Base64.encodeToString(sign(), Base64.NO_WRAP)
        }
        val connection = URL(BuildConfig.VOICE_URL).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 6000
            connection.readTimeout = 25000
            connection.doOutput = true
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "audio/wav")
            connection.setRequestProperty("X-Time", timestamp)
            connection.setRequestProperty("X-Signature", signature)
            if (alias == fresh) {
                connection.setRequestProperty("X-Attestation", keys.getCertificateChain(alias).joinToString(",") {
                    Base64.encodeToString(it.encoded, Base64.NO_WRAP)
                })
            }
            connection.setFixedLengthStreamingMode(audio.size)
            connection.outputStream.use { it.write(audio) }
            if (connection.responseCode == 401 && alias == legacy && !cancelled) {
                connection.disconnect()
                return send(audio, true)
            }
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            fun names(key: String): List<String> {
                val array = json.getJSONArray(key)
                require(array.length() <= 50)
                return List(array.length()) { normalized(array.getString(it)) }
                    .filter { it.length in 1..100 }.distinct()
            }
            val review = names("review")
            return Inference(names("clear") - review.toSet(), review)
        } finally {
            connection.disconnect()
        }
    }

    @SuppressLint("MissingPermission")
    private fun capture(): ByteArray {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val size = maxOf(8192, AudioRecord.getMinBufferSize(16000, channel, format))
        val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, 16000, channel, format, size)
        val bytes = ByteArray(44 + 32000 * 20)
        var end = 44
        try {
            recorder.startRecording()
            while (!stopped && !cancelled && end < bytes.size) {
                val count = recorder.read(bytes, end, minOf(3200, bytes.size - end))
                check(count > 0)
                end += count
            }
        } finally {
            recorder.release()
        }
        check(end > 3244 && !cancelled)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(end - 8).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000)
            putShort(2).putShort(16).put("data".toByteArray()).putInt(end - 44)
        }
        return bytes.copyOf(end)
    }
}
