package app.grocerylist.local

import android.app.job.JobScheduler
import android.os.Looper
import android.util.Base64
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.IOException

/** Behaves like supabase/backup/schema.sql for one account on one day. The real rules are tested in supabase/tests/backup.cjs. */
private class FakeCloud : BackupServer {
    class Row(val id: String, val device: String, val at: Long, val content: ByteArray)
    var rows = listOf<Row>()
    val calls = mutableListOf<String>()
    var down = false
    var refuse: String? = null
    private var clock = 1_800_000_000_000L
    fun put(device: String, content: ByteArray) {
        clock += 60_000
        rows = listOf(Row("copy-$clock", device, clock, content)) + rows.filterNot { it.device == device }
    }
    override fun call(function: String, body: JSONObject): JSONObject {
        if (down) throw IOException("offline")
        refuse?.let { throw AccountError(it) }
        calls += function
        return when (function) {
            "save_backup" -> {
                if (body.getBoolean("replace_all")) rows = emptyList()
                put(body.getString("device"), Base64.decode(body.getString("content"), Base64.NO_WRAP))
                JSONObject().put("saved_ms", clock)
            }
            "list_backups" -> JSONObject().put("copies", JSONArray(rows.map {
                JSONObject().put("id", it.id).put("device", it.device).put("saved_ms", it.at)
            }))
            "read_backup" -> JSONObject().apply {
                rows.firstOrNull { it.id == body.getString("copy") }?.let { put("content", Base64.encodeToString(it.content, Base64.NO_WRAP)) }
            }
            "delete_backups" -> { rows = emptyList(); JSONObject() }
            else -> error(function)
        }
    }
}

private object PlainBox : PhraseBox {
    var broken = false
    override fun seal(phrase: String) = phrase.reversed()
    override fun open(sealed: String) = if (broken) error("key lost") else sealed.reversed()
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class CloudBackupTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val phrase = "correct horse battery"
    private val cloud = FakeCloud()
    private val context get() = Fixture.context
    private val realBox = CloudBackup.box
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val market = Store("market", 40.7, -74.0, "s1")

