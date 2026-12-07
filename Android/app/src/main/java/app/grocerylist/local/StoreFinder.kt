package app.grocerylist.local

import android.location.Location
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder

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
    val latitude = kotlin.math.round(lat * 1000) / 1000
    val longitude = kotlin.math.round(lon * 1000) / 1000
    val query = """[out:json][timeout:12];nwr(around:12000,$latitude,$longitude)
        ["shop"~"^(supermarket|grocery|convenience|department_store|wholesale)$"]["name"];out center 500;"""
    val connection = URL("https://overpass-api.de/api/interpreter").openConnection() as java.net.HttpURLConnection
    val body = "data=" + URLEncoder.encode(query, "UTF-8")
    val json = try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        connection.setRequestProperty("User-Agent", "Grocery Android (https://github.com/sormazi/grocery)")
        connection.outputStream.use { it.write(body.toByteArray()) }
        check(connection.responseCode == 200)
        JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
    } finally {
        connection.disconnect()
    }
    return rankNearbyStores(json, lat, lon, items)
}

internal fun rankNearbyStores(json: JSONObject, lat: Double, lon: Double, items: List<Item>): List<NearbyStore> {
    check(!json.has("remark"))
    val elements = json.getJSONArray("elements")
    val open = items.filterNot(Item::done)
    val candidates = mutableListOf<NearbyStore>()
    for (i in 0 until elements.length()) {
        val element = elements.getJSONObject(i)
        val tags = element.optJSONObject("tags") ?: continue
        val coordinates = element.optJSONObject("center") ?: element
        val storeLat = coordinates.optDouble("lat")
        val storeLon = coordinates.optDouble("lon")
        val name = tags.optString("name").trim()
        if (name.isEmpty() || storeLat !in -90.0..90.0 || storeLon !in -180.0..180.0) continue
        val store = Store(name, storeLat, storeLon)
        val kind = tags.optString("shop")
        val address = listOf(tags.optString("addr:housenumber"), tags.optString("addr:street"),
            tags.optString("addr:city")).filter(String::isNotBlank).joinToString(" ")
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
