package app.grocerylist.local

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import okhttp3.WebSocket
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/** The author of every change made from a browser, as in supabase/guest/schema.sql. */
internal const val GUEST = "00000000-0000-0000-0000-000000000000"
/** The last change this phone had on screen, by list. */
private const val READ = "read-"
internal data class Adder(val symbol:String, val name:String, val isYou:Boolean=false, val spoken:String?=null) {
    /** For a screen reader, who hears the whole name. */
    val isGetting get() = when {
        isYou -> "you're getting it"
        spoken != null -> spoken
        else -> "$name is getting it"
    }
}

internal class Household(private val app:GroceryActivity) : ListDirectory {
    private val prefs = app.getSharedPreferences("house",0)
    private val api = HouseApi(app.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    val configured get() = api.configured
    var uid by mutableStateOf(prefs.getString("uid",null))
    var house by mutableStateOf(prefs.getString("house",null))
    var members by mutableStateOf(emptyList<Pair<String,String>>())
    /** Every member name seen so far, by id, so items keep their author offline and after someone leaves. */
    var names by mutableStateOf(prefs.getString("names",null)?.let { saved ->
        JSONObject(saved).run { keys().asSequence().associateWith(::getString) }
    }.orEmpty())
        private set
    /** Members with this list open right now, and when each member last changed it. */
    var present by mutableStateOf(emptySet<String>())
        private set
    var lastChange by mutableStateOf(emptyMap<String,Long>())
        private set
    /** How far the others have seen this list. Null until the server has said. */
    var seen by mutableStateOf<Seen?>(null)
        private set
    private var saw = 0L
    private var told = 0L
    /** The last change that was on screen before the list was opened, or null when this phone never kept it. */
    private var left:Long? = null
    /**
     * The changes that came while the list was not on screen: after the first, up to the second. Null until the list has
     * caught up, and on a phone that sees this list for the first time, where everything would be new.
     */
    var missed by mutableStateOf<Pair<Long,Long>?>(null)
        private set
    /** Highest server revision when this phone first caught up while open. Null means not caught up yet (stay silent). */
    var liveFrom by mutableStateOf<Long?>(null)
        private set
    private var opening = false
    private class Turned(val house:String?, val left:Long?, val missed:Pair<Long,Long>?, val opening:Boolean)
    /** Whoever answers has read it. */
    fun caughtUp() { missed=null; opening=false }
    private var deaf = false
    /** Replaced in tests, which have no server. */
    internal var askSeen:(String,Long,Boolean?)->JSONObject = api::seen
    internal var askSync:(String,Long,JSONArray)->JSONObject = { list,after,ops -> api.rpc("sync",list,after=after,ops=ops) }
    internal var listen:(String,String,(Set<String>)->Unit,()->Unit,()->Unit,()->Unit,(JSONObject?)->Unit)->WebSocket = api::subscribe
    private val lookAgain = Runnable { askWhoSaw() }
    internal val typingState = TypingState()
    var typingNow by mutableStateOf<List<String>>(emptyList())
        private set
    private val expireTyping = Runnable {
        if (typingState.expire()) {
            typingNow = if (seen?.sharing == true) typingState.active else emptyList()
            scheduleTypingExpiry()
        }
    }
    private fun scheduleTypingExpiry() {
        main.removeCallbacks(expireTyping)
        val delay = typingState.nextExpiryDelayMs() ?: return
        main.postDelayed(expireTyping, delay)
    }
    internal fun receiveTyping(payload: JSONObject?) {
        val (id, on) = parseTyping(payload) ?: return
        if (typingState.receive(id, on, uid, present, seen?.sharing == true)) {
            typingNow = if (seen?.sharing == true) typingState.active else emptyList()
            scheduleTypingExpiry()
        }
    }
    internal fun setTyping(on: Boolean) {
        val current = house ?: return
        val me = uid ?: return
        if (!conversations) return
        if (typingState.shouldSend(on, present.any { it != me }, seen?.sharing == true)) {
            runCatching { socket?.sayTyping(current, me, on) }
        }
    }
    internal fun typingArrivedMessage(actor: String?) {
        if (actor != null && typingState.onMessageFrom(actor)) {
            typingNow = if (seen?.sharing == true) typingState.active else emptyList()
            scheduleTypingExpiry()
        }
    }
    var ownerId by mutableStateOf<String?>(null)
    val owner get() = uid!=null && uid==ownerId
    /** Whether the group invite link of this list is on. Only its owner is told. */
    var linkOn by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var invite by mutableStateOf(prefs.getString("pendingInvite",null).orEmpty())
    /** An invite this launch came from, until the screen has offered it. */
    var arrived by mutableStateOf<String?>(null)
    /** What [invite] opens, once the server said so. */
    var card by mutableStateOf<InviteCard?>(null)
    var cardState by mutableStateOf(InviteState.Loading)
    var emailSent by mutableStateOf(false)
    /** Where and when the last sign-in code went. */
    var codeEmail by mutableStateOf("")
        private set
    var codeSentAt by mutableLongStateOf(0L)
        private set
    var offline by mutableStateOf(false)
    private var lastRefresh = 0L
    /** The app is in front. */
    var active by mutableStateOf(false)
        private set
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
    /** The connection in use since the app came to the front. */
    private var connection:Network? = null
    private val connections = object:ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network:Network) { main.post { connected(network) } }
    }
    companion object {
        /** One queue for the whole process, shared with online backups, so sign-in tokens are never refreshed twice at once. */
        internal val network = Executors.newSingleThreadExecutor()
        /** The shared list on screen. It updates live, so it needs no notifications. */
        @Volatile var visible:String? = null
            private set
        /** Lists whose own copy changed behind the screen, while a reminder was due. An open one reads it again when it comes back. */
        internal val behind:MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        /** What was new on the list before the phone was turned. It is still new after that. */
        private var turned:Turned? = null
    }
    internal val push = Push(app.applicationContext)

    // The app may have died while a delete could still be undone. It said the message was deleted, so it is.
    init {
        if (turned==null) Memory.queue.execute { Outbox.release(app.applicationContext) }
        PlanAlarms.start(app)
    }

    fun resume() {
        liveFrom=null
        lastRefresh=0L
        // Coming back from a permission question isn't opening the list again.
        if (!active) {
            val before=turned?.takeIf { it.house==house }
            turned=null
            left=if (before!=null) before.left else house?.let { prefs.getLong(READ+it,-1L) }?.takeIf { it>=0 }
            missed=before?.missed
            opening=before?.opening ?: true
        }
        active = true
        deaf = false
        visible = house
        house?.let(push::clear)
        if (house?.let(behind::remove)==true) app.remote(emptyList(),-1)
        if (house!=null) sync()
        if (uid==null) refreshInactive() else if (!busy) run("status")
        // Can run twice before a pause. That is harmless: one unregister ends both, and the same connection twice is no news.
        // Without it, the list still tries again by itself, only later.
        if (configured) runCatching { app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(connections) }
    }

    /** Back online, or from wi-fi to mobile data. The old socket is of no use then, and there is no reason to wait. */
    internal fun connected(network:Network) {
        if (!active || connection==network) return
        val first=connection==null
        connection=network
        // Coming to the front already syncs.
        if (house==null || first && !offline) return
        disconnect()
        retry=2000L
        sync()
    }

    /** [turning] when Android only makes the screen again, such as after turning the phone. */
    fun pause(turning:Boolean=false) {
        liveFrom=null
        if (!turning) setTyping(false)
        turned=if (turning) Turned(house,left,missed,opening) else null
        active = false
        visible = null
        runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(connections) }
        connection=null
        disconnect()
        if (!turning) Outbox.schedule(app.applicationContext)
    }

    private fun disconnect() {
        generation++
        socket?.cancel()
        socket=null
        present=emptySet()
        typingState.clear()
        typingState.resetSent()
        typingNow=emptyList()
        main.removeCallbacks(expireTyping)
        main.removeCallbacks(heartbeat)
        main.removeCallbacks(lookAgain)
    }

    /** The list is on screen, with every change up to [seq]. */
    fun saw(seq:Long) {
        if (house==null || !active || seq<=saw) return
        saw=seq
        prefs.edit().putLong(READ+house,seq).apply()
        lookSoon()
    }
    /** Changes come in bursts, and one answer covers them all. */
    private fun lookSoon(wait:Long=500L) {
        main.removeCallbacks(lookAgain)
        if (active && !deaf) main.postDelayed(lookAgain,wait+(0L..1000L).random())
    }
    private fun awaiting() = awaitingEyes(app.items,app.authors,uid,seen)
    private fun askWhoSaw(share:Boolean?=null) {
        val current=house ?: return
        val upto=saw
        val epoch=generation
        network.execute {
            val answer=runCatching { askSeen(current,upto,share) }
            main.post {
                if (app.isDestroyed || house!=current) return@post
                answer.onSuccess {
                    seen=Seen.from(it)
                    // Only news for the others when this phone got further.
                    if (upto>told && seen?.sharing==true && epoch==generation && present.any { id -> id!=uid }) socket?.sayLooked(current)
                    told=maxOf(told,upto)
                }.onFailure {
                    // "seen" is an extra. It stays quiet and tries again the next time the app opens.
                    if (it is AccountError) deaf=true
                    if (share!=null) { seen=seen?.copy(sharing=!share); message="couldn't save that. try again." }
                }
            }
        }
    }
    /** Works both ways: without sharing, this phone doesn't learn what others have seen either. */
    fun shareSeen(on:Boolean) {
        seen=Seen(on)
        askWhoSaw(on)
    }

    override var lists by mutableStateOf(summaries(prefs.getString("lists",null) ?: "[]",app.personalName,app.privateLists()))
        private set
    /** The open list: a shared one, a private one, or null for the personal list. */
    private val open get() = house ?: privateIn(file)
    override val activeList get() = open.let { id -> lists.firstOrNull { it.id==id }
        ?: ListSummary(id,"shared list",false,ownerId) }

    private fun activeName(id:String) = lists.firstOrNull { it.id==id }?.name ?: "the list"

    override fun selectList(id:String?) {
        if (!busy && !app.inventoryBusy && lists.any { it.id==id }) switch(id,false)
    }
    /** Opens the list of a tapped notification, waiting out a save or request already under way. */
    fun open(id:String?,tries:Int=20) {
        if (app.isDestroyed || open==id) return
        if (busy || app.inventoryBusy) {
            if (tries>0) main.postDelayed({ open(id,tries-1) },250)
        } else selectList(id)
    }
    override fun createList(name:String,temporary:Boolean) = named("create",name,temporary)
    override fun renameList(name:String) {
        if (house!=null) return named("rename",name,false)
        val clean=name.trim()
        if (validateListName(clean)!=null) { message="use 1–48 characters"; return }
        val own=open
        if (own==null) app.personalName=clean else app.savePrivateLists(app.privateLists().map { if (it.id==own) it.copy(name=clean) else it })
        lists=lists.map { if (it.id==own) it.copy(name=clean) else it }
    }
    override fun createPrivate(name:String,temporary:Boolean) {
        if (busy || app.inventoryBusy) return
        val clean=name.trim()
        if (validateListName(clean)!=null) { message="use 1–48 characters"; return }
        val list=newPrivateList(clean,temporary)
        app.savePrivateLists(app.privateLists()+list)
        reloadPrivate()
        switch(list.id,false)
    }
    /** A restore may have brought some back. */
    fun reloadPrivate() {
        val counts=lists.associate { it.id to it.unchecked }
        lists=lists.take(1)+app.privateLists().map { it.copy(unchecked=counts[it.id]) }+lists.filter { it.shared }
    }
    private fun deletePrivate(id:String) {
        if (busy || app.inventoryBusy) return
        app.savePrivateLists(app.privateLists().filterNot { it.id==id })
        reloadPrivate()
        switch(null,false)
        // Behind every write to it that is still waiting.
        discard(listOf(listFile(id,null)))
    }
    private fun named(command:String,name:String,temporary:Boolean) {
        val clean=name.trim()
        if (clean.length !in 1..48 || clean.any { it.isISOControl() }) {
            message="use 1–48 characters"
            return
        }
        request(command,null,"",JSONObject().put("name",clean).put("temporary",temporary))
    }
    override fun deleteList() { privateIn(file)?.let { return deletePrivate(it) }; if (owner) run("drop_list") }
    override fun dismissInvite() {
        invite=""
        prefs.edit().remove("pendingInvite").apply()
        app.intent.data=null
    }
    override fun acceptInvite(linkOrCode:String) {
        val code=inviteCode(linkOrCode) ?: run { message="invalid invitation"; return }
        invite=code
        prefs.edit().putString("pendingInvite",code).apply()
        if (uid!=null) run("join",code) else message=SIGN_IN_TO_JOIN
    }
    fun link(intent: Intent) {
        offer(inviteLink(intent) ?: return)
        intent.data=null
    }
    /** Finds out what the invite opens. Joining works without it, so only a link that has ended stops anything. */
    fun look() {
        val code=invite
        if (!configured || code.isBlank()) return
        card=null
        cardState=InviteState.Loading
        network.execute {
            val found=runCatching { api.card(code) }
            main.post {
                if (app.isDestroyed || invite!=code) return@post
                found.onSuccess {
                    card=it
                    cardState=if (it==null) InviteState.Ended else InviteState.Ready
                    // Already on it, from another phone or before this one kept track. The server then only opens the list.
                    if (it?.list!=null && !busy) run("join",code)
                }.onFailure { cardState=if (it is AccountError) InviteState.Ready else InviteState.Offline }
            }
        }
    }
    /** Shares the link of the open list. [name] is who it says it is from. */
    fun invite(name:String) {
        app.inviteName=name
        request("invite",null,"",JSONObject().put("group",true),name)
    }
    fun renameInvites(name:String) {
        app.inviteName=name
        val list=house ?: return
        network.execute {
            val saved=runCatching { api.inviteFrom(list,name) }
            if (saved.isFailure) main.post { if (!app.isDestroyed) message="could not complete request · try again" }
        }
    }
    /** Signs in with a Gmail address that Google confirms on this phone. */
    fun gmail() {
        if (busy || !configured) return
        busy=true
        message=""
        network.execute {
            val nonce=runCatching { api.gmailNonce() }
            main.post {
                if (app.isDestroyed) return@post
                fun failed(why:String) { busy=false; message=why }
                nonce.onFailure { failed(if (it is AccountError) GMAIL_FAILED else "connection unavailable · retry") }.onSuccess {
                    askGmail(app,it) { answer ->
                        if (app.isDestroyed) return@askGmail
                        answer.onFailure { failed(GMAIL_FAILED) }.onSuccess { given ->
                            busy=false
                            if (given!=null) run("gmail",given)
                        }
                    }
                }
            }
        }
    }
    fun offer(code: String) {
        // Someone already on the list has nothing to join, so the link just opens it.
        joinedList(app,code)?.let {
            if (invite==code) dismissInvite()
            if (house==it) app.say("you're already on this list.") else open(it)
            return
        }
        invite=code
        arrived=code
        prefs.edit().putString("pendingInvite",code).apply()
    }

    private fun cacheNames(user:String?) = app.databaseList().filter {
        user!=null && it.startsWith("shared-$user-") && it.endsWith(".db")
    }
    private fun discard(files:List<String>) {
        Memory.queue.execute { files.forEach { app.deleteDatabase(it) }; PlanAlarms.changed(app) }
    }
    /** Shared lists leave this phone with the account. The others stay, also the one that is open. */
    fun signedOut() { MealDrafts.clear(app.applicationContext); switch(privateIn(file),true) }
    private fun switch(next:String?, clear:Boolean) {
        val oldFile=file
        val before=open
        val shared=next.takeUnless(::isPrivate)
        val editor=prefs.edit()
        if (clear) {
            discard(cacheNames(uid))
            app.cloud.signedOut()
            editor.clear()
            lists=summaries("[]",app.personalName,app.privateLists())
            uid=null
            names=emptyMap()
            emailSent=false
            codeEmail=""
            codeSentAt=0
            invite=""
        }
        editor.putString("house",shared).putString("file",next?.let { listFile(it,uid) }).commit()
        if (clear) PlanAlarms.changed(app)
        if (before==next && !clear) return
        house=shared
        members=emptyList()
        lastChange=emptyMap()
        seen=null
        saw=0
        told=0
        linkOn=false
        ownerId=activeList.ownerId
        disconnect()
        if (file!=oldFile) {
            app.intent.data=null
            app.backup.leave()
            ListHandoff.arriving=true
            app.recreate()
        }
    }

    internal fun remember(people:List<Pair<String,String>>) {
        val known=names+people.filter { it.second.isNotBlank() }
        if (known==names) return
        names=known
        prefs.edit().putString("names",JSONObject(known).toString()).apply()
    }

    /** Members come in the order they joined. Kept for when they can't be loaded, so nobody is called something else offline. */
    private val symbols by derivedStateOf {
        if (members.isNotEmpty()) symbols(members.map { (id,name) -> id to name.ifBlank { id } },names)
        else prefs.getString("symbols:$house",null)?.let { saved -> JSONObject(saved).run { keys().asSequence().associateWith(::getString) } }.orEmpty()
    }
    /** Two letters that stand for someone. When someone leaves, whoever wanted the same letters after them can get those. */
    fun symbol(id:String):String = symbols[id] ?: symbols(listOf(id to names[id].orEmpty())).getValue(id)

    /** Who added an item, or null when it was you or the names are still loading. */
    fun adder(author:String?):Adder? = when {
        author==null || author==uid -> null
        author==GUEST -> Adder("?","someone with the link")
        author in names -> Adder(symbol(author),names.getValue(author))
        members.isEmpty() -> null
        else -> Adder("?","someone who left")
    }

    /** Who is getting an item, in the words of the list. Null when nobody is, also when whoever said so has left. */
    fun getter(holder:ClaimHolder?):Adder? {
        if (holder == null) return null
        if (holder.isGuest) {
            val clean = validGuestName(holder.name)
            return if (clean != null) Adder(clean.first().uppercase(), clean, spoken="$clean, from the link")
            else Adder("?", "someone", spoken="someone with the link")
        }
        return getter(holder.member)
    }

    /** Who is getting an item, in the words of the list. Null when nobody is, also when whoever said so has left. */
    fun getter(by:String?):Adder? = when {
        by==null -> null
        // The same tile as on everyone else's phone. Until the names are there, there are no letters to show.
        by==uid -> Adder(if (by in names) symbol(by) else "you","you",isYou=true)
        // Browser guests have no name yet.
        by==GUEST -> Adder("?","someone")
        members.isNotEmpty() && members.none { it.first==by } -> null
        else -> names[by]?.let { Adder(symbol(by),it) } ?: Adder("?","someone")
    }

    fun run(command:String,arg:String?=null,email:String="") {
        if (command=="create") return createList("shared list",false)
        request(command,arg,email,JSONObject())
    }

    private fun request(command:String,arg:String?,email:String,options:JSONObject,from:String?=null) {
        if (busy || !configured) return
        busy=true
        message=""
        val current=house
        val local=file
        val user=uid
        network.execute {
            val result=runCatching {
                if (command in listOf("leave","drop_list","delete","logout")) {
                    val files=if (command=="logout" || command=="delete") cacheNames(user) else listOf(local)
                    if (files.any { path -> Memory(app.applicationContext,path).use { it.writableDatabase.release(); it.readableDatabase.pending().length()>0 } }) {
                        main.post { sync() }
                        throw AccountError("sync pending changes first")
                    }
                }
                when(command) {
                    "otp" -> { api.otp(email); JSONObject() }
                    "verify" -> {
                        api.verify(email,arg!!.trim())
                        api.rpc("status",null)
                    }
                    "gmail" -> {
                        api.gmail(arg!!)
                        api.rpc("status",null)
                    }
                    "logout" -> { push.forget(api); api.logout(); JSONObject() }
                    // One link for the whole group. The server gives the same one each time until it is turned off.
                    else -> api.rpc(command,current,arg,options=options).also {
                        // The link works without a name, so a failure here must not hold it back.
                        if (command=="invite" && from!=null && current!=null) runCatching { api.inviteFrom(current,from) }
                    }
                }
            }
            main.post {
                busy=false
                if (app.isDestroyed || file!=local) return@post
                result.onFailure {
                    if ((command=="verify" || command=="gmail") && prefs.getString("uid",null)!=null)
                        uid=prefs.getString("uid",null)
                    message=(it as? AccountError)?.display ?: "connection unavailable · retry"
                    if (command=="status") offline=true
                }.onSuccess { response ->
                    if (command=="otp") { emailSent=true; codeEmail=email; codeSentAt=System.currentTimeMillis(); message=OTP_SENT_MESSAGE; return@onSuccess }
                    if (command=="delete") app.sharing.stop()
                    if (command=="logout" || command=="delete") { signedOut(); return@onSuccess }
                    uid=prefs.getString("uid",null)
                    val directory=response.optJSONArray("lists")
                    if (directory==null) { message="refresh lists"; return@onSuccess }
                    offline=false
                    val counts=lists.associate { it.id to it.unchecked }
                    lists=summaries(directory.toString(),app.personalName,app.privateLists()).map { it.copy(unchecked=counts[it.id]) }
                    prefs.edit().putString("lists",directory.toString()).apply()
                    val allowed=lists.map { "shared-$uid-${it.id}.db" }.toSet()
                    discard(cacheNames(uid).filterNot { it in allowed })
                    val next=response.optString("house").ifEmpty { null }
                    ownerId=response.optString("owner").ifEmpty { null }
                    members=response.optJSONArray("members")?.objects().orEmpty().map {
                        it.getString("id") to it.getString("name")
                    }
                    linkOn=response.optBoolean("link")
                    remember(members)
                    // For when the app is closed: what someone who left was getting still needs someone.
                    if (next!=null) prefs.edit().putStringSet("members:$next",members.mapTo(HashSet()) { it.first }).apply()
                    prefs.edit().putString("symbols:$house",JSONObject(symbols).toString()).apply()
                    if (command=="join") {
                        if (next!=null) {
                            prefs.edit().putString(LINK+arg,next).apply()
                            val opens=next!=house
                            val said=if (card?.list==null) "you joined ${activeName(next)}." else "you're already on this list."
                            if (opens) ListHandoff.said=said else app.say(said)
                        }
                        dismissInvite()
                    }
                    if (command=="invite" && !response.isNull("invite")) {
                        val token=response.getString("invite")
                        prefs.edit().putString(LINK+token,current).apply()
                        val text=inviteText(token,activeList.name,linkOn)
                        val send=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text)
                        app.startActivity(Intent.createChooser(send,"invite"))
                    }
                    // The server only knows about shared lists.
                    if ((command=="leave" || command=="drop_list") && current!=null) MealDrafts.remove(app.applicationContext,current)
                    switch(next ?: privateIn(file),false)
                    if (next==current) {
                        refreshInactive()
                        refreshActivity()
                        if (lists.any { it.shared }) push.register(api,network)
                    }
                }
            }
        }
    }

    private fun refreshActivity() {
        if (house==null) return
        val local=file
        Memory.queue.execute {
            val seen=runCatching { Memory(app.applicationContext,local).use { it.readableDatabase.lastChanges() } }
                .getOrNull() ?: return@execute
            main.post { if (!app.isDestroyed && local==file) lastChange=seen }
        }
    }

    private fun refreshInactive() {
        val user=uid
        val current=open
        val snapshot=lists
        val epoch=generation
        val now=android.os.SystemClock.elapsedRealtime()
        val refresh=lastRefresh==0L || now-lastRefresh>60000
        if (refresh) lastRefresh=now
        snapshot.forEach { entry ->
            val id=entry.id
            val path=listFile(id,user)
            fun count() {
                Memory.queue.execute {
                    val n=runCatching { Memory(app.applicationContext,path).use {
                        val db=it.readableDatabase
                        (if (isSharedFile(path)) db.chatList() else ChatList()).open(db.listItems())
                    } }.getOrNull() ?: return@execute
                    main.post { if (generation==epoch && uid==user)
                        lists=lists.map { if (it.id==id) it.copy(unchecked=n) else it } }
                }
            }
            if (!refresh || !entry.shared || id==current) { count(); return@forEach }
            network.execute {
                if (prefs.getString("uid",null)!=user || file!=app.listFile || app.isDestroyed) return@execute
                runCatching {
                    Memory(app.applicationContext,path).use {
                        val db=it.writableDatabase
                        do {
                            if (file!=app.listFile || app.isDestroyed) return@use
                            val response=api.rpc("sync",id,after=db.cursor(),ops=db.pending())
                            if (!response.has("house")) {
                                main.post { if (generation==epoch && !busy) run("status") }
                                return@use
                            }
                            db.beginTransaction()
                            try {
                                db.receive(response.getJSONArray("changes"))
                                db.setTransactionSuccessful()
                            } finally { db.endTransaction() }
                        } while (db.cursor()<response.getLong("revision") || db.pending().length()>0)
                        count()
                    }
                }
            }
        }
    }

    fun sync() {
        if (file!=app.listFile) return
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
                    val response=askSync(current,cursor,pending)
                    if (response.has("house") && socket==null && epoch==generation) {
                        val onPresent: (Set<String>) -> Unit = { main.post { if (generation==epoch) {
                            // Someone who just opened the list needs a moment before they have seen it.
                            if ((it-present).isNotEmpty() && awaiting()) lookSoon(3000L)
                            present=it
                            if (typingState.onPresence(it)) {
                                typingNow = if (seen?.sharing == true) typingState.active else emptyList()
                                scheduleTypingExpiry()
                            }
                        } } }
                        val onLooked: () -> Unit = { main.post { if (generation==epoch && awaiting()) lookSoon() } }
                        val onChanged: () -> Unit = { main.post { if (generation==epoch) { sync(); if (!busy) run("status") } } }
                        val onLost: () -> Unit = { main.post { if (generation==epoch) { disconnect(); reconnect() } } }
                        val ws = listen(current, prefs.getString("uid",null).orEmpty(), onPresent, onLooked, onChanged, onLost) { payload ->
                            main.post { if (generation==epoch) receiveTyping(payload) }
                        }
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
                        discard(listOf(local))
                        house?.let { MealDrafts.remove(app.applicationContext, it) }
                        switch(null,false)
                    } else {
                        val changes=response.getJSONArray("changes")
                        for (i in 0 until changes.length()) {
                            changes.optJSONObject(i)?.optString("actor")?.takeIf { it.isNotEmpty() }?.let(::typingArrivedMessage)
                        }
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
                                    if (liveFrom==null && !more) liveFrom=response.getLong("revision")
                                    if (list!=null) app.remote(list,revision)
                                    else if (changes.length()>0) app.sent()
                                    if (seen==null || saw>told || awaiting()) lookSoon()
                                    val repeat=again || more
                                    again=false
                                    if (opening && !more) {
                                        opening=false
                                        missed=left?.let { it to response.getLong("revision") }
                                    }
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
