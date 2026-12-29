package app.grocerylist.local

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun ChatOffer(
    count: Int,
    made: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (count <= 0) return
    val text = when {
        made && count == 1 -> "1 new thing to buy"
        made -> "$count new things to buy"
        count == 1 -> "1 thing to buy"
        else -> "$count things to buy"
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodyMedium)
        NoticeButton(if (made) "add" else "make a list", enabled = enabled, onClick = onClick)
    }
}

private fun pickKey(lines: List<String>): String = lines.joinToString("\u001f") { "${it.length}:$it" }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatPreview(
    picks: List<ChatPick>,
    onMake: (List<ChatPick>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RectangleShape,
        containerColor = charcoal,
        contentColor = ink,
        dragHandle = null
    ) {
        ChatPreviewContent(
            picks = picks,
            enabled = !closing,
            onMake = { chosen ->
                if (!closing) {
                    closing = true
                    scope.launch { sheetState.hide() }.invokeOnCompletion { onMake(chosen) }
                }
            }
        )
    }
}

@Composable
internal fun ChatPreviewContent(
    picks: List<ChatPick>,
    onMake: (List<ChatPick>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val untickedSaver = remember { listSaver<List<String>, String>(save = { it }, restore = { it }) }
    var unticked by rememberSaveable(stateSaver = untickedSaver) { mutableStateOf(emptyList<String>()) }
    val chosen = picks.filter { pickKey(it.lines) !in unticked }
    val maxRowsHeight = (LocalConfiguration.current.screenHeightDp * 0.55f).dp

    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("to buy", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 16.sp)
        Column(
            Modifier.weight(1f, fill = false).heightIn(max = maxRowsHeight).verticalScroll(rememberScrollState())
        ) {
            picks.forEach { pick ->
                val key = pickKey(pick.lines)
                val ticked = key !in unticked
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = ticked, role = Role.Checkbox) {
                            unticked = if (ticked) (unticked + key).distinct() else unticked - key
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        (if (ticked) "[x] " else "[ ] ") + pick.name,
                        Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }
        Note("everyone on this list sees it. the chat stays.", quiet = true)
        NoticeButton(
            "make a list",
            enabled = enabled && chosen.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (enabled && chosen.isNotEmpty()) onMake(chosen)
        }
    }
}

@Composable
internal fun ChatLine(
    name: String,
    bought: Boolean,
    adder: Adder?,
    seen: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onEdit)
                    .semantics(mergeDescendants = true) {
                        if (bought) stateDescription = "bought"
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    ItemName(name, bought, if (bought) muted else ink)
                }
                if (adder != null) AdderBadge(adder)
                if (seen) SeenMark()
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp).semantics { contentDescription = "Delete $name" }
            ) { Text("×", fontSize = 20.sp) }
        }
        HorizontalDivider(color = ink.copy(alpha = 0.12f))
    }
}
