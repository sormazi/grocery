package app.grocerylist.local

import android.content.SharedPreferences
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** Written on paper. Both are readable on it: 13:1 and 5:1. */
internal val paperInk = Color(0xFF2B2723)
internal val paperMuted = Color(0xFF6A6055)
internal val stampRed = Color(0xFFB23A17)

/** A sheet with round corners, and the bottom right one folded over (for the open paper). */
private class Sheet(private val corner: Dp, private val curl: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val fold = curl.toPx()
        val whole = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(corner.toPx()))) }
        val gone = Path().apply {
            moveTo(size.width, size.height - fold)
            lineTo(size.width, size.height)
            lineTo(size.width - fold, size.height)
            close()
        }
        Outline.Generic(Path().apply { op(whole, gone, PathOperation.Difference) })
    }
}

/** A sheet with round top corners and a torn serrated bottom edge (teeth 8 dp high, 15 dp wide). */
private class TornSheet(private val corner: Dp, private val toothHeight: Dp = 8.dp, private val toothWidth: Dp = 15.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val r = corner.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
        val th = toothHeight.toPx().coerceAtMost(size.height / 3f)
        val tw = toothWidth.toPx().coerceAtLeast(1f)
        val base = (size.height - th).coerceAtLeast(r)
        val count = (size.width / tw).toInt().coerceAtLeast(1)
        val step = size.width / count
        val path = Path().apply {
            moveTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            lineTo(size.width - r, 0f)
            quadraticTo(size.width, 0f, size.width, r)
            lineTo(size.width, base)
            for (i in count - 1 downTo 0) {
                val xMid = (i + 0.5f) * step
                val xStart = i * step
                lineTo(xMid, size.height)
                lineTo(xStart, base)
            }
            close()
        }
        Outline.Generic(path)
    }
}

/** The paper that a shopping list is written on: warm, a little crumpled, folded once or torn at the bottom. */
@Composable
internal fun Paper(
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    curl: Dp = 18.dp,
    torn: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val grain = ImageBitmap.imageResource(R.drawable.paper)
    val brush = remember(grain) { ShaderBrush(ImageShader(grain, TileMode.Mirror, TileMode.Mirror)) }
    val sheet = remember(corner, curl, torn) { if (torn) TornSheet(corner) else Sheet(corner, curl) }
    Box(modifier.shadow(8.dp, sheet, clip = false).clip(sheet).drawBehind {
        drawRect(brush)
        crease()
        if (!torn) foldedCorner(curl.toPx())
    }, content = content)
}

private fun DrawScope.crease() {
    val shade = Color(0xFF5A4628)
    val y = size.height / 2
    drawRect(Brush.verticalGradient(listOf(shade.copy(alpha = 0f), shade.copy(alpha = .12f)), y - 7.dp.toPx(), y), Offset(0f, y - 7.dp.toPx()), Size(size.width, 7.dp.toPx()))
    drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .7f), Color.White.copy(alpha = 0f)), y, y + 9.dp.toPx()), Offset(0f, y), Size(size.width, 9.dp.toPx()))
}

private fun DrawScope.foldedCorner(fold: Float) {
    val at = Offset(size.width - fold, size.height - fold)
    val round = fold * .4f
    val flap = Path().apply {
        moveTo(at.x + round, at.y)
        lineTo(size.width, at.y)
        lineTo(at.x, size.height)
        lineTo(at.x, at.y + round)
        quadraticTo(at.x, at.y, at.x + round, at.y)
        close()
    }
    drawPath(flap, Brush.linearGradient(listOf(Color(0x59503C14), Color(0x00503C14)), at - Offset(fold * .15f, fold * .15f), at + Offset(fold * .3f, fold * .3f)))
    drawPath(flap, Brush.linearGradient(listOf(Color(0xFFFFFBF1), Color(0xFFD6C9B0)), at, Offset(size.width - fold / 2, size.height - fold / 2)))
}

