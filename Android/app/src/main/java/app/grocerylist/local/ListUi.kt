package app.grocerylist.local

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch


internal const val OTP_SENT_MESSAGE = "check your email for a sign-in code."

internal fun parseInviteInput(value: String): String? = inviteCode(value)

internal fun validateListName(name: String): String? {
    val clean = name.trim()
    return if (clean.length !in 1..48 || clean.any { it.isISOControl() }) "use 1–48 characters" else null
}

internal fun emailLooksValid(value: String): Boolean =
    Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(value.trim())

internal fun listDisplayName(list: ListSummary): String = when {
    list.id == null && list.name == PERSONAL -> "personal list"
    list.id == null -> list.name
    list.temporary -> "shared · ${list.name} · temporary"
    else -> "shared · ${list.name}"
}

internal fun listOpenCountText(list: ListSummary, active: Boolean, activeOpen: Int): String {
    val count = if (active) activeOpen else list.unchecked
    return "${count ?: "–"} open"
}

internal fun friendlyMessage(message: String): String = when (message) {
    "" -> ""
    OTP_SENT_MESSAGE -> "check your email for a sign-in code."
    "sync pending changes first" -> "finish syncing changes before leaving or signing out."
    "remove members first" -> "remove other members first."
    else -> message
}

internal fun shouldOfferRetry(message: String): Boolean =
    message.isNotBlank() && message != OTP_SENT_MESSAGE && message != "personal items copied"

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

