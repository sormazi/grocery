package app.grocerylist.local

import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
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

/** More lists for one person, on the phone and without an account. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PrivateListsTest {
    @get:Rule val screen = createEmptyComposeRule()
    private var controller: ActivityController<GroceryActivity>? = null
    private val app get() = controller!!.get()
    private val context get() = Fixture.context
    private val house get() = context.getSharedPreferences("house", 0)

    /** The factory keeps the first Application of the process, which belongs to another test. */
    @Before fun freshFactory() {
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        val field = type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
        field.isAccessible = true
        field.set(null, null)
        Fixture.open { _, db -> db.saveList(listOf(Item("milk"))) }
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        open()
    }
    @After fun clean() {
        close()
        house.edit().clear().commit()
        context.getSharedPreferences("private_lists", 0).edit().clear().commit()
        ListHandoff.arriving = false
        ListHandoff.shot = null
        Fixture.reset()
    }
    private fun close() {
        // Android's own reopening has to have happened before the screen can be closed here.
        shadowOf(Looper.getMainLooper()).idle()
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
    private fun open() {
        controller = Robolectric.buildActivity(GroceryActivity::class.java).setup()
        until { !app.inventoryBusy }
        screen.waitForIdle()
    }
    /** What switching does on a phone, where Android opens the screen again by itself. */
    private fun reopen() { close(); open() }
    private fun sheet() { screen.onNodeWithContentDescription("change or edit lists", substring = true).performClick(); screen.waitForIdle() }
    private fun make(name: String, temporary: Boolean = false): String {
        app.runOnUiThread { app.household.createPrivate(name, temporary) }
        val id = context.privateLists().single { it.name == name }.id!!
        reopen()
        return id
    }
    private fun add(text: String) { app.runOnUiThread { app.add(text) }; until { !app.inventoryBusy } }
    private fun pick(id: String?) { app.runOnUiThread { app.household.selectList(id) }; reopen() }

    @Test fun aNewListNeedsNoAccount() {
        sheet()
        screen.onNodeWithText("> new list").performScrollTo().performClick()
        screen.onNode(hasSetTextAction() and hasText("list name")).performTextInput("camping")
        screen.onNodeWithText("create").performScrollTo().performClick()
        until { context.privateLists().isNotEmpty() }
        reopen()
        assertEquals("camping", app.household.activeList.name)
        assertFalse(app.household.activeList.shared)
        assertNull(app.household.house)
        screen.onNodeWithText("sign in", substring = true).assertDoesNotExist()
        screen.onNodeWithText("nothing here yet.").assertIsDisplayed()
    }

    @Test fun eachListKeepsItsOwnItemsAndHome() {
        val camping = make("camping")
        add("tent pegs")
        app.runOnUiThread { app.toggle(app.items.single()) }
        until { !app.inventoryBusy }
        app.runOnUiThread { app.confirmPurchases() }
        until { app.stock.isNotEmpty() }
        add("matches")
        reopen()
        assertEquals(listOf("matches"), app.items.map { it.name })
        assertEquals(listOf("tent pegs"), app.stock.map { it.name })
        pick(null)
        assertEquals(listOf("milk"), app.items.map { it.name })
        assertTrue(app.stock.isEmpty())
        until { app.household.lists.single { it.id == camping }.unchecked == 1 }
        // An alert at a store covers all of them.
        assertEquals(setOf("milk", "matches"), Reminders(context).openItems().names.keys)
        assertEquals("nothing waits to be sent anywhere", 0, Memory(context, "$camping.db").use { it.readableDatabase.pending().length() })
    }

    @Test fun itCanBeRenamedAndDeleted() {
        val id = make("camping")
        add("matches")
        app.runOnUiThread { app.household.renameList(" beach ") }
        assertEquals("beach", app.household.activeList.name)
        reopen()
        assertEquals("beach", app.household.activeList.name)
        sheet()
        screen.onNodeWithText("> list settings").performScrollTo().performClick()
        screen.onNodeWithText("> delete list").performScrollTo().performClick()
        screen.onNodeWithText("deletes its items, home and history. this can't be undone.").assertExists()
        screen.onNodeWithText("delete").performClick()
        until { context.privateLists().isEmpty() }
        reopen()
        assertEquals(listOf("milk"), app.items.map { it.name })
        assertFalse(context.getDatabasePath("$id.db").exists())
    }

    @Test fun signingOutLeavesThemAlone() {
        val id = make("camping")
        add("matches")
        app.runOnUiThread { app.household.signedOut() }
        reopen()
        assertEquals(id, app.household.activeList.id)
        assertEquals(listOf("matches"), app.items.map { it.name })
    }

    @Test fun openingASharedListAndComingBack() {
        house.edit().putString("uid", "u1").putString("lists", """[{"id":"l1","name":"flat","temporary":false,"owner":"u1"}]""").commit()
        val id = make("camping")
        add("matches")
        assertEquals(listOf(null, id, "l1"), app.household.lists.map { it.id })
        pick("l1")
        assertEquals("shared-u1-l1.db", app.listFile)
        assertEquals("l1", app.household.house)
        pick(id)
        assertNull(app.household.house)
        assertEquals(listOf("matches"), app.items.map { it.name })
    }

    @Test fun aBackupBringsThemBackOnANewPhone() {
        val id = make("camping", temporary = true)
        add("tent, matches")
        val phrase = "a long enough phrase"
        val saved = Memory.queue.submit(java.util.concurrent.Callable { context.privateCopies() }).get()
        val file = Archive.seal(Memory(context, "memory.db").use { it.writableDatabase.snapshot() }.encode(1, own = saved), phrase)
        close()
        context.getSharedPreferences("private_lists", 0).edit().clear().commit()
        house.edit().clear().commit()
        Fixture.reset()
        open()
        assertEquals(1, app.household.lists.size)
        fun restore(done: () -> Boolean) {
            app.backup.choose(Uri.fromFile(File(context.cacheDir, "backup").apply { writeBytes(file) }))
            until { app.backup.chosen != null }
            app.backup.phrase = phrase
            app.backup.unlock()
            until { app.backup.preview != null }
            if (app.backup.newPrivate.isEmpty()) return
            app.backup.confirm()
            until { app.backup.busy.isEmpty() && done() }
        }
        restore { app.household.lists.size == 2 }
        val list = app.household.lists.last()
        assertEquals(listOf(id, "camping", true), listOf(list.id, list.name, list.temporary))
        assertTrue(app.backup.message, "1 private list" in app.backup.message)
        pick(id)
        assertEquals(listOf("tent", "matches"), app.items.map { it.name })
        // What was added since stays, and what is here already is not added twice.
        add("rope")
        restore { true }
        assertTrue(app.backup.newPrivate.isEmpty())
        // Deleted lines stay deleted, as in the personal list.
        assertEquals(listOf("rope", "tent", "matches"), app.items.map { it.name })
    }

    @Test fun aRestoreIntoTheOpenListShowsAtOnce() {
        val id = make("camping")
        add("matches")
        val more = PrivateCopy(id, "camping", false, Snapshot(listOf(Item("rope", id = "r1")), emptyList(), emptyList(), emptyList()))
        val file = Archive.pack(Snapshot(emptyList(), emptyList(), emptyList(), emptyList()).encode(1, own = listOf(more)))
        app.runOnUiThread { app.backup.found(file) {} }
        until { app.backup.preview != null }
        app.backup.confirm()
        until { app.items.size == 2 && !app.inventoryBusy }
        assertEquals(listOf("matches", "rope"), app.items.map { it.name })
    }

    @Test fun aDamagedCopyIsRefused() {
        val good = Snapshot(emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(emptyList<PrivateCopy>(), decodePrivate(good.encode(1)))
        listOf(PrivateCopy("../memory", "x", false, good), PrivateCopy("private-1", " ", false, good)).forEach { bad ->
            assertThrows(BackupError::class.java) { decodePrivate(good.encode(1, own = listOf(bad))) }
        }
    }
}