/** The printed line between the parts of a receipt. */
internal fun Modifier.perforated() = drawBehind {
    drawLine(paperMuted, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
}

/** One line on the paper. [getter] is who is getting it. */
internal class PaperLine(val item: Item, val getter: Adder?)

/** Who is getting it, as printed on the paper. */
@Composable
private fun PaperGetter(getter: Adder, side: Dp) =
    ElementTile(getter.symbol, side = side, color = paperInk, edge = paperMuted, back = Color.Transparent)

internal fun leftToGet(lines: List<PaperLine>): String =
    lines.count { !it.item.done }.let { left -> if (left == 0 && lines.isNotEmpty()) "all ${lines.size}" else if (left == 0) "all 0" else "$left to get" }

/** Number of characters revealed while printing a word (at most 300 ms for the whole word). */
internal fun printedChars(length: Int, progress: Float): Int =
    (length * progress.coerceIn(0f, 1f)).roundToInt().coerceIn(0, length)

/** Text shown for a paper row. Checking an item immediately shows its full word (never half-printed). */
internal fun printedText(name: String, printing: Boolean, done: Boolean, progress: Float): String =
    if (printing && !done) name.take(printedChars(name.length, progress)) else name

/** Polite TalkBack announcement for paper changes: added, checked, or everything checked off. */
internal fun paperAnnouncement(lines: List<PaperLine>, previousIds: Set<String>, previousDoneIds: Set<String>): String? {
    val added = lines.firstOrNull { it.item.id !in previousIds }
    if (added != null) return "${added.item.name} added"
    if (lines.isNotEmpty() && lines.all { it.item.done } && previousDoneIds.size < lines.size) {
        return "everything is checked off"
    }
    val checked = lines.firstOrNull { it.item.done && it.item.id !in previousDoneIds }
    if (checked != null) return "${checked.item.name}, checked"
    return null
}

/** Where someone put the paper, as a part of the free room, so it also fits another screen or a turned phone. */
internal class PaperPlace(private val prefs: SharedPreferences, list: String) {
    private val key = "paper:$list"
    var at by mutableStateOf(prefs.getString(key, null)?.split(",")?.mapNotNull(String::toFloatOrNull)?.takeIf { it.size == 2 }
        ?.let { Offset(it[0].coerceIn(0f, 1f), it[1].coerceIn(0f, 1f)) } ?: Offset(1f, 0f))
    fun keep() = prefs.edit().putString(key, "${at.x},${at.y}").apply()
}

private const val SHOWN = 6

/**
 * Word with a loose hand-drawn scribble line (about one loop per two letters, 1.4 dp paper ink, 300 ms draw / 80 ms erase),
 * a 16 dp coral pencil following the tip while drawing, and a 2 dp horizontal shake. Decorative only for TalkBack.
 */
@Composable
private fun ScribbledText(
    text: String,
    checked: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 12.sp,
    lineHeight: androidx.compose.ui.unit.TextUnit = 20.sp,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    val progress = remember { Animatable(if (checked) 1f else 0f) }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    LaunchedEffect(checked, motionOn) {
        val target = if (checked) 1f else 0f
        if (!motionOn) {
            progress.snapTo(target)
        } else {
            val spec = if (checked) scribbleDrawSpec() else scribbleEraseSpec()
            progress.animateTo(target, spec)
        }
    }
    val p = progress.value
    val shakeDp = if (motionOn && p in 0.01f..0.99f) (sin(p * PI * 4.0) * 2.0).toFloat().dp else 0.dp
    val totalChars = text.length.coerceAtLeast(1)

    Box(modifier.offset(x = shakeDp)) {
        Text(
            text,
            color = color,
            fontSize = fontSize,
            lineHeight = lineHeight,
            maxLines = maxLines,
            overflow = overflow,
            onTextLayout = { textLayout = it }
        )
        if (p > 0.01f) {
            Canvas(Modifier.matchParentSize().clearAndSetSemantics {}) {
                val strokePx = 1.4.dp.toPx()
                val layout = textLayout
                val lineCount = layout?.lineCount?.coerceAtLeast(1) ?: 1
                var tip: Offset? = null
                // Distribute progress evenly across every wrapped line so multi-line names get scribbled through all lines.
                for (line in 0 until lineCount) {
                    val lineStart = line.toFloat() / lineCount
                    val lineEnd = (line + 1f) / lineCount
                    if (p <= lineStart) break
                    val lp = ((p - lineStart) / (lineEnd - lineStart)).coerceIn(0f, 1f)
                    val left = layout?.getLineLeft(line) ?: 0f
                    val right = layout?.getLineRight(line)?.coerceAtLeast(left + 1f) ?: size.width
                    val top = layout?.getLineTop(line) ?: 0f
                    val bottom = layout?.getLineBottom(line) ?: size.height
                    val lineH = (bottom - top).coerceAtLeast(1f)
                    val yMid = (top + bottom) / 2f
                    val amp = (lineH * 0.22f).coerceIn(2.dp.toPx(), 6.dp.toPx())
                    val width = (right - left).coerceAtLeast(1f)
                    val endX = left + width * lp
                    val charsOnLine = if (layout != null) (layout.getLineEnd(line) - layout.getLineStart(line)).coerceAtLeast(1) else totalChars
                    val loops = (charsOnLine / 2).coerceAtLeast(2)
                    val segW = width / loops
                    val path = Path().apply {
                        moveTo(left, yMid)
                        for (i in 0 until loops) {
                            val x0 = left + i * segW
                            if (x0 >= endX) break
                            val x1 = (left + (i + 0.5f) * segW).coerceAtMost(endX)
                            val x2 = (left + (i + 1f) * segW).coerceAtMost(endX)
                            val dir = if (i % 2 == 0) -1f else 1f
                            quadraticTo(x1, yMid + dir * amp, x2, yMid - dir * amp * 0.35f)
                        }
                    }
                    drawPath(path, paperInk, style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    tip = Offset(endX, yMid)
                }
                // 16 dp coral pencil following the active line tip while actively scribbling; lifts off at completion.
                if (motionOn && p in 0.02f..0.98f && tip != null) {
                    val pencilLen = 16.dp.toPx()
                    val tail = Offset(tip.x + pencilLen * 0.65f, tip.y - pencilLen * 0.75f)
                    drawLine(notice, tip, tail, strokeWidth = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(paperInk, radius = 1.2.dp.toPx(), center = tip)
                }
            }
        }
    }
}

/** Rubber stamp "got it all" shown after the last item is scribbled off. Decorative; announced by the paper live region. */
@Composable
private fun GotItAllStamp(scale: Float, modifier: Modifier = Modifier, compact: Boolean = false) {
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                rotationZ = -12f
            }
            .border(2.dp, stampRed, RoundedCornerShape(8.dp))
            .background(Color(0xDDFDF7EB), RoundedCornerShape(8.dp))
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 3.dp)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center
    ) {
        Text("got it all", color = stampRed, fontFamily = titleFont, fontSize = if (compact) 14.sp else 18.sp, maxLines = 1)
    }
}

