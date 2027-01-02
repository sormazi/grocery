package app.grocerylist.local

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import java.util.Locale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val charcoal = Color.Black
internal val ink = Color.White
/** The phone's own font. Never name one, so a font picked by the phone's maker or its owner comes through. */
internal val bodyFont = FontFamily.Default
/** Digits of equal width, so nothing shifts when a time or a count changes. */
private const val EVEN_DIGITS = "tnum"
internal val titleFont = FontFamily(Font(R.font.courier_prime_bold))
/** The version line in settings. Screenshot tests omit it so a new version does not change the picture. */
internal var versionLine: String? = "version ${BuildConfig.VERSION_NAME}"
private val colors = darkColorScheme(primary = ink, background = charcoal, surface = charcoal, surfaceContainerHigh = Color(0xFF161616), onSurfaceVariant = Color(0xFFCCCCCC))
internal val typography = Typography(
    headlineSmall = TextStyle(fontFamily = bodyFont, fontSize = 20.sp, lineHeight = 28.sp, fontFeatureSettings = EVEN_DIGITS),
    bodyLarge = TextStyle(fontFamily = bodyFont, fontSize = 16.sp, fontFeatureSettings = EVEN_DIGITS),
    bodyMedium = TextStyle(fontFamily = bodyFont, fontSize = 14.sp, lineHeight = 20.sp, fontFeatureSettings = EVEN_DIGITS),
    bodySmall = TextStyle(fontFamily = bodyFont, fontSize = 12.sp, lineHeight = 16.sp, fontFeatureSettings = EVEN_DIGITS),
    labelLarge = TextStyle(fontFamily = bodyFont, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = EVEN_DIGITS)
)

private const val PURCHASED = "purchased"
private const val EMPTY = "empty"
private const val TO_BUY = "to buy"
private const val CHAT = "chat"

