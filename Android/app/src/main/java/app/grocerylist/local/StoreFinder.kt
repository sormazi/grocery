package app.grocerylist.local

import android.location.Location
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.cos
import kotlin.math.round

internal data class NearbyStore(
    val store: Store,
    val address: String,
    val meters: Float,
    val matches: Int
)

private val techItems = Regex("""\b(chargers?|cables?|headphones?|electronics|adapters?|batteries)\b""")
private val homeItems = Regex("""\b(detergent|soap|tissues?|shampoo|toothpaste|trash bags?|paper towels?)\b""")

internal fun distanceMeters(lat: Double, lon: Double, store: Store): Float {
    val result = FloatArray(1)
    Location.distanceBetween(lat, lon, store.lat, store.lon, result)
    return result[0]
}

internal fun findNearbyStores(lat: Double, lon: Double, items: List<Item>): List<NearbyStore> {
    // Round the search center to roughly 100 meters. The request contains no grocery items.
    val latitude = round(lat * 1000) / 1000
    val longitude = round(lon * 1000) / 1000
    val latSpan = 0.11
    val lonSpan = latSpan / cos(Math.toRadians(latitude)).coerceAtLeast(0.01)
    val west = longitude - lonSpan
    val east = longitude + lonSpan
    val south = (latitude - latSpan).coerceAtLeast(-90.0)
    val north = (latitude + latSpan).coerceAtMost(90.0)
    val bounds = if (west >= -180 && east <= 180) "&bbox=$west,$south,$east,$north" else ""
    val url = "https://photon.komoot.io/api/?q=supermarket&lat=$latitude&lon=$longitude" +
        "&zoom=14&limit=35$bounds&osm_tag=shop:supermarket&osm_tag=shop:grocery" +
        "&osm_tag=shop:convenience&osm_tag=shop:department_store&osm_tag=shop:wholesale"
    val connection = URL(url).openConnection() as HttpURLConnection
    val json = try {
        connection.connectTimeout = 6_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", "Grocery Android (https://github.com/sormazi/grocery)")
        check(connection.responseCode == 200)
        JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
    } finally {
        connection.disconnect()
    }
    return rankNearbyStores(json, lat, lon, items)
}

private fun rankNearbyStores(json: JSONObject, lat: Double, lon: Double, items: List<Item>): List<NearbyStore> {
    val elements = json.getJSONArray("features")
    val open = items.filterNot(Item::done)
    val candidates = mutableListOf<NearbyStore>()
    for (i in 0 until elements.length()) {
        val element = elements.getJSONObject(i)
        val tags = element.optJSONObject("properties") ?: continue
        val coordinates = element.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
        val storeLat = coordinates.optDouble(1)
        val storeLon = coordinates.optDouble(0)
        val name = tags.optString("name").trim()
        if (name.isEmpty() || storeLat !in -90.0..90.0 || storeLon !in -180.0..180.0) continue
        val store = Store(name, storeLat, storeLon)
        val kind = tags.optString("osm_value")
        val address = listOf(tags.optString("housenumber"), tags.optString("street"),
            tags.optString("city")).filter(String::isNotBlank).joinToString(" ")
        val coverage = open.count { item ->
            when {
                techItems.containsMatchIn(item.name) -> kind == "department_store" || kind == "wholesale"
                homeItems.containsMatchIn(item.name) -> kind != "convenience"
                else -> true
            }
        }
        val meters = distanceMeters(lat, lon, store)
        if (meters <= 12_150) candidates.add(NearbyStore(store, address, meters, coverage))
    }
    val closest = mutableListOf<NearbyStore>()
    for (candidate in candidates.sortedBy(NearbyStore::meters)) {
        if (closest.none {
                it.store.name.equals(candidate.store.name, ignoreCase = true) &&
                    distanceMeters(it.store.lat, it.store.lon, candidate.store) < 75
            }) closest.add(candidate)
    }
    val best = closest.maxByOrNull(NearbyStore::matches)
    val nearestUseful = closest.firstOrNull { it.matches > 0 }
    return (listOfNotNull(nearestUseful, best) + closest).distinct().take(6)
}
