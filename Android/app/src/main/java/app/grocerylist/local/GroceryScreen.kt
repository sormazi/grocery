package app.grocerylist.local

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import java.util.Locale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val charcoal = Color.Black
private val ink = Color.White
private val mono = FontFamily.Monospace
private val pixel = FontFamily(Font(R.font.press_start))
private val colors = darkColorScheme(primary = ink, background = charcoal, surface = charcoal, surfaceContainerHigh = Color(0xFF161616), onSurfaceVariant = Color(0xFFCCCCCC))
private val typography = Typography(
    bodyLarge = TextStyle(fontFamily = mono, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = mono, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = mono, fontSize = 14.sp)
)

@Composable
internal fun GroceryScreen(app: GroceryActivity) {
    var typing by remember { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var tourStep by rememberSaveable { mutableIntStateOf(if (app.walkthroughSeen) -1 else 0) }
    val tour = tourStep >= 0
    val spotlight = tourStep in tourTitles.indices
    val targets = remember { mutableStateMapOf<Int, Rect>() }
    val listState = rememberLazyListState()
    val closeTour = { app.finishWalkthrough(); tourStep = -1 }
    val advanceTour: () -> Unit = { if (tourStep == 7) closeTour() else tourStep += 1 }
    fun Modifier.target(index: Int) = onGloballyPositioned { targets[index] = it.boundsInRoot() }
    BackHandler(enabled = spotlight) { if (tourStep == 0) closeTour() else tourStep-- }
    LaunchedEffect(tourStep) { if (tourStep == 2) listState.scrollToItem(0) }
    var home by rememberSaveable { mutableStateOf(app.inviteToken != null) }
    LaunchedEffect(app.inviteToken) { if (app.inviteToken != null) home = true }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val (checked, active) = remember(app.items) { app.items.partition(Item::done) }
    LaunchedEffect(checked.isEmpty()) { if (checked.isEmpty()) expanded = false }
    LaunchedEffect(app.items.firstOrNull()?.id) { listState.scrollToItem(0) }
    var showStores by rememberSaveable { mutableStateOf(false) }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var editName by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(app.openListSignal) {
        if (app.openListSignal > 0) {
            showStores = false
            home = false
            tourStep = -1
            editId = null
        }
    }
    val focus = LocalFocusManager.current
    val add = {
        if (draft.isNotBlank()) {
            app.add(draft)
            draft = ""
            focus.clearFocus()
        }
    }

    LaunchedEffect(draft, tour) {
        if (!tour && formattedItems(draft) != null) {
            delay(450)
            add()
        }
    }
    MaterialTheme(colorScheme = colors, typography = typography) {
        Surface(Modifier.fillMaxSize()) {
            if (home) Home(app) { home = false } else Box {
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)
                        .then(if (spotlight) Modifier.clearAndSetSemantics {} else Modifier),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("grocery", Modifier.weight(1f), color = ink, fontFamily = pixel, fontSize = 18.sp)
                        Text("${app.items.count { !it.done }} open", style = MaterialTheme.typography.labelLarge)
                    }
                    Row(
                        Modifier.background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(8.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(">", Modifier.padding(start = 12.dp), fontFamily = mono)
                        TextField(
                            value = draft, onValueChange = { draft = it },
                            modifier = Modifier.weight(1f).target(0).onFocusChanged { typing = it.isFocused }, placeholder = { Text("add an item") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { add() }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                            )
                        )
                        IconButton(onClick = add, modifier = Modifier.target(4).semantics { contentDescription = "Add item" }) {
                            Text("+", color = ink, fontSize = 22.sp)
                        }
                        TextButton(onClick = { focus.clearFocus(); app.dictate() },
                            enabled = !app.sending, modifier = Modifier.target(1).semantics {
                                contentDescription = if (app.currentVoice == null) "Dictate items" else "Stop recording"
                            }) { Text(if (app.sending) "…" else if (app.currentVoice == null) "mic" else "stop") }
                    }
                    if (!tour && app.historyNotice) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("grocery now saves list and purchase history on this phone to predict restocks. erase it in stores.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = app::acknowledgeHistory) { Text("ok") }
                        }
                    }
                    if (app.status.isNotEmpty()) Text(app.status, style = MaterialTheme.typography.bodyMedium)
                    LazyColumn(Modifier.weight(1f), state = listState) {
                        if (spotlight && active.isEmpty()) item {
                            Text("[ ] milk · example", Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .target(2).padding(12.dp))
                        }
                        if (!spotlight && app.review.isNotEmpty()) item {
                            Choices("> review", app.review, app::reviewItem)
                        }
                        fun androidx.compose.foundation.lazy.LazyListScope.rows(group: List<Item>) {
                            items(group, key = Item::id) { item ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(48.dp)
                                        .then(if (active.firstOrNull()?.id == item.id) Modifier.target(2) else Modifier)
                                        .toggleable(
                                        value = item.done, role = Role.Checkbox, onValueChange = { app.toggle(item) }
                                    ).semantics {
                                        contentDescription = if (item.done) "Uncheck ${item.name}" else "Check ${item.name}"
                                    }, contentAlignment = Alignment.Center) {
                                        Text(if (item.done) "[x]" else "[ ]")
                                    }
                                    Box(
                                        Modifier.weight(1f).heightIn(min = 48.dp).clickable {
                                            editId = item.id
                                            editName = item.name
                                        },
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Text(item.name, textDecoration = if (item.done) TextDecoration.LineThrough else null,
                                            color = if (item.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                                    }
                                    IconButton(onClick = { app.delete(item) },
                                        modifier = Modifier.semantics { contentDescription = "Delete ${item.name}" }) {
                                        Text("×", fontSize = 20.sp)
                                    }
                                }
                                HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                            }
                        }
                        rows(active)
                        if (checked.isNotEmpty()) {
                            item {
                                TextButton(onClick = { expanded = !expanded }) { Text("> purchased (${checked.size})") }
                            }
                            if (expanded) {
                                item {
                                    TextButton(onClick = app::confirmPurchases, enabled = !app.inventoryBusy) {
                                        Text("> confirm purchases")
                                    }
                                }
                                rows(checked)
                            }
                        }
                    }
                    if (!tour && !typing && draft.isEmpty() && !showStores && editId == null &&
                        !app.sending && app.currentVoice == null && app.review.isEmpty() && !app.historyNotice) {
                        Restock(app)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { showStores = true }, modifier = Modifier.target(3)) { Text("stores (${app.stores.size})") }
                        TextButton(onClick = { focus.clearFocus(); home = true }) { Text("home") }
                        TextButton(onClick = { focus.clearFocus(force = true); tourStep = 0 }) { Text("how to use") }
                        if (app.canUndo || app.undoTrip) TextButton(onClick = app::undo, enabled = !app.inventoryBusy) {
                            Text(if (app.undoTrip) "undo" else "undo add")
                        }
                    }
                }
                if (spotlight) {
                    val target = targets[tourStep]?.let {
                        if (tourStep == 0) targets[4]?.let { plus ->
                            Rect(it.left, minOf(it.top, plus.top), plus.right, maxOf(it.bottom, plus.bottom))
                        } ?: it else it
                    }
                    Spotlight(tourStep, target, closeTour, { tourStep-- }, advanceTour)
                }
            }
        }
        app.items.firstOrNull { it.id == editId }?.let { item ->
            AlertDialog(
                onDismissRequest = { editId = null }, title = { Text("Edit item") },
                text = {
                    Column {
                        OutlinedTextField(editName, { editName = it }, singleLine = true, label = { Text("Item") })
                    }
                },
                confirmButton = {
                    TextButton(onClick = { app.edit(item, editName); editId = null }, enabled = editName.isNotBlank()) {
                        Text("Save")
                    }
                },
                dismissButton = { TextButton(onClick = { editId = null }) { Text("Cancel") } }
            )
        }
        if (showStores) StoreDialog(app) { showStores = false }
        if (tourStep >= 4) PermissionTour(app, tourStep, closeTour, { tourStep-- }, advanceTour)
    }
}