internal const val SWING_WINDOW_MS = 20_000L
internal const val SWING_COOLDOWN_MS = 600_000L

/**
 * Decides when the small floating paper swings:
 * 4+ messages from 2+ people within 20 s, at most once in 10 minutes, never while a finger is down
 * or the paper is open, and never with animations off. Lives above FloatingPaper (one per list)
 * so the 10-minute cooldown survives opening and closing the paper.
 */
internal class PaperSwingGate {
    private var lastSwingAt = Long.MIN_VALUE / 2
    private val handledIds = HashSet<String>()

    /** Marks messages that arrived while the paper was open (or before reopening) as handled. */
    fun markHandled(messages: List<ChatMessage>) {
        messages.forEach { handledIds.add(it.id) }
    }

    fun shouldSwing(
        messages: List<ChatMessage>,
        now: Long,
        touching: Boolean,
        paperOpen: Boolean,
        animationsOn: Boolean
    ): Boolean {
        val fresh = messages.any { it.id !in handledIds }
        if (!fresh) return false
        if (!animationsOn || touching || paperOpen) {
            markHandled(messages)
            return false
        }
        if (now - lastSwingAt < SWING_COOLDOWN_MS) {
            markHandled(messages)
            return false
        }
        val recent = messages.filter { msg ->
            val t = msg.shownTime(now) ?: return@filter false
            now - t in 0L..SWING_WINDOW_MS
        }
        val senders = recent.mapNotNull { it.by }.toSet()
        markHandled(messages)
        if (recent.size >= 4 && senders.size >= 2) {
            lastSwingAt = now
            return true
        }
        return false
    }
}

