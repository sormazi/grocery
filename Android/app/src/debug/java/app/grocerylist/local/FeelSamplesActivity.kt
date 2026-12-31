package app.grocerylist.local

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Debug-only playground for G-304: compares three cohesive sound + haptic families across five chat/list moments.
 * Lives exclusively under `src/debug/` with its own launcher icon so it can never ship in a release build.
 */
class FeelSamplesActivity : ComponentActivity() {
    private lateinit var player: FeelPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val black = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(black, black)
        player = FeelPlayer(this)
        setContent {
            FeelSamplesScreen(player = player, onClose = ::finish)
        }
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}

private enum class FeelFamily(val label: String, val note: String) {
    Paper("paper", "thin receipt slips: warm low thump and soft brush."),
    Pencil("pencil", "graphite on cotton: dry flick and two-stroke mark."),
    Typewriter("typewriter", "dry mechanical key and platen, matching monospace.")
}

private enum class FeelMoment(val label: String, val action: String, val about: String) {
    Land("item lands", "land", "an item settles onto the list."),
    Check("checking off", "check", "a line is drawn through an item."),
    Send("sending", "send", "your message leaves the box."),
    Receive("receiving", "receive", "someone else's line arrives."),
    Claim("claim item", "claim", "maya takes an item.")
}

private fun FeelFamily.soundRes(moment: FeelMoment): Int = when (this) {
    FeelFamily.Paper -> when (moment) {
        FeelMoment.Land -> R.raw.feel_paper_land
        FeelMoment.Check -> R.raw.feel_paper_check
        FeelMoment.Send -> R.raw.feel_paper_send
        FeelMoment.Receive -> R.raw.feel_paper_receive
        FeelMoment.Claim -> R.raw.feel_paper_claim
    }
    FeelFamily.Pencil -> when (moment) {
        FeelMoment.Land -> R.raw.feel_pencil_land
        FeelMoment.Check -> R.raw.feel_pencil_check
        FeelMoment.Send -> R.raw.feel_pencil_send
        FeelMoment.Receive -> R.raw.feel_pencil_receive
        FeelMoment.Claim -> R.raw.feel_pencil_claim
    }
    FeelFamily.Typewriter -> when (moment) {
        FeelMoment.Land -> R.raw.feel_typewriter_land
        FeelMoment.Check -> R.raw.feel_typewriter_check
        FeelMoment.Send -> R.raw.feel_typewriter_send
        FeelMoment.Receive -> R.raw.feel_typewriter_receive
        FeelMoment.Claim -> R.raw.feel_typewriter_claim
    }
}

private fun FeelFamily.haptic(moment: FeelMoment): VibrationEffect = when (this) {
    FeelFamily.Paper -> when (moment) {
        FeelMoment.Land -> VibrationEffect.createWaveform(longArrayOf(0, 18), intArrayOf(0, 95), -1)
        FeelMoment.Check -> VibrationEffect.createWaveform(longArrayOf(0, 14, 42, 18), intArrayOf(0, 110, 0, 140), -1)
        FeelMoment.Send -> VibrationEffect.createWaveform(longArrayOf(0, 16), intArrayOf(0, 80), -1)
        FeelMoment.Receive -> VibrationEffect.createWaveform(longArrayOf(0, 12, 34, 10), intArrayOf(0, 65, 0, 50), -1)
        FeelMoment.Claim -> VibrationEffect.createWaveform(longArrayOf(0, 18, 48, 22), intArrayOf(0, 120, 0, 155), -1)
    }
    FeelFamily.Pencil -> when (moment) {
        FeelMoment.Land -> VibrationEffect.createWaveform(longArrayOf(0, 10), intArrayOf(0, 90), -1)
        FeelMoment.Check -> VibrationEffect.createWaveform(longArrayOf(0, 18, 36, 32), intArrayOf(0, 95, 0, 160), -1)
        FeelMoment.Send -> VibrationEffect.createWaveform(longArrayOf(0, 14), intArrayOf(0, 75), -1)
        FeelMoment.Receive -> VibrationEffect.createWaveform(longArrayOf(0, 10, 26, 12), intArrayOf(0, 60, 0, 85), -1)
        FeelMoment.Claim -> VibrationEffect.createWaveform(longArrayOf(0, 12, 22, 14, 22, 16), intArrayOf(0, 75, 0, 95, 0, 115), -1)
    }
    FeelFamily.Typewriter -> when (moment) {
        FeelMoment.Land -> VibrationEffect.createWaveform(longArrayOf(0, 14), intArrayOf(0, 150), -1)
        FeelMoment.Check -> VibrationEffect.createWaveform(longArrayOf(0, 22), intArrayOf(0, 210), -1)
        FeelMoment.Send -> VibrationEffect.createWaveform(longArrayOf(0, 12, 24, 12), intArrayOf(0, 140, 0, 110), -1)
        FeelMoment.Receive -> VibrationEffect.createWaveform(longArrayOf(0, 10), intArrayOf(0, 110), -1)
        FeelMoment.Claim -> VibrationEffect.createWaveform(longArrayOf(0, 16, 44, 20), intArrayOf(0, 175, 0, 205), -1)
    }
}

