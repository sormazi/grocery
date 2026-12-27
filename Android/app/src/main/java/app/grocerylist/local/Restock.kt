package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Something to restock: a prediction from purchases, or a kitchen item someone marked low or out. */
internal data class LowItem(val name: String, val why: String, val nudge: Nudge? = null, val stock: Stock? = null)

internal fun lowItems(nudges: List<Nudge>, stock: List<Stock>, items: List<Item>): List<LowItem> {
    val listed = items.map { normalized(it.name) }.toSet()
    val marked = stock.filter { it.level != "have" }.sortedBy { it.level != "out" }
        .map { LowItem(it.name, if (it.level == "out") "marked as out at home." else "marked as low at home.", stock = it) }
    val known = marked.map { it.name }.toSet()
    val predicted = nudges.filter { it.name !in known }.map {
        LowItem(it.name, "you buy it about every ${dayCount(it.days)}. it has been ${it.ago}.", nudge = it)
    }
    return (predicted + marked).filter { it.name !in listed }
}

private fun dayCount(days: Int) = if (days == 1) "day" else "$days days"

internal const val RHYTHM_CELLS = 12
/** How many of the cells cover the usual gap. The rest show how far past it this item is. */
internal fun usualCells(days: Int, ago: Int): Int =
    if (ago <= days) RHYTHM_CELLS else (RHYTHM_CELLS * days / ago).coerceIn(1, RHYTHM_CELLS - 1)

@Composable
internal fun RestockCard(app: GroceryActivity, rows: List<LowItem>) {
    // The last item stays in place while the card leaves.
    var last by remember { mutableStateOf<LowItem?>(null) }
    val current = rows.firstOrNull() ?: last ?: return
    SideEffect { last = current }
    var open by rememberSaveable { mutableStateOf(false) }
    // Only an item whose card was really on screen counts as shown.
    LaunchedEffect(open, current.name) {
        if (!open || current.nudge == null) return@LaunchedEffect
        delay(800)
        app.feedback(listOf(current.nudge), "shown")
    }
    var dragged by remember { mutableFloatStateOf(0f) }
    val far = with(LocalDensity.current) { 24.dp.toPx() }
    Column(
        Modifier.fillMaxWidth()
            .background(Color(0xFF161616), RoundedCornerShape(16.dp))
            .draggable(
                rememberDraggableState { dragged += it }, Orientation.Vertical,
                onDragStarted = { dragged = 0f },
                onDragStopped = { if (dragged < -far) open = true else if (dragged > far) open = false }
            )
            .animateContentSize(gliding()).padding(horizontal = 16.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.clearAndSetSemantics {
                contentDescription = "running low: ${summary(rows)}. ${if (open) "close" else "open"} restock card"
            }
        ) {
            Box(
                Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).size(40.dp, 4.dp)
                    .background(Color(0xFF8A8A8A), RoundedCornerShape(2.dp))
            )
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (open) "probably running low" else summary(rows), Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    if (!open) "running low" else if (rows.size > 1) "${rows.size - 1} more" else "",
                    Modifier.padding(start = 8.dp),
                    color = if (open) muted else notice, style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        if (open) AnimatedContent(current, Modifier.arrive(0), transitionSpec = { handOver() }, contentKey = LowItem::name, label = "low") { current ->
            val place = remember { if (transition.currentState == transition.targetState) null else 0 }
            Column(Modifier.arrive(place).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                current.name, Modifier.semantics { heading() },
                fontFamily = pixel, fontSize = 18.sp, lineHeight = 28.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            current.nudge?.let { nudge ->
                val usual = usualCells(nudge.days, nudge.ago)
                Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(RHYTHM_CELLS) {
                        Box(Modifier.weight(1f).height(12.dp).background(if (it < usual) ink else notice, RoundedCornerShape(2.dp)))
                    }
                }
            }
            Text(current.why, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NoticeButton("add to list", modifier = Modifier.weight(1f)) {
                    if (current.nudge != null) app.feedback(listOf(current.nudge), "accept") else app.restock(current.name)
                }
                OutlineButton("still have it", current.stock == null || !app.inventoryBusy, Modifier.weight(1f)) {
                    if (current.nudge != null) app.feedback(listOf(current.nudge), "dismiss")
                    else current.stock?.let { app.correctStock(it, it.copy(level = "have")) }
                }
            }
            }
        }
    }
}

private fun summary(rows: List<LowItem>) = when (rows.size) {
    1 -> rows[0].name
    2 -> "${rows[0].name} and ${rows[1].name}"
    else -> "${rows[0].name} and ${rows.size - 1} more"
}

/** Everything the household has bought. Browsable, but never in the way. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Kitchen(app: GroceryActivity, onClose: () -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler { if (selected != null) selected = null else onClose() }
    val query = normalized(search)
    val found = app.stock.filter { query in it.name }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
        Row(Modifier.arrive(0), verticalAlignment = Alignment.CenterVertically) {
            Text("home", Modifier.weight(1f).semantics { heading() }, fontFamily = pixel, fontSize = 18.sp)
            TextButton(onClick = onClose) { Text("back") }
        }
        if (app.stock.isEmpty() && app.removedHome == null) {
            Text("check items off your list and confirm the purchase. they'll show up here.", Modifier.arrive(1))
            return@Column
        }
        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().arrive(1), singleLine = true,
            label = { Text("search ${app.stock.size} items") })
        if (found.isEmpty() && query.isNotEmpty()) Text("nothing called \"$query\".", Modifier.padding(vertical = 16.dp))
        Appearing(app.removedHome, Modifier.arrive(2)) {
            TextButton(onClick = app::undoRemoveStock, enabled = !app.inventoryBusy) { Text("undo remove ${it.name}") }
        }
        LazyColumn(Modifier.weight(1f).arrive(2)) {
            val low = found.filter { it.level != "have" }
            val groups = listOf("running low" to low) + rooms.map { room -> room to found.filter { it.room == room && it.level == "have" } }
            for ((title, group) in groups) {
                if (group.isEmpty()) continue
                item(key = title) {
                    Column(Modifier.animateItem(coming(), gliding(), going())) {
                        Text(title, Modifier.padding(top = 20.dp, bottom = 10.dp).semantics { heading() },
                            color = if (title == "running low") notice else ink, fontFamily = pixel, fontSize = 11.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            group.forEach { entry ->
                                val picked = selected == entry.id
                                Box(
                                    Modifier.heightIn(min = 48.dp)
                                        .border(if (picked) 2.dp else 1.dp, if (entry.level != "have") notice else if (picked) ink else Color(0xFF5A5A5A), RoundedCornerShape(8.dp))
                                        .clickable(role = Role.Button) { selected = if (picked) null else entry.id }
                                        .semantics { stateDescription = if (picked) "expanded" else "collapsed" }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) { Text(if (entry.level == "have") entry.name else "${entry.name}, ${entry.level}") }
                            }
                        }
                        Appearing(group.firstOrNull { it.id == selected }) { entry ->
                            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (app.items.none { normalized(it.name) == entry.name }) {
                                    NoticeButton("add to list") { app.restock(entry.name) }
                                } else Text("on your list", color = muted)
                                StockEditor(app, entry) { selected = null }
                            }
                        }
                    }
                }
            }
        }
    }
}
