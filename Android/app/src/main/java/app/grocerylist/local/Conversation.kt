package app.grocerylist.local

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

// A shared list that people talk in is shown as a conversation. What there is to buy is written on a piece of paper that
// lies on top of it. Nothing is saved differently: it is another way to show the same lines and items.

/** Shows talk in a shared list as a conversation. Off until Avi has tried it; a test can turn it on. */
internal var conversations = BuildConfig.CONVERSATION

/** One message. [by] is who said it, or null for your own. */
internal class Message(val id: String, val text: AnnotatedString, val by: Adder?, val seen: Boolean, val bought: Boolean = false, val listed: List<String> = emptyList())

/** The messages of [items], newest first. A word that is on the list is marked, and crossed out once it is bought. */
internal fun ChatList.messages(items: List<Item>, by: (String) -> Adder?, seen: String?): List<Message> {
    val names = items.filter { it.id in made }.associate { it.id to it }
    return items.filter { it.id !in made }.map { line ->
        val from = made.filterValues { line.id in it }.keys
        // What was bought has left the list, so its word is found by its product. What was taken off is a word like any other.
        val things = from.mapNotNull { names[it]?.name ?: if (it in this.bought) productOf(it) else null }
        val done = line.done || isBought(line.id, items)
        Message(line.id, marked(line.name, things, done), by(line.id), line.id == seen, done, things)
    }
}

/** [text] with every one of [names] in it marked. Color is never the only sign: there is a line under it and a tick. */
internal fun marked(text: String, names: List<String>, bought: Boolean): AnnotatedString = buildAnnotatedString {
    val found = names.mapNotNull { name -> wordIn(text, name)?.let { it to name } }.distinctBy { it.first }.sortedBy { it.first.first }
    if (found.isEmpty() && bought) return@buildAnnotatedString withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(text) }
    var from = 0
    found.forEach { (word, name) ->
        if (word.first < from) return@forEach
        append(text.substring(from, word.first))
        val start = length
        withStyle(SpanStyle(notice, fontWeight = FontWeight.Bold, textDecoration = if (bought) TextDecoration.LineThrough else TextDecoration.Underline)) {
            append(text.substring(word))
        }
        // "salsa? ✓" reads better than "salsa ✓?".
        from = (word.last + 1..text.length).first { it == text.length || text[it] !in "?!.," }
        append(text.substring(word.last + 1, from))
        withStyle(SpanStyle(notice)) { append("\u00A0✓") }
        // What was bought is not on the list any more, so there is nothing to take off.
        if (!bought) addStringAnnotation(ON_LIST, name, start, length)
    }
    append(text.substring(from))
}

private const val ON_LIST = "on the list"

/** A word of a message that someone tapped. [on] when it is on the list, [known] when it is a product we know. */
internal data class Word(val name: String, val on: Boolean, val known: Boolean = true)

private val word = Regex("[\\p{L}\\p{N}\\p{M}'’%-]+")

/**
 * What a tap at [at] in a message is about, or null when it is no thing to buy: then the message opens, where everything can
 * still be put on the list. So a tap on "how" while reading doesn't put it on everyone's paper.
 */
internal fun wordAt(message: AnnotatedString, at: Int): Word? {
    message.getStringAnnotations(ON_LIST, at, at + 1).firstOrNull()?.let { return Word(it.item, true) }
    val text = message.text
    if (text.isEmpty() || at !in text.indices) return null
    // A product doesn't go past a comma.
    val from = text.lastIndexOfAny(charArrayOf(',', '.', '?', '!', ';', '\n'), at).let { if (it == at) return null else it + 1 }
    val to = text.indexOfAny(charArrayOf(',', '.', '?', '!', ';', '\n'), at).let { if (it < 0) text.length else it }
    val words = word.findAll(text.substring(from, to)).toList()
    val index = words.indexOfFirst { at - from in it.range }
    if (index < 0) return null
    productWith(words.map { it.value.lowercase() }, index)?.let { return Word(it, false) }
    val alone = words[index].value.lowercase()
    return Word(alone, false, known = false).takeIf { alone.length > 2 && alone.none(Char::isDigit) && '\'' !in alone && '’' !in alone && alone !in chatter && !isTalkWord(alone) && !isCommonWord(alone) }
}

