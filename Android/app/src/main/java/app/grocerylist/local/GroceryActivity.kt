package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.location.LocationManager
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

internal data class StoreMatch(val label: String, val latitude: Double, val longitude: Double)
internal data class MigrationPreview(
    val localItems: Int, val duplicateItems: Int, val localInventory: Int,
    val duplicateInventory: Int, val purchaseEvents: Int
)

private const val NOTIFICATIONS_HINT = "Allow Grocery notifications in Android settings."
private const val PRECISE_HINT = "Allow precise location in Android settings for store reminders."
private const val PRECISE_SETTINGS_HINT = "Enable precise location in Android settings."

class GroceryActivity : ComponentActivity() {
    private val data by lazy { GroceryData(this) }
    private val reminders by lazy { Reminders(this) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val cloud by lazy { HouseholdClient(applicationContext) }
    private val syncRunning = AtomicBoolean(false)
    private var realtime: RealtimeSubscription? = null
    private var migrationSnapshot: SharedSnapshot? = null

    internal var signedInEmail by mutableStateOf("")
        private set
    internal val signedInUserId: String get() = cloud.session?.userId.orEmpty()
    internal var codeSentTo by mutableStateOf("")
        private set
    internal var cloudConfigured by mutableStateOf(BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank())
        private set
    internal var cloudBusy by mutableStateOf(false)
        private set
    internal var cloudMessage by mutableStateOf("")
        private set
    internal var householdSummary by mutableStateOf<HouseholdSummary?>(null)
        private set
    internal var inviteToken by mutableStateOf<String?>(null)
        private set
    internal var inviteLink by mutableStateOf("")
        private set
    internal var migrationPreview by mutableStateOf<MigrationPreview?>(null)
        private set
    internal var syncMessage by mutableStateOf("")
        private set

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
    internal var openListSignal by mutableStateOf(0)
        private set
    private var priorityRequestPending = false

    private var requestLocationAfterNotifications = false

    internal fun finishWalkthrough() {
        walkthroughSeen = true
        getPreferences(MODE_PRIVATE).edit().putBoolean("walkthroughSeen", true).apply()
    }

    private var addedIds = emptySet<String>()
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
            else finishDiscovery("Allow Grocery to use location while open in Android Settings, or search a city or ZIP.")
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingName = savedInstanceState?.getString("pendingName")
        pendingNearby = savedInstanceState?.getBoolean("pendingNearby") == true
        requestLocationAfterNotifications = savedInstanceState?.getBoolean("locationAfterNotifications") == true
        walkthroughSeen = getPreferences(MODE_PRIVATE).getBoolean("walkthroughSeen", false)
        priorityRequestPending = savedInstanceState?.getBoolean("priorityRequestPending") == true
        signedInEmail = cloud.session?.email.orEmpty()
        inviteToken = intent.data?.takeIf { it.scheme == "grocery" && it.host == "invite" }?.lastPathSegment
        if (intent.action == OPEN_ARRIVAL_LIST) openedFromAlert()

        historyNotice = !getPreferences(MODE_PRIVATE).getBoolean("historyNoticeSeen", false)
        stores = data.stores
        oneTimeStore = data.oneTimeStore
        stopObservingOneTimeStore = data.observeOneTimeStore { oneTimeStore = it }
        Memory.queue.execute {
            val initial = data.items
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                items = initial
                if (!walkthroughSeen && (items.isNotEmpty() || stores.isNotEmpty())) finishWalkthrough()
                setContent { GroceryScreen(this) }
                refreshMemory()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == OPEN_ARRIVAL_LIST) openedFromAlert()
        intent.data?.takeIf { it.scheme == "grocery" && it.host == "invite" }?.lastPathSegment?.let {
            inviteToken = it
        }
    }

    private fun openedFromAlert() {
        finishWalkthrough()
        openListSignal++
    }

    override fun onResume() {
        super.onResume()
        if (priorityRequestPending) {
            priorityRequestPending = false
            reminders.allowPriority()
        }
        refreshReminderPermissions()
        if (!inventoryBusy) refreshMemory()
        registerSavedStores()
        refreshHousehold()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingName", pendingName)
        outState.putBoolean("pendingNearby", pendingNearby)
        outState.putBoolean("priorityRequestPending", priorityRequestPending)
        outState.putBoolean("locationAfterNotifications", requestLocationAfterNotifications)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        currentVoice?.let { if (!it.stopped) it.cancelled = true }
        realtime?.stop()
        realtime = null
        super.onStop()
    }

