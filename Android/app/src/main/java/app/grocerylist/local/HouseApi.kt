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

private const val GMAIL = "/functions/v1/gmail"
private const val PRESENCE_REF = "presence"

/** One person can have the list open on two phones, so each connection is counted. */
internal class Presence {
    private val connections = mutableMapOf<String,MutableSet<String>>()
    val users get() = connections.keys.toSet()

    fun receive(event:String,payload:JSONObject) {
        if (event=="presence_state") {
            connections.clear()
            join(payload)
        } else {
            payload.optJSONObject("joins")?.let(::join)
            payload.optJSONObject("leaves")?.let { left -> refs(left) { user,ref ->
                connections[user]?.let { it.remove(ref); if (it.isEmpty()) connections.remove(user) }
            } }
        }
    }
    private fun join(users:JSONObject) = refs(users) { user,ref -> connections.getOrPut(user) { mutableSetOf() }.add(ref) }
    private fun refs(users:JSONObject,each:(String,String)->Unit) {
        for (user in users.keys()) users.getJSONObject(user).optJSONArray("metas")?.objects().orEmpty()
            .forEach { each(user,it.optString("phx_ref")) }
    }
}

private const val LOOKED = "seen"
/** Tells the members who have the list open that there is news about who has seen it. Carries nothing else. */
internal fun WebSocket.sayLooked(house:String) = send(JSONObject().put("topic","realtime:house-$house").put("event","broadcast")
    .put("payload",JSONObject().put("type","broadcast").put("event",LOOKED).put("payload",JSONObject())).put("ref",LOOKED).toString())

/** Tells present members whether this member is typing. Never carries text, length, or name. */
internal fun WebSocket.sayTyping(house:String, uid:String, on:Boolean) = send(JSONObject().put("topic","realtime:house-$house").put("event","broadcast")
    .put("payload",JSONObject().put("type","broadcast").put("event",TYPING)
        .put("payload",JSONObject().put("id",uid).put("on",on))).put("ref",TYPING).toString())

internal class AccountError(val display:String,private val code:Int=0): Exception() {
    /** The server is having trouble, so the same request may work later. */
    val passing get() = code==429 || code>=500
}

internal class HouseApi(context:Context) : BackupServer {
    private val prefs = context.getSharedPreferences("house",0)
    private val url = BuildConfig.SUPABASE_URL
    private val key = BuildConfig.SUPABASE_PUBLISHABLE_KEY
    val configured = url.isNotBlank() && key.isNotBlank()
    private var access = ""
    var expires = 0L
    private val client = OkHttpClient.Builder().followRedirects(false)
        .callTimeout(15,TimeUnit.SECONDS).build()

    /** Notices within a minute that a connection has died without saying so. Until then nothing new would arrive. */
    private val live by lazy { client.newBuilder().pingInterval(25,TimeUnit.SECONDS).build() }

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

    /** Backups can be a few megabytes, so they get longer than a list change. */
    private val slow by lazy { client.newBuilder().callTimeout(90,TimeUnit.SECONDS)
        .readTimeout(60,TimeUnit.SECONDS).writeTimeout(60,TimeUnit.SECONDS).build() }
    override fun call(function:String,body:JSONObject) = post("/rest/v1/rpc/$function",body,token(),slow)

