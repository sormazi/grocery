package app.grocerylist.local

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch


internal const val OTP_SENT_MESSAGE = "check your email for a sign-in code."
internal const val SIGN_IN_TO_JOIN = "sign in to join"
private const val OFFLINE = "offline · changes sync later."

internal fun parseInviteInput(value: String): String? = inviteCode(value)

internal fun validateListName(name: String): String? {
    val clean = name.trim()
    return if (clean.length !in 1..48 || clean.any { it.isISOControl() }) "use 1–48 characters" else null
}

internal fun emailLooksValid(value: String): Boolean =
    Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(value.trim())

internal fun listDisplayName(list: ListSummary): String = when {
    list.id == null && list.name == PERSONAL -> "personal list"
    !list.shared -> list.name
    list.temporary -> "shared · ${list.name} · temporary"
    else -> "shared · ${list.name}"
}

internal fun listOpenCountText(list: ListSummary, active: Boolean, activeOpen: Int): String {
    val count = if (active) activeOpen else list.unchecked
    return "${count ?: "–"} open"
}

/** Every message that comes from the account, sync or backup code, in the words the screens use. */
internal fun friendlyMessage(message: String): String = when (message) {
    "sync pending changes first" -> "changes are still syncing. try again in a moment."
    "remove members first", "remove other members first" -> "remove other members first."
    "invite expired or already used" -> "invite expired. ask for a new one."
    GMAIL_FAILED -> "couldn't confirm a gmail address. use an email code."
    "list full" -> "this list is full. it has 50 members."
    "invalid invitation" -> "that invite isn't valid. ask for a new one."
    "invalid or expired sign-in link or code" -> "wrong or expired code. try again or resend."
    "copy the sign-in link from your grocery email" -> "paste the whole link from the email."
    "use the link for this email address" -> "that link is for another email."
    "try again later" -> "too many tries. wait a minute."
    "sign in again" -> "signed out. sign in again."
    "could not complete request · try again" -> "something went wrong. try again."
    "connection unavailable · retry" -> "no connection. try again."
    "refresh lists", "sync failed" -> "couldn't sync. trying again."
    else -> message
}

/** Marks what the app noticed by itself: people here now, items running low. */
internal val notice = Color(0xFFFF8A66)
internal val muted = Color(0xFFB0B0B0)

