package app.grocerylist.local

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import kotlin.math.roundToInt

/** Written on paper. Both are readable on it: 13:1 and 5:1. */
internal val paperInk = Color(0xFF2B2723)
internal val paperMuted = Color(0xFF6A6055)

/** A sheet with round corners, and the bottom right one folded over. */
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

/** The paper that a shopping list is written on: warm, a little crumpled, folded once. */
@Composable
internal fun Paper(modifier: Modifier = Modifier, corner: Dp = 12.dp, curl: Dp = 18.dp, content: @Composable BoxScope.() -> Unit) {
    val grain = ImageBitmap.imageResource(R.drawable.paper)
    val brush = remember(grain) { ShaderBrush(ImageShader(grain, TileMode.Mirror, TileMode.Mirror)) }
    val sheet = remember(corner, curl) { Sheet(corner, curl) }
    Box(modifier.shadow(8.dp, sheet, clip = false).clip(sheet).drawBehind {
        drawRect(brush)
        crease()
        foldedCorner(curl.toPx())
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
    if (getter.isYou) Text(getter.name, color = paperMuted, fontSize = 12.sp, lineHeight = 20.sp, maxLines = 1)
    else ElementTile(getter.symbol, side = side, color = paperInk, edge = paperMuted, back = Color.Transparent)

internal fun leftToGet(lines: List<PaperLine>): String = lines.count { !it.item.done }.let { if (it == 0) "all in the cart" else "$it to get" }

/** Where someone put the paper, as a part of the free room, so it also fits another screen or a turned phone. */
internal class PaperPlace(private val prefs: SharedPreferences, list: String) {
    private val key = "paper:$list"
    var at by mutableStateOf(prefs.getString(key, null)?.split(",")?.mapNotNull(String::toFloatOrNull)?.takeIf { it.size == 2 }
        ?.let { Offset(it[0].coerceIn(0f, 1f), it[1].coerceIn(0f, 1f)) } ?: Offset(1f, 0f))
    fun keep() = prefs.edit().putString(key, "${at.x},${at.y}").apply()
}

private const val SHOWN = 6

/**
 * The folded paper, on top of the conversation. It can be dragged off a message that it covers. On a small screen or with
 * large text it is only as big as its last line.
 */
@Composable
internal fun FloatingPaper(title: String, lines: List<PaperLine>, place: PaperPlace, onOpen: () -> Unit, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val slip = maxWidth < 330.dp || maxHeight < 330.dp || density.fontScale >= 1.3f
    val room = IntSize(constraints.maxWidth, constraints.maxHeight)
    var size by remember { mutableStateOf(IntSize.Zero) }
    val free = rememberUpdatedState(Offset((room.width - size.width).coerceAtLeast(1).toFloat(), (room.height - size.height).coerceAtLeast(1).toFloat()))
    val left = leftToGet(lines)
    Paper(
        Modifier.offset { IntOffset((place.at.x * free.value.x).roundToInt(), (place.at.y * free.value.y).roundToInt()) }
            .onSizeChanged { size = it }
            .pointerInput(place) {
                detectDragGestures(onDragEnd = place::keep, onDragCancel = place::keep) { change, by ->
                    change.consume()
                    val to = place.at + Offset(by.x / free.value.x, by.y / free.value.y)
                    place.at = Offset(to.x.coerceIn(0f, 1f), to.y.coerceIn(0f, 1f))
                }
            }
            .pointerInput(onOpen) { detectTapGestures { onOpen() } }
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = "shopping list, $left, open"
                liveRegion = LiveRegionMode.Polite
                onClick { onOpen(); true }
            }
            .rotate(if (slip) 0f else 3f).nudged(lines.map { it.item.id })
    ) {
        if (slip) Text(left, Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = 24.dp, top = 14.dp, bottom = 14.dp), color = paperInk, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        else Column(Modifier.width(148.dp).padding(12.dp)) {
            Text(title, Modifier.fillMaxWidth().perforated().padding(bottom = 6.dp), color = paperInk, fontFamily = pixel, fontSize = 9.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Column(Modifier.fillMaxWidth().perforated().padding(vertical = 5.dp)) {
                // What is still to get comes first, so it is never what is left out.
                val order = lines.sortedBy { it.item.done }
                val shown = if (order.size > SHOWN) order.take(SHOWN - 1) else order
                shown.forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(line.item.name, Modifier.weight(1f), color = if (line.item.done) paperMuted else paperInk, fontSize = 12.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textDecoration = if (line.item.done) TextDecoration.LineThrough else null)
                        if (line.getter != null) PaperGetter(line.getter, 18.dp)
                    }
                }
                if (shown.size < order.size) Text("+ ${order.size - shown.size} more", color = paperMuted, fontSize = 12.sp, lineHeight = 20.sp)
            }
            Text(left, Modifier.padding(top = 6.dp, end = 12.dp), color = paperInk, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 18.sp)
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
    // Beside the paper is the conversation, so a tap there goes back to it. Fold up says the same to a screen reader.
    Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = .9f)).pointerInput(onClose) { detectTapGestures { onClose() } }, contentAlignment = Alignment.BottomCenter) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 420.dp).unfolding().pointerInput(Unit) { detectTapGestures {} }, horizontalAlignment = Alignment.CenterHorizontally) {
            Paper(Modifier.weight(1f, fill = false).fillMaxWidth(), corner = 20.dp, curl = 30.dp) {
                Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 22.dp)) {
                    Row(Modifier.fillMaxWidth().padding(end = 8.dp).perforated(), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f).padding(vertical = 8.dp).semantics { heading() }, color = paperInk, fontFamily = pixel, fontSize = 14.sp, lineHeight = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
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

@Composable
private fun OpenLine(line: PaperLine, onCheck: () -> Unit, onEdit: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    val item = line.item
    Row(
        Modifier.weight(1f).heightIn(min = 48.dp).toggleable(item.done, role = Role.Checkbox) { onCheck() }.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (item.done) "[x] " else "[ ] ", Modifier.clearAndSetSemantics {}, color = paperInk)
        Box(Modifier.weight(1f).padding(vertical = 6.dp)) { ItemName(item.name, item.done, if (item.done) paperMuted else paperInk) }
        if (line.getter != null) Box(Modifier.padding(start = 8.dp).clearAndSetSemantics { contentDescription = line.getter.isGetting }) { PaperGetter(line.getter, 28.dp) }
    }
    Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = onEdit).semantics { contentDescription = "change ${item.name}" }, contentAlignment = Alignment.Center) {
        Text("…", Modifier.clearAndSetSemantics {}, color = paperInk, fontSize = 20.sp)
    }
}