    override fun onDestroy() {
        realtime?.stop()
        locationRequest?.cancel()
        discoveryLocationRequest?.cancel()
        stopObservingOneTimeStore?.invoke()
        super.onDestroy()
    }

    internal fun requestEmailCode(email: String) {
        val address = email.trim()
        codeSentTo = ""
        runCloudAction({ cloud.sendCode(address) }) {
            codeSentTo = address
            cloudMessage = "check your email for a sign-in code."
        }
    }

    internal fun verifyEmailCode(email: String, code: String) {
        runCloudAction({
            val previous = cloud.session?.userId
            val session = cloud.verifyCode(email, code)
            if (previous != null && previous != session.userId) cloud.saveActiveHousehold(null)
        }) {
            signedInEmail = cloud.session?.email.orEmpty()
            codeSentTo = ""
            refreshHousehold()
        }
    }

    internal fun signOutCloud() {
        runCloudAction({ cloud.signOut() }) {
            realtime?.stop(); realtime = null
            householdSummary = null
            signedInEmail = ""
            codeSentTo = ""
            cloud.saveActiveHousehold(null)
            cloudMessage = "signed out. this phone's local list is unchanged."
        }
    }

    internal fun deleteCloudAccount() {
        runCloudAction({ cloud.deleteAccount() }) {
            realtime?.stop(); realtime = null
            householdSummary = null
            signedInEmail = ""
            codeSentTo = ""
            cloud.saveActiveHousehold(null)
            cloudMessage = "account deleted. this phone's local list is unchanged."
        }
    }

    internal fun createHousehold(name: String) {
        runCloudAction({ cloud.createHousehold(name.trim()) }) { refreshHousehold() }
    }

    internal fun joinHousehold(token: String) {
        val clean = token.trim().substringAfterLast('/')
        runCloudAction({ cloud.joinHousehold(clean) }) { inviteToken = null; refreshHousehold() }
    }

    internal fun createInvite() {
        val current = householdSummary ?: return
        runCloudAction({
            val invite = cloud.createInvite(current.id)
            inviteLink = "grocery://invite/${invite.getString("token")}"
        }) { refreshHousehold() }
    }