private enum class Page { Blank, Invite, Setup, List, Kitchen, Stores, Settings }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GroceryScreen(app: GroceryActivity) {
    val context = LocalContext.current
    val uiPrefs = remember { context.getSharedPreferences("grocery_ui", Context.MODE_PRIVATE) }
    var typing by remember { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    // Someone who tapped an alert came for the list. What they haven't seen waits for the next time they open the app.
    val alerted = app.openListSignal > 0
    val shownBefore = remember { uiPrefs.lessonsShown() }
    var lessons by rememberSaveable { mutableStateOf(ArrayList(lessonsDue(shownBefore))) }
    var tourUpdate by rememberSaveable { mutableStateOf(shownBefore.isNotEmpty()) }
    var tourStep by rememberSaveable { mutableIntStateOf(if (lessons.isEmpty() || alerted) TOUR_CLOSED else 0) }
    val firstVisit = rememberSaveable { !app.walkthroughSeen }
    var backupNotice by rememberSaveable { mutableStateOf(!uiPrefs.getBoolean("dailyNoticeSeen", false)) }
    // Stays until it is dismissed or the list is in use, so someone who closes the app first still finds it.
    var restoreOffer by rememberSaveable { mutableStateOf(firstVisit || uiPrefs.getBoolean("restoreOffer", false)) }
    /** Something was said this visit, so nothing else is. */
    var noticed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!firstVisit) return@LaunchedEffect
        app.finishWalkthrough()
        uiPrefs.edit().putBoolean("restoreOffer", restoreOffer).apply()
    }
    /** An invite is open. It comes before the setup and the tutorial, because it is what the person came for. */
    var reviewing by rememberSaveable { mutableStateOf(app.household.arrived != null) }
    val inviting = reviewing && app.household.invite.isNotBlank()
    val setup = app.setup != Setup.Done && !alerted
    val tour = tourStep >= 0 && !setup && !inviting
    val targets = remember { mutableStateMapOf<Lesson, Rect>() }
    val listState = rememberLazyListState()
    val closeTour = {
        tourStep = TOUR_CLOSED
        uiPrefs.edit().allLessonsShown().apply()
    }
    val advanceTour: () -> Unit = {
        if (tourStep >= 0) {
            val next = tourNext(tourStep, lessons.size)
            if (next == TOUR_CLOSED) closeTour() else tourStep = next
        }
    }
    val backTour: () -> Unit = {
        if (tourStep >= 0) {
            val previous = tourBack(tourStep)
            if (previous == TOUR_CLOSED) closeTour() else tourStep = previous
        }
    }
    fun Modifier.teaches(lesson: Lesson) = testTag(lesson.name).onGloballyPositioned { targets[lesson] = it.boundsInRoot() }
    BackHandler(enabled = tour) { backTour() }
    LaunchedEffect(tourStep) { if (tourStep >= 0) listState.scrollToItem(0) }
    var home by rememberSaveable { mutableStateOf(false) }
    /** The page inside settings, and whether the list opened it directly. */
    var homeOpen by rememberSaveable { mutableStateOf("") }
    var homeDirect by rememberSaveable { mutableStateOf(false) }
    var homeRestore by rememberSaveable { mutableStateOf(false) }
    fun openHome(page: String = "", restore: Boolean = false) {
        homeOpen = page
        homeDirect = page.isNotEmpty()
        homeRestore = restore
        home = true
    }
    var kitchen by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var showLists by rememberSaveable { mutableStateOf(false) }
    /** What the chat agreed on is being looked over before it becomes a list. */
    var previewing by rememberSaveable { mutableStateOf(false) }
    /** What signing in was for. It happens by itself once that is done. */
    var createAfterSignIn by rememberSaveable { mutableStateOf<String?>(null) }
    var createTemporary by rememberSaveable { mutableStateOf(false) }
    val household = app.household
    val directory = household.directory
    val currentList = directory.activeList
    val localOpen = app.chat.open(app.items)
    // An item that was just checked keeps its place until its line is drawn through.
    val settling = remember { mutableStateListOf<String>() }
    val (checked, active) = remember(app.items, settling.toList()) { app.items.partition { it.done && it.id !in settling } }
    val talking = remember(app.items, app.chat) { currentList.shared && app.chat.isTalk(app.items) }
    // The tutorial points at things on the plain list, so it is shown on that.
    val conversing = remember(app.items, app.chat) { currentList.shared && app.chat.isConversation(app.items) } && !tour
    val conversation = rememberLazyListState()
    // What was checked before people talked, or on an older app, is on the paper too. Messages have no checkboxes.
    val unchecked = remember(currentList.id) { mutableStateListOf<String>() }
    val paper = remember(app.items, app.chat, app.getters, app.claimHolders, app.stock, household.names, household.members, unchecked.toList()) {
        app.items.filter { it.id in app.chat.made || it.done || it.id in unchecked }.sortedBy { rooms.indexOf(app.roomOf(it.name)) }.map { PaperLine(it, household.getter(app.claimHolders[it.id]) ?: household.getter(app.getters[it.id])) }
    }
    var paperOpen by rememberSaveable { mutableStateOf(false) }
    var planPaperSaved by rememberSaveable { mutableStateOf<String?>(null) }
    var planKeptSaved by rememberSaveable { mutableStateOf("") }
    val unfolded = conversing && paperOpen && paper.isNotEmpty()
    // The items load after the phone was turned, and the paper stays open then.
    val hadPaper = remember { booleanArrayOf(false) }
    LaunchedEffect(paper.isEmpty()) { if (paper.isNotEmpty()) hadPaper[0] = true else if (hadPaper[0]) paperOpen = false }
    LaunchedEffect(unfolded) { if (!unfolded) { unchecked.clear(); app.stopListening() } }
    val paperPlace = remember(currentList.id) { PaperPlace(uiPrefs, currentList.id.orEmpty()) }
    val groups = remember(active, app.stock, app.chat, app.claimLines, talking) {
        when {
            // A conversation is read in the order it was said. Its shopping list keeps things from one room together.
            talking && app.chat.exists -> active.partition { it.id in app.chat.made }.let { (things, said) ->
                listOf(TO_BUY to things.sortedBy { rooms.indexOf(app.roomOf(it.name)) }, CHAT to said).filter { it.second.isNotEmpty() }
            }
            talking -> listOf(null to active)
            else -> grouped(active, chatIn(active.map { normalized(it.name) }) + active.filter { it.id in app.claimLines || app.chat.isSent(it.id) }.map { normalized(it.name) }, app::roomOf)
        }
    }
    /** What the list shows from the top: each room's heading, then its items. */
    val lines = remember(groups) { groups.flatMap { (room, items) -> listOfNotNull(room?.let(::roomKey)) + items.map(Item::id) } }
    val scope = rememberCoroutineScope()
    // Items that showed up while this screen was open come in on their own.
    val seen = remember { app.items.mapTo(HashSet(), Item::id) }
    val fresh = remember { HashSet<String>() }
    remember(app.items) { app.items.forEach { if (seen.add(it.id)) fresh.add(it.id) }; fresh }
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
    val seenByAll = remember(app.items, app.authors, app.chat, household.uid, household.seen) { seenItem(app.items.filter { it.id !in app.chat.made }, app.authors, household.uid, household.seen) }
    // A message and what it puts on the paper arrive together. Only the message is something to scroll to.
    val first = if (conversing) app.talk.messages.lastOrNull()?.id else app.items.firstOrNull()?.id
    val shownFirst = remember { arrayOf(first) }
    // Asked for before the list is measured, so the rows glide to make room instead of jumping.
    SideEffect {
        if (shownFirst[0] == first) return@SideEffect
        shownFirst[0] = first
        if (conversing) {
            // Your own message always shows. Someone else's does when the newest ones are on the screen already.
            if (first != null && (app.justAdded(first) || conversation.firstVisibleItemIndex <= 1)) conversation.requestScrollToItem(0)
            return@SideEffect
        }
        if (app.chat.exists) {
            // Someone else's message doesn't take the shopping list away from under a finger.
            if (first == null || !app.justAdded(first)) return@SideEffect
            if (app.items.any { it.id in app.chat.made && app.justAdded(it.id) }) return@SideEffect listState.requestScrollToItem(0)
        }
        val at = lines.indexOf(first) + if (app.review.isEmpty()) 0 else 1
        val shown = listState.layoutInfo.visibleItemsInfo
        // Somewhere in the middle it comes into view by itself. Otherwise it is brought there, under its heading.
        if (shown.isEmpty() || at <= shown.first().index || at >= shown.last().index) listState.requestScrollToItem((at - 1).coerceAtLeast(0))
    }
    val shownOpen = remember { booleanArrayOf(expanded) }
    LaunchedEffect(expanded) {
        if (shownOpen[0] == expanded) return@LaunchedEffect
        shownOpen[0] = expanded
        if (expanded) listState.reveal(PURCHASED)
    }
    val focus = LocalFocusManager.current
    val feelView = LocalView.current
    fun check(item: Item) {
        // Shopping now, not writing the list. Without the keyboard there is room for the button that ends the trip.
        focus.clearFocus()
        if (!item.done) {
            Feel.checkOff(context, feelView)
            if (motionOn) {
                settling += item.id
                if (checked.isEmpty()) expect(listOf(PURCHASED), 0)
                scope.launch {
                    delay(COMING.toLong())
                    settling -= item.id
                }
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
    val listInView = !setup && !tour && !home && !kitchen && !showStores && next == null
    LaunchedEffect(listInView, household.active, app.latest) { if (listInView) household.saw(app.latest) }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var menuMessageId by rememberSaveable { mutableStateOf<String?>(null) }
    var menuAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    var replyToId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingMessageId by rememberSaveable { mutableStateOf<String?>(null) }
    var savedDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var focusRequestCount by remember { mutableIntStateOf(0) }
    val messageFocus = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    val wasConversing = remember { booleanArrayOf(false) }
    val hadMessages = remember { booleanArrayOf(false) }
    if (app.talk.messages.isNotEmpty()) hadMessages[0] = true
    fun finishEdit() { editingMessageId = null; draft = savedDraft.orEmpty(); savedDraft = null }
    fun startEdit(msg: ChatMessage) { if (editingMessageId == null) savedDraft = draft; editingMessageId = msg.id; replyToId = null; draft = msg.text; focusRequestCount++ }
    fun startReply(msg: ChatMessage) { if (editingMessageId != null) finishEdit(); replyToId = msg.id; focusRequestCount++ }
    /** The word that opened the message, when a tap on one did. */
    var tappedWord by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(editId, menuMessageId) { if (editId == null && menuMessageId == null) tappedWord = null }
    LaunchedEffect(conversing) {
        if (conversing) {
            wasConversing[0] = true
            app.currentVoice?.let { if (!it.stopped) it.cancelled = true }
        } else if (wasConversing[0] || tour) {
            household.setTyping(false)
            wasConversing[0] = false
            menuMessageId = null; replyToId = null; if (editingMessageId != null) finishEdit()
        }
    }
    LaunchedEffect(editingMessageId, app.talk.messages) {
        if (hadMessages[0] && editingMessageId != null && app.talk.messages.none { it.id == editingMessageId }) finishEdit()
    }
    LaunchedEffect(focusRequestCount, menuMessageId, conversing) {
        if (focusRequestCount > 0 && conversing && menuMessageId == null && (replyToId != null || editingMessageId != null)) {
            // Wait until the dialog window (MessageMenu) closes and Activity window regains focus before requesting IME.
            withTimeoutOrNull(500) { snapshotFlow { windowInfo.isWindowFocused }.first { it } }
            withFrameNanos {}
            runCatching { messageFocus.requestFocus() }
            keyboard?.show()
        }
    }
    var editName by rememberSaveable { mutableStateOf("") }
    /** The account page is open for signing in, so it closes once that worked. */
    var signingIn by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(createAfterSignIn, household.uid, household.busy, home, homeOpen) {
        val onAccount = home && homeOpen == ACCOUNT
        if (household.uid == null) signingIn = onAccount
        if (household.uid == null || household.busy) return@LaunchedEffect
        val signedIn = signingIn && onAccount
        signingIn = false
        val name = createAfterSignIn
        if (name == null) {
            if (signedIn) {
                home = false
                app.say("signed in.")
            }
            return@LaunchedEffect
        }
        createAfterSignIn = null
        home = false
        directory.createList(name, createTemporary)
    }
    var signedOut by rememberSaveable { mutableStateOf(household.uid == null) }
    LaunchedEffect(household.uid, household.busy) {
        val cloud = app.cloud
        if (household.uid == null) signedOut = true
        if (household.uid == null || household.busy || !cloud.configured) return@LaunchedEffect
        // Signed in just now with backup picked on the form, or an earlier try that was cut off.
        if (signedOut && !cloud.wanted && !cloud.restoring && cloud.daily || cloud.starting && !cloud.needsPhrase) cloud.enable()
        signedOut = false
    }
    LaunchedEffect(household.arrived) {
        if (household.arrived != null) reviewing = true
        household.arrived = null
    }
    var restoredSeen by rememberSaveable { mutableIntStateOf(app.backup.restored) }
    LaunchedEffect(app.backup.restored) {
        if (app.backup.restored == 0) return@LaunchedEffect
        val message = app.backup.message
        app.reloadPersonal()
        if (app.backup.brought) { app.backup.brought = false; household.run("status") }
        if (restoredSeen == app.backup.restored) return@LaunchedEffect
        restoredSeen = app.backup.restored
        home = false
        app.say(if (currentList.id == null) message else "$message in your personal list")
    }
    // Once there is a list, a restore is in settings and no longer worth a line here.
    LaunchedEffect(app.items.isEmpty(), app.stock.isEmpty()) {
        if (restoreOffer && (app.items.isNotEmpty() || app.stock.isNotEmpty())) {
            restoreOffer = false
            uiPrefs.edit().remove("restoreOffer").apply()
        }
    }
    LaunchedEffect(app.openListSignal) {
        if (app.openListSignal > 0) {
            showStores = false
            showLists = false
            home = false
            kitchen = false
            tourStep = TOUR_CLOSED
            editId = null
            menuMessageId = null
            replyToId = null
            if (editingMessageId != null) finishEdit()
        }
    }
    val receiveTracker = remember(currentList.id) { ReceiveSoundTracker() }
    LaunchedEffect(household.liveFrom, app.talk.messages, conversing, household.uid) {
        if (conversing && receiveTracker.shouldPlay(household.liveFrom, app.talk.messages, household.uid)) {
            Feel.receive(context, feelView)
        }
    }
    val add = {
        if (conversing) {
            val editing = editingMessageId?.let { id -> app.talk.messages.firstOrNull { it.id == id } }
            if (editing != null) {
                if (typed(draft) == editing.text || app.talk.edit(editing, draft)) finishEdit()
            } else {
                val reply = replyToId?.let { id -> app.talk.messages.firstOrNull { it.id == id } }
                if (app.talk.send(draft, reply)) {
                    Feel.send(context, feelView)
                    household.setTyping(false)
                    draft = ""
                    replyToId = null
                }
            }
        } else if (draft.isNotBlank()) {
            app.add(draft)
            draft = ""
        } else focus.clearFocus()
    }

    LaunchedEffect(draft, tour, conversing, editingMessageId) {
        if (!tour && !conversing && editingMessageId == null && formattedItems(draft) != null) {
            delay(450)
            add()
        }
    }
    MaterialTheme(colorScheme = colors, typography = typography) {
        Surface(Modifier.fillMaxSize()) {
            val page = if (inviting) Page.Invite else if (setup && app.seekingInvite) Page.Blank else if (setup) Page.Setup else if (home) Page.Settings else if (kitchen) Page.Kitchen else if (showStores) Page.Stores else Page.List
            app.plans.noteFx("page=$page setup=$setup inviting=$inviting home=$home kitchen=$kitchen stores=$showStores seeking=${app.seekingInvite}")
            AnimatedContent(page, transitionSpec = { handOver() }, label = "page") { shownPage ->
            if (shownPage == Page.Blank) Box(Modifier.fillMaxSize())
            else if (shownPage == Page.Invite) Box {
                InviteScreen(app) { reviewing = false }
            } else if (shownPage == Page.Setup) Box {
                SetupScreen(app)
            } else if (shownPage == Page.Settings) Box {
                Home(
                    app = app, open = homeOpen, onOpen = { homeOpen = it }, direct = homeDirect, restore = homeRestore,
                    reason = if (createAfterSignIn != null) "sign in to share \"$createAfterSignIn\"." else "",
                    onClose = { home = false; createAfterSignIn = null },
                    onReplayTour = {
                        home = false
                        lessons = ArrayList(Lesson.entries)
                        tourUpdate = false
                        tourStep = 0
                    }
                )
            } else if (shownPage == Page.Kitchen) Box {
                Kitchen(app) { kitchen = false }
            } else if (shownPage == Page.Stores) Box {
                StoresScreen(app) { showStores = false }
            } else Box {
                // The first time, only what is new since the last screen comes in. Coming back from another page, all of it.
                val all = remember { opened[0] || app.opening == GroceryActivity.Opening.App }
                val rows = remember { all || app.opening == GroceryActivity.Opening.List }
                fun part(place: Int) = if (all) place else null
                remember { if (rows) expect(lines + PURCHASED, if (all) 2 else 1); rows }
                LaunchedEffect(Unit) { opened[0] = true }
                Column(
                    Modifier.pageFrame()
                        .then(if (tour || unfolded) Modifier.clearAndSetSemantics {} else Modifier)
                ) {
                    ListHeader(app, localOpen, { if (next == null) showLists = true },
                        Modifier.padding(top = 12.dp, bottom = 12.dp).teaches(Lesson.Lists), next != null, if (rows) 0 else null)
                    Appearing(household.invite.takeIf { !tour && household.configured && it.isNotBlank() }, Modifier.arrive(part(1))) {
                        TextButton(onClick = { reviewing = true }, Modifier.padding(bottom = 12.dp)) {
                            Text("> invited to a list · review", color = notice)
                        }
                    }
                    val householdStatus = when {
                        household.busy -> "" // the line under the list name shows it
                        household.offline -> "offline · changes sync later."
                        household.message.isNotBlank() && household.message != OTP_SENT_MESSAGE && household.message != SIGN_IN_TO_JOIN ->
                            friendlyMessage(household.message)
                        else -> ""
                    }
                    Appearing(householdStatus.takeIf { !tour && it.isNotBlank() }, Modifier.arrive(part(1))) {
                        Text(it, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    val said = when {
                        // On a small screen with large text it would push the box being typed in behind the keyboard.
                        // In the store the list needs the room, and nothing else is worth saying.
                        checked.isNotEmpty() -> null
                        tour || typing || noticed || householdStatus.isNotBlank() || app.nearStore != null || household.invite.isNotBlank() -> null
                        restoreOffer && app.items.isEmpty() && app.stock.isEmpty() && (!app.cloud.on || app.cloud.older) -> Notice.Restore
                        app.cloud.needsPhrase -> Notice.Phrase
                        app.historyNotice && app.stock.isNotEmpty() -> Notice.History
                        app.sharing.asking -> Notice.Sharing
                        !firstVisit && backupNotice && app.items.isNotEmpty() && app.cloud.configured && !app.cloud.on && !app.cloud.starting -> Notice.Backup
                        else -> null
                    }
                    fun heard(about: Notice) {
                        noticed = true
                        when (about) {
                            Notice.Restore -> { restoreOffer = false; uiPrefs.edit().remove("restoreOffer").apply() }
                            Notice.History -> app.acknowledgeHistory()
                            Notice.Sharing, Notice.Phrase -> {}
                            Notice.Backup -> { backupNotice = false; uiPrefs.edit().putBoolean("dailyNoticeSeen", true).apply() }
                        }
                    }
                    Appearing(said, Modifier.arrive(part(1))) { about ->
                        NoticeBar(about, onShow = {
                            // Looking at restore and coming back should still find it here.
                            if (about != Notice.Restore) heard(about)
                            when (about) {
                                Notice.Restore -> openHome(BACKUP, restore = true)
                                Notice.Sharing -> openHome(SHARING)
                                Notice.Backup, Notice.Phrase -> openHome(BACKUP)
                                Notice.History -> {}
                            }
                        }, onDismiss = { heard(about); if (about == Notice.Sharing) app.leaveSharing() })
                    }
                    Appearing(app.nearStore.takeIf { !tour }, Modifier.arrive(part(1))) { NearStore(it, app::dismissNearStore) }
                    val listShown by animateFloatAsState(if (next == null) 1f else 0f, if (next == null) coming() else going(), label = "list")
                    val density = LocalDensity.current
                    val imeOpen = WindowInsets.isImeVisible
                    val imePx = WindowInsets.ime.getBottom(density)
                    val screenPx = with(density) { LocalConfiguration.current.screenHeightDp.dp.roundToPx() }
                    val oneMsgPx = with(density) { (72.dp * density.fontScale).roundToPx() }
                    // Hide floating paper and offers above the box when typing with keyboard leaves no room for one whole message.
                    val cramped = conversing && (typing || draft.isNotEmpty()) && imeOpen &&
                        (screenPx - imePx - with(density) { 280.dp.roundToPx() }) < oneMsgPx
                    if (conversing && app.review.isNotEmpty()) Choices("did you mean", app.review, app::reviewItem)
                    Box(Modifier.weight(1f).teaches(Lesson.Chat)) {
                    if (conversing) {
                        val linked = remember(app.items, app.chat, app.authors, household.names, household.members, seenByAll) {
                            app.chat.messages(app.items, { household.adder(app.authors[it]?.by) }, seenByAll).associateBy(Message::id)
                        }
                        Conversation(
                            planPiece = { message ->
                                app.plans.view(message)?.let { view ->
                                    PlanMessagePiece(view, onPick = { app.plans.openPaper(message) }, onSeeList = { paperOpen = true })
                                }
                            },
                            planWords = { message -> app.plans.view(message)?.let { takenLine(it.count) } },
                            messages = app.talk.messages,
                            linked = linked,
                            me = household.uid,
                            by = household::adder,
                            seenId = seenByAll,
                            firstUnread = app.talk.firstUnread,
                            unread = app.talk.unread,
                            deleted = app.talk.deleted,
                            state = conversation,
                            onOpen = { msg, bounds -> menuMessageId = msg.id; menuAnchorBounds = bounds },
                            onReply = ::startReply,
                            onReact = app.talk::react,
                            onCopy = {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("message", it.text))
                                app.say("copied.")
                            },
                            onEdit = ::startEdit,
                            onDelete = app.talk::delete,
                            onUndoDelete = app.talk::undoDelete,
                            onWord = { id, word, bounds ->
                                // A word we don't know is only a suggestion in the message's window: "takis" and "broke" look the same from here.
                                if (word.on) app.takeOff(word.name, id) else if (word.known) app.putOn(word.name, id)
                                else { tappedWord = word.name; menuMessageId = id; menuAnchorBounds = bounds }
                            },
                            canEdit = app.talk::canEdit,
                            canDelete = app.talk::canDelete,
                            showInlineUndo = false,
                            modifier = Modifier.graphicsLayer { alpha = listShown }
                        ) { id -> remember { if (fresh.remove(id)) ALONE else null } }
                        val swingGate = remember(currentList.id) { PaperSwingGate() }
                        LaunchedEffect(unfolded, app.talk.messages) {
                            if (unfolded) swingGate.markHandled(app.talk.messages)
                        }
                        if (paper.isNotEmpty() && next == null && !unfolded && !cramped) FloatingPaper(currentList.name, paper, paperPlace, { focus.clearFocus(); paperOpen = true }, messages = app.talk.messages, swingGate = swingGate)
                    } else LazyColumn(Modifier.fillMaxSize().teaches(Lesson.Restock).graphicsLayer { alpha = listShown }, state = listState) {
                        if (tour && lessons.getOrNull(tourStep) == Lesson.Check && active.isEmpty()) item(key = "tour-demo") {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).teaches(Lesson.Check),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DrawnBox(false, Modifier.padding(start = 12.dp))
                                Text("milk · example", Modifier.padding(12.dp))
                            }
                            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                        }
                        if (!tour && app.review.isNotEmpty()) item {
                            Choices("did you mean", app.review, app::reviewItem)
                        }
                        fun androidx.compose.foundation.lazy.LazyListScope.rows(group: List<Item>) {
                            items(group, key = Item::id) { item ->
                                val place = remember { if (fresh.remove(item.id)) ALONE else arriving.remove(item.id) }
                                Column(Modifier.animateItem(fadeInSpec = null, placementSpec = gliding(), fadeOutSpec = going()).arrive(place)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                        .then(if (groups.firstOrNull()?.second?.firstOrNull()?.id == item.id) Modifier.teaches(Lesson.Check) else Modifier)
                                        .toggleable(
                                        value = item.done, role = Role.Checkbox, onValueChange = { check(item) }
                                    ).semantics {
                                        contentDescription = if (item.done) "Uncheck ${item.name}" else "Check ${item.name}"
                                    }.padding(end = 8.dp), contentAlignment = Alignment.Center) {
                                        DrawnBox(item.done)
                                    }
                                    Row(
                                        Modifier.weight(1f).heightIn(min = 48.dp).clickable {
                                            editId = item.id
                                            editName = item.name
                                        },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.weight(1f)) {
                                            // In a chat a name after a line would read as who said it.
                                            ClaimedItem(item.name, item.done, if (talking && !app.chat.exists) null else (household.getter(app.claimHolders[item.id]) ?: household.getter(app.getters[item.id])))
                                        }
                                        // Whoever made the list from the chat isn't who asked for the item.
                                        // Someone who adds what they get themselves has one box, not two.
                                        if (item.id !in app.chat.made && (app.getters[item.id] != app.authors[item.id]?.by || talking && !app.chat.exists)) household.adder(app.authors[item.id]?.by)?.let { AdderBadge(it) }
                                        AnimatedVisibility(item.id == seenByAll, enter = fadeIn(coming()), exit = fadeOut(going())) { SeenMark() }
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
                        for ((room, items) in groups) {
                            if (room != null) item(key = roomKey(room)) {
                                val moving = Modifier.animateItem(coming(), gliding(), going()).arrive(remember { arriving.remove(roomKey(room)) })
                                if (room == TO_BUY) ToBuyHeading(items.map { household.getter(app.claimHolders[it.id]) ?: household.getter(app.getters[it.id]) }, moving) else RoomHeading(room, moving)
                            }
                            if (room == CHAT) items(items, key = Item::id) { line ->
                                val place = remember { if (fresh.remove(line.id)) ALONE else arriving.remove(line.id) }
                                ChatLine(line.name, app.chat.isBought(line.id, app.items), household.adder(app.authors[line.id]?.by), line.id == seenByAll,
                                    onEdit = { editId = line.id; editName = line.name }, onDelete = { app.delete(line) },
                                    Modifier.animateItem(null, gliding(), going()).arrive(place))
                            } else rows(items)
                        }
                        if (!tour && active.isEmpty() && app.review.isEmpty()) item(key = EMPTY) {
                            Text(
                                if (checked.isEmpty()) "nothing here yet."
                                else "all checked off. tap done shopping.",
                                Modifier.animateItem(coming(), gliding(), going()).padding(vertical = 16.dp),
                                color = muted, style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (checked.isNotEmpty()) {
                            item(key = PURCHASED) {
                                Fold("purchased (${checked.size})", expanded,
                                    Modifier.animateItem(null, gliding(), going()).arrive(remember { arriving.remove(PURCHASED) })) {
                                    if (!expanded) expect(checked.map(Item::id), 0)
                                    expanded = !expanded
                                }
                            }
                            if (expanded) rows(checked)
                        }
                    }
                    }
                    val low = remember(app.suggestions, app.stock, app.items, app.copied) { lowItems(app.suggestions, app.stock.filterNot { it.id in app.copied }, app.items) }
                    // Restocking waits until the trip is over: one main action at a time.
                    val shopping = !tour && !conversing && next == null && checked.isNotEmpty() && !WindowInsets.isImeVisible
                    val offerRestock = !tour && !cramped && next == null && checked.isEmpty() && !currentList.temporary && !typing && draft.isEmpty() && !showStores && editId == null &&
                        !app.sending && app.currentVoice == null && app.review.isEmpty()
                    // The box keeps its focus after something is sent, so only words in it count as typing.
                    val offerChat = !tour && !cramped && next == null && (checked.isEmpty() || conversing) && draft.isEmpty() && editId == null && !app.sending &&
                        app.currentVoice == null && app.review.isEmpty() && app.status.isEmpty()
                    Column(Modifier.arrive(part(3))) {
                    Appearing(app.chatPicks.takeIf { offerChat && it.isNotEmpty() }) { picks ->
                        ChatOffer(picks.map(ChatPick::name), app.chat.exists || conversing, !app.inventoryBusy, { if (app.chat.exists || conversing) app.makeList(picks) else previewing = true },
                            Modifier.padding(top = 12.dp), onLook = { previewing = true }.takeIf { app.chat.exists || conversing })
                    }
                    Appearing(low.takeIf { offerRestock && app.chatPicks.isEmpty() && it.isNotEmpty() }) { Box(Modifier.padding(top = 12.dp)) { RestockCard(app, it) } }
                    Appearing((if (app.listening) AUDIO_NOTE else app.status.ifEmpty { if (draft.isEmpty()) app.moved else "" }).takeIf { it.isNotEmpty() }) {
                        Text(it, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                    }
                    // In a conversation, one shared undo bar sits 12 dp above the box for every undo (never two at once).
                    if (conversing) {
                        val undoState: Pair<String, () -> Unit>? = when {
                            app.talk.deleted != null -> MESSAGE_DELETED to app.talk::undoDelete
                            app.undoLabel != null && next == null && draft.isEmpty() -> {
                                val text = app.status.takeIf { it.isNotEmpty() && !app.listening } ?: app.undoLabel!!
                                text to app::undo
                            }
                            else -> null
                        }
                        Appearing(undoState) { (msg, act) ->
                            ConversationUndoBar(msg, act)
                        }
                    } else {
                        Appearing(app.undoLabel?.takeIf { next == null && draft.isEmpty() }, Modifier.align(Alignment.End)) {
                            TextButton(onClick = app::undo, enabled = !app.inventoryBusy) { Text(it) }
                        }
                    }
                    Appearing(Unit.takeIf { shopping }) {
                        NoticeButton("done shopping", !app.inventoryBusy, Modifier.padding(top = 12.dp).fillMaxWidth(), app::confirmPurchases)
                    }
                    val known = remember(app.stock, app.copied) { app.stock.filterNot { it.id in app.copied }.withoutChat() }
                    val offers = remember(draft, known, app.items, currentList.temporary) {
                        if (currentList.temporary) emptyList() else completions(draft, known, app.items)
                    }
                    Appearing(offers.takeIf { !conversing && it.isNotEmpty() }) { words ->
                        Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            words.forEach { OutlineButton(it, modifier = Modifier.semantics { contentDescription = "Add $it" }) { app.add(it); draft = "" } }
                        }
                    }
                    if (conversing) {
                        // The plan offer waits while an undo can still take back what was just sent.
                        val undoShowing = app.talk.deleted != null || (app.undoLabel != null && next == null && draft.isEmpty())
                        val planLine = remember(app.plans.draft, app.plans.offerTick, app.talk.messages, app.items, app.chat, household.uid) { app.plans.line() }
                        Appearing(planLine.takeIf { it != null && !undoShowing && next == null && !cramped }) { line ->
                            PlanLineBar(line, app)
                        }
                    }
                    if (conversing) {
                        val replyTo = replyToId?.let { id -> app.talk.messages.firstOrNull { it.id == id } }
                        val editingMessage = editingMessageId?.let { id -> app.talk.messages.firstOrNull { it.id == id } }
                        val replyAuthor = replyTo?.let {
                            if (it.by != null && it.by == household.uid) "you"
                            else it.by?.let { by -> household.adder(by)?.name } ?: "member"
                        }
                        MessageBox(
                            value = draft,
                            onValueChange = {
                                draft = it
                                household.setTyping(it.isNotEmpty())
                            },
                            onSend = add,
                            modifier = Modifier.teaches(Lesson.Add),
                            replyingTo = replyTo?.text,
                            replyAuthor = replyAuthor,
                            onCancelReply = { replyToId = null },
                            editing = editingMessage != null,
                            onCancelEdit = ::finishEdit,
                            onFocusChange = { typing = it },
                            focusRequester = messageFocus
                        )
                    } else Row(
                        Modifier.padding(top = 12.dp).teaches(Lesson.Add).background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(8.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(">", Modifier.padding(start = 12.dp), fontFamily = bodyFont)
                        TextField(
                            value = draft, onValueChange = { draft = it },
                            modifier = Modifier.weight(1f).onFocusChanged { typing = it.isFocused }, placeholder = { Text("add an item", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { add() }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                            )
                        )
                        IconButton(onClick = add, enabled = draft.isNotBlank(), modifier = Modifier.semantics { contentDescription = "Add item" }) {
                            Text("+", fontSize = 22.sp)
                        }
                        TextButton(onClick = { focus.clearFocus(); app.dictate() },
                            enabled = !app.sending, modifier = Modifier.teaches(Lesson.Speak).semantics {
                                contentDescription = if (app.sending) "Adding what you said" else if (app.currentVoice == null) "Dictate items" else "Stop recording"
                            }) { Text(if (app.sending) "…" else if (app.currentVoice == null) "mic" else "stop") }
                    }
                    // In a conversation they are behind the list's name, so the messages get the room.
                    if (conversing) Spacer(Modifier.height(12.dp))
                    else FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { focus.clearFocus(); showStores = true }, modifier = Modifier.teaches(Lesson.Stores)) {
                            Text("stores")
                        }
                        TextButton(onClick = { focus.clearFocus(); kitchen = true },
                            modifier = Modifier.teaches(Lesson.Home)) {
                            Text("home")
                        }
                        TextButton(onClick = { focus.clearFocus(); openHome() }, modifier = Modifier.teaches(Lesson.Settings)) {
                            Text("settings")
                        }
                    }
                    }
                }
                if (unfolded) OpenPaper(
                    currentList.name, paper, !app.inventoryBusy, app.undoLabel, { if (it.done && it.id !in app.chat.made) unchecked += it.id; check(it) }, { editId = it.id; editName = it.name }, app::undo,
                    onDone = { paperOpen = false; app.confirmPurchases() }, onClose = { paperOpen = false }, Modifier.safeDrawingPadding(),
                    voice = PaperVoice(if (app.listening) AUDIO_NOTE else app.status, app.currentVoice != null, app.sending, app.review, app::dictate, app::reviewItem)
                )
                val lastStep = remember { intArrayOf(0) }
                if (tour) lastStep[0] = tourStep.coerceIn(lessons.indices)
                AnimatedVisibility(tour, enter = fadeIn(gliding()), exit = fadeOut(going())) {
                    val step = if (tour) tourStep.coerceIn(lessons.indices) else lastStep[0]
                    Box(Modifier.fillMaxSize()) {
                        OnboardingOverlay(lessons, tourUpdate, step, targets[lessons[step]], closeTour, backTour, advanceTour)
                    }
                }
            }
            }
        }
        if (conversing) app.talk.messages.firstOrNull { it.id == menuMessageId }?.let { message ->
            val authorName = if (message.by != null && message.by == household.uid) "you"
                else message.by?.let { household.adder(it)?.name } ?: "member"
            val myReaction = household.uid?.let { message.reactions[it] }
            val alreadyListed = app.chat.made.any { (id, from) -> message.id in from && (id in app.chat.bought || app.items.any { it.id == id }) }
            val putNames = remember(message.id, message.text, tappedWord, alreadyListed) {
                if (tappedWord != null) listOf(tappedWord!!)
                else if (!alreadyListed) namedIn(message.text)
                else emptyList()
            }
            val quoted = message.re?.let { ref ->
                val target = app.talk.messages.firstOrNull { it.id == ref }
                if (target == null) null to MESSAGE_DELETED
                else {
                    val targetMine = target.by != null && target.by == household.uid
                    (if (targetMine) "you" else target.by?.let { household.adder(it)?.name } ?: "member") to target.text
                }
            }
            MessageMenu(
                message = message,
                authorName = authorName,
                myReaction = myReaction,
                canEdit = app.talk.canEdit(message),
                canDelete = app.talk.canDelete(message),
                onReact = { emoji -> app.talk.react(message, emoji) },
                onReply = { startReply(message) },
                onCopy = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("message", message.text))
                    app.say("copied.")
                },
                onEdit = { if (app.plans.canChange(message)) app.plans.startChange(message) else startEdit(message) },
                onDelete = { app.talk.delete(message) },
                onDismiss = { menuMessageId = null },
                putOnListLabel = putNames.takeIf { it.isNotEmpty() }?.let { "put on the list: ${it.joinToString()}" },
                onPutOnList = putNames.takeIf { it.isNotEmpty() }?.let { names ->
                    { app.makeList(names.map { ChatPick(it, listOf(message.id)) }) }
                },
                mine = message.by != null && message.by == household.uid,
                anchorBounds = menuAnchorBounds,
                quoted = quoted,
                editLabel = if (app.plans.canChange(message)) "change" else "edit"
            )
        }
        app.items.firstOrNull { it.id == editId }?.let { item ->
            val message = conversing && item.id !in app.chat.made && !item.done && item.id !in unchecked
            // What someone else said stays theirs.
            val theirs = message && app.authors[item.id]?.by.let { it != null && it != household.uid }
            AppDialog(
                onDismissRequest = { editId = null }, title = { Text(if (message) "message" else "edit item") },
                text = {
                    Column {
                        if (theirs) Text(item.name)
                        else OutlinedTextField(editName, { editName = it }, singleLine = true, label = { Text(if (message) "message" else "item") })
                        if (message && !item.done && (tappedWord != null || app.chat.made.none { (id, from) -> item.id in from && (id in app.chat.bought || app.items.any { it.id == id }) })) {
                            val names = remember(item.name, tappedWord) { tappedWord?.let(::listOf) ?: namedIn(item.name) }
                            // It says what goes on, since that can be less than what was said. A rewording is saved first.
                            if (names.isNotEmpty()) TextButton(onClick = { app.makeList(names.map { ChatPick(it, listOf(item.id)) }); editId = null }, enabled = theirs || editName == item.name) {
                                Text("> put on the list: ${names.joinToString()}")
                            }
                        }
                        if (conversing) TextButton(onClick = { app.delete(item); editId = null }) { Text(if (message) "> delete" else "> take off the list") }
                        val added = app.authors[item.id]
                        val about = household.adder(added?.by)?.let { "added by ${it.name}" }
                            ?: added?.takeIf { it.by == household.uid }?.let { household.seen?.line(it.seq, household.names) }
                        about?.let { Text(it, Modifier.padding(top = 8.dp), color = muted, style = MaterialTheme.typography.bodyMedium) }
                        val claimable = if (app.chat.exists) item.id in app.chat.made else item.id !in app.claimLines && !isChat(item.name)
                        if (currentList.shared && household.uid != null && claimable && !item.done)
                            ClaimButton(household.getter(app.claimHolders[item.id]) ?: household.getter(app.getters[item.id])) { app.claim(item, it); editId = null }
                    }
                },
                confirmButton = {
                    if (theirs) TextButton(onClick = { editId = null }) { Text("close") }
                    else TextButton(onClick = { app.edit(item, editName); editId = null }, enabled = editName.isNotBlank()) {
                        Text("save")
                    }
                },
                dismissButton = if (theirs) null else ({ TextButton(onClick = { editId = null }) { Text("cancel") } })
            )
        }
        // Someone else may have made the list while this was open.
        if (previewing) {
            if (app.chatPicks.isEmpty()) LaunchedEffect(Unit) { previewing = false }
            else ChatPreview(app.chatPicks, household::getter, app.chat.exists || conversing, app::notItems, onMake = { previewing = false; app.makeList(it) }, onDismiss = { previewing = false })
        }
        if (app.plans.questions && app.plans.shown()) PlanQuestions(
            app,
            initial = app.plans.changingMessage()?.plan?.let { MealDraft(it.what, it.people, it.at, emptyList()) } ?: app.plans.draft.takeIf { app.plans.changing },
            offer = app.plans.pendingOffer.takeIf { !app.plans.changing },
            onFinish = { draftIt, what, people, at -> app.plans.finishQuestions(draftIt, what, people, at) },
            saving = app.plans.changingId != null
        )
        // The list loads after the phone was turned; the paper comes back once it is a conversation again.
        // restorePaper says nothing while the plan cannot be shown, so the effect runs again when what it waits on arrives.
        LaunchedEffect(planPaperSaved, conversing, app.household.house, app.items) {
            app.plans.noteFx("fx saved=$planPaperSaved conv=$conversing house=${app.household.house} items=${app.items.size} shown=${app.plans.shown()} paper=${app.plans.paperId}")
            if (app.plans.paperId == null && planPaperSaved != null && app.plans.shown())
                app.plans.restorePaper(planPaperSaved!!, planKeptSaved.split(",").filter { it.isNotEmpty() })
        }
        LaunchedEffect(app.plans.paperId, app.plans.keptOpen) {
            if (app.plans.paperId != null) {
                planPaperSaved = app.plans.paperId
                planKeptSaved = app.plans.keptOpen.joinToString(",")
            }
        }
        val planPaper = app.plans.paperId?.let { id -> app.talk.messages.firstOrNull { it.id == id } }?.let { app.plans.view(it) }
        if (planPaper != null && conversing) PlanChatPaper(
            planPaper, app.plans.keptOpen,
            onClaim = { app.claim(it, true) },
            onCheck = { app.toggle(it) },
            onMore = { editId = it.id; editName = it.name },
            onAdd = app.plans::addFromPaper,
            onClose = { app.plans.closePaper(); planPaperSaved = null; planKeptSaved = "" }
        )
        app.plans.draft?.takeIf { it.showing && conversing && app.plans.shown() }?.let { planDraft ->
            PlanPaper(app, planDraft, onChange = app.plans::change, onClose = app.plans::closeDraft)
        }
        if (showLists) {
            ListSheet(
                app = app,
                activeOpen = localOpen,
                onDismiss = { showLists = false },
                onPick = ::pick,
                onReviewInvite = { reviewing = true },
                pages = if (!conversing) emptyList() else buildList {
                    if (app.plans.menu()) add("plan a meal" to { app.plans.open() })
                    add("stores" to { showStores = true })
                    add("home" to { kitchen = true })
                    add("settings" to { openHome() })
                },
                onCreate = { name, temporary, share ->
                    if (!share) directory.createPrivate(name, temporary)
                    else if (household.uid != null) directory.createList(name, temporary)
                    else { createTemporary = temporary; createAfterSignIn = name; openHome(ACCOUNT) }
                }
            )
        }
    }
}

/** The one thing the app may say above the list. The first that applies wins, and only one is shown per visit. */
private enum class Notice(val text: String, val action: String) {
    Restore("used wingding before?", "restore"),
    History("wingding uses your list history to spot restocks.", "ok"),
    Sharing("help wingding get better? optional.", "details"),
    Phrase("backup needs your recovery phrase.", "enter"),
    Backup("back up every day?", "set up")
}

@Composable
private fun NoticeBar(notice: Notice, onShow: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(notice.text, Modifier.weight(1f), color = muted, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onShow) { Text(notice.action) }
        if (notice != Notice.History) IconButton(onClick = onDismiss,
            modifier = Modifier.semantics { contentDescription = "Dismiss ${notice.text}" }) { Text("×", fontSize = 20.sp) }
    }
}

/** Shared screen frame: full-bleed dark surface with readable width on tablets and landscape windows. */
internal fun Modifier.pageFrame(): Modifier =
    fillMaxSize().safeDrawingPadding().imePadding().wrapContentWidth(Alignment.CenterHorizontally)
        .widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 20.dp)

/** The title and the way back, the same on every page. */
@Composable
internal fun PageHeader(title: String, back: () -> Unit) =
    Row(Modifier.arrive(0), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, fontFamily = titleFont, fontSize = 24.sp, lineHeight = 30.sp, style = TextStyle(lineBreak = LineBreak.Heading))
        TextButton(onClick = back) { Text("back") }
    }

