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
 * Plays "receive" once when a message from someone else arrives with a server [ChatMessage.seq]
 * strictly greater than both [liveFrom] and the highest seq previously seen.
 * Null [liveFrom] (not caught up yet, failed sync, paused, turning, switching lists) stays silent.
 * Messages without a seq (own unsent) never count.
 */
internal class ReceiveSoundTracker {
    private var lastSeq = 0L

    fun shouldPlay(liveFrom: Long?, messages: List<ChatMessage>, me: String?): Boolean {
        if (liveFrom == null) return false
        val floor = maxOf(liveFrom, lastSeq)
        var highest = floor
        var freshFromOther = false
        for (msg in messages) {
            val seq = msg.seq ?: continue
            if (seq > floor) {
                if (seq > highest) highest = seq
                if (msg.by != null && msg.by != me) freshFromOther = true
            }
        }
        lastSeq = highest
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
