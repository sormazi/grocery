package app.grocerylist.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class AccountError(val display:String): Exception()

internal class HouseApi(context:Context) {
    private val prefs = context.getSharedPreferences("house",0)
    private val url = BuildConfig.SUPABASE_URL
    private val key = BuildConfig.SUPABASE_PUBLISHABLE_KEY
    val configured = url.isNotBlank() && key.isNotBlank()
    private var access = ""
    var expires = 0L
    private val client = OkHttpClient.Builder().followRedirects(false)
        .callTimeout(15,TimeUnit.SECONDS).build()

    private fun cipherKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "grocery-session"
        return store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            generateKey()
        }
    }

    private fun session(json:JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,cipherKey())
        val bytes = cipher.iv + cipher.doFinal(json.getString("refresh_token").toByteArray())
        check(prefs.edit().putString("session",Base64.encodeToString(bytes,Base64.NO_WRAP))
            .putString("uid",json.getJSONObject("user").getString("id")).commit())
        access = json.getString("access_token")
        expires = System.currentTimeMillis() + json.getLong("expires_in")*1000
    }

    private fun token():String {
        if (expires < System.currentTimeMillis()+60000) {
            val bytes = Base64.decode(prefs.getString("session",""),Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,cipherKey(),GCMParameterSpec(128,bytes,0,12))
            val refresh = String(cipher.doFinal(bytes,12,bytes.size-12))
            session(post("/auth/v1/token?grant_type=refresh_token",JSONObject().put("refresh_token",refresh)))
        }
        return access
    }

    private fun post(path:String,body:JSONObject,bearer:String?=null):JSONObject {
        val req = Request.Builder().url(url+path).header("apikey",key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        if (bearer!=null) req.header("Authorization","Bearer "+bearer)
        client.newCall(req.build()).execute().use {
            val response = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw AccountError(when {
                "remove members first" in response -> "remove other members first"
                "invite expired" in response -> "invite expired or already used"
                it.code==429 -> "try again later"
                path.contains("verify") -> "invalid or expired sign-in link or code"
                path.contains("token?") || it.code==401 -> "sign in again"
                else -> "could not complete request · try again"
            })
            return if (response.isBlank()) JSONObject() else JSONObject(response)
        }
    }

    fun otp(email:String) { post("/auth/v1/otp",JSONObject().put("email",email)) }
    fun verify(email:String,code:String) {
        val body = JSONObject().put("type","email")
        if (code.matches(Regex("[0-9]{6,8}"))) {
            body.put("email",email).put("token",code)
        } else {
            val link = android.net.Uri.parse(code)
            val hash = link.getQueryParameter("token")
            if (link.scheme!="https" || link.authority!=android.net.Uri.parse(url).authority ||
                link.path!="/auth/v1/verify" || hash.isNullOrBlank() ||
                link.getQueryParameter("type") !in listOf("signup","magiclink","email")) {
                throw AccountError("copy the sign-in link from your grocery email")
            }
            body.put("token_hash",hash)
        }
        val result = post("/auth/v1/verify",body)
        if (!result.getJSONObject("user").getString("email").equals(email,true)) {
            throw AccountError("use the link for this email address")
        }
        session(result)
    }
    fun logout() {
        runCatching { post("/auth/v1/logout?scope=local",JSONObject(),token()) }
        access=""
        expires=0
    }
    fun rpc(command:String,house:String?,arg:String?=null,after:Long=0,ops:JSONArray=JSONArray(),options:JSONObject=JSONObject()) =
        post("/rest/v1/rpc/grocery_v2",JSONObject().put("options",options).put("command",command).put("house",house)
            .put("arg",arg).put("after_seq",after).put("ops",ops),token())

    fun subscribe(house:String,changed:()->Unit,lost:()->Unit):WebSocket {
        val jwt = token()
        val req = Request.Builder().url(url+"/realtime/v1/websocket?apikey="+key+"&vsn=1.0.0").build()
        return client.newWebSocket(req,object: WebSocketListener() {
            override fun onOpen(webSocket:WebSocket,response:Response) {
                val filters = JSONArray()
                fun watch(table:String, filter:String?) {
                    filters.put(JSONObject().put("event","*").put("schema","public")
                        .put("table",table).put("filter",filter))
                }
                watch("households","id=eq.$house")
                watch("house_members",null)
                val config = JSONObject().put("postgres_changes",filters)
                val payload = JSONObject().put("config",config).put("access_token",jwt)
                webSocket.send(JSONObject().put("topic","realtime:house-$house").put("event","phx_join")
                    .put("payload",payload).put("ref","1").toString())
            }
            override fun onMessage(webSocket:WebSocket,text:String) {
                val body = JSONObject(text)
                val payload = body.optJSONObject("payload")
                when(body.optString("event")) {
                    "postgres_changes" -> changed()
                    "phx_reply","system" -> if (payload?.optString("status")=="error") webSocket.cancel()
                        else if (body.optString("ref")=="1" || body.optString("event")=="system") changed()
                    "phx_error","phx_close" -> webSocket.cancel()
                }
            }
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) = lost()
            override fun onClosed(webSocket:WebSocket,code:Int,reason:String) = lost()
        })
    }
}