/**
 * The small torn paper on top of the conversation. It can be dragged off a message that it covers.
 * On a small screen or with large text it shows only "N to get" with the torn edge (and swing).
 */
@Composable
internal fun FloatingPaper(
    title: String,
    lines: List<PaperLine>,
    place: PaperPlace,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    messages: List<ChatMessage> = emptyList(),
    swingGate: PaperSwingGate = remember { PaperSwingGate() },
    clock: () -> Long = System::currentTimeMillis
) = BoxWithConstraints(modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val view = LocalView.current
    val slip = maxWidth < 330.dp || maxHeight < 330.dp || density.fontScale >= 1.3f
    val room = IntSize(constraints.maxWidth, constraints.maxHeight)
    var size by remember { mutableStateOf(IntSize.Zero) }
    val free = rememberUpdatedState(Offset((room.width - size.width).coerceAtLeast(1).toFloat(), (room.height - size.height).coerceAtLeast(1).toFloat()))
    val left = leftToGet(lines)
    val allDone = lines.isNotEmpty() && lines.all { it.item.done }

    // Track printing of newly added items (several at once print together, <= 300 ms).
    var seenIds by remember { mutableStateOf(lines.mapTo(HashSet()) { it.item.id }) }
    var seenDoneIds by remember { mutableStateOf(lines.filter { it.item.done }.mapTo(HashSet()) { it.item.id }) }
    var printingIds by remember { mutableStateOf(emptySet<String>()) }
    var announce by remember { mutableStateOf<String?>(null) }
    val printProgress = remember { Animatable(1f) }
    val currentIds = lines.map { it.item.id }
    val currentDoneIds = lines.filter { it.item.done }.map { it.item.id }

    LaunchedEffect(currentIds, currentDoneIds) {
        paperAnnouncement(lines, seenIds, seenDoneIds)?.let { announce = it }
        val fresh = lines.filter { it.item.id !in seenIds }.map { it.item.id }.toSet()
        seenIds = currentIds.toHashSet()
        seenDoneIds = currentDoneIds.toHashSet()
        if (fresh.isNotEmpty() && motionOn && !slip) {
            printingIds = fresh.filter { id -> lines.none { it.item.id == id && it.item.done } }.toSet()
            if (printingIds.isNotEmpty()) {
                try {
                    printProgress.snapTo(0f)
                    printProgress.animateTo(1f, printingSpec())
                } finally {
                    // Never leave any word half-printed if the effect is cancelled mid-animation.
                    printingIds = emptySet()
                }
            }
        }
    }
    // Checking an item while printing immediately reveals its full word.
    LaunchedEffect(currentDoneIds) {
        if (printingIds.isNotEmpty()) {
            val doneNow = currentDoneIds.toSet()
            val remaining = printingIds - doneNow
            if (remaining.size != printingIds.size) printingIds = remaining
        }
    }

    // Stamp lands from 1.7 to 1 in 200 ms after last scribble; paper dips 3 dp with one firm haptic.
    val stampScale = remember { Animatable(if (allDone) 1f else 0f) }
    val paperDip = remember { Animatable(0f) }
    var stamped by remember { mutableStateOf(allDone) }
    // Swing from near top-right: -2, 6.5, 1, 4, 3 degrees in 1.7 s (at most once in 10 minutes).
    // Any finger down stops the swing at once and returns it to 3 degrees.
    var fingersDown by remember { mutableStateOf(0) }
    val swingAngle = remember { Animatable(3f) }
    val latestMsgId = messages.lastOrNull()?.id
    // Coming back to the small paper is never a reason to swing.
    LaunchedEffect(swingGate) {
        swingGate.markHandled(messages)
    }
    LaunchedEffect(fingersDown, motionOn) {
        if (fingersDown > 0) {
            if (motionOn && swingAngle.value != 3f) swingAngle.animateTo(3f, paperSwingRestSpec())
            else swingAngle.snapTo(3f)
        }
    }
    LaunchedEffect(latestMsgId, fingersDown, motionOn) {
        if (!motionOn) {
            swingAngle.snapTo(3f)
        } else if (fingersDown > 0) {
            // Messages arriving while a finger is down count as handled, so letting go won't swing.
            swingGate.markHandled(messages)
        } else if (swingGate.shouldSwing(messages, clock(), touching = false, paperOpen = false, animationsOn = motionOn)) {
            swingAngle.animateTo(3f, paperSwingSpec())
        }
    }
    LaunchedEffect(allDone, motionOn, slip) {
        if (!allDone) {
            stamped = false
            stampScale.snapTo(0f)
            paperDip.snapTo(0f)
        } else if (!stamped && !slip) {
            if (motionOn) {
                delay(300)
                stampScale.snapTo(1.7f)
                stamped = true
                val h = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK
                view.performHapticFeedback(h)
                paperDip.snapTo(3f)
                stampScale.animateTo(1f, stampLandSpec())
                paperDip.animateTo(0f, paperDipReturnSpec())
            } else {
                stamped = true
                stampScale.snapTo(1f)
            }
        }
    }

    Box(Modifier.offset { IntOffset((place.at.x * free.value.x).roundToInt(), (place.at.y * free.value.y).roundToInt() + with(density) { paperDip.value.dp.roundToPx() }) }) {
        // Hidden polite live-region node outside the clearAndSetSemantics Paper so TalkBack hears announcements
        // without replacing the button's description.
        if (announce != null) {
            Box(Modifier.size(0.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announce!! })
        }
        val spokenLeft = lines.count { !it.item.done }.let { if (it == 0) "all in the cart" else "$it to get" }
        Paper(
            Modifier
                .onSizeChanged { size = it }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            fingersDown = event.changes.count { it.pressed }
                        }
                    }
                }
                .pointerInput(place) {
                    detectDragGestures(
                        onDragEnd = place::keep,
                        onDragCancel = place::keep
                    ) { change, by ->
                        change.consume()
                        val to = place.at + Offset(by.x / free.value.x, by.y / free.value.y)
                        place.at = Offset(to.x.coerceIn(0f, 1f), to.y.coerceIn(0f, 1f))
                    }
                }
                .pointerInput(onOpen) { detectTapGestures { onOpen() } }
                .clearAndSetSemantics {
                    role = Role.Button
                    contentDescription = "shopping list, $spokenLeft, open"
                    onClick { onOpen(); true }
                }
                .graphicsLayer {
                    rotationZ = if (motionOn) swingAngle.value else 3f
                    transformOrigin = TransformOrigin(0.88f, 0.06f)
                },
            torn = true
        ) {
            if (slip) {
                Text(
                    left,
                    Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = 18.dp, top = 12.dp, bottom = 18.dp),
                    color = paperInk,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else Box {
                Column(Modifier.width(152.dp).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 18.dp).animateContentSize(coming())) {
                    Text(title, Modifier.fillMaxWidth().perforated().padding(bottom = 6.dp), color = paperInk, fontFamily = titleFont, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Column(Modifier.fillMaxWidth().perforated().padding(vertical = 5.dp)) {
                        // What is still to get comes first, so it is never what is left out.
                        val order = lines.sortedBy { it.item.done }
                        val shown = if (order.size > SHOWN) order.take(SHOWN - 1) else order
                        shown.forEach { line ->
                            val displayName = printedText(line.item.name, line.item.id in printingIds, line.item.done, printProgress.value)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                ScribbledText(
                                    text = displayName,
                                    checked = line.item.done,
                                    color = if (line.item.done) paperMuted else paperInk,
                                    modifier = Modifier.weight(1f),
                                    fontSize = 12.sp,
                                    lineHeight = 20.sp
                                )
                                if (line.getter != null) PaperGetter(line.getter, 18.dp)
                            }
                        }
                        if (shown.size < order.size) Text("+ ${order.size - shown.size} more", color = paperMuted, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 20.sp)
                    }
                    Text(left, Modifier.padding(top = 6.dp, end = 12.dp), color = paperInk, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 18.sp)
                }
                if (allDone && stamped && stampScale.value > 0f) {
                    GotItAllStamp(stampScale.value, Modifier.align(Alignment.Center))
                }
            }
        }
    }
}