private val tourTitles = listOf("add an item", "dictate items", "check off a grocery", "save a store")
private val tourCaptions = listOf(
    "Type a grocery and tap + to add it.",
    "Use mic for built-in dictation. Wispr can also insert a formatted list in the item field.",
    "Tap [ ] when you pick up an item.",
    "Save a store by address or coordinates. Grocery can remind you when you arrive."
)

@Composable
private fun BoxScope.Spotlight(step: Int, target: Rect?, skip: () -> Unit, back: () -> Unit, next: () -> Unit) {
    var overlayHeight by remember { mutableIntStateOf(0) }
    val targetLow = (target?.center?.y ?: 0f) > overlayHeight / 2f
    Canvas(Modifier.matchParentSize().onSizeChanged { overlayHeight = it.height }
        .pointerInput(Unit) { detectTapGestures {} }) {
        val shade = Color.Black.copy(alpha = .77f)
        if (target == null || target.width <= 0 || target.height <= 0) drawRect(shade)
        else {
            val left = target.left.coerceIn(0f, size.width)
            val right = target.right.coerceIn(left, size.width)
            val top = target.top.coerceIn(0f, size.height)
            val bottom = target.bottom.coerceIn(top, size.height)
            drawRect(shade, size = Size(size.width, top))
            drawRect(shade, Offset(0f, bottom), Size(size.width, size.height - bottom))
            drawRect(shade, Offset(0f, top), Size(left, bottom - top))
            drawRect(shade, Offset(right, top), Size(size.width - right, bottom - top))
            drawRect(Color.White, Offset(left, top), Size(right - left, bottom - top), style = Stroke(2.dp.toPx()))
        }
    }
    Surface(
        modifier = Modifier.align(if (targetLow) Alignment.TopCenter else Alignment.BottomCenter)
            .safeDrawingPadding().padding(16.dp).widthIn(max = 440.dp).fillMaxWidth(),
        shape = RoundedCornerShape(12.dp), color = Color(0xFF161616)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${step + 1}/4 · ${tourTitles[step]}", Modifier.semantics { heading() })
            Text(tourCaptions[step])
            TourButtons(skip, back, next, step > 0)
        }
    }
}