    internal fun shareInvite() {
        if (inviteLink.isBlank()) return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, inviteLink), "Share household invite"))
    }

    internal fun revokeHouseholdInvite(inviteId: String) {
        val current = householdSummary ?: return
        runCloudAction({ cloud.revokeInvite(current.id, inviteId) }) { refreshHousehold() }
    }

    internal fun removeHouseholdMember(userId: String) {
        val current = householdSummary ?: return
        runCloudAction({ cloud.removeMember(current.id, userId) }) { refreshHousehold() }
    }

    internal fun transferHouseholdOwnership(userId: String) {
        val current = householdSummary ?: return
        runCloudAction({ cloud.transferOwnership(current.id, userId) }) { refreshHousehold() }
    }

    internal fun leaveHousehold() {
        val current = householdSummary ?: return
        runCloudAction({ cloud.leaveHousehold(current.id) }) {
            realtime?.stop(); realtime = null
            cloud.saveActiveHousehold(null)
            householdSummary = null
            cloudMessage = "left household. local items and history stay on this phone."
        }
    }

    internal fun refreshHousehold() {
        if (!cloud.configured) {
            cloudConfigured = false
            return
        }
        cloudConfigured = true
        if (cloud.session == null) {
            householdSummary = null
            return
        }
        if (!cloud.activeUserMatches()) cloud.saveActiveHousehold(null)
        Thread {
            val result = runCatching {
                val membership = cloud.findMembership()
                if (membership == null) {
                    cloud.saveActiveHousehold(null)
                    null
                } else {
                    val summary = cloud.household(membership.first)
                    cloud.saveActiveHousehold(summary.id, membership.second, summary.name)
                    summary
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { summary ->
                    householdSummary = summary
                    if (summary != null) {
                        runCatching { realtime?.stop() }
                        realtime = runCatching { cloud.subscribe(summary.id) { scheduleHouseholdSync() } }
                            .getOrElse { cloudMessage = "live updates unavailable · reconnect to sync"; null }
                        scheduleHouseholdSync()
                    } else {
                        realtime?.stop(); realtime = null
                    }
                }.onFailure { cloudMessage = it.message ?: "could not load household" }
            }
        }.start()
    }

    private fun runCloudAction(action: () -> Unit, success: () -> Unit = {}) {
        if (cloudBusy) return
        if (!cloud.configured) {
            cloudMessage = "add the Supabase project URL and publishable anon key to enable accounts. local use remains available."
            return
        }
        cloudBusy = true
        Thread {
            val result = runCatching(action)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                cloudBusy = false
                result.onSuccess { cloudMessage = ""; success() }
                    .onFailure { cloudMessage = it.message ?: "household request failed" }
            }
        }.start()
    }

    internal fun previewHouseholdMigration() {
        val current = householdSummary ?: return
        if (cloudBusy) return
        cloudBusy = true
        val localItems = items
        val localStock = stock
        Thread {
            val result = runCatching {
                val snapshot = cloud.snapshot(current.id)
                val localListGroups = localItems.groupBy { normalized(it.name) }
                val remoteListGroups = snapshot.list.filter { it.deletedAt == null }.groupBy { normalized(it.name) }
                val localStockGroups = localStock.groupBy { normalized(it.name) }
                val remoteStockGroups = snapshot.inventory.filter { it.deletedAt == null }.groupBy { normalized(it.name) }
                fun duplicates(groups: Map<String, List<*>>) = groups.values.sumOf { (it.size - 1).coerceAtLeast(0) }
                val duplicateItems = duplicates(localListGroups) + duplicates(remoteListGroups) +
                    localListGroups.keys.intersect(remoteListGroups.keys).sumOf { minOf(localListGroups[it]!!.size, remoteListGroups[it]!!.size) }
                val duplicateStock = duplicates(localStockGroups) + duplicates(remoteStockGroups) +
                    localStockGroups.keys.intersect(remoteStockGroups.keys).size
                val purchaseCount = Memory(applicationContext).use { memory ->
                    memory.readableDatabase.rawQuery("SELECT count(*) FROM events WHERE action='purchase'", null).use {
                        if (it.moveToFirst()) it.getInt(0) else 0
                    }
                }
                snapshot to MigrationPreview(localItems.size, duplicateItems, localStock.size, duplicateStock, purchaseCount)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                cloudBusy = false
                result.onSuccess { (snapshot, preview) ->
                    migrationSnapshot = snapshot
                    migrationPreview = preview
                    cloudMessage = "review the merge before adding local data to this household."
                }.onFailure { cloudMessage = it.message ?: "could not preview local data" }
            }
        }.start()
    }

    internal fun cancelHouseholdMigration() { migrationPreview = null; migrationSnapshot = null }

    internal fun confirmHouseholdMigration() {
        val current = householdSummary ?: return
        if (cloudBusy) return
        cloudBusy = true
        val role = current.role
        Thread {
            val result = runCatching { cloud.snapshot(current.id) }
            result.onSuccess { snapshot ->
                cloud.saveActiveHousehold(current.id, role, current.name)
                Memory.queue.execute {
                    val mergedCounts = runCatching {
                        Memory(applicationContext).use { memory ->
                            val db = memory.writableDatabase
                            db.beginTransaction()
                            try {
                                val oldItems = db.listItems()
                                val oldStock = db.rawQuery("SELECT id,name,room,level FROM stock ORDER BY rowid", null).use { rows ->
                                    buildList { while (rows.moveToNext()) add(Stock(rows.getString(0),rows.getString(1),rows.getString(2),rows.getString(3))) }
                                }
                                val remoteGroups = snapshot.list.filter { it.deletedAt == null }.groupBy { normalized(it.name) }
                                val localGroups = oldItems.groupBy { normalized(it.name) }
                                val finalItems = mutableListOf<Item>()
                                val claimedNames = mutableSetOf<String>()
                                snapshot.list.filter { it.deletedAt == null }.sortedWith(compareBy(CloudListItem::position, CloudListItem::updatedAt, CloudListItem::id))
                                    .forEach { row ->
                                        val key = normalized(row.name)
                                        if (!claimedNames.add(key)) return@forEach
                                        val remote = remoteGroups[key].orEmpty()
                                        val local = localGroups[key].orEmpty()
                                        val checked = remote.all(CloudListItem::checked) && local.all(Item::done)
                                        finalItems += Item(row.name, checked, row.id)
                                    }
                                for ((key, group) in localGroups) if (key !in claimedNames) {
                                    claimedNames.add(key)
                                    finalItems += Item(group.first().name, group.all(Item::done), group.first().id)
                                }
                                val keptIds = finalItems.map(Item::id).toSet()
                                val now = System.currentTimeMillis()
                                db.observeSharedClock(snapshot, current.id, cloud.session?.userId ?: error("Sign in to migrate household data."))
                                db.saveList(finalItems)
                                snapshot.list.filter { it.deletedAt == null && it.id !in keptIds }.forEach { row ->
                                    db.queueCloudChange(applicationContext, "list_delete", row.id,
                                        JSONObject().put("name", row.name).put("checked", row.checked).put("position", row.position), now)
                                }
                                oldItems.filter { it.id !in keptIds }.forEach { item ->
                                    db.queueCloudChange(applicationContext, "list_delete", item.id,
                                        JSONObject().put("name", item.name).put("checked", item.done), now)
                                }
                                finalItems.forEachIndexed { index, item ->
                                    db.queueCloudChange(applicationContext, "list_upsert", item.id,
                                        JSONObject().put("name", item.name).put("checked", item.done).put("position", index), now + index)
                                }

                                val remoteStockGroups = snapshot.inventory.filter { it.deletedAt == null }.groupBy { normalized(it.name) }
                                val localStockGroups = oldStock.groupBy { normalized(it.name) }
                                val finalStock = mutableListOf<Stock>()
                                val stockNames = mutableSetOf<String>()
                                fun worstLevel(values: List<String>) = values.maxByOrNull { when (it) { "out" -> 2; "low" -> 1; else -> 0 } } ?: "have"
                                snapshot.inventory.filter { it.deletedAt == null }.sortedWith(compareBy(CloudStock::name, CloudStock::id)).forEach { row ->
                                    val key = normalized(row.name)
                                    if (!stockNames.add(key)) return@forEach
                                    val remote = remoteStockGroups[key].orEmpty()
                                    val local = localStockGroups[key].orEmpty()
                                    finalStock += Stock(row.id, normalized(row.name), local.firstOrNull()?.room ?: row.room,
                                        worstLevel(remote.map(CloudStock::level) + local.map(Stock::level)))
                                }
                                for ((key, group) in localStockGroups) if (key !in stockNames) {
                                    stockNames.add(key)
                                    finalStock += group.first().copy(name = key, level = worstLevel(group.map(Stock::level)))
                                }
                                val keptStockIds = finalStock.map(Stock::id).toSet()
                                snapshot.inventory.filter { it.deletedAt == null && it.id !in keptStockIds }.forEach { row ->
                                    db.queueCloudChange(applicationContext, "inventory_delete", row.id,
                                        JSONObject().put("name", row.name).put("room", row.room).put("level", row.level), now)
                                }
                                for (old in oldStock) {
                                    val next = finalStock.firstOrNull { normalized(it.name) == normalized(old.name) }
                                    if (next != null && next.id != old.id) {
                                        db.execSQL("""DELETE FROM events WHERE stock_id=? AND action='purchase' AND EXISTS
                                            (SELECT 1 FROM events e WHERE e.trip_id=events.trip_id AND e.stock_id=? AND e.action='purchase')""",
                                            arrayOf(old.id, next.id))
                                        db.execSQL("UPDATE events SET stock_id=? WHERE stock_id=?", arrayOf(next.id, old.id))
                                    }
                                    if (next == null || next.id != old.id) db.queueCloudChange(applicationContext, "inventory_delete", old.id,
                                        JSONObject().put("name", old.name).put("room", old.room).put("level", old.level), now)
                                }
                                db.delete("stock", null, null)
                                finalStock.forEach { stock ->
                                    db.execSQL("INSERT INTO stock(id,name,room,level) VALUES(?,?,?,?)", arrayOf(stock.id, stock.name, stock.room, stock.level))
                                    db.queueCloudChange(applicationContext, "inventory_upsert", stock.id,
                                        JSONObject().put("name", stock.name).put("room", stock.room).put("level", stock.level), now + finalItems.size)
                                }
                                val sentPurchases = mutableSetOf<String>()
                                db.rawQuery("SELECT item_id,name,at_ms,trip_id,id FROM events WHERE action='purchase' ORDER BY at_ms,id", null).use { rows ->
                                    while (rows.moveToNext()) {
                                        val eventId = rows.getLong(4)
                                        val tripId = rows.getString(3) ?: UUID.nameUUIDFromBytes("grocery-local-trip:$eventId".toByteArray(StandardCharsets.UTF_8)).toString()
                                        val itemId = rows.getString(0)
                                        if (!sentPurchases.add("$tripId:$itemId")) continue
                                        db.queueCloudChange(applicationContext, "purchase", purchaseEntityId(tripId, itemId),
                                            JSONObject().put("trip_id", tripId).put("item_id", itemId).put("name", rows.getString(1)), rows.getLong(2))
                                    }
                                }
                                db.setTransactionSuccessful()
                                finalItems.size to finalStock.size
                            } finally { db.endTransaction() }
                        }
                    }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        cloudBusy = false
                        migrationPreview = null
                        migrationSnapshot = null
                        mergedCounts.onSuccess { (listCount, stockCount) ->
                            cloud.markMigrationConfirmed(current.id)
                            cloudMessage = "migration queued · $listCount list items · $stockCount home items."
                            refreshMemory(sync = true)
                        }.onFailure { cloudMessage = "could not prepare migration · ${it.message ?: "storage error"}" }
                    }
                }
            }.onFailure {
                runOnUiThread { cloudBusy = false; cloudMessage = it.message ?: "could not refresh household data" }
            }
        }.start()
    }

    internal fun transferOwnershipAndLeave(userId: String) {
        val current = householdSummary ?: return
        runCloudAction({ cloud.transferOwnership(current.id, userId); cloud.leaveHousehold(current.id) }) {
            realtime?.stop(); realtime = null
            cloud.saveActiveHousehold(null)
            householdSummary = null
            cloudMessage = "left household. local items and history stay on this phone."
        }
    }

    private fun scheduleHouseholdSync() {
        val householdId = cloud.activeHouseholdId ?: return
        if (cloud.session == null || !cloud.activeUserMatches() || !syncRunning.compareAndSet(false, true)) return
        Thread {
            val result = runCatching {
                val migrationConfirmed = cloud.migrationConfirmed(householdId)
                if (migrationConfirmed) {
                    var batches = 0
                    while (batches++ < 8) {
                        val queued = cloud.queuedChanges(householdId)
                        if (queued.isEmpty()) break
                        cloud.pushChanges(householdId, queued.map(cloud::changeJson))
                        cloud.deleteQueued(queued.map(QueuedCloudChange::id))
                    }
                }
                val snapshot = cloud.snapshot(householdId)
                val pending = cloud.pendingEntities(householdId)
                val moreChanges = migrationConfirmed && cloud.queuedChanges(householdId).isNotEmpty()
                Memory.queue.execute {
                    val stored = runCatching {
                        Memory(applicationContext).use { memory ->
                            val db = memory.writableDatabase
                            db.beginTransaction()
                            try { db.mergeSharedSnapshot(snapshot, pending, householdId, cloud.session?.userId ?: error("Sign in to sync household data."), migrationConfirmed); db.setTransactionSuccessful() }
                            finally { db.endTransaction() }
                        }
                    }
                    runOnUiThread {
                        syncRunning.set(false)
                        if (isDestroyed) return@runOnUiThread
                        stored.onSuccess { syncMessage = "synced · ${snapshot.list.count { it.deletedAt == null }} list · ${snapshot.inventory.count { it.deletedAt == null }} home" }
                            .onFailure { syncMessage = "local merge failed · ${it.message ?: "check storage"}" }
                        if (stored.isSuccess) {
                            refreshMemory()
                            if (moreChanges) scheduleHouseholdSync()
                        }
                    }
                }
            }
            if (result.isFailure) runOnUiThread {
                syncRunning.set(false)
                if (!isDestroyed) syncMessage = "offline · changes will retry when connected"
            }
        }.start()
    }

    internal var historyNotice by mutableStateOf(false)
        private set
    internal var suggestions by mutableStateOf(emptyList<Nudge>())
        private set
    private var revision = 0

    internal var stock by mutableStateOf(emptyList<Stock>())
        private set
    private var trip by mutableStateOf<Trip?>(null)
    internal val undoTrip get() = trip != null
    internal var inventoryBusy by mutableStateOf(true)
        private set

    internal fun acknowledgeHistory() {
        getPreferences(MODE_PRIVATE).edit().putBoolean("historyNoticeSeen", true).apply()
        historyNotice = false
    }

    internal fun eraseHistory() {
        impressions.clear()
        suggestions = emptyList()
        trip = null
        refreshMemory { delete("events", null, null) }
    }

    private fun refreshMemory(sync: Boolean = false, write: SQLiteDatabase.() -> Unit = {}) {
        val request = ++revision
        val open = items.map { normalized(it.name) }.toSet()
        Memory.queue.execute {
            val result = runCatching {
                Memory(applicationContext).use { memory ->
                    val db = memory.writableDatabase
                    db.beginTransaction()
                    try {
                        db.write()
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    db.inventory() to memory.suggestions(open, System.currentTimeMillis(), started)
                }
            }
            val restored = if (result.isFailure) runCatching { data.items }.getOrNull() else null
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (result.isFailure) {
                    status = "storage error · check list"
                    if (revision == request && restored != null) {
                        items = restored
                        canUndo = items.any { it.id in addedIds }
                    }
                    trip = null
                }
                if (request == revision) {
                    inventoryBusy = false
                    result.onSuccess { (home, due) -> stock = home; suggestions = due }
                    if (sync && result.isSuccess) scheduleHouseholdSync()
                }
            }
        }
    }

    internal fun confirmPurchases() {
        if (inventoryBusy || items.none(Item::done)) return
        val batch = Trip(java.util.UUID.randomUUID().toString(), items, stock)
        trip = batch
        inventoryBusy = true
        items = items.filterNot(Item::done)
        canUndo = false
        refreshMemory(sync = true) { confirm(batch, applicationContext) }
    }

    internal fun correctStock(old: Stock, new: Stock?) {
        if (inventoryBusy || old !in stock) return
        inventoryBusy = true
        trip = null
        refreshMemory(sync = true) { correct(old, new, applicationContext) }
    }

    internal fun restock(name: String) {
        if (items.none { normalized(it.name) == name }) addNames(listOf(name), "home")
    }

    private val impressions = mutableSetOf<String>()
    private val started = System.currentTimeMillis()
    internal fun feedback(rows: List<Nudge>, action: String) {
        val names = rows.filter { it in suggestions }.map { it.name }.distinct()
            .filter { action != "shown" || impressions.add(it) }
            .filter { name -> items.none { normalized(it.name) == name } }
        if (names.isEmpty()) return
        if (action != "shown") suggestions = suggestions.filterNot { it.name in names }
        if (action == "accept") addNames(names, "suggestion")
        else {
            val changes = names.map { Change(Item(it), action, "suggestion") }
            Memory.queue.execute {
                runCatching { Memory(applicationContext).use { it.writableDatabase.recordChanges(changes, System.currentTimeMillis(), applicationContext) } }
                    .onFailure { runOnUiThread { status = "feedback unavailable" } }
            }
        }
    }

    internal fun add(text: String, spoken: Boolean = false) {
        val source = when {
            spoken -> "system_voice"
            formattedItems(text) != null -> "formatted"
            else -> "typed"
        }
        addNames(splitItems(text, spoken), source)
    }

    private fun addNames(names: List<String>, source: String) {
        val added = names.map { Item(it) }
        if (added.isEmpty()) return
        val changes = added.map { Change(it, "add", source) }.toMutableList()
        if (source == "suggestion") changes.addAll(added.map { Change(it, "accept", source) })
        addedIds = added.map(Item::id).toSet()
        update(added + items, changes)
        status = ""
    }

    internal fun undo() {
        trip?.let { batch ->
            if (inventoryBusy) return
            inventoryBusy = true
            trip = null
            items = batch.before
            canUndo = items.any { it.id in addedIds }
            refreshMemory(sync = true) { revert(batch, applicationContext) }
            return
        }
        val removed = items.filter { it.id in addedIds }
        update(items - removed.toSet(), removed.map { Change(it, "undo", "manual") })
        addedIds = emptySet()
    }

    internal fun toggle(item: Item) {
        if (item !in items) return
        val changed = item.copy(done = !item.done)
        update(items.map { if (it == item) changed else it },
            listOf(Change(changed, if (changed.done) "check" else "uncheck", "manual")))
    }

    internal fun delete(item: Item) {
        if (item in items) update(items - item, listOf(Change(item, "delete", "manual")))
    }

    internal fun edit(item: Item, name: String) {
        val clean = normalized(name)
        if (clean.isEmpty() || clean == normalized(item.name) || item !in items) return
        val changed = item.copy(name = clean)
        update(items.map { if (it == item) changed else it }, listOf(Change(changed, "edit", "manual", item.name)))
    }

    private fun update(value: List<Item>, changes: List<Change>) {
        trip = null
        items = value
        canUndo = value.any { it.id in addedIds }
        val time = System.currentTimeMillis()
        refreshMemory(sync = true) {
            saveList(value)
            recordChanges(changes, time, applicationContext)
        }
    }

    internal var review by mutableStateOf(emptyList<String>())
        private set
    internal var currentVoice by mutableStateOf<Voice?>(null)
        private set
    internal var sending by mutableStateOf(false)
        private set
    private val audioAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) dictate() else nativeDictation()
    }

    internal fun reviewItem(name: String, accept: Boolean) {
        if (name !in review) return
        review = review - name
        if (accept && items.none { !it.done && normalized(it.name) == name }) addNames(listOf(name), "voice_review")
    }

    internal fun dictate() {
        currentVoice?.let {
            it.stopped = true
            sending = true
            return
        }
        if (BuildConfig.VOICE_URL.isEmpty()) return nativeDictation()
        val permission = android.Manifest.permission.RECORD_AUDIO
        if (!allowed(permission)) {
            audioAccess.launch(permission)
            return
        }
        val session = Voice()
        currentVoice = session
        Thread {
            val result = runCatching { session.infer() }.getOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                currentVoice = null
                sending = false
                if (session.cancelled) return@runOnUiThread
                if (result == null) {
                    if (hasWindowFocus()) nativeDictation() else status = "voice unavailable · try again"
                } else {
                    val open = items.filterNot(Item::done).map { normalized(it.name) }.toSet()
                    val clear = result.clear - open
                    review = ((review + result.review).distinct() - open) - clear.toSet()
                    if (clear.isNotEmpty()) addNames(clear, "gemini")
                    else status = if (review.isEmpty()) "no new items" else ""
                }
            }
        }.start()
    }

    private fun nativeDictation() {
        try {
            systemDictation.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say groceries. Use ‘next’ between items."))
            status = ""
        } catch (_: ActivityNotFoundException) {
            status = "Phone dictation is unavailable. Type an item."
        }
    }

    internal fun saveStore(name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || saving || pendingName != null) return
        if (stores.size + (if (oneTimeStore == null) 0 else 1) >= 100) {
            status = "Remove a saved store first (100 max)."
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
            } else status = "Enter valid latitude and longitude."
            return
        }
        if (!Geocoder.isPresent()) {
            status = "Address search is unavailable. Paste latitude, longitude from Maps."
            return
        }
        saving = true
        status = "Looking up the address…"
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
        if (isDestroyed) return@runOnUiThread
        saving = false
        matches = addresses.filter { it.hasLatitude() && it.hasLongitude() }.map {
            val label = (0..it.maxAddressLineIndex).mapNotNull(it::getAddressLine).joinToString(", ")
            StoreMatch(label.ifBlank { "${it.latitude}, ${it.longitude}" }, it.latitude, it.longitude)
        }.distinct()
        status = if (matches.isEmpty()) "No address found. Add the city or paste coordinates." else ""
    }

    internal fun discoverStores(area: String = "") {
        if (discovering) return
        discoveryResults = emptyList()
        if (items.none { !it.done }) {
            discoveryMessage = "Add an unchecked item before looking for a store."
            return
        }
        discovering = true
        discoveryMessage = "Finding stores…"
        if (area.isBlank()) {
            if (allowed(ACCESS_FINE_LOCATION) || allowed(ACCESS_COARSE_LOCATION)) locateForDiscovery()
            else {
                pendingNearby = true
                locationPermission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
            }
        } else if (!Geocoder.isPresent()) {
            finishDiscovery("City or ZIP lookup unavailable. Add a store by coordinates below.")
        } else {
            lookupAddress(area.trim(), 1) { addresses ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    val center = addresses.firstOrNull { it.hasLatitude() && it.hasLongitude() }
                    if (center == null) finishDiscovery("No area found. Try a city and state or a ZIP code.")
                    else loadDiscovery(center.latitude, center.longitude)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun locateForDiscovery() {
        if (!getSystemService(LocationManager::class.java).isLocationEnabled) {
            finishDiscovery("Turn on Location in Android Settings, or search a city or ZIP.")
            return
        }
        discovering = true
        discoveryMessage = "Getting your location…"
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
                if (location == null) finishDiscovery("Couldn’t get a location fix. Try with Precise location on, or search a city or ZIP.")
                else loadDiscovery(location.latitude, location.longitude)
            }
    }

    private fun finishDiscovery(message: String) {
        discovering = false
        discoveryMessage = message
    }

    private fun loadDiscovery(lat: Double, lon: Double) {
        discoveryMessage = "Finding stores…"
        val snapshot = items
        discoveryItemCount = snapshot.count { !it.done }
        Thread {
            val result = runCatching { findNearbyStores(lat, lon, snapshot) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                discoveryResults = result.getOrDefault(emptyList())
                finishDiscovery(when {
                    result.isFailure -> "Store lookup unavailable. Try again or add a store below."
                    discoveryResults.isEmpty() -> "No mapped stores found near that area."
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
                oneTimeStore != null -> "Cancel the current one-time reminder first."
                stores.size >= 100 -> "Remove a saved store first (100 max)."
                else -> "Enable notifications and precise/background location below."
            }
            return false
        }
        if (stores.any { sameStore(it, store) }) {
            discoveryMessage = "This store is already covered by a saved reminder."
            return false
        }
        data.oneTimeStore = store
        registerSavedStores()
        return true
    }

    internal fun saveDiscoveryStore(store: Store): Boolean {
        if (discoveryResults.none { it.store.id == store.id }) return false
        if (stores.any { sameStore(it, store) }) {
            discoveryMessage = "This store is already saved."
            return false
        }
        val pending = oneTimeStore
        val existingFence = pending?.takeIf { sameStore(it, store) }
        if (stores.size + (if (pending != null && existingFence == null) 1 else 0) >= 100) {
            discoveryMessage = "Remove a saved store first (100 max)."
            return false
        }
        if (existingFence != null) data.oneTimeStore = null
        persistStore(existingFence ?: store, inside = false)
        discoveryMessage = "Saved ${store.name}."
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
            status = "Remove a saved store first (100 max)."
            return false
        }
        persistStore(Store(clean, match.latitude, match.longitude), inside = false)
        clearMatches()
        return true
    }

    private fun persistStore(store: Store, inside: Boolean) {
        if (inside) data.setVisit(store.id, true)
        data.stores = stores + store
        stores = data.stores
        status = if (allowed(ACCESS_BACKGROUND_LOCATION) && allowed(ACCESS_FINE_LOCATION)) {
            if (inside) "Saved. Reminders begin on your next visit." else "Saved. Reminder added for ${store.name}."
        } else "Saved. Enable background location and notifications below."
        registerSavedStores()
    }

    @SuppressLint("MissingPermission")
    private fun locateStore(name: String) {
        saving = true
        status = "Getting your location…"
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
                    status = "No precise location. Try again near the entrance with Location on."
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
            status = "Could not arm store reminders. Check Location and Google Play services."
        }
    }

    internal fun removeStore(store: Store) {
        stores = stores.filterNot { it.id == store.id }
        data.stores = stores
        data.setVisit(store.id, false)
        registered -= store.id
        reminders.remove(store)
    }

    private fun refreshReminderPermissions() {
        preciseEnabled = allowed(ACCESS_FINE_LOCATION)
        backgroundEnabled = allowed(ACCESS_BACKGROUND_LOCATION)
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

    internal fun preciseLocationForTour() {
        if (getPreferences(MODE_PRIVATE).getBoolean("askedPrecise", false) &&
            !shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)) backgroundSettings()
        else requestPreciseLocation()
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

    private fun dataAskedForNotifications() = getPreferences(MODE_PRIVATE).getBoolean("asked", false)

    internal fun prioritySettings() {
        if (notifications.isNotificationPolicyAccessGranted) notificationSettings()
        else {
            priorityRequestPending = true
            openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    internal fun testArrivalAlert() {
        status = if (reminders.testAlert()) "Test alert sent. Tap it to open the list."
            else "Enable Store arrivals in notification settings to test."
    }

    private fun openSettings(intent: Intent) {
        try { startActivity(intent) }
        catch (_: ActivityNotFoundException) { status = "Open Android Settings to change this permission." }
    }
}
