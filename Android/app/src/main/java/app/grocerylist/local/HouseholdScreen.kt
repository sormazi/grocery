package app.grocerylist.local

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Signing in, out, and deleting the account. [reason] is what signing in is for, when something asked for it. */
@Composable
internal fun AccountScreen(app: GroceryActivity, reason: String, modifier: Modifier = Modifier) {
    val household = app.household
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!household.configured) Note("sign-in isn't available in this version.")
        else if (household.uid == null)
            SignInForm(household, reason.ifEmpty { "sign in to share lists. your personal list works without it." }, app.cloud)
        else {
            StatusNote(if (household.busy) "working…" else friendlyMessage(household.message).ifEmpty { "signed in" })
            TextButton(enabled = !household.busy, onClick = { household.run("logout") }) { Text("> sign out") }
            if (app.cloud.on) Note("signing out stops backups. saved ones stay online.", quiet = true)
            TextButton(enabled = !household.busy, onClick = { confirmDelete = true }) { Text("> delete account", color = muted) }
        }
    }
    if (confirmDelete) AppDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("delete account?") },
        text = {
            Text("this can't be undone. lists you own are deleted too, so remove their other members first." +
                (if (app.cloud.on || app.cloud.paused) " online backups are deleted." else "") +
                (if (app.sharing.on) " purchases you shared are deleted." else "") + " your personal list stays on this phone.")
        },
        confirmButton = {
            TextButton(enabled = !household.busy, onClick = {
                confirmDelete = false
                household.run("delete")
            }) { Text("delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("cancel") } }
    )
}

/** Copies the personal list into the open shared one, after showing what that adds. */
@Composable
internal fun CopyPersonal(app: GroceryActivity) {
    var preview by remember { mutableStateOf<PersonalImportPreview?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    fun load() {
        if (busy) return
        busy = true
        error = ""
        Memory.queue.execute {
            val result = runCatching {
                val file = Memory.activeFile(app)
                val payload = Memory(app.applicationContext, "memory.db").use { it.readableDatabase.exportPersonal() }
                Memory(app.applicationContext, file).use { it.readableDatabase.preview(file, payload) }
            }
            app.runOnUiThread {
                if (app.isDestroyed) return@runOnUiThread
                busy = false
                result.onSuccess { preview = it }.onFailure { error = "couldn't read your personal list. try again." }
            }
        }
    }
    val found = preview
    if (found == null) {
        TextButton(enabled = !busy && !app.inventoryBusy, onClick = ::load) { Text(if (busy) "checking…" else "> copy personal items") }
        if (error.isNotEmpty()) StatusNote(error)
        return
    }
    val total = found.listItems + found.homeItems + found.purchases
    Note(if (total == 0) "nothing new to copy."
        else "members will see ${found.listItems} list items, ${found.homeItems} home items and ${found.purchases} purchases." +
            if (found.overlaps > 0) " ${found.overlaps} already here are skipped." else "")
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (total > 0) OutlineButton("copy", !app.inventoryBusy) { app.importPersonal(found); preview = null }
        TextButton(onClick = { preview = null }) { Text("cancel") }
    }
}
