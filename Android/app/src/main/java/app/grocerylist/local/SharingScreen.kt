package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val states = ("AL AK AZ AR CA CO CT DE DC FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO MT NE NV NH NJ NM NY NC ND OH OK OR " +
    "PA RI SC SD TN TX UT VT VA WA WV WI WY").split(" ")

/** The explanation and the request together. Leaving in any way other than tapping share is a no. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SharingScreen(app: GroceryActivity, modifier: Modifier = Modifier, onDone: () -> Unit) {
    val sharing = app.sharing
    val links = LocalUriHandler.current
    var state by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var past by rememberSaveable { mutableStateOf(false) }
    val no = { sharing.decline(); onDone() }
    BackHandler(enabled = !sharing.on) { no() }

    @Composable fun note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

    Column(modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (sharing.on) {
                Text("purchase sharing is on", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 12.sp)
                note("grocery sends us common items you confirm as bought and the week" +
                    (sharing.state?.let { ", with your state ($it)" } ?: "") + ". items wait a day on this phone before they are sent.")
                TextButton(onClick = sharing::stop) { Text("stop and delete what i shared") }
                return@Column
            }
            Text("share what you buy?", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 12.sp)
            note("help build a picture of what groceries people buy. if you say yes, grocery sends us common items you confirm as bought, the week, and your state if you add it.")
            note("we don't send your name, email or exact location. anything not on our list of common groceries stays on this phone, and so do health items.")
            note("purchases are stored under a random id. we use them to study shopping trends and may publish or sell totals for groups of 20 or more people, never your own purchases.")
            note("you can stop and delete what you shared in settings. group totals already made stay. we delete individual purchases after 24 months.")
            TextButton(onClick = { links.openUri(BuildConfig.PRIVACY_URL) }) { Text("> privacy policy") }
            if (sharing.deleting) {
                note("still deleting what you shared before. grocery tries again each time you open it.")
                return@Column
            }
            TextButton(onClick = { choosing = !choosing }) { Text("state · ${state ?: "not set"}") }
            if (choosing) FlowRow {
                (listOf(null) + states).forEach { code ->
                    TextButton(onClick = { state = code; choosing = false }) { Text(code ?: "not set") }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = past, role = Role.Checkbox, onValueChange = { past = it }),
                verticalAlignment = Alignment.CenterVertically) {
                Text((if (past) "[x] " else "[ ] ") + "also share purchases already saved in my personal list")
            }
        }
        // Always on screen, and the same size and style, so no is as easy to give as yes.
        if (!sharing.on && !sharing.deleting) Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlineButton("no thanks", modifier = Modifier.weight(1f), onClick = no)
            OutlineButton("share", modifier = Modifier.weight(1f)) { app.startSharing(state, past); onDone() }
        }
    }
}
