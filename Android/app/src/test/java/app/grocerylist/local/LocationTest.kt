package app.grocerylist.local

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Location disclosures, and what still works when Android grants none, only approximate, or no background location. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class LocationTest {
    @get:Rule val screen = createEmptyComposeRule()
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val phone get() = shadowOf(Fixture.context as android.app.Application)
    private var savedAvailable = false

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
        savedAvailable = Nearby.available
        Fixture.offline()
        Fixture.reset()
    }

    @After fun clean() {
        close()
        Nearby.available = savedAvailable
        Fixture.online()
        Fixture.reset()
        listOf("grocery_ui", "GroceryActivity", "nearby", "grocery", "house").forEach {
            Fixture.context.getSharedPreferences(it, 0).edit().clear().commit()
        }
    }

    private fun close() {
        controller?.pause()?.stop()?.destroy()
        controller = null
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun until(done: () -> Boolean) = screen.waitUntil(20_000) {
        Memory.queue.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    private fun launch(items: List<String> = listOf("milk"), onboarded: Boolean = true) {
        if (items.isNotEmpty()) Fixture.open { _, db -> db.saveList(items.map { Item(it) }) }
        if (onboarded) Fixture.context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        val fresh = Robolectric.buildActivity(GroceryActivity::class.java)
        controller = fresh
        val prefs = Fixture.context.getSharedPreferences("GroceryActivity", 0)
        prefs.edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        fresh.setup()
        until { !app.inventoryBusy }
        screen.waitForIdle()
    }

    private fun tap(text: String) {
        screen.onNodeWithText(text).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        screen.waitForIdle()
    }

    /** What Android reports once its prompts are answered. */
    private fun answer(vararg allowed: String) {
        val asked = shadowOf(app).lastRequestedPermission
        assertNotNull("Android was not asked", asked)
        phone.grantPermissions(*allowed)
        app.runOnUiThread {
            app.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions,
                IntArray(asked.requestedPermissions.size) { if (asked.requestedPermissions[it] in allowed) 0 else -1 })
        }
        shadowOf(Looper.getMainLooper()).idle()
        screen.waitForIdle()
    }

    private fun listStillWorks() {
        screen.onNodeWithText("milk").assertIsDisplayed()
        screen.onNodeWithContentDescription("Check milk").performClick()
        until { app.items.any { it.name == "milk" && it.done } }
        app.runOnUiThread { app.add("bread") }
        until { app.items.any { it.name == "bread" } }
        screen.onNodeWithText("bread").assertIsDisplayed()
    }

    @Test fun backgroundExplanationAppearsBeforeAndroidAsksAndNamesLocation() {
        launch(items = emptyList(), onboarded = false)
        screen.onNodeWithText("permissions").assertIsDisplayed()
        screen.onNodeWithText("precise location").assertIsDisplayed()
        screen.onNodeWithText("save or find stores. finding sends your rough location to a map service.").assertIsDisplayed()
        assertNull("Android is not asked before the explanation", shadowOf(app).lastRequestedPermission)

        tap("continue")
        val first = shadowOf(app).lastRequestedPermission
        assertTrue("foreground location is asked first", first.requestedPermissions.toSet().containsAll(setOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)))
        assertFalse("background location is not asked with the others", ACCESS_BACKGROUND_LOCATION in first.requestedPermissions)
        answer(*first.requestedPermissions)

        screen.onNodeWithText("store alerts").assertIsDisplayed()
        screen.onNodeWithText("even when the app is closed or not in use", substring = true).assertIsDisplayed()
        assertTrue("the explanation says location", screen.onAllNodesWithText("location", substring = true).fetchSemanticsNodes().isNotEmpty())
        screen.onNodeWithText("reminded about once", substring = true).assertIsDisplayed()
        assertFalse("Android is still not asked for background location", ACCESS_BACKGROUND_LOCATION in shadowOf(app).lastRequestedPermission.requestedPermissions)

        tap("continue")
        assertArrayEquals(arrayOf(ACCESS_BACKGROUND_LOCATION), shadowOf(app).lastRequestedPermission.requestedPermissions)
        answer(ACCESS_BACKGROUND_LOCATION)
    }

    @Test fun nearbyStoresExplanationAppearsBeforeTurningOnAndNamesBackgroundLocation() {
        Nearby.available = true
        launch()
        app.runOnUiThread { app.setContent { Surface { NoticeStores(app) } } }
        screen.onNodeWithText("nearby stores").assertIsOff().performClick()
        screen.onNodeWithText("even when the app is closed or not in use", substring = true).assertIsDisplayed()
        assertTrue("the explanation says location", screen.onAllNodesWithText("location", substring = true).fetchSemanticsNodes().isNotEmpty())
        screen.onNodeWithText("store nearby", substring = true).assertIsDisplayed()
        screen.onNodeWithText("rounded to about 100 meters", substring = true).assertIsDisplayed()
        screen.onNodeWithText("items are not sent", substring = true).assertIsDisplayed()
        assertNull("nothing is asked before agreeing", shadowOf(app).lastRequestedPermission)
        screen.onNodeWithText("not now").performClick()
        assertFalse(Nearby(app).enabled)
    }

    @Test fun withLocationRefusedTheListStillWorksAndFindingExplains() {
        launch()
        screen.onNodeWithText("milk").assertIsDisplayed()
        tap("stores")
        tap("> find nearby")
        tap("> near me")
        answer()
        screen.onNodeWithText("allow location in android settings, or search a city or zip.").assertIsDisplayed()
        assertFalse(app.isFinishing)
        tap("back")
        listStillWorks()
    }

    @Test fun withApproximateOnlyTheListStillWorksAndSavingExplainsPrecise() {
        phone.grantPermissions(ACCESS_COARSE_LOCATION, POST_NOTIFICATIONS)
        GroceryData(Fixture.context).stores = listOf(Store("corner shop", 40.0, -74.0))
        launch()
        screen.onNodeWithText("milk").assertIsDisplayed()
        tap("stores")
        screen.onNodeWithText("corner shop").assertIsDisplayed()
        app.runOnUiThread { app.saveStore("another shop") }
        answer(ACCESS_COARSE_LOCATION, POST_NOTIFICATIONS)
        screen.onNodeWithText("allow precise location in android settings.").assertIsDisplayed()
        assertNull("no alert geofence is registered without precise and background location",
            Reminders(Fixture.context).register(GroceryData(Fixture.context).stores))
        assertFalse(app.isFinishing)
        tap("back")
        listStillWorks()
    }

    @Test fun withBackgroundRefusedTheListStillWorksAndExplainsAllTheTime() {
        val was = Nearby.available
        try {
            Nearby.available = true
            phone.grantPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, POST_NOTIFICATIONS)
            GroceryData(Fixture.context).stores = listOf(Store("corner shop", 40.0, -74.0))
            launch()
            screen.onNodeWithText("milk").assertIsDisplayed()
            tap("stores")
            screen.onNodeWithText("corner shop").assertIsDisplayed()
            screen.onNodeWithText(backgroundLocationExplanation()).assertIsDisplayed()
            screen.onNodeWithText("choose \"allow all the time\".", substring = true).assertIsDisplayed()
            assertNull("no alert geofence is registered without background location",
                Reminders(Fixture.context).register(GroceryData(Fixture.context).stores))
            app.runOnUiThread { app.setContent { Surface { NoticeStores(app) } } }
            screen.onNodeWithText("nearby stores").assertIsOff().performClick()
            screen.onNodeWithText("agree").performClick()
            screen.onNodeWithText("nearby stores").assertIsOn()
            assertFalse(app.isFinishing)
        } finally { Nearby.available = was }
    }
}
