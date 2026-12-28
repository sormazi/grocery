package app.grocerylist.local

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Tasks
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private val soldAt = listOf(
    Regex("""\b(ginger|root) beer\b|\bwine vinegar\b""") to setOf("grocery"),
    Regex("""\b(cat|dog|puppy|kitten|pet|bird) (food|treats?|toys?|litter|seed)\b|\b(litter|kibble|flea|leash)\b""") to setOf("pet", "grocery"),
    Regex("""\b(ibuprofen|acetaminophen|paracetamol|aspirin|tylenol|advil|prescriptions?|medicine|vitamins?|bandages?|band-?aids?|antacids?|allergy|cough|sunscreen|contact solution|rubbing alcohol|thermometer)\b""") to setOf("pharmacy"),
    Regex("""\b(shampoo|conditioner|toothpaste|toothbrush(es)?|deodorant|body wash|floss|razors?|lotion|tampons|pads|diapers|soap|tissues?)\b""") to setOf("grocery", "pharmacy"),
    Regex("""\bbatteries\b""") to setOf("grocery", "pharmacy", "hardware", "electronics"),
    Regex("""\b(chargers?|headphones?|earbuds|adapters?|hdmi|usb|electronics)\b|\b(phone|charging|lightning) cables?\b""") to setOf("electronics", "general"),
    Regex("""\b(light ?bulbs?|extension cords?)\b""") to setOf("hardware", "general", "grocery"),
    Regex("""\b(screws?|nails|hammer|screwdriver|drill|paint|paintbrush|duct tape|sandpaper|plywood|lumber|caulk|hinges?|potting soil)\b""") to setOf("hardware"),
    Regex("""\b(wine|beer|vodka|whiske?y|gin|rum|tequila|prosecco|champagne)\b""") to setOf("liquor"),
    Regex("""\b(socks|t-?shirts?|underwear|towels|bed ?sheets|pillows?|hangers|toys?|notebooks?|pens|frying pan)\b""") to setOf("general")
)
private val paperTowels = Regex("""\b(paper|kitchen) towels?\b""")

/** Kinds of store likely to sell an item. Anything unknown counts as a grocery item. */
internal fun kindsFor(name: String): Set<String> {
    val item = normalized(name)
    if (paperTowels.containsMatchIn(item)) return setOf("grocery")
    return soldAt.firstOrNull { it.first.containsMatchIn(item) }?.second ?: setOf("grocery")
}

/** A place we may keep for 30 days: an opaque id and where it is. Its name is looked up again on arrival. */
internal data class Spot(val id: String, val lat: Double, val lon: Double) {
    // Place ids can be longer than a geofence id may be.
    val fence get() = "near:" + UUID.nameUUIDFromBytes(id.toByteArray())
}
internal data class Search(val spots: List<Spot>, val full: Boolean)
internal data class Shop(val name: String, val kinds: Set<String>, val credit: String)

internal interface StoreSource {
    fun near(lat: Double, lon: Double, kinds: Set<String>): Search
    fun describe(id: String): Shop
}

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR
internal const val KEEP_MS = 29 * DAY
private const val AREA = "near-area"
private const val EXPIRE = "app.grocerylist.local.EXPIRE_NEARBY"
private const val MUTE = "app.grocerylist.local.MUTE_NEARBY"

/** Notices stores nobody saved. Off until the user turns it on. */
internal class Nearby(private val context: Context, private val now: () -> Long = System::currentTimeMillis) {
    companion object {
        val queue = Executors.newSingleThreadExecutor()
        var source: StoreSource = RelayStores
        var available = BuildConfig.STORES_URL.isNotEmpty()
        @Volatile private var armed = false
    }

    private val prefs = context.getSharedPreferences("nearby", Context.MODE_PRIVATE)
    private val fences by lazy { LocationServices.getGeofencingClient(context) }

    var enabled: Boolean
        get() = available && prefs.getBoolean("on", false)
        set(value) {
            if (value) prefs.edit().putBoolean("on", true).apply()
            else {
                // Mutes are the user's choices, so they outlive a switch off.
                val muted = this.muted
                prefs.edit().clear().putStringSet("muted", muted).apply()
                armed = false
                fences.removeGeofences(intent(null))
                Reminders(context).cancelNearby()
            }
        }
    val muted: Set<String> get() = prefs.getStringSet("muted", null).orEmpty().toSet()
    fun mute(id: String) = prefs.edit().putStringSet("muted", muted + id).apply()
    fun unmuteAll() = prefs.edit().remove("muted").apply()

