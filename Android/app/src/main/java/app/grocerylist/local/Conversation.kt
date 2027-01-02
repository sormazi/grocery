package app.grocerylist.local

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.text.BreakIterator
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// A shared list that people talk in is shown as a conversation. What there is to buy is written on a piece of paper that
// lies on top of it. Nothing is saved differently: it is another way to show the same lines and items.

/** Shows talk in a shared list as a conversation. Off until Avi has tried it; a test can turn it on. */
internal var conversations = BuildConfig.CONVERSATION

private const val PAPER_INLINE = "paper_icon"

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

/** [text] with every one of [names] in it marked. Color is never the only sign: there is a line under it and a paper icon. */
internal fun marked(text: String, names: List<String>, bought: Boolean): AnnotatedString = buildAnnotatedString {
    val found = names.mapNotNull { name -> wordIn(text, name)?.let { it to name } }.distinctBy { it.first }.sortedBy { it.first.first }
    if (found.isEmpty() && bought) return@buildAnnotatedString withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(text) }
    var from = 0
    found.forEach { (word, name) ->
        if (word.first < from) return@forEach
        append(text.substring(from, word.first))
        val start = length
        withStyle(SpanStyle(notice, fontWeight = FontWeight.SemiBold, textDecoration = if (bought) TextDecoration.LineThrough else TextDecoration.Underline)) {
            append(text.substring(word))
        }
        // "salsa? <paper>" reads better than "salsa <paper>?".
        from = (word.last + 1..text.length).first { it == text.length || text[it] !in "?!.," }
        append(text.substring(word.last + 1, from))
        if (!bought) {
            append("\u00A0")
            appendInlineContent(PAPER_INLINE, "✓")
        }
        if (!bought) addStringAnnotation(ON_LIST, name, start, length)
    }
    append(text.substring(from))
}

private const val ON_LIST = "on_list"
internal const val MESSAGE_DELETED = "message deleted"

/** A word of a message that someone tapped. [on] when it is on the list, [known] when it is a product we know. */
internal data class Word(val name: String, val on: Boolean, val known: Boolean = true)

private val word = Regex("[\\p{L}\\p{N}\\p{M}'’%-]+")

/**
 * What a tap at [at] in a message is about, or null when it is no thing to buy: then the message opens, where everything can
 * still be put on the list.
 */
internal fun wordAt(message: AnnotatedString, at: Int): Word? {
    message.getStringAnnotations(ON_LIST, at, at + 1).firstOrNull()?.let { return Word(it.item, true) }
    val text = message.text
    if (text.isEmpty() || at !in text.indices) return null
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

/** True when [text] is 1 to 3 emoji clusters and nothing else. Rendered large with no bubble. */
internal fun isOnlyEmoji(text: String): Boolean {
    val clean = text.trim()
    if (clean.isEmpty()) return false
    val iter = BreakIterator.getCharacterInstance().apply { setText(clean) }
    var count = 0
    var start = iter.first()
    var end = iter.next()
    while (end != BreakIterator.DONE) {
        val cluster = clean.substring(start, end)
        if (cluster.isBlank()) return false
        val hasEmoji = cluster.codePoints().anyMatch { cp ->
            cp in 0x1F300..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2300..0x23FF || cp in 0x1F000..0x1F2FF
        }
        if (!hasEmoji) return false
        count++
        if (count > 3) return false
        start = end
        end = iter.next()
    }
    return count in 1..3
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

/** Time shown in a bubble, or null if the sender's clock is ahead of this phone's. */
internal fun formatBubbleTime(message: ChatMessage, now: Long): String? =
    message.shownTime(now)?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)).lowercase() }

/** True when a message should display its time / delivery-state indicator. */
internal fun shouldShowMeta(
    message: ChatMessage,
    newer: ChatMessage?,
    sameDay: Boolean,
    newerStartsUnread: Boolean,
    mine: Boolean,
    myState: String?,
    newerState: String?,
    now: Long
): Boolean {
    if (message.edited || newer == null || newer.by != message.by || !sameDay || newerStartsUnread) return true
    val ta = message.shownTime(now)
    val tb = newer.shownTime(now)
    if (ta == null || tb == null || ta / 60_000L != tb / 60_000L) return true
    return mine && myState != newerState
}

