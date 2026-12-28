package app.grocerylist.local

import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.io.File
import java.util.concurrent.CountDownLatch

/** The real activity and backup model, with taps landing at the worst moment of a restore. */
@RunWith(RobolectricTestRunner::class)
class RestoreFlowTest {
    private val phrase = "correct horse battery"
    private lateinit var controller: ActivityController<GroceryActivity>
    private val app get() = controller.get()

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
    }
    @After fun clean() {
        controller.pause().stop().destroy()
        settle { true }
        Fixture.reset()
    }

    private fun settle(done: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        while (true) {
            Memory.queue.submit {}.get()
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            assertTrue("timed out", System.nanoTime() < end)
            Thread.sleep(10)
        }
    }
    private fun <T> edit(body: android.database.sqlite.SQLiteDatabase.() -> T) = Fixture.open { _, db -> db.body() }
    private fun milk() = edit { inventory() }.single { it.name == "milk" }

    private fun start(file: ByteArray? = null) {
        controller = Robolectric.buildActivity(GroceryActivity::class.java).setup()
        settle { !app.inventoryBusy }
        if (file == null) return
        val saved = File(Fixture.context.cacheDir, "backup").apply { writeBytes(file) }
        app.backup.choose(Uri.fromFile(saved))
        settle { app.backup.chosen != null }
    }
    private fun preview() {
        app.backup.phrase = phrase
        app.backup.unlock()
        settle { app.backup.preview != null }
    }
    /** Six milk purchases, sealed. The phone is left with only checked milk on its list. */
    private fun milkFile(): ByteArray {
        Fixture.run {
            raw(3) {
                execSQL("INSERT INTO stock VALUES('s-milk','milk','kitchen','low')")
                for (n in 0L..5L) event(1 + n, "m$n", "milk", "purchase", (100 + n * 7) * DAY, trip = "t$n", stock = "s-milk", value = "have")
            }
        }
        val file = Archive.seal(edit { snapshot() }.encode(1), phrase)
        Fixture.context.deleteDatabase("memory.db")
        edit { saveList(listOf(Item("milk", true, "typed"))) }
        return file
    }
    /** Taps before, during and after the write, while the screen still shows the old home list. */
    private fun restoreWhile(tap: () -> Unit) {
        val gate = CountDownLatch(1)
        Memory.queue.execute { gate.await() }
        try {
            app.backup.confirm()
            assertTrue(app.inventoryBusy)
            tap()
        } finally { gate.countDown() }
        val end = System.nanoTime() + 30_000_000_000
        while (edit { inventory() }.none { it.count >= 6 }) { assertTrue(System.nanoTime() < end); Thread.sleep(10) }
        assertTrue(app.inventoryBusy)
        tap()
        settle { !app.inventoryBusy }
        assertFalse(app.backup.stale)
        assertTrue(app.status, app.status.isEmpty() || app.status.endsWith("moved home.") || app.status.startsWith("restored "))
        assertEquals(edit { inventory() }, app.stock)
        assertEquals(edit { listItems() }, app.items)
    }

    @Test fun confirmWaitsForTheRestoredHomeList() {
        start(milkFile()); preview()
        restoreWhile { app.confirmPurchases() }
        assertEquals("s-milk" to 6, milk().id to milk().count)
        app.confirmPurchases()
        settle { !app.inventoryBusy }
        assertEquals("s-milk" to 7, milk().id to milk().count)
    }

    @Test fun roomsGuessedByAnEarlierReleaseAreCorrectedAfterARestore() {
        val copy = org.json.JSONObject(String(Snapshot(emptyList(), listOf(Stock("s-ghee", "ghee", "other", "have")), emptyList(), emptyList()).encode(1)))
        copy.getJSONArray("stock").getJSONObject(0).remove("place") // Earlier releases did not write it.
        val file = Archive.seal(copy.toString().toByteArray(), phrase)
        start(file); preview()
        app.backup.confirm()
        settle { !app.inventoryBusy }
        assertEquals("kitchen", app.stock.single().room)
    }

    @Test fun undoCannotRemoveRestoredHistory() {
        start(milkFile())
        app.confirmPurchases()
        settle { !app.inventoryBusy }
        assertTrue(app.undoTrip)
        preview()
        restoreWhile { app.undo() }
        assertFalse(app.undoTrip)
        assertEquals(7, milk().count)
    }

    @Test fun homeEditsWaitAndListEditsAreKept() {
        start(milkFile())
        app.confirmPurchases()
        settle { !app.inventoryBusy }
        preview()
        val shown = app.stock.single()
        restoreWhile { app.correctStock(shown, null) }
        assertEquals(7, milk().count)
        app.correctStock(app.stock.single(), app.stock.single().copy(level = "out"))
        settle { !app.inventoryBusy }
        assertEquals("out", milk().level)
    }

    @Test fun listEditDuringTheReloadEndsWithBoth() {
        start(milkFile()); preview()
        app.backup.confirm()
        while (edit { inventory() }.isEmpty()) Thread.sleep(10)
        app.add("tea")
        app.reloadPersonal(); app.reloadPersonal()
        settle { !app.inventoryBusy }
        assertEquals(listOf("tea", "milk"), app.items.map { it.name })
        assertEquals(6, app.stock.single().count)
    }

    @Test fun failedRestoreUnlocksHomeAgain() {
        start(milkFile()); preview()
        edit { saveList(listItems() + Item("late", false, "late")) }
        app.backup.confirm()
        assertTrue(app.inventoryBusy)
        settle { app.backup.busy.isEmpty() }
        assertTrue("try again" in app.backup.message)
        assertFalse(app.inventoryBusy)
        assertTrue(edit { inventory() }.isEmpty())
    }

    @Test fun rotationDuringARestoreStillLoadsIt() {
        start(milkFile()); preview()
        app.backup.confirm()
        controller.recreate()
        settle { !app.inventoryBusy && app.backup.restored == 1 }
        assertEquals(6, app.stock.single().count)
        assertFalse(app.backup.stale)
    }

    @Test fun phraseSurvivesRotationButNotLeaving() {
        start()
        app.backup.phrase = phrase
        controller.recreate()
        settle { !app.inventoryBusy }
        assertEquals(phrase, app.backup.phrase)
        val state = android.os.Bundle()
        controller.saveInstanceState(state)
        val parcel = android.os.Parcel.obtain().apply { writeBundle(state) }
        assertFalse(String(parcel.marshall(), Charsets.UTF_16LE).contains(phrase) || String(parcel.marshall()).contains(phrase))
        parcel.recycle()
        app.backup.leave()
        assertEquals("", app.backup.phrase)
    }

    @Test fun leavingDiscardsAnUnsavedBackup() {
        start()
        val model = app.backup
        model.phrase = phrase
        model.seal()
        model.leave()
        settle { model.busy.isEmpty() }
        assertFalse(model.askWhere)
        assertEquals("file not saved", model.message)
        // Finished, but the picker had not opened yet.
        model.phrase = phrase
        model.seal()
        while (!model.askWhere) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        model.leave()
        assertFalse(model.askWhere)
        assertEquals(0L, model.last)
    }
}
