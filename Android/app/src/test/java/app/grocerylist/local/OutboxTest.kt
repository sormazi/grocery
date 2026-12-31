package app.grocerylist.local

import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.util.ReflectionHelpers
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** What is typed on a shared list reaches the others, also when the app is closed or the connection was gone. */
@RunWith(RobolectricTestRunner::class)
class OutboxTest {
    private val context get() = Fixture.context
    private val jobs get() = context.getSystemService(JobScheduler::class.java)
    private val realSend = Outbox.send
    private var controller: ActivityController<GroceryActivity>? = null
    private val files = listOf("shared-u1-l1.db", "shared-u1-l2.db", "shared-u2-l1.db")

    /** What each list has on the server, and every batch that was tried. */
    private val stored = mutableMapOf<String, MutableList<JSONObject>>()
    private val batches = CopyOnWriteArrayList<Pair<String, Int>>()
    private var gone = setOf<String>()
    private var fail: (String) -> Exception? = { null }

    @Before fun setUp() {
        // The factory keeps the first Application of the process, which belongs to another test.
        val type = ViewModelProvider.AndroidViewModelFactory::class.java
        type.declaredFields.single { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
            .apply { isAccessible = true }.set(null, null)
        Outbox.send = { { list, _, ops ->
            batches += list to ops.length()
            fail(list)?.let { throw it }
            if (list in gone) JSONObject() else {
                val log = stored.getOrPut(list) { mutableListOf() }
                ops.objects().forEach { op -> if (log.none { it.getString("id") == op.getString("id") }) log += op }
                JSONObject().put("house", list)
            }
        } }
        signIn("u1")
    }
    @After fun clean() {
        controller?.pause()?.stop()?.destroy()
        idle()
        Outbox.send = realSend
        jobs.cancelAll()
        files.forEach { context.deleteDatabase(it) }
        context.getSharedPreferences("house", 0).edit().clear().commit()
        Fixture.reset()
    }

    private fun signIn(user: String?) = context.getSharedPreferences("house", 0).edit().putString("uid", user).commit()
    private fun idle() = repeat(3) {
        Memory.queue.submit {}.get()
        Household.network.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun type(file: String, vararg names: String) = names.map { name ->
        listOperation(listOf(Change(Item(name), "add", "typed"))).also { op -> Memory(context, file).use { it.writableDatabase.enqueue(op) } }
    }
    private fun waiting(file: String) = Memory(context, file).use { it.readableDatabase.pending().length() }
    private fun flush() = Household.network.submit<Boolean> { Outbox.flush(context) }.get()
    private fun names(list: String) = stored[list].orEmpty().map { it.getJSONArray("rows").getJSONObject(0).getString("name") }

    @Test fun aJobIsPlannedOnlyWhileSomethingWaits() {
        Outbox.schedule(context); idle()
        assertNull(jobs.getPendingJob(Outbox.JOB))
        type(files[0], "milk")
        Outbox.schedule(context); idle()
        val job = jobs.getPendingJob(Outbox.JOB)!!
        assertTrue("it survives a restart", job.isPersisted)
        assertNotNull("it waits for a connection", job.requiredNetwork)
    }

    /** Android still calls a running job pending, and that one may have looked at the list too early. */
    @Test fun aChangeTypedWhileTheJobRunsPlansANewOne() {
        type(files[0], "milk")
        Outbox.schedule(context); idle()
        val running = jobs.getPendingJob(Outbox.JOB)
        type(files[0], "eggs")
        Outbox.schedule(context); idle()
        assertNotSame(running, jobs.getPendingJob(Outbox.JOB))
    }

    @Test fun theJobSendsEverythingInOrder() {
        val many = List(120) { "item $it" }
        type(files[0], *many.toTypedArray())
        type(files[1], "eggs")
        Robolectric.buildService(SendJob::class.java).create().get()
            .onStartJob(ReflectionHelpers.callConstructor(JobParameters::class.java))
        idle()
        assertEquals(many, names("l1"))
        assertEquals(listOf("eggs"), names("l2"))
        assertEquals(listOf(50, 50, 20), batches.filter { it.first == "l1" }.map { it.second })
    }

    /** The open list would not notice a change of its file, so the job leaves it alone. Sending twice is harmless. */
    @Test fun sentChangesStayMarkedUntilTheListIsOpened() {
        val ops = type(files[0], "milk", "eggs")
        assertFalse(flush()); assertFalse(flush())
        assertEquals(listOf("milk", "eggs"), names("l1"))
        assertEquals(2, waiting(files[0]))
        val answer = JSONArray(ops.mapIndexed { at, op -> JSONObject().put("seq", at + 1).put("actor", "u1").put("payload", op) })
        Memory(context, files[0]).use { assertFalse("nothing new for the screen", it.writableDatabase.receive(answer)) }
        assertEquals(0, waiting(files[0]))
        batches.clear(); flush()
        assertTrue("nothing left to send", batches.isEmpty())
    }

    @Test fun onlyAPassingProblemIsTriedAgain() {
        type(files[0], "milk"); type(files[1], "eggs")
        fail = { if (it == "l1") IOException("offline") else null }
        assertTrue(flush())
        assertEquals("the other list still goes", listOf("eggs"), names("l2"))
        fail = { if (it == "l1") AccountError("could not complete request · try again", 503) else null }
        assertTrue(flush())
        fail = { if (it == "l1") AccountError("sign in again", 401) else null }
        assertFalse(flush())
        fail = { null }; gone = setOf("l1")
        assertFalse("removed from the list", flush())
        assertEquals("and nothing typed is thrown away here", 1, waiting(files[0]))
    }

    @Test fun nobodyElsesChangesAreSent() {
        type(files[2], "secret")
        flush()
        signIn(null)
        type(files[0], "milk")
        flush()
        assertTrue(batches.isEmpty())
    }

    @Test fun aNewConnectionIsUsedAtOnce() {
        type(files[0], "milk")
        context.getSharedPreferences("house", 0).edit().putString("house", "l1").putString("file", files[0])
            .putString("lists", """[{"id":"l1","name":"home","temporary":false,"owner":"u1"}]""").commit()
        context.getSharedPreferences("grocery_ui", 0).edit().onboarded().commit()
        context.getSharedPreferences("GroceryActivity", 0).edit().putBoolean("walkthroughSeen", true).putBoolean("historyNoticeSeen", true).commit()
        val tries = CopyOnWriteArrayList<Int>()
        controller = Robolectric.buildActivity(GroceryActivity::class.java).create()
        val household = controller!!.get().household
        household.askSync = { _, _, ops -> tries += ops.length(); throw IOException("offline") }
        controller!!.start().resume()
        idle()
        assertEquals("it tried when the app opened", listOf(1), tries.toList())
        assertTrue(household.offline)
        val wifi = ShadowNetwork.newInstance(7); val mobile = ShadowNetwork.newInstance(8)
        household.connected(wifi); idle()
        assertEquals("back online: no waiting", 2, tries.size)
        household.connected(wifi); idle()
        assertEquals("the same connection is no news", 2, tries.size)
        household.connected(mobile); idle()
        assertEquals("wi-fi to mobile", 3, tries.size)
        controller!!.pause().stop(); idle()
        assertNotNull("closed while something waits", jobs.getPendingJob(Outbox.JOB))
        household.connected(wifi); idle()
        assertEquals("not from the background", 3, tries.size)
    }
}