private class FeelPlayer(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
    private val sounds = buildMap {
        for (family in FeelFamily.entries) {
            for (moment in FeelMoment.entries) {
                put(family to moment, pool.load(context, family.soundRes(moment), 1))
            }
        }
    }

    val ringerNormal: Boolean
        get() = audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            (audio.getStreamVolume(AudioManager.STREAM_SYSTEM) > 0)

    val touchFeedbackOn: Boolean
        get() = Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0

    val animationsOn: Boolean
        get() = motionOn

    /** Plays sound (unless silent/muted) and haptic (only if phone touch feedback is on). Returns a short summary line. */
    fun play(family: FeelFamily, moment: FeelMoment, soundEnabled: Boolean): String {
        val playedSound = soundEnabled && ringerNormal
        if (playedSound) {
            sounds[family to moment]?.let { id -> pool.play(id, 1f, 1f, 1, 0, 1f) }
        }
        val canVibrate = touchFeedbackOn && vibrator?.hasVibrator() == true
        if (canVibrate) {
            runCatching { vibrator?.vibrate(family.haptic(moment)) }
        }
        val soundNote = when {
            !soundEnabled -> "sound off"
            !ringerNormal -> "phone silent"
            else -> "sound on"
        }
        val touchNote = if (!touchFeedbackOn) "touch off" else if (canVibrate) "touch on" else "no vibrator"
        return "${family.label} · ${moment.label} ($soundNote, $touchNote)"
    }

    fun release() {
        pool.release()
    }
}

private val sampleColors = darkColorScheme(
    primary = ink,
    background = charcoal,
    surface = charcoal,
    surfaceContainerHigh = Color(0xFF161616),
    onSurfaceVariant = Color(0xFFCCCCCC)
)

