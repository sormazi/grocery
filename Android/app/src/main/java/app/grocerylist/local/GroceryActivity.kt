package app.grocerylist.local

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.Manifest.permission.RECORD_AUDIO
import android.speech.RecognizerIntent
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import org.json.JSONObject
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

internal data class StoreMatch(val label: String, val latitude: Double, val longitude: Double)
internal const val ONBOARDING_STEPS = 4
private const val NOTIFICATIONS_HINT = "Allow Grocery notifications in Android settings."
private const val PRECISE_HINT = "Allow precise location in Android settings for store reminders."
private const val PRECISE_SETTINGS_HINT = "Enable precise location in Android settings."

class GroceryActivity : ComponentActivity() {
    private val data by lazy { GroceryData(this) }
    private val reminders by lazy { Reminders(this) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    internal var items by mutableStateOf<List<Item>>(emptyList())
        private set
    internal var stores by mutableStateOf<List<Store>>(emptyList())
        private set
    internal var status by mutableStateOf("")
        private set
    internal var canUndo by mutableStateOf(false)
        private set
    internal var saving by mutableStateOf(false)
        private set

    internal var matches by mutableStateOf<List<StoreMatch>>(emptyList())
        private set

    internal var walkthroughSeen by mutableStateOf(true)
        private set
    internal var onboardingOpen by mutableStateOf(false)
        private set
    internal var onboardingStep by mutableStateOf(0)
        private set
    internal var practiceItems by mutableStateOf<List<Item>>(emptyList())
        private set
    private var practiceDictation = false
    internal var notificationsNeedSettings by mutableStateOf(false)
        private set
    internal var preciseNeedsSettings by mutableStateOf(false)
        private set
    internal var preciseEnabled by mutableStateOf(false)
        private set
    internal var backgroundEnabled by mutableStateOf(false)
        private set
    internal var alertsEnabled by mutableStateOf(false)
        private set
    internal var canSwitchArrivalSound by mutableStateOf(false)
        private set
    internal var openListSignal by mutableStateOf(0)
        private set
    private var priorityRequestPending = false

    private var requestLocationAfterNotifications = false

    internal fun finishWalkthrough() {
        stopPracticeRecording()
        walkthroughSeen = true
        onboardingOpen = false
        practiceItems = emptyList()
        getPreferences(MODE_PRIVATE).edit().putBoolean("walkthroughSeen", true).remove("onboardingStep").apply()
    }

    internal fun openOnboarding() {
        practiceItems = emptyList()
        status = ""
        onboardingStep = 0
        onboardingOpen = true
    }

    internal fun showOnboardingStep(step: Int) {
        stopPracticeRecording()
        onboardingStep = step.coerceIn(0, ONBOARDING_STEPS - 1)
        status = ""
        if (!walkthroughSeen) getPreferences(MODE_PRIVATE).edit().putInt("onboardingStep", onboardingStep).apply()
    }

    internal fun addPractice(text: String, spoken: Boolean = false) {
        if (!onboardingOpen) return
        val added = splitItems(text, spoken).map { Item(it) }
        if (added.isEmpty()) return
        practiceItems = (practiceItems + added).takeLast(20)
        status = ""
    }

    internal fun togglePractice(item: Item) {
        practiceItems = practiceItems.map { if (it.id == item.id) it.copy(done = !it.done) else it }
    }

    internal fun deletePractice(item: Item) {
        practiceItems = practiceItems.filterNot { it.id == item.id }
    }

    private fun stopPracticeRecording() {
        if (practiceDictation && recording) stopRecording(send = false)
    }

    private fun addDictated(text: String) {
        if (practiceDictation) addPractice(text, spoken = true) else add(text, spoken = true)
    }

    private var addedIds = emptySet<String>()
    private var pendingName: String? = null
    private var locationRequest: CancellationTokenSource? = null
    private var registered = emptySet<String>()

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val name = pendingName
        pendingName = null
        refreshReminderPermissions()
        if (preciseEnabled) {
            if (name != null) locateStore(name)
        } else status = PRECISE_HINT
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshReminderPermissions()
        if (!granted) status = NOTIFICATIONS_HINT
        if (requestLocationAfterNotifications) {
            requestLocationAfterNotifications = false
            requestPreciseLocation()
        }
    }