/** TalkBack delivery label on your own messages. Visually drawn as icons (sent/seen/waiting). */
internal fun deliveryLabel(message: ChatMessage, seenSeq: Long?): String = when {
    message.seq == null -> "waiting to send"
    seenSeq != null && message.seq <= seenSeq -> "seen"
    else -> "sent"
}

/** Delivery icon for own messages: scales with text size (sp). */
@Composable
private fun DeliveryIcon(state: String) {
    when (state) {
        "waiting to send" -> WaitingIcon(size = 12.sp)
        "seen" -> TickSeenIcon(height = 12.sp)
        else -> TickSentIcon(size = 12.sp)
    }
}

/**
 * Shared undo bar for every conversation undo (deleted message OR "undo add").
 * 48 dp high, radius 24, #1C1C1C, 12 dp above the message box.
 */
@Composable
internal fun ConversationUndoBar(
    message: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp)
            .heightIn(min = 48.dp)
            .background(Color(0xFF1C1C1C), RoundedCornerShape(24.dp))
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            message,
            Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = ink,
            fontFamily = bodyFont,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 3
        )
        Row(
            Modifier.heightIn(min = 48.dp)
                .clip(RoundedCornerShape(24.dp))
                .clickable(role = Role.Button, onClick = onUndo)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            UndoIcon(size = 18.dp, color = notice)
            Text("undo", color = notice, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * Full conversation view backed by [ChatMessage] (RFC 005) joined with optional [linked] product metadata
 * from `app.chat.messages(...)` (taking only `listed` and `bought`, so typed capitals stay via [marked]).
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
    onOpen: (ChatMessage, Rect?) -> Unit,
    onReply: (ChatMessage) -> Unit,
    onReact: (ChatMessage, String) -> Unit,
    onCopy: (ChatMessage) -> Unit,
    onEdit: (ChatMessage) -> Unit,
    onDelete: (ChatMessage) -> Unit,
    onUndoDelete: () -> Unit,
    onWord: (String, Word, Rect?) -> Unit,
    canEdit: (ChatMessage) -> Boolean,
    canDelete: (ChatMessage) -> Boolean,
    modifier: Modifier = Modifier,
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    showInlineUndo: Boolean = true,
    planPiece: (@Composable (ChatMessage) -> Unit)? = null,
    planWords: (ChatMessage) -> String? = { null },
    place: @Composable (String) -> Int? = { null }
) {
    // Re-read the clock whenever messages change OR the screen resumes (so "today" updates after a night in the background).
    var resumeCount by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeCount++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val currentNow = remember(messages, resumeCount) { clock() }
    val dayList = remember(messages, currentNow, zone) { days(messages, currentNow, zone) }
    val byId = remember(messages) { messages.associateBy(ChatMessage::id) }
    val seenSeq = remember(byId, seenId) { seenId?.let { byId[it]?.seq } }
    val newestFirst = remember(messages, dayList) { messages.indices.toList().asReversed() }
    val posById = remember(newestFirst, messages) {
        HashMap<String, Int>(newestFirst.size).also { map ->
            newestFirst.forEachIndexed { pos, idx -> map[messages[idx].id] = pos }
        }
    }
    val today = remember(currentNow, zone) { Instant.ofEpochMilli(currentNow).atZone(zone).toLocalDate() }
    val scope = rememberCoroutineScope()
    val scrolledUp by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 80 } }

    var highlightedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(highlightedId) {
        val target = highlightedId ?: return@LaunchedEffect
        delay(1_200)
        if (highlightedId == target) highlightedId = null
    }

    val knownIds = remember { messages.mapTo(HashSet(), ChatMessage::id) }
    var liveUnread by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(messages, scrolledUp, me) {
        val fresh = messages.filter { knownIds.add(it.id) && it.by != me }.map(ChatMessage::id)
        if (scrolledUp && fresh.isNotEmpty()) liveUnread = liveUnread + fresh
        else if (!scrolledUp && liveUnread.isNotEmpty()) liveUnread = emptySet()
    }
    val visibleKeys by remember(state) {
        derivedStateOf { state.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key.toString() } }
    }
    LaunchedEffect(visibleKeys, scrolledUp) {
        if (!scrolledUp) {
            if (liveUnread.isNotEmpty()) liveUnread = emptySet()
        } else if (liveUnread.isNotEmpty()) {
            val remaining = liveUnread - visibleKeys
            if (remaining.size != liveUnread.size) liveUnread = remaining
        }
    }
    val initialUnreadBelow by remember(firstUnread, posById, state, messages) {
        derivedStateOf {
            if (firstUnread == null) 0
            else {
                val firstPos = posById[firstUnread] ?: return@derivedStateOf 0
                val newestVisible = state.firstVisibleItemIndex
                (0 until newestVisible).count { pos ->
                    pos <= firstPos && messages[newestFirst[pos]].by != me
                }
            }
        }
    }
    val jumpUnread = if (!scrolledUp) 0 else maxOf(initialUnreadBelow, liveUnread.size)

    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state,
                contentPadding = PaddingValues(top = 12.dp, bottom = 12.dp),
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

                    val newerIdx = newestFirst.getOrNull(pos - 1)
                    val newerDay = newerIdx?.let(dayList::get)
                    val newerMsg = newerIdx?.let(messages::get)
                    val newerUnread = newerMsg != null && firstUnread != null && newerMsg.id == firstUnread
                    val isLastInRun = newerMsg == null || newerMsg.by != message.by || newerDay != day || newerUnread
                    val mine = message.by != null && message.by == me
                    val myState = if (mine) deliveryLabel(message, seenSeq) else null
                    val newerState = if (mine && newerMsg != null && newerMsg.by == me) deliveryLabel(newerMsg, seenSeq) else null
                    val showMeta = shouldShowMeta(
                        message = message,
                        newer = newerMsg,
                        sameDay = newerDay == day,
                        newerStartsUnread = newerUnread,
                        mine = mine,
                        myState = myState,
                        newerState = newerState,
                        now = currentNow
                    )

                    val meta = linked[message.id]
                    val listed = meta?.listed.orEmpty()
                    val bought = meta?.bought == true
                    val sender = if (mine) null else message.by?.let(by)
                    val quoteId = message.re?.takeIf { it in byId }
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
                            isLastInRun = isLastInRun,
                            bought = bought,
                            listed = listed,
                            quoted = quoted,
                            highlighted = highlightedId == message.id,
                            showMeta = showMeta,
                            timeText = formatBubbleTime(message, currentNow),
                            stateText = myState,
                            canEdit = canEdit(message),
                            canDelete = canDelete(message),
                            onOpen = { bounds -> onOpen(message, bounds) },
                            onReply = { onReply(message) },
                            onQuoteClick = quoteId?.let { ref ->
                                {
                                    posById[ref]?.let { targetPos ->
                                        scope.launch {
                                            state.animateScrollToItem(targetPos)
                                            highlightedId = ref
                                        }
                                    }
                                }
                            },
                            onReact = { emoji -> onReact(message, emoji) },
                            onCopy = { onCopy(message) },
                            onEdit = { onEdit(message) },
                            onDelete = { onDelete(message) },
                            onWord = { word, bounds -> onWord(message.id, word, bounds) },
                            planPiece = if (planPiece != null && planWords(message) != null) { { planPiece(message) } } else null,
                            planWords = planWords(message)
                        )
                    }
                }
            }

            // Jump button: 44 circle #2A2A2A, down icon 22, 48 target, coral count badge 20 at top right.
            androidx.compose.animation.AnimatedVisibility(
                visible = scrolledUp,
                enter = fadeIn(coming()),
                exit = fadeOut(going()),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 8.dp)
            ) {
                Box(
                    Modifier.size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { scope.launch { state.animateScrollToItem(0) } }
                        .semantics {
                            contentDescription = if (jumpUnread > 0) "jump to newest, $jumpUnread unread" else "jump to newest"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(44.dp).background(surfaceRaised, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        DownIcon(size = 22.dp, color = iconBright)
                    }
                    if (jumpUnread > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd)
                                .sizeIn(minWidth = 20.dp, minHeight = 20.dp)
                                .background(notice, CircleShape)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                jumpUnread.toString(),
                                color = Color.Black,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        if (showInlineUndo) {
            Appearing(deleted) {
                ConversationUndoBar(MESSAGE_DELETED, onUndoDelete)
            }
        }
    }
}

@Composable
private fun DayDivider(label: String) {
    Box(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp).semantics { heading() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = iconMuted, fontSize = 12.sp, fontFamily = bodyFont)
    }
}