    @Before fun setUp() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
            .apply { isAccessible = true }.set(null, null)
        CloudBackup.server = { cloud }
        CloudBackup.box = PlainBox
        PlainBox.broken = false
    }
    @After fun clean() {
        controller?.pause()?.stop()?.destroy()
        idle()
        CloudBackup.server = null
        CloudBackup.box = realBox
        Fixture.reset()
    }

    private fun idle() {
        repeat(3) {
            Household.network.submit {}.get()
            Memory.queue.submit {}.get()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
    private fun until(done: () -> Boolean) = screen.waitUntil(30_000) { idle(); done() }
    private fun signIn(user: String? = "me") {
        context.getSharedPreferences("house", 0).edit().putString("uid", user).commit()
        controller?.let { app.household.uid = user }
    }
    private fun <T> edit(body: android.database.sqlite.SQLiteDatabase.() -> T) = Fixture.open { _, db -> db.body() }
    private fun save() = CloudBackup.save(context, cloud)
    private fun problem(work: () -> Unit) = try { work(); null } catch (e: AccountError) { e.display }

    /** What another phone saved: two list items, milk at home with one purchase, and a store. */
    private fun oldPhone(locked: Boolean = false): Snapshot {
        val saved = Snapshot(listOf(Item("eggs", false, "i1"), Item("tea", true, "i2")), listOf(Stock("h1", "milk", "kitchen", "low")),
            listOf(Event("e1", 1, "m1", "milk", "purchase", "manual", 5, null, "t1", "h1", "have")), emptyList())
        val content = saved.encode(1, listOf(market))
        cloud.put("old", if (locked) Archive.seal(content, phrase) else Archive.pack(content))
        return saved
    }
    private fun open(seen: Boolean = false) {
        if (seen) {
            context.getSharedPreferences("grocery_ui", 0).edit().putBoolean("v116WhatsNewSeen", true).commit()
            context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        }
        controller = Robolectric.buildActivity(GroceryActivity::class.java).setup()
        until { !app.inventoryBusy }
    }
    private fun tap(text: String) { screen.onNodeWithText(text).apply { runCatching { performScrollTo() } }.performClick(); idle() }

    // Saving

    @Test fun savesOnlyChangesAndOnlyForTheAccountThatTurnedItOn() {
        edit { saveList(listOf(Item("eggs", false, "i1"))) }
        GroceryData(context).stores = listOf(market)
        signIn()
        save()
        assertTrue(cloud.calls.isEmpty())
        CloudBackup.turnOn(context, null)
        save(); save()
        assertEquals(listOf("save_backup"), cloud.calls)
        val content = Archive.unpack(cloud.rows.single().content)
        assertEquals(edit { snapshot() }, decodeSnapshot(content).first)
        assertEquals(listOf(market), decodeStores(content))
        edit { saveList(listOf(Item("eggs", true, "i1"))) }
        signIn("someone else")
        save()
        signIn(null)
        save()
        assertEquals(1, cloud.calls.size)
        signIn()
        save()
        assertEquals(2, cloud.calls.size)
    }

    @Test fun aNewEmptyPhoneSavesNothing() {
        signIn(); CloudBackup.turnOn(context, null)
        save()
        assertTrue(cloud.calls.isEmpty())
    }

    @Test fun aLockedBackupIsNeverSavedUnlocked() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, phrase)
        save()
        val copy = cloud.rows.single().content
        assertFalse(Archive.packed(copy))
        assertEquals(edit { snapshot() }, decodeSnapshot(Archive.open(copy, phrase)).first)
        edit { saveList(listOf(Item("tea"))) }
        PlainBox.broken = true
        assertEquals("enter your recovery phrase again", problem { save() })
        assertSame(copy, cloud.rows.single().content)
    }

    @Test fun addingAPhraseAndErasingReplaceOlderCopiesEvenAfterAFailure() {
        oldPhone()
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, null)
        save()
        assertEquals(2, cloud.rows.size)
        CloudBackup.setPhrase(context, phrase)
        cloud.down = true
        assertThrows(IOException::class.java) { save() }
        cloud.down = false
        save()
        assertFalse(Archive.packed(cloud.rows.single().content))
        cloud.put("old", byteArrayOf(1))
        save()
        assertEquals(2, cloud.rows.size)
        CloudBackup.replaceCopies(context)
        save()
        assertEquals(CloudBackup.device(context), cloud.rows.single().device)
    }

    @Test fun tooLargeIsRefusedBeforeSending() {
        val random = java.util.Random(1)
        edit { saveList(List(9_000) { Item(CharArray(400) { ('a' + random.nextInt(26)) }.concatToString()) }) }
        signIn(); CloudBackup.turnOn(context, null)
        assertTrue("too much history" in problem { save() }!!)
        assertTrue(cloud.calls.isEmpty())
    }

    @Test fun leavingTheAppSchedulesASaveAndTheJobReportsRefusals() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, null)
        open(seen = true)
        val jobs = context.getSystemService(JobScheduler::class.java)
        assertNull(jobs.getPendingJob(CloudBackup.JOB))
        controller!!.pause().stop()
        assertNotNull(jobs.getPendingJob(CloudBackup.JOB))
        val job = Robolectric.buildService(CloudJob::class.java).create().get()
        val params = org.robolectric.util.ReflectionHelpers.callConstructor(android.app.job.JobParameters::class.java)
        cloud.refuse = "sign in again"
        job.onStartJob(params); idle()
        assertEquals("sign in again", CloudBackup.prefs(context).getString("problem", null))
        cloud.refuse = null
        job.onStartJob(params); idle()
        assertNull(CloudBackup.prefs(context).getString("problem", null))
        assertEquals(1, cloud.rows.size)
        controller!!.start().resume()
    }

    // Restoring

    @Test fun aNewPhoneGetsEverythingBackAndKeepsSaving() {
        val saved = oldPhone()
        open()
        screen.onNodeWithText("welcome to grocery").assertIsDisplayed()
        tap("back up or restore with email")
        screen.onNodeWithText("email").assertExists()
        signIn()
        until { app.backup.preview != null }
        assertEquals("nothing is saved before the choice", 1, cloud.rows.size)
        screen.onNodeWithText("will add 2 list items · 1 home item · 1 history entry · 1 saved store").assertExists()
        tap("restore")
        until { app.cloud.on && app.cloud.busy.isEmpty() && !app.inventoryBusy }
        assertEquals(saved.checklist, app.items)
        assertEquals("milk" to 1, app.stock.single().run { name to count })
        assertEquals(listOf(market), app.stores)
        assertEquals(2, cloud.rows.size)
        assertEquals(edit { snapshot() }, decodeSnapshot(Archive.unpack(cloud.rows.first().content)).first)
        tap("go to my list")
        screen.onNodeWithText("eggs").assertIsDisplayed()
        assertTrue(app.walkthroughSeen)
    }

    @Test fun aLockedBackupNeedsItsPhraseAndStaysLocked() {
        oldPhone(locked = true)
        open()
        tap("back up or restore with email")
        signIn()
        until { app.backup.chosen != null }
        app.backup.phrase = "wrong wrong wrong"
        app.backup.unlock()
        until { app.backup.busy.isEmpty() }
        assertTrue("wrong recovery phrase" in app.backup.message)
        assertFalse(app.cloud.on)
        app.backup.phrase = phrase
        app.backup.unlock()
        until { app.backup.preview != null }
        tap("restore")
        until { app.cloud.on && app.cloud.busy.isEmpty() && !app.inventoryBusy }
        assertTrue(app.cloud.locked)
        assertEquals(2, app.items.size)
        assertFalse(cloud.rows.any { Archive.packed(it.content) })
        assertEquals(2, decodeSnapshot(Archive.open(cloud.rows.first().content, phrase)).first.checklist.size)
    }

    @Test fun skippingKeepsTheOldCopyAndStartsTheTour() {
        oldPhone()
        open()
        tap("back up or restore with email")
        signIn()
        until { app.backup.preview != null }
        tap("cancel")
        tap("skip and back up this phone")
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertEquals("old", cloud.rows.single().device)
        assertTrue(app.items.isEmpty())
        tap("continue")
        screen.onNodeWithText("1/9 · add an item").assertExists()
    }

    @Test fun startingWithoutAnAccountGoesToTheTourAndSendsNothing() {
        open()
        tap("start without an account")
        screen.onNodeWithText("welcome to grocery").assertDoesNotExist()
        assertFalse(app.walkthroughSeen)
        assertTrue(cloud.calls.isEmpty())
        // Closing the app during the tour does not bring the question back.
        controller!!.pause().stop().destroy()
        open()
        screen.onNodeWithText("welcome to grocery").assertDoesNotExist()
    }

    @Test fun peopleWhoAlreadyHaveTheAppSeeOneLineAndCanDismissIt() {
        edit { saveList(listOf(Item("eggs"))) }
        open(seen = true)
        screen.onNodeWithText("welcome to grocery").assertDoesNotExist()
        screen.onNodeWithText("new · back up your list with your email").assertIsDisplayed()
        screen.onNodeWithText("show").performClick(); idle()
        screen.onNodeWithText("online backup").assertIsDisplayed()
        screen.onNodeWithText("save backup file").assertDoesNotExist()
        tap("> use a backup file instead")
        screen.onNodeWithText("save backup file").assertExists()
    }

    @Test fun withoutTheFeatureNothingChanges() {
        CloudBackup.server = null
        open()
        screen.onNodeWithText("welcome to grocery").assertDoesNotExist()
        assertFalse(app.cloud.on)
    }

    @Test fun turningOffDeletesCopiesAndFailureKeepsItOn() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, null)
        open(seen = true)
        app.cloud.save()
        until { cloud.rows.size == 1 && app.cloud.busy.isEmpty() }
        cloud.down = true
        app.cloud.turnOff()
        until { app.cloud.busy.isEmpty() }
        assertTrue(app.cloud.on)
        assertTrue(app.cloud.message.isNotEmpty())
        cloud.down = false
        app.cloud.turnOff()
        until { app.cloud.busy.isEmpty() }
        assertFalse(app.cloud.on)
        assertTrue(cloud.rows.isEmpty())
        assertEquals(1, app.items.size)
    }

    @Test fun turningOffAndRemovingThePhraseCanBeUndone() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, phrase)
        open(seen = true)
        app.cloud.save()
        until { cloud.rows.size == 1 && app.cloud.busy.isEmpty() }
        fun wait() { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(CloudModel.UNDO_MS + 1_000L)); idle() }
        app.cloud.turnOffSoon(); idle()
        assertTrue(app.cloud.undoable.isNotEmpty())
        assertEquals("nothing is deleted while undo is offered", 1, cloud.rows.size)
        app.cloud.undo(); wait()
        assertTrue(app.cloud.on)
        assertEquals(1, cloud.rows.size)
        app.cloud.removePhraseSoon(); wait()
        until { app.cloud.busy.isEmpty() }
        assertFalse(app.cloud.locked)
        assertTrue(Archive.packed(cloud.rows.single().content))
        // Leaving the app does not cancel what was asked for.
        app.cloud.turnOffSoon()
        controller!!.pause().stop()
        idle()
        assertTrue(cloud.rows.isEmpty())
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(CloudBackup.JOB))
        controller!!.start().resume()
        assertFalse(app.cloud.on)
    }

    @Test fun aBackupWithNothingNewStillTurnsBackupOn() {
        val saved = oldPhone()
        edit { restore(saved, previewRestore(saved).first) }
        GroceryData(context).stores = listOf(market)
        signIn()
        open(seen = true)
        app.cloud.begin(app.backup)
        until { app.backup.preview != null }
        assertEquals(0, app.backup.preview!!.changes)
        app.backup.nothingToAdd()
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertFalse(app.cloud.deciding)
        assertEquals(2, cloud.rows.size)
    }

    @Test fun signingOutStopsSavingButKeepsCopies() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, phrase)
        open(seen = true)
        app.cloud.save()
        until { cloud.rows.size == 1 && app.cloud.busy.isEmpty() }
        val device = CloudBackup.device(context)
        app.cloud.signedOut()
        assertFalse(app.cloud.on)
        assertFalse(CloudBackup.prefs(context).contains("phrase"))
        assertEquals(device, CloudBackup.device(context))
        assertEquals(1, cloud.rows.size)
    }

    @Test fun erasingHistoryReplacesOnlineCopies() {
        oldPhone()
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, null)
        open(seen = true)
        app.eraseHistory(); idle()
        save()
        val left = decodeSnapshot(Archive.unpack(cloud.rows.single().content)).first
        assertTrue(left.events.isEmpty())
        assertEquals("eggs", left.checklist.single().name)
    }

    @Test fun beingOfflineWhenTurningOnSavesLater() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn()
        open(seen = true)
        cloud.down = true
        app.cloud.turnOn(null)
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertEquals("", app.cloud.message)
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(CloudBackup.JOB))
    }

    @Test fun damagedStoresAreRejectedAndTheLimitHolds() {
        val snapshot = Snapshot(emptyList(), emptyList(), emptyList(), emptyList())
        assertTrue(decodeStores(snapshot.encode(1)).isEmpty())
        assertThrows(BackupError::class.java) { decodeStores(snapshot.encode(1, listOf(market.copy(lat = 91.0)))) }
        val data = GroceryData(context)
        data.stores = List(98) { Store("s$it", 1.0, it.toDouble(), "id$it") }
        assertEquals(2, data.missing(List(5) { Store("n$it", 2.0, it.toDouble(), "new$it") } + data.stores).size)
        assertTrue(data.missing(listOf(data.stores[0].copy(id = "other"))).isEmpty())
    }
}