@Composable
private fun TourButtons(skip: () -> Unit, back: () -> Unit, next: () -> Unit, canGoBack: Boolean, last: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = skip) { Text("skip") }
        if (canGoBack) TextButton(onClick = back) { Text("back") }
        TextButton(onClick = next) { Text(if (last) "finish" else "next") }
    }
}

@Composable
private fun PermissionTour(app: GroceryActivity, step: Int, skip: () -> Unit, back: () -> Unit, next: () -> Unit) {
    val title = listOf("notifications", "precise location", "background location", "test arrival alert")[step - 4]
    AlertDialog(onDismissRequest = skip, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (step) {
                4 -> {
                    Text("Show your unchecked groceries in an arrival notification.")
                    Text(if (app.alertsEnabled) "enabled" else "missing")
                    if (!app.alertsEnabled) TextButton(onClick = app::notificationSettings) { Text("allow notifications") }
                }
                5 -> {
                    Text("Precise location helps Grocery detect when you reach a saved store.")
                    Text(if (app.preciseEnabled) "enabled" else "missing")
                    if (!app.preciseEnabled) TextButton(onClick = app::preciseLocationForTour) { Text("allow precise location") }
                }
                6 -> {
                    Text("For alerts with the app closed, open Settings → Permissions → Location and choose Allow all the time.")
                    Text(if (app.backgroundEnabled) "enabled" else "missing")
                    if (!app.backgroundEnabled) TextButton(onClick = app::backgroundSettings) { Text("location settings") }
                }
                else -> {
                    Text("Tap the sample notification to open your list.")
                    TextButton(onClick = app::testArrivalAlert) { Text("Test arrival alert") }
                    Text("Optional: allow Store arrivals through Priority Do Not Disturb.")
                    TextButton(onClick = app::prioritySettings) { Text("priority dnd settings") }
                }
            }
            if (app.status.isNotEmpty()) Text(app.status)
        }
    }, confirmButton = { TourButtons(skip, back, next, true, last = step == 7) })
}