/** Where [name] is said in [text] as words of its own, so "ice" is not found in "nice". */
private fun wordIn(text: String, name: String): IntRange? = name.trim().takeIf { it.isNotEmpty() }?.let {
    Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?:e?s)?(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE).find(text)?.range
}

@Composable
internal fun Conversation(messages: List<Message>, state: LazyListState, onOpen: (String) -> Unit, onWord: (String, Word) -> Unit, modifier: Modifier = Modifier, place: @Composable (String) -> Int? = { null }) {
    LazyColumn(modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = 12.dp), reverseLayout = true) {
        itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
            val before = messages.getOrNull(index + 1)
            val starts = before == null || before.by != message.by
            Bubble(message, starts, { onOpen(message.id) }, { onWord(message.id, it) }, Modifier.animateItem(null, gliding(), going()).arrive(place(message.id)))
        }
    }
}

/** A tap on a product puts it on the list or takes it off. Anywhere else, held, or from a screen reader or keyboard, the message opens. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(message: Message, starts: Boolean, onOpen: () -> Unit, onWord: (Word) -> Unit, modifier: Modifier) {
    val by = message.by
    val round = 16.dp
    // Only read by the next tap, so nothing is drawn again for them.
    val lines = remember { arrayOfNulls<TextLayoutResult>(1) }
    val finger = remember { arrayOfNulls<Offset>(1) }
    val inside = with(LocalDensity.current) { Offset(14.dp.toPx(), 0f) }
    val near = with(LocalDensity.current) { 6.dp.toPx() }
    val tall = remember { intArrayOf(0) }
    fun tapped(): Word? {
        val at = finger[0]?.also { finger[0] = null } ?: return null
        val layout = lines[0] ?: return null
        val spot = at - inside - Offset(0f, (tall[0] - layout.size.height) / 2f)
        val letter = layout.getOffsetForPosition(spot).coerceAtMost(layout.layoutInput.text.length - 1)
        // Below or beside the words is the bubble itself. The nearer side of a letter can count as the next one.
        return listOf(letter, letter - 1).firstOrNull { it >= 0 && layout.getBoundingBox(it).inflate(near).contains(spot) }?.let { wordAt(layout.layoutInput.text, it) }
    }
    val point = 4.dp
    val shape = RoundedCornerShape(round, round, if (by == null) point else round, if (by == null) round else point)
    Column(modifier.fillMaxWidth().padding(top = if (starts) 12.dp else 6.dp), horizontalAlignment = if (by == null) Alignment.End else Alignment.Start) {
        // Whoever says several things has one tile, beside the first. The whole name is in the message's window.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (by != null) Box(Modifier.width(TILE)) {
                if (starts) ElementTile(by.symbol, Modifier.padding(top = 10.dp).clearAndSetSemantics {}, side = TILE)
            }
            Text(message.text, Modifier.weight(1f, fill = false).widthIn(max = 300.dp).background(if (by == null) Color(0xFF333333) else Color(0xFF1C1C1C), shape)
                .onSizeChanged { tall[0] = it.height }
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull()?.let { if (it.changedToDown()) finger[0] = it.position } } }
                .combinedClickable(role = Role.Button, onClickLabel = "open", onLongClickLabel = "open", onLongClick = { finger[0] = null; onOpen() }) { tapped()?.let(onWord) ?: onOpen() }
                .semantics {
                    contentDescription = "${by?.name ?: "you"}: ${message.text.text.replace("\u00A0✓", "")}"
                    if (message.bought) stateDescription = "bought"
                    else if (message.listed.isNotEmpty()) stateDescription = "${message.listed.joinToString()} on the list"
                    if (!message.bought && message.listed.isNotEmpty()) customActions = message.listed.map { name -> CustomAccessibilityAction("take $name off the list") { onWord(Word(name, true)); true } }
                }
                .heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 14.dp, vertical = 12.dp), onTextLayout = { lines[0] = it })
        }
        if (message.seen) Box(Modifier.padding(top = 2.dp)) { SeenMark() }
    }
}

private val TILE = 28.dp
