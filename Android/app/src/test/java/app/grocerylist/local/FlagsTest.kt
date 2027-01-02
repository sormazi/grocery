package app.grocerylist.local

import android.content.Context
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class FlagsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("flags", 0)
    private val now = 1_800_000_000_000L
    private val file = """{"v":1,"flags":{"live_shopping":{"min":40,"percent":100}}}"""
    private val off = """{"v":1,"flags":{"live_shopping":{"min":40,"percent":0}}}"""
    private val url = "https://invite.example/flags.json"

    @Before fun start() {
        prefs.edit().clear().commit()
        Flags.resetForTests()
    }

    @After fun clean() {
        prefs.edit().clear().commit()
        Flags.resetForTests()
    }

    private fun start(
        savedNow: Long = now,
        known: Set<String> = setOf("live_shopping"),
        fetch: (String) -> String? = { null },
        url: String? = this.url,
        versionCode: Int = 40,
        debug: Boolean = false,
        forced: String = ""
    ) = Flags.start(context, savedNow, known, url, fetch, { it() }, versionCode, debug, forced)

    @Test fun bucketUsesFirstFourBytesOfSha256Modulo100() {
        assertEquals(72, Flags.bucket("10000000-0000-0000-0000-000000000001", "live_shopping"))
        assertEquals(42, Flags.bucket("test-install", "live_shopping"))
    }

    @Test fun ruleNeedsVersionAndBucketBelowPercent() {
        val rule = FlagRule(min = 40, percent = 10)
        assertTrue(Flags.allows(rule, 40, 0))
        assertTrue(Flags.allows(rule, 41, 9))
        assertFalse("bucket equal to percent is off", Flags.allows(rule, 40, 10))
        assertFalse("version below min is off", Flags.allows(rule, 39, 0))
        assertFalse("zero percent is off", Flags.allows(FlagRule(0, 0), 100, 0))
    }

    @Test fun parsesValidFilesAndRefusesBrokenOnes() {
        assertEquals(
            mapOf("live_shopping" to FlagRule(40, 10), "zero" to FlagRule(0, 0)),
            Flags.parseFlags("""{"v":1,"flags":{"live_shopping":{"min":40,"percent":10},"zero":{"min":0,"percent":0}}}""")
        )
        for (bad in listOf(
            "", "{", "[]", "null",
            """{"v":2,"flags":{}}""",
            """{"flags":{}}""",
            """{"v":"1","flags":{}}""",
            """{"v":1}""",
            """{"v":1,"flags":[]}""",
            """{"v":1,"flags":{"a":1}}""",
            """{"v":1,"flags":{"a":{"min":-1,"percent":10}}}""",
            """{"v":1,"flags":{"a":{"min":0,"percent":-1}}}""",
            """{"v":1,"flags":{"a":{"min":0,"percent":101}}}""",
            """{"v":1,"flags":{"a":{"min":"0","percent":10}}}""",
            """{"v":1,"flags":{"a":{"min":0,"percent":1.5}}}"""
        )) assertNull(bad, Flags.parseFlags(bad))
        assertNull("over 10 KB is broken", Flags.parseFlags(file + " ".repeat(Flags.MAX_BYTES - file.toByteArray().size + 1)))
    }

    @Test fun missingBrokenAndZeroPercentAreOff() {
        start(fetch = { null })
        assertFalse("first start is off", Flags.on("live_shopping"))

        Flags.resetForTests()
        prefs.edit().putString("file", "{").putLong("saved", now).commit()
        start()
        assertFalse("broken file is off", Flags.on("live_shopping"))

        Flags.resetForTests()
        prefs.edit().clear().commit()
        assertTrue(Flags.saveGood(context, off, now))
        start()
        assertFalse("zero percent is off", Flags.on("live_shopping"))
    }

    @Test fun savedCopyIsReadAtStartAndExpiresAfterSevenDays() {
        assertTrue(Flags.saveGood(context, file, now))
        start(savedNow = now + 60_000)
        assertTrue(Flags.on("live_shopping"))

        Flags.resetForTests()
        start(savedNow = now + Flags.SEVEN_DAYS)
        assertTrue("exactly seven days is still good", Flags.on("live_shopping"))

        Flags.resetForTests()
        start(savedNow = now + Flags.SEVEN_DAYS + 1)
        assertFalse("more than seven days is off", Flags.on("live_shopping"))

        Flags.resetForTests()
        prefs.edit().putLong("saved", now + 1).commit()
        start(savedNow = now)
        assertFalse("saved time in the future is off", Flags.on("live_shopping"))
    }

    @Test fun aNewFileCountsFromTheNextStartAndFreshSavedCopySkipsFetch() {
        var fetches = 0
        start(fetch = { fetches++; file })
        assertFalse("first start is off", Flags.on("live_shopping"))
        assertEquals(1, fetches)

        Flags.resetForTests()
        start(savedNow = now + 59 * 60_000L, fetch = { fetches++; null })
        assertTrue("the saved file now applies", Flags.on("live_shopping"))
        assertEquals("less than an hour old skips fetch", 1, fetches)

        Flags.resetForTests()
        start(savedNow = now + Flags.HOUR, fetch = { fetches++; null })
        assertEquals("an hour old fetches again", 2, fetches)
        assertTrue(Flags.on("live_shopping"))
    }

    @Test fun brokenFileNeverReplacesTheLastGoodOne() {
        assertTrue(Flags.saveGood(context, file, now))
        assertFalse(Flags.saveGood(context, "{", now + 1_000))
        assertEquals(file, prefs.getString("file", null))
        assertEquals(now, prefs.getLong("saved", 0))

        Flags.resetForTests()
        start(savedNow = now + 2 * Flags.HOUR, fetch = { "{" })
        assertTrue("the last good copy still applies", Flags.on("live_shopping"))
        assertEquals(file, prefs.getString("file", null))
        assertEquals(now, prefs.getLong("saved", 0))
    }

    @Test fun noFetchWhileNoFlagsAreKnown() {
        var fetches = 0
        start(known = emptySet(), fetch = { fetches++; file })
        assertEquals(0, fetches)
        assertFalse(Flags.on("live_shopping"))
        assertEquals(setOf("plan_meal"), Flags.knownFlags)
    }

    @Test fun releaseIgnoresGradleOverrideAndDebugUsesIt() {
        assertTrue(Flags.saveGood(context, off, now))
        start(debug = true, forced = "live_shopping=on")
        assertTrue("debug override turns it on", Flags.on("live_shopping"))

        Flags.resetForTests()
        start(debug = false, forced = "live_shopping=on")
        assertFalse("release ignores the override", Flags.on("live_shopping"))
        assertTrue(Flags.forcedFlags("live_shopping=on,other=off", true)["live_shopping"] == true)
        assertTrue(Flags.forcedFlags("live_shopping=on", false).isEmpty())
    }

    @Test fun fetchRequiresHttpsNoRedirectsAndAtMostTenKb() {
        assertEquals(null, Flags.fetchFlags("http://invite.example/flags.json") {
            error("http must not open")
        })

        val ok = """{"v":1,"flags":{}}"""
        fun open(code: Int = 200, body: ByteArray = ok.toByteArray(), fail: Boolean = false) =
            { url: URL -> FakeConnection(url, code, body, fail) }

        assertEquals(ok, Flags.fetchFlags(url, open()))
        assertEquals("redirect is not an answer", null, Flags.fetchFlags(url, open(code = 302)))
        assertEquals("missing is not an answer", null, Flags.fetchFlags(url, open(code = 404)))
        assertEquals("10 KB is allowed", ok + " ".repeat(Flags.MAX_BYTES - ok.toByteArray().size),
            Flags.fetchFlags(url, open(body = (ok + " ".repeat(Flags.MAX_BYTES - ok.toByteArray().size)).toByteArray())))
        assertEquals("over 10 KB is refused", null,
            Flags.fetchFlags(url, open(body = ByteArray(Flags.MAX_BYTES + 1) { ' '.code.toByte() })))
        assertEquals("network error is no answer", null, Flags.fetchFlags(url, open(fail = true)))
    }

    @Test fun flagsUrlNeedsHttpsAndUsesInviteOrigin() {
        assertEquals("https://invite.example/flags.json", Flags.flagsUrl("https://invite.example/grocery/privacy"))
        assertEquals("https://invite.example:8443/flags.json", Flags.flagsUrl("https://invite.example:8443/grocery/privacy"))
        assertNull(Flags.flagsUrl("http://invite.example/grocery/privacy"))
        assertNull(Flags.flagsUrl("not a url"))
    }

    @Test fun fetchRunsOffMainThread() {
        val done = CountDownLatch(1)
        val thread = AtomicReference<Thread>()
        Flags.start(context, now, setOf("live_shopping"), url, { thread.set(Thread.currentThread()); done.countDown(); file },
            { Thread(it, "flags-test").start() }, 40, false, "")
        assertTrue("fetch ran", done.await(5, TimeUnit.SECONDS))
        assertNotEquals("fetch is off the main thread", Looper.getMainLooper().thread, thread.get())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (prefs.getLong("saved", 0) == 0L && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(now, prefs.getLong("saved", 0))
    }

    @Test fun theFetchThatTheActivityStartsNeverReachesALiveServerFromATest() {
        // Robolectric calls its build "robolectric", so the fetch thread never starts here.
        // The same start on a phone still fetches; startOnPhone is what GroceryActivity runs.
        assertTrue("this test only says something under robolectric",
            Build.FINGERPRINT.equals("robolectric", ignoreCase = true))
        var ran = false
        Flags.startOnPhone { ran = true }
        assertFalse("the fetch does not run in a test", ran)
        Flags.resetForTests()
        Flags.start(context)
        assertNull("nothing was saved from the live server", prefs.getString("file", null))
        assertTrue("no fetch thread was started",
            Thread.getAllStackTraces().keys.none { it.name == "flags" })
    }

    @Test fun installNumberIsRandomStableAndStaysOutOfBackups() {
        val first = Flags.installNumber(context)
        assertEquals(first, Flags.installNumber(context))
        assertTrue(first.matches(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")))
        prefs.edit().remove("install").commit()
        val second = Flags.installNumber(context)
        assertNotEquals("a new install gets a new random number", first, second)

        val archive = Snapshot(emptyList(), emptyList(), emptyList(), emptyList()).encode(0)
        assertFalse("own backup does not include the install number", String(archive, Charsets.UTF_8).contains(second))
        val manifest = repoFile("Android/app/src/main/AndroidManifest.xml")
        assertTrue("Android backup is off", manifest.contains("android:allowBackup=\"false\""))
        val rules = repoFile("Android/app/src/main/res/xml/data_extraction_rules.xml")
        assertEquals("shared preferences are excluded from cloud and device backup",
            2, Regex("""<exclude domain="sharedpref" path="\."\s*/>""").findAll(rules).count())
        val source = repoFile("Android/app/src/main/java/app/grocerylist/local/Flags.kt")
        assertFalse("never logged", source.contains("Log.") || source.contains("println"))
    }

    private fun repoFile(path: String): String =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, path) }.first(File::exists).readText()

    private class FakeConnection(
        url: URL,
        private val code: Int,
        private val body: ByteArray,
        private val fail: Boolean
    ) : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int { if (fail) throw IOException("down"); return code }
        override fun getInputStream(): InputStream { if (fail) throw IOException("down"); return ByteArrayInputStream(body) }
    }
}