@Composable
private fun ReminderSetup(app: GroceryActivity) {
    Text("store reminders")
    Text("notifications: ${if (app.alertsEnabled) "enabled" else "missing"}")
    Text("precise location: ${if (app.preciseEnabled) "enabled" else "missing"}")
    Text("background location: ${if (app.backgroundEnabled) "enabled" else "missing"}")
    if (!app.alertsEnabled || !app.preciseEnabled) {
        TextButton(onClick = app::enableReminders) { Text("enable reminders") }
    }
    if (!app.alertsEnabled) TextButton(onClick = app::notificationSettings) { Text("notification settings") }
    if (!app.preciseEnabled || !app.backgroundEnabled) {
        Text("In Location permissions, turn on precise location and choose Allow all the time.")
        TextButton(onClick = app::backgroundSettings) { Text("location settings") }
    }
    Text("Optional: allow the Store arrivals channel through Priority Do Not Disturb.")
    TextButton(onClick = app::prioritySettings) { Text("priority dnd settings") }
}

@Composable
private fun StoreDialog(app: GroceryActivity, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var selectedLabel by rememberSaveable { mutableStateOf<String?>(null) }
    var showFinder by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    AlertDialog(
        onDismissRequest = close, title = { Text("stores (${app.stores.size})") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (app.stores.isEmpty()) item { Text("no saved stores") }
                items(app.stores, key = Store::id) { store ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(store.name, Modifier.weight(1f))
                        IconButton(onClick = { app.removeStore(store) },
                            modifier = Modifier.semantics { contentDescription = "Remove ${store.name}" }) {
                            Text("×", fontSize = 20.sp)
                        }
                    }
                }
                item {
                    app.oneTimeStore?.let { pending ->
                        Text("once · ${pending.name}")
                        TextButton(onClick = app::cancelOneTimeReminder) { Text("> cancel reminder") }
                    }
                    TextButton(onClick = {
                        showFinder = !showFinder
                        if (showFinder) app.discoverStores()
                    }) { Text(if (showFinder) "hide finder" else "find a store", fontFamily = pixel, fontSize = 10.sp) }
                    if (showFinder) StoreFinderPanel(app)
                }
                item {
                    OutlinedTextField(name, { name = it }, label = { Text("Store name") }, singleLine = true)
                    TextButton(onClick = { app.saveStore(name) }, enabled = name.isNotBlank() && !app.saving) {
                        Text("Save current location")
                    }
                    OutlinedTextField(
                        address, { address = it; selectedLabel = null; app.clearMatches() },
                        label = { Text("Street address or coordinates") }, singleLine = true,
                        enabled = !app.saving
                    )
                    TextButton(
                        onClick = {
                            keyboard?.hide()
                            focus.clearFocus(force = true)
                            selectedLabel = null
                            app.findStore(address)
                        },
                        enabled = address.isNotBlank() && !app.saving
                    ) { Text("Find address") }
                    val selected = app.matches.firstOrNull { it.label == selectedLabel }
                        ?: app.matches.singleOrNull()
                    if (app.matches.size > 1) Text("Choose a matching address.")
                    app.matches.forEach { match ->
                        TextButton(onClick = { selectedLabel = match.label }) {
                            Text(if (match == selected) "[x] ${match.label}" else "[ ] ${match.label}")
                        }
                    }
                    if (app.matches.isNotEmpty()) {
                        if (name.isBlank()) Text("Enter a store name to save this location.")
                        Button(
                            onClick = {
                                selected?.let {
                                    if (app.saveMatch(name, it)) {
                                        address = ""
                                        name = ""
                                        selectedLabel = null
                                    }
                                }
                            },
                            enabled = name.isNotBlank() && selected != null
                        ) { Text("Save store") }
                    }
                    if (app.status.isNotEmpty()) Text(app.status)
                    TextButton(onClick = app::testArrivalAlert) { Text("Test arrival alert") }
                    TextButton(onClick = app::notificationSettings) { Text("Arrival sound settings") }
                    ReminderSetup(app)
                    MemoryControls(app)
                }

            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } }
    )
}


