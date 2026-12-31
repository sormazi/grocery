package app.grocerylist.local

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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
internal const val MESSAGE_DELETED = "message deleted"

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

/** Legacy overload kept intact until a1/G-303-wiring connects [app.talk]. */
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

/** Day heading text for a conversation divider. */
internal fun formatDay(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "today"
    today.minusDays(1) -> "yesterday"
    else -> {
        val pattern = if (day.year == today.year) "MMM d" else "MMM d, yyyy"
        day.format(DateTimeFormatter.ofPattern(pattern)).lowercase()
    }
}

/** Time shown under a bubble, or null if the sender's clock is ahead of this phone's. */
internal fun formatBubbleTime(message: ChatMessage, now: Long): String? =
    message.shownTime(now)?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)).lowercase() }

/** Text delivery label on your own messages. Never encoded in color alone. */
internal fun deliveryLabel(message: ChatMessage, seenId: String?): String = when {
    message.seq == null -> "not sent"
    message.id == seenId -> "✓✓ seen"
    else -> "✓ sent"
}

/**
 * Full conversation view backed by [ChatMessage] (RFC 005) joined with optional [linked] product metadata
 * from `app.chat.messages(...)` (taking only `listed` and `bought`, so typed capitals stay via [marked]).
 * Takes plain values and callbacks so it can be tested independently and wired straight to `app.talk`.
 */
@Composable
internal fun Conversation(
    messages: List<ChatMessage>,
    linked: Map<String, Message>,
    me: String?,
    by: (String?) -> Adder?,
    seenId: String?,
    firstUnread: String?,
    unread: Int,
    deleted: ChatMessage?,
    state: LazyListState,
    onOpen: (ChatMessage) -> Unit,
    onReply: (ChatMessage) -> Unit,
    onReact: (ChatMessage, String) -> Unit,
    onCopy: (ChatMessage) -> Unit,
    onEdit: (ChatMessage) -> Unit,
    onDelete: (ChatMessage) -> Unit,
    onUndoDelete: () -> Unit,
    onWord: (String, Word) -> Unit,
    canEdit: (ChatMessage) -> Boolean,
    canDelete: (ChatMessage) -> Boolean,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    place: @Composable (String) -> Int? = { null }
) {
    // Messages arrive oldest first; reverseLayout expects newest first at index 0.
    val dayList = remember(messages, now, zone) { days(messages, now, zone) }
    val byId = remember(messages) { messages.associateBy(ChatMessage::id) }
    val newestFirst = remember(messages, dayList) { messages.indices.toList().asReversed() }
    val today = remember(now, zone) { Instant.ofEpochMilli(now).atZone(zone).toLocalDate() }
    val scope = rememberCoroutineScope()
    val scrolledUp by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 80 } }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state,
            contentPadding = PaddingValues(top = 12.dp, bottom = if (deleted != null) 56.dp else 12.dp),
            reverseLayout = true
        ) {
            itemsIndexed(newestFirst, key = { _, idx -> messages[idx].id }) { pos, idx ->
                val message = messages[idx]
                val day = dayList[idx]
                val olderIdx = newestFirst.getOrNull(pos + 1)
                val olderDay = olderIdx?.let(dayList::get)
                val showDay = day != null && day != olderDay
                val showUnread = firstUnread != null && message.id == firstUnread
                val olderMsg = olderIdx?.let(messages::get)
                val starts = olderMsg == null || olderMsg.by != message.by || showDay || showUnread
                val meta = linked[message.id]
                val listed = meta?.listed.orEmpty()
                val bought = meta?.bought == true
                val mine = message.by != null && message.by == me
                val sender = if (mine) null else message.by?.let(by)
                val quoted = message.re?.let { ref ->
                    val target = byId[ref]
                    if (target == null) null to MESSAGE_DELETED
                    else {
                        val targetMine = target.by != null && target.by == me
                        (if (targetMine) "you" else target.by?.let(by)?.name ?: "member") to target.text
                    }
                }
                Column(Modifier.animateItem(null, gliding(), going()).arrive(place(message.id))) {
                    if (showDay) DayDivider(formatDay(day!!, today))
                    if (showUnread) UnreadDivider(unread)
                    ChatBubble(
                        message = message,
                        display = marked(message.text, listed, bought),
                        sender = sender,
                        mine = mine,
                        me = me,
                        starts = starts,
                        bought = bought,
                        listed = listed,
                        quoted = quoted,
                        timeText = formatBubbleTime(message, now),
                        stateText = if (mine) deliveryLabel(message, seenId) else null,
                        canEdit = canEdit(message),
                        canDelete = canDelete(message),
                        onOpen = { onOpen(message) },
                        onReply = { onReply(message) },
                        onReact = { emoji -> onReact(message, emoji) },
                        onCopy = { onCopy(message) },
                        onEdit = { onEdit(message) },
                        onDelete = { onDelete(message) },
                        onWord = { onWord(message.id, it) }
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = scrolledUp,
            enter = fadeIn(coming()),
            exit = fadeOut(going()),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = if (deleted != null) 60.dp else 8.dp)
        ) {
            val label = if (unread > 0) "↓ $unread" else "↓"
            TextButton(
                onClick = { scope.launch { state.animateScrollToItem(0) } },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .background(Color(0xFF161616), RoundedCornerShape(24.dp))
                    .border(1.dp, if (unread > 0) notice else Color(0xFF8A8A8A), RoundedCornerShape(24.dp))
                    .padding(horizontal = 4.dp)
                    .semantics {
                        contentDescription = if (unread > 0) "jump to newest, $unread unread" else "jump to newest"
                    }
            ) {
                Text(label, color = if (unread > 0) notice else ink, style = MaterialTheme.typography.bodyMedium)
            }
        }

        Appearing(
            deleted,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 4.dp)
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Color(0xFF161616), RoundedCornerShape(8.dp))
                    .border(1.dp, ink.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                    .padding(start = 14.dp, end = 4.dp)
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    MESSAGE_DELETED,
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    color = ink,
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(onClick = onUndoDelete, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("undo", color = notice)
                }
            }
        }
    }
}

