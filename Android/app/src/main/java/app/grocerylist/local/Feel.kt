package app.grocerylist.local

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Five moments that carry a typewriter sound and/or haptic feel. Nothing else makes a sound. */
internal enum class FeelMoment(val resId: Int) {
    Send(R.raw.feel_typewriter_send),
    Receive(R.raw.feel_typewriter_receive),
    Land(R.raw.feel_typewriter_land),
    CheckOff(R.raw.feel_typewriter_check),
    Claim(R.raw.feel_typewriter_claim)
}

/**
 * Plays at notification volume, never on vibrate, silent, or Do Not Disturb.
 * Never checks STREAM_SYSTEM volume.
 */
internal fun canPlayFeelSound(ringerMode: Int, interruptionFilter: Int): Boolean {
    if (ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
    return interruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL ||
        interruptionFilter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN
}

/** Decides which haptic constant a moment uses. Receive has no haptic. */
internal fun hapticFor(moment: FeelMoment, sdkInt: Int = Build.VERSION.SDK_INT): Int? = when (moment) {
    FeelMoment.Receive -> null
    FeelMoment.Send, FeelMoment.Land, FeelMoment.Claim -> HapticFeedbackConstants.CLOCK_TICK
    FeelMoment.CheckOff -> if (sdkInt >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK
}

/**
 * Tracks which message IDs have already been seen in the currently open list so
 * "receive" only sounds for someone else's new messages arriving while the chat is open
 * and resumed, after the first sync succeeds, once per batch, and never for messages
 * loaded from the phone or missed while away.
 */
internal class ReceiveFeelGate {
    private var openListId: String? = null
    private val knownIds = HashSet<String>()
    private var primed = false
    private var resumed = false
    private var awaitingSync = true

    /** Call when switching lists so missed messages stay silent until the first sync finishes. */
    fun prime(listId: String?, currentIds: Collection<String>) {
        openListId = listId
        knownIds.clear()
        knownIds.addAll(currentIds)
        primed = listId != null
        awaitingSync = true
    }

    /** Call on ON_RESUME: stays quiet until the first successful sync after returning. */
    fun onResume(listId: String?, currentIds: Collection<String>) {
        resumed = true
        prime(listId, currentIds)
    }

    /** Call on ON_PAUSE: no sound while the screen is not resumed. */
    fun onPause() {
        resumed = false
        awaitingSync = true
    }

    /**
     * Call when a sync attempt completes. Every message present on the list is absorbed;
     * only a successful sync unlocks receive sounds.
     */
    fun onSyncFinished(listId: String?, currentIds: Collection<String>, succeeded: Boolean) {
        if (listId == null || listId != openListId) return
        knownIds.addAll(currentIds)
        if (succeeded) awaitingSync = false
    }

    /** Returns true at most once when one or more new messages from someone else arrive on the open list. */
    fun shouldPlay(listId: String?, messages: List<ChatMessage>, me: String?): Boolean {
        if (listId == null || listId != openListId || !primed) {
            prime(listId, messages.map(ChatMessage::id))
            return false
        }
        if (!resumed || awaitingSync) {
            knownIds.addAll(messages.map(ChatMessage::id))
            return false
        }
        var freshFromOther = false
        for (msg in messages) {
            if (knownIds.add(msg.id) && msg.by != null && msg.by != me) {
                freshFromOther = true
            }
        }
        return freshFromOther
    }
}

/**
 * Single owner of typewriter sounds and haptics. Loads each sound once into a SoundPool
 * using USAGE_NOTIFICATION. "sounds" setting turns sounds off without changing haptics.
 */
internal object Feel {
    private const val PREFS = "grocery_ui"
    private const val KEY_SOUNDS = "sounds"

    private var pool: SoundPool? = null
    private val soundIds = HashMap<FeelMoment, Int>()
    private val loaded = HashSet<Int>()

    /** Observable state for the "sounds" toggle in Settings. On by default. */
    var soundsEnabled by mutableStateOf(true)
        private set

    /** Test hook: overrides actual SoundPool playback when non-null. */
    internal var playOverride: ((FeelMoment) -> Unit)? = null
    /** Test hook: overrides system sound gate check when non-null. */
    internal var canPlayOverride: (() -> Boolean)? = null

    fun init(context: Context) {
        val app = context.applicationContext
        soundsEnabled = app.getSharedPreferences(PREFS, 0).getBoolean(KEY_SOUNDS, true)
        if (pool != null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val sp = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attrs)
            .build()
        sp.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) loaded.add(sampleId)
        }
        FeelMoment.entries.forEach { moment ->
            soundIds[moment] = sp.load(app, moment.resId, 1)
        }
        pool = sp
    }

    fun setSounds(context: Context, on: Boolean) {
        soundsEnabled = on
        context.applicationContext.getSharedPreferences(PREFS, 0).edit().putBoolean(KEY_SOUNDS, on).apply()
    }

    private fun canPlay(context: Context): Boolean {
        canPlayOverride?.let { return it() }
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val notif = context.getSystemService(NotificationManager::class.java)
        val filter = notif?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
        return canPlayFeelSound(audio.ringerMode, filter)
    }

    internal fun trigger(moment: FeelMoment, context: Context, view: View?) {
        // Haptics always obey the phone's own touch feedback setting, independent of "sounds".
        val haptic = hapticFor(moment)
        if (haptic != null && view != null) {
            view.performHapticFeedback(haptic)
        }
        if (!soundsEnabled || !canPlay(context)) return
        val override = playOverride
        if (override != null) {
            override(moment)
            return
        }
        val sp = pool ?: return
        val sid = soundIds[moment] ?: return
        if (sid in loaded) {
            sp.play(sid, 1f, 1f, 1, 0, 1f)
        }
    }

    fun send(context: Context, view: View?) = trigger(FeelMoment.Send, context, view)
    fun receive(context: Context, view: View?) = trigger(FeelMoment.Receive, context, view)
    fun land(context: Context, view: View?) = trigger(FeelMoment.Land, context, view)
    fun checkOff(context: Context, view: View?) = trigger(FeelMoment.CheckOff, context, view)
    fun claim(context: Context, view: View?) = trigger(FeelMoment.Claim, context, view)
}
