package app.grocerylist.local

import android.Manifest.permission.*
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Store detection against sample answers. No request leaves the test. */
@RunWith(RobolectricTestRunner::class)
class NearbyTest {
    private var time = 1_800_000_000_000L
    private val context get() = Fixture.context
    private val nearby get() = Nearby(context) { time }
    private val prefs get() = context.getSharedPreferences("nearby", 0)
    private val alerts get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private var asked = mutableListOf<Any>()
    private var shop = Shop("Corner Market", setOf("grocery"), "Google Maps")
    private var found = Search(listOf(Spot("one", 40.0, -74.0), Spot("two", 40.0005, -74.0)), false)

    @Before fun start() {
        Fixture.reset()
        prefs.edit().clear().commit()
        shadowOf(context.applicationContext as Application)
            .grantPermissions(ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION, POST_NOTIFICATIONS)
        Nearby.available = true
        Nearby.source = object : StoreSource {
            override fun near(lat: Double, lon: Double, kinds: Set<String>) = found.also { asked.add(kinds) }
            override fun describe(id: String) = shop.also { asked.add(id) }
        }
        list("milk", "eggs", "ibuprofen")
        nearby.enabled = true
    }
    @After fun clean() {
        Nearby.available = BuildConfig.STORES_URL.isNotEmpty()
        Nearby.source = RelayStores
        prefs.edit().clear().commit()
        alerts.setNotificationsEnabled(true)
        context.getSystemService(NotificationManager::class.java).cancelAll()
        Fixture.reset()
    }
    private fun list(vararg names: String) = Fixture.open { _, db -> db.saveList(names.map { Item(it) }) }

    @Test fun itemsMapToKindsOfStore() {
        fun kinds(vararg names: String, at: Set<String>) = names.forEach { assertEquals(it, at, kindsFor(it)) }
        kinds("milk", "Dragon Fruit", "ginger beer", "white wine vinegar", "paper towels", "ginger", at = setOf("grocery"))
        kinds("wood screws", "Paint", at = setOf("hardware"))
        kinds("ibuprofen", at = setOf("pharmacy"))
        kinds("red wine", at = setOf("liquor"))
        kinds("dog food", at = setOf("pet", "grocery"))
        assertTrue("electronics" in kindsFor("aa batteries"))
    }

    @Test fun searchKeepsOnlyIdsAndPlaces() {
        nearby.search(40.0, -74.0)
        assertEquals(listOf(setOf("grocery", "pharmacy")), asked)
        assertEquals(found.spots, nearby.spots)
        assertEquals(setOf("id", "lat", "lon"), org.json.JSONArray(prefs.getString("spots", "")).getJSONObject(0).keys().asSequence().toSet())
        assertFalse(nearby.due(setOf("grocery")))
        assertTrue("a new kind of item searches again", nearby.due(setOf("grocery", "hardware")))
        assertFalse(nearby.due(emptySet()))
    }

    @Test fun placesAreErasedBeforeThirtyDays() {
        nearby.search(40.0, -74.0)
        time += KEEP_MS
        assertEquals(emptyList<Spot>(), nearby.spots)
        assertFalse(prefs.contains("spots"))
        assertTrue(nearby.due(setOf("grocery")))
    }

    @Test fun alertsOnceForTheClosestStoreWithItsLikelyItems() {
        assertTrue(nearby.arrive(found.spots, 40.0004, -74.0))
        assertEquals(listOf<Any>("two"), asked)
        val alert = alerts.allNotifications.single()
        assertEquals("Near Corner Market", alert.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("2 of 3 may be here: milk, eggs", alert.extras.getString(Notification.EXTRA_TEXT))
        assertEquals("Google Maps", alert.extras.getString(Notification.EXTRA_SUB_TEXT))
        assertFalse("the next store has to wait", nearby.arrive(found.spots, 40.0, -74.0))
        time += 3_600_000
        assertTrue(nearby.arrive(found.spots, 40.0004, -74.0))
        assertEquals("the same store waits longer", listOf<Any>("two", "one"), asked)
    }

    @Test fun staysQuietWhenNothingFits() {
        shop = Shop("Hill Hardware", setOf("hardware"), "Google Maps")
        assertFalse(nearby.arrive(found.spots, 40.0, -74.0))
        assertFalse("too far away", nearby.arrive(found.spots, 40.01, -74.0))
        list()
        asked.clear()
        assertFalse(nearby.arrive(found.spots, 40.0, -74.0))
        assertEquals("an empty list costs no lookup", 0, asked.size)
        assertEquals(0, alerts.size())
    }

    @Test fun talkIsNothingToShopFor() {
        list("lol", "where are you?")
        assertFalse(nearby.arrive(found.spots, 40.0, -74.0))
        assertFalse(Reminders(context).notify(Store("mine", 40.0, -74.0), GroceryData(context).items))
        list("milk", "lol")
        assertTrue(nearby.arrive(found.spots, 40.0, -74.0))
        assertEquals("1 of 1 may be here: milk", alerts.allNotifications.single().extras.getString(Notification.EXTRA_TEXT))
    }

    @Test fun savedAndMutedStoresAreSkipped() {
        GroceryData(context).stores = listOf(Store("mine", 40.0, -74.0))
        assertFalse(nearby.arrive(found.spots, 40.0, -74.0))
        GroceryData(context).stores = emptyList()
        NearbyReceiver().onReceive(context, Intent("app.grocerylist.local.MUTE_NEARBY").putExtra("id", "one"))
        assertFalse(nearby.arrive(found.spots.take(1), 40.0, -74.0))
        assertEquals(0, asked.size)
        nearby.enabled = false
        assertEquals("mutes outlive a switch off", setOf("one"), nearby.muted)
    }

    @Test fun turningOffErasesPlacesAndSearchesNoMore() {
        nearby.search(40.0, -74.0)
        nearby.enabled = false
        assertFalse(prefs.contains("spots"))
        assertFalse(prefs.contains("area"))
        nearby.search(40.0, -74.0)
        assertFalse("a late answer is dropped", prefs.contains("spots"))
        Nearby.available = false
        nearby.enabled = true
        assertFalse("nothing to turn on without a server", nearby.enabled)
    }

    @Test fun requestIsRoundedAndNamesNoItem() {
        assertEquals("""{"op":"near","lat":40.712,"lon":-74.006,"kinds":["grocery","pharmacy"]}""".let(::JSONObject).toString(),
            nearRequest(40.712345, -74.00567, setOf("pharmacy", "grocery")).toString())
    }

    @Test fun readsServerAnswers() {
        val search = parseSearch(JSONObject("""{"stores":[{"id":"a","lat":1.5,"lon":2},{"id":"a","lat":1.5,"lon":2},{"id":"b","lat":99,"lon":2}],"full":true}"""))
        assertEquals(Search(listOf(Spot("a", 1.5, 2.0)), true), search)
        assertEquals(Shop("Corner Market", setOf("grocery"), "Google Maps"),
            parseShop(JSONObject("""{"name":"Corner Market","kinds":["grocery"],"credit":"Google Maps"}""")))
        assertTrue(Spot("x".repeat(400), 0.0, 0.0).fence.length <= 100)
    }
}