private fun roomKey(room: String) = "room:$room"

/** A room and what is in it, the same on the list and in home. */
@Composable
internal fun RoomHeading(title: String, modifier: Modifier = Modifier, color: Color = ink) =
    Text(title, modifier.padding(top = 20.dp, bottom = 10.dp).semantics { heading() }, color = color, fontFamily = titleFont, fontSize = 17.sp, lineHeight = 22.sp)

private val boxFill = Color(0xFFE8E4EA)
private val boxLine = Color(0xFF8A8A8A)

/** A checkbox, only drawn. The row around it is what is tapped, and says what it is and whether it is checked. */
@Composable
internal fun DrawnBox(
    done: Boolean, modifier: Modifier = Modifier, line: Color = boxLine, fill: Color = boxFill, tick: Color = Color.Black
) = Canvas(modifier.size(22.dp)) {
    val round = 7.dp.toPx()
    if (done) {
        drawRoundRect(fill, cornerRadius = CornerRadius(round))
        val path = Path().apply {
            moveTo(6.2.dp.toPx(), 11.4.dp.toPx())
            lineTo(9.6.dp.toPx(), 14.8.dp.toPx())
            lineTo(15.8.dp.toPx(), 7.8.dp.toPx())
        }
        drawPath(path, tick, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    } else {
        // The line is drawn inside the 22 dp, so its corners are half a line tighter.
        val width = 1.5.dp.toPx()
        drawRoundRect(line, Offset(width / 2, width / 2), Size(size.width - width, size.height - width),
            CornerRadius(round - width / 2), Stroke(width))
    }
}

/** Opens and closes what is below it. */
@Composable
internal fun Fold(text: String, open: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) =
    TextButton(onClick, modifier.semantics { stateDescription = if (open) "expanded" else "collapsed" }) {
        Text(if (open) "v $text" else "> $text")
    }

private const val FIND = "find"
private const val PLACE = "place"

/** Saved stores first. Permissions come up only once there is something to be alerted about. */
@Composable
internal fun StoresScreen(app: GroceryActivity, close: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf("") }
    var alerts by rememberSaveable { mutableStateOf(false) }
    BackHandler(onBack = close)
    Column(Modifier.pageFrame()) {
        PageHeader("stores", close)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp).arrive(1),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (app.status.isNotEmpty()) StatusNote(app.status)
            if (app.stores.isEmpty() && app.oneTimeStore == null) Note("save a store to get your list when you arrive.")
            app.stores.forEach { store ->
                key(store.id) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(store.name, Modifier.weight(1f))
                        IconButton(onClick = { app.removeStore(store) },
                            modifier = Modifier.semantics { contentDescription = "Remove ${store.name}" }) { Text("×", fontSize = 20.sp) }
                    }
                }
            }
            app.oneTimeStore?.let { pending ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("once · ${pending.name}", Modifier.weight(1f))
                    IconButton(onClick = app::cancelOneTimeReminder,
                        modifier = Modifier.semantics { contentDescription = "Cancel reminder for ${pending.name}" }) { Text("×", fontSize = 20.sp) }
                }
            }
            Appearing(app.removedStore) {
                TextButton(onClick = app::undoRemoveStore) { Text("undo remove ${it.name}") }
            }
            if (app.stores.isNotEmpty() || app.oneTimeStore != null || app.noticing) MissingPermissions(app)
            Fold("find nearby", adding == FIND) {
                adding = if (adding == FIND) "" else FIND
                if (adding == FIND) app.discoverStores()
            }
            if (adding == FIND) StoreFinderPanel(app)
            Fold("add by address", adding == PLACE) { adding = if (adding == PLACE) "" else PLACE }
            if (adding == PLACE) PlaceForm(app)
            Fold("alert settings", alerts) { alerts = !alerts }
            if (alerts) {
                TextButton(onClick = app::notificationSettings) { Text("> alert sound") }
                TextButton(onClick = app::prioritySettings) { Text("> do not disturb") }
                Note("allow Store arrivals to hear alerts during do not disturb.", quiet = true)
            }
            if (Nearby.available) NoticeStores(app)
        }
    }
}