@Composable
private fun StoreFinderPanel(app: GroceryActivity) {
    var area by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val uriHandler = LocalUriHandler.current
    OutlinedTextField(area, { area = it }, label = { Text("city or ZIP") }, singleLine = true,
        enabled = !app.discovering)
    Row {
        TextButton(onClick = {
            keyboard?.hide()
            focus.clearFocus()
            selected = null
            app.discoverStores()
        }, enabled = !app.discovering) { Text("> near me") }
        TextButton(onClick = {
            keyboard?.hide()
            focus.clearFocus()
            selected = null
            app.discoverStores(area)
        }, enabled = !app.discovering && area.isNotBlank()) { Text("> search area") }
    }
    if (app.discoveryMessage.isNotEmpty()) Text(app.discoveryMessage)
    val candidates = app.discoveryResults
    val best = candidates.maxByOrNull(NearbyStore::matches)
    val nearest = candidates.firstOrNull { it.matches > 0 }
    val picked = candidates.firstOrNull { it.store.id == selected }
    for (candidate in candidates) {
        val distance = String.format(Locale.US, "%.1f mi", candidate.meters / 1609.344)
        val hint = when {
            candidate == nearest && candidate == best -> "closest · best match"
            candidate == nearest -> "closest useful"
            candidate == best -> "best match"
            else -> ""
        }
        TextButton(onClick = { selected = candidate.store.id }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text("${if (candidate == picked) "[x]" else "[ ]"} ${candidate.store.name}")
                Text("$distance · likely ${candidate.matches}/${app.discoveryItemCount}")
                if (candidate.address.isNotEmpty()) Text(candidate.address)
                if (hint.isNotEmpty()) Text(hint)
            }
        }
        if (candidate == picked) {
            Row {
                TextButton(onClick = { if (app.saveDiscoveryStore(candidate.store)) selected = null }) {
                    Text("> save store")
                }
                TextButton(onClick = { if (app.remindOnce(candidate.store)) selected = null }) {
                    Text("> remind once")
                }
            }
        }
    }
    if (candidates.isNotEmpty()) {
        Text("Estimates only. Check with the store for stock.")
        TextButton(onClick = { uriHandler.openUri("https://www.openstreetmap.org/copyright") }) {
            Text("© OpenStreetMap contributors")
        }
    }
}

@Composable
private fun Choices(title: String, names: List<String>, choose: (String, Boolean) -> Unit) {
    Column {
        Text(title)
        names.forEach { name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f))
                TextButton(onClick = { choose(name, true) }) { Text("[+]") }
                TextButton(onClick = { choose(name, false) }) { Text("dismiss") }
            }
        }
    }
}

@Composable
private fun MemoryControls(app: GroceryActivity) {
    var erase by remember { mutableStateOf(false) }
    Text("household memory")
    Text("history stays on this phone. erasing keeps your list and home items. new activity starts a fresh history.")
    TextButton(onClick = {
        if (erase) app.eraseHistory()
        erase = !erase
    }) { Text(if (erase) "confirm erase" else "erase history") }
}

