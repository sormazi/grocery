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
    /** Shared lists on the server: id to name, and the changes in each. */
    val lists = linkedMapOf<String, String>()
    val changes = mutableMapOf<String, MutableList<JSONObject>>()
    var refuseSync = false
    private fun house(body: JSONObject): JSONObject {
        val list = body.optString("house")
        when (body.getString("command")) {
            "create" -> {
                val id = "new-${lists.size}"
                lists[id] = body.getJSONObject("options").getString("name")
                return house(JSONObject().put("command", "status")).put("house", id)
            }
            "sync" -> {
                if (refuseSync) throw AccountError("could not complete request · try again")
                if (list !in lists) return JSONObject()
                val log = changes.getOrPut(list) { mutableListOf() }
                body.getJSONArray("ops").objects().forEach { op -> if (log.none { it.getString("id") == op.getString("id") }) log += op }
                val after = body.getInt("after_seq")
                return JSONObject().put("house", list).put("revision", log.size).put("changes", JSONArray(
                    log.withIndex().drop(after).take(2).map { (at, op) -> JSONObject().put("seq", at + 1).put("actor", "me").put("payload", op) }))
            }
        }
        return JSONObject().put("lists", JSONArray(lists.map { (id, name) ->
            JSONObject().put("id", id).put("name", name).put("temporary", false).put("owner", "me") }))
    }
    var refuse: String? = null
    private var clock = 1_800_000_000_000L
    fun put(device: String, content: ByteArray) {
        clock += 60_000
        rows = listOf(Row("copy-$clock", device, clock, content)) + rows.filterNot { it.device == device }
    }
    override fun call(function: String, body: JSONObject): JSONObject {
        if (down) throw IOException("offline")
        refuse?.let { throw AccountError(it) }
        if (function == "grocery_v2") return house(body)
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
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        if (seen) {
            context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        }
        controller = Robolectric.buildActivity(GroceryActivity::class.java).setup()
        until { !app.inventoryBusy }
    }
    private fun tap(text: String) { screen.onAllNodesWithText(text).filterToOne(hasClickAction()).apply { runCatching { performScrollTo() } }.performClick(); idle() }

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

    /** From the line above an empty list, to signed in. */
    private fun restore() {
        tap("restore")
        screen.onNodeWithText("sign in with the email you used before.").assertIsDisplayed()
        screen.onAllNodesWithText("sign in").filterToOne(hasClickAction()).performClick(); idle()
        if (BuildConfig.GMAIL_SIGN_IN) screen.onNodeWithText("> use another email").performScrollTo().performClick()
        screen.onNodeWithText("email").assertExists()
        signIn()
    }

    @Test fun aNewPhoneGetsEverythingBackAndLandsOnTheList() {
        val saved = oldPhone()
        open()
        screen.onNodeWithText("used wingding before?").assertIsDisplayed()
        restore()
        until { app.backup.preview != null }
        assertEquals("nothing is saved before the choice", 1, cloud.rows.size)
        screen.onNodeWithText("adds 2 list items · 1 home item · 1 history entry · 1 saved store").assertExists()
        tap("restore")
        until { app.backup.restored == 1 && !app.inventoryBusy }
        assertEquals(saved.checklist, app.items)
        assertEquals("milk" to 1, app.stock.single().run { name to count })
        assertEquals(listOf(market), app.stores)
        screen.onNodeWithText("eggs").assertIsDisplayed()
        screen.onNodeWithText("restored 2 list items", substring = true).assertIsDisplayed()
        screen.onNodeWithText("used wingding before?").assertDoesNotExist()
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertEquals(setOf("old", CloudBackup.device(context)), cloud.rows.map { it.device }.toSet())
    }

    @Test fun restoringWithoutTurningBackupOn() {
        oldPhone()
        open()
        restore()
        until { app.backup.preview != null }
        screen.onNodeWithText("back up this phone").performScrollTo().assertIsOn().performClick()
        tap("restore")
        until { app.backup.restored == 1 && !app.inventoryBusy && app.cloud.busy.isEmpty() }
        assertFalse(app.cloud.on || app.cloud.starting)
        assertEquals("old", cloud.rows.single().device)
    }

    // Shared lists

    private fun add(vararg names: String) = listOperation(names.map { Change(Item(it, false, "id-$it"), "add", "typed") })
    private fun party() {
        cloud.lists["l1"] = "party"
        cloud.changes["l1"] = mutableListOf(add("cake"), add("chips"), add("cups"))
    }
    private fun names(copy: ListCopy) = JSONObject(copy.data).getJSONArray("rows").objects().map { it.getString("name") }
    private fun savedLists() = decodeLists(Archive.unpack(cloud.rows.first().content))

    @Test fun everySharedListIsSavedAsItIsNow() {
        party()
        cloud.lists["l2"] = "home"
        signIn(); CloudBackup.turnOn(context, null)
        // This phone has the first change of one list and one it has not sent. The other list was never opened here.
        Fixture.open("shared-me-l1.db") { _, db ->
            db.receive(JSONArray().put(JSONObject().put("seq", 1).put("actor", "me").put("payload", cloud.changes["l1"]!![0])))
            db.enqueue(add("ice"))
        }
        save()
        assertEquals(listOf("party", "home"), savedLists().map(ListCopy::name))
        assertEquals(listOf("ice", "cups", "chips", "cake"), names(savedLists().first()))
        Fixture.open("shared-me-l1.db") { _, db -> assertEquals("the phone's copy is not touched", 1L, db.cursor()) }
        // Another member's change is a reason to save again. Nothing new is not.
        save()
        assertEquals(1, cloud.calls.size)
        assertTrue(CloudBackup.prefs(context).getLong("checked", 0) > 0)
        cloud.changes["l1"]!! += add("juice")
        save()
        assertEquals(2, cloud.calls.size)
        assertTrue("juice" in names(savedLists().first()))
        cloud.lists.remove("l1")
        save()
        assertEquals(listOf("home"), savedLists().map(ListCopy::name))
    }

    @Test fun whatWasCopiedFromAPersonalListIsStillMarkedAfterARestore() {
        party()
        val milk = Stock("h1", "milk", "kitchen", "low")
        val sale = JSONObject().put("row", "r1").put("time", 5).put("stock", "h1").put("trip", "t1")
        cloud.changes["l1"]!! += operation("import").put("stock", JSONArray().put(milk.json())).put("sales", JSONArray().put(sale))
        cloud.changes["l1"]!! += listOperation(listOf(Change(Item("cake", true, "id-cake"), "check", "typed")))
        cloud.changes["l1"]!! += operation("buy").put("rows", JSONArray().put(Item("cake", true, "id-cake").json()))
        signIn(); CloudBackup.turnOn(context, null)
        save()
        val again = HouseholdState().apply { apply(JSONObject(savedLists().single().data).put("kind", "list").put("id", "new").put("time", 9), "me") }
        assertEquals(2, again.stock.size)
        assertEquals("not what was bought in the list itself", setOf("h1"), again.copied)
        assertEquals(setOf("t1:h1"), again.copiedSales)
    }

    @Test fun aRefusedListKeepsWhatThisPhoneHas() {
        party()
        signIn(); CloudBackup.turnOn(context, null)
        edit { saveList(listOf(Item("eggs"))) }
        Fixture.open("shared-me-l1.db") { _, db -> db.enqueue(add("ice")) }
        cloud.refuseSync = true
        save()
        assertEquals(listOf("ice"), names(savedLists().single()))
    }

    @Test fun aDailySaveIsPlannedUntilBackupStopsAndSkipsAnUnusedPhone() {
        val jobs = context.getSystemService(JobScheduler::class.java)
        signIn(); CloudBackup.turnOn(context, null)
        val job = jobs.getPendingJob(CloudBackup.DAILY)!!
        assertTrue(job.isPeriodic && job.isPersisted)
        assertEquals(DAY, job.intervalMillis)
        assertFalse(CloudBackup.unused(context))
        CloudBackup.prefs(context).edit().putLong("opened", System.currentTimeMillis() - 8 * DAY).commit()
        assertTrue(CloudBackup.unused(context))
        CloudBackup.pause(context)
        assertNull(jobs.getPendingJob(CloudBackup.DAILY))
        assertTrue(CloudBackup.resume(context))
        assertNotNull(jobs.getPendingJob(CloudBackup.DAILY))
        CloudBackup.forget(context)
        assertNull(jobs.getPendingJob(CloudBackup.DAILY))
    }

    private fun copies() = listOf(ListCopy("gone", "party", false,
        JSONObject(add("cake", "chips").toString()).put("stock", JSONArray(listOf(Stock("h9", "soap", "bathroom", "low").json())))
            .put("sales", JSONArray(listOf(JSONObject().put("row", "x").put("time", 5).put("stock", "h9").put("trip", "t"))))
            .apply { remove("id"); remove("kind"); remove("time") }.toString()))
    private fun withLists() {
        val saved = Snapshot(listOf(Item("eggs", false, "i1")), emptyList(), emptyList(), emptyList())
        cloud.put("old", Archive.pack(saved.encode(1, listOf(market), copies())))
    }

    @Test fun aListThisAccountIsNotInCanComeBackAsANewOne() {
        withLists()
        open()
        restore()
        until { app.backup.preview != null }
        screen.onNodeWithText("not in this account: party.", substring = true).assertExists()
        screen.onNodeWithText("add as new").performScrollTo().assertIsOff().performClick()
        cloud.refuseSync = true
        tap("restore")
        until { app.backup.restored == 1 && !app.inventoryBusy }
        assertTrue("couldn't bring back" in app.backup.message)
        assertEquals("the rest is restored", listOf(market), app.stores)
        assertEquals("eggs", app.items.single().name)
        // A second try fills the same list.
        cloud.refuseSync = false
        bringBack(context, cloud, copies())
        bringBack(context, cloud, copies())
        assertEquals(listOf("party"), cloud.lists.values.toList())
        val state = HouseholdState()
        cloud.changes.values.single().single().let { state.apply(it, null) }
        assertEquals(listOf("cake", "chips"), state.list.map(Item::name))
        assertEquals("bathroom", state.stock.values.single().room)
        assertEquals(1, state.sales.size)
        context.getSharedPreferences("house", 0).edit()
            .putString("lists", JSONArray().put(JSONObject().put("id", "new-0").put("name", "party").put("temporary", false).put("owner", "me")).toString()).commit()
        assertTrue("not offered twice", missingLists(context, copies()).isEmpty())
    }

    @Test fun withoutPickingItNoListIsMade() {
        withLists()
        open()
        restore()
        until { app.backup.preview != null }
        tap("restore")
        until { app.backup.restored == 1 && !app.inventoryBusy }
        assertTrue(cloud.lists.isEmpty())
        assertEquals("restored 1 list item · 1 saved store", app.backup.message)
    }

    @Test fun anotherEmailCanBeUsedFromTheRestorePage() {
        signIn()
        open(seen = true)
        app.cloud.want(restore = true)
        app.cloud.begin(app.backup)
        until { app.cloud.message.isNotEmpty() }
        assertEquals("no backup for this email. try another one.", app.cloud.message)
        app.cloud.switchEmail()
        app.cloud.signedOut()
        assertTrue(app.cloud.wanted && app.cloud.restoring && !app.cloud.switching)
        app.cloud.left()
        app.cloud.signedOut()
        assertFalse(app.cloud.wanted)
    }

    @Test fun damagedListsAreRejected() {
        val empty = Snapshot(emptyList(), emptyList(), emptyList(), emptyList())
        assertTrue(decodeLists(empty.encode(1)).isEmpty())
        assertEquals(copies(), decodeLists(empty.encode(1, null, copies())))
        for (bad in listOf(copies() + copies(), listOf(copies()[0].copy(name = " ")), listOf(copies()[0].copy(data = "{\"rows\":[{}]}"))))
            assertThrows(BackupError::class.java) { decodeLists(empty.encode(1, null, bad)) }
    }

    @Test fun aFileHasListsAndStoresToo() {
        party()
        signIn()
        GroceryData(context).stores = listOf(market)
        open(seen = true)
        val copies = Household.network.submit(java.util.concurrent.Callable { sharedCopiesForFile(context) }).get()
        assertEquals(listOf("cups", "chips", "cake"), names(copies.single()))
        app.backup.phrase = phrase
        app.backup.seal()
        until { app.backup.busy.isEmpty() }
        assertEquals("", app.backup.message)
        // Offline, a list that was never opened here is not left out in silence.
        cloud.down = true
        context.getSharedPreferences("house", 0).edit()
            .putString("lists", JSONArray().put(JSONObject().put("id", "l1").put("name", "party").put("temporary", false).put("owner", "me")).toString()).commit()
        app.backup.seal()
        until { app.backup.busy.isEmpty() }
        assertEquals("connect to the internet to include your shared lists.", app.backup.message)
    }

    @Test fun aLockedBackupNeedsItsPhraseAndStaysLocked() {
        oldPhone(locked = true)
        open()
        restore()
        until { app.backup.chosen != null }
        app.backup.phrase = "wrong wrong wrong"
        app.backup.unlock()
        until { app.backup.busy.isEmpty() }
        assertTrue("wrong recovery phrase" in app.backup.message)
        assertFalse(app.cloud.on)
        app.backup.phrase = phrase
        app.backup.unlock()
        until { app.backup.preview != null }
        app.cloud.keep = true
        tap("restore")
        until { app.cloud.on && app.cloud.busy.isEmpty() && !app.inventoryBusy }
        assertTrue(app.cloud.locked)
        assertEquals(2, app.items.size)
        assertFalse(cloud.rows.any { Archive.packed(it.content) })
        assertEquals(2, decodeSnapshot(Archive.open(cloud.rows.first().content, phrase)).first.checklist.size)
    }

    /** It used to stay off until the older backup was restored or skipped. */
    @Test fun oneTapTurnsItOnEvenWithAnotherPhonesBackup() {
        oldPhone()
        edit { saveList(listOf(Item("eggs"))) }
        signIn()
        open(seen = true)
        tap("settings"); tap("> backup · off")
        screen.onNodeWithText("wingding's operators can read it", substring = true).assertIsDisplayed()
        tap("backup")
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertNull(app.backup.preview)
        assertEquals(setOf("old", CloudBackup.device(context)), cloud.rows.map { it.device }.toSet())
        screen.onNodeWithText("last saved", substring = true).assertIsDisplayed()
        // The other phone's copy is what restore suggests, not the one just saved.
        app.cloud.want(restore = true)
        app.cloud.begin(app.backup)
        until { app.backup.preview != null }
        assertEquals("old", app.cloud.copies.first().device)
    }

    @Test fun olderLockedBackupsAskForTheirPhraseBeforeSavingUnlocked() {
        oldPhone(locked = true)
        edit { saveList(listOf(Item("eggs"))) }
        signIn()
        open(seen = true)
        tap("settings"); tap("> backup · off"); tap("backup")
        until { app.cloud.needsPhrase && app.cloud.busy.isEmpty() }
        assertEquals("nothing is saved yet", 1, cloud.rows.size)
        app.backup.phrase = "not the right one"
        idle(); tap("start")
        until { app.cloud.busy.isEmpty() && app.cloud.message.isNotEmpty() }
        assertEquals("wrong recovery phrase or damaged file", app.cloud.message)
        assertEquals("what was typed stays", "not the right one", app.backup.phrase)
        app.backup.phrase = phrase
        idle(); tap("start")
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertTrue(app.cloud.locked && !app.cloud.starting)
        assertEquals("eggs", decodeSnapshot(Archive.open(cloud.rows.first().content, phrase)).first.checklist.single().name)
    }

    @Test fun olderLockedBackupsCanBeLeftBehind() {
        oldPhone(locked = true)
        edit { saveList(listOf(Item("eggs"))) }
        signIn()
        open(seen = true)
        app.cloud.enable()
        until { app.cloud.needsPhrase && app.cloud.busy.isEmpty() }
        screen.onNodeWithText("backup needs your recovery phrase.").assertExists()
        tap("enter"); tap("> go without")
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertEquals(2, cloud.rows.size)
        assertTrue(Archive.packed(cloud.rows.first().content))
    }

    @Test fun signingInTurnsTheDailyBackupOnUnlessItWasSwitchedOff() {
        edit { saveList(listOf(Item("eggs"))) }
        open(seen = true)
        assertTrue(app.cloud.daily)
        signIn()
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertEquals(1, cloud.rows.size)
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(CloudBackup.DAILY))
        app.cloud.signedOut()
        signIn(null); idle(); screen.waitForIdle()
        app.cloud.chooseDaily(false)
        signIn(); idle(); screen.waitForIdle(); idle()
        assertFalse(app.cloud.on || app.cloud.starting)
    }

    @Test fun someoneAlreadySignedInIsNotSwitchedOnByAnUpdate() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn()
        open(seen = true)
        idle(); screen.waitForIdle()
        assertFalse(app.cloud.on || app.cloud.starting)
        assertTrue(cloud.rows.isEmpty())
        tap("set up")
        tap("backup")
        until { app.cloud.on && app.cloud.busy.isEmpty() }
    }

    @Test fun turningOnWithoutAConnectionGoesOnLater() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn()
        open(seen = true)
        cloud.down = true
        app.cloud.enable()
        until { app.cloud.busy.isEmpty() && app.cloud.message.isNotEmpty() }
        assertTrue(app.cloud.starting && !app.cloud.on)
        cloud.down = false
        controller!!.pause().stop().destroy()
        open(seen = true)
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertEquals(1, cloud.rows.size)
        app.cloud.pause()
        assertFalse(app.cloud.on || app.cloud.starting)
    }

    @Test fun aNewUserStartsOnTheListAndAddsAnItemWithNothingInTheWay() {
        open()
        screen.onNode(hasSetTextAction()).performTextInput("milk")
        screen.onNodeWithContentDescription("Add item").performClick()
        until { app.items.size == 1 }
        screen.onNodeWithText("milk").assertIsDisplayed()
        screen.onNodeWithText("used wingding before?").assertDoesNotExist()
        assertTrue(cloud.calls.isEmpty())
        // Nothing is waiting for the second visit either, apart from one line about backup.
        controller!!.pause().stop().destroy()
        open()
        screen.onNodeWithText("back up every day?").assertIsDisplayed()
        screen.onNodeWithContentDescription("Dismiss back up every day?").performClick(); idle()
        screen.onAllNodes(hasContentDescription("Dismiss", substring = true)).assertCountEquals(0)
        assertTrue(cloud.calls.isEmpty())
    }

    @Test fun theRestoreLineStaysDismissed() {
        open()
        screen.onNodeWithContentDescription("Dismiss used wingding before?").performClick(); idle()
        controller!!.pause().stop().destroy()
        open()
        screen.onNodeWithText("used wingding before?").assertDoesNotExist()
    }

    @Test fun withoutTheFeatureAFileCanStillBeRestored() {
        CloudBackup.server = null
        open()
        tap("restore")
        screen.onNodeWithText("> choose file").assertIsDisplayed()
        screen.onNodeWithText("sign in").assertDoesNotExist()
        assertFalse(app.cloud.on)
    }

    @Test fun switchingOffKeepsCopiesAndThePhrase() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, phrase)
        open(seen = true)
        app.cloud.save()
        until { cloud.rows.size == 1 && app.cloud.busy.isEmpty() }
        tap("settings"); tap("> backup · on"); tap("backup")
        assertFalse(app.cloud.on)
        assertEquals(1, cloud.rows.size)
        CloudBackup.schedule(context)
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(CloudBackup.JOB))
        // Erased while off: the copies online still have it, so the next save replaces them.
        app.eraseHistory(); app.add("tea"); idle()
        tap("backup")
        until { app.cloud.on && app.cloud.busy.isEmpty() }
        assertTrue(app.cloud.locked)
        assertFalse(cloud.rows.any { Archive.packed(it.content) })
        assertTrue(cloud.calls.isNotEmpty())
        assertEquals(2, decodeSnapshot(Archive.open(cloud.rows.single().content, phrase)).first.checklist.size)
    }

    @Test fun deletingAsksFirstAndEncryptionIsNeverClaimedWithoutAPhrase() {
        edit { saveList(listOf(Item("eggs"))) }
        signIn(); CloudBackup.turnOn(context, null)
        open(seen = true)
        app.cloud.save()
        until { cloud.rows.size == 1 && app.cloud.busy.isEmpty() }
        tap("settings"); tap("> backup · on")
        tap("> encryption · off")
        screen.onNodeWithText("off. wingding's operators can read your backups.").assertIsDisplayed()
        tap("back")
        tap("> delete backups")
        assertEquals(1, cloud.rows.size)
        tap("cancel")
        assertEquals(1, cloud.rows.size)
        tap("> delete backups"); tap("delete")
        until { cloud.rows.isEmpty() && app.cloud.busy.isEmpty() }
        assertFalse(app.cloud.on)
        assertEquals(1, app.items.size)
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

    @Test fun aBackupWithNothingNewStillTurnsBackupOn() {
        val saved = oldPhone()
        edit { restore(saved, previewRestore(saved).first) }
        GroceryData(context).stores = listOf(market)
        signIn()
        open(seen = true)
        app.cloud.want(restore = true)
        app.cloud.begin(app.backup)
        until { app.backup.preview != null }
        assertEquals(0, app.backup.preview!!.changes)
        app.backup.nothingToAdd()
        until { app.cloud.on && app.cloud.busy.isEmpty() }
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

    @Test fun privateListsAreInTheDailyBackup() {
        val list = newPrivateList("camping", false)
        context.savePrivateLists(listOf(list))
        try {
            Memory(context, listFile(list.id, null)).use { it.writableDatabase.saveList(listOf(Item("tent"))) }
            signIn(); CloudBackup.turnOn(context, null)
            save()
            fun latest() = decodePrivate(Archive.unpack(cloud.rows.last().content)).single()
            assertEquals("camping" to listOf("tent"), latest().name to latest().content.checklist.map(Item::name))
            Memory(context, listFile(list.id, null)).use { it.writableDatabase.saveList(listOf(Item("rope"))) }
            save()
            assertEquals("a change in only that list is saved too", listOf("rope"), latest().content.checklist.map(Item::name))
        } finally { context.savePrivateLists(emptyList()) }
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