/** One step at a time: the permissions Android asks for in the app, then the one it only gives in its settings. */
@Composable
private fun MissingPermissions(app: GroceryActivity) {
    if (app.alertsEnabled && app.preciseEnabled && app.backgroundEnabled) return
    val first = listOfNotNull("notifications".takeIf { !app.alertsEnabled }, "precise location".takeIf { !app.preciseEnabled })
    if (first.isNotEmpty()) {
        Text("alerts need ${first.joinToString(" and ")}.", color = notice, style = MaterialTheme.typography.bodyMedium)
        Row {
            TextButton(onClick = app::enableReminders) { Text("> allow") }
            TextButton(onClick = if (app.alertsEnabled) app::backgroundSettings else app::notificationSettings) { Text("> android settings") }
        }
    } else {
        Text(backgroundLocationExplanation(), style = MaterialTheme.typography.bodyMedium)
        Text("choose \"allow all the time\".", color = notice, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = app::backgroundSettings) { Text("> location settings") }
    }
}

@Composable
private fun PlaceForm(app: GroceryActivity) {
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var selectedLabel by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(name, { name = it }, label = { Text("store name") }, singleLine = true)
    TextButton(onClick = { app.saveStore(name) }, enabled = name.isNotBlank() && !app.saving) {
        Text("> save my location")
    }
    OutlinedTextField(
        address, { address = it; selectedLabel = null; app.clearMatches() },
        label = { Text("or address") }, singleLine = true,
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
    ) { Text("> find address") }
    val selected = app.matches.firstOrNull { it.label == selectedLabel } ?: app.matches.singleOrNull()
    if (app.matches.size > 1) Text("choose one.")
    app.matches.forEach { match ->
        TextButton(onClick = { selectedLabel = match.label }, Modifier.semantics { this.selected = match == selected }) {
            DrawnBox(match == selected, Modifier.padding(end = 10.dp))
            Text(match.label, Modifier.weight(1f), fontWeight = FontWeight.Normal)
        }
    }
    if (app.matches.isNotEmpty()) {
        if (name.isBlank()) Text("add a store name above.")
        NoticeButton("save store", name.isNotBlank() && selected != null) {
                selected?.let {
                    if (app.saveMatch(name, it)) {
                        address = ""
                        name = ""
                        selectedLabel = null
                    }
                }
        }
    }
}


