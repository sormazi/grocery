package app.grocerylist.local

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class Item(val name: String, val done: Boolean = false, val id: String = uuid())
internal data class Store(val name: String, val lat: Double, val lon: Double, val id: String = uuid())
private fun uuid() = UUID.randomUUID().toString()

internal class GroceryData(context: Context) {
    private val prefs = context.getSharedPreferences("grocery", Context.MODE_PRIVATE)

    private val app = context.applicationContext
    val items: List<Item> get() = Memory(app).use { it.readableDatabase.listItems() }

    fun legacyItems() = read("items") { Item(getString("name").lowercase(), optBoolean("done"), getString("id")) }

    var stores: List<Store>
        get() = read("stores") { Store(getString("name"), getDouble("lat"), getDouble("lon"), getString("id")) }
        set(value) = write("stores", value) {
            JSONObject().put("id", id).put("name", name).put("lat", lat).put("lon", lon)
        }

    /** Geofences are limited to 100, so a restore never goes past that. */
    fun missing(saved: List<Store>): List<Store> {
        val here = stores
        val room = 100 - here.size - (if (oneTimeStore == null) 0 else 1)
        return saved.filter { row -> here.none { it.id == row.id || (it.name == row.name && it.lat == row.lat && it.lon == row.lon) } }
            .take(room.coerceAtLeast(0))
    }

    var oneTimeStore: Store?
        get() = read("oneTimeStore") { Store(getString("name"), getDouble("lat"), getDouble("lon"), getString("id")) }.firstOrNull()
        set(value) = write("oneTimeStore", listOfNotNull(value)) {
            JSONObject().put("id", id).put("name", name).put("lat", lat).put("lon", lon)
        }

    fun observeOneTimeStore(change: (Store?) -> Unit): () -> Unit {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "oneTimeStore") change(oneTimeStore)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun inVisit(id: String) = prefs.getBoolean("visit:$id", false)

    fun setVisit(id: String, inside: Boolean) {
        val editor = prefs.edit()
        if (inside) editor.putBoolean("visit:$id", true) else editor.remove("visit:$id")
        editor.apply()
    }

    private fun <T> read(key: String, decode: JSONObject.() -> T): List<T> {
        val array = JSONArray(prefs.getString(key, "[]") ?: "[]")
        return List(array.length()) { array.getJSONObject(it).decode() }
    }

    private fun <T> write(key: String, values: List<T>, encode: T.() -> JSONObject) {
        val array = JSONArray()
        values.forEach { array.put(it.encode()) }
        prefs.edit().putString(key, array.toString()).apply()
    }
}

private val listMarker = Regex("""^(?:[-•*]|[0-9]+[.)])\s+""")

internal fun formattedItems(text: String): List<String>? {
    val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    if (lines.size < 2 || lines.any { !listMarker.containsMatchIn(it) }) return null
    return lines.map { it.replaceFirst(listMarker, "").trim().lowercase() }
}

internal fun splitItems(text: String, spoken: Boolean): List<String> {
    val clean = text.withoutControls()
    if (!spoken) formattedItems(clean)?.let { return it }
    val normalized = if (spoken) clean.replace(
        Regex("(^|[,\\s])next(?=[,\\s.!?]|$)", RegexOption.IGNORE_CASE), "$1,"
    ) else clean
    return normalized.split(',', '\n').map {
        it.trim().let { name -> if (spoken) name.trimEnd('.', '!', '?').trimEnd() else name }.lowercase()
    }.filter(String::isNotEmpty)
}
