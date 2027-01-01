package app.grocerylist.local

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.DialogWindowProvider
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/*
 * How everything in the app moves. There is one curve and two lengths, and nothing scales, bounces or flies.
 *  - Coming in: rises a little and fades in, from the top of the screen down. See [arrive].
 *  - Going away: fades out where it is, before anything else comes in.
 *  - Staying: glides to its new place.
 * res/anim/panel_*.xml has the same numbers for dialogs, whose windows the system animates.
 * UX.md sets 300 ms as the most a change may take: one thing leaving and another coming in add up to that.
 * Bottom sheets are Material's own and slide for 300 ms on this curve.
 * The paper in a conversation is the one exception: it tilts when something lands on it ([nudged]) and unfolds ([unfolding]).
 */
internal const val COMING = 220
internal const val GOING = 80
private const val STEP = 12
private const val LAST_STEP = 8
private val rise = 16.dp

/** False when the phone's "remove animations" setting is on. Compose then finishes its own animations at once. */
internal val motionOn get() = ValueAnimator.areAnimatorsEnabled()

internal fun <T> gliding(): TweenSpec<T> = tween(COMING, easing = FastOutSlowInEasing)
/** Starts once whatever was there before has gone. */
internal fun <T> coming(): TweenSpec<T> = tween(COMING, GOING, FastOutSlowInEasing)
internal fun <T> going(): TweenSpec<T> = tween(GOING, easing = FastOutSlowInEasing)

/** The place of something that comes in by itself, with nothing leaving before it. */
internal const val ALONE = -1

/** Comes in when it is first shown. [place] counts down the screen from 0; null means it is simply there. */
internal fun Modifier.arrive(place: Int?): Modifier = if (place == null) this else composed {
    val here = remember { Animatable(if (motionOn) 0f else 1f) }
    LaunchedEffect(Unit) {
        here.animateTo(1f, tween(COMING, if (place == ALONE) 0 else GOING + STEP * place.coerceAtMost(LAST_STEP), FastOutSlowInEasing))
    }
    graphicsLayer {
        alpha = here.value
        translationY = (1 - here.value) * rise.toPx()
    }
}

/**
 * Glides the list up until everything below [key] shows, or until [key] is at the top. What a line at the bottom of
 * the screen opens would otherwise stay below the edge, as if the tap did nothing.
 */
internal suspend fun LazyListState.reveal(key: Any) = scroll {
    var done = 0f
    animate(0f, 1f, animationSpec = gliding()) { now, _ ->
        val shown = layoutInfo.visibleItemsInfo
        val line = shown.find { it.key == key }
        if (line == null || done >= 1f) return@animate
        val room = line.offset - layoutInfo.viewportStartOffset
        // Rows further down have no height yet, so they count as one line each until they come into view.
        val last = shown.last()
        val end = last.offset + last.size + (layoutInfo.totalItemsCount - 1 - last.index) * line.size
        val left = minOf(room, end - layoutInfo.viewportEndOffset)
        if (left > 0) scrollBy(left * (now - done) / (1 - done))
        done = now
    }
}

/** Tilts back and forth once when [on] has something new in it. */
internal fun Modifier.nudged(on: List<String>): Modifier = composed {
    val tilt = remember { Animatable(0f) }
    val known = remember { on.toHashSet() }
    LaunchedEffect(on) {
        val more = on.map(known::add).any { it }
        if (!more || !motionOn) return@LaunchedEffect
        tilt.snapTo(0f)
        tilt.animateTo(0f, keyframes { durationMillis = 300; -5f at 100; 3f at 200 })
    }
    graphicsLayer { rotationZ = tilt.value }
}

/** Opens like a sheet that was folded across the middle. */
internal fun Modifier.unfolding(): Modifier = composed {
    val open = remember { Animatable(if (motionOn) 0f else 1f) }
    LaunchedEffect(Unit) { open.animateTo(1f, gliding()) }
    graphicsLayer {
        scaleY = .5f + open.value / 2
        alpha = open.value
    }
}

internal const val PAPER_SWING_DURATION_MS = 1_700

/** Paper typewriter reveal (at most 300 ms). */
internal fun printingSpec(): TweenSpec<Float> = tween(280, easing = FastOutSlowInEasing)
/** Loose pencil scribble draw across an item name (300 ms). */
internal fun scribbleDrawSpec(): TweenSpec<Float> = tween(300, easing = FastOutSlowInEasing)
/** Erasing a scribble on uncheck (80 ms). */
internal fun scribbleEraseSpec(): TweenSpec<Float> = tween(80, easing = FastOutSlowInEasing)
/** Rubber stamp landing from 1.7 to 1 (200 ms). */
internal fun stampLandSpec(): TweenSpec<Float> = tween(200, easing = FastOutSlowInEasing)
/** Paper dip recovery after the stamp lands (160 ms). */
internal fun paperDipReturnSpec(): TweenSpec<Float> = tween(160, easing = FastOutSlowInEasing)
/** Restores an interrupted swing back to the resting 3-degree tilt. */
internal fun paperSwingRestSpec(): TweenSpec<Float> = tween(COMING, easing = FastOutSlowInEasing)
/** Busy-chat swing keyframes (-2, 6.5, 1, 4, 3 degrees in 1.7 s). */
internal fun paperSwingSpec() = keyframes<Float> {
    durationMillis = PAPER_SWING_DURATION_MS
    -2f at 300
    6.5f at 680
    1f at 1050
    4f at 1380
    3f at PAPER_SWING_DURATION_MS
}

