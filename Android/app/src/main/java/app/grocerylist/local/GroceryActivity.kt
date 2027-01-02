package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.location.LocationManager
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

internal data class StoreMatch(val label: String, val latitude: Double, val longitude: Double)

private const val NOTIFICATIONS_HINT = "allow notifications in android settings."
private const val PRECISE_HINT = "allow precise location in android settings."
private const val PRECISE_SETTINGS_HINT = "turn on precise location in android settings."

/** The restock visit belongs to a list change, not to turning the phone. */
internal fun restoredVisitStart(state: android.os.Bundle, arriving: Boolean): Long? =
    state.getLong("started").takeIf { it > 0 && !arriving }

class GroceryActivity : ComponentActivity() {
    internal lateinit var listFile: String
        private set
    internal val household by lazy { Household(this) }
    /** The messages of a shared list. */
    internal val talk by lazy { Talk(this) }
    /** A meal being planned on this phone only, behind plan_meal. */
    internal val plans by lazy { Plans(this) }
    internal val sharing by lazy { Sharing.of(this) }
    private val data by lazy { GroceryData(this) }
    private val reminders by lazy { Reminders(this) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    internal var items by mutableStateOf<List<Item>>(emptyList())
        private set
    internal var stores by mutableStateOf<List<Store>>(emptyList())
        private set
    internal var status by mutableStateOf("")
        private set
    internal var canUndo by mutableStateOf(false)
        private set
    internal var saving by mutableStateOf(false)
        private set

    internal var matches by mutableStateOf<List<StoreMatch>>(emptyList())
        private set

    internal var walkthroughSeen by mutableStateOf(true)
        private set
    internal var preciseEnabled by mutableStateOf(false)
        private set
    internal var backgroundEnabled by mutableStateOf(false)
        private set
    internal var alertsEnabled by mutableStateOf(false)
        private set
    internal var oneTimeStore by mutableStateOf<Store?>(null)
        private set
    internal var discoveryResults by mutableStateOf<List<NearbyStore>>(emptyList())
        private set
    internal var discovering by mutableStateOf(false)
        private set
    internal var discoveryMessage by mutableStateOf("")
        private set
    internal var discoveryItemCount by mutableIntStateOf(0)
        private set
    private var pendingNearby = false
    private var stopObservingOneTimeStore: (() -> Unit)? = null
    private var discoveryLocationRequest: CancellationTokenSource? = null
    /** This activity replaced another one to open a different list. */
    internal var arriving = false
        private set
    /** What comes in on the first screen: all of it, only the part that differs between lists, or nothing after a rotation. */
    internal enum class Opening { App, List, Nothing }
    internal var opening = Opening.Nothing
        private set
    private var drawable = false
    /** The launch screen stays until the list can be drawn, then fades out where it is. */
    private fun launchCalmly() {
        val decor = window.decorView
        decor.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (drawable) decor.viewTreeObserver.removeOnPreDrawListener(this)
                return drawable
            }
        })
        decor.postDelayed({ drawable = true; decor.invalidate() }, 2_000)
        if (android.os.Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { splash ->
            splash.animate().alpha(0f).setDuration(GOING.toLong()).withEndAction(splash::remove).start()
        }
    }
    /** Lets go of the previous list's picture once the screen has drawn over it. */
    internal fun arrived() {
        arriving = false
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
    }
    internal var openListSignal by mutableStateOf(0)
        private set
    private var priorityRequestPending = false

    private var requestLocationAfterNotifications = false

    internal fun finishWalkthrough() {
        walkthroughSeen = true
        getPreferences(MODE_PRIVATE).edit().putBoolean("walkthroughSeen", true).apply()
    }

    private var addedIds = emptySet<String>()
    /** Added on this phone, by the last change made here. */
    internal fun justAdded(id: String) = id in addedIds || talk.justSaid(id)
    private var pendingName: String? = null
    private var locationRequest: CancellationTokenSource? = null
    private var registered = emptySet<String>()

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val name = pendingName
        val nearby = pendingNearby
        pendingName = null
        pendingNearby = false
        refreshReminderPermissions()
        if (nearby) {
            if (allowed(ACCESS_FINE_LOCATION) || allowed(ACCESS_COARSE_LOCATION)) locateForDiscovery()
            else finishDiscovery("allow location in android settings, or search a city or zip.")
        } else if (preciseEnabled) {
            if (name != null) locateStore(name)
        } else status = PRECISE_HINT
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshReminderPermissions()
        if (!granted) status = NOTIFICATIONS_HINT
        if (requestLocationAfterNotifications) {
            requestLocationAfterNotifications = false
            requestPreciseLocation()
        }
    }

    private val systemDictation = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == RESULT_OK && text != null) add(text, spoken = true)
    }

    /** What is still asked before the list. Everything answered is remembered, so nobody is asked twice. */
    internal var setup by mutableStateOf(Setup.Done)
        private set
    /** Play is being asked whether an invite brought this install. */
    internal var seekingInvite by mutableStateOf(false)
        private set
    /** The list someone just joined, said on the setup that follows. */
    internal var joined = ""
        private set
    /** Android's prompts are on screen. */
    internal var askingSetup by mutableStateOf(false)
        private set
    internal var missingPermissions by mutableStateOf<List<Permission>>(emptyList())
        private set
    private val uiPrefs by lazy { getSharedPreferences("grocery_ui", MODE_PRIVATE) }

    private fun refreshSetup() {
        // The phone's own dictation needs no permission from this app, and older phones allow notifications by default.
        missingPermissions = listOfNotNull(
            Permission.Microphone.takeIf { BuildConfig.VOICE_URL.isNotEmpty() && !allowed(RECORD_AUDIO) },
            Permission.Notifications.takeIf { Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS) },
            Permission.Location.takeIf { !allowed(ACCESS_FINE_LOCATION) }
        )
        val reached = Setup.entries[uiPrefs.getInt("setup", 0).coerceIn(Setup.entries.indices)]
        setup = setupStep(reached, missingPermissions.isNotEmpty(), allowed(ACCESS_FINE_LOCATION), allowed(ACCESS_BACKGROUND_LOCATION))
        if (setup != reached) uiPrefs.edit().putInt("setup", setup.ordinal).apply()
    }

    private fun setupReached(step: Setup) {
        uiPrefs.edit().putInt("setup", step.ordinal).apply()
        refreshReminderPermissions()
        registerSavedStores()
        refreshSetup()
    }

    private val setupPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        askingSetup = false
        // Empty means Android closed its prompts without an answer, so the button can be pressed again.
        if (answers.isEmpty()) return@registerForActivityResult
        getPreferences(MODE_PRIVATE).edit().apply {
            if (POST_NOTIFICATIONS in answers) putBoolean("asked", true)
            if (ACCESS_FINE_LOCATION in answers) putBoolean("askedPrecise", true)
        }.apply()
        setupReached(Setup.Background)
    }

    private val setupBackground = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        askingSetup = false
        setupReached(Setup.Done)
    }

    internal fun continueSetup() {
        if (askingSetup) return
        askingSetup = true
        if (setup == Setup.Background) return setupBackground.launch(ACCESS_BACKGROUND_LOCATION)
        setupPermissions.launch(missingPermissions.flatMap {
            when (it) {
                Permission.Microphone -> listOf(RECORD_AUDIO)
                Permission.Notifications -> listOf(POST_NOTIFICATIONS)
                Permission.Location -> listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
            }
        }.toTypedArray())
    }

    internal fun skipBackground() = setupReached(Setup.Done)

    /** What this phone calls the choice, in its own language. */
    internal val allTheTime: String get() =
        
        (if (Build.VERSION.SDK_INT >= 30) packageManager.backgroundPermissionOptionLabel.toString().lowercase() else "").ifBlank { "allow all the time" }

    /** Android makes this name from the app id and the code's package. Kept the same whatever the id is. */
    override fun getPreferences(mode: Int): android.content.SharedPreferences = getSharedPreferences("GroceryActivity", mode)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The legacy starting window also sets the activity background, even on recreation.
        if (savedInstanceState != null || ListHandoff.arriving) window.setBackgroundDrawableResource(android.R.color.black)
        Flags.start(applicationContext)
        Feel.init(this)
        // The app is black whatever the phone's theme is, so the clock and Android's own buttons are always light.
        val black = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(black, black)
        val pictured = ListHandoff.shot != null
        ListHandoff.shot?.let { if (it.width == resources.displayMetrics.widthPixels) window.setBackgroundDrawable(BitmapDrawable(resources, it)) }
        ListHandoff.shot = null
        arriving = ListHandoff.arriving
        ListHandoff.arriving = false
        opening = if (arriving && pictured) Opening.List else if (arriving || savedInstanceState == null) Opening.App else Opening.Nothing
        if (savedInstanceState == null) launchCalmly()
        savedInstanceState?.let { restoredVisitStart(it, arriving) }?.let { started = it }
        pendingName = savedInstanceState?.getString("pendingName")
        pendingNearby = savedInstanceState?.getBoolean("pendingNearby") == true
        requestLocationAfterNotifications = savedInstanceState?.getBoolean("locationAfterNotifications") == true
        if (savedInstanceState != null) talk.restore(savedInstanceState)
        walkthroughSeen = getPreferences(MODE_PRIVATE).getBoolean("walkthroughSeen", false)
        priorityRequestPending = savedInstanceState?.getBoolean("priorityRequestPending") == true
        val alerted = if (savedInstanceState==null) sharedListId(intent) else null
        if (alerted!=null) {
            openSharedList(this, alerted)
            intent.data = null
        }
        // Before the list is read, so a link to a list this account is on starts on that list.
        if (savedInstanceState==null) inviteLink(intent)?.let { joinedList(this, it) }?.let { openSharedList(this, it) }
        refreshSetup()
        listFile=Memory.activeFile(this)
        household.link(intent)
        if (intent.action == OPEN_ARRIVAL_LIST || alerted!=null) openedFromAlert()

        historyNotice = !getPreferences(MODE_PRIVATE).getBoolean("historyNoticeSeen", false)
        // Set first, because the answer can come before the call returns.
        seekingInvite = true
        val asked = findReferredInvite(this) {
            runOnUiThread {
                seekingInvite = false
                if (it != null && !isDestroyed && household.invite.isBlank()) household.offer(it)
            }
        }
        // Play normally answers at once. If it doesn't, nobody waits for it.
        if (!asked) seekingInvite = false else if (seekingInvite) window.decorView.postDelayed({ seekingInvite = false }, 1_500)
        if (ListHandoff.said.isNotEmpty()) {
            if (setup == Setup.Done) say(ListHandoff.said) else joined = ListHandoff.said
            ListHandoff.said = ""
        }
        stores = data.stores
        oneTimeStore = data.oneTimeStore
        stopObservingOneTimeStore = data.observeOneTimeStore { oneTimeStore = it }
        Memory.queue.execute {
            val initial = data.items
            // Also on an empty list: reading the words for the first time takes longest, and shouldn't wait for the first item.
            guess(initial + Item("milk"))
            runOnUiThread {
                if (isDestroyed || listFile!=Memory.activeFile(this)) return@runOnUiThread
                items = initial
                if (!walkthroughSeen && (items.isNotEmpty() || stores.isNotEmpty())) finishWalkthrough()
                setContent { androidx.compose.runtime.key(listFile) { GroceryScreen(this) } }
                drawable = true
                refreshMemory()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        household.link(intent)
        val alerted = sharedListId(intent)
        if (intent.action == OPEN_ARRIVAL_LIST || alerted!=null) openedFromAlert()
        if (alerted!=null) {
            intent.data = null
            household.open(alerted)
        }
    }

    private fun openedFromAlert() {
        finishWalkthrough()
        nearStore = intent.getStringExtra(NEAR_NAME)?.let {
            Triple(it, intent.getStringExtra(NEAR_TEXT).orEmpty(), intent.getStringExtra(NEAR_CREDIT).orEmpty())
        }
        openListSignal++
    }

    override fun onResume() {
        super.onResume()
        household.resume()
        sharing.flush()
        if (priorityRequestPending) {
            priorityRequestPending = false
            reminders.allowPriority()
        }
        refreshReminderPermissions()
        // Permissions can change in Android's settings while a setup screen is open.
        askingSetup = false
        refreshSetup()
        if (backup.stale) reloadPersonal() else if (!saveBusy) refreshMemory()
        registerSavedStores()
        noticing = nearby.enabled
        mutedStores = nearby.muted.size
        nearby.refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingName", pendingName)
        outState.putBoolean("pendingNearby", pendingNearby)
        outState.putBoolean("priorityRequestPending", priorityRequestPending)
        outState.putBoolean("locationAfterNotifications", requestLocationAfterNotifications)
        if (isChangingConfigurations) { talk.save(outState); outState.putLong("started", started) }
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        stopListening()
        household.pause(isChangingConfigurations)
        if (!isChangingConfigurations) talk.forget()
        nearby.refresh() // the list may now need another kind of store
        CloudBackup.schedule(applicationContext)
        super.onStop()
    }

    override fun onDestroy() {
        locationRequest?.cancel()
        discoveryLocationRequest?.cancel()
        stopObservingOneTimeStore?.invoke()
        currentVoice?.cancelled=true
        talk.forget()
        super.onDestroy()
    }

    internal var historyNotice by mutableStateOf(false)
        private set
    internal var suggestions by mutableStateOf(emptyList<Nudge>())
        private set
    internal var revision = 0
    internal fun remote(value:List<Item>, expected:Int) {
        if (revision!=expected) {
            val latest=revision
            Memory.queue.execute {
                val fresh=data.items
                guess(fresh)
                runOnUiThread { if (!isDestroyed) remote(fresh,latest) }
            }
            return
        }
        items=value
        trip=null
        replaced=replaced.filter { old -> value.any { it.id==old.id } }
        canUndo=value.any { it.id in addedIds }
        refreshMemory()
    }

    internal val nearby by lazy { Nearby(this) }
    internal var noticing by mutableStateOf(false)
        private set
    internal var mutedStores by mutableStateOf(0)
        private set
    /** Name, likely items and data credit from a tapped nearby alert. */
    internal var nearStore by mutableStateOf<Triple<String, String, String>?>(null)
        private set
    internal fun noticeStores(on: Boolean) {
        nearby.enabled = on
        noticing = nearby.enabled
        if (!on) return
        if (!alertsEnabled || !preciseEnabled) enableReminders() else nearby.refresh()
    }
    internal fun unmuteStores() { nearby.unmuteAll(); mutedStores = 0 }
    internal fun dismissNearStore() { nearStore = null; intent.removeExtra(NEAR_NAME) }

    internal val backup by viewModels<BackupModel>()
    internal val cloud by viewModels<CloudModel>()

    private var reloading = false
    /** Shows personal rows written by a restore, then lets home items change again. Shared lists are unaffected. */
    internal fun reloadPersonal() {
        stores = data.stores
        registerSavedStores()
        household.reloadPrivate()
        if (isSharedFile(listFile)) return backup.reloaded()
        val file = listFile
        if (reloading) return
        reloading = true
        val request = ++revision
        Memory.queue.execute {
            val fresh = runCatching { Memory(applicationContext, file).use { it.readableDatabase.run { listItems() to inventory() } } }
            runOnUiThread {
                reloading = false
                if (isDestroyed || listFile != Memory.activeFile(this)) return@runOnUiThread
                // A list edit made meanwhile is already saved. Read again so the screen has both.
                if (request != revision) return@runOnUiThread reloadPersonal()
                fresh.onSuccess { (list, home) ->
                    items = list
                    stock = home
                    trip = null
                    canUndo = list.any { it.id in addedIds }
                    backup.reloaded()
                    refreshMemory()
                }.onFailure { status = "couldn't show the restored list. reopen wingding." }
            }
        }
    }

    internal fun importPersonal(preview:PersonalImportPreview) {
        val target=Memory.activeFile(this)
        if (!isSharedFile(target) || preview.file!=target) return
        saveBusy=true
        val expected=revision
        Memory.queue.execute {
            val result=runCatching {
                val payload=JSONObject(preview.payload)
                Memory(applicationContext,target).use {
                    val db=it.writableDatabase
                    db.beginTransaction()
                    try {
                        check(db.importVersion()==preview.version)
                        db.enqueue(payload)
                        db.rebuild()
                        val fresh=db.listItems()
                        db.setTransactionSuccessful()
                        fresh
                    } finally { db.endTransaction() }
                }
            }
            runOnUiThread {
                if (!isDestroyed && target==Memory.activeFile(this)) {
                    saveBusy=false
                    result.onSuccess { remote(it,expected); household.sync(); household.message="personal items copied" }
                        .onFailure { household.message="the list changed. try copying again." }
                }
            }
        }
    }

    internal var stock by mutableStateOf(emptyList<Stock>())
        private set
    /** Guessed rooms by item name. Filled away from the screen, because a name nobody knows takes a moment. */
    private val guesses = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun guess(rows: List<Item>) = rows.forEach { row -> guesses.getOrPut(row.name) { roomFor(row.name) } }
    /** Where an item is kept at home, or most likely will be. */
    internal fun roomOf(name: String) = stock.of(name)?.room ?: guesses.getOrPut(name) { roomFor(name) }
    /** Ids of home items copied in from a personal list and not used in this one yet. */
    internal var copied by mutableStateOf(emptySet<String>())
        private set
    /** Who added each item of a shared list, by item id. */
    internal var authors by mutableStateOf(emptyMap<String,Added>())
        private set
    /** The chat in a shared list, and the shopping list made from it. */
    internal var chat by mutableStateOf(ChatList())
        private set
    /** Who is getting which item, by item id. */
    internal var getters by mutableStateOf(emptyMap<String,String>())
        private set
    /** Full claim holders (including browser guest id & name) by item id. */
    internal var claimHolders by mutableStateOf(emptyMap<String,ClaimHolder>())
        private set
    /** How many things someone is getting, also those in the cart. */
    internal fun getting(id: String) = items.count { getters[it.id] == id }
    /** Lines that only say who is getting something else on the list. */
    internal var claimLines by mutableStateOf(emptySet<String>())
        private set
    /** Puts your name on an item, or takes it off. Everyone on the list sees it. */
    internal fun claim(item: Item, on: Boolean) {
        val me = household.uid
        if (household.house == null || me == null || item !in items) return
        update(items, listOf(Change(item, if (on) "claim" else "unclaim", "manual")))
        chat = chat.tapped(item, on, me)
        getters = if (on) getters + (item.id to me) else getters - item.id
        claimHolders = if (on) claimHolders + (item.id to ClaimHolder(member = me)) else claimHolders - item.id
        if (on) Feel.claim(this, window.decorView)
        say(if (on) "you're getting ${item.name}." else "${item.name} is up for grabs.")
    }
    /** What the chat agreed on and nobody put on the shopping list yet. */
    internal var chatPicks by mutableStateOf(emptyList<ChatPick>())
        private set
    /** Puts [picks] on the shopping list of everyone. The chat stays as it is. */
    internal fun makeList(picks: List<ChatPick>) {
        val list = household.house ?: return
        // It can have arrived from someone else while the preview was open.
        val changes = chat.changes(picks, list, items).filter { new -> items.none { it.id == new.item.id } }
        if (changes.isEmpty()) return
        notItems.remove(picks)
        chatPicks = chatPicks - picks.toSet()
        update(changes.map(Change::item) + items, changes, changes.map { it.item.id }.toSet())
        onList(chat, picks, changes)
        Feel.land(this, window.decorView)
        say(if (changes.size == 1) "${changes[0].item.name} is on the list." else "${changes.size} things are on the list.")
    }
    /** A tap on a word of a message puts it on the list. */
    internal fun putOn(name: String, line: String) {
        if (inventoryBusy) return
        // It can have another name by now: "chips" became "tortilla chips".
        val there = items.firstOrNull { it.id in chat.made && !it.done && (productKey(it.name) == productKey(name) || chat.productOf(it.id) == productKey(name)) }
        if (there != null) say("${there.name} is already on the list.")
        else makeList(listOf(ChatPick(name, listOf(line))))
    }
    /** A tap on a word that is on the list takes it off. The message stays. */
    internal fun takeOff(name: String, line: String) {
        if (inventoryBusy) return
        val item = items.firstOrNull { line in chat.made[it.id].orEmpty() && normalized(it.name) == normalized(name) } ?: return
        delete(item)
        say("${item.name} is off the list.")
    }
    private val notItems by lazy { NotItems(getSharedPreferences("house", MODE_PRIVATE)) }
    /** What was just said not to be items, until something else changes. */
    private var refused by mutableStateOf(emptyList<ChatPick>())
    /** Stops offering [picks]. Only this phone knows, and the chat stays as it is. */
    internal fun notItems(picks: List<ChatPick>) {
        if (picks.isEmpty()) return
        notItems.add(picks)
        refused = picks
        chatPicks = chatPicks - picks.toSet()
        say("ok, not offered again.")
    }
    /** Shows what went on the list at once, not after it is saved. */
    private fun onList(heard: ChatList, picks: List<ChatPick>, changes: List<Change>) {
        chat = heard.with(changes)
        getters = getters + changes.mapNotNull { new ->
            picks.firstOrNull { it.lines == new.from && normalized(it.name) == new.item.name }?.by?.let { new.item.id to it }
        }
    }
    /** The newest change of a shared list that this phone has. */
    internal var latest by mutableLongStateOf(0L)
        private set
    /** Changes made here got their place in the list's history. The list itself is the same. */
    internal fun sent() {
        val file = listFile
        val me = household.uid
        val request = revision
        Memory.queue.execute {
            val (added, rest) = runCatching {
                Memory(applicationContext, file).use {
                    it.readableDatabase.run {
                        (authors() to cursor()) to (said(file, me) to if (isSharedFile(file)) chatList(me) else null)
                    }
                }
            }.getOrNull() ?: return@execute
            runOnUiThread {
                if (isDestroyed || file != listFile || file != Memory.activeFile(this)) return@runOnUiThread
                authors = added.first
                latest = added.second
                // Something said meanwhile isn't in here yet. It is read again once it is saved.
                if (request == revision) {
                    talk.read(rest.first)
                    rest.second?.let { chat = it }
                }
            }
        }
    }
    private var trip by mutableStateOf<Trip?>(null)
    internal val undoTrip get() = trip != null
    private var saveBusy by mutableStateOf(true)
    /** Also true from the start of a restore until its rows are on screen, so nothing acts on the old home list. */
    internal val inventoryBusy get() = saveBusy || (backup.stale && !isSharedFile(listFile))

    internal fun acknowledgeHistory() {
        getPreferences(MODE_PRIVATE).edit().putBoolean("historyNoticeSeen", true).apply()
        historyNotice = false
    }

    internal fun eraseHistory() {
        impressions.clear()
        suggestions = emptyList()
        trip = null
        sharing.dropUnsent()
        refreshMemory {
            delete("events", null, null)
            CloudBackup.replaceCopies(applicationContext)
        }
    }

    /** Only read where it is shown: going through the whole history takes a moment. */
    private fun SQLiteDatabase.said(file: String, me: String?) = if (conversations && isSharedFile(file)) conversation(me) else emptyList()

    private fun refreshMemory(op:JSONObject?=null, held:Boolean=false, write: SQLiteDatabase.() -> Unit = {}) {
        val file=listFile
        if (file!=Memory.activeFile(this)) return
        val temporary=household.activeList.temporary
        val me=household.uid
        val shown = chat to getters
        val request = ++revision
        val open = items.map { normalized(it.name) }.toSet()
        Memory.queue.execute {
            var heard: Pair<ChatList, List<ChatPick>>? = null
            var said = emptyList<ChatMessage>()
            var taken = emptyMap<String,String>() to emptySet<String>()
            var holderMap = emptyMap<String,ClaimHolder>()
            val activeMembers = household.members.mapTo(HashSet()) { it.first }.takeIf { it.isNotEmpty() }
            val result = runCatching {
                Memory(applicationContext,file).use { memory ->
                    val db = memory.writableDatabase
                    db.beginTransaction()
                    try {
                        db.write()
                        if (op!=null && isSharedFile(file)) { db.enqueue(op); if (held) db.hold(op.getString("id")) }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    val copied = db.copied()
                    heard = if (isSharedFile(file)) db.chatList(me).let { it to it.picks(db.listItems(), me) } else ChatList() to emptyList()
                    said = db.said(file, me)
                    heard?.first?.let { chat ->
                        val list = db.listItems()
                        val claims = chat.read(list, me)
                        holderMap = chat.holders(list, me, claims, activeMembers).filterKeys { !chat.exists || it in chat.made }
                        taken = holderMap.mapValues { it.value.key } to chat.claimLines(list, claims)
                    }
                    (db.authors() to db.cursor()) to Triple(db.inventory(), if (temporary) emptyList() else memory.suggestions(open, System.currentTimeMillis(), started, copied.sales), copied.stock)
                }
            }
            val restored = if (result.isFailure) runCatching {
                Memory(applicationContext,file).use { it.readableDatabase.run { Triple(listItems(), inventory(), said(file, me)) } }
            }.getOrNull() else null
            runOnUiThread {
                if (isDestroyed || listFile!=Memory.activeFile(this)) return@runOnUiThread
                if (result.isFailure) {
                    status = "last change wasn't saved. try again."
                    // The undo line makes way for this, so what it held back goes out.
                    talk.settle()
                    deleted = null
                    removedStock = null
                    if (op?.getString("kind") == "buy") sharing.undone(op.getString("id"))
                    if (revision == request && restored != null) {
                        items = restored.first
                        stock = restored.second
                        talk.read(restored.third)
                        chat = shown.first
                        getters = shown.second
                        canUndo = items.any { it.id in addedIds }
                    }
                    trip = null
                }
                if (op!=null && result.isSuccess && file==Memory.activeFile(this)) household.sync()
                if (request == revision) {
                    saveBusy = false
                    result.onSuccess { (added, memory) ->
                        val (home, due, elsewhere) = memory
                        authors = added.first; latest = added.second; stock = home; suggestions = due; copied = elsewhere
                        talk.read(said)
                        heard?.let { chat = it.first; chatPicks = notItems.leftOut(it.second); getters = taken.first; claimHolders = holderMap; claimLines = taken.second }
                    }
                }
            }
        }
    }

    /** Says where a confirmed purchase went. Gone with the next change. */
    internal var moved by mutableStateOf("")
        private set
    internal fun confirmPurchases() {
        if (inventoryBusy || items.none(Item::done)) return
        val batch = Trip(java.util.UUID.randomUUID().toString(), items, stock)
        trip = batch
        refused = emptyList()
        deleted = null
        removedStock = null
        val chat = chatIn(items.map { normalized(it.name) })
        val count = items.count { it.done && normalized(it.name) !in chat }
        checkedId = null
        replaced = emptyList()
        moved = when (count) { 0 -> "cleared."; 1 -> "1 item moved home."; else -> "$count items moved home." }
        saveBusy = true
        items = items.filterNot(Item::done)
        canUndo = false
        val buy=operation("buy").put("id",batch.id).put("rows",JSONArray(batch.before.filter(Item::done).map { it.json() }))
        refreshMemory(buy) { confirm(batch) }
        sharing.bought(batch.id, batch.before.filter(Item::done).map(Item::name))
        sharing.offer()
    }

    /** Leaving the question without tapping share is a no. */
    internal fun leaveSharing() {
        if (sharing.on || sharing.deleting) return
        if (sharing.asking) say("not sharing. change it in settings.")
        sharing.decline()
    }

    /** One line that goes away by itself, for something that worked. */
    internal fun say(text: String) {
        status = text
        window.decorView.postDelayed({ if (status == text) status = "" }, readingTime())
    }
    /** Longer for people who told Android they need more time. */
    internal fun readingTime() = getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        .getRecommendedTimeoutMillis(5_000, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT).toLong()

    /** Purchases saved in the personal list, for someone who shares and may want to add them. */
    internal fun loadPastPurchases(done: (List<PastPurchase>) -> Unit) {
        Memory.queue.execute {
            val history = runCatching { Memory(applicationContext, "memory.db").use { it.readableDatabase.pastPurchases() } }
            runOnUiThread { if (!isDestroyed) done(history.getOrDefault(emptyList())) }
        }
    }

    internal fun correctStock(old: Stock, new: Stock?) {
        if (inventoryBusy || old !in stock) return
        saveBusy = true
        trip = null
        removedStock = if (new == null) old else null
        moved = ""
        val edit=operation("stock").put("stock",old.id)
        if (new!=null) {
            val patch=JSONObject()
            if (old.name!=new.name) patch.put("name",new.name)
            if (old.room!=new.room) patch.putRoom(new.room)
            if (old.level!=new.level) patch.put("level",new.level)
            edit.put("patch",patch)
        }
        refreshMemory(edit) { correct(old, new) }
    }

    internal fun restock(name: String) {
        if (items.none { sameProduct(it.name, name) }) addNames(listOf(name), "home")
    }

    private val impressions = mutableSetOf<String>()
    /** When this visit began. Turning the phone continues it. */
    private var started = System.currentTimeMillis()
    internal fun feedback(rows: List<Nudge>, action: String) {
        val names = rows.filter { it in suggestions }.map { it.name }.distinct()
            .filter { action != "shown" || impressions.add(it) }
            .filter { name -> items.none { sameProduct(it.name, name) } }
        if (names.isEmpty()) return
        if (action != "shown") suggestions = suggestions.filterNot { it.name in names }
        if (action == "accept") addNames(names, "suggestion")
        else {
            val changes = names.map { Change(Item(it), action, "suggestion") }
            Memory.queue.execute {
                runCatching { Memory(applicationContext,listFile).use { it.writableDatabase.recordChanges(changes, System.currentTimeMillis()) } }
                    .onFailure { runOnUiThread { status = "couldn't save that. try again." } }
            }
        }
    }

    internal fun add(text: String, spoken: Boolean = false) {
        val source = when {
            spoken -> "system_voice"
            formattedItems(text) != null -> "formatted"
            else -> "typed"
        }
        // A comma in a message is only a comma. What it asks for is read from the whole of it.
        val words = splitItems(text, spoken)
        val shared = household.house != null
        // The first things said make it a conversation, and they keep their own words too.
        if (shared && !spoken && formattedItems(text) == null && (chat.isConversation(items) || conversations && isChat(text) && words.none(::isJustAProduct))) {
            talk.send(text)
            return
        }
        addNames(words, source)
    }

    private fun addNames(names: List<String>, source: String) {
        if (names.isEmpty()) return
        if (source in spokenSources && conversing) return putHeard(names, source)
        val added = mutableListOf<Item>()
        val list = items.toMutableList()
        val before = mutableListOf<Item>()
        val changes = mutableListOf<Change>()
        val repeats = mutableListOf<String>()
        // "chips" is the answer to "chips?", so in a chat it is not a repeat.
        val talking = household.house != null && chat.isTalk(items)
        for (name in names) {
            // Talk can repeat itself, and what is in the cart already can be wanted again.
            fun same(row: Item) = !talking && !row.done && !isChat(name) && sameProduct(row.name, name)
            val new = added.indexOfFirst(::same)
            val here = list.indexOfFirst(::same)
            // The latest amount counts. No amount leaves the one that is there.
            val counts = productName(name) != normalized(name)
            when {
                new >= 0 -> if (counts) added[new] = added[new].copy(name = name)
                here < 0 -> added += Item(name)
                counts && normalized(list[here].name) != normalized(name) -> {
                    val old = list[here]
                    if (before.none { it.id == old.id }) before += old
                    list[here] = old.copy(name = name)
                    changes += Change(list[here], "edit", source, old.name)
                }
                else -> repeats += list[here].name
            }
        }
        changes.addAll(0, added.map { Change(it, "add", source) })
        if (source == "suggestion") changes.addAll(added.map { Change(it, "accept", source) })
        // Saying "i'll get chicken" is enough to have chicken on the list. One undo takes back both.
        val landing = landing(added, list)
        val asked = landing.changes
        changes += asked
        if (household.house != null) {
            added.forEach { line ->
                changes += chat.claimRowsFor(line, line.name, household.uid, list, asked)
            }
        }
        // In the order they are saved, or the list on screen and the saved one differ and a purchase is refused.
        val all = added + asked.map(Change::item)
        if (changes.isNotEmpty()) update(all + list, changes, all.map(Item::id).toSet(), before)
        landed(landing)
        val now = before.singleOrNull()?.let { old -> list.first { it.id == old.id }.name }
        if (repeats.size == 1) say("${repeats[0]} is already on your list.")
        else if (repeats.isNotEmpty()) say("${repeats.size} are already on your list.")
        else if (now != null && added.isEmpty()) say("changed to $now.")
    }

    /** What new lines put on the shopping list by themselves. */
    internal class Landing(val heard: ChatList, val picks: List<ChatPick>, val changes: List<Change>)
    internal fun landing(lines: List<Item>, list: List<Item>, asMessage: Boolean = false): Landing {
        val house = household.house
        val heard = chat.hearing(lines, asMessage)
        // The answer that makes it a conversation counts as well.
        if (house == null || lines.isEmpty() || !chat.isTalk(items) && !heard.isConversation(lines + list)) return Landing(heard, emptyList(), emptyList())
        val picks = notItems.leftOut(heard.asked(lines, lines + list, household.uid, chatPicks))
        return Landing(heard, picks, heard.changes(picks, house, list).filter { new -> list.none { it.id == new.item.id } })
    }
    internal fun landed(landing: Landing, asMessage: Boolean = false) {
        val new = landing.changes
        status = ""
        if (new.isEmpty()) {
            // A message counts as one at once, so the conversation doesn't turn into a list until it is read back.
            if (asMessage) chat = landing.heard
            return
        }
        onList(landing.heard, landing.picks, new)
        say(if (new.size == 1) "${new[0].item.name} is on the list." else "${new.size} things are on the list.")
    }

    /** People talk in this list, so what is on it is a message, or a thing on the paper. */
    private val conversing get() = household.house != null && chat.isConversation(items)

    /** What was spoken goes on the paper of a conversation. Nobody said it to the others, so it is no message. */
    private fun putHeard(names: List<String>, source: String) {
        val changes = mutableListOf<Change>()
        val before = mutableListOf<Item>()
        val repeats = mutableListOf<String>()
        val list = items.toMutableList()
        for (name in names) {
            val new = changes.indexOfFirst { it.action == "add" && sameProduct(it.item.name, name) }
            val here = list.indexOfFirst { it.id in chat.made && !it.done && sameProduct(it.name, name) }
            // The latest amount counts. No amount leaves the one that is there.
            val counts = productName(name) != normalized(name)
            when {
                new >= 0 -> if (counts) changes[new] = changes[new].let { it.copy(item = it.item.copy(name = name)) }
                here < 0 -> changes += Change(Item(name), "add", source, from = emptyList())
                counts && normalized(list[here].name) != normalized(name) -> {
                    val old = list[here]
                    if (before.none { it.id == old.id }) before += old
                    list[here] = old.copy(name = name)
                    changes += Change(list[here], "edit", source, old.name)
                }
                else -> repeats += list[here].name
            }
        }
        val added = changes.filter { it.action == "add" }.map(Change::item)
        if (changes.isNotEmpty()) update(added + list, changes, added.mapTo(HashSet(), Item::id), before)
        status = ""
        say(when {
            added.size == 1 -> "${added[0].name} is on the list."
            added.isNotEmpty() -> "${added.size} things are on the list."
            before.size == 1 -> "changed to ${list.first { it.id == before[0].id }.name}."
            before.isNotEmpty() -> "${before.size} things changed."
            repeats.size == 1 -> "${repeats[0]} is already on the list."
            else -> "${repeats.size} are already on the list."
        })
    }

    internal fun undo() {
        if (inventoryBusy) return
        if (refused.isNotEmpty()) {
            notItems.remove(refused)
            chatPicks = refused + chatPicks
            refused = emptyList()
            status = ""
            return
        }
        trip?.let { batch ->
            saveBusy = true
            trip = null
            moved = ""
            sharing.undone(batch.id)
            items = batch.before
            canUndo = items.any { it.id in addedIds }
            refreshMemory(operation("undo").put("trip",batch.id)) { revert(batch) }
            return
        }
        deleted?.let { (index, item) -> return putBack(index, item) }
        checkedNow?.let { return toggle(it) }
        val removed = items.filter { it.id in addedIds }
        val back = replaced.associateBy(Item::id)
        // Someone may have checked it off on another phone meanwhile. Only the words go back.
        val changes = removed.map { Change(it, "undo", "manual") } +
            items.mapNotNull { row -> back[row.id]?.let { Change(row.copy(name = it.name), "edit", "manual", row.name) } }
        update((items - removed.toSet()).map { row -> back[row.id]?.let { row.copy(name = it.name) } ?: row }, changes,
            op = listOperation(changes).also(talk::mark))
        talk.gone(removed)
    }

    internal fun toggle(item: Item) {
        if (item !in items) return
        val changed = item.copy(done = !item.done)
        update(items.map { if (it == item) changed else it },
            listOf(Change(changed, if (changed.done) "check" else "uncheck", "manual")))
        if (changed.done) checkedId = changed.id
    }
    /** The item checked last, until something else changes. */
    private var checkedId by mutableStateOf<String?>(null)
    private val checkedNow get() = checkedId?.let { id -> items.find { it.id == id && it.done } }
    /** Items as they were before the last change of words. */
    private var replaced by mutableStateOf(emptyList<Item>())

    /** The item deleted last and where it was, until something else changes. */
    private var deleted by mutableStateOf<Pair<Int, Item>?>(null)
    private var removedStock by mutableStateOf<Stock?>(null)
    /** What the undo button takes back, or null when there is nothing to undo. */
    internal val undoLabel get() = when {
        refused.isNotEmpty() -> "undo"
        trip != null -> "undo purchase"
        deleted != null -> "undo delete"
        checkedNow != null -> "undo check"
        canUndo -> "undo add"
        replaced.isNotEmpty() -> "undo change"
        else -> null
    }
    internal val removedHome get() = removedStock?.takeIf { gone -> stock.none { it.name == gone.name } }

    internal fun delete(item: Item) {
        val index = items.indexOf(item)
        if (index < 0) return
        update(items - item, listOf(Change(item, "delete", "manual")))
        deleted = index to item
    }

    /** Comes back under a new id: history and the other phones have each id added and deleted only once. */
    private fun putBack(index: Int, item: Item) {
        val back = Item(item.name, item.done)
        // Shared lists add on top, on every phone.
        val place = if (household.house != null) 0 else index.coerceAtMost(items.size)
        update(items.take(place) + back + items.drop(place), listOf(Change(back, "add", "manual", from = chat.made[item.id], was = item.id)))
    }

    internal fun undoRemoveStock() {
        val back = removedHome ?: return
        if (inventoryBusy) return
        saveBusy = true
        removedStock = null
        // Every version of the app reads home items from a list change too, and it does not announce anything.
        refreshMemory(listOperation(emptyList()).put("stock", JSONArray().put(back.json()))) { putStock(back) }
    }

    internal fun edit(item: Item, name: String) {
        val clean = normalized(name.withoutControls())
        if (clean.isEmpty() || clean == normalized(item.name) || item !in items) return
        val changed = item.copy(name = clean)
        update(items.map { if (it == item) changed else it }, listOf(Change(changed, "edit", "manual", item.name)), before = listOf(item))
    }

    /** [added] and [before] are what undo takes away and brings back. Undo is only ever about the last change. */
    internal fun update(value: List<Item>, changes: List<Change>, added: Set<String> = emptySet(), before: List<Item> = emptyList(),
        op: JSONObject = listOperation(changes), held: Boolean = false) {
        talk.settle()
        val shown = items.map(Item::id).toSet()
        addedIds = added
        replaced = before
        checkedId = null
        refused = emptyList()
        trip = null
        deleted = null
        moved = ""
        items = value
        canUndo = value.any { it.id in addedIds }
        val time = System.currentTimeMillis()
        val shared = household.house!=null
        refreshMemory(op, held) {
            if (shared) {
                val state=HouseholdState()
                state.list.addAll(listItems())
                state.apply(op,null)
                saveList(state.list)
            } else savePersonal(shown, value)
            recordChanges(changes, time)
        }
    }

    /** For a change that the list itself doesn't show. */
    internal fun save(op: JSONObject) = refreshMemory(op)
    /** Lets held changes go out. */
    internal fun release() {
        val file = listFile
        Memory.queue.execute {
            runCatching { Memory(applicationContext, file).use { it.writableDatabase.release() } }
            runOnUiThread { if (!isDestroyed) household.sync() }
        }
    }
    /** Changes the history itself, then shows the list as it is after that. [done] gets null when it couldn't be saved. */
    internal fun reread(change: SQLiteDatabase.() -> Boolean, done: (Boolean?) -> Unit) {
        val file = listFile
        val expected = revision
        Memory.queue.execute {
            val result = runCatching { Memory(applicationContext, file).use { it.writableDatabase.run { change() to listItems() } } }
            runOnUiThread {
                if (isDestroyed || file != Memory.activeFile(this)) return@runOnUiThread
                result.onSuccess { (changed, list) -> remote(list, expected); done(changed) }
                    .onFailure { status = "couldn't undo that. try again."; done(null) }
            }
        }
    }

    internal var review by mutableStateOf(emptyList<String>())
        private set
    /** Only [dictate] and a test, which has no microphone, set this. */
    internal var currentVoice by mutableStateOf<Voice?>(null)
    internal var sending by mutableStateOf(false)
        private set
    private var askingMic by mutableStateOf(false)
    /** Also while Android asks for the microphone, so what happens with the audio is on screen before the answer. */
    internal val listening get() = askingMic || (currentVoice != null && !sending)
    private val audioAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        askingMic = false
        if (it) dictate() else nativeDictation()
    }

    internal fun reviewItem(name: String, accept: Boolean) {
        if (name !in review) return
        review = review - name
        if (accept) addNames(listOf(name), "voice_review")
    }

    /** Whoever leaves while they are still speaking didn't say they were done, so nothing is sent. */
    internal fun stopListening() { currentVoice?.let { if (!it.stopped) it.cancelled = true } }

    internal fun dictate() {
        currentVoice?.let {
            it.stopped = true
            sending = true
            return
        }
        if (BuildConfig.VOICE_URL.isEmpty()) return nativeDictation()
        val permission = RECORD_AUDIO
        if (!allowed(permission)) {
            askingMic = true
            audioAccess.launch(permission)
            return
        }
        val session = Voice()
        currentVoice = session
        Thread {
            val result = runCatching { session.infer() }.getOrNull()
            runOnUiThread {
                if (isDestroyed || listFile!=Memory.activeFile(this)) return@runOnUiThread
                currentVoice = null
                sending = false
                if (session.cancelled) return@runOnUiThread
                if (result == null) {
                    if (hasWindowFocus()) nativeDictation() else status = "voice unavailable. try again or type."
                } else heard(result)
            }
        }.start()
    }

    internal fun heard(result: Inference) {
        // Someone who only said "chips?" didn't put it on the list.
        val open = items.filter { !it.done && (!conversing || it.id in chat.made) }.map { normalized(it.name) }.toSet()
        val clear = result.clear - open
        review = ((review + result.review).distinct() - open) - clear.toSet()
        if (clear.isNotEmpty()) addNames(clear, "gemini")
        else status = if (review.isEmpty()) "no new items" else ""
    }

    private fun nativeDictation() {
        try {
            systemDictation.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "say groceries. use ‘next’ between items."))
            status = ""
        } catch (_: ActivityNotFoundException) {
            status = "dictation unavailable. type instead."
        }
    }

    internal fun saveStore(name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || saving || pendingName != null) return
        if (stores.size + (if (oneTimeStore == null) 0 else 1) >= 100) {
            status = "remove a saved store first (100 max)."
            return
        }
        if (allowed(ACCESS_FINE_LOCATION)) locateStore(clean)
        else {
            pendingName = clean
            locationPermission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
        }
    }

    internal fun clearMatches() { matches = emptyList() }

    internal fun findStore(query: String) {
        val clean = query.trim()
        if (saving || clean.isEmpty()) return
        clearMatches()
        val parts = clean.split(',')
        val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
        val lon = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
        if (parts.size == 2 && lat != null && lon != null) {
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                matches = listOf(StoreMatch(clean, lat, lon))
                status = ""
            } else status = "those coordinates aren't valid."
            return
        }
        if (!Geocoder.isPresent()) {
            status = "address search unavailable. paste coordinates from maps."
            return
        }
        saving = true
        status = "looking up the address…"
        lookupAddress(clean, 5, ::finishLookup)
    }

    @Suppress("DEPRECATION")
    private fun lookupAddress(query: String, limit: Int, receive: (List<Address>) -> Unit) {
        val geocoder = Geocoder(applicationContext)
        if (Build.VERSION.SDK_INT >= 33) {
            geocoder.getFromLocationName(query, limit, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: List<Address>) = receive(addresses)
                override fun onError(errorMessage: String?) = receive(emptyList())
            })
        } else Thread {
            receive(runCatching { geocoder.getFromLocationName(query, limit).orEmpty() }.getOrDefault(emptyList()))
        }.start()
    }

    private fun finishLookup(addresses: List<Address>) = runOnUiThread {
        if (isDestroyed || listFile!=Memory.activeFile(this)) return@runOnUiThread
        saving = false
        matches = addresses.filter { it.hasLatitude() && it.hasLongitude() }.map {
            val label = (0..it.maxAddressLineIndex).mapNotNull(it::getAddressLine).joinToString(", ")
            StoreMatch(label.ifBlank { "${it.latitude}, ${it.longitude}" }, it.latitude, it.longitude)
        }.distinct()
        status = if (matches.isEmpty()) "no match. add the city." else ""
    }

    internal fun discoverStores(area: String = "") {
        if (discovering) return
        discoveryResults = emptyList()
        if (chat.toBuy(items).none { !it.done }) {
            discoveryMessage = "add an item first."
            return
        }
        discovering = true
        discoveryMessage = "finding stores…"
        if (area.isBlank()) {
            if (allowed(ACCESS_FINE_LOCATION) || allowed(ACCESS_COARSE_LOCATION)) locateForDiscovery()
            else {
                pendingNearby = true
                locationPermission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
            }
        } else if (!Geocoder.isPresent()) {
            finishDiscovery("area search unavailable. add by address instead.")
        } else {
            lookupAddress(area.trim(), 1) { addresses ->
                runOnUiThread {
                    if (isDestroyed || listFile!=Memory.activeFile(this)) return@runOnUiThread
                    val center = addresses.firstOrNull { it.hasLatitude() && it.hasLongitude() }
                    if (center == null) finishDiscovery("no match. try a city and state, or a zip.")
                    else loadDiscovery(center.latitude, center.longitude)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun locateForDiscovery() {
        if (!getSystemService(LocationManager::class.java).isLocationEnabled) {
            finishDiscovery("turn on location, or search a city or zip.")
            return
        }
        discovering = true
        discoveryMessage = "getting your location…"
        val priority = if (allowed(ACCESS_FINE_LOCATION)) Priority.PRIORITY_HIGH_ACCURACY
            else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val request = CurrentLocationRequest.Builder()
            .setPriority(priority)
            .setMaxUpdateAgeMillis(60_000)
            .setDurationMillis(20_000)
            .build()
        val source = CancellationTokenSource()
        discoveryLocationRequest = source
        LocationServices.getFusedLocationProviderClient(this).getCurrentLocation(request, source.token)
            .addOnCompleteListener { result ->
                if (isDestroyed || source.token.isCancellationRequested) return@addOnCompleteListener
                discoveryLocationRequest = null
                val location = if (result.isSuccessful) result.result else null
                if (location == null) finishDiscovery("couldn't find you. search a city or zip.")
                else loadDiscovery(location.latitude, location.longitude)
            }
    }

    private fun finishDiscovery(message: String) {
        discovering = false
        discoveryMessage = message
    }

    private fun loadDiscovery(lat: Double, lon: Double) {
        discoveryMessage = "finding stores…"
        val snapshot = chat.toBuy(items).filter { it.id !in claimLines }
        discoveryItemCount = snapshot.count { !it.done }
        Thread {
            val result = runCatching { findNearbyStores(lat, lon, snapshot) }
            runOnUiThread {
                if (isDestroyed || listFile!=Memory.activeFile(this)) return@runOnUiThread
                discoveryResults = result.getOrDefault(emptyList())
                finishDiscovery(when {
                    result.isFailure -> "store search unavailable. try again."
                    discoveryResults.isEmpty() -> "no stores found there."
                    else -> ""
                })
            }
        }.start()
    }

    internal fun remindOnce(store: Store): Boolean {
        if (oneTimeStore != null || stores.size >= 100 || !alertsEnabled ||
            !allowed(ACCESS_FINE_LOCATION) || !allowed(ACCESS_BACKGROUND_LOCATION)
        ) {
            discoveryMessage = when {
                oneTimeStore != null -> "cancel the other one-time reminder first."
                stores.size >= 100 -> "remove a saved store first (100 max)."
                else -> "allow notifications and location all the time first."
            }
            return false
        }
        if (stores.any { sameStore(it, store) }) {
            discoveryMessage = "already saved."
            return false
        }
        data.oneTimeStore = store
        registerSavedStores()
        return true
    }

    internal fun saveDiscoveryStore(store: Store): Boolean {
        if (discoveryResults.none { it.store.id == store.id }) return false
        if (stores.any { sameStore(it, store) }) {
            discoveryMessage = "already saved."
            return false
        }
        val pending = oneTimeStore
        val existingFence = pending?.takeIf { sameStore(it, store) }
        if (stores.size + (if (pending != null && existingFence == null) 1 else 0) >= 100) {
            discoveryMessage = "remove a saved store first (100 max)."
            return false
        }
        if (existingFence != null) data.oneTimeStore = null
        persistStore(existingFence ?: store, inside = false)
        discoveryMessage = "saved ${store.name}."
        return true
    }

    private fun sameStore(first: Store, second: Store): Boolean =
        first.name.equals(second.name, ignoreCase = true) &&
            distanceMeters(first.lat, first.lon, second) < 75

    internal fun cancelOneTimeReminder() {
        val store = oneTimeStore ?: return
        data.oneTimeStore = null
        registered -= store.id
        reminders.unregister(store)
    }

    internal fun saveMatch(name: String, match: StoreMatch): Boolean {
        val clean = name.trim()
        if (clean.isEmpty() || saving || match !in matches) return false
        if (stores.size + (if (oneTimeStore == null) 0 else 1) >= 100) {
            status = "remove a saved store first (100 max)."
            return false
        }
        persistStore(Store(clean, match.latitude, match.longitude), inside = false)
        clearMatches()
        return true
    }

    private fun persistStore(store: Store, inside: Boolean) {
        removedStore = null
        if (inside) data.setVisit(store.id, true)
        data.stores = stores + store
        stores = data.stores
        status = if (allowed(ACCESS_BACKGROUND_LOCATION) && allowed(ACCESS_FINE_LOCATION)) {
            if (inside) "saved. alerts start next visit." else "saved ${store.name}."
        } else "saved."
        registerSavedStores()
    }

    @SuppressLint("MissingPermission")
    private fun locateStore(name: String) {
        saving = true
        status = "getting your location…"
        val source = CancellationTokenSource()
        locationRequest = source
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setMaxUpdateAgeMillis(5_000)
            .setDurationMillis(15_000)
            .build()
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(request, source.token)
            .addOnCompleteListener { result ->
                if (isDestroyed || source.token.isCancellationRequested) return@addOnCompleteListener
                saving = false
                locationRequest = null
                val fix = if (result.isSuccessful) result.result else null
                if (fix == null || !fix.hasAccuracy() || fix.accuracy > 125 ||
                    SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos > 60_000_000_000L
                ) {
                    status = "couldn't pin this spot. try near the entrance."
                    return@addOnCompleteListener
                }
                persistStore(Store(name, fix.latitude, fix.longitude), inside = true)
            }
    }

    private fun registerSavedStores() {
        if (!allowed(ACCESS_BACKGROUND_LOCATION) || !allowed(ACCESS_FINE_LOCATION)) {
            registered = emptySet()
            return
        }
        val missing = (stores + listOfNotNull(oneTimeStore)).filterNot { it.id in registered }
        val task = reminders.register(missing) ?: return
        val ids = missing.map(Store::id).toSet()
        registered += ids
        task.addOnSuccessListener {
            for (store in missing) {
                if (stores.none { it.id == store.id } && data.oneTimeStore?.id != store.id) {
                    registered -= store.id
                    reminders.unregister(store)
                }
            }
        }.addOnFailureListener {
            registered -= ids
            status = "store alerts aren't working. check that location is on."
        }
    }

    internal var removedStore by mutableStateOf<Store?>(null)
        private set
    internal fun undoRemoveStore() {
        val back = removedStore ?: return
        removedStore = null
        if (stores.size + (if (oneTimeStore == null) 0 else 1) >= 100) return
        data.stores = stores + back
        stores = data.stores
        registerSavedStores()
    }

    internal fun removeStore(store: Store) {
        removedStore = store
        stores = stores.filterNot { it.id == store.id }
        data.stores = stores
        data.setVisit(store.id, false)
        registered -= store.id
        reminders.remove(store)
    }

    private fun refreshReminderPermissions() {
        preciseEnabled = allowed(ACCESS_FINE_LOCATION)
        backgroundEnabled = allowed(ACCESS_BACKGROUND_LOCATION)
        listAlertsAllowed = household.push.allowed
        alertsEnabled = notifications.areNotificationsEnabled() &&
            reminders.channel().importance != NotificationManager.IMPORTANCE_NONE
        if ((alertsEnabled && status == NOTIFICATIONS_HINT) ||
            (preciseEnabled && (status == PRECISE_HINT || status == PRECISE_SETTINGS_HINT))) {
            status = ""
        }
    }

    internal fun enableReminders() {
        if (Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS) && !dataAskedForNotifications()) {
            requestLocationAfterNotifications = true
            requestNotifications()
        } else requestPreciseLocation()
    }

    private fun requestPreciseLocation() {
        if (allowed(ACCESS_FINE_LOCATION)) return
        if (getPreferences(MODE_PRIVATE).getBoolean("askedPrecise", false) &&
            !shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)
        ) {
            status = PRECISE_SETTINGS_HINT
            return
        }
        getPreferences(MODE_PRIVATE).edit().putBoolean("askedPrecise", true).apply()
        locationPermission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
    }

    private fun requestNotifications() {
        getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply()
        notificationPermission.launch(POST_NOTIFICATIONS)
    }

    internal fun backgroundSettings() {
        openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    internal fun notificationSettings() {
        if (Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS) &&
            !dataAskedForNotifications()
        ) {
            requestNotifications()
        } else {
            val action = if (notifications.areNotificationsEnabled()) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                else Settings.ACTION_APP_NOTIFICATION_SETTINGS
            val intent = Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            if (action == Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) {
                intent.putExtra(Settings.EXTRA_CHANNEL_ID, reminders.channelId)
            }
            openSettings(intent)
        }
    }

    internal var listAlertsAllowed by mutableStateOf(false)
        private set

    internal fun allowListAlerts() {
        if (Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS) && !dataAskedForNotifications()) requestNotifications()
        else openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun dataAskedForNotifications() = getPreferences(MODE_PRIVATE).getBoolean("asked", false)

    internal fun prioritySettings() {
        if (notifications.isNotificationPolicyAccessGranted) notificationSettings()
        else {
            priorityRequestPending = true
            openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    private fun openSettings(intent: Intent) {
        try { startActivity(intent) }
        catch (_: ActivityNotFoundException) { status = "change this in android settings." }
    }
}

/** Where a [Change] comes from when it was spoken: on the phone, by the voice service, and picked from what that wasn't sure of. */
private val spokenSources = setOf("system_voice", "gemini", "voice_review")
