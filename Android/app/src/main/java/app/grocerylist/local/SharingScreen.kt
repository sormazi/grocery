package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val UNDO_MS = 8_000L

private val states = ("AL Alabama,AK Alaska,AZ Arizona,AR Arkansas,CA California,CO Colorado,CT Connecticut,DE Delaware," +
    "DC Washington DC,FL Florida,GA Georgia,HI Hawaii,ID Idaho,IL Illinois,IN Indiana,IA Iowa,KS Kansas,KY Kentucky,LA Louisiana," +
    "ME Maine,MD Maryland,MA Massachusetts,MI Michigan,MN Minnesota,MS Mississippi,MO Missouri,MT Montana,NE Nebraska,NV Nevada," +
    "NH New Hampshire,NJ New Jersey,NM New Mexico,NY New York,NC North Carolina,ND North Dakota,OH Ohio,OK Oklahoma,OR Oregon," +
    "PA Pennsylvania,RI Rhode Island,SC South Carolina,SD South Dakota,TN Tennessee,TX Texas,UT Utah,VT Vermont,VA Virginia," +
    "WA Washington,WV West Virginia,WI Wisconsin,WY Wyoming").split(",").associate { it.take(2) to it.drop(3) }

/**
 * The question, what happens after a yes, and stopping. [asked] is true when the app raised it, not the person from settings.
 * Leaving the question in any way other than tapping share is a no.
 */
@Composable
internal fun SharingScreen(app: GroceryActivity, asked: Boolean, modifier: Modifier = Modifier, onDone: () -> Unit) {
    val sharing = app.sharing
    var stopped by rememberSaveable { mutableStateOf(false) }
    val question = !sharing.on && !sharing.deleting && !stopped
    val leave = {
        if (question) {
            if (asked) app.declineSharing() else sharing.decline()
        }
        onDone()
    }
    BackHandler(onBack = leave)
    LaunchedEffect(sharing.deleting) { if (sharing.deleting) stopped = true }
    LaunchedEffect(sharing.canUndoStop) { if (sharing.canUndoStop) { delay(UNDO_MS); sharing.flush() } }
    DisposableEffect(Unit) { onDispose { if (sharing.canUndoStop) sharing.flush() } }

    Column(modifier.fillMaxWidth()) {
        if (!asked) TextButton(onClick = leave) { Text("< settings") }
        key(sharing.on, question) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when {
                    sharing.on -> SharingOn(app) { sharing.stop(undoable = true) }
                    question -> SharingQuestion()
                    else -> SharingStopped(sharing, undo = { stopped = false; sharing.undoStop() }, again = { stopped = false })
                }
            }
        }
        // Deliberately not one dominant button: consent rules want no to be as easy to give as yes.
        if (question) Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlineButton("no thanks", modifier = Modifier.weight(1f), onClick = leave)
            OutlineButton("share", modifier = Modifier.weight(1f)) { sharing.accept() }
        } else if (asked) OutlineButton("done", modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), onClick = leave)
    }
}

@Composable private fun Title(text: String) =
    Text(text, Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, fontFamily = pixel, fontSize = 12.sp)

@Composable private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable private fun Part(title: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 9.sp)
    Note(text)
}

@Composable
private fun SharingQuestion() {
    val links = LocalUriHandler.current
    Title("share what you buy?")
    Note("if you tap share, grocery sends us common items you confirm as bought, to study shopping trends.")
    Part("what we get", "the item and the week you bought it, under a random id. your state too, if you add it later.")
    Part("what we don't get", "your name, email or exact location. health items and anything not on our list of common groceries stay on this phone.")
    Part("what we do with it", "study trends. we may publish or sell totals for groups of 20 or more people, never your own purchases.")
    Part("if you change your mind", "stop and delete it in settings. group totals already made stay. we delete individual purchases after 24 months.")
    TextButton(onClick = { links.openUri(BuildConfig.PRIVACY_URL) }) { Text("> privacy policy") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharingOn(app: GroceryActivity, stop: () -> Unit) {
    val sharing = app.sharing
    var choosing by rememberSaveable { mutableStateOf(false) }
    var history by remember { mutableStateOf(emptyList<PastPurchase>()) }
    LaunchedEffect(Unit) { app.loadPastPurchases { history = it } }
    val past = remember(history) { sharing.countPast(history) }

    Title("purchase sharing is on")
    Note("next time you confirm a purchase, its common items are sent a day later. if you undo the trip, nothing is sent.")
    Column {
        TextButton(onClick = { choosing = !choosing },
            modifier = Modifier.semantics { stateDescription = if (choosing) "expanded" else "collapsed" }) {
            Text("> your state (optional) · ${sharing.state ?: "not set"}")
        }
        if (choosing) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(null) + states.keys).forEach { code ->
                val chosen = sharing.state == code
                val label = code ?: "not set"
                TextButton(onClick = { sharing.choose(code); choosing = false },
                    modifier = Modifier.semantics { selected = chosen; contentDescription = states[code] ?: label }) {
                    Text(if (chosen) "[$label]" else label)
                }
            }
        }
        if (sharing.pastAdded) {
            Note("past purchases added." + if (sharing.canUndoPast()) " they are sent after a day." else "")
            if (sharing.canUndoPast()) TextButton(onClick = { sharing.undoPast() }) { Text("undo") }
        } else if (past > 0) TextButton(onClick = { sharing.addPast(history) }) {
            Text("> also share $past past purchase${if (past == 1) "" else "s"} (optional)")
        }
    }
    TextButton(onClick = stop) { Text("stop and delete what i shared") }
}

@Composable
private fun SharingStopped(sharing: Sharing, undo: () -> Unit, again: () -> Unit) {
    Title("purchase sharing is off")
    when {
        sharing.canUndoStop -> {
            Note("what you shared is about to be deleted.")
            TextButton(onClick = undo) { Text("undo") }
        }
        sharing.deleteFailed -> {
            Note("we couldn't reach our server, so what you shared is not deleted yet. check your connection and try again. grocery also tries each time you open it.")
            TextButton(onClick = { sharing.flush() }) { Text("try again") }
        }
        sharing.deleting -> Note("deleting what you shared…")
        else -> {
            Note("what you shared is deleted from our database. group totals already made stay.")
            TextButton(onClick = again) { Text("> share again") }
        }
    }
}
