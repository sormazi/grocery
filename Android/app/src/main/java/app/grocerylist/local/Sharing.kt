package app.grocerylist.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Opt-in purchases and corrections. Off until someone taps share. The contract is docs/rfcs/004, the server side is in sharing/.

/** The products that may be shared. Whatever is not on this list never leaves the phone. */
internal class Products(context: Context) {
    private val byWords = context.resources.openRawResource(R.raw.products).bufferedReader().useLines { lines ->
        lines.filter { it.isNotBlank() && !it.startsWith("#") }
            .flatMap { it.substringAfter(':').split(',').map(String::trim) }
            .associateBy(::words)
    }

    /** The longest product the name ends with, so "organic whole milk" is milk and "milk for sarah" is nothing. */
    fun match(name: String): String? {
        val words = words(name).dropLastWhile { it in units || it.first().isDigit() || it.matches(count) }
        return words.indices.firstNotNullOfOrNull { byWords[words.drop(it)] }
    }

    private fun words(name: String) = name.lowercase().replace(brackets, " ").split(separators).filter(String::isNotEmpty).map(::singular)

    private fun singular(word: String) = when {
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 4 && plural.containsMatchIn(word) -> word.dropLast(2)
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private companion object {
        val brackets = Regex("""\([^)]*\)""")
        val separators = Regex("[^a-z0-9]+")
        val plural = Regex("(ch|sh|ss|x|o)es$")
        val count = Regex("x[0-9]+")
        val units = setOf("x", "lb", "oz", "ounce", "pound", "gallon", "liter", "litre", "l", "ml", "g", "kg", "pack", "dozen", "ct")
    }
}

/** How often listed products are usually bought, from people who share. Made by sharing/usual.cjs, and empty until enough of them do. */
internal class Usual(private val days: Map<String, Int>, private val products: Lazy<Products>) {
    private val found = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** The listed product [name] is, when there is a usual gap for it. */
    fun product(name: String): String? = if (days.isEmpty()) null
        else found.getOrPut(name) { products.value.match(name).orEmpty() }.takeIf { it in days }
    fun days(product: String) = days.getValue(product)

    companion object {
        @Volatile private var shipped: Usual? = null
        fun of(context: Context) = shipped ?: context.applicationContext.let { app ->
            Usual(app.resources.openRawResource(R.raw.usual).bufferedReader().useLines(::read), lazy { Products(app) })
        }.also { shipped = it }
        fun read(lines: Sequence<String>) = lines.filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim().toInt() }
    }
}

/** What the chat was read as when it suggested something to buy. The server knows the same names. */
internal enum class ChatRule { Needed, Called, Missing, Proposed, Requested, Named, Claimed }