@Composable
private fun DayDivider(label: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider(Modifier.weight(1f), color = ink.copy(alpha = 0.14f))
        Text(label, color = muted, style = MaterialTheme.typography.bodySmall)
        HorizontalDivider(Modifier.weight(1f), color = ink.copy(alpha = 0.14f))
    }
}

@Composable
private fun UnreadDivider(unread: Int) {
    val label = when {
        unread <= 1 -> "new message"
        else -> "$unread new messages"
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider(Modifier.weight(1f), color = notice.copy(alpha = 0.65f))
        Text(label, color = notice, style = MaterialTheme.typography.bodySmall)
        HorizontalDivider(Modifier.weight(1f), color = notice.copy(alpha = 0.65f))
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ChatBubble(
    message: ChatMessage,
    display: AnnotatedString,
    sender: Adder?,
    mine: Boolean,
    me: String?,
    starts: Boolean,
    bought: Boolean,
    listed: List<String>,
    quoted: Pair<String?, String>?,
    timeText: String?,
    stateText: String?,
    canEdit: Boolean,
    canDelete: Boolean,
    onOpen: () -> Unit,
    onReply: () -> Unit,
    onReact: (String) -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onWord: (Word) -> Unit
) {
    val round = 16.dp
    val point = 4.dp
    val shape = RoundedCornerShape(round, round, if (mine) point else round, if (mine) round else point)
    val lines = remember { arrayOfNulls<TextLayoutResult>(1) }
    val finger = remember { arrayOfNulls<Offset>(1) }
    val near = with(LocalDensity.current) { 6.dp.toPx() }
    val tall = remember { intArrayOf(0) }
    val dragX = remember { Animatable(0f) }
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    val maxDrag = with(LocalDensity.current) { 76.dp.toPx() }
    val scope = rememberCoroutineScope()

    fun tapped(): Word? {
        val at = finger[0]?.also { finger[0] = null } ?: return null
        val layout = lines[0] ?: return null
        if (layout.layoutInput.text.isEmpty()) return null
        val spot = at - Offset(0f, (tall[0] - layout.size.height) / 2f)
        val letter = layout.getOffsetForPosition(spot).coerceAtMost(layout.layoutInput.text.length - 1)
        return listOf(letter, letter - 1).firstOrNull { it >= 0 && layout.getBoundingBox(it).inflate(near).contains(spot) }?.let { wordAt(layout.layoutInput.text, it) }
    }

    val groupedReactions = remember(message.reactions, me) {
        message.reactions.entries.groupBy({ it.value }, { it.key }).map { (emoji, users) ->
            Triple(emoji, users.size, me != null && me in users)
        }
    }

    val actions = buildList {
        add(CustomAccessibilityAction("reply") { onReply(); true })
        add(CustomAccessibilityAction("copy") { onCopy(); true })
        if (canEdit) add(CustomAccessibilityAction("edit") { onEdit(); true })
        if (canDelete) add(CustomAccessibilityAction("delete") { onDelete(); true })
        if (!bought && listed.isNotEmpty()) {
            listed.forEach { name -> add(CustomAccessibilityAction("take $name off the list") { onWord(Word(name, true)); true }) }
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(top = if (starts) 12.dp else 6.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start
    ) {
        Row(
            Modifier.offset { IntOffset(dragX.value.roundToInt(), 0) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        val next = (dragX.value + delta).coerceIn(0f, maxDrag)
                        scope.launch { dragX.snapTo(next) }
                    },
                    onDragStopped = {
                        val fire = dragX.value >= threshold
                        scope.launch {
                            if (motionOn) dragX.animateTo(0f, gliding()) else dragX.snapTo(0f)
                        }
                        if (fire) onReply()
                    }
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (dragX.value > threshold * 0.35f) {
                Text("↩", color = if (dragX.value >= threshold) notice else muted, style = MaterialTheme.typography.bodyMedium)
            }
            if (!mine) Box(Modifier.width(TILE)) {
                if (starts) sender?.let { ElementTile(it.symbol, Modifier.clearAndSetSemantics {}, side = TILE) }
            }
            Column(
                Modifier.weight(1f, fill = false).widthIn(max = 300.dp).heightIn(min = 48.dp)
                    .background(if (mine) Color(0xFF333333) else Color(0xFF1C1C1C), shape)
                    .combinedClickable(
                        role = Role.Button,
                        onClickLabel = "open",
                        onLongClickLabel = "message menu",
                        onLongClick = { finger[0] = null; onOpen() }
                    ) { tapped()?.let(onWord) ?: onOpen() }
                    .semantics(mergeDescendants = false) {
                        val who = if (mine) "you" else sender?.name ?: "member"
                        val parts = buildList {
                            add("$who: ${message.text}")
                            quoted?.let { (qWho, qText) -> add(if (qWho == null) "replying to $qText" else "replying to $qWho: $qText") }
                            if (message.edited) add("edited")
                            timeText?.let(::add)
                            stateText?.let(::add)
                            if (groupedReactions.isNotEmpty()) {
                                add("reactions: " + groupedReactions.joinToString { (e, c, m) -> "$e $c" + if (m) " you" else "" })
                            }
                        }
                        contentDescription = parts.joinToString(", ")
                        if (bought) stateDescription = "bought"
                        else if (listed.isNotEmpty()) stateDescription = "${listed.joinToString()} on the list"
                        customActions = actions
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center
            ) {
                if (quoted != null) {
                    val (qAuthor, qText) = quoted
                    val missing = qAuthor == null
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp)
                            .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.width(2.dp).height(22.dp).background(if (missing) muted else notice))
                        Column(Modifier.weight(1f)) {
                            if (qAuthor != null) {
                                Text(qAuthor, color = notice, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                qText.replace('\n', ' '),
                                color = muted,
                                fontStyle = if (missing) FontStyle.Italic else FontStyle.Normal,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Text(
                    display,
                    Modifier.onSizeChanged { tall[0] = it.height }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull()?.let {
                                    if (it.changedToDown()) finger[0] = it.position
                                }
                            }
                        }
                        .heightIn(min = 24.dp).wrapContentHeight(),
                    onTextLayout = { lines[0] = it }
                )
            }
        }

        if (groupedReactions.isNotEmpty()) {
            FlowRow(
                Modifier.padding(top = 4.dp, start = if (mine) 0.dp else TILE + 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                groupedReactions.forEach { (emoji, count, isMine) ->
                    Box(
                        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button) { onReact(if (isMine) "" else emoji) }
                            .semantics {
                                selected = isMine
                                contentDescription = "$emoji $count" + if (isMine) ", your reaction, tap to remove" else ", tap to react"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            Modifier.background(Color(0xFF161616), RoundedCornerShape(12.dp))
                                .border(
                                    width = if (isMine) 1.5.dp else 1.dp,
                                    color = if (isMine) notice else Color(0xFF5A5A5A),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(emoji, fontSize = 13.sp)
                            Text(count.toString(), color = if (isMine) notice else muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        val metaParts = listOfNotNull("edited".takeIf { message.edited }, timeText, stateText)
        if (metaParts.isNotEmpty()) {
            Text(
                metaParts.joinToString(" · "),
                Modifier.padding(top = 2.dp, start = if (mine) 0.dp else TILE + 8.dp).clearAndSetSemantics {},
                color = muted,
                style = MaterialTheme.typography.bodySmall
            )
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