/** The paper unfolded, for the store. A tap anywhere on a line checks it off. It lies at the bottom, where a thumb reaches. */
@Composable
internal fun OpenPaper(
    title: String, lines: List<PaperLine>, enabled: Boolean, undo: String?,
    onCheck: (Item) -> Unit, onEdit: (Item) -> Unit, onUndo: () -> Unit, onDone: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
    voice: PaperVoice
) {
    BackHandler(onBack = onClose)
    val view = LocalView.current
    val allDone = lines.isNotEmpty() && lines.all { it.item.done }
    val stampScale = remember { Animatable(if (allDone) 1f else 0f) }
    val paperDip = remember { Animatable(0f) }
    var stamped by remember { mutableStateOf(allDone) }
    LaunchedEffect(allDone, motionOn) {
        if (!allDone) {
            stamped = false
            stampScale.snapTo(0f)
            paperDip.snapTo(0f)
        } else if (!stamped) {
            if (motionOn) {
                delay(300)
                stampScale.snapTo(1.7f)
                stamped = true
                val h = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK
                view.performHapticFeedback(h)
                paperDip.snapTo(3f)
                stampScale.animateTo(1f, stampLandSpec())
                paperDip.animateTo(0f, paperDipReturnSpec())
            } else {
                stamped = true
                stampScale.snapTo(1f)
            }
        }
    }
    val largeText = LocalDensity.current.fontScale >= 1.5f
    // Beside the paper is the conversation, so a tap there goes back to it. Fold up says the same to a screen reader.
    Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = .9f)).pointerInput(onClose) { detectTapGestures { onClose() } }, contentAlignment = Alignment.BottomCenter) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 420.dp).unfolding().pointerInput(Unit) { detectTapGestures {} }, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f, fill = false)) {
                Paper(Modifier.fillMaxWidth().offset(y = paperDip.value.dp), corner = 20.dp, curl = 30.dp) {
                    Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 22.dp)) {
                        Row(Modifier.fillMaxWidth().padding(end = 8.dp).perforated(), verticalAlignment = Alignment.CenterVertically) {
                            Text(title, Modifier.weight(1f).padding(vertical = 8.dp).semantics { heading() }, color = paperInk, fontFamily = titleFont, fontSize = 20.sp, lineHeight = 24.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextButton(onClose) { Text("fold up", color = paperInk, textDecoration = TextDecoration.Underline) }
                        }
                        val scroll = rememberScrollState()
                        val asks = voice.review.isNotEmpty()
                        LaunchedEffect(asks) { if (asks) scroll.animateScrollTo(0, gliding()) }
                        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                            if (asks) PaperChoices(voice)
                            lines.forEach { line -> OpenLine(line, { onCheck(line.item) }, { onEdit(line.item) }) }
                        }
                        Mic(voice)
                        // On small screens with 2x text, place the stamp below the list so it never covers an item name.
                        if (largeText && allDone && stamped && stampScale.value > 0f) {
                            GotItAllStamp(stampScale.value, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp), compact = true)
                        }
                    }
                }
                if (!largeText && allDone && stamped && stampScale.value > 0f) {
                    GotItAllStamp(stampScale.value, Modifier.align(Alignment.Center))
                }
            }
            Appearing(undo) { TextButton(onUndo, enabled = enabled) { Text(it) } }
            Appearing(Unit.takeIf { lines.any { it.item.done } }) {
                NoticeButton("done shopping", enabled, Modifier.padding(top = 8.dp).fillMaxWidth(), onDone)
            }
        }
    }
}