@Composable
private fun HouseholdPanel(app: GroceryActivity) {
    var email by rememberSaveable { mutableStateOf(app.signedInEmail) }
    var code by rememberSaveable { mutableStateOf("") }
    var householdName by rememberSaveable { mutableStateOf("") }
    var joinLink by rememberSaveable { mutableStateOf(app.inviteToken.orEmpty()) }
    var deleteAccount by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(app.signedInEmail) { if (app.signedInEmail.isNotEmpty()) email = app.signedInEmail }
    LaunchedEffect(app.inviteToken) { if (app.inviteToken != null) joinLink = app.inviteToken.orEmpty() }

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("account & household", fontFamily = pixel, fontSize = 10.sp)
        if (!app.cloudConfigured) {
            Text("offline use needs no account. cloud sync is not configured on this build.", style = MaterialTheme.typography.bodyMedium)
        } else if (app.signedInEmail.isBlank()) {
            OutlinedTextField(email, { email = it }, label = { Text("email address") }, singleLine = true,
                enabled = !app.cloudBusy)
            TextButton(enabled = !app.cloudBusy && email.isNotBlank(), onClick = { app.requestEmailCode(email) }) {
                Text(if (app.cloudBusy) "working…" else "send sign-in code")
            }
            if (app.codeSentTo.isNotBlank()) {
                OutlinedTextField(code, { code = it }, label = { Text("email code") }, singleLine = true,
                    enabled = !app.cloudBusy)
                TextButton(enabled = !app.cloudBusy && code.isNotBlank(), onClick = { app.verifyEmailCode(email, code) }) {
                    Text("verify code")
                }
            }
        } else {
            Text("signed in · ${app.signedInEmail}", style = MaterialTheme.typography.bodyMedium)
            Row {
                TextButton(enabled = !app.cloudBusy, onClick = app::signOutCloud) { Text("sign out") }
                TextButton(enabled = !app.cloudBusy, onClick = { deleteAccount = true }) { Text("delete account") }
            }
            val household = app.householdSummary
            if (household == null) {
                OutlinedTextField(householdName, { householdName = it }, label = { Text("household name") }, singleLine = true,
                    enabled = !app.cloudBusy)
                TextButton(enabled = !app.cloudBusy && householdName.isNotBlank(), onClick = {
                    app.createHousehold(householdName)
                    householdName = ""
                }) { Text("create household") }
                OutlinedTextField(joinLink, { joinLink = it }, label = { Text("invite link or token") }, singleLine = true,
                    enabled = !app.cloudBusy)
                TextButton(enabled = !app.cloudBusy && joinLink.isNotBlank(), onClick = { app.joinHousehold(joinLink) }) {
                    Text("join household")
                }
            } else {
                Text("household · ${household.name} · ${household.role}", style = MaterialTheme.typography.bodyMedium)
                Text("members (${household.members.size})", fontFamily = pixel, fontSize = 9.sp)
                household.members.forEach { member ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val you = member.userId == app.signedInUserId
                        Text("${if (you) "you" else member.userId.take(8)} · ${member.role}", Modifier.weight(1f))
                        if (household.role == "owner" && !you && member.role == "member") {
                            TextButton(enabled = !app.cloudBusy, onClick = { app.transferHouseholdOwnership(member.userId) }) {
                                Text("transfer")
                            }
                            TextButton(enabled = !app.cloudBusy, onClick = { app.removeHouseholdMember(member.userId) }) {
                                Text("remove")
                            }
                        }
                    }
                }
                if (household.role == "owner") {
                    TextButton(enabled = !app.cloudBusy, onClick = app::createInvite) { Text("create 7-day invite") }
                    household.invites.filter { it.revokedAt == null && it.usedAt == null }.forEach { invite ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("invite · expires ${invite.expiresAt.take(16)}", Modifier.weight(1f))
                            TextButton(enabled = !app.cloudBusy, onClick = { app.revokeHouseholdInvite(invite.id) }) { Text("revoke") }
                        }
                    }
                    if (household.members.size > 1) Text("transfer ownership before leaving.", style = MaterialTheme.typography.bodyMedium)
                    else Text("add a member and transfer ownership before leaving.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    TextButton(enabled = !app.cloudBusy, onClick = app::leaveHousehold) { Text("leave household") }
                }
                if (app.inviteLink.isNotBlank()) {
                    Text("invite link · ${app.inviteLink}", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = app::shareInvite) { Text("share invite") }
                }
                if (app.migrationPreview == null) {
                    TextButton(enabled = !app.cloudBusy, onClick = app::previewHouseholdMigration) {
                        Text("preview local-to-household merge")
                    }
                } else {
                    val preview = app.migrationPreview!!
                    Text("local ${preview.localItems} list · ${preview.localInventory} home · ${preview.purchaseEvents} purchases")
                    Text("${preview.duplicateItems} overlapping list rows · ${preview.duplicateInventory} overlapping home rows")
                    Text("matching names merge; unchecked items stay open. local history is retained.", style = MaterialTheme.typography.bodyMedium)
                    Row {
                        TextButton(enabled = !app.cloudBusy, onClick = app::confirmHouseholdMigration) { Text("confirm merge") }
                        TextButton(enabled = !app.cloudBusy, onClick = app::cancelHouseholdMigration) { Text("cancel") }
                    }
                }
                if (app.syncMessage.isNotBlank()) Text(app.syncMessage, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (app.cloudBusy) Text("syncing…", style = MaterialTheme.typography.bodyMedium)
        if (app.cloudMessage.isNotBlank()) Text(app.cloudMessage, style = MaterialTheme.typography.bodyMedium)
    }
    if (deleteAccount) {
        AlertDialog(
            onDismissRequest = { deleteAccount = false },
            title = { Text("delete cloud account?") },
            text = { Text("This permanently deletes your cloud sign-in. If you own a household, its shared data and every member's access will also be deleted; transfer ownership first to keep it. This phone's local list and history stay here.") },
            confirmButton = { TextButton(onClick = { deleteAccount = false; app.deleteCloudAccount() }) { Text("delete permanently") } },
            dismissButton = { TextButton(onClick = { deleteAccount = false }) { Text("cancel") } }
        )
    }
}

@Composable
private fun Home(app: GroceryActivity, close: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler { if (selected == null) close() else selected = null }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("home", Modifier.weight(1f), fontFamily = pixel, fontSize = 18.sp)
            TextButton(onClick = close) { Text("back") }
        }
        if (app.stock.isEmpty()) Text("confirm purchases to see them here.")
        LazyColumn {
            item {
                HouseholdPanel(app)
                HorizontalDivider(color = ink.copy(alpha = 0.12f))
            }
            for (room in rooms) {
                val group = app.stock.filter { it.room == room }
                if (group.isEmpty()) continue
                item { Text(room, Modifier.padding(vertical = 16.dp), fontFamily = pixel, fontSize = 11.sp) }
                items(group, key = Stock::id) { entry ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                        selected = if (selected == entry.id) null else entry.id
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.name, Modifier.weight(1f))
                        Text(entry.level)
                    }
                    if (selected == entry.id) StockEditor(app, entry) { selected = null }
                    if (entry.level != "have" && app.items.none { normalized(it.name) == entry.name }) {
                        TextButton(onClick = { app.restock(entry.name) }) { Text("[+] add to list") }
                    }
                    HorizontalDivider(color = ink.copy(alpha = 0.12f))
                }
            }
        }
    }
}