    private fun post(path:String,body:JSONObject,bearer:String?=null,http:OkHttpClient=client):JSONObject {
        val req = Request.Builder().url(url+path).header("apikey",key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        if (bearer!=null) req.header("Authorization","Bearer "+bearer)
        http.newCall(req.build()).execute().use {
            val response = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw AccountError(when {
                "remove members first" in response -> "remove other members first"
                "list full" in response -> "list full"
                "invite expired" in response -> "invite expired or already used"
                it.code==429 -> "try again later"
                path.contains("functions/v1/gmail") -> GMAIL_FAILED
                path.contains("verify") -> "invalid or expired sign-in link or code"
                path.contains("token?") || it.code==401 -> "sign in again"
                else -> "could not complete request · try again"
            },it.code)
            return if (response.isBlank() || response=="null") JSONObject() else JSONObject(response)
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
    /** A request number, which Google's answer has to repeat. */
    fun gmailNonce():String = post(GMAIL,JSONObject()).getString("nonce")
    fun gmail(answer:String) {
        val token = post(GMAIL,JSONObject().put("answer",JSONObject(answer))).getString("token_hash")
        session(post("/auth/v1/verify",JSONObject().put("type","email").put("token_hash",token)))
    }

    /** What an invite opens, or null when its link has ended. */
    fun card(code:String):InviteCard? {
        val signedIn = prefs.getString("uid",null)!=null
        val card = post("/rest/v1/rpc/invite_card",JSONObject().put("link",code),if (signedIn) token() else null)
        if (!card.has("name")) return null
        return InviteCard(card.getString("name"),card.optString("from"),card.getInt("people"),card.getInt("left"),card.optString("house").ifEmpty { null })
    }
    fun inviteFrom(house:String,name:String) {
        post("/rest/v1/rpc/invite_from",JSONObject().put("house",house).put("sender",name),token())
    }
    fun logout() {
        runCatching { post("/auth/v1/logout?scope=local",JSONObject(),token()) }
        access=""
        expires=0
    }
    fun rpc(command:String,house:String?,arg:String?=null,after:Long=0,ops:JSONArray=JSONArray(),options:JSONObject=JSONObject()) =
        post("/rest/v1/rpc/grocery_v2",JSONObject().put("options",options).put("command",command).put("house",house)
            .put("arg",arg).put("after_seq",after).put("ops",ops),token())

    /** Chooses whether this phone hears about other members' changes while the app is closed. */
    fun device(token:String,enabled:Boolean) {
        post("/rest/v1/rpc/push_device",JSONObject().put("device",token).put("enabled",enabled),token())
    }

    /** Says how far this member has seen a list, and asks how far the others have. */
    fun seen(house:String,upto:Long,share:Boolean?) =
        post("/rest/v1/rpc/list_seen",JSONObject().put("house",house).put("upto",upto).put("share",share),token())

    fun subscribe(house:String,uid:String,present:(Set<String>)->Unit,looked:()->Unit,changed:()->Unit,lost:()->Unit,typing:(JSONObject?)->Unit={}):WebSocket {
        val jwt = token()
        val req = Request.Builder().url(url+"/realtime/v1/websocket?apikey="+key+"&vsn=1.0.0").build()
        val presence = Presence()
        return live.newWebSocket(req,object: WebSocketListener() {
            // Reports this phone as active. Losing this must never cost the list its live updates.
            private fun track(webSocket:WebSocket) {
                val payload = JSONObject().put("type","presence").put("event","track").put("payload",JSONObject())
                webSocket.send(JSONObject().put("topic","realtime:house-$house").put("event","presence")
                    .put("payload",payload).put("ref",PRESENCE_REF).toString())
            }
            override fun onOpen(webSocket:WebSocket,response:Response) {
                val filters = JSONArray()
                fun watch(table:String, filter:String?) {
                    filters.put(JSONObject().put("event","*").put("schema","public")
                        .put("table",table).put("filter",filter))
                }
                watch("households","id=eq.$house")
                watch("house_members",null)
                val config = JSONObject().put("postgres_changes",filters)
                    .put("presence",JSONObject().put("enabled",true).put("key",uid))
                val payload = JSONObject().put("config",config).put("access_token",jwt)
                webSocket.send(JSONObject().put("topic","realtime:house-$house").put("event","phx_join")
                    .put("payload",payload).put("ref","1").toString())
            }
            override fun onMessage(webSocket:WebSocket,text:String) {
                val body = JSONObject(text)
                val payload = body.optJSONObject("payload")
                if (body.optString("ref")==PRESENCE_REF || payload?.optString("extension")=="presence") return
                when(body.optString("event")) {
                    "presence_state","presence_diff" -> payload?.let {
                        presence.receive(body.getString("event"),it)
                        present(presence.users)
                    }
                    "postgres_changes" -> changed()
                    "broadcast" -> when (payload?.optString("event")) {
                        LOOKED -> looked()
                        TYPING -> runCatching { typing(payload.optJSONObject("payload")) }
                    }
                    "phx_reply","system" -> if (payload?.optString("status")=="error") webSocket.cancel()
                        else if (body.optString("ref")=="1") { track(webSocket); changed() }
                        else if ( body.optString("event")=="system") changed()
                    "phx_error","phx_close" -> webSocket.cancel()
                }
            }
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) = lost()
            override fun onClosed(webSocket:WebSocket,code:Int,reason:String) = lost()
        })
    }
}