/** One thing in place of another. Whatever comes in uses [arrive]. */
internal fun handOver() = ContentTransform(EnterTransition.None, fadeOut(going()), sizeTransform = null)

/** Makes room for [value] and shows it, or fades it out and closes the gap. */
@Composable
internal fun <T : Any> Appearing(value: T?, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    AnimatedVisibility(value != null, modifier,
        enter = expandVertically(gliding()) + fadeIn(coming()), exit = shrinkVertically(gliding()) + fadeOut(going())) {
        @Suppress("UNCHECKED_CAST")
        content((value ?: last[0]) as T)
    }
}

/** A Material dialog that comes and goes like everything else. */
@Composable
internal fun AppDialog(
    onDismissRequest: () -> Unit, title: @Composable () -> Unit, text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit, dismissButton: (@Composable () -> Unit)? = null
) = AlertDialog(
    onDismissRequest = onDismissRequest, confirmButton = confirmButton, dismissButton = dismissButton, text = text,
    title = {
        val view = LocalView.current
        remember(view) { (view.parent as? DialogWindowProvider)?.window?.setWindowAnimations(R.style.Panel); view }
        title()
    }
)

/** The line through a checked item is drawn across, one text line after another. */
@Composable
internal fun ItemName(name: String, done: Boolean, color: Color) {
    val across by animateFloatAsState(if (done) 1f else 0f, gliding(), label = "strike")
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(name, Modifier.drawWithContent {
        drawContent()
        val text = layout ?: return@drawWithContent
        if (across <= 0f) return@drawWithContent
        var left = across * (0 until text.lineCount).sumOf { (text.getLineRight(it) - text.getLineLeft(it)).toDouble() }.toFloat()
        for (line in 0 until text.lineCount) {
            val start = text.getLineLeft(line)
            val length = minOf(left, text.getLineRight(line) - start)
            if (length <= 0f) break
            val y = text.getLineTop(line) + (text.getLineBottom(line) - text.getLineTop(line)) * .54f
            drawLine(color, Offset(start, y), Offset(start + length, y), 1.5.dp.toPx())
            left -= length
        }
    }, color = color, onTextLayout = { layout = it })
}

/**
 * A line that crosses the bottom edge while [busy]. It takes no space, always finishes a pass, and stays away
 * from the short requests that every launch and list change make.
 */
internal fun Modifier.loadingLine(busy: Boolean): Modifier = composed {
    val now = rememberUpdatedState(busy)
    val pass = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        snapshotFlow { now.value }.filter { it }.collect {
            delay(800)
            while (now.value) {
                pass.snapTo(0f)
                if (motionOn) pass.animateTo(1f, tween(COMING * 3, easing = FastOutSlowInEasing)) else delay(700)
            }
            pass.snapTo(0f)
        }
    }
    drawWithContent {
        drawContent()
        val p = pass.value
        if (p <= 0f || p >= 1f) return@drawWithContent
        val length = size.width * .3f
        val left = lerp(-length, size.width, p)
        drawRect(notice, Offset(left.coerceAtLeast(0f), size.height - 2.dp.toPx()),
            Size((minOf(left + length, size.width) - left.coerceAtLeast(0f)).coerceAtLeast(0f), 2.dp.toPx()))
    }
}

/**
 * Opening another list restarts the activity on that list's database. By then the old list has faded out, and
 * [shot] keeps the parts that both lists share on screen until the new activity draws them itself.
 */
internal object ListHandoff {
    var shot: Bitmap? = null
    /** The next activity shows a list that was just opened. */
    var arriving = false
    /** What the next activity tells the person first, such as which list they joined. */
    var said = ""

    suspend fun picture(activity: Activity): Bitmap? {
        val window = activity.window
        val decor = window.decorView
        if (decor.width <= 0 || decor.height <= 0) return null
        val copy = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val done = withTimeoutOrNull(1_500) {
            suspendCancellableCoroutine { next ->
                runCatching {
                    PixelCopy.request(window, copy, { if (next.isActive) next.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
                }.onFailure { if (next.isActive) next.resume(false) }
            }
        }
        return copy.takeIf { done == true }
    }
}
