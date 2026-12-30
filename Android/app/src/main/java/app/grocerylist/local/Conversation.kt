package app.grocerylist.local

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// A shared list that people talk in is shown as a conversation. What there is to buy is written on a piece of paper that
// lies on top of it. Nothing is saved differently: it is another way to show the same lines and items.

/** Shows talk in a shared list as a conversation. Off until Avi has tried it; a test can turn it on. */
internal var conversations = BuildConfig.CONVERSATION

/** One message. [by] is who said it, or null for your own. */
internal class Message(val id: String, val text: AnnotatedString, val by: Adder?, val seen: Boolean, val bought: Boolean = false, val listed: List<String> = emptyList())

/** One line on the paper. [getter] is who is getting it. */
internal class PaperLine(val item: Item, val getter: Adder?)

/** The messages of [items], newest first. A word that is on the list is marked, and crossed out once it is bought. */
internal fun ChatList.messages(items: List<Item>, by: (String) -> Adder?, seen: String?): List<Message> {
    val names = items.filter { it.id in made }.associate { it.id to it }
    return items.filter { it.id !in made }.map { line ->
        val from = made.filterValues { line.id in it }.keys
        // What was bought has left the list, so its word is found by its product.
        val things = from.mapNotNull { names[it]?.name ?: productOf(it) }
        val done = line.done || isBought(line.id, items)
        Message(line.id, marked(line.name, things, done), by(line.id), line.id == seen, done, things)
    }
}

/** [text] with every one of [names] in it marked. Color is never the only sign: there is a line under it and a tick. */
internal fun marked(text: String, names: List<String>, bought: Boolean): AnnotatedString = buildAnnotatedString {
    val found = names.mapNotNull { name -> wordIn(text, name) }.distinct().sortedBy { it.first }
    if (found.isEmpty() && bought) return@buildAnnotatedString withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(text) }
    var from = 0
    found.forEach { word ->
        if (word.first < from) return@forEach
        append(text.substring(from, word.first))
        withStyle(SpanStyle(notice, fontWeight = FontWeight.Bold, textDecoration = if (bought) TextDecoration.LineThrough else TextDecoration.Underline)) {
            append(text.substring(word))
        }
        // "salsa? ✓" reads better than "salsa ✓?".
        from = (word.last + 1..text.length).first { it == text.length || text[it] !in "?!.," }
        append(text.substring(word.last + 1, from))
        withStyle(SpanStyle(notice)) { append("\u00A0✓") }
    }
    append(text.substring(from))
}

/** Where [name] is said in [text] as words of its own, so "ice" is not found in "nice". */
private fun wordIn(text: String, name: String): IntRange? = name.trim().takeIf { it.isNotEmpty() }?.let {
    Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?:e?s)?(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE).find(text)?.range
}

@Composable
internal fun Conversation(messages: List<Message>, state: LazyListState, onOpen: (String) -> Unit, modifier: Modifier = Modifier, place: @Composable (String) -> Int? = { null }) {
    LazyColumn(modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = 12.dp), reverseLayout = true) {
        itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
            val before = messages.getOrNull(index + 1)
            val starts = before == null || before.by != message.by
            Bubble(message, starts, { onOpen(message.id) }, Modifier.animateItem(null, gliding(), going()).arrive(place(message.id)))
        }
    }
}

@Composable
private fun Bubble(message: Message, starts: Boolean, onOpen: () -> Unit, modifier: Modifier) {
    val by = message.by
    val round = 16.dp
    val point = 4.dp
    val shape = RoundedCornerShape(round, round, if (by == null) point else round, if (by == null) round else point)
    Column(modifier.fillMaxWidth().padding(top = if (starts) 12.dp else 6.dp), horizontalAlignment = if (by == null) Alignment.End else Alignment.Start) {
        // Whoever says several things has one tile, beside the first. The whole name is in the message's window.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (by != null) Box(Modifier.width(TILE)) {
                if (starts) ElementTile(by.symbol, Modifier.padding(top = 10.dp).clearAndSetSemantics {}, side = TILE)
            }
            Text(message.text, Modifier.weight(1f, fill = false).widthIn(max = 300.dp).background(if (by == null) Color(0xFF333333) else Color(0xFF1C1C1C), shape)
                .clickable(role = Role.Button, onClickLabel = "open", onClick = onOpen)
                .semantics {
                    contentDescription = "${by?.name ?: "you"}: ${message.text.text.replace("\u00A0✓", "")}"
                    if (message.bought) stateDescription = "bought"
                    else if (message.listed.isNotEmpty()) stateDescription = "${message.listed.joinToString()} on the list"
                }
                .heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 14.dp, vertical = 12.dp))
        }
        if (message.seen) Box(Modifier.padding(top = 2.dp)) { SeenMark() }
    }
}

private val TILE = 28.dp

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
    onCheck: (Item) -> Unit, onEdit: (Item) -> Unit, onUndo: () -> Unit, onDone: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier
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
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        lines.forEach { line -> OpenLine(line, { onCheck(line.item) }, { onEdit(line.item) }) }
                    }
                }
            }
            Appearing(undo) { TextButton(onUndo, enabled = enabled) { Text(it) } }
            Appearing(Unit.takeIf { lines.any { it.item.done } }) {
                NoticeButton("done shopping", enabled, Modifier.padding(top = 8.dp).fillMaxWidth(), onDone)
            }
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