private val plainWords = Regex("[a-z]+(?:[ '-][a-z]+){0,4}")
/** Bathroom holds tampons and the like, and baby holds breast pads. Leaving out too much only costs us a word. */
private val privateRooms = setOf("medicine", "self-care", "bathroom", "baby")
/** Rooms know products, not conditions. No list is complete, which the privacy policy says. Two words are also looked up as one. */
private val healthWords by lazy { """
    health medical doctor dr nurse hospital clinic surgery surgeon operation therapy therapist psychiatrist psychologist counseling counselor rehab detox
    sick illness disease disorder syndrome infection infected virus std sti hiv aids herpes chlamydia hepatitis covid flu fever cancer chemo chemotherapy
    tumor tumour radiation diabetes diabetic insulin asthma epilepsy seizure stroke heart cardiac cholesterol thyroid kidney liver arthritis hemorrhoid haemorrhoid
    ulcer hernia eczema psoriasis acne rash wart fungal fungus yeast thrush lice scabies constipation diarrhea diarrhoea nausea vomit migraine headache
    pain ache injury wound allergy allergic anemia dementia alzheimer autism adhd depression depressed antidepressant anxiety anxious bipolar panic trauma ptsd
    suicide suicidal overdose addiction addict addicted alcoholic alcoholism sober sobriety methadone suboxone naloxone narcan withdrawal relapse anorexia bulimia
    selfharm cutting breakdown psych psychotic psychosis schizophrenia schizophrenic ocd mental mentally insomnia lithium counsellor counselling
    cocaine heroin meth weed marijuana cannabis thc cbd ketamine opioid fentanyl oxycodone oxycontin vape aameeting narcotic
    biopsy dialysis lupus crohn colitis ibs parkinson sclerosis leukemia lymphoma melanoma tumour benign malignant metastasis transplant
    uti bladder prostate gout anaemia fibromyalgia celiac coeliac endometriosis pcos cyst fibroid polyp gallstone appendix appendicitis pneumonia bronchitis
    tuberculosis shingles measles malaria strep sepsis mrsa concussion fracture sprain bruise swelling swollen bleeding bleed fainting dizzy palpitation
    testresult labresult labwork results result diagnosis diagnosed symptom appointment checkup scan mri xray ultrasound mammogram pap screening specialist
    oncologist oncology cardiologist dermatologist gynecologist obgyn urologist neurologist pediatrician paediatrician dentist midwife doula pharmacist pharmacy
    iud planb morningafter birthcontrol unprotected discharge cramp ovary ovarian uterus cervical breast nipple lactation breastfeeding trimester ultrasound
    stomachbug bowel rectal anal colon hemorrhage circumcision testicular testicle libido impotence impotent std gonorrhea syphilis hpv prep chlamydia
    chemist stent pacemaker bypass hypertension bloodpressure bloodsugar glucose metformin statin ibuprofen tylenol advil aspirin morphine codeine
    ritalin vyvanse valium ativan klonopin wellbutrin cymbalta ambien accutane humira prednisone wegovy mounjaro botox
    obese obesity bmi deaf blind paralyzed paralysed prosthetic walker crutch crutches hearingaid amputation dying terminal funeral
    pregnant pregnancy prenatal postpartum miscarriage abortion fertility infertility ivf ovulation menopause period menstrual menstruation pms contraceptive contraception
    condom lube sex sexual erectile erection viagra vagina vaginal penis testosterone estrogen hormone steroid
    pill tablet dose dosage prescription medication medicine med antibiotic vaccine vaccination injection syringe inhaler blood urine colonoscopy
    wheelchair catheter colostomy incontinence incontinent hospice disability disabled ozempic wegovy adderall xanax prozac zoloft lexapro
""".trim().split(Regex("\\s+")).mapTo(HashSet(), ::stemmed) }
/** Also the parts of "dr's" and "self-harm", and "anti depressants" written apart. */
private fun aboutHealth(said: String) = said.split(' ', '\'', '-').let { parts ->
    (parts + parts.zipWithNext { a, b -> a + b }).any { stemmed(it) in healthWords }
}
/** [words] when they may be sent: a short plain phrase, with no number, address or health word in it. */
internal fun sendable(words: String): String? = normalized(words).takeIf { said ->
    said.length <= 40 && plainWords.matches(said) && !aboutHealth(said) && (nameWords(said) + said).none { roomFor(it) in privateRooms }
}

internal interface SharingServer { fun call(function: String, body: JSONObject) }

private class SupabaseSharing(private val url: String, private val key: String) : SharingServer {
    private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()
    override fun call(function: String, body: JSONObject) {
        val request = Request.Builder().url("$url/rest/v1/rpc/$function").header("apikey", key)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { if (!it.isSuccessful) throw IOException("sharing ${it.code}") }
    }
}

internal data class PastPurchase(val trip: String, val name: String, val at: Long)

internal fun SQLiteDatabase.pastPurchases() =
    rawQuery("SELECT trip_id,name,at_ms FROM events WHERE action='purchase' ORDER BY id", null).use {
        buildList { while (it.moveToNext()) add(PastPurchase(it.getString(0).orEmpty(), it.getString(1), it.getLong(2))) }
    }

