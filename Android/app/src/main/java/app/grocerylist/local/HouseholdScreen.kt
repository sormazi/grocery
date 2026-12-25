package app.grocerylist.local

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun HouseholdScreen(
    app: GroceryActivity,
    onReviewInvite: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val household = app.household
    val directory = household.directory
    val activeList = directory.activeList
    var email by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var showCodeEntry by rememberSaveable { mutableStateOf(false) }
    var confirmAction by rememberSaveable { mutableStateOf("") }
    var confirmArgument by rememberSaveable { mutableStateOf("") }
    var retryCommand by rememberSaveable { mutableStateOf("") }
    var retryArgument by remember { mutableStateOf("") }
    var retryHasArgument by rememberSaveable { mutableStateOf(false) }
    var retryEmail by rememberSaveable { mutableStateOf("") }
    var lastAction by rememberSaveable { mutableStateOf("") }
    var preview by remember { mutableStateOf<PersonalImportPreview?>(null) }
    var previewBusy by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf("") }

    LaunchedEffect(household.house) {
        if (household.configured && household.uid != null && household.house != null && !household.busy) {
            household.run("status")
        }
    }
    LaunchedEffect(household.emailSent) {
        if (household.emailSent) showCodeEntry = true
    }

    val emailValid = remember(email) { emailLooksValid(email) }
    val busy = household.busy
    val ownsActive = household.uid != null && (household.owner || activeList.ownerId == household.uid)

    fun runHousehold(command: String, argument: String? = null, emailAddress: String = "") {
        retryCommand = command
        retryArgument = argument.orEmpty()
        retryHasArgument = argument != null
        retryEmail = emailAddress
        lastAction = when (command) {
            "otp", "verify" -> command
            else -> ""
        }
        household.run(command, argument, emailAddress)
    }

    fun sendCode() {
        if (emailValid && !busy) runHousehold("otp", emailAddress = email.trim())
    }

    fun verifyCode() {
        if (emailValid && code.isNotBlank() && !busy) runHousehold("verify", code.trim(), email.trim())
    }

    fun loadImportPreview() {
        if (previewBusy) return
        previewBusy = true
        previewError = ""
        preview = null
        Memory.queue.execute {
            val result = runCatching {
                val file = Memory.activeFile(app)
                val payload = Memory(app.applicationContext, "memory.db").use {
                    it.readableDatabase.exportPersonal()
                }
                Memory(app.applicationContext, file).use {
                    it.readableDatabase.preview(file, payload)
                }
            }
            app.runOnUiThread {
                if (app.isDestroyed) return@runOnUiThread
                previewBusy = false
                result.onSuccess { preview = it }
                    .onFailure { previewError = "could not read personal data · try again" }
            }
        }
    }

    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("lists & account", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 10.sp)
        Text("your personal list always works offline without an account.", style = MaterialTheme.typography.bodyMedium)

        if (!household.configured) {
            Text(
                "shared lists and email sign-in are unavailable in this build. local shopping still works.",
                style = MaterialTheme.typography.bodyMedium
            )
        } else if (household.uid == null) {
            Text(
                "we'll email you a one-time sign-in code.",
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "email address" },
                label = { Text("email") },
                singleLine = true,
                isError = email.isNotBlank() && !emailValid,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { sendCode() })
            )
            if (email.isNotBlank() && !emailValid) {
                Text("enter a valid email address", style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(enabled = emailValid && !busy, onClick = ::sendCode) {
                Text(
                    when {
                        busy && lastAction == "otp" -> "sending…"
                        household.emailSent -> "> resend code"
                        else -> "> send code"
                    }
                )
            }
            if (household.emailSent) {
                Text("check your email for a sign-in code.", style = MaterialTheme.typography.bodyMedium)
            }
            if (!showCodeEntry && !household.emailSent) {
                TextButton(enabled = !busy, onClick = { showCodeEntry = true }) {
                    Text("> already have a code")
                }
            } else {
                OutlinedTextField(
                    value = code,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    onValueChange = { code = it.trim().take(4096) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("email code") },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { verifyCode() })
                )
                TextButton(enabled = emailValid && code.isNotBlank() && !busy, onClick = ::verifyCode) {
                    Text(if (busy && lastAction == "verify") "signing in…" else "> sign in")
                }
            }
        } else {
            Text("signed in", style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = { runHousehold("logout") }) { Text("sign out") }
                TextButton(enabled = !busy, onClick = { confirmAction = "delete_account" }) { Text("delete account") }
            }

            if (activeList.id == null) {
                Text("personal list", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "create or join a shared list from lists. shared lists share list items, home inventory and purchase history; saved stores, reminders and device settings stay personal.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Text(listDisplayName(activeList), Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 9.sp)
                Text("you · ${if (ownsActive) "owner" else "member"}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "shared list items, home inventory and purchase history are shared with members. saved stores, reminders and device settings stay personal.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text("members", fontFamily = pixel, fontSize = 9.sp)
                if (household.members.isEmpty()) {
                    Text(
                        when {
                            busy -> "loading members…"
                            household.offline -> "members unavailable offline."
                            else -> "no members loaded yet."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                household.members.forEach { (memberId, name) ->
                    val isYou = memberId == household.uid
                    val label = name.ifBlank { memberId.take(8) }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 40.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "$label${if (isYou) " · you" else ""}${if (memberId == household.ownerId || memberId == activeList.ownerId) " · owner" else ""}",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (ownsActive && !isYou) {
                            TextButton(enabled = !busy, onClick = {
                                confirmArgument = memberId
                                confirmAction = "remove"
                            }) { Text("remove") }
                        }
                    }
                }
                if (ownsActive) {
                    TextButton(enabled = !busy, onClick = { runHousehold("invite") }) {
                        Text("> invite members · link expires in 24h")
                    }
                    if (household.members.any { it.first != household.uid }) {
                        Text("remove other members before deleting this list or your account.",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(enabled = !busy, onClick = { confirmAction = "delete_list" }) {
                        Text("> delete shared list")
                    }
                } else {
                    TextButton(enabled = !busy, onClick = { confirmAction = "leave" }) {
                        Text("> leave shared list")
                    }
                }

                HorizontalDivider()
                Text("copy personal data into this shared list", fontFamily = pixel, fontSize = 9.sp)
                Text(
                    "your personal list stays personal unless you preview and confirm a copy. stores, reminders and device settings stay personal.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (preview == null) {
                    TextButton(enabled = !previewBusy && !app.inventoryBusy, onClick = ::loadImportPreview) {
                        Text(if (previewBusy) "reading personal data…" else "> preview personal copy")
                    }
                    if (previewError.isNotBlank()) {
                        Text(previewError, style = MaterialTheme.typography.bodyMedium)
                        TextButton(enabled = !previewBusy, onClick = ::loadImportPreview) { Text("retry preview") }
                    }
                } else {
                    val currentPreview = preview!!
                    Text(
                        "will copy ${currentPreview.listItems} list items · ${currentPreview.homeItems} home items · ${currentPreview.purchases} purchases",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "purchase history is included when tied to current home items. stores, reminders and device settings stay personal.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text("${currentPreview.overlaps} matching entries will be skipped.",
                        style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = (currentPreview.listItems + currentPreview.homeItems + currentPreview.purchases) > 0 &&
                                !app.inventoryBusy,
                            onClick = {
                                app.importPersonal(currentPreview)
                                preview = null
                            }
                        ) { Text("> confirm copy") }
                        TextButton(onClick = { preview = null; previewError = "" }) { Text("cancel") }
                    }
                }
            }
        }

        if (household.configured && household.invite.isNotBlank()) {
            HorizontalDivider()
            Text("invitation pending", fontFamily = pixel, fontSize = 9.sp)
            Text("you've been invited to a shared list. review it before joining.",
                style = MaterialTheme.typography.bodyMedium)
            TextButton(enabled = !busy, onClick = { onReviewInvite(household.invite) }) {
                Text("> review invite")
            }
            TextButton(enabled = !busy, onClick = directory::dismissInvite) { Text("dismiss") }
        }

        if (household.configured) {
            HorizontalDivider()
            Text("join a shared list", fontFamily = pixel, fontSize = 9.sp)
            JoinCodeEntry(enabled = !busy, onReview = onReviewInvite)
            if (household.uid == null) {
                Text("you'll sign in before joining.", style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (household.offline) {
            Text("offline · changes stay on this phone and sync later.", style = MaterialTheme.typography.bodyMedium)
        }
        if (busy) {
            Text(
                when (lastAction) {
                    "otp" -> "sending…"
                    "verify" -> "signing in…"
                    else -> "working…"
                },
                style = MaterialTheme.typography.bodyMedium
            )
        } else if (household.message.isNotBlank() && household.message != OTP_SENT_MESSAGE) {
            Text(friendlyMessage(household.message), style = MaterialTheme.typography.bodyMedium)
            if (shouldOfferRetry(household.message) && retryCommand.isNotBlank()) {
                TextButton(onClick = {
                    lastAction = when (retryCommand) {
                        "otp", "verify" -> retryCommand
                        else -> ""
                    }
                    household.run(retryCommand, retryArgument.takeIf { retryHasArgument }, retryEmail)
                }) { Text("retry") }
            }
        }
    }

    if (confirmAction.isNotBlank()) {
        val title = when (confirmAction) {
            "remove" -> "remove member?"
            "leave" -> "leave shared list?"
            "delete_list" -> "delete shared list?"
            else -> "delete account?"
        }
        val body = when (confirmAction) {
            "remove" -> "This member will lose access to this shared list. shared items remain for everyone else; their personal data stays on their phone."
            "leave" -> "You will lose access to this shared list's items, home inventory and purchase history. your personal data stays on this phone."
            "delete_list" -> "Everyone in this shared list loses access. shared list items, home inventory and purchase history are removed. personal data on each phone stays."
            else -> "This permanently deletes your account. Owned shared lists must have no other members; deleting removes them too. your personal data on this phone stays."
        }
        val confirmLabel = when (confirmAction) {
            "remove" -> "remove"
            "leave" -> "leave"
            "delete_list" -> "delete"
            else -> "delete account"
        }
        AlertDialog(
            onDismissRequest = { confirmAction = ""; confirmArgument = "" },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val action = confirmAction
                    val argument = confirmArgument
                    confirmAction = ""
                    confirmArgument = ""
                    when (action) {
                        "remove" -> runHousehold("remove", argument)
                        "leave" -> runHousehold("leave")
                        "delete_list" -> directory.deleteList()
                        "delete_account" -> runHousehold("delete")
                    }
                }) { Text(confirmLabel) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { confirmAction = ""; confirmArgument = "" }) { Text("cancel") }
            }
        )
    }
}