    /** Google allows coordinates to be kept for 30 days, so older ones are erased rather than ignored. */
    val spots: List<Spot>
        get() {
            val at = prefs.getLong("at", 0)
            if (at != 0L && now() - at !in 0 until KEEP_MS) forget()
            val rows = JSONArray(prefs.getString("spots", null) ?: "[]")
            return List(rows.length()) { rows.getJSONObject(it).let { r -> Spot(r.getString("id"), r.getDouble("lat"), r.getDouble("lon")) } }
        }
    fun forget() = prefs.edit().remove("spots").remove("at").remove("kinds").apply()

    private fun ready() = enabled && context.allowed(ACCESS_FINE_LOCATION) && context.allowed(ACCESS_BACKGROUND_LOCATION)
    private fun wanted() = Reminders(context).openItems().names.keys.flatMap(::kindsFor).toSet()
    internal fun due(kinds: Set<String>): Boolean {
        spots
        return kinds.isNotEmpty() && (!prefs.contains("at") || now() - prefs.getLong("at", 0) > 25 * DAY ||
            !prefs.getStringSet("kinds", null).orEmpty().containsAll(kinds))
    }

    /** Looks again only when the list needs a new kind of store, or nothing is stored. */
    fun refresh() {
        if (!ready()) return
        queue.execute {
            runCatching {
                if (!armed) arm()
                if (!due(wanted()) || now() - prefs.getLong("tried", 0) in 0 until 10 * 60_000L) return@execute
                prefs.edit().putLong("tried", now()).apply()
                val fix = locate(Priority.PRIORITY_BALANCED_POWER_ACCURACY) ?: return@execute
                search(fix.latitude, fix.longitude)
            }
        }
    }

    internal fun search(lat: Double, lon: Double) {
        val kinds = wanted()
        if (kinds.isEmpty()) return
        val found = source.near(lat, lon, kinds)
        val rows = JSONArray()
        found.spots.forEach { rows.put(JSONObject().put("id", it.id).put("lat", it.lat).put("lon", it.lon)) }
        // A full answer only covers as far as its last store.
        val farthest = found.spots.maxOfOrNull { distanceMeters(lat, lon, Store("", it.lat, it.lon)) } ?: 0f
        val reach = if (found.full) farthest.coerceIn(400f, 4000f) else 4000f
        val old = spots
        if (!enabled) return // switched off while the request was running
        prefs.edit().putString("spots", rows.toString()).putLong("at", now()).putStringSet("kinds", kinds).apply()
        area(lat, lon, reach, false)
        val gone = old.map(Spot::fence) - found.spots.map(Spot::fence).toSet()
        if (gone.isNotEmpty()) runCatching { fences.removeGeofences(gone) }
        arm()
    }

    /**
     * After a search the area waits for the user to leave it. Outside it, a small area follows them and asks
     * for a new search only once they stay put, so driving through a town costs nothing.
     */
    private fun area(lat: Double, lon: Double, radius: Float, waiting: Boolean) = prefs.edit()
        .putString("area", JSONObject().put("lat", lat).put("lon", lon).put("r", radius.toDouble()).put("wait", waiting).toString()).apply()