// Icons on a grid of 24, like the others in a conversation.
private const val MIC = "M12 3.5a3 3 0 0 1 3 3V11a3 3 0 0 1-6 0V6.5a3 3 0 0 1 3-3zM5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V20.5"
private const val STOP = "M7 7h10v10h-10z"
private const val DOTS = "M6.5 12h.01M12 12h.01M17.5 12h.01"
private val paperLight = Color(0xFFFFFBF1)

/** Speaking to the paper. [note] is what happens with the audio, or how it went. [review] is what the service wasn't sure of. */
internal class PaperVoice(val note: String, val recording: Boolean, val sending: Boolean, val review: List<String>, val onMic: () -> Unit, val onReview: (String, Boolean) -> Unit)

/** At the left, since the corner of the paper is folded over at the right. */
@Composable
private fun Mic(voice: PaperVoice) = Row(Modifier.fillMaxWidth().padding(top = 4.dp, end = 24.dp).offset(x = (-4).dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = !voice.sending, role = Role.Button, onClick = voice.onMic).semantics {
        contentDescription = if (voice.sending) "Adding what you said" else if (voice.recording) "Stop recording" else "Dictate items"
    }, contentAlignment = Alignment.Center) {
        val icon = if (voice.sending) DOTS else if (voice.recording) STOP else MIC
        val shape = remember(icon) { PathParser().parsePathString(icon).toPath() }
        Canvas(Modifier.size(40.dp)) {
            drawCircle(if (voice.sending) paperMuted else paperInk)
            inset(10.dp.toPx()) { scale(size.width / 24, Offset.Zero) { drawPath(shape, paperLight, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
        }
    }
    Box(Modifier.weight(1f).padding(start = 12.dp)) {
        Appearing(voice.note.takeIf { it.isNotEmpty() }) {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = paperInk, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PaperChoices(voice: PaperVoice) = Column(Modifier.fillMaxWidth().perforated().padding(vertical = 8.dp)) {
    Text("did you mean", color = paperInk)
    voice.review.forEach { name ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), color = paperInk)
            for ((word, says, yes) in listOf(Triple("add", "Add $name", true), Triple("dismiss", "Dismiss $name", false)))
                TextButton({ voice.onReview(name, yes) }, Modifier.semantics { contentDescription = says }) { Text(word, color = paperInk, textDecoration = TextDecoration.Underline) }
        }
    }
}

/** The checkbox in the paper's own ink. */
@Composable
internal fun PaperBox(done: Boolean) =
    DrawnBox(done, Modifier.padding(end = 10.dp), line = paperInk, fill = paperInk, tick = Color.White)

@Composable
private fun OpenLine(line: PaperLine, onCheck: () -> Unit, onEdit: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    val item = line.item
    Row(
        Modifier.weight(1f).heightIn(min = 48.dp).toggleable(item.done, role = Role.Checkbox) { onCheck() }.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        PaperBox(item.done)
        Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
            ScribbledText(
                text = item.name,
                checked = item.done,
                color = if (item.done) paperMuted else paperInk,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                maxLines = 2
            )
        }
        if (line.getter != null) Box(Modifier.padding(start = 8.dp).clearAndSetSemantics { contentDescription = line.getter.isGetting }) { PaperGetter(line.getter, 28.dp) }
    }
    Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = onEdit).semantics { contentDescription = "change ${item.name}" }, contentAlignment = Alignment.Center) {
        Text("…", Modifier.clearAndSetSemantics {}, color = paperInk, fontSize = 20.sp)
    }
}
