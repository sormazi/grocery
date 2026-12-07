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
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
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

    fun notify(store: Store, items: List<Item>) {
        val names = items.filterNot(Item::done).map(Item::name)
        if (names.isEmpty()) return
        post(store.id, 1, "${store.name} · ${names.size} open", names)
    }

    fun testAlert() = post("arrival-test", 2, "Test arrival alert · 2 open", listOf("milk", "eggs"))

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

class ArrivalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val data = GroceryData(context)
        val stores = data.stores
        val byId = stores.associateBy(Store::id)
        val reminders = Reminders(context)
        val oneTime = data.oneTimeStore
        val fences = event.triggeringGeofences.orEmpty()
        if (oneTime != null && event.geofenceTransition == Geofence.GEOFENCE_TRANSITION_ENTER &&
            fences.any { it.requestId == oneTime.id }
        ) {
            data.oneTimeStore = null
            reminders.unregister(oneTime)
            val overlapping = stores.filter { distanceMeters(it.lat, it.lon, oneTime) < 45 }
            val alreadyAlerted = overlapping.any { data.inVisit(it.id) }
            overlapping.filter { saved -> fences.any { it.requestId == saved.id } }
                .forEach { data.setVisit(it.id, true) }
            if (!alreadyAlerted) reminders.notify(oneTime, data.items)
        }
        for (fence in fences) {
            val store = byId[fence.requestId] ?: continue
            when (event.geofenceTransition) {
                Geofence.GEOFENCE_TRANSITION_EXIT -> data.setVisit(store.id, false)
                Geofence.GEOFENCE_TRANSITION_ENTER -> if (!data.inVisit(store.id)) {
                    data.setVisit(store.id, true)
                    reminders.notify(store, data.items)
                }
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
