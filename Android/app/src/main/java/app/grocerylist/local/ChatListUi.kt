package app.grocerylist.local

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun ChatOffer(
    names: List<String>,
    made: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Shows what they are. Without a list yet, the button does that. */
    onLook: (() -> Unit)? = null
) {
    if (names.isEmpty()) return
    val count = "${names.size} ${if (made) "new " else ""}to buy"
    // Nobody can say yes to a number, so they are named. What does not fit is a tap away.
    val text = if (made) "to buy: ${names.joinToString()}" else count
    val action = if (made) "add" else "make a list"
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (onLook == null) Text(text, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodyMedium)
        else Box(Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled, role = Role.Button, onClickLabel = "see them", onClick = onLook), contentAlignment = Alignment.CenterStart) {
            Text("> $text", maxLines = 2, overflow = TextOverflow.Ellipsis, color = ink, style = MaterialTheme.typography.bodyMedium)
        }
        NoticeButton(action, enabled, Modifier.semantics { contentDescription = "$action, $count: ${names.joinToString()}" }, onClick)
    }
}

/** One line can name several things, and more lines can join a pick while the sheet is open. */
private val ChatPick.key get() = "${lines.first()}:${productKey(name)}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatPreview(
    picks: List<ChatPick>,
    getter: (String?) -> Adder?,
    made: Boolean,
    onRefuse: (List<ChatPick>) -> Unit,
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
            getter = getter,
            enabled = !closing,
            made = made,
            onRefuse = onRefuse,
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
    enabled: Boolean = true,
    getter: (String?) -> Adder? = { null },
    made: Boolean = false,
    onRefuse: ((List<ChatPick>) -> Unit)? = null
) {
    val untickedSaver = remember { listSaver<List<String>, String>(save = { it }, restore = { it }) }
    var unticked by rememberSaveable(stateSaver = untickedSaver) { mutableStateOf(emptyList<String>()) }
    val chosen = picks.filter { it.key !in unticked }
    val maxRowsHeight = (LocalConfiguration.current.screenHeightDp * 0.55f).dp

    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("to buy", Modifier.semantics { heading() }, fontFamily = titleFont, fontSize = 20.sp, lineHeight = 24.sp)
        Column(
            Modifier.weight(1f, fill = false).heightIn(max = maxRowsHeight).verticalScroll(rememberScrollState())
        ) {
            picks.forEach { pick ->
                val key = pick.key
                val ticked = key !in unticked
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = ticked, role = Role.Checkbox) {
                            unticked = if (ticked) (unticked + key).distinct() else unticked - key
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ItemAndGetter(getter(pick.by), Modifier.padding(vertical = 8.dp)) {
                        Text((if (ticked) "[x] " else "[ ] ") + pick.name)
                    }
                }
            }
        }
        Note("everyone on this list sees it. the chat stays.", quiet = true)
        NoticeButton(
            if (made) "add" else "make a list",
            enabled = enabled && chosen.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (enabled && chosen.isNotEmpty()) onMake(chosen)
        }
        // What was unticked is likely what is wrong. With everything ticked it is about all of them.
        if (onRefuse != null) TextButton({ onRefuse(if (chosen.size < picks.size) picks - chosen.toSet() else picks) }, enabled = enabled) {
            Text(if (chosen.size < picks.size) "> unticked aren't items" else if (picks.size == 1) "> this isn't an item" else "> these aren't items")
        }
    }
}

/** [getter] is who is getting it. It goes below a long name instead of squeezing it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemAndGetter(getter: Adder?, modifier: Modifier = Modifier, name: @Composable () -> Unit) = FlowRow(modifier) {
    name()
    if (getter != null) Row(Modifier.clearAndSetSemantics { contentDescription = getter.isGetting }, verticalAlignment = Alignment.CenterVertically) {
        Text(" · ", color = muted)
        if (getter.isYou) Text(getter.name, color = muted, maxLines = 1) else ElementTile(getter.symbol)
    }
}

/** Crossed out means bought. Until then a claimed item has a name on it. */
@Composable
internal fun ClaimedItem(name: String, done: Boolean, getter: Adder?) = ItemAndGetter(getter, Modifier.padding(vertical = 4.dp)) {
    ItemName(name, done, if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
}

/** Says what nobody is getting, once people have started to say who gets what. [getters] has one entry for each open item. */
@Composable
internal fun ToBuyHeading(getters: List<Adder?>, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    RoomHeading("to buy", Modifier.weight(1f))
    val free = getters.count { it == null }
    if (free < getters.size) Text(if (free == 0) "all taken" else "$free up for grabs", Modifier.padding(top = 10.dp),
        color = muted, style = MaterialTheme.typography.bodyMedium)
}

/** In the item's window. [getter] is who is getting it now. */
@Composable
internal fun ClaimButton(getter: Adder?, onClaim: (Boolean) -> Unit) = Column(Modifier.padding(top = 8.dp)) {
    if (getter != null) Text(if (getter.isYou) "you're getting this." else "${getter.name} is getting this.",
        color = muted, style = MaterialTheme.typography.bodyMedium)
    OutlineButton(when { getter == null -> "i'll get this"; getter.isYou -> "i can't get this"; else -> "i'll get this instead" },
        modifier = Modifier.padding(top = 8.dp)) { onClaim(getter?.isYou != true) }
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
