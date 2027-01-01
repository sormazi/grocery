package app.grocerylist.local

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val UNDO_MS = 8_000L

/**
 * The question, what happens after a yes, and stopping. Nothing is shared without a tap on share:
 * leaving the question in any other way is a no, see [GroceryActivity.leaveSharing].
 */
@Composable
internal fun SharingScreen(app: GroceryActivity, modifier: Modifier = Modifier, leave: () -> Unit) {
    val sharing = app.sharing
    var stopped by rememberSaveable { mutableStateOf(false) }
    val question = !sharing.on && !sharing.deleting && !stopped
    LaunchedEffect(sharing.deleting) { if (sharing.deleting) stopped = true }
    LaunchedEffect(sharing.canUndoStop) { if (sharing.canUndoStop) { delay(UNDO_MS); sharing.flush() } }
    DisposableEffect(Unit) { onDispose { if (sharing.canUndoStop) sharing.flush() } }

    Column(modifier.fillMaxWidth()) {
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
        if (question) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlineButton("no thanks", modifier = Modifier.weight(1f).fillMaxHeight(), onClick = leave)
            OutlineButton("share", modifier = Modifier.weight(1f).fillMaxHeight()) { sharing.accept() }
        }
    }
}

@Composable private fun Title(text: String) =
    Text(text, Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, fontFamily = titleFont, fontSize = 17.sp, lineHeight = 22.sp)

@Composable private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable private fun Part(title: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, Modifier.semantics { heading() }, fontFamily = titleFont, fontSize = 14.sp, lineHeight = 20.sp)
    Note(text)
}

@Composable
private fun SharingQuestion() {
    Title("help wingding get better?")
    Note("optional. wingding sends us common items you buy, and words you mark as \"not an item\".")
    Part("what we get", "the item and week, under a random id. if you mark your own words as \"not an item\", those words, which can come from a chat.")
    Part("what we don't get", "your name, email or location, the rest of a message, or words other people wrote. health items and uncommon items you buy stay on this phone.")
    Part("what we do with it", "improve predictions and suggestions in the app. we never sell it, not even as totals.")
    Part("if you change your mind", "stop and delete in settings, before you remove the app. usual gaps already worked out stay. purchases are deleted after 24 months, words after 90 days.")
    PolicyLink()
}

@Composable
private fun SharingOn(app: GroceryActivity, stop: () -> Unit) {
    val sharing = app.sharing
    var history by remember { mutableStateOf(emptyList<PastPurchase>()) }
    LaunchedEffect(Unit) { app.loadPastPurchases { history = it } }
    val past = remember(history) { sharing.countPast(history) }

    Title("sharing is on")
    Note("what you share is sent a day later. what you undo isn't sent. stop and delete before you remove the app.")
    Column {
        if (sharing.pastAdded) {
            Note("past purchases added." + if (sharing.canUndoPast()) " they are sent after a day." else "")
            if (sharing.canUndoPast()) TextButton(onClick = { sharing.undoPast() }) { Text("undo") }
        } else if (past > 0) TextButton(onClick = { sharing.addPast(history) }) {
            Text("> also share $past past purchase${if (past == 1) "" else "s"} (optional)")
        }
    }
    TextButton(onClick = stop) { Text("stop and delete") }
}

@Composable
private fun SharingStopped(sharing: Sharing, undo: () -> Unit, again: () -> Unit) {
    Title("sharing is off")
    when {
        sharing.canUndoStop -> {
            Note("what you shared is about to be deleted.")
            TextButton(onClick = undo) { Text("undo") }
        }
        sharing.deleteFailed -> {
            Note("not deleted yet: no connection. wingding tries again each time you open it.")
            TextButton(onClick = { sharing.flush() }) { Text("try again") }
        }
        sharing.deleting -> Note("deleting what you shared…")
        else -> {
            Note("what you shared is deleted. usual gaps already worked out stay.")
            TextButton(onClick = again) { Text("> share again") }
        }
    }
}