private val sampleType = Typography(
    headlineSmall = TextStyle(fontFamily = mono, fontSize = 20.sp, lineHeight = 28.sp),
    bodyLarge = TextStyle(fontFamily = mono, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = mono, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = mono, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = mono, fontSize = 14.sp)
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeelSamplesScreen(player: FeelPlayer, onClose: () -> Unit) {
    var family by rememberSaveable { mutableStateOf(FeelFamily.Paper) }
    var soundOn by rememberSaveable { mutableStateOf(true) }
    var lastStatus by rememberSaveable { mutableStateOf("") }
    var landedCount by rememberSaveable { mutableIntStateOf(0) }
    var checked by rememberSaveable { mutableStateOf(false) }
    var sentCount by rememberSaveable { mutableIntStateOf(0) }
    var receivedCount by rememberSaveable { mutableIntStateOf(0) }
    var claimed by rememberSaveable { mutableStateOf(false) }
    var playingAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun trigger(moment: FeelMoment) {
        when (moment) {
            FeelMoment.Land -> landedCount++
            FeelMoment.Check -> checked = !checked
            FeelMoment.Send -> sentCount++
            FeelMoment.Receive -> receivedCount++
            FeelMoment.Claim -> claimed = !claimed
        }
        lastStatus = player.play(family, moment, soundOn)
    }

    val stateLine = listOf(
        if (!player.ringerNormal) "phone silent" else if (soundOn) "sound on" else "sound off",
        if (player.touchFeedbackOn) "touch on" else "touch off",
        if (player.animationsOn) "motion on" else "motion off"
    ).joinToString(" · ")

    MaterialTheme(colorScheme = sampleColors, typography = sampleType) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 20.dp)
            ) {
                PageHeader("feel samples", onClose)
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Note("debug only. pick one feel for all five moments.", quiet = true)
                    Note(stateLine, quiet = true)

                    Text("set", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 11.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FeelFamily.entries.forEach { option ->
                            val picked = family == option
                            val mod = Modifier.semantics { selected = picked }
                            if (picked) NoticeButton("[${option.label}]", modifier = mod) { family = option }
                            else OutlineButton(option.label, modifier = mod) { family = option }
                        }
                    }
                    Note(family.note, quiet = true)

                    Toggle("sound", soundOn) { soundOn = !soundOn }

                    HorizontalDivider(color = ink.copy(alpha = 0.12f))

                    // Live visual stage so every moment also reads clearly with zero sound.
                    MomentCard(
                        moment = FeelMoment.Land,
                        busy = playingAll,
                        onPlay = { trigger(FeelMoment.Land) }
                    ) {
                        AnimatedContent(
                            targetState = landedCount,
                            transitionSpec = {
                                if (motionOn) (fadeIn(coming()) togetherWith fadeOut(going()))
                                else handOver()
                            },
                            label = "land"
                        ) { count ->
                            Text(
                                if (count == 0) "[ ] eggs" else "[ ] milk · landed #$count",
                                modifier = Modifier.arrive(if (count == 0) null else ALONE),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    MomentCard(
                        moment = FeelMoment.Check,
                        busy = playingAll,
                        onPlay = { trigger(FeelMoment.Check) }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (checked) "[x]" else "[ ]", maxLines = 1)
                            ItemName(
                                name = "oat milk",
                                done = checked,
                                color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else ink
                            )
                        }
                    }

                    MomentCard(
                        moment = FeelMoment.Send,
                        busy = playingAll,
                        onPlay = { trigger(FeelMoment.Send) }
                    ) {
                        AnimatedContent(
                            targetState = sentCount,
                            transitionSpec = {
                                if (motionOn) (fadeIn(coming()) togetherWith fadeOut(going()))
                                else handOver()
                            },
                            label = "send"
                        ) { count ->
                            Text(
                                if (count == 0) "> heading to the store" else "> heading to the store (#$count)",
                                modifier = Modifier.arrive(if (count == 0) null else ALONE),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    MomentCard(
                        moment = FeelMoment.Receive,
                        busy = playingAll,
                        onPlay = { trigger(FeelMoment.Receive) }
                    ) {
                        AnimatedContent(
                            targetState = receivedCount,
                            transitionSpec = {
                                if (motionOn) (fadeIn(coming()) togetherWith fadeOut(going()))
                                else handOver()
                            },
                            label = "receive"
                        ) { count ->
                            Row(
                                modifier = Modifier.arrive(if (count == 0) null else ALONE),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    if (count == 0) "can you grab limes?" else "can you grab limes? (#$count)",
                                    Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                AdderBadge(Adder("M", "maya"))
                            }
                        }
                    }

                    MomentCard(
                        moment = FeelMoment.Claim,
                        busy = playingAll,
                        onPlay = { trigger(FeelMoment.Claim) }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("[ ]", maxLines = 1)
                            Text("wine", color = ink, maxLines = 1)
                            if (claimed) {
                                Text(
                                    "· maya",
                                    color = notice,
                                    modifier = Modifier.arrive(ALONE),
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (lastStatus.isNotEmpty()) {
                        Box(Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                            StatusNote(lastStatus)
                        }
                    }

                    TextButton(
                        enabled = !playingAll,
                        onClick = {
                            playingAll = true
                            scope.launch {
                                for (m in FeelMoment.entries) {
                                    trigger(m)
                                    delay(550)
                                }
                                playingAll = false
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text(if (playingAll) "playing…" else "> play all five") }
                }
            }
        }
    }
}

@Composable
private fun MomentCard(
    moment: FeelMoment,
    busy: Boolean,
    onPlay: () -> Unit,
    preview: @Composable () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF161616), RoundedCornerShape(8.dp))
            .border(1.dp, ink.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(moment.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Note(moment.about, quiet = true)
            }
            OutlineButton(moment.action, enabled = !busy, onClick = onPlay)
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) {
            preview()
        }
    }
}