/** The explanation comes before any permission request, as Google Play asks for background location. */
@Composable
internal fun NoticeStores(app: GroceryActivity) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Column {
        Toggle("nearby stores", app.noticing) { if (app.noticing) app.noticeStores(false) else asking = !asking }
        if (asking && !app.noticing) {
            Text("Wingding collects your location in the background, even when the app is closed or not in use, to tell you when a store nearby may sell something on your lists.")
            Text("It sends your location, rounded to about 100 meters, and the kinds of store you need to our server. Your items are not sent.")
            Row {
                TextButton(onClick = { asking = false; app.noticeStores(true) }) { Text("agree") }
                TextButton(onClick = { asking = false }) { Text("not now") }
            }
        }
        if (app.mutedStores > 0) TextButton(onClick = app::unmuteStores) { Text("> unmute ${app.mutedStores} stores") }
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
            Text(credit, fontFamily = bodyFont, fontSize = 12.sp)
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
        TextButton(onClick = { selected = candidate.store.id }, modifier = Modifier.fillMaxWidth().semantics { this.selected = candidate == picked }) {
            DrawnBox(candidate == picked, Modifier.padding(end = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(candidate.store.name, fontWeight = FontWeight.Normal)
                Text("$distance · likely ${candidate.matches}/${app.discoveryItemCount}", fontWeight = FontWeight.Normal)
                if (candidate.address.isNotEmpty()) Text(candidate.address, fontWeight = FontWeight.Normal)
                if (hint.isNotEmpty()) Text(hint, fontWeight = FontWeight.Normal)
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
        Text("estimates only.")
        TextButton(onClick = { uriHandler.openUri("https://www.openstreetmap.org/copyright") }) {
            Text("© OpenStreetMap contributors")
        }
    }
}

/** What happens with a recording, said wherever one is made. */
private const val AUDIO_NOTE = "audio goes to google gemini to find items."

@Composable
private fun Choices(title: String, names: List<String>, choose: (String, Boolean) -> Unit) {
    Column {
        Text(title)
        names.forEach { name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f))
                TextButton(onClick = { choose(name, true) }, Modifier.semantics { contentDescription = "Add $name" }) { Text("add") }
                TextButton(onClick = { choose(name, false) }, Modifier.semantics { contentDescription = "Dismiss $name" }) { Text("dismiss") }
            }
        }
    }
}

