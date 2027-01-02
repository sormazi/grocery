package app.grocerylist.local

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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

/** Seam for SoundPool loading; completion must report the result of this particular load. */
internal interface FeelSoundLoader {
    fun load(moment: FeelMoment, onComplete: (Boolean) -> Unit)
    fun play(moment: FeelMoment)
    fun release()
}

private class AndroidFeelSoundLoader(context: Context) : FeelSoundLoader {
    private val app = context.applicationContext
    private val pool: SoundPool
    private val soundIds = HashMap<FeelMoment, Int>()
    private val completions = HashMap<Int, (Boolean) -> Unit>()

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        pool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attrs)
            .build()
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            completions.remove(sampleId)?.invoke(status == 0)
        }
    }

    override fun load(moment: FeelMoment, onComplete: (Boolean) -> Unit) {
        val sampleId = pool.load(app, moment.resId, 1)
        if (sampleId == 0) {
            onComplete(false)
        } else {
            soundIds[moment] = sampleId
            completions[sampleId] = onComplete
        }
    }

    override fun play(moment: FeelMoment) {
        soundIds[moment]?.let { pool.play(it, 1f, 1f, 1, 0, 1f) }
    }

    override fun release() {
        completions.clear()
        soundIds.clear()
        pool.release()
    }
}

/**
 * Single owner of typewriter sounds and haptics. Loads the five existing sounds into a SoundPool
 * using USAGE_NOTIFICATION. "sounds" setting turns sounds off without changing haptics.
 */
internal object Feel {
    private const val PREFS = "grocery_ui"
    private const val KEY_SOUNDS = "sounds"

    private enum class LoadState { Loading, Ready, Failed }
    private data class PendingSound(val moment: FeelMoment, val context: Context, val askedAt: Long)

    private var loader: FeelSoundLoader? = null
    private val states = HashMap<FeelMoment, LoadState>()
    private val attempts = HashMap<FeelMoment, Int>()
    private var pending: PendingSound? = null
    private var startedActivities = 0
    private var appInForeground = true
    private var lifecycleApp: Context? = null

    /** Observable state for the "sounds" toggle in Settings. On by default. */
    var soundsEnabled by mutableStateOf(true)
        private set

    /** Test hook: overrides actual SoundPool playback when non-null. */
    internal var playOverride: ((FeelMoment) -> Unit)? = null
    /** Test hook: overrides system sound gate check when non-null. */
    internal var canPlayOverride: (() -> Boolean)? = null

    /** Test hook: overrides SoundPool loading when non-null. */
    internal var loadOverride: ((Context) -> FeelSoundLoader)? = null
    /** Test hook: uses a controlled monotonic clock when non-null. */
    internal var nowOverride: (() -> Long)? = null

    fun init(context: Context) {
        val app = context.applicationContext
        soundsEnabled = app.getSharedPreferences(PREFS, 0).getBoolean(KEY_SOUNDS, true)
        if (loader != null) return
        watchLifecycle(app)
        val newLoader = loadOverride?.invoke(app) ?: AndroidFeelSoundLoader(app)
        loader = newLoader
        FeelMoment.entries.forEach { startLoad(newLoader, it) }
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

    private fun now(): Long = nowOverride?.invoke() ?: SystemClock.elapsedRealtime()

    private fun startLoad(source: FeelSoundLoader, moment: FeelMoment) {
        if (loader !== source || states[moment] == LoadState.Loading || states[moment] == LoadState.Ready) return
        val attempt = attempts[moment] ?: 0
        if (attempt >= 3) return
        attempts[moment] = attempt + 1
        states[moment] = LoadState.Loading
        source.load(moment) { loaded -> onLoaded(source, moment, loaded) }
    }

    private fun onLoaded(source: FeelSoundLoader, moment: FeelMoment, success: Boolean) {
        if (loader !== source) return // A late callback from a released pool must not play.
        states[moment] = if (success) LoadState.Ready else LoadState.Failed
        val requested = pending ?: return
        if (requested.moment != moment) return
        pending = null
        if (success && now() - requested.askedAt <= 300) playSound(source, moment, requested.context)
    }

    private fun playSound(source: FeelSoundLoader, moment: FeelMoment, context: Context) {
        if (loader !== source || !appInForeground || !soundsEnabled || !canPlay(context)) return
        source.play(moment)
    }

    private fun watchLifecycle(app: Context) {
        if (lifecycleApp === app) return
        val application = app as? Application ?: return
        lifecycleApp = app
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                appInForeground = true
            }
            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                appInForeground = startedActivities > 0
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    internal fun setAppForeground(inForeground: Boolean) {
        appInForeground = inForeground
    }

    internal fun release() {
        pending = null
        states.clear()
        attempts.clear()
        val oldLoader = loader
        loader = null
        oldLoader?.release()
    }

    internal fun trigger(moment: FeelMoment, context: Context, view: View?) {
        // Haptics always obey the phone's own touch feedback setting, independent of "sounds".
        val haptic = hapticFor(moment)
        if (haptic != null && view != null) {
            view.performHapticFeedback(haptic)
        }
        pending = null // Even an immediately playable or blocked request supersedes an older wait.
        if (!soundsEnabled || !canPlay(context)) return
        val override = playOverride
        if (override != null) {
            override(moment)
            return
        }
        val source = loader ?: return
        if (states[moment] == LoadState.Ready) {
            playSound(source, moment, context)
            return
        }
        val attempt = attempts[moment] ?: 0
        if (states[moment] != LoadState.Loading && attempt >= 3) return // A third in-flight load still accepts the newest request.
        pending = PendingSound(moment, context.applicationContext, now())
        if (states[moment] != LoadState.Loading) startLoad(source, moment)
    }

    fun send(context: Context, view: View?) = trigger(FeelMoment.Send, context, view)
    fun receive(context: Context, view: View?) = trigger(FeelMoment.Receive, context, view)
    fun land(context: Context, view: View?) = trigger(FeelMoment.Land, context, view)
    fun checkOff(context: Context, view: View?) = trigger(FeelMoment.CheckOff, context, view)
    fun claim(context: Context, view: View?) = trigger(FeelMoment.Claim, context, view)
}