internal fun ago(then: Long?, now: Long): String {
    val minutes = ((now - (then ?: return "no changes yet")) / 60_000).coerceAtLeast(0)
    return "last change " + when {
        minutes < 2 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 120 -> "1 hour ago"
        minutes < 48 * 60 -> "${minutes / 60} hours ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}

/** On your newest item that everyone on the list has seen. Your older ones were seen too. */
@Composable
internal fun SeenMark() = Text("seen", Modifier.padding(start = 8.dp).clearAndSetSemantics { contentDescription = "seen by everyone" },
    color = muted, style = MaterialTheme.typography.bodyMedium)

@Composable
internal fun ListHeader(
    app: GroceryActivity, open: Int, onClick: () -> Unit, modifier: Modifier = Modifier,
    leaving: Boolean = false, place: Int? = null
) {
    val household = app.household
    val list = household.directory.activeList
    val members = if (!list.shared || leaving) emptyList() else household.members
    val here = members.filter { it.first in household.present && it.first != household.uid }
    val typingIds = if (list.shared && conversations && household.seen?.sharing == true && !leaving) {
        household.typingNow.filter { id -> id != household.uid && members.any { it.first == id } && id in household.present }
    } else emptyList()
    val typingSet = typingIds.toSet()
    val growingSet = typingIds.take(2).toSet()
    val typingSymbols = typingIds.map { household.symbol(it) }
    val compact = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale >= 1.3f
    val subtitleText = if (typingIds.isNotEmpty()) typingLine(typingSymbols, compact) else "[lists] · ${listKind(list)} · $open open"

    // TalkBack politely announces each person who starts typing once; nothing when they stop.
    var announced by remember { mutableStateOf(emptySet<String>()) }
    var politeText by remember { mutableStateOf("") }
    LaunchedEffect(typingIds) {
        val started = typingIds.filter { it !in announced }
        if (started.isNotEmpty()) {
            val names = started.mapNotNull { id -> members.firstOrNull { it.first == id }?.second?.ifBlank { null } }
            politeText = when (names.size) {
                0 -> ""
                1 -> "${names[0]} is typing"
                else -> "${names.joinToString()} are typing"
            }
        }
        announced = typingSet
    }

    val headerMinH = if (list.shared && conversations) 64.dp else 56.dp
    Box(modifier.fillMaxWidth()) {
        // Hidden polite live-region node outside the clearAndSetSemantics Row so TalkBack sees it.
        if (politeText.isNotEmpty()) {
            Box(Modifier.size(0.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = politeText })
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = headerMinH)
                .loadingLine(household.busy).clickable(role = Role.Button, onClick = onClick)
                .clearAndSetSemantics {
                    contentDescription = "${listDisplayName(list)}, $open open, change or edit lists" +
                        (if (household.busy) ", loading" else "") +
                        // The tiles only have two letters. A tap opens the members with their tiles and whole names.
                        (if (members.size > 1) ", with ${members.filter { it.first != household.uid && it.second.isNotBlank() }.joinToString { it.second }}" else "") +
                        (if (here.isEmpty()) "" else ", ${here.joinToString { it.second }} here now") +
                        if (typingIds.isEmpty()) "" else ", ${typingLine(typingSymbols, compact)}"
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shown by animateFloatAsState(if (leaving) 0f else 1f, if (leaving) going() else coming(), label = "name")
            Column(Modifier.weight(1f).arrive(place).graphicsLayer { alpha = shown }) {
                Text(list.name, fontFamily = titleFont, fontSize = 24.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                AnimatedContent(
                    targetState = subtitleText,
                    transitionSpec = { fadeIn(coming()) togetherWith fadeOut(going()) },
                    label = "subtitle"
                ) { text ->
                    Text(
                        text,
                        color = if (typingIds.isNotEmpty()) iconBright else muted,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            AnimatedVisibility(members.size > 1, enter = fadeIn(coming()), exit = fadeOut(going())) {
                Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
                    // Typing members come first (never behind +N), then people here now.
                    val roomy = LocalConfiguration.current.screenWidthDp >= 360 && LocalDensity.current.fontScale < 1.3f
                    // The list's own name needs the room more on a small screen or with large text.
                    val shownTiles = if (roomy && members.size <= 3) 3 else 2
                    val ordered = members.sortedWith(
                        compareByDescending<Pair<String, String>> { it.first in typingSet }
                            .thenByDescending { it in here }
                    )
                    ordered.take(shownTiles).forEach { (id, name) ->
                        val isTyping = id in growingSet
                        val isHere = here.any { it.first == id }
                        if (list.shared && conversations) {
                            val count = app.getting(id)
                            val pulse = household.typingState.pulse(id)
                            TypingHeaderTile(
                                symbol = household.symbol(id),
                                typing = isTyping,
                                here = isHere,
                                pulse = pulse,
                                count = count,
                                memberName = name
                            )
                        } else {
                            ElementTile(household.symbol(id), here = isHere, count = app.getting(id), side = 44.dp)
                        }
                    }
                    if (members.size > shownTiles) Text("+${members.size - shownTiles}", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Fixed-dp header tile (44 -> 60 dp, radius 11 -> 15, letters 17 -> 24 dp) that grows from its top-right corner when typing. */
@Composable
private fun TypingHeaderTile(symbol: String, typing: Boolean, here: Boolean, pulse: Int, count: Int, memberName: String) {
    val density = LocalDensity.current
    val side by animateDpAsState(if (typing) 60.dp else 44.dp, coming(), label = "tileSide")
    val radius by animateDpAsState(if (typing) 15.dp else 11.dp, coming(), label = "tileRadius")
    val edge by animateColorAsState(if (here) notice else if (typing) iconBright else Color(0xFF8A8A8A), coming(), label = "tileEdge")
    val fill by animateColorAsState(if (typing) surfaceRaised else Color(0xFF111111), coming(), label = "tileFill")
    val letterDp = if (typing) 24.dp else 17.dp
    val bump = remember { Animatable(1f) }
    LaunchedEffect(pulse) {
        if (typing && pulse > 0 && motionOn) {
            bump.snapTo(1f)
            bump.animateTo(1f, keyframes { durationMillis = 300; 1.04f at 150 })
        } else {
            bump.snapTo(1f)
        }
    }
    Box(
        Modifier.size(side)
            .graphicsLayer {
                scaleX = bump.value
                scaleY = bump.value
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
            }
            .background(fill, RoundedCornerShape(radius))
            .border(if (here) 2.dp else 1.dp, edge, RoundedCornerShape(radius))
            .clearAndSetSemantics {
                val gettingText = if (count > 0) ", $count thing${if (count == 1) "" else "s"} to get" else ""
                contentDescription = "${memberName.ifBlank { symbol }}$gettingText" + if (typing) ", typing" else ""
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            symbol,
            color = ink,
            fontFamily = bodyFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = with(density) { letterDp.toSp() },
            maxLines = 1
        )
        if (count > 0) {
            Text(
                count.toString(),
                Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 4.dp),
                color = iconBright,
                fontFamily = bodyFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = with(density) { 11.dp.toSp() },
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun JoinCodeEntry(enabled: Boolean, onReview: (String) -> Unit, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    val token = remember(text) { parseInviteInput(text) }
    if (!expanded) {
        TextButton(onClick = { expanded = true }, modifier = modifier, enabled = enabled) { Text("> join with code") }
        return
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it.take(512) },
        modifier = modifier.fillMaxWidth(),
        label = { Text("invite link or code") },
        singleLine = true,
        enabled = enabled,
        isError = text.isNotBlank() && token == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            if (enabled && token != null) onReview(token)
        })
    )
    if (text.isNotBlank() && token == null) {
        Text("check the link or code.", style = MaterialTheme.typography.bodyMedium)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = enabled && token != null, onClick = { token?.let(onReview) }) {
            Text("> continue")
        }
        TextButton(enabled = enabled, onClick = { expanded = false; text = "" }) { Text("cancel") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListSheet(
    app: GroceryActivity,
    activeOpen: Int,
    onDismiss: () -> Unit,
    onPick: (ListSummary) -> Unit,
    onReviewInvite: () -> Unit,
    /** The other pages, where the list itself has no buttons for them. */
    pages: List<Pair<String, () -> Unit>> = emptyList(),
    onCreate: (name: String, temporary: Boolean, share: Boolean) -> Unit
) {
    val household = app.household
    val directory = household.directory
    val lists = directory.lists
    val active = directory.activeList
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var createName by rememberSaveable { mutableStateOf("") }
    var createTemporary by rememberSaveable { mutableStateOf(false) }
    var createShared by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf("") }
    var removing by rememberSaveable { mutableStateOf("") }
    val createError = validateListName(createName)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    /** Slides the sheet away before [then], instead of dropping it in one frame. */
    fun close(then: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            onDismiss()
            if (!app.isDestroyed) then()
        }
    }
    fun create() {
        if (household.busy || createError != null) return
        close { onCreate(createName.trim(), createTemporary, createShared) }
    }
    val ownsActive = household.uid != null && (household.owner || active.ownerId == household.uid)

    LaunchedEffect(household.house) {
        if (household.uid != null && household.house != null && !household.busy) household.run("status")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RectangleShape,
        containerColor = charcoal,
        contentColor = ink,
        dragHandle = null
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("lists", Modifier.weight(1f).semantics { heading() }, fontFamily = titleFont, fontSize = 20.sp, lineHeight = 24.sp)
                // Beside the title, so nothing moves when it comes and goes.
                if (household.configured && household.busy) Text("loading…", color = muted, style = MaterialTheme.typography.bodyMedium)
            }
            if (household.configured && !household.busy) {
                if (household.offline) Note(OFFLINE)
                else if (household.message.isNotBlank() && household.message != OTP_SENT_MESSAGE && household.message != SIGN_IN_TO_JOIN)
                    StatusNote(friendlyMessage(household.message))
            }

            if (household.configured && household.invite.isNotBlank()) {
                TextButton(enabled = !household.busy, onClick = { close(onReviewInvite) }) { Text("> invited to a list · review", color = notice) }
            }

            lists.forEach { entry ->
                val current = entry.id == active.id
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(enabled = !household.busy) {
                            if (!closing) {
                                if (!current) onPick(entry)
                                close()
                            }
                        }
                        .semantics(mergeDescendants = true) {
                            selected = current
                            contentDescription = "${listDisplayName(entry)}, " +
                                listOpenCountText(entry, current, activeOpen)
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DrawnBox(current, Modifier.padding(end = 10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listKind(entry), color = muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(listOpenCountText(entry, current, activeOpen), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                }
                // Whose tiles those at the top are. The settings below say more about everyone.
                if (current && entry.shared && household.members.size > 1 && !settings) People(household)
                HorizontalDivider(color = ink.copy(alpha = .12f))
            }

            if (active.shared && ownsActive && !showCreate) {
                NoticeButton("invite", !household.busy, Modifier.fillMaxWidth()) {
                    val name = app.inviteName
                    if (name == null) confirm = "name" else household.invite(name)
                }
                Note("anyone with the link can see this list and add to it until you turn it off. if they join, they also see its home and history.", quiet = true)
                if (household.linkOn) {
                    TextButton(enabled = !household.busy, onClick = { confirm = "rename" }) {
                        Text("> your name · " + app.inviteName.orEmpty().ifEmpty { "not shown" })
                    }
                    TextButton(enabled = !household.busy, onClick = { confirm = "link" }) { Text("> turn off link") }
                }
            }
            if (showCreate) {
                OutlinedTextField(
                    value = createName,
                    onValueChange = { createName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("list name") },
                    singleLine = true,
                    enabled = !household.busy,
                    isError = createName.isNotBlank() && createError != null,
                    supportingText = if (createName.isNotBlank() && createError != null) ({ Text(createError) }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { create() })
                )
                if (household.configured) {
                    Toggle("share with others", createShared, !household.busy) { createShared = !createShared }
                    if (createShared) Note(SERVER_READS + if (household.uid == null) " you'll sign in first." else "", quiet = true)
                }
                Toggle("temporary · no restock ideas", createTemporary, !household.busy) { createTemporary = !createTemporary }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("cancel") { showCreate = false; createName = ""; createTemporary = false; createShared = false }
                    NoticeButton("create", !household.busy && createError == null, Modifier.weight(1f), ::create)
                }
            } else {
                TextButton(enabled = !household.busy, onClick = { showCreate = true }) { Text("> new list") }
                if (household.configured) JoinCodeEntry(enabled = !household.busy, onReview = { close { household.offer(it) } })
            }
            if (!showCreate) {
                Fold("list settings", settings) { settings = !settings }
                if (settings) ListSettings(
                    app, active, ownsActive,
                    onRemove = { removing = it },
                    onEnd = { confirm = if (ownsActive || !active.shared) "delete" else "leave" }
                )
            }
            if (pages.isNotEmpty() && !showCreate) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                pages.forEach { (name, open) -> TextButton(onClick = { close(open) }) { Text(name) } }
            }
        }
    }

    household.members.firstOrNull { it.first == removing }?.let { (id, name) ->
        AppDialog(
            onDismissRequest = { removing = "" },
            title = { Text("remove ${name.ifBlank { "member" }}?") },
            text = { Text("they lose access to this list. its items stay." + if (household.linkOn) " the invite link turns off too." else "") },
            confirmButton = {
                TextButton(enabled = !household.busy, onClick = {
                    removing = ""
                    household.run("remove", id)
                }) { Text("remove") }
            },
            dismissButton = { TextButton(onClick = { removing = "" }) { Text("cancel") } }
        )
    }

    if (confirm == "name" || confirm == "rename") InviteNameDialog(app.inviteName, confirm == "name", { confirm = "" }) {
        if (confirm == "name") household.invite(it) else household.renameInvites(it)
        confirm = ""
    } else if (confirm == "link") AppDialog(
        onDismissRequest = { confirm = "" },
        title = { Text("turn off link?") },
        text = { Text("this link stops working for good. members stay, and you can make a new link.") },
        confirmButton = {
            TextButton(enabled = !household.busy, onClick = {
                confirm = ""
                household.run("uninvite")
            }) { Text("turn off") }
        },
        dismissButton = { TextButton(onClick = { confirm = "" }) { Text("cancel") } }
    ) else if (confirm.isNotBlank()) {
        val deleting = confirm == "delete"
        AppDialog(
            onDismissRequest = { confirm = "" },
            title = { Text(if (deleting) "delete list?" else "leave list?") },
            text = {
                Text(
                    if (!active.shared) {
                        "deletes its items, home and history. this can't be undone."
                    } else if (deleting) {
                        "every member loses this list, its home items and history. this can't be undone."
                    } else {
                        "you lose access to its items, home and history. you need a new invite to come back."
                    }
                )
            },
            confirmButton = {
                TextButton(enabled = !household.busy, onClick = {
                    confirm = ""
                    close()
                    if (deleting) directory.deleteList() else household.run("leave")
                }) { Text(if (deleting) "delete" else "leave") }
            },
            dismissButton = {
                TextButton(enabled = !household.busy, onClick = { confirm = "" }) { Text("cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun People(household: Household) = FlowRow(
    Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
) {
    household.members.forEach { (id, name) ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ElementTile(household.symbol(id), Modifier.clearAndSetSemantics {})
            Text(name.ifBlank { id.take(8) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal const val SERVER_READS = "members and wingding's operators can see its items, home and history."

private fun listKind(list: ListSummary) = when {
    !list.shared -> if (list.temporary) "only you · temporary" else "only you"
    list.temporary -> "temporary"
    else -> "shared"
}

/** A setting that is on or off, said in words. */
@Composable
internal fun Toggle(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Switch, enabled = enabled) { onClick() },
    verticalAlignment = Alignment.CenterVertically
) {
    Text(text, Modifier.weight(1f), color = if (enabled) ink else muted)
    Text(if (on) "[on]" else "[off]", color = if (enabled) ink else muted)
}

@Composable
internal fun OutlineButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled, RoundedCornerShape(8.dp)) { Text(text, color = if (enabled) ink else muted) }

@Composable
internal fun NoticeButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Button(
        onClick, modifier.heightIn(min = 48.dp), enabled, RoundedCornerShape(8.dp),
        ButtonDefaults.buttonColors(containerColor = notice, contentColor = Color.Black)
    ) { Text(text) }

/** The open list: rename it, see who is here, remove people, leave or delete it. */
@Composable
private fun ListSettings(
    app: GroceryActivity, list: ListSummary, owns: Boolean, onRemove: (String) -> Unit, onEnd: () -> Unit
) {
    val household = app.household
    val shared = list.shared
    val focus = LocalFocusManager.current
    var name by rememberSaveable(list.id, list.name) { mutableStateOf(list.name) }
    val changed = name.trim() != list.name
    val error = validateListName(name)
    val canSave = changed && error == null && !(shared && household.busy)
    fun save() {
        if (!canSave) return
        household.directory.renameList(name.trim())
        focus.clearFocus()
    }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!shared || owns) {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("list name", fontFamily = bodyFont) }, singleLine = true,
                isError = changed && error != null,
                supportingText = if (changed && error != null) ({ Text(error) }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() })
            )
            if (changed) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("save", canSave) { save() }
                OutlineButton("cancel") { name = list.name; focus.clearFocus() }
            }
        } else {
            Text("only the owner can rename this list.", color = muted, style = MaterialTheme.typography.bodyMedium)
        }
        if (!shared) {
            // The personal list is always there.
            if (list.id != null) TextButton(onClick = onEnd) { Text("> delete list", color = muted) }
            return@Column
        }

        if (household.members.isEmpty()) Text(
            if (household.offline) "members show when you're online." else "loading members…",
            color = muted, style = MaterialTheme.typography.bodyMedium
        )
        val now = remember(household.lastChange) { System.currentTimeMillis() }
        household.members.forEach { (id, email) ->
            val you = id == household.uid
            val here = !you && id in household.present
            val label = email.ifBlank { id.take(8) }
            HorizontalDivider(color = ink.copy(alpha = .12f))
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                ElementTile(household.symbol(id), Modifier.clearAndSetSemantics { app.getting(id).let { if (it > 0) contentDescription = "getting $it" } }, here = here, count = app.getting(id), side = 40.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp).semantics(mergeDescendants = true) {}) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            "you".takeIf { you }, "owner".takeIf { id == list.ownerId },
                            if (you) null else if (here) "here now" else ago(household.lastChange[id], now)
                        ).joinToString(", "),
                        color = if (here) notice else muted, style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (owns && !you) TextButton(
                    enabled = !household.busy, onClick = { onRemove(id) },
                    modifier = Modifier.semantics { contentDescription = "remove $label" }
                ) { Text("remove") }
            }
        }
        if (BuildConfig.PUSH) ListAlerts(app, list.id!!)
        household.seen?.let {
            ListSwitch("show seen", "members see what you've seen, and you see theirs.", it.sharing, household::shareSeen)
        }
        CopyPersonal(app)
        TextButton(enabled = !household.busy, onClick = onEnd) {
            Text(if (owns) "> delete list" else "> leave list", color = muted)
        }
    }
}

@Composable
internal fun ListAlerts(app: GroceryActivity, list: String) {
    val push = app.household.push
    var wanted by remember(list) { mutableStateOf(!push.muted(list)) }
    val on = wanted && app.listAlertsAllowed
    ListSwitch("notify me", if (wanted && !on) "tap to allow notifications" else "when others change this list", on) {
        wanted = it
        push.mute(list, !it)
        if (it && !app.listAlertsAllowed) app.allowListAlerts()
    }
}

@Composable
private fun ListSwitch(title: String, about: String, on: Boolean, change: (Boolean) -> Unit) {
    HorizontalDivider(color = ink.copy(alpha = .12f))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(value = on, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DrawnBox(on)
        Column(Modifier.padding(start = 10.dp)) {
            Text(title)
            Text(about, color = muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