/** Erasing cannot be undone, so what it does is said right where it is confirmed. */
@Composable
private fun EraseHistory(app: GroceryActivity) {
    var erase by remember { mutableStateOf(false) }
    if (app.household.house != null) return
    TextButton(onClick = { erase = true }) { Text("> erase history") }
    if (erase) AppDialog(
        onDismissRequest = { erase = false }, title = { Text("erase history?") },
        text = {
            Text("restock ideas start over. this can't be undone. your list and home items stay." +
                if (app.cloud.on) " online backups are replaced." else if (app.cloud.paused) " online backups keep it until you delete them or turn backup on." else "")
        },
        confirmButton = { TextButton(onClick = { erase = false; app.eraseHistory(); app.say("history erased.") }) { Text("erase") } },
        dismissButton = { TextButton(onClick = { erase = false }) { Text("cancel") } }
    )
}

@Composable
internal fun PolicyLink() {
    val links = LocalUriHandler.current
    var failed by remember { mutableStateOf(false) }
    TextButton(onClick = { failed = runCatching { links.openUri(BuildConfig.PRIVACY_URL) }.isFailure }) { Text("> privacy policy") }
    if (failed) Box(Modifier.padding(horizontal = 12.dp)) { StatusNote("couldn't open it. install a browser, then try again.") }
}

