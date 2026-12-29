package app.grocerylist.local

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.location.Location
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import android.net.Uri
import android.media.AudioAttributes
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Task

private const val ARRIVALS = "store-arrivals"
private const val PING_ARRIVALS = "store-arrivals-pings"
private const val ALARM_ARRIVALS = "store-arrivals-alarm"
private const val NEARBY = "nearby-stores"
internal const val NEAR_NAME = "nearName"
internal const val NEAR_TEXT = "nearText"
internal const val NEAR_CREDIT = "nearCredit"
internal const val OPEN_ARRIVAL_LIST = "app.grocerylist.local.OPEN_ARRIVAL_LIST"
internal fun Context.allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

internal class Reminders(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val geofences = LocationServices.getGeofencingClient(context)
    private val receiver = PendingIntent.getBroadcast(
        context, 0, Intent(context, ArrivalReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
    )

    private val sound = Uri.parse(
        "android.resource://${context.packageName}/raw/${context.resources.getResourceEntryName(R.raw.arrival_ping)}"
    )
    private val preferences = context.getSharedPreferences("arrival-alerts", Context.MODE_PRIVATE)

    // Channel settings belong to the user. Keep existing channels (including an
    // explicit choice of normal sound), and use alarm audio for new installations.
    val channelId: String
        get() = when {
            preferences.getBoolean("alarmMode", false) -> ALARM_ARRIVALS
            preferences.getBoolean("usePings", false) -> PING_ARRIVALS
            manager.getNotificationChannel(ARRIVALS) != null -> ARRIVALS
            else -> ALARM_ARRIVALS
        }

    fun channel(): NotificationChannel {
        manager.getNotificationChannel(channelId)?.let { return it }
        return createPingChannel(channelId, NotificationManager.IMPORTANCE_HIGH,
            manager.isNotificationPolicyAccessGranted)
    }

    fun allowPriority() {
        if (!manager.isNotificationPolicyAccessGranted) return
        val current = channel()
        current.setBypassDnd(true)
        manager.createNotificationChannel(current)
    }

    private fun createPingChannel(
        id: String, importance: Int, bypass: Boolean
    ): NotificationChannel {
        val alarm = id == ALARM_ARRIVALS
        val channel = NotificationChannel(id, if (alarm) "Store arrival alarms" else "Store arrivals", importance)
        channel.description = "Your grocery list when you arrive near a saved store"
        val usage = if (alarm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION
        channel.setSound(sound, AudioAttributes.Builder().setUsage(usage).build())
        channel.vibrationPattern = longArrayOf(0, 130, 100, 180)
        channel.enableVibration(true)
        channel.setBypassDnd(bypass)
        manager.createNotificationChannel(channel)
        return manager.getNotificationChannel(id) ?: channel
    }

    @SuppressLint("MissingPermission")
    fun register(stores: List<Store>): Task<Void>? {
        if (stores.isEmpty() || !context.allowed(ACCESS_FINE_LOCATION) ||
            !context.allowed(ACCESS_BACKGROUND_LOCATION)
        ) return null
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT)
            .addGeofences(stores.map { store ->
                Geofence.Builder()
                    .setRequestId(store.id)
                    .setCircularRegion(store.lat, store.lon, 150f)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT or Geofence.GEOFENCE_TRANSITION_DWELL)
                    .setLoiteringDelay(45000)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .build()
            })
            .build()
        return geofences.addGeofences(request, receiver)
    }

    fun unregister(store: Store) {
        geofences.removeGeofences(listOf(store.id))
    }

    fun remove(store: Store) {
        unregister(store)
        manager.cancel(store.id, 1)
    }

    /** Open items across every list on this phone, each with the lists it is on. Chat is nothing to shop for. */
    internal class OpenItems(val names: Map<String, Set<String>>, private val single: Boolean) {
        fun label(some: Map<String, Set<String>> = names) = some.map { (name,lists) ->
            if (single) name else "$name · ${lists.joinToString()}"
        }
    }

    fun openItems(items: List<Item> = GroceryData(context).items): OpenItems {
        val prefs=context.getSharedPreferences("house",0)
        val uid=prefs.getString("uid",null)
        val active=prefs.getString("house",null) ?: privateIn(Memory.activeFile(context))
        val entries=summaries(prefs.getString("lists",null) ?: "[]",context.personalName,context.privateLists()).toMutableList()
        if (entries.none { it.id==active }) entries.add(ListSummary(active,"shared list",false,null))
        val names=linkedMapOf<String,MutableSet<String>>()
        entries.sortedByDescending { it.id==active }.forEach { entry ->
            val path=listFile(entry.id,uid)
            val saved=context.getDatabasePath(path).exists()
            val rows=if (entry.id==active) items else if (saved)
                runCatching { Memory(context,path).use { it.readableDatabase.listItems() } }.getOrDefault(emptyList())
                else emptyList()
            // A chat with a shopping list in it says everything twice.
            val chat=if (saved && isSharedFile(path)) runCatching { Memory(context,path).use { it.readableDatabase.chatList() } }.getOrDefault(ChatList()) else ChatList()
            chat.toBuy(rows).filterNot { it.done }.forEach { names.getOrPut(it.name) { linkedSetOf() }.add(entry.name) }
        }
        return OpenItems(names, entries.size==1)
    }

    fun notify(store: Store, items: List<Item>): Boolean {
        val open = openItems(items)
        if (open.names.isEmpty()) return false
        return post(store.id, 1, "${store.name} · ${open.names.size} open", open.label())
    }

    fun cancelNearby() = manager.cancel("nearby", 4)

    /** A guess, so it stays off the alarm channel that saved stores use. */
    @SuppressLint("MissingPermission")
    fun notifyNearby(shop: Shop, items: List<String>, open: Int, mute: PendingIntent): Boolean {
        if (!manager.areNotificationsEnabled() ||
            Build.VERSION.SDK_INT >= 33 && !context.allowed(POST_NOTIFICATIONS)) return false
        manager.createNotificationChannel(NotificationChannel(NEARBY, "Nearby stores", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Stores you haven't saved that may sell something on a list" })
        if (manager.getNotificationChannel(NEARBY).importance == NotificationManager.IMPORTANCE_NONE) return false
        val shown = items.take(5).joinToString { it.take(70) } + if (items.size > 5) " +${items.size - 5} more" else ""
        val text = "${items.size} of $open may be here: $shown"
        val open = PendingIntent.getActivity(context, 4, Intent(context, GroceryActivity::class.java)
            .setAction(OPEN_ARRIVAL_LIST).putExtra(NEAR_NAME, shop.name).putExtra(NEAR_TEXT, text).putExtra(NEAR_CREDIT, shop.credit)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify("nearby", 4, Notification.Builder(context, NEARBY)
            .setSmallIcon(R.drawable.ic_grocery).setContentTitle("Near ${shop.name}")
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setSubText(shop.credit).setContentIntent(open).setAutoCancel(true).setTimeoutAfter(2 * 3_600_000L)
            .addAction(Notification.Action.Builder(null, "Mute store", mute).build()).build())
        return true
    }

    @SuppressLint("MissingPermission")
    private fun post(tag: String, id: Int, title: String, names: List<String>): Boolean {
        if (!manager.areNotificationsEnabled() ||
            Build.VERSION.SDK_INT >= 33 && !context.allowed(POST_NOTIFICATIONS)
        ) return false
        val current = channel()
        if (current.importance == NotificationManager.IMPORTANCE_NONE) return false
        val openList = PendingIntent.getActivity(
            context, 0, Intent(context, GroceryActivity::class.java).setAction(OPEN_ARRIVAL_LIST)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val preview = names.take(5).joinToString("\n") { it.take(70) }
        val body = if (names.size > 5) "$preview\n+${names.size - 5} more" else preview
        val notification = Notification.Builder(context, current.id)
            .apply { if (current.id == ALARM_ARRIVALS) setCategory(Notification.CATEGORY_ALARM) }
            .setSmallIcon(R.drawable.ic_grocery)
            .setContentTitle(title)
            .setContentText(names.take(3).joinToString(" · ") { it.take(35) })
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(openList)
            .setAutoCancel(true)
            .build()
        manager.notify(tag, id, notification)
        return true
    }

}

internal fun closeEnough(distance: Float, accuracy: Float, ageMs: Long, speed: Float): Boolean =
    distance in 0f..40f && accuracy in 0f..30f && ageMs in 0L..10000L && speed in 0f..4f

class ArrivalReceiver : BroadcastReceiver() {
    companion object {
        private val pendingFixes = mutableMapOf<String, CancellationTokenSource>()
    }

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val data = GroceryData(context)
        val ids = event.triggeringGeofences.orEmpty().map { it.requestId }
        if (event.geofenceTransition == Geofence.GEOFENCE_TRANSITION_EXIT) {
            ids.forEach { id ->
                pendingFixes.remove(id)
                data.setVisit(id,false)
            }
            return
        }
        if (event.geofenceTransition !in listOf(Geofence.GEOFENCE_TRANSITION_ENTER,
                Geofence.GEOFENCE_TRANSITION_DWELL)) return
        if (!context.allowed(ACCESS_FINE_LOCATION) || !context.allowed(ACCESS_BACKGROUND_LOCATION)) return
        val targets = ids.filter { !data.inVisit(it) && it !in pendingFixes }
        if (targets.isEmpty()) return
        val source = CancellationTokenSource()
        val request = CurrentLocationRequest.Builder().setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setMaxUpdateAgeMillis(3000).setDurationMillis(6000).build()
        val task = runCatching {
            LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(request,source.token)
        }.getOrNull() ?: return
        val pending = goAsync()
        targets.forEach { pendingFixes[it]=source }
        task.addOnCompleteListener {
            try {
                val fix = if (it.isSuccessful) it.result else null
                if (fix==null || !fix.hasAccuracy()) return@addOnCompleteListener
                val age = (SystemClock.elapsedRealtimeNanos()-fix.elapsedRealtimeNanos)/1000000
                val reminders = Reminders(context)
                val one = data.oneTimeStore
                for (store in data.stores + listOfNotNull(one)) {
                    if (pendingFixes[store.id] !== source || data.inVisit(store.id)) continue
                    val meters = FloatArray(1)
                    Location.distanceBetween(fix.latitude,fix.longitude,store.lat,store.lon,meters)
                    if (!closeEnough(meters[0],fix.accuracy,age,fix.speed)) continue
                    if (!reminders.notify(store,data.items)) continue
                    if (store.id==one?.id) {
                        data.oneTimeStore=null
                        reminders.unregister(store)
                    } else data.setVisit(store.id,true)
                }
            } finally {
                targets.filter { id -> pendingFixes[id] === source }.forEach(pendingFixes::remove)
                pending.finish()
            }
        }
    }
}

class RestoreReminders : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val data = GroceryData(context)
        val task = Reminders(context).register(data.stores + listOfNotNull(data.oneTimeStore)) ?: return
        val pending = goAsync()
        task.addOnCompleteListener { pending.finish() }
    }
}