    private val voice by lazy { getSharedPreferences("voice", MODE_PRIVATE) }
    internal val voiceURL get() = voice.getString("url", "").orEmpty()
    internal val voiceToken get() = voice.getString("token", "").orEmpty()
    internal var recording by mutableStateOf(false)
        private set
    internal var transcribing by mutableStateOf(false)
        private set
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private val handler = Handler(Looper.getMainLooper())
    private val recordingLimit = Runnable { stopRecording(send = true) }
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else status = "Allow microphone access to dictate."
    }

    private val systemDictation = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == RESULT_OK && text != null) addDictated(text)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingName = savedInstanceState?.getString("pendingName")
        requestLocationAfterNotifications = savedInstanceState?.getBoolean("locationAfterNotifications") == true
        priorityRequestPending = savedInstanceState?.getBoolean("priorityRequestPending") == true
        items = data.items
        stores = data.stores
        restoreOnboarding(savedInstanceState)
        if (intent.action == OPEN_ARRIVAL_LIST) openedFromAlert()
        setContent { GroceryScreen(this) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == OPEN_ARRIVAL_LIST) openedFromAlert()
    }

    private fun restoreOnboarding(saved: Bundle?) {
        val prefs = getPreferences(MODE_PRIVATE)
        walkthroughSeen = prefs.getBoolean("walkthroughSeen", false)
        // Earlier versions only stored walkthroughSeen; anyone with saved data has already used the app.
        if (!walkthroughSeen && !prefs.contains("onboardingStep") && (items.isNotEmpty() || stores.isNotEmpty())) {
            finishWalkthrough()
        }
        if (!walkthroughSeen && !prefs.contains("onboardingStep")) prefs.edit().putInt("onboardingStep", 0).apply()
        onboardingOpen = saved?.getBoolean("onboardingOpen") ?: !walkthroughSeen
        onboardingStep = (saved?.getInt("onboardingStep") ?: prefs.getInt("onboardingStep", 0))
            .coerceIn(0, ONBOARDING_STEPS - 1)
        practiceDictation = saved?.getBoolean("practiceDictation") == true
        val names = saved?.getStringArrayList("practiceNames").orEmpty()
        val done = saved?.getBooleanArray("practiceDone") ?: BooleanArray(0)
        practiceItems = names.mapIndexed { index, name -> Item(name, done.getOrElse(index) { false }) }
    }

    private fun openedFromAlert() {
        finishWalkthrough()
        openListSignal++
    }

    override fun onResume() {
        super.onResume()
        if (priorityRequestPending) {
            priorityRequestPending = false
            reminders.allowPriority()
        }
        refreshReminderPermissions()
        registerSavedStores()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingName", pendingName)
        outState.putBoolean("priorityRequestPending", priorityRequestPending)
        outState.putBoolean("locationAfterNotifications", requestLocationAfterNotifications)
        outState.putBoolean("onboardingOpen", onboardingOpen)
        outState.putInt("onboardingStep", onboardingStep)
        outState.putBoolean("practiceDictation", practiceDictation)
        outState.putStringArrayList("practiceNames", ArrayList(practiceItems.map(Item::name)))
        outState.putBooleanArray("practiceDone", practiceItems.map(Item::done).toBooleanArray())
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        stopRecording(send = false)
        super.onStop()
    }

    override fun onDestroy() {
        locationRequest?.cancel()
        super.onDestroy()
    }

    internal fun add(text: String, spoken: Boolean = false) {
        val added = splitItems(text, spoken).map { Item(it) }
        if (added.isEmpty()) return
        update(items + added)
        addedIds = added.map(Item::id).toSet()
        canUndo = true
        status = ""
    }

    internal fun undo() {
        update(items.filterNot { it.id in addedIds })
        addedIds = emptySet()
        canUndo = false
    }

    internal fun toggle(item: Item) = update(items.map { if (it.id == item.id) it.copy(done = !it.done) else it })
    internal fun delete(item: Item) = update(items.filterNot { it.id == item.id })

    internal fun edit(item: Item, name: String) {
        val clean = name.trim().lowercase()
        if (clean.isNotEmpty()) update(items.map { if (it.id == item.id) it.copy(name = clean) else it })
    }

    private fun update(value: List<Item>) {
        data.items = value
        items = value
        canUndo = value.any { it.id in addedIds }
    }

    internal fun configureVoice(url: String, token: String): Boolean {
        val clean = url.trim()
        if (clean.isNotEmpty() && runCatching {
                val uri = URI(clean)
                uri.scheme.equals("https", ignoreCase = true) && uri.host != null &&
                    uri.userInfo == null && uri.fragment == null && uri.query == null
            }.getOrDefault(false).not()) {
            status = "Enter an HTTPS transcription URL."
            return false
        }
        voice.edit().putString("url", clean).putString("token", token.trim()).apply()
        status = ""
        return true
    }

    internal val usesRelayDictation get() = voiceURL.isNotEmpty() && voiceToken.isNotEmpty()

    internal fun dictate(practice: Boolean = false) {
        if (recording) { stopRecording(send = true); return }
        if (transcribing) return
        practiceDictation = practice
        if (!usesRelayDictation) {
            try {
                systemDictation.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say groceries. Use ‘next’ between items."))
                status = ""
            } catch (_: ActivityNotFoundException) {
                status = "Phone dictation is unavailable. Type an item or set up voice."
            }
            return
        }
        if (allowed(RECORD_AUDIO)) startRecording() else microphone.launch(RECORD_AUDIO)
    }

    @Suppress("DEPRECATION")
    private fun startRecording() {
        if (isFinishing || isDestroyed || recording || transcribing) return
        try {
            val file = File.createTempFile("grocery-", ".m4a", cacheDir)
            recordingFile = file
            val active = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            recorder = active
            active.setAudioSource(MediaRecorder.AudioSource.MIC)
            active.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            active.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            active.setAudioSamplingRate(16_000)
            active.setAudioChannels(1)
            active.setAudioEncodingBitRate(32_000)
            active.setOutputFile(file.absolutePath)
            active.prepare()
            active.start()
            recording = true
            status = "recording…"
            handler.postDelayed(recordingLimit, 20_000)
        } catch (_: Exception) {
            recorder?.release()
            recorder = null
            recordingFile?.delete()
            recordingFile = null
            status = "Could not start the microphone."
        }
    }

    private fun stopRecording(send: Boolean) {
        val active = recorder ?: return
        handler.removeCallbacks(recordingLimit)
        val stopped = runCatching { active.stop() }.isSuccess
        active.release()
        recorder = null
        recording = false
        val file = recordingFile
        recordingFile = null
        status = ""
        if (file == null) return
        if (!send || !stopped) {
            file.delete()
            if (send) status = "Recording too short. Try again or type an item."
            return
        }
        val url = voiceURL
        val token = voiceToken
        transcribing = true
        status = "transcribing…"
        Thread {
            val result = runCatching {
                val connection = URI(url).toURL().openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 10_000
                    connection.readTimeout = 25_000
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "audio/mp4")
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setFixedLengthStreamingMode(file.length())
                    connection.outputStream.use { output -> file.inputStream().use { it.copyTo(output) } }
                    check(connection.responseCode == 200)
                    connection.inputStream.bufferedReader().use { JSONObject(it.readText()).getString("text") }
                } finally { connection.disconnect() }
            }
            file.delete()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                transcribing = false
                val text = result.getOrNull()
                if (text == null) status = "Transcription unavailable. Try again or type an item."
                else if (splitItems(text, spoken = true).isEmpty()) status = "No groceries heard."
                else addDictated(text)
            }
        }.start()
    }

    internal fun saveStore(name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || saving || pendingName != null) return
        if (stores.size >= 100) {
            status = "Remove a saved store first (100 max)."
            return
        }
        if (allowed(ACCESS_FINE_LOCATION)) locateStore(clean)
        else {
            pendingName = clean
            locationPermission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
        }
    }

    internal fun clearMatches() { matches = emptyList() }

    internal fun findStore(query: String) {
        val clean = query.trim()
        if (saving || clean.isEmpty()) return
        clearMatches()
        val parts = clean.split(',')
        val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
        val lon = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
        if (parts.size == 2 && lat != null && lon != null) {
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                matches = listOf(StoreMatch(clean, lat, lon))
                status = ""
            } else status = "Enter valid latitude and longitude."
            return
        }
        if (!Geocoder.isPresent()) {
            status = "Address search is unavailable. Paste latitude, longitude from Maps."
            return
        }
        saving = true
        status = "Looking up the address…"
        val geocoder = Geocoder(applicationContext)
        if (Build.VERSION.SDK_INT >= 33) {
            geocoder.getFromLocationName(clean, 5, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: List<Address>) = finishLookup(addresses)
                override fun onError(errorMessage: String?) = finishLookup(emptyList())
            })
        } else lookupLegacy(geocoder, clean)
    }

    @Suppress("DEPRECATION")
    private fun lookupLegacy(geocoder: Geocoder, query: String) {
        Thread {
            finishLookup(runCatching { geocoder.getFromLocationName(query, 5).orEmpty() }.getOrDefault(emptyList()))
        }.start()
    }

    private fun finishLookup(addresses: List<Address>) = runOnUiThread {
        if (isDestroyed) return@runOnUiThread
        saving = false
        matches = addresses.filter { it.hasLatitude() && it.hasLongitude() }.map {
            val label = (0..it.maxAddressLineIndex).mapNotNull(it::getAddressLine).joinToString(", ")
            StoreMatch(label.ifBlank { "${it.latitude}, ${it.longitude}" }, it.latitude, it.longitude)
        }.distinct()
        status = if (matches.isEmpty()) "No address found. Add the city or paste coordinates." else ""
    }

    internal fun saveMatch(name: String, match: StoreMatch): Boolean {
        val clean = name.trim()
        if (clean.isEmpty() || saving || match !in matches) return false
        if (stores.size >= 100) {
            status = "Remove a saved store first (100 max)."
            return false
        }
        persistStore(Store(clean, match.latitude, match.longitude), inside = false)
        clearMatches()
        return true
    }

    private fun persistStore(store: Store, inside: Boolean) {
        if (inside) data.setVisit(store.id, true)
        data.stores = stores + store
        stores = data.stores
        status = if (allowed(ACCESS_BACKGROUND_LOCATION) && allowed(ACCESS_FINE_LOCATION)) {
            if (inside) "Saved. Reminders begin on your next visit." else "Saved. Reminder added for ${store.name}."
        } else "Saved. Turn on notifications and background location for reminders."
        registerSavedStores()
    }

    @SuppressLint("MissingPermission")
    private fun locateStore(name: String) {
        saving = true
        status = "Getting your location…"
        val source = CancellationTokenSource()
        locationRequest = source
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setMaxUpdateAgeMillis(5_000)
            .setDurationMillis(15_000)
            .build()
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(request, source.token)
            .addOnCompleteListener { result ->
                if (isDestroyed || source.token.isCancellationRequested) return@addOnCompleteListener
                saving = false
                locationRequest = null
                val fix = if (result.isSuccessful) result.result else null
                if (fix == null || !fix.hasAccuracy() || fix.accuracy > 125 ||
                    SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos > 60_000_000_000L
                ) {
                    status = "No precise location. Try again near the entrance with Location on."
                    return@addOnCompleteListener
                }
                persistStore(Store(name, fix.latitude, fix.longitude), inside = true)
            }
    }

    private fun registerSavedStores() {
        if (!allowed(ACCESS_BACKGROUND_LOCATION) || !allowed(ACCESS_FINE_LOCATION)) {
            registered = emptySet()
            return
        }
        val missing = stores.filterNot { it.id in registered }
        val task = reminders.register(missing) ?: return
        val ids = missing.map(Store::id).toSet()
        registered += ids
        task.addOnFailureListener {
            registered -= ids
            status = "Could not arm store reminders. Check Location and Google Play services."
        }
    }

    internal fun removeStore(store: Store) {
        stores = stores.filterNot { it.id == store.id }
        data.stores = stores
        data.setVisit(store.id, false)
        registered -= store.id
        reminders.remove(store)
    }

    private fun refreshReminderPermissions() {
        preciseEnabled = allowed(ACCESS_FINE_LOCATION)
        backgroundEnabled = allowed(ACCESS_BACKGROUND_LOCATION)
        alertsEnabled = notifications.areNotificationsEnabled() &&
            reminders.channel().importance != NotificationManager.IMPORTANCE_NONE
        canSwitchArrivalSound = reminders.canSwitchToPings()
        if (alertsEnabled && status == NOTIFICATIONS_HINT ||
            preciseEnabled && (status == PRECISE_HINT || status == PRECISE_SETTINGS_HINT)) status = ""
        notificationsNeedSettings = !(Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS) &&
            !dataAskedForNotifications())
        preciseNeedsSettings = !preciseEnabled && getPreferences(MODE_PRIVATE).getBoolean("askedPrecise", false) &&
            !shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)
    }

    internal fun enableReminders() {
        if (Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS) && !dataAskedForNotifications()) {
            requestLocationAfterNotifications = true
            requestNotifications()
        } else requestPreciseLocation()
    }

    internal fun allowPreciseLocation() {
        if (preciseNeedsSettings) backgroundSettings() else requestPreciseLocation()
    }

    private fun requestPreciseLocation() {
        if (allowed(ACCESS_FINE_LOCATION)) return
        if (getPreferences(MODE_PRIVATE).getBoolean("askedPrecise", false) &&
            !shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)
        ) {
            status = PRECISE_SETTINGS_HINT
            return
        }
        getPreferences(MODE_PRIVATE).edit().putBoolean("askedPrecise", true).apply()
        locationPermission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
    }

    private fun requestNotifications() {
        getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply()
        notificationsNeedSettings = true
        notificationPermission.launch(POST_NOTIFICATIONS)
    }

    internal fun backgroundSettings() {
        openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    internal fun notificationSettings() {
        if (Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS) &&
            !dataAskedForNotifications()
        ) {
            requestNotifications()
        } else {
            val intent = if (notifications.areNotificationsEnabled()) {
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, reminders.channelId)
            } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            openSettings(intent.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun dataAskedForNotifications() = getPreferences(MODE_PRIVATE).getBoolean("asked", false)

    internal fun prioritySettings() {
        if (notifications.isNotificationPolicyAccessGranted) notificationSettings()
        else {
            priorityRequestPending = true
            openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    internal fun useArrivalPings() {
        if (reminders.switchToPings()) status = "Three-ping alerts enabled."
        refreshReminderPermissions()
    }

    internal fun testArrivalAlert() {
        status = if (reminders.testAlert()) "Test alert sent. Tap it to open the list."
            else "Enable Store arrivals in notification settings to test."
    }

    private fun openSettings(intent: Intent) {
        try { startActivity(intent) }
        catch (_: ActivityNotFoundException) { status = "Open Android Settings to change this permission." }
    }
}
