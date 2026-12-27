package app.grocerylist.local

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.coroutines.resume
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** False when the phone's "remove animations" setting is on. Compose then finishes its own animations at once. */
internal val motionOn get() = ValueAnimator.areAnimatorsEnabled()

internal fun <T> glide() = spring<T>(dampingRatio = .82f, stiffness = Spring.StiffnessMediumLow)

/**
 * Opening another list restarts the activity on that list's database. These carry the last frame over the
 * restart, so the new window starts out looking like the old one instead of blank.
 */
internal object ListHandoff {
    var shot: Bitmap? = null
    /** The next activity shows a list that was just opened, so its items should arrive one after another. */
    var arriving = false
}

/* Pixels */

private val pixelColors = listOf(ink, notice, Color(0xFF7A3A28))

/** Blocks thrown out of [area]. [seconds] is their time in the air, so running it backwards gathers them. */
private fun DrawScope.pixels(area: Rect, seed: Int, seconds: Float, alpha: Float) {
    val random = Random(seed)
    val grid = 2.dp.toPx()
    repeat(56) {
        val x = area.left + 12.dp.toPx() + random.nextFloat() * minOf(area.width * .62f, 220.dp.toPx())
        val y = area.top + area.height * (.2f + .6f * random.nextFloat())
        val dx = (random.nextFloat() - .35f) * 150.dp.toPx() * seconds
        val dy = (-60 - random.nextFloat() * 130).dp.toPx() * seconds + 520.dp.toPx() * seconds * seconds
        val side = (3 + random.nextInt(2) * 2).dp.toPx()
        drawRect(
            pixelColors[random.nextInt(pixelColors.size)],
            Offset(((x + dx) / grid).toInt() * grid, ((y + dy) / grid).toInt() * grid), Size(side, side), alpha.coerceIn(0f, 1f)
        )
    }
}

/** How a row first appears: [Gather] when it was just added, [Rise] when its whole list was just opened. */
internal sealed interface Entrance {
    data object Gather : Entrance
    data class Rise(val place: Int) : Entrance
}

internal fun Modifier.entrance(kind: Entrance?): Modifier = if (kind == null) this else composed {
    val progress = remember { Animatable(0f) }
    val seed = remember { Random.nextInt() }
    LaunchedEffect(Unit) {
        if (kind is Entrance.Rise) {
            delay(60L + 26 * kind.place)
            progress.animateTo(1f, glide())
        } else progress.animateTo(1f, tween(340, easing = LinearEasing))
    }
    if (kind is Entrance.Rise) graphicsLayer {
        alpha = progress.value.coerceIn(0f, 1f)
        translationY = (1 - progress.value) * 22.dp.toPx()
    } else graphicsLayer {
        // Leaves room for the pixels, which start outside the row.
        clip = false
    }.drawWithContent {
        val p = progress.value
        if (p > .55f) {
            drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = (p - .55f) / .45f }) }
            drawContent()
            drawIntoCanvas { it.restore() }
        }
        if (p < 1f) pixels(Rect(Offset.Zero, size), seed, (1 - p) * .5f, p)
    }
}

/* Things that are still moving after their row is gone */

internal sealed interface Leaving {
    val from: Rect
    class Burst(override val from: Rect) : Leaving { val seed = Random.nextInt() }
    class Drop(override val from: Rect, val name: String) : Leaving
}

internal class Leftovers {
    val live = mutableStateListOf<Leaving>()
    fun add(thing: Leaving) { if (motionOn) live.add(thing) }
}