@Composable
private fun StockEditor(app: GroceryActivity, entry: Stock, close: () -> Unit) {
    var name by rememberSaveable(entry.id) { mutableStateOf(entry.name) }
    var room by rememberSaveable(entry.id) { mutableStateOf(entry.room) }
    var level by rememberSaveable(entry.id) { mutableStateOf(entry.level) }
    val clean = normalized(name)
    val duplicate = app.stock.any { it.id != entry.id && it.name == clean }
    if (entry.count > 0) {
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT).format(java.util.Date(entry.last))
        Text("bought ${entry.count}× · last $date", style = MaterialTheme.typography.bodyMedium)
    }
    OutlinedTextField(name, { name = it.lowercase() }, singleLine = true, isError = duplicate)
    if (duplicate) Text("already in home")
    Row {
        levels.forEach { value ->
            TextButton(onClick = { level = value }) { Text(if (level == value) "[$value]" else value) }
        }
    }
    rooms.chunked(2).forEach { pair ->
        Row {
            pair.forEach { value ->
                TextButton(onClick = { room = value }) { Text(if (room == value) "[$value]" else value) }
            }
        }
    }
    Row {
        TextButton(enabled = !duplicate && clean.isNotEmpty() && !app.inventoryBusy, onClick = {
            app.correctStock(entry, entry.copy(name = clean, room = room, level = level))
            close()
        }) { Text("> save") }
        TextButton(enabled = !app.inventoryBusy, onClick = { app.correctStock(entry, null); close() }) { Text("remove") }
    }
}

@Composable
private fun Restock(app: GroceryActivity) {
    val rows = app.suggestions.filter { row -> app.items.none { normalized(it.name) == row.name } }
    if (rows.isEmpty()) return
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(rows) {
        delay(450)
        visible = true
        delay(350)
        app.feedback(rows, "shown")
    }
    AnimatedVisibility(visible, enter = slideInVertically { it }) {
        Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
            HorizontalDivider()
            Text("> running low?", fontFamily = mono)
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable {
                    app.feedback(listOf(row), "accept")
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text("[+] " + row.name, Modifier.weight(1f))
                    Text("usually every ${row.days}d", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row {
                if (rows.size > 1) TextButton(onClick = { app.feedback(rows, "accept") }) { Text("[+] add all") }
                TextButton(onClick = { app.feedback(rows, "dismiss") }) { Text("dismiss") }
            }
        }
    }
}