private const val ACCOUNT = "account"
private const val BACKUP = "backup"
private const val SHARING = "help wingding improve"

/** [open] is the page inside settings, or empty. [direct] means the list opened it, so back goes there. */
@Composable
private fun Home(
    app: GroceryActivity, open: String, onOpen: (String) -> Unit, direct: Boolean, reason: String, restore: Boolean,
    onClose: () -> Unit, onReplayTour: () -> Unit
) {
    var part by rememberSaveable { mutableStateOf(if (restore) RESTORE else "") }
    val leave = { if (direct) onClose() else onOpen("") }
    // One step at a time, the same as the phone's own back.
    val up = {
        when {
            open == BACKUP && (app.backup.preview != null || app.backup.chosen != null) -> app.backup.cancel()
            open == BACKUP && app.cloud.wanted -> app.cloud.wanted = false
            open == BACKUP && part.isNotEmpty() && !restore -> part = ""
            open == SHARING -> { app.leaveSharing(); leave() }
            open.isNotEmpty() -> leave()
            else -> onClose()
        }
    }
    BackHandler(onBack = up)
    Column(Modifier.pageFrame()) {
        PageHeader(when {
            open == BACKUP && app.cloud.wanted && app.household.uid == null -> "sign in"
            open == BACKUP -> part.ifEmpty { open }
            open == ACCOUNT && app.household.configured && app.household.uid == null -> "sign in"
            open == SHARING -> "sharing"
            else -> open.ifEmpty { "settings" }
        }, up)
        AnimatedContent(open, Modifier.weight(1f).fillMaxWidth(), transitionSpec = { handOver() }, label = "settings") { page ->
            Column(Modifier.fillMaxSize().arrive(1)) {
                when (page) {
                    ACCOUNT -> AccountScreen(app, reason, Modifier.weight(1f))
                    BACKUP -> BackupScreen(app, part, { part = it }, Modifier.weight(1f))
                    SHARING -> SharingScreen(app, Modifier.weight(1f), up)
                    else -> {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            TextButton(onClick = { onOpen(ACCOUNT) }) { Text(if (app.household.configured && app.household.uid == null) "> sign in" else "> $ACCOUNT") }
                            TextButton(onClick = { onOpen(BACKUP) }) {
                                Text("> $BACKUP" + if (!app.cloud.configured) "" else if (app.cloud.needsPhrase) " · needs phrase" else if (!app.cloud.on && !app.cloud.starting) " · off" else if (app.cloud.on && app.cloud.problem.isEmpty() || app.cloud.busy.isNotEmpty()) " · on" else " · not saving")
                            }
                            if (app.sharing.configured) TextButton(onClick = { onOpen(SHARING) }) { Text("> $SHARING · " + if (app.sharing.on) "on" else "off") }
                            val settingsContext = LocalContext.current
                            Toggle("sounds", Feel.soundsEnabled) { Feel.setSounds(settingsContext, !Feel.soundsEnabled) }
                            TextButton(onClick = onReplayTour) { Text("> how to use") }
                            PolicyLink()
                            EraseHistory(app)
                            versionLine?.let { Text(it, Modifier.padding(12.dp), color = muted, style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    OutlinedTextField(name, { name = it.lowercase() }, singleLine = true, isError = duplicate, label = { Text("name") })
    if (duplicate) Text("name already used.")
    Row {
        levels.forEach { value ->
            TextButton(onClick = { level = value }, Modifier.semantics { selected = level == value }) { Text(if (level == value) "[$value]" else value) }
        }
    }
    Text("keep in", Modifier.padding(top = 8.dp), color = muted, style = MaterialTheme.typography.bodyMedium)
    FlowRow {
        rooms.forEach { value ->
            TextButton(onClick = { room = value }, Modifier.semantics { selected = room == value }) { Text(if (room == value) "[$value]" else value) }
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