/** Call on the main thread. The app has one, see [of]. Everything waits here for a day, so what is undone is never sent. */
internal class Sharing(
    private val context: Context, private val server: SharingServer? = Companion.server,
    private val zone: ZoneId = ZoneId.systemDefault()
) {
    companion object {
        /** One queue for the whole process: a delete always runs after any send that started before it. */
        val network = Executors.newSingleThreadExecutor()
        private var shared: Sharing? = null
        /** One for the whole process: an invite can open a second copy of the screen, and a stop must reach both. */
        fun of(context: Context): Sharing = context.applicationContext.let { app ->
            shared?.takeIf { it.context === app } ?: Sharing(app).also { shared = it }
        }
        var server: SharingServer? = if (BuildConfig.SHARING_URL.isBlank()) null
            else SupabaseSharing(BuildConfig.SHARING_URL, BuildConfig.SHARING_KEY)
        private const val WAIT_MS = 86_400_000L
        private const val BATCH = 200
        private const val FIXES = 50
        /** What may wait on the phone. The oldest go first. */
        private const val MOST = 1_000
        private const val MOST_FIXES = 100
    }

    private val prefs = context.getSharedPreferences("sharing", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val products by lazy { Products(context) }
    private var sending = false
    val configured get() = server != null

    var on by mutableStateOf(configured && prefs.getBoolean("on", false))
        private set
    /** A delete the server has not confirmed yet. Sharing cannot start again before it has. */
    var deleting by mutableStateOf(prefs.getBoolean("deleting", false))
        private set
    var asking by mutableStateOf(false)
        private set
    /** Unsent purchases and corrections, kept while a stop can still be undone. */
    private var held by mutableStateOf<Pair<List<JSONObject>, List<JSONObject>>?>(null)
    val canUndoStop get() = held != null
    /** The last delete did not reach the server. */
    var deleteFailed by mutableStateOf(false)
        private set
    private var forgetting = false
    /** When past purchases may be sent, or 0 if they were not added. */
    private var pastReady by mutableLongStateOf(prefs.getLong("pastReady", 0))
    val pastAdded get() = pastReady > 0
    fun canUndoPast(now: Long = System.currentTimeMillis()) = now < pastReady
    val waiting get() = outbox().size + fixes().size

    private fun outbox() = JSONArray(prefs.getString("outbox", "[]")).objects()
    private fun keep(rows: List<JSONObject>) = prefs.edit().putString("outbox", JSONArray(rows.takeLast(MOST)).toString()).apply()
    private fun fixes() = JSONArray(prefs.getString("fixes", "[]")).objects()
    private fun keepFixes(rows: List<JSONObject>) = prefs.edit().putString("fixes", JSONArray(rows.takeLast(MOST_FIXES)).toString()).apply()

    fun offer() {
        if (configured && !on && !deleting && !prefs.getBoolean("asked", false)) asking = true
    }

    fun decline() {
        prefs.edit().putBoolean("asked", true).apply()
        asking = false
    }

    fun accept(now: Long = System.currentTimeMillis()) {
        if (!configured || deleting || on) return
        val secret = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        prefs.edit().putBoolean("asked", true).putBoolean("on", true).putString("secret", secret)
            .putLong("since", now).remove("pastReady").remove("outbox").remove("fixes").apply()
        pastReady = 0
        on = true
        asking = false
    }

    /** How many purchases from before the yes could be shared. Later ones are already shared as they happen. */
    fun countPast(history: List<PastPurchase>) = match(before(history)).size

    fun addPast(history: List<PastPurchase>, now: Long = System.currentTimeMillis()) {
        if (!on || pastAdded) return
        add(before(history), now, past = true)
        rememberPast(now + WAIT_MS)
    }

    fun undoPast(now: Long = System.currentTimeMillis()) {
        if (!on || !canUndoPast(now)) return
        keep(outbox().filterNot { it.optBoolean("past") })
        rememberPast(0)
    }

    private fun rememberPast(ready: Long) {
        prefs.edit().putLong("pastReady", ready).apply()
        pastReady = ready
    }

    private fun before(history: List<PastPurchase>) = prefs.getLong("since", 0).let { since -> history.filter { it.at < since } }

    private fun match(purchases: List<PastPurchase>) =
        purchases.filterNot { isChat(it.name) }.mapNotNull { buy -> products.match(buy.name)?.let { Triple(buy.trip, it, week(buy.at)) } }.distinct()

    fun bought(trip: String, names: List<String>, now: Long = System.currentTimeMillis()) {
        if (on) add(names.map { PastPurchase(trip, it, now) }, now)
    }

    private fun add(purchases: List<PastPurchase>, now: Long, past: Boolean = false) {
        val rows = match(purchases)
        if (rows.isNotEmpty()) keep(outbox() + rows.map { (trip, product, week) ->
            JSONObject().put("id", UUID.randomUUID().toString()).put("product", product).put("week", week)
                .put("trip", trip).put("ready", now + WAIT_MS).put("past", past)
        })
    }

    private fun week(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()

    fun undone(trip: String) {
        if (on) keep(outbox().filterNot { it.getString("trip") == trip })
    }

    /**
     * Someone marked a suggestion from the chat as not an item. [id] is only for [uncorrected] and stays on the phone.
     * [mine] when this person wrote every line it came from. Otherwise the words are someone else's, and only the rule is sent.
     */
    fun corrected(id: String, words: String, rule: ChatRule, mine: Boolean, now: Long = System.currentTimeMillis()) {
        if (!on) return
        keepFixes(fixes().filterNot { it.getString("about") == id } + JSONObject().put("id", UUID.randomUUID().toString())
            .put("about", id).put("rule", rule.name.lowercase()).put("words", (if (mine) sendable(words) else null) ?: JSONObject.NULL)
            .put("week", week(now)).put("ready", now + WAIT_MS))
    }

    fun uncorrected(id: String) {
        if (on) keepFixes(fixes().filterNot { it.getString("about") == id })
    }

    fun dropUnsent() = prefs.edit().remove("outbox").remove("fixes").apply()

    /**
     * Stops now. What was sent is deleted from the server, retrying each time the app opens until it answers.
     * An undoable stop waits for the next flush before deleting.
     */
    fun stop(undoable: Boolean = false) {
        if (!on) return
        held = if (undoable) outbox() to fixes() else null
        on = false
        deleting = true
        deleteFailed = false
        prefs.edit().putBoolean("on", false).putBoolean("deleting", true).remove("outbox").remove("fixes").commit()
        if (!undoable) flush()
    }

    fun undoStop() {
        val (purchases, corrections) = held ?: return
        held = null
        prefs.edit().putBoolean("on", true).remove("deleting").apply()
        keep(purchases)
        keepFixes(corrections)
        deleting = false
        on = true
    }

    fun flush(now: Long = System.currentTimeMillis()) {
        val server = server ?: return
        if (deleting) return forget(server)
        if (!on || sending) return
        val rows = outbox().filter { it.getLong("ready") <= now }.take(BATCH)
        // One kind for each request, so the server cannot tell which words and purchases came together.
        val wrong = if (rows.isNotEmpty()) emptyList() else fixes().filter { it.getLong("ready") <= now }.take(FIXES)
        if (rows.isEmpty() && wrong.isEmpty()) return
        // On disk before the attempt: a request that seems to fail may still have been stored, and must be deleted later.
        if (!prefs.edit().putBoolean("sent", true).commit()) return
        sending = true
        fun only(rows: List<JSONObject>, vararg keys: String) =
            JSONArray(rows.map { row -> JSONObject().apply { for (key in keys) put(key, row.get(key)) } })
        val body = JSONObject().put("secret", prefs.getString("secret", null))
        if (rows.isNotEmpty()) body.put("purchases", only(rows, "id", "product", "week")) else body.put("corrections", only(wrong, "id", "rule", "words", "week"))
        network.execute {
            val result = runCatching { server.call("share", body) }
            main.post {
                sending = false
                if (result.isFailure || !on) return@post
                val done = (rows + wrong).map { it.getString("id") }.toSet()
                keep(outbox().filterNot { it.getString("id") in done })
                keepFixes(fixes().filterNot { it.getString("id") in done })
                flush(now)
            }
        }
    }

    private fun forget(server: SharingServer) {
        held = null
        if (!prefs.getBoolean("sent", false)) return forgotten()
        if (forgetting) return
        forgetting = true
        deleteFailed = false
        val body = JSONObject().put("secret", prefs.getString("secret", null))
        network.execute {
            val result = runCatching { server.call("forget", body) }
            main.post {
                forgetting = false
                if (result.isSuccess) forgotten() else deleteFailed = true
            }
        }
    }

    private fun forgotten() {
        prefs.edit().remove("deleting").remove("sent").remove("secret").remove("since").remove("pastReady").apply()
        pastReady = 0
        deleting = false
    }
}
