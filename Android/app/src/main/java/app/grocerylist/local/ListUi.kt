package app.grocerylist.local

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

internal const val OTP_SENT_MESSAGE = "copy the link from your email and paste it here"

internal fun parseInviteInput(value: String): String? {
    val input = value.trim()
    if (input.isEmpty()) return null
    val raw = when {
        input.startsWith("grocerylist://join/") -> input.removePrefix("grocerylist://join/")
        input.startsWith("https://sormazi.github.io/grocery/join/") ->
            input.removePrefix("https://sormazi.github.io/grocery/join/")
        else -> input
    }
    if (raw.isEmpty() || raw.any { it == '/' || it == '?' || it == '#' || it.isWhitespace() }) return null
    return runCatching { UUID.fromString(raw).toString() }.getOrNull()
        ?.takeIf { it.equals(raw, true) }
}

internal fun validateListName(name: String): String? {
    val clean = name.trim()
    return if (clean.length !in 1..48 || clean.any { it.isISOControl() }) "use 1–48 characters" else null
}

internal fun emailLooksValid(value: String): Boolean =
    Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(value.trim())

internal fun listDisplayName(list: ListSummary): String = when {
    list.id == null -> "personal list"
    list.temporary -> "shared · ${list.name} · temporary"
    else -> "shared · ${list.name}"
}

internal fun listOpenCountText(list: ListSummary, active: Boolean, activeOpen: Int): String {
    val count = if (active) activeOpen else list.unchecked
    return "${count ?: "–"} open"
}

internal fun friendlyMessage(message: String): String = when (message) {
    "" -> ""
    OTP_SENT_MESSAGE -> "check your email for a sign-in link or code."
    "sync pending changes first" -> "finish syncing changes before leaving or signing out."
    "remove members first" -> "remove other members first."
    else -> message
}

internal fun shouldOfferRetry(message: String): Boolean =
    message.isNotBlank() && message != OTP_SENT_MESSAGE && message != "personal items copied"

@Composable
internal fun ActiveListSelector(active: ListSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = "current list: ${listDisplayName(active)} · change list"
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "> ${listDisplayName(active)}",
            Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(8.dp))
        Text("[lists]", fontFamily = pixel, fontSize = 9.sp)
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
    onReviewInvite: (String) -> Unit,
    onManageMembers: () -> Unit,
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
    var showRename by rememberSaveable { mutableStateOf(false) }
    var renameName by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    val createError = validateListName(createName)
    val renameError = validateListName(renameName)
    val sharedActive = active.id != null
    val ownsActive = household.uid != null && (household.owner || active.ownerId == household.uid)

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
            Text("lists", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 10.sp)
            if (!household.configured) {
                Text(
                    "shared lists are unavailable in this build · your personal list works offline.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                when {
                    household.busy -> Text("loading lists…", style = MaterialTheme.typography.bodyMedium)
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

            lists.forEach { entry ->
                val isActive = entry.id == active.id
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(enabled = !household.busy) {
                            onDismiss()
                            if (!isActive) directory.selectList(entry.id)
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${listDisplayName(entry)}, " +
                                listOpenCountText(entry, isActive, activeOpen) +
                                if (isActive) ", selected" else ""
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (isActive) "[x]" else "[ ]")
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(listDisplayName(entry), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (entry.temporary) {
                            Text("temporary · predictions off", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(listOpenCountText(entry, isActive, activeOpen), style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider(color = ink.copy(alpha = .12f))
            }

            if (household.configured && household.invite.isNotBlank()) {
                HorizontalDivider()
                Text("invitation", fontFamily = pixel, fontSize = 9.sp)
                Text("you've been invited to a shared list.", style = MaterialTheme.typography.bodyMedium)
                TextButton(enabled = !household.busy, onClick = {
                    onDismiss()
                    onReviewInvite(household.invite)
                }) { Text("> review invite") }
            }

            if (!household.configured) {
                // Personal use stays fully available without a backend or account.
            } else if (household.uid == null) {
                Text(
                    "sign in to create or join shared lists. your personal list stays on this phone and works offline.",
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(onClick = { onDismiss(); onSignIn() }) { Text("> sign in") }
                JoinCodeEntry(enabled = !household.busy, onReview = {
                    onDismiss()
                    onReviewInvite(it)
                })
            } else {
                if (!showCreate) {
                    TextButton(enabled = !household.busy, onClick = { showCreate = true }) { Text("> new list") }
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
                                onDismiss()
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
                                onDismiss()
                            }
                        ) { Text("> create") }
                        TextButton(enabled = !household.busy, onClick = {
                            showCreate = false
                            createName = ""
                            createTemporary = false
                        }) { Text("cancel") }
                    }
                }

                if (sharedActive) {
                    HorizontalDivider()
                    Text(listDisplayName(active), Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 9.sp)
                    if (ownsActive) {
                        TextButton(enabled = !household.busy, onClick = {
                            renameName = active.name
                            showRename = !showRename
                        }) { Text("> rename") }
                        if (showRename) {
                            OutlinedTextField(
                                value = renameName,
                                onValueChange = { renameName = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("list name") },
                                singleLine = true,
                                enabled = !household.busy,
                                isError = renameName.isNotBlank() && renameError != null,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = {
                                    val clean = renameName.trim()
                                    if (!household.busy && renameError == null && clean != active.name) {
                                        directory.renameList(clean)
                                        showRename = false
                                        onDismiss()
                                    }
                                })
                            )
                            if (renameName.isNotBlank() && renameError != null) {
                                Text(renameError, style = MaterialTheme.typography.bodyMedium)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    enabled = !household.busy && renameError == null &&
                                        renameName.trim() != active.name,
                                    onClick = {
                                        directory.renameList(renameName.trim())
                                        showRename = false
                                        onDismiss()
                                    }
                                ) { Text("> save name") }
                                TextButton(enabled = !household.busy, onClick = { showRename = false }) {
                                    Text("cancel")
                                }
                            }
                        }
                    }
                    TextButton(enabled = !household.busy, onClick = {
                        onDismiss()
                        onManageMembers()
                    }) { Text("> manage members") }
                    if (ownsActive) {
                        TextButton(enabled = !household.busy, onClick = { confirm = "delete" }) {
                            Text("> delete shared list")
                        }
                    } else {
                        TextButton(enabled = !household.busy, onClick = { confirm = "leave" }) {
                            Text("> leave shared list")
                        }
                    }
                }

                HorizontalDivider()
                JoinCodeEntry(enabled = !household.busy, onReview = {
                    onDismiss()
                    onReviewInvite(it)
                })
            }
        }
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
                    onDismiss()
                    if (deleting) directory.deleteList() else household.run("leave")
                }) { Text(if (deleting) "delete" else "leave") }
            },
            dismissButton = {
                TextButton(enabled = !household.busy, onClick = { confirm = "" }) { Text("cancel") }
            }
        )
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