    @SuppressLint("MissingPermission")
    fun arm() {
        if (!ready()) return
        val area = prefs.getString("area", null)?.let(::JSONObject)
        val data = GroceryData(context)
        val room = 100 - data.stores.size - (if (data.oneTimeStore == null) 0 else 1) - 1
        val list = spots.take(room.coerceAtLeast(0)).map {
            Geofence.Builder().setRequestId(it.fence).setCircularRegion(it.lat, it.lon, 120f)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_DWELL).setLoiteringDelay(60_000)
                .setExpirationDuration((prefs.getLong("at", 0) + KEEP_MS - now()).coerceAtLeast(1)).build()
        } + listOfNotNull(area?.takeIf { room >= 0 }?.let {
            val waiting = it.getBoolean("wait")
            Geofence.Builder().setRequestId(AREA)
                .setCircularRegion(it.getDouble("lat"), it.getDouble("lon"), it.getDouble("r").toFloat())
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT or
                    (if (waiting) Geofence.GEOFENCE_TRANSITION_DWELL else 0))
                .setLoiteringDelay(90_000).setExpirationDuration(Geofence.NEVER_EXPIRE).build()
        })
        if (list.isEmpty()) return
        val request = GeofencingRequest.Builder().addGeofences(list)
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_DWELL or GeofencingRequest.INITIAL_TRIGGER_EXIT).build()
        armed = runCatching { Tasks.await(fences.addGeofences(request, intent(null)), 5, TimeUnit.SECONDS) }.isSuccess
        if (prefs.contains("at")) context.getSystemService(AlarmManager::class.java)
            .set(AlarmManager.RTC, prefs.getLong("at", 0) + KEEP_MS, intent(EXPIRE))
    }

    private fun intent(action: String?) = PendingIntent.getBroadcast(context, 0,
        Intent(context, NearbyReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    fun muteIntent(id: String): PendingIntent = PendingIntent.getBroadcast(context, 1,
        Intent(context, NearbyReceiver::class.java).setAction(MUTE).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    @SuppressLint("MissingPermission")
    private fun locate(priority: Int): Location? = Tasks.await(LocationServices.getFusedLocationProviderClient(context)
        .getCurrentLocation(CurrentLocationRequest.Builder().setPriority(priority)
            .setMaxUpdateAgeMillis(5_000).setDurationMillis(6_000).build(), null), 8, TimeUnit.SECONDS)

    fun event(transition: Int, ids: List<String>, at: Location?) {
        if (!ready()) return
        if (AREA in ids) {
            val here = at ?: locate(Priority.PRIORITY_BALANCED_POWER_ACCURACY)
            if (here != null) {
                if (transition == Geofence.GEOFENCE_TRANSITION_EXIT) {
                    area(here.latitude, here.longitude, 300f, true)
                    arm()
                } else search(here.latitude, here.longitude)
            }
        }
        val hits = spots.filter { it.fence in ids }
        if (transition != Geofence.GEOFENCE_TRANSITION_DWELL || candidates(hits).isEmpty()) return
        val fix = locate(Priority.PRIORITY_HIGH_ACCURACY) ?: return
        if (fix.hasAccuracy() && fix.accuracy <= 50f && fix.speed <= 2f) arrive(hits, fix.latitude, fix.longitude)
    }

    private fun quiet(id: String) = now() < prefs.getLong("quiet:$id", 0)
    private fun hush(id: String, ms: Long) = prefs.edit().putLong("quiet:$id", now() + ms).apply()
    private fun candidates(hits: List<Spot>): List<Spot> {
        if (quiet("all")) return emptyList()
        val data = GroceryData(context)
        val saved = data.stores + listOfNotNull(data.oneTimeStore)
        // A saved store already has its own alert.
        return hits.filter { spot -> spot.id !in muted && !quiet(spot.id) &&
            saved.none { distanceMeters(spot.lat, spot.lon, it) < 150 } }
    }

    /** Alerts for the closest store only, and only when it is likely to sell something still open. */
    internal fun arrive(hits: List<Spot>, lat: Double, lon: Double): Boolean {
        val reminders = Reminders(context)
        val open = reminders.openItems()
        if (open.names.isEmpty()) return false
        val spot = candidates(hits).map { it to distanceMeters(lat, lon, Store("", it.lat, it.lon)) }
            .filter { it.second <= 100 }.minByOrNull { it.second }?.first ?: return false
        val shop = source.describe(spot.id)
        val likely = open.names.filterKeys { name -> kindsFor(name).any { it in shop.kinds } }
        if (likely.isEmpty()) {
            hush(spot.id, 2 * HOUR)
            return false
        }
        if (!enabled || !reminders.notifyNearby(shop, open.label(likely), open.names.size, muteIntent(spot.id))) return false
        hush(spot.id, 20 * HOUR)
        hush("all", HOUR / 2)
        return true
    }
}

class NearbyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val nearby = Nearby(context)
        when (intent.action) {
            EXPIRE -> { nearby.spots; return }
            MUTE -> {
                intent.getStringExtra("id")?.let(nearby::mute)
                Reminders(context).cancelNearby()
                return
            }
        }
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // Android drops geofences on both.
            if (!nearby.enabled) return
            val pending = goAsync()
            Nearby.queue.execute { try { runCatching { nearby.arm() } } finally { pending.finish() } }
            return
        }
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val ids = event.triggeringGeofences.orEmpty().map { it.requestId }
        val pending = goAsync()
        Nearby.queue.execute {
            try { runCatching { nearby.event(event.geofenceTransition, ids, event.triggeringLocation) } }
            finally { pending.finish() }
        }
    }
}