@Composable
internal fun MemberBadge(name: String, here: Boolean) {
    Box(
        Modifier.size(32.dp).background(charcoal, RoundedCornerShape(6.dp))
            .border(if (here) 2.dp else 1.dp, if (here) notice else Color(0xFF8A8A8A), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) { Text(name.take(1).uppercase(), style = MaterialTheme.typography.bodyMedium) }
}

@Composable
internal fun ListHeader(
    app: GroceryActivity, open: Int, onClick: () -> Unit, modifier: Modifier = Modifier,
    next: NextList? = null, onTitlePlaced: (LayoutCoordinates) -> Unit = {}
) {
    val household = app.household
    val list = household.directory.activeList
    val members = if (list.id == null || next != null) emptyList() else household.members
    val here = members.filter { it.first in household.present && it.first != household.uid }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).loadingLine(household.busy).clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = "${listDisplayName(list)}, $open open, change or edit lists" +
                    (if (household.busy) ", loading" else "") +
                    if (here.isEmpty()) "" else ", ${here.joinToString { it.second }} here now"
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            // While another list is opening, its name lands here and the old one is already gone.
            val shown = next == null || next.landed
            val count by animateFloatAsState(if (shown) 1f else 0f, tween(160), label = "count")
            Text(
                if (next?.landed == true) next.list.name else list.name,
                Modifier.onGloballyPositioned(onTitlePlaced).graphicsLayer { alpha = if (shown) 1f else 0f },
                fontFamily = pixel, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                when {
                    next == null -> "[lists] · $open open"
                    next.list.unchecked == null -> "[lists]"
                    else -> "[lists] · ${next.list.unchecked} open"
                },
                Modifier.graphicsLayer { alpha = count }, color = muted, style = MaterialTheme.typography.bodyMedium
            )
        }
        AnimatedVisibility(members.size > 1, enter = fadeIn(tween(240)), exit = ExitTransition.None) {
            Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                // People here now come first, so they are never hidden behind the count.
                members.sortedByDescending { it in here }.take(3).forEach { (id, name) ->
                    MemberBadge(name.ifBlank { id }, here.any { it.first == id })
                }
                if (members.size > 3) Text("+${members.size - 3}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** A list picked in the sheet that has not opened yet. */
internal data class NextList(val list: ListSummary, val landed: Boolean = false)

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
        Text("invite link or code is not valid.", style = MaterialTheme.typography.bodyMedium)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = enabled && token != null, onClick = { token?.let(onReview) }) {
            Text("> review invite")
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
    onPick: (ListSummary, Offset?) -> Unit,
    onReviewInvite: (String) -> Unit,
    onSignIn: () -> Unit
) {
    val household = app.household
    val directory = household.directory
    val lists = directory.lists
    val active = directory.activeList
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var createName by rememberSaveable { mutableStateOf("") }
    var createTemporary by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf("") }
    var removing by rememberSaveable { mutableStateOf("") }
    val createError = validateListName(createName)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<ListSummary?>(null) }
    /** Slides the sheet away before [then], instead of dropping it in one frame. */
    fun close(then: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            onDismiss()
            if (!app.isDestroyed) then()
        }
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
                Text("lists", Modifier.weight(1f).semantics { heading() }, fontFamily = pixel, fontSize = 16.sp)
                // Beside the title, so nothing moves when it comes and goes.
                if (household.configured && household.busy) Text("loading…", color = muted, style = MaterialTheme.typography.bodyMedium)
            }
            if (!household.configured) {
                Text(
                    "shared lists are unavailable in this build · your personal list works offline.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                when {
                    household.busy -> {}
                    household.offline -> Text(
                        "offline · changes stay on this phone and sync later.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    household.message.isNotBlank() -> Text(
                        friendlyMessage(household.message),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            ActiveListCard(
                app, active, ownsActive,
                onRemove = { removing = it },
                onEnd = { confirm = if (ownsActive) "delete" else "leave" }
            )

            lists.filter { it.id != active.id }.forEach { entry ->
                var at by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(enabled = !household.busy) {
                            if (!closing) {
                                val from = at?.takeIf { it.isAttached }?.positionOnScreen()
                                picked = entry
                                onPick(entry, from)
                                close()
                            }
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${listDisplayName(entry)}, " +
                                listOpenCountText(entry, false, activeOpen)
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.name, Modifier.onGloballyPositioned { at = it }.graphicsLayer {
                            alpha = if (picked == entry && motionOn) 0f else 1f
                        }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listKind(entry), color = muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(listOpenCountText(entry, false, activeOpen), style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider(color = ink.copy(alpha = .12f))
            }

            if (household.configured && household.invite.isNotBlank()) {
                HorizontalDivider()
                Text("invitation", fontFamily = pixel, fontSize = 9.sp)
                Text("you've been invited to a shared list.", style = MaterialTheme.typography.bodyMedium)
                TextButton(enabled = !household.busy, onClick = {
                    val invite = household.invite
                    close { onReviewInvite(invite) }
                }) { Text("> review invite") }
            }

            if (!household.configured) {
                // Personal use stays fully available without a backend or account.
            } else if (household.uid == null) {
                Text(
                    "sign in to create or join shared lists. your personal list stays on this phone and works offline.",
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(onClick = { close(onSignIn) }) { Text("> sign in") }
                JoinCodeEntry(enabled = !household.busy, onReview = {
                    close { onReviewInvite(it) }
                })
            } else {
                if (!showCreate) {
                    OutlineButton("new list", !household.busy) { showCreate = true }
                } else {
                    HorizontalDivider()
                    Text("new list", fontFamily = pixel, fontSize = 9.sp)
                    OutlinedTextField(
                        value = createName,
                        onValueChange = { createName = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("list name") },
                        singleLine = true,
                        enabled = !household.busy,
                        isError = createName.isNotBlank() && createError != null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (!household.busy && createError == null) {
                                directory.createList(createName.trim(), createTemporary)
                                showCreate = false
                                createName = ""
                                createTemporary = false
                                close()
                            }
                        })
                    )
                    if (createName.isNotBlank() && createError != null) {
                        Text(createError, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(value = createTemporary, role = Role.Checkbox, enabled = !household.busy) {
                                createTemporary = it
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (createTemporary) "[x] temporary" else "[ ] temporary")
                        Spacer(Modifier.width(10.dp))
                        Text("events or trips · predictions off", style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = !household.busy && createError == null,
                            onClick = {
                                directory.createList(createName.trim(), createTemporary)
                                showCreate = false
                                createName = ""
                                createTemporary = false
                                close()
                            }
                        ) { Text("> create") }
                        TextButton(enabled = !household.busy, onClick = {
                            showCreate = false
                            createName = ""
                            createTemporary = false
                        }) { Text("cancel") }
                    }
                }

                HorizontalDivider()
                JoinCodeEntry(enabled = !household.busy, onReview = {
                    close { onReviewInvite(it) }
                })
            }
        }
    }

    household.members.firstOrNull { it.first == removing }?.let { (id, name) ->
        AlertDialog(
            onDismissRequest = { removing = "" },
            title = { Text("remove ${name.ifBlank { "member" }}?") },
            text = { Text("they lose access to this list. shared items stay for everyone else, and their personal data stays on their phone. to bring them back, send a new invite.") },
            confirmButton = {
                TextButton(enabled = !household.busy, onClick = {
                    removing = ""
                    household.run("remove", id)
                }) { Text("remove") }
            },
            dismissButton = { TextButton(onClick = { removing = "" }) { Text("cancel") } }
        )
    }

    if (confirm.isNotBlank()) {
        val deleting = confirm == "delete"
        AlertDialog(
            onDismissRequest = { confirm = "" },
            title = { Text(if (deleting) "delete shared list?" else "leave shared list?") },
            text = {
                Text(
                    if (deleting) {
                        "everyone in this shared list loses access. shared list items, home inventory and purchase history are removed. personal data on each phone stays."
                    } else {
                        "you'll lose access to this shared list's items, home inventory and purchase history. your personal data stays on this phone."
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

private fun listKind(list: ListSummary) = when {
    list.id == null -> "only you, on this phone"
    list.temporary -> "shared, temporary, predictions off"
    else -> "shared"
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

/** The open list: rename it in place, see who is here, invite and remove people. */
@Composable
private fun ActiveListCard(
    app: GroceryActivity, list: ListSummary, owns: Boolean, onRemove: (String) -> Unit, onEnd: () -> Unit
) {
    val household = app.household
    val shared = list.id != null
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
        Modifier.fillMaxWidth().border(1.dp, Color(0xFF6A6A6A), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!shared || owns) {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("list name, tap to rename", fontFamily = mono) }, singleLine = true,
                isError = changed && error != null,
                supportingText = if (changed && error != null) ({ Text(error) }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() })
            )
            if (changed) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NoticeButton("save name", canSave) { save() }
                OutlineButton("cancel") { name = list.name; focus.clearFocus() }
            }
        } else {
            Text(list.name, Modifier.semantics { heading() }, fontSize = 20.sp)
            Text("only the owner can rename this list.", color = muted, style = MaterialTheme.typography.bodyMedium)
        }
        if (!shared || list.temporary) Text(listKind(list), color = muted, style = MaterialTheme.typography.bodyMedium)
        if (!shared) return@Column

        if (household.members.isEmpty()) Text(
            if (household.offline) "members unavailable offline." else "loading members…",
            color = muted, style = MaterialTheme.typography.bodyMedium
        )
        val now = remember(household.lastChange) { System.currentTimeMillis() }
        household.members.forEach { (id, email) ->
            val you = id == household.uid
            val here = !you && id in household.present
            val label = email.ifBlank { id.take(8) }
            HorizontalDivider(color = ink.copy(alpha = .12f))
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                MemberBadge(label, here)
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
        if (owns) {
            NoticeButton("invite someone", !household.busy, Modifier.fillMaxWidth()) { household.run("invite") }
            Text("sends a link that works once, for 24 hours.", color = muted, style = MaterialTheme.typography.bodyMedium)
        }
        TextButton(enabled = !household.busy, onClick = onEnd) {
            Text(if (owns) "delete this list" else "leave this list")
        }
    }
}

@Composable
internal fun ListAlerts(app: GroceryActivity, list: String) {
    val push = app.household.push
    var wanted by remember(list) { mutableStateOf(!push.muted(list)) }
    val on = wanted && app.listAlertsAllowed
    HorizontalDivider(color = ink.copy(alpha = .12f))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(value = on, role = Role.Checkbox) {
            wanted = it
            push.mute(list, !it)
            if (it && !app.listAlertsAllowed) app.allowListAlerts()
        },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (on) "[x]" else "[ ]")
        Column(Modifier.padding(start = 10.dp)) {
            Text("notify me")
            Text(
                if (wanted && !on) "notifications are off for grocery. tap to allow them."
                else "when someone else changes this list",
                color = muted, style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
internal fun InviteDialog(
    code: String,
    signedIn: Boolean,
    configured: Boolean,
    busy: Boolean,
    onConfirm: () -> Unit,
    onLater: () -> Unit,
    onDismissInvite: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text("join shared list?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "joining shares this list, its home inventory and purchase history with everyone in the shared list. " +
                        "your personal list stays personal, and nothing is copied automatically. " +
                        "saved stores, reminders and device settings stay on this phone."
                )
                if (!configured) Text("shared lists are unavailable in this build.")
                else if (!signedIn) Text("you'll sign in with your email first. your invitation is saved until then.")
                if (busy) Text("working…")
            }
        },
        confirmButton = {
            TextButton(
                enabled = configured && !busy && code.isNotBlank(),
                onClick = onConfirm
            ) { Text(if (signedIn) "join" else "sign in & join") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = !busy, onClick = onLater) { Text("not now") }
                TextButton(enabled = !busy, onClick = onDismissInvite) { Text("dismiss") }
            }
        }
    )
}