/** Fills the screen. [purchased] is where checked items land, if that line is on screen. */
@Composable
internal fun LeftoversLayer(things: Leftovers, purchased: () -> Rect?) {
    things.live.forEach { thing ->
        key(thing) {
            val progress = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                progress.animateTo(1f, if (thing is Leaving.Burst) tween(560, easing = LinearEasing) else tween(400, easing = FastOutSlowInEasing))
                things.live.remove(thing)
            }
            when (thing) {
                is Leaving.Burst -> Canvas(Modifier.fillMaxSize()) {
                    val p = progress.value
                    pixels(thing.from, thing.seed, p * .75f, 1 - p * p)
                }
                is Leaving.Drop -> {
                    val density = LocalDensity.current
                    Text(
                        "[x] ${thing.name}",
                        Modifier.width(with(density) { thing.from.width.toDp() }).graphicsLayer {
                            val p = progress.value
                            val down = (purchased()?.top ?: (thing.from.top + 48.dp.toPx())) - thing.from.top
                            translationX = thing.from.left + 12.dp.toPx()
                            translationY = thing.from.top + 14.dp.toPx() + down * p
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = lerp(1f, .8f, p)
                            scaleY = scaleX
                            alpha = if (p < .45f) 1f else (1 - p) / .55f
                        },
                        color = Color(0xFFCCCCCC), textDecoration = TextDecoration.LineThrough, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** The line through a checked item is drawn across, one text line after another. */
@Composable
internal fun ItemName(name: String, done: Boolean, color: Color) {
    val across by animateFloatAsState(if (done) 1f else 0f, tween(220, easing = FastOutSlowInEasing), label = "strike")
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

/* Screens that open out of the button that was tapped */

internal class RevealShape(private val from: Rect?, private val shown: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val full = Rect(Offset.Zero, size)
        val start = from ?: Rect(Offset(size.width / 2, size.height), 0f)
        val radius = with(density) { lerp(14.dp.toPx(), 0f, shown) }
        return Outline.Rounded(RoundRect(lerp(start, full, shown), CornerRadius(radius)))
    }
    private fun CornerRadius(radius: Float) = androidx.compose.ui.geometry.CornerRadius(radius, radius)
}

/** Moves a screen's title from the button that opened it. */
internal fun Modifier.flyFrom(from: Rect?, shown: () -> Float): Modifier = if (from == null) this else composed {
    var rest by remember { mutableStateOf<Offset?>(null) }
    onPlaced { rest = it.positionInRoot() }.graphicsLayer {
        val end = rest ?: return@graphicsLayer
        val away = 1 - shown()
        transformOrigin = TransformOrigin(0f, 0f)
        translationX = (from.left + 12.dp.toPx() - end.x) * away
        translationY = (from.top + 14.dp.toPx() - end.y) * away
        scaleX = lerp(1f, SMALL, away)
        scaleY = scaleX
    }
}

/** The pixel font at this scale is about as wide as body text. */
private const val SMALL = .55f

/* Loading */

/** A line that crosses the bottom edge while [busy]. It takes no space and always finishes a pass, so it never blinks. */
internal fun Modifier.loadingLine(busy: Boolean): Modifier = composed {
    val now = rememberUpdatedState(busy)
    val pass = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        snapshotFlow { now.value }.filter { it }.collect {
            do {
                pass.snapTo(0f)
                if (motionOn) pass.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) else delay(700)
            } while (now.value)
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

/* The name of a list on its way from the lists sheet to the top of the screen */

/**
 * Lives in a window of its own, above the sheet's. Once the name has landed, the window shows a picture of the
 * finished screen, and closing it fades that picture out while the activity restarts underneath.
 */
internal class NameFlight(private val app: GroceryActivity) {
    private var view: ComposeView? = null
    private val progress = Animatable(0f)
    private var picture by mutableStateOf<ImageBitmap?>(null)
    private var corner by mutableStateOf(Offset.Zero)

    /** Both places are in screen pixels. Returns once the name has arrived. */
    suspend fun fly(name: String, from: Offset, to: Offset, width: Float) {
        end()
        progress.snapTo(0f)
        picture = null
        val flying = ComposeView(app).apply {
            setViewTreeLifecycleOwner(app)
            setViewTreeSavedStateRegistryOwner(app)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setContent { Scene(name, from, to, width) }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            windowAnimations = R.style.Handoff
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        app.windowManager.addView(flying, params)
        view = flying
        progress.animateTo(1f, glide())
    }

    /** Pictures the finished screen. The part that holds the items stays clear, so they can arrive underneath. */
    suspend fun picture(items: Rect?): Bitmap? {
        val window = app.window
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
        if (done != true) return null
        if (view != null) {
            val holed = copy.copy(Bitmap.Config.ARGB_8888, true)
            if (items != null) android.graphics.Canvas(holed).drawRect(
                0f, items.top, holed.width.toFloat(), items.bottom,
                android.graphics.Paint().apply { blendMode = android.graphics.BlendMode.CLEAR }
            )
            picture = holed.asImageBitmap()
            withFrameNanos {}
            withFrameNanos {}
        }
        return copy
    }

    /** Closes at once: a window still open when the activity restarts is dropped without fading. */
    fun end() {
        view?.let { runCatching { app.windowManager.removeViewImmediate(it) } }
        view = null
    }

    @Composable
    private fun Scene(name: String, from: Offset, to: Offset, width: Float) {
        val body = TextStyle(fontFamily = mono, fontSize = 16.sp, color = ink)
        Box(Modifier.fillMaxSize().onPlaced {
            val at = IntArray(2)
            view?.getLocationOnScreen(at)
            corner = Offset(at[0].toFloat(), at[1].toFloat())
        }) {
            val shown = picture
            if (shown != null) {
                Canvas(Modifier.fillMaxSize()) { drawImage(shown, -corner) }
                return@Box
            }
            fun Modifier.moving(scale: (Float) -> Float, fade: (Float) -> Float) = graphicsLayer {
                val p = progress.value
                val at = lerp(from, to, p) - corner
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = at.x
                translationY = at.y
                scaleX = scale(p)
                scaleY = scaleX
                alpha = fade(p).coerceIn(0f, 1f)
            }
            Text(name, Modifier.moving({ lerp(1f, 1 / SMALL, it) }) { 1 - it / .35f }, style = body, maxLines = 1)
            Text(
                name, Modifier.width(with(LocalDensity.current) { width.toDp() }).moving({ lerp(SMALL, 1f, it) }) { it / .35f },
                color = ink, fontFamily = pixel, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}
