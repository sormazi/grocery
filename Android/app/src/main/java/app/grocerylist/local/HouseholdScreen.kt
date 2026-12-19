package app.grocerylist.local

import android.net.Uri
import android.util.Patterns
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.UUID

private data class PersonalImportPreview(val listItems: Int, val homeItems: Int, val purchases: Int)

@Composable
internal fun HouseholdScreen(app: GroceryActivity, modifier: Modifier = Modifier) {
    val household = app.household
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var inviteText by rememberSaveable { mutableStateOf(household.invite) }
    var pendingInvite by rememberSaveable { mutableStateOf("") }
    var confirmAction by rememberSaveable { mutableStateOf("") }
    var confirmArgument by rememberSaveable { mutableStateOf("") }
    var retryCommand by rememberSaveable { mutableStateOf("") }
    var retryArgument by rememberSaveable { mutableStateOf("") }
    var retryHasArgument by rememberSaveable { mutableStateOf(false) }
    var retryEmail by rememberSaveable { mutableStateOf("") }
    var preview by remember { mutableStateOf<PersonalImportPreview?>(null) }
    var previewBusy by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf("") }

    LaunchedEffect(household.invite) {
        if (household.invite.isNotBlank()) inviteText = household.invite
    }

    val emailValid = remember(email) { Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches() }
    val inviteToken = remember(inviteText) { parseInviteToken(inviteText) }
    val canRetry = household.message.isNotBlank() &&
        household.message != "enter the code from your email" &&
        household.message != "personal items copied" && retryCommand.isNotBlank()

    fun runHousehold(command: String, argument: String? = null, emailAddress: String = "") {
        retryCommand = command
        retryArgument = argument.orEmpty()
        retryHasArgument = argument != null
        retryEmail = emailAddress
        household.run(command, argument, emailAddress)
    }

    fun loadImportPreview() {
        if (previewBusy) return
        previewBusy = true
        previewError = ""
        preview = null
        Memory.queue.execute {
            val result = runCatching {
                Memory(app.applicationContext, "memory.db").use { memory ->
                    val data = memory.readableDatabase.exportPersonal()
                    PersonalImportPreview(
                        listItems = data.optJSONArray("rows")?.length() ?: 0,
                        homeItems = data.optJSONArray("stock")?.length() ?: 0,
                        purchases = data.optJSONArray("sales")?.length() ?: 0
                    )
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
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("household", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 10.sp)
        Text("offline first · your personal list works without an account.", style = MaterialTheme.typography.bodyMedium)

        if (!household.configured) {
            Text("account and household sync are unavailable in this build. local shopping still works.",
                style = MaterialTheme.typography.bodyMedium)
        } else if (household.uid == null) {
            Text("sign in or recover with a one-time email code.", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("email") },
                singleLine = true,
                isError = email.isNotBlank() && !emailValid,
                enabled = !household.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    if (emailValid && !household.busy) runHousehold("otp", emailAddress = email.trim())
                })
            )
            if (email.isNotBlank() && !emailValid) Text("enter a valid email address", style = MaterialTheme.typography.bodyMedium)
            TextButton(
                enabled = emailValid && !household.busy,
                onClick = { runHousehold("otp", emailAddress = email.trim()) }
            ) { Text(if (household.emailSent) "> resend code" else "> send code") }
            if (household.emailSent) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(8) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("email code") },
                    singleLine = true,
                    enabled = !household.busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (code.isNotBlank() && emailValid && !household.busy) {
                            runHousehold("verify", code.trim(), email.trim())
                        }
                    })
                )
                TextButton(
                    enabled = emailValid && code.isNotBlank() && !household.busy,
                    onClick = { runHousehold("verify", code.trim(), email.trim()) }
                ) { Text("> verify code") }
            }
        } else {
            Text("signed in", style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !household.busy, onClick = { runHousehold("logout") }) { Text("sign out") }
                TextButton(enabled = !household.busy, onClick = { confirmAction = "delete" }) { Text("delete account") }
            }

            if (household.house == null) {
                Text("create a household or accept an invite.", style = MaterialTheme.typography.bodyMedium)
                TextButton(enabled = !household.busy, onClick = { runHousehold("create") }) {
                    Text("> create household")
                }
            } else {
                Text("shared list, home inventory and purchase history · personal stores and reminders stay here.",
                    style = MaterialTheme.typography.bodyMedium)
                Text("you · ${if (household.owner) "owner" else "member"}", style = MaterialTheme.typography.bodyMedium)
                Text("members", fontFamily = pixel, fontSize = 9.sp)
                household.members.forEach { (memberId, name) ->
                    val isYou = memberId == household.uid
                    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        val label = name.ifBlank { memberId.take(8) }
                        Text(
                            "$label${if (isYou) if (household.owner) " · you · owner" else " · you" else ""}",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium
                        )
                        if (household.owner && !isYou) {
                            TextButton(enabled = !household.busy, onClick = {
                                confirmArgument = memberId
                                confirmAction = "remove"
                            }) { Text("remove") }
                        }
                    }
                }
                if (!household.owner && household.members.isNotEmpty()) {
                    Text("the owner is not identified in the member data yet.", style = MaterialTheme.typography.bodyMedium)
                }
                if (household.owner) {
                    TextButton(enabled = !household.busy, onClick = { runHousehold("invite") }) {
                        Text("> invite member · link expires in 24h")
                    }
                }
                if (household.owner && household.members.any { it.first != household.uid }) {
                    Text("remove other members before leaving or deleting this household.",
                        style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(enabled = !household.busy, onClick = { confirmAction = "leave" }) {
                    Text("> leave household")
                }
                HorizontalDivider()
                Text("personal data stays on this phone unless you copy it.", style = MaterialTheme.typography.bodyMedium)
                if (preview == null) {
                    TextButton(enabled = !previewBusy && !app.inventoryBusy, onClick = ::loadImportPreview) {
                        Text(if (previewBusy) "reading personal data…" else "> preview personal data import")
                    }
                    if (previewError.isNotBlank()) {
                        Text(previewError, style = MaterialTheme.typography.bodyMedium)
                        TextButton(enabled = !previewBusy, onClick = ::loadImportPreview) { Text("retry preview") }
                    }
                } else {
                    val currentPreview = preview!!
                    Text("will copy ${currentPreview.listItems} list items · ${currentPreview.homeItems} home items · ${currentPreview.purchases} purchases",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("purchase history is included when tied to current home items. stores, reminders and device settings stay personal.",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("household overlap counts are unavailable; matching names merge during import.",
                        style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = (currentPreview.listItems + currentPreview.homeItems + currentPreview.purchases) > 0 && !app.inventoryBusy,
                            onClick = {
                                app.importPersonal()
                                preview = null
                            }
                        ) { Text("> confirm copy") }
                        TextButton(onClick = { preview = null; previewError = "" }) { Text("cancel") }
                    }
                }
            }
        }

        if (household.invite.isNotBlank() || inviteText.isNotBlank() || household.house == null) {
            HorizontalDivider()
            Text("invitation", fontFamily = pixel, fontSize = 9.sp)
            OutlinedTextField(
                value = inviteText,
                onValueChange = { inviteText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("invite link or code") },
                singleLine = true,
                enabled = !household.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done)
            )
            if (inviteText.isNotBlank() && inviteToken == null) {
                Text("invite link or code is not valid.", style = MaterialTheme.typography.bodyMedium)
            }
            if (household.uid == null && inviteToken != null) {
                Text("sign in before joining · this invite stays here.", style = MaterialTheme.typography.bodyMedium)
            }
            if (household.house != null && inviteToken != null) {
                Text("leave your current household before accepting another invite.", style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(
                enabled = household.configured && household.uid != null && household.house == null && inviteToken != null && !household.busy,
                onClick = {
                    pendingInvite = inviteToken.orEmpty()
                    confirmAction = "join"
                }
            ) { Text("> review invite") }
        }

        if (household.offline) Text("offline · changes will retry when connected", style = MaterialTheme.typography.bodyMedium)
        if (household.busy) Text("working…", style = MaterialTheme.typography.bodyMedium)
        if (household.message.isNotBlank()) {
            Text(household.message, style = MaterialTheme.typography.bodyMedium)
            if (canRetry && !household.busy) {
                TextButton(onClick = {
                    household.run(
                        retryCommand,
                        retryArgument.takeIf { retryHasArgument },
                        retryEmail
                    )
                }) { Text("retry") }
            }
        }
    }

    if (confirmAction.isNotBlank()) {
        val title = when (confirmAction) {
            "join" -> "join household?"
            "remove" -> "remove member?"
            "leave" -> "leave household?"
            else -> "delete account?"
        }
        val body = when (confirmAction) {
            "join" -> "The household shares its list, home inventory and purchase history. Your existing personal data stays here until you separately preview and confirm a copy. Saved stores, reminders and device settings remain personal."
            "remove" -> "This member will lose access to the household. Shared household data remains for the other members."
            "leave" -> if (household.owner && household.members.any { it.first != household.uid }) {
                "As owner, remove other members first. Leaving stops access to shared data; your personal data stays on this phone."
            } else "You will lose access to this household's shared list and home inventory. Your personal data stays on this phone."
            else -> "This permanently deletes your account. If you own a household, its shared data may also be deleted. Your personal data on this phone stays here."
        }
        AlertDialog(
            onDismissRequest = { confirmAction = ""; confirmArgument = "" },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(enabled = !household.busy, onClick = {
                    val action = confirmAction
                    val argument = confirmArgument
                    confirmAction = ""
                    confirmArgument = ""
                    when (action) {
                        "join" -> runHousehold("join", pendingInvite)
                        "remove" -> runHousehold("remove", argument)
                        "leave" -> runHousehold("leave")
                        "delete" -> runHousehold("delete")
                    }
                }) { Text(if (confirmAction == "join") "join" else "confirm") }
            },
            dismissButton = { TextButton(onClick = { confirmAction = ""; confirmArgument = "" }) { Text("cancel") } }
        )
    }
}

private fun parseInviteToken(value: String): String? {
    if (value.isBlank()) return null
    val candidate = runCatching {
        val uri = Uri.parse(value.trim())
        if (uri.scheme == "grocerylist" && uri.host == "join") uri.lastPathSegment else value.trim()
    }.getOrNull() ?: return null
    return runCatching { UUID.fromString(candidate).toString() }.getOrNull()
}
