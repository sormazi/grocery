package app.grocerylist.local

import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val charcoal = Color.Black
internal val ink = Color.White
internal val mono = FontFamily.Monospace
internal val pixel = FontFamily(Font(R.font.press_start))
private val colors = darkColorScheme(primary = ink, background = charcoal, surface = charcoal, surfaceContainerHigh = Color(0xFF161616), onSurfaceVariant = Color(0xFFCCCCCC))
private val typography = Typography(
    bodyLarge = TextStyle(fontFamily = mono, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = mono, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = mono, fontSize = 14.sp)
)

private const val PURCHASED = "purchased"
private const val CONFIRM = "confirm"

private enum class Page { List, Kitchen, Settings }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GroceryScreen(app: GroceryActivity) {
    val context = LocalContext.current
    val uiPrefs = remember { context.getSharedPreferences("grocery_ui", Context.MODE_PRIVATE) }
    val entry = remember { onboardingEntry(app.walkthroughSeen, uiPrefs.getBoolean("v116WhatsNewSeen", false)) }
    var typing by remember { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var tourStep by rememberSaveable {
        mutableIntStateOf(if (entry == OnboardingEntry.Tour) TOUR_START else TOUR_CLOSED)
    }
    var showWhatsNew by rememberSaveable { mutableStateOf(entry == OnboardingEntry.WhatsNew) }
    // Only a new install gets this: anyone with a list, stores or a finished tour already knows the app.
    var setup by rememberSaveable { mutableStateOf(entry == OnboardingEntry.Tour && app.cloud.configured && !app.cloud.on &&
        !uiPrefs.getBoolean("backupNoticeSeen", false)) }
    var backupNotice by rememberSaveable { mutableStateOf(!uiPrefs.getBoolean("backupNoticeSeen", false)) }
    val tour = tourStep >= 0
    val targets = remember { mutableStateMapOf<Int, Rect>() }
    val listState = rememberLazyListState()
    val markWhatsNewSeen = {
        showWhatsNew = false
        uiPrefs.edit().putBoolean("v116WhatsNewSeen", true).apply()
    }
    val closeTour = {
        app.finishWalkthrough()
        uiPrefs.edit().putBoolean("v116WhatsNewSeen", true).apply()
        tourStep = TOUR_CLOSED
    }
    val advanceTour: () -> Unit = {
        if (tourStep >= 0) {
            val next = tourNext(tourStep, tourSteps.size)
            if (next == TOUR_CLOSED) closeTour() else tourStep = next
        }
    }
    val backTour: () -> Unit = {
        if (tourStep >= 0) {
            val previous = tourBack(tourStep)
            if (previous == TOUR_CLOSED) closeTour() else tourStep = previous
        }
    }
    fun Modifier.target(index: Int) = onGloballyPositioned { targets[index] = it.boundsInRoot() }
    BackHandler(enabled = tour && !setup) { backTour() }
    LaunchedEffect(tourStep) { if (tourStep == 0 || tourStep == 1) listState.scrollToItem(0) }
    var home by rememberSaveable { mutableStateOf(false) }
    var homeLists by rememberSaveable { mutableStateOf(false) }
    var homeBackup by rememberSaveable { mutableStateOf(false) }
    val closeNotice = {
        backupNotice = false
        uiPrefs.edit().putBoolean("backupNoticeSeen", true).apply()
    }
    var kitchen by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var showLists by rememberSaveable { mutableStateOf(false) }
    var inviteCandidate by rememberSaveable { mutableStateOf<String?>(null) }
    var joinAfterSignIn by rememberSaveable { mutableStateOf<String?>(null) }
    val household = app.household
    val directory = household.directory
    val currentList = directory.activeList
    val localOpen = app.items.count { !it.done }
    // An item that was just checked keeps its place until its line is drawn through.
    val settling = remember { mutableStateListOf<String>() }
    val (checked, active) = remember(app.items, settling.toList()) { app.items.partition { it.done && it.id !in settling } }
    val scope = rememberCoroutineScope()
    // Items that showed up while this screen was open come in on their own.
    val seen = remember { app.items.mapTo(HashSet(), Item::id) }
    val fresh = remember { HashSet<String>() }
    remember(app.items) { app.items.forEach { if (seen.add(it.id)) fresh.add(it.id) } }
    /** Where rows about to be shown come in, counted from the top. Rows that are scrolled to are not in here. */
    val arriving = remember { HashMap<String, Int>() }
    fun expect(keys: List<String>, from: Int) {
        keys.forEachIndexed { index, key -> arriving[key] = from + index }
        scope.launch { delay(1_000); arriving -= keys.toSet() }
    }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        withFrameNanos {}
        app.arrived()
    }
    val opened = remember { booleanArrayOf(false) }
    var next by remember { mutableStateOf<ListSummary?>(null) }
    LaunchedEffect(checked.isEmpty()) { if (checked.isEmpty()) expanded = false }
    val first = app.items.firstOrNull()?.id
    val shownFirst = remember { arrayOf(first) }
    // Asked for before the list is measured, so the rows glide to make room instead of jumping.
    SideEffect { if (shownFirst[0] != first) { shownFirst[0] = first; listState.requestScrollToItem(0) } }
    fun check(item: Item) {
        if (!item.done && motionOn) {
            settling += item.id
            if (checked.isEmpty()) expect(listOf(PURCHASED), 0)
            scope.launch {
                delay(COMING.toLong())
                settling -= item.id
            }
        }
        app.toggle(item)
    }
    /** The old list fades out while the sheet slides away; the other list opens once both are gone. */
    fun pick(list: ListSummary) {
        if (next != null) return
        next = list
        scope.launch {
            withTimeoutOrNull(1_000) { snapshotFlow { showLists }.first { !it } }
            if (motionOn) {
                // The restock card closes along with the sheet. Give it its last frames.
                delay(50)
                ListHandoff.shot = ListHandoff.picture(app)
            }
            household.open(list.id)
            // Only reached if the list could not be opened. Longer than open() keeps trying.
            delay(6_000)
            ListHandoff.shot = null
            next = null
        }
    }
    var showStores by rememberSaveable { mutableStateOf(false) }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var editName by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(joinAfterSignIn, household.uid) {
        val code = joinAfterSignIn ?: return@LaunchedEffect
        if (household.uid != null && !household.busy) {
            joinAfterSignIn = null
            directory.acceptInvite(code)
        }
    }
    LaunchedEffect(household.arrived) {
        household.arrived?.let { inviteCandidate = it }
        household.arrived = null
    }
    LaunchedEffect(household.invite) {
        if (household.invite.isBlank()) joinAfterSignIn = null
    }
    LaunchedEffect(app.backup.restored) { if (app.backup.restored > 0) app.reloadPersonal() }
    LaunchedEffect(app.openListSignal) {
        if (app.openListSignal > 0) {
            showStores = false
            showLists = false
            home = false
            homeLists = false
            kitchen = false
            setup = false
            tourStep = TOUR_CLOSED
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
            if (setup) {
                SetupScreen(app, Modifier.arrive(0).fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) { restored ->
                    setup = false
                    closeNotice()
                    if (restored) closeTour()
                }
                return@Surface
            }
            val page = if (home) Page.Settings else if (kitchen) Page.Kitchen else Page.List
            AnimatedContent(page, transitionSpec = { handOver() }, label = "page") { shownPage ->
            if (shownPage == Page.Settings) Box {
                Home(
                    app = app,
                    listsVisible = homeLists,
                    onListsVisibleChange = { homeLists = it },
                    backup = homeBackup,
                    onBackupChange = { homeBackup = it },
                    onClose = { home = false; homeLists = false; homeBackup = false },
                    onReplayTour = {
                        home = false
                        homeLists = false
                        markWhatsNewSeen()
                        tourStep = TOUR_START
                    },
                    onReviewInvite = { inviteCandidate = it }
                )
            } else if (shownPage == Page.Kitchen) Box {
                Kitchen(app) { kitchen = false }
            } else Box {
                // The first time, only what is new since the last screen comes in. Coming back from another page, all of it.
                val all = remember { opened[0] || app.opening == GroceryActivity.Opening.App }
                val rows = remember { all || app.opening == GroceryActivity.Opening.List }
                fun part(place: Int) = if (all) place else null
                remember { if (rows) expect(active.map(Item::id) + PURCHASED, if (all) 2 else 1) }
                LaunchedEffect(Unit) { opened[0] = true }
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)
                        .then(if (tour) Modifier.clearAndSetSemantics {} else Modifier)
                ) {
                    ListHeader(app, localOpen, { if (next == null) showLists = true },
                        Modifier.padding(top = 12.dp, bottom = 12.dp).target(TARGET_LISTS), next != null, if (rows) 0 else null)
                    Appearing(household.invite.takeIf { !tour && household.configured && it.isNotBlank() }, Modifier.arrive(part(1))) { invite ->
                        TextButton(onClick = { inviteCandidate = invite }, Modifier.padding(bottom = 12.dp)) {
                            Text("> invited to a shared list · review")
                        }
                    }
                    Appearing(Unit.takeIf { !tour && showWhatsNew }, Modifier.arrive(part(1))) {
                        NoticeBar("new in 1.16 · lists, temporary lists, invites, email sign-in",
                            onShow = { markWhatsNewSeen(); tourStep = TOUR_START },
                            onDismiss = { markWhatsNewSeen() }
                        )
                    }
                    Appearing(Unit.takeIf { !tour && !showWhatsNew && !app.historyNotice && backupNotice && app.cloud.configured && !app.cloud.on },
                        Modifier.arrive(part(1))) {
                        NoticeBar("new · back up your list with your email", onShow = { closeNotice(); home = true; homeBackup = true }, onDismiss = closeNotice)
                    }
                    val householdStatus = when {
                        household.busy -> "" // the line under the list name shows it
                        household.offline -> "offline · changes stay on this phone and sync later."
                        household.message.isNotBlank() && household.message != OTP_SENT_MESSAGE ->
                            friendlyMessage(household.message)
                        else -> ""
                    }
                    Appearing(householdStatus.takeIf { !tour && it.isNotBlank() }, Modifier.arrive(part(1))) {
                        Text(it, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(
                        Modifier.padding(bottom = 12.dp).target(TARGET_ADD).arrive(part(1)).background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(8.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(">", Modifier.padding(start = 12.dp), fontFamily = mono)
                        TextField(
                            value = draft, onValueChange = { draft = it },
                            modifier = Modifier.weight(1f).onFocusChanged { typing = it.isFocused }, placeholder = { Text("add an item") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { add() }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                            )
                        )
                        IconButton(onClick = add, modifier = Modifier.semantics { contentDescription = "Add item" }) {
                            Text("+", color = ink, fontSize = 22.sp)
                        }
                        TextButton(onClick = { focus.clearFocus(); app.dictate() },
                            enabled = !app.sending, modifier = Modifier.target(TARGET_MIC).semantics {
                                contentDescription = if (app.currentVoice == null) "Dictate items" else "Stop recording"
                            }) { Text(if (app.sending) "…" else if (app.currentVoice == null) "mic" else "stop") }
                    }
                    Appearing(Unit.takeIf { !tour && app.historyNotice }, Modifier.arrive(part(1))) {
                        Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("grocery now saves list and purchase history on this phone to predict restocks. erase it in stores.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = app::acknowledgeHistory) { Text("ok") }
                        }
                    }
                    Appearing(app.status.takeIf { it.isNotEmpty() }, Modifier.arrive(part(1))) {
                        Text(it, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    Appearing(app.nearStore.takeIf { !tour }, Modifier.arrive(part(1))) { NearStore(it, app::dismissNearStore) }
                    val listShown by animateFloatAsState(if (next == null) 1f else 0f, if (next == null) coming() else going(), label = "list")
                    LazyColumn(Modifier.weight(1f).target(TARGET_LIST).graphicsLayer { alpha = listShown }, state = listState) {
                        if (tour && tourStep == 1 && active.isEmpty()) item(key = "tour-demo") {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).target(TARGET_ITEM),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("[ ] milk · sample only", Modifier.padding(12.dp))
                            }
                            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                        }
                        if (!tour && app.review.isNotEmpty()) item {
                            Choices("> review", app.review, app::reviewItem)
                        }
                        fun androidx.compose.foundation.lazy.LazyListScope.rows(group: List<Item>) {
                            items(group, key = Item::id) { item ->
                                val place = remember { if (fresh.remove(item.id)) ALONE else arriving.remove(item.id) }
                                Column(Modifier.animateItem(fadeInSpec = null, placementSpec = gliding(), fadeOutSpec = going()).arrive(place)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(48.dp)
                                        .then(if (active.firstOrNull()?.id == item.id) Modifier.target(TARGET_ITEM) else Modifier)
                                        .toggleable(
                                        value = item.done, role = Role.Checkbox, onValueChange = { check(item) }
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
                                        ItemName(item.name, item.done,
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
                        }
                        rows(active)
                        if (checked.isNotEmpty()) {
                            item(key = PURCHASED) {
                                TextButton(onClick = {
                                    if (!expanded) expect(listOf(CONFIRM) + checked.map(Item::id), 0)
                                    expanded = !expanded
                                }, Modifier.animateItem(null, gliding(), going()).arrive(remember { arriving.remove(PURCHASED) })) { Text("> purchased (${checked.size})") }
                            }
                            if (expanded) {
                                item(key = CONFIRM) {
                                    TextButton(modifier = Modifier.animateItem(null, gliding(), going()).arrive(remember { arriving.remove(CONFIRM) }), onClick = app::confirmPurchases, enabled = !app.inventoryBusy) {
                                        Text("> confirm purchases")
                                    }
                                }
                                rows(checked)
                            }
                        }
                    }
                    val low = remember(app.suggestions, app.stock, app.items) { lowItems(app.suggestions, app.stock, app.items) }
                    val offerRestock = !tour && next == null && !currentList.temporary && !typing && draft.isEmpty() && !showStores && editId == null &&
                        !app.sending && app.currentVoice == null && app.review.isEmpty() && !app.historyNotice
                    Column(Modifier.arrive(part(3))) {
                    Appearing(low.takeIf { offerRestock && it.isNotEmpty() }) { Box(Modifier.padding(top = 12.dp)) { RestockCard(app, it) } }
                    // In a row of its own, so the buttons below never move aside for it.
                    Appearing((if (app.undoTrip) "undo" else "undo add").takeIf { next == null && (app.canUndo || app.undoTrip) }, Modifier.align(Alignment.End)) {
                        TextButton(onClick = app::undo, enabled = !app.inventoryBusy) { Text(it) }
                    }
                    FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { showStores = true }, modifier = Modifier.target(TARGET_STORES)) {
                            Text("stores")
                        }
                        TextButton(onClick = { focus.clearFocus(); kitchen = true },
                            modifier = Modifier.target(TARGET_KITCHEN)) {
                            Text("home")
                        }
                        TextButton(onClick = { focus.clearFocus(); home = true }) {
                            Text("settings")
                        }
                    }
                    }
                }
                val lastStep = remember { intArrayOf(0) }
                if (tour) lastStep[0] = tourStep.coerceIn(tourSteps.indices)
                AnimatedVisibility(tour, enter = fadeIn(gliding()), exit = fadeOut(going())) {
                    val step = if (tour) tourStep.coerceIn(tourSteps.indices) else lastStep[0]
                    Box(Modifier.fillMaxSize()) {
                        OnboardingOverlay(app, step, targets[tourSteps[step].target], closeTour, backTour, advanceTour)
                    }
                }
            }
            }
        }
        app.items.firstOrNull { it.id == editId }?.let { item ->
            AppDialog(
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
        if (showLists) {
            ListSheet(
                app = app,
                activeOpen = localOpen,
                onDismiss = { showLists = false },
                onPick = ::pick,
                onReviewInvite = { inviteCandidate = it },
                onSignIn = { home = true; homeLists = true }
            )
        }
        inviteCandidate?.let { code ->
            InviteDialog(
                code = code,
                signedIn = household.uid != null,
                configured = household.configured,
                busy = household.busy,
                onConfirm = {
                    inviteCandidate = null
                    if (tour) closeTour()
                    if (household.uid == null) {
                        joinAfterSignIn = code
                        directory.acceptInvite(code)
                        home = true
                        homeLists = true
                    } else {
                        directory.acceptInvite(code)
                    }
                },
                onLater = { inviteCandidate = null },
                onDismissInvite = {
                    inviteCandidate = null
                    joinAfterSignIn = null
                    directory.dismissInvite()
                }
            )
        }
    }
}

@Composable
private fun NoticeBar(text: String, onShow: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onShow) { Text("show") }
        TextButton(onClick = onDismiss) { Text("dismiss") }
    }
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
    AppDialog(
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
                if (Nearby.available) item { NoticeStores(app) }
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


/** The explanation comes before any permission request, as Google Play asks for background location. */
@Composable
internal fun NoticeStores(app: GroceryActivity) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Column {
        Text("notice stores automatically: ${if (app.noticing) "on" else "off"}")
        if (app.noticing) {
            if (!app.alertsEnabled || !app.preciseEnabled || !app.backgroundEnabled)
                Text("needs notifications and precise, all the time location. see store reminders below.", color = notice)
            TextButton(onClick = { app.noticeStores(false) }) { Text("> turn off") }
        } else if (!asking) TextButton(onClick = { asking = true }) { Text("> turn on") }
        if (asking && !app.noticing) {
            Text("Grocery collects your location in the background, even when the app is closed or not in use, to tell you when a store nearby may sell something on your lists.")
            Text("It sends your location, rounded to about 100 meters, and the kinds of store you need to our server, which asks Google Maps. Your items are not sent.")
            Row {
                TextButton(onClick = { asking = false; app.noticeStores(true) }) { Text("> agree") }
                TextButton(onClick = { asking = false }) { Text("> not now") }
            }
        }
        if (app.mutedStores > 0) TextButton(onClick = app::unmuteStores) { Text("> unmute ${app.mutedStores} stores") }
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
    }
}

/** Shown after opening a nearby alert. */
@Composable
private fun NearStore(store: Triple<String, String, String>, dismiss: () -> Unit) {
    val (name, text, credit) = store
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).border(1.dp, notice, RoundedCornerShape(8.dp)).padding(start = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name)
            Text(text, color = notice, style = MaterialTheme.typography.bodyMedium)
            Text(credit, fontFamily = FontFamily.SansSerif, fontSize = 12.sp)
        }
        IconButton(onClick = dismiss,
            modifier = Modifier.semantics { contentDescription = "Dismiss $name" }) { Text("×", fontSize = 20.sp) }
    }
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
    if (app.household.house != null) {
        Text("shared history · managed in settings")
        return
    }
    Text("list history")
    Text(if (app.cloud.on) "history stays on this phone and in your online backup. erasing keeps your list and home items, and the next online save replaces every older copy."
        else "history stays on this phone. erasing keeps your list and home items.")
    Text("backup files you saved keep their own copy. new activity starts a fresh history.")
    TextButton(onClick = {
        if (erase) app.eraseHistory()
        erase = !erase
    }) { Text(if (erase) "confirm erase" else "erase history") }
}

@Composable
private fun Home(
    app: GroceryActivity,
    listsVisible: Boolean,
    onListsVisibleChange: (Boolean) -> Unit,
    backup: Boolean,
    onBackupChange: (Boolean) -> Unit,
    onClose: () -> Unit,
    onReplayTour: () -> Unit,
    onReviewInvite: (String) -> Unit
) {
    BackHandler {
        when {
            listsVisible -> onListsVisibleChange(false)
            backup -> onBackupChange(false)
            else -> onClose()
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
        Row(Modifier.arrive(0), verticalAlignment = Alignment.CenterVertically) {
            Text("settings", Modifier.weight(1f), fontFamily = pixel, fontSize = 18.sp)
            TextButton(onClick = { onListsVisibleChange(!listsVisible) }) {
                Text(
                    if (listsVisible) "< settings"
                    else if (app.household.invite.isNotBlank()) "> lists · invite"
                    else "> lists"
                )
            }
            TextButton(onClick = onClose) { Text("back") }
        }
        AnimatedContent(if (listsVisible) "lists" else if (backup) "backup" else "", Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = { handOver() }, label = "settings") { part ->
            Column(Modifier.fillMaxSize().arrive(1)) {
                if (part == "lists") {
                    HouseholdScreen(app, onReviewInvite, Modifier.weight(1f))
                } else if (part == "backup") {
                    BackupScreen(app.backup, Modifier.weight(1f), online = { CloudPanel(app) }) { onBackupChange(false) }
                } else {
                    TextButton(onClick = onReplayTour) { Text("> how to use") }
                    TextButton(onClick = { onBackupChange(true) }) { Text("> backup/restore" + if (!app.cloud.on) "" else if (app.cloud.problem.isEmpty()) " · on" else " · not saving") }
                    Text("version ${BuildConfig.VERSION_NAME}", Modifier.padding(12.dp), color = muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
internal fun StockEditor(app: GroceryActivity, entry: Stock, close: () -> Unit) {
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