@Composable
private fun UnreadDivider(unread: Int) {
    val label = when {
        unread <= 1 -> "new message"
        else -> "$unread new messages"
    }
    Box(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp).semantics { heading() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = notice, fontSize = 12.sp, fontFamily = bodyFont)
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
    isLastInRun: Boolean,
    bought: Boolean,
    listed: List<String>,
    quoted: Pair<String?, String>?,
    highlighted: Boolean,
    showMeta: Boolean,
    timeText: String?,
    stateText: String?,
    canEdit: Boolean,
    canDelete: Boolean,
    onOpen: (Rect?) -> Unit,
    onReply: () -> Unit,
    onQuoteClick: (() -> Unit)?,
    onReact: (String) -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onWord: (Word, Rect?) -> Unit,
    planPiece: (@Composable () -> Unit)? = null,
    planWords: String? = null
) {
    val round = 18.dp
    val point = if (isLastInRun) 4.dp else 18.dp
    val shape = RoundedCornerShape(round, round, if (mine) point else round, if (mine) round else point)
    val lines = remember { arrayOfNulls<TextLayoutResult>(1) }
    val finger = remember { arrayOfNulls<Offset>(1) }
    val near = with(LocalDensity.current) { 6.dp.toPx() }
    val tall = remember { intArrayOf(0) }
    val dragX = remember { Animatable(0f) }
    val threshold = with(LocalDensity.current) { 44.dp.toPx() }
    val maxDrag = with(LocalDensity.current) { 64.dp.toPx() }
    val firedHaptic = remember { booleanArrayOf(false) }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val highlightAlpha by animateFloatAsState(if (highlighted) 1f else 0f, if (highlighted) coming() else going(), label = "quoteHighlight")
    val bubbleBounds = remember { arrayOfNulls<Rect>(1) }

    val density = LocalDensity.current
    val paperSizeSp = 14.sp
    val inlineContent = remember(paperSizeSp) {
        mapOf(
            PAPER_INLINE to InlineTextContent(
                Placeholder(paperSizeSp, paperSizeSp, PlaceholderVerticalAlign.Center)
            ) {
                PaperListIcon(size = with(density) { paperSizeSp.toDp() }, color = notice)
            }
        )
    }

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
    val emojiOnly = remember(message.text, quoted, listed, bought) {
        quoted == null && listed.isEmpty() && !bought && isOnlyEmoji(message.text)
    }

    val actions = buildList {
        add(CustomAccessibilityAction("reply") { onReply(); true })
        add(CustomAccessibilityAction("copy") { onCopy(); true })
        if (canEdit) add(CustomAccessibilityAction("edit") { onEdit(); true })
        if (canDelete) add(CustomAccessibilityAction("delete") { onDelete(); true })
        if (!bought && listed.isNotEmpty()) {
            listed.forEach { name -> add(CustomAccessibilityAction("take $name off the list") { onWord(Word(name, true), bubbleBounds[0]); true }) }
        }
    }

    val pillHeight = with(density) { 26.sp.toDp().coerceAtLeast(26.dp) }
    val touchPad = ((48.dp - pillHeight) / 2f).coerceAtLeast(0.dp)

    // Whole row (bubble + reactions + time) takes the swipe right.
    Box(
        Modifier.fillMaxWidth()
            .padding(
                top = if (starts) 12.dp else 3.dp,
                bottom = if (groupedReactions.isNotEmpty()) 20.dp + touchPad else 0.dp
            )
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    val cur = dragX.value
                    val step = if (cur >= threshold && delta > 0f) delta * 0.35f else delta
                    val next = (cur + step).coerceIn(0f, maxDrag)
                    if (next >= threshold && !firedHaptic[0]) {
                        firedHaptic[0] = true
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } else if (next < threshold) {
                        firedHaptic[0] = false
                    }
                    scope.launch { dragX.snapTo(next) }
                },
                onDragStopped = {
                    val fire = dragX.value >= threshold
                    firedHaptic[0] = false
                    scope.launch {
                        if (motionOn) dragX.animateTo(0f, gliding()) else dragX.snapTo(0f)
                    }
                    if (fire) onReply()
                }
            )
    ) {
        // Swipe-to-reply 32 circle indicator behind the row; scales 0.6..1 and turns #E8E4EA at threshold.
        val pastThreshold = dragX.value >= threshold
        Box(
            Modifier.align(Alignment.CenterStart)
                .padding(start = 6.dp)
                .size(32.dp)
                .graphicsLayer {
                    val progress = (dragX.value / threshold).coerceIn(0f, 1f)
                    alpha = progress
                    val scale = 0.6f + 0.4f * progress
                    scaleX = scale
                    scaleY = scale
                }
                .background(if (pastThreshold) iconBright else surfaceRaised, CircleShape)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center
        ) {
            ReplyIcon(size = 18.dp, color = if (pastThreshold) Color.Black else iconBright)
        }

        Row(
            Modifier.fillMaxWidth().offset { IntOffset(dragX.value.roundToInt(), 0) },
            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Top
        ) {
            if (!mine) {
                Box(Modifier.width(TILE)) {
                    if (starts) sender?.let { ElementTile(it.symbol, Modifier.clearAndSetSemantics {}, side = TILE) }
                }
                Spacer(Modifier.width(8.dp))
            }

            Box(Modifier.weight(1f, fill = false)) {
                val bubbleSemanticDesc = buildList {
                    val who = if (mine) "you" else sender?.name ?: "member"
                    add("$who: ${message.text}")
                    quoted?.let { (qWho, qText) -> add(if (qWho == null) "replying to $qText" else "replying to $qWho: $qText") }
                    planWords?.let(::add)
                    if (message.edited) add("edited")
                    timeText?.let(::add)
                    stateText?.let(::add)
                    if (groupedReactions.isNotEmpty()) {
                        add("reactions: " + groupedReactions.joinToString { (e, c, m) ->
                            buildString {
                                append(e)
                                if (c >= 2) append(" $c")
                                if (m) append(" your reaction")
                            }
                        })
                    }
                }.joinToString(", ")

                if (emojiOnly) {
                    Row(
                        Modifier.onGloballyPositioned { bubbleBounds[0] = it.boundsInRoot() }
                            .combinedClickable(
                                role = Role.Button,
                                onClickLabel = "open",
                                onLongClickLabel = "message menu",
                                onLongClick = { finger[0] = null; onOpen(bubbleBounds[0]) }
                            ) { onOpen(bubbleBounds[0]) }
                            .semantics(mergeDescendants = false) {
                                contentDescription = bubbleSemanticDesc
                                customActions = actions
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(message.text, fontSize = 42.sp)
                        if (showMeta) {
                            BubbleMetaInline(message.edited, timeText, if (mine) stateText else null)
                        }
                    }
                } else {
                    // 48 dp touch target centered on the 40 dp drawn bubble, without enlarging run gaps (3 dp).
                    // Text stays a descendant of the combinedClickable/semantics node so TalkBack and word taps work.
                    val minTouchPx = with(density) { 48.dp.roundToPx() }
                    var bubbleH by remember { mutableIntStateOf(0) }
                    Box(
                        Modifier
                            .layout { measurable, constraints ->
                                val p = measurable.measure(constraints.copy(minHeight = maxOf(constraints.minHeight, minTouchPx)))
                                val drawnH = if (bubbleH > 0) bubbleH else p.height
                                layout(p.width, drawnH) { p.placeRelative(0, (drawnH - p.height) / 2) }
                            }
                            .combinedClickable(
                                role = Role.Button,
                                onClickLabel = "open",
                                onLongClickLabel = "message menu",
                                onLongClick = { finger[0] = null; onOpen(bubbleBounds[0]) }
                            ) { tapped()?.let { onWord(it, bubbleBounds[0]) } ?: onOpen(bubbleBounds[0]) }
                            .semantics(mergeDescendants = false) {
                                contentDescription = bubbleSemanticDesc
                                if (bought) stateDescription = "bought"
                                else if (listed.isNotEmpty()) stateDescription = "${listed.joinToString()} on the list"
                                customActions = actions
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            Modifier.widthIn(max = 300.dp).heightIn(min = 40.dp)
                                .onSizeChanged { bubbleH = it.height }
                                .onGloballyPositioned { bubbleBounds[0] = it.boundsInRoot() }
                                .background(if (mine) Color(0xFF333333) else Color(0xFF1C1C1C), shape)
                                .then(if (highlightAlpha > 0f) Modifier.border(1.5.dp, notice.copy(alpha = highlightAlpha), shape) else Modifier)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                        if (quoted != null) {
                            val (qAuthor, qText) = quoted
                            val missing = qAuthor == null
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(bottom = 6.dp)
                                    .heightIn(min = if (onQuoteClick != null) 48.dp else 0.dp)
                                    .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                                    .then(
                                        if (onQuoteClick != null) Modifier.clickable(role = Role.Button, onClick = onQuoteClick)
                                            .semantics { contentDescription = "jump to quoted message" }
                                        else Modifier
                                    )
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.width(3.dp).height(24.dp).background(if (missing) iconMuted else iconBright, RoundedCornerShape(2.dp)))
                                Column(Modifier.weight(1f)) {
                                    if (qAuthor != null) {
                                        Text(qAuthor, color = iconBright, fontSize = 12.sp, fontWeight = FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(
                                        qText.replace('\n', ' '),
                                        color = iconMuted,
                                        fontSize = 13.sp,
                                        fontStyle = if (missing) FontStyle.Italic else FontStyle.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // Text keeps its own layout so tapped() hits the exact letter.
                        val textNode: @Composable () -> Unit = {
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
                                    .wrapContentHeight(),
                                inlineContent = inlineContent,
                                onTextLayout = { lines[0] = it }
                            )
                        }

                        if (showMeta && (timeText != null || message.edited || (mine && stateText != null))) {
                            // Short single-line message: time sits inline at bottom right, 10 dp after text.
                            val inlineLikely = message.text.length <= 18 && '\n' !in message.text
                            if (inlineLikely) {
                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(Modifier.weight(1f, fill = false)) { textNode() }
                                    BubbleMetaInline(message.edited, timeText, if (mine) stateText else null)
                                }
                            } else {
                                textNode()
                                Spacer(Modifier.height(2.dp))
                                Box(Modifier.align(Alignment.End)) {
                                    BubbleMetaInline(message.edited, timeText, if (mine) stateText else null)
                                }
                            }
                        } else {
                            textNode()
                        }
                        planPiece?.invoke()
                    }
                    }
                }

                // Reaction pills overlapping bottom edge by 6 dp, hanging 20 dp below, starting 10 dp from bubble LEFT edge.
                if (groupedReactions.isNotEmpty()) {
                    FlowRow(
                        Modifier.align(Alignment.BottomStart)
                            .padding(start = 10.dp)
                            .offset(y = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        groupedReactions.forEach { (emoji, count, isMine) ->
                            Box(
                                Modifier.sizeIn(minWidth = 44.dp, minHeight = 48.dp)
                                    .offset(y = touchPad)
                                    .clickable(role = Role.Button) { onReact(if (isMine) "" else emoji) }
                                    .semantics {
                                        selected = isMine
                                        contentDescription = buildString {
                                            append(emoji)
                                            if (count >= 2) append(" $count")
                                            append(if (isMine) ", your reaction, tap to remove" else ", tap to react")
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    Modifier.height(pillHeight)
                                        .widthIn(min = 36.dp)
                                        .background(charcoal, CircleShape)
                                        .padding(2.dp) // 2 dp ring in screen background color
                                        .background(if (isMine) ownReactionBg else surfaceRaised, CircleShape)
                                        .then(
                                            if (isMine) Modifier.border(1.dp, ownReactionEdge, CircleShape)
                                            else Modifier
                                        )
                                        .padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(emoji, fontSize = 14.sp)
                                    if (count >= 2) {
                                        Text(
                                            count.toString(),
                                            color = if (isMine) iconBright else iconMuted,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BubbleMetaInline(edited: Boolean, timeText: String?, stateText: String?) {
    Row(
        Modifier.clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val label = listOfNotNull("edited".takeIf { edited }, timeText).joinToString(" ")
        if (label.isNotEmpty()) {
            Text(label, color = iconMuted, fontSize = 11.sp, fontFamily = bodyFont, maxLines = 1)
        }
        if (stateText != null) {
            DeliveryIcon(stateText)
        }
    }
}

private val TILE = 28.dp
