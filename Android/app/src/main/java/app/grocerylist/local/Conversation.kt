package app.grocerylist.local

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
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
