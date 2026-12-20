package app.grocerylist.local

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import okhttp3.WebSocket
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

internal class Household(private val app:GroceryActivity) {
    private val prefs = app.getSharedPreferences("house",0)
    private val api = HouseApi(app.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    val configured get() = api.configured
    var uid by mutableStateOf(prefs.getString("uid",null))
    var house by mutableStateOf(prefs.getString("house",null))
    var members by mutableStateOf(emptyList<Pair<String,String>>())
    var ownerId by mutableStateOf<String?>(null)
    val owner get() = uid!=null && uid==ownerId
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var invite by mutableStateOf("")
    var emailSent by mutableStateOf(false)
    var offline by mutableStateOf(false)
    private var active = false
    private var syncing = false
    private var again = false
    private var socket:WebSocket? = null
    private var generation = 0
    private var retry = 2000L
    private val file get() = Memory.activeFile(app)
    private val heartbeat = object:Runnable {
        override fun run() {
            if (socket == null) return
            if (api.expires < System.currentTimeMillis()+90000 ||
                socket?.send("""{"topic":"phoenix","event":"heartbeat","payload":{},"ref":"hb"}""") != true) {
                disconnect()
                sync()
            } else main.postDelayed(this,25000)
        }
    }
    companion object { private val network = Executors.newSingleThreadExecutor() }

    fun resume() {
        active = true
        if (house!=null) sync() else if (uid!=null && !busy) run("status")
    }

    fun pause() {
        active = false
        disconnect()
    }

    private fun disconnect() {
        generation++
        socket?.cancel()
        socket=null
        main.removeCallbacks(heartbeat)
    }

    fun link(intent: Intent) {
        val uri = intent.data ?: return
        if (uri.scheme=="grocerylist" && uri.host=="join")
            invite = runCatching { UUID.fromString(uri.lastPathSegment).toString() }.getOrDefault("")
    }

    private fun switch(next:String?, clear:Boolean) {
        val oldFile = file
        val editor = prefs.edit()
        if (clear) editor.clear()
        editor.putString("house",next).putString("file",next?.let { "shared-$uid-$it.db" }).commit()
        if (house==next && !clear) return
        house=next
        if (clear) { uid=null; emailSent=false }
        disconnect()
        if (file!=oldFile) {
            if (next==null && oldFile!="memory.db") Memory.queue.execute { app.deleteDatabase(oldFile) }
            app.intent.data=null
            app.recreate()
        } else if (next!=null) sync()
    }

    fun run(command:String,arg:String?=null,email:String="") {
        if (busy || !configured) return
        busy=true
        message=""
        val current=house
        val local=file
        network.execute {
            val result=runCatching {
                if (current!=null && command in listOf("leave","delete","logout")) {
                    val pending = Memory(app.applicationContext,local).use { it.readableDatabase.pending().length() }
                    if (pending>0) throw AccountError("sync pending changes first")
                }
                when(command) {
                    "otp" -> { api.otp(email); JSONObject() }
                    "verify" -> { api.verify(email,arg!!); api.rpc("status",null) }
                    "logout" -> { api.logout(); JSONObject() }
                    else -> api.rpc(command,current,arg)
                }
            }
            main.post {
                busy=false
                if (app.isDestroyed) return@post
                result.onFailure {
                    message=(it as? AccountError)?.display ?: "connection unavailable · retry"
                }.onSuccess { response ->
                    if (command=="otp") { emailSent=true; message="copy the link from your email and paste it here"; return@onSuccess }
                    uid=prefs.getString("uid",null)
                    val next=response.optString("house").ifEmpty { null }
                    ownerId=response.optString("owner")
                    members=response.optJSONArray("members")?.objects().orEmpty().map {
                        it.getString("id") to it.getString("name")
                    }
                    if (command=="join") invite=""
                    if (command=="invite" && response.has("invite") && !response.isNull("invite")) {
                        val url="grocerylist://join/"+response.getString("invite")
                        val send=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,url)
                        app.startActivity(Intent.createChooser(send,"invite member"))
                    }
                    switch(next,command=="logout" || command=="delete")
                }
            }
        }
    }

    fun sync() {
        val current=house ?: return
        if (!active || app.isDestroyed) return
        if (syncing) { again=true; return }
        syncing=true
        val local=file
        val epoch=generation
        Memory.queue.execute {
            val snapshot=runCatching { Memory(app.applicationContext,local).use {
                it.readableDatabase.cursor() to it.readableDatabase.pending()
            } }
            network.execute {
                val result=runCatching {
                    val (cursor,pending)=snapshot.getOrThrow()
                    val response=api.rpc("sync",current,after=cursor,ops=pending)
                    if (response.has("house") && socket==null && epoch==generation) {
                        val ws=api.subscribe(current,{ main.post { if (generation==epoch) sync() } },{
                            main.post { if (generation==epoch) { disconnect(); reconnect() } }
                        })
                        main.post {
                            if (epoch==generation && active) {
                                socket=ws
                                main.postDelayed(heartbeat,25000)
                            } else ws.cancel()
                        }
                    }
                    response
                }
                main.post {
                    if (app.isDestroyed || local!=file) { syncing=false; return@post }
                    val response=result.getOrNull()
                    if (response==null) {
                        syncing=false
                        if (result.exceptionOrNull() is AccountError) message=(result.exceptionOrNull() as AccountError).display
                        reconnect()
                    } else if (!response.has("house")) {
                        syncing=false
                        switch(null,false)
                    } else {
                        val changes=response.getJSONArray("changes")
                        val revision=app.revision
                        Memory.queue.execute {
                            val apply=runCatching {
                                Memory(app.applicationContext,local).use {
                                    val db=it.writableDatabase
                                    db.beginTransaction()
                                    try {
                                        val changed=db.receive(changes)
                                        val value=if (changed) db.listItems() else null
                                        val more=db.cursor()<response.getLong("revision") || db.pending().length()>0
                                        db.setTransactionSuccessful()
                                        value to more
                                    } finally { db.endTransaction() }
                                }
                            }
                            main.post finish@{
                                syncing=false
                                if (app.isDestroyed || local!=file) return@finish
                                apply.onSuccess { (list,more) ->
                                    offline=false
                                    retry=2000
                                    if (list!=null) app.remote(list,revision)
                                    val repeat=again || more
                                    again=false
                                    if (repeat) sync()
                                }.onFailure { message="sync failed"; reconnect() }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun reconnect() {
        offline=true
        val epoch=generation
        if (active) main.postDelayed({ if (active && generation==epoch) sync() },retry)
        retry=minOf(60000L,retry*2)
    }
}
