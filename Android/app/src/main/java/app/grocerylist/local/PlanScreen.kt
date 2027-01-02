package app.grocerylist.local

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.security.PrivateKey
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

// Planning a meal in a conversation, from the offer to sharing: docs/rfcs/006-plan-a-meal.md and the G-411 issue.
// Everything here is behind plan_meal and CONVERSATION, and only on a list shown as a conversation.

// conversations is BuildConfig.CONVERSATION unless a test says otherwise, so the flag needs both it and a
// list shown as a conversation.
internal fun planMealOn() = Flags.on("plan_meal") && conversations

/** A thing on the draft paper. [typed] is what the person added; Google never replaces those. */
internal data class MealThing(val name: String, val done: Boolean, val typed: Boolean)

/** The plan being written on this phone only, one for each list. */
internal data class MealDraft(
    val what: String,
    val people: Int,
    val at: Long,
    val things: List<MealThing>,
    val failed: Boolean = false,
    val showing: Boolean = false,
    val writing: Boolean = false,
    val offerId: String? = null
) {
    val plan get() = Plan(what, people, at)
    val openThings get() = things.filterNot(MealThing::done)
}

internal fun planWhat(text: String): String? {
    val clean = typed(text).replace(Regex("\\s+"), " ").trim()
    return clean.takeIf { it.isNotEmpty() && it.length <= 60 }
}

private fun thingName(text: String) = normalized(typed(text)).take(80).trim().takeIf { it.isNotEmpty() }

/** The draft, and which offers were dismissed, kept in preferences that no backup reads. */
internal object MealDrafts {
    private const val PREFS = "plan_drafts"
    private const val DRAFT = "draft:"
    private const val SEEN = "seen:"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context, list: String): MealDraft? =
        prefs(context).getString(DRAFT + list, null)?.let(::parse)

    fun save(context: Context, list: String, draft: MealDraft) {
        prefs(context).edit().putString(DRAFT + list, draft.json().toString()).apply()
    }

    fun remove(context: Context, list: String) {
        prefs(context).edit().remove(DRAFT + list).apply()
    }

    fun clear(context: Context) = prefs(context).edit().clear().apply()

    fun seenIds(context: Context, list: String): Set<String> = runCatching {
        JSONArray(prefs(context).getString(SEEN + list, "[]")).let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).ifEmpty { null } }.toSet()
        }
    }.getOrDefault(emptySet())

    fun seen(context: Context, list: String, id: String) = id in seenIds(context, list)

    fun dismiss(context: Context, list: String, id: String) {
        val ids = (seenIds(context, list) + id).toList().takeLast(200)
        prefs(context).edit().putString(SEEN + list, JSONArray(ids).toString()).apply()
    }

    private fun MealThing.json() = JSONObject().put("name", name).put("done", done).put("typed", typed)
    private fun MealDraft.json() = JSONObject()
        .put("what", what).put("for", people).put("at", at)
        .put("failed", failed).put("showing", showing).put("writing", writing)
        .put("offer", offerId ?: JSONObject.NULL)
        .put("things", JSONArray(things.map { it.json() }))

    private fun parse(text: String): MealDraft? = runCatching {
        val root = JSONObject(text)
        val what = planWhat(root.optString("what")) ?: return null
        val people = root.opt("for") as? Number ?: return null
        if (people.toDouble() % 1.0 != 0.0 || people.toInt() !in 1..50) return null
        val at = (root.opt("at") as? Number)?.toLong() ?: return null
        val things = root.optJSONArray("things")?.let { array ->
            (0 until array.length()).mapNotNull { i ->
                val row = array.optJSONObject(i) ?: return@mapNotNull null
                thingName(row.optString("name"))?.let { MealThing(it, row.optBoolean("done"), row.optBoolean("typed")) }
            }.take(80)
        }.orEmpty()
        MealDraft(what, people.toInt(), at, things, root.optBoolean("failed"), root.optBoolean("showing"),
            root.optBoolean("writing"), (root.opt("offer") as? String)?.ifEmpty { null })
    }.getOrNull()
}

/** One /draft request at a time for the whole app, replaceable so tests never touch the network or the keystore. */
internal object PlanJobs {
    internal var call: DraftCall = HttpDraftCall
    internal var address: String? = draftUrl()
    internal var device: () -> Pair<PrivateKey, String?> = PlanDraft::deviceKey
    internal val finished = mutableStateOf(0)
    private val busy = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "plan-draft") }
    private val main = Handler(Looper.getMainLooper())

    internal fun running() = busy.get()

    internal fun request(context: Context, list: String, meal: String, people: Int, at: Long): Boolean {
        if (!busy.compareAndSet(false, true)) return false
        worker.execute {
            // The worker only asks the server. The draft is read, compared and saved on the main thread,
            // so a fold-up or a typed thing meanwhile is never written over.
            val items = runCatching { PlanDraft.draft(meal, people, address, call, device) }.getOrNull()
            main.post { finish(context, list, meal, people, at, items) }
        }
        return true
    }

    /** The answer lands on the main thread, where the draft is kept. */
    internal fun finish(context: Context, list: String, meal: String, people: Int, at: Long, items: List<String>?) {
        runCatching {
            val current = MealDrafts.load(context, list)
            if (current != null && current.what == meal && current.people == people && current.at == at) {
                val next = if (items == null) current.copy(failed = true, writing = false) else {
                    // At most 80 things. What was typed stays; the server's things are cut.
                    val typed = current.things.filter(MealThing::typed)
                    val room = (80 - typed.size).coerceAtLeast(0)
                    current.copy(
                        things = typed + items.map { MealThing(it, false, false) }.take(room),
                        failed = false, writing = false)
                }
                MealDrafts.save(context, list, next)
            }
        }
        busy.set(false)
        finished.value++
    }
}

internal sealed interface PlanLine {
    data class Offer(val message: ChatMessage, val offer: PlanOffer) : PlanLine
    data class Draft(val draft: MealDraft) : PlanLine
}

/** The plan screen's state: the draft on this phone, the questions sheet, and the offer above the box. */
internal class Plans(private val app: GroceryActivity) {
    private val context get() = app.applicationContext
    private val list get() = app.household.activeList.id ?: app.household.house
    private val zone get() = ZoneId.systemDefault()

    var draft by mutableStateOf<MealDraft?>(null)
        private set
    var questions by mutableStateOf(false)
        private set
    var changing by mutableStateOf(false)
        private set
    var pendingOffer by mutableStateOf<PlanOffer?>(null)
        private set
    private var pendingOfferId: String? = null
    /** Bumped when an offer is dismissed, so the line above the box goes away without waiting for a message. */
    var offerTick by mutableIntStateOf(0)
        private set
    /** The shared plan whose paper is open, if any. */
    var paperId by mutableStateOf<String?>(null)
        private set
    /** Things that were open when that paper unfolded, so one just taken stays in its place. */
    var keptOpen by mutableStateOf<List<String>>(emptyList())
        private set
    /** The shared plan being changed from the hold menu, if any. */
    var changingId by mutableStateOf<String?>(null)
        private set
    private var undoPlan: Triple<String, String, Plan>? = null

    init { reload() }

    private fun active() = planMealOn() && app.household.house != null && app.chat.isConversation(app.items)

    /** For the list's menu. The offer and the paper also need the list to be a conversation. */
    fun menu() = active()

    /** Nothing of a plan is shown or sent while the flag is off. */
    fun shown() = active()

    fun reload() {
        val id = list
        var loaded = id?.let { MealDrafts.load(context, it) }
        val now = System.currentTimeMillis()
        if (loaded != null && loaded.writing && !PlanJobs.running()) loaded = loaded.copy(writing = false, failed = true)
        if (loaded != null && !loaded.plan.changeable(now, zone)) {
            id?.let { MealDrafts.remove(context, it) }
            loaded = null
        }
        if (loaded != draft) {
            draft = loaded
            if (loaded == null) { questions = false; changing = false; pendingOffer = null; pendingOfferId = null }
        }
    }

    /** Every change starts from what is saved, so a stale copy in memory is never written back. */
    private fun saved(): MealDraft? {
        reload()
        return draft
    }

    /** What goes above the message box: the open draft first, then the offer for a message just sent. */
    fun line(): PlanLine? {
        if (!active()) return null
        draft?.let { return if (it.showing) null else PlanLine.Draft(it) }
        val me = app.household.uid ?: return null
        val now = System.currentTimeMillis()
        val planned = app.talk.messages.mapNotNull(ChatMessage::plan)
            .filter { it.changeable(now, zone) }
            .mapTo(HashSet()) { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
        val id = list
        val seen = id?.let { MealDrafts.seenIds(context, it) }.orEmpty()
        // Only the newest thing said can offer: an older one was already let go or is no longer news.
        val message = app.talk.messages.lastOrNull()?.takeIf { said ->
            said.said && said.by == me && said.plan == null && said.id !in seen &&
                (said.seq == null || app.justAdded(said.id))
        } ?: return null
        val offer = mealOffer(message.text, now, zone, planned) ?: return null
        return PlanLine.Offer(message, offer)
    }

    fun open(offer: PlanOffer? = null, messageId: String? = null) {
        if (!active()) return
        reload()
        draft?.let {
            val open = it.copy(showing = true)
            list?.let { id -> MealDrafts.save(context, id, open) }
            draft = open
            questions = false
            changing = false
            return
        }
        questions = true
        changing = false
        pendingOffer = offer
        pendingOfferId = messageId
    }

    fun planIt(line: PlanLine.Offer) = open(line.offer, line.message.id)

    fun change() {
        val current = saved() ?: return
        if (current.writing) return
        questions = true
        changing = true
        pendingOffer = null
        pendingOfferId = null
    }

    fun dismissOffer(message: ChatMessage) {
        list?.let { MealDrafts.dismiss(context, it, message.id) }
        offerTick++
    }

    /** The sheet's main button: keep the answers and ask for the list. */
    fun draftList(what: String, people: Int, at: Long, offerId: String? = pendingOfferId) {
        if (!active()) return
        val clean = planWhat(what) ?: return
        if (people !in 1..50 || !Plan(clean, people, at).changeable(System.currentTimeMillis(), zone)) return
        val id = list ?: return
        reload()
        // An open draft is the base, so a retry keeps what was typed on it. A change (changing) is
        // never writing; a fresh sheet has no draft yet.
        val base = (draft?.takeIf { !it.writing } ?: MealDraft(clean, people, at, emptyList())).let {
            it.copy(what = clean, people = people, at = at, failed = false, showing = true, writing = true, offerId = offerId ?: it.offerId)
        }
        MealDrafts.save(context, id, base)
        draft = base
        questions = false
        changing = false
        pendingOffer = null
        pendingOfferId = null
        if (!PlanJobs.request(context, id, clean, people, at)) {
            val back = draft?.copy(writing = false, failed = true) ?: return
            MealDrafts.save(context, id, back)
            draft = back
        }
    }

    /** The sheet closing without drafting: only a new time is kept. A new meal or number of people counts only with draft the list. */
    fun saveQuestions(what: String, people: Int, at: Long) {
        val current = saved() ?: return
        if (!changing || current.writing) return
        if (people !in 1..50 || !current.plan.copy(at = at).changeable(System.currentTimeMillis(), zone)) return
        val next = current.copy(at = at)
        list?.let { MealDrafts.save(context, it, next) }
        draft = next
    }

    fun closeQuestions() {
        questions = false
        changing = false
        pendingOffer = null
        pendingOfferId = null
    }

    fun finishQuestions(draftTheList: Boolean, what: String, people: Int, at: Long) {
        if (changingId != null) {
            if (draftTheList) saveChange(what, people, at)
            changingId = null
            closeQuestions()
            return
        }
        if (draftTheList) draftList(what, people, at, if (changing) draft?.offerId else pendingOfferId)
        else saveQuestions(what, people, at)
        closeQuestions()
    }

    fun openDraft() {
        val current = saved() ?: return
        val next = current.copy(showing = true)
        list?.let { MealDrafts.save(context, it, next) }
        draft = next
    }

    fun closeDraft() {
        val current = saved() ?: return
        val next = current.copy(showing = false)
        list?.let { MealDrafts.save(context, it, next) }
        draft = next
    }

    fun dismissDraft() {
        val current = saved() ?: return
        val id = list ?: return
        current.offerId?.let { MealDrafts.dismiss(context, id, it) }
        MealDrafts.remove(context, id)
        offerTick++
        draft = null
    }

    fun addThing(name: String) {
        val current = saved() ?: return
        val clean = thingName(name) ?: return
        if (current.things.size >= 80 || current.writing) return
        val next = current.copy(things = current.things + MealThing(clean, false, true))
        list?.let { MealDrafts.save(context, it, next) }
        draft = next
    }

    fun toggleThing(index: Int) {
        val current = saved() ?: return
        if (current.writing || index !in current.things.indices) return
        val next = current.copy(things = current.things.mapIndexed { i, thing -> if (i == index) thing.copy(done = !thing.done) else thing })
        list?.let { MealDrafts.save(context, it, next) }
        draft = next
    }

    fun retryDraft() {
        val current = saved() ?: return
        if (current.writing) return
        draftList(current.what, current.people, current.at, current.offerId)
    }

    fun canShare(draft: MealDraft): Boolean {
        val open = draft.openThings.size
        return !draft.writing && draft.plan.shareable(open, System.currentTimeMillis(), zone)
    }

    /** One change: the plan's sentence with its `plan`, then each thing with `from` the message. Undo takes back both. */
    fun share() {
        val current = saved() ?: return
        val id = list ?: return
        if (!active() || current.writing) return
        val now = System.currentTimeMillis()
        val open = current.openThings
        if (!current.plan.shareable(open.size, now, zone)) return
        val sentence = current.plan.sentence(now, zone)
        val messageId = UUID.randomUUID().toString()
        val changes = open.map { Change(Item(normalized(it.name), false), "add", "chat", from = listOf(messageId)) }
        val op = saying(messageId, sentence, also = changes, plan = current.plan) ?: return
        val message = Item(normalized(sentence), false, messageId)
        val added = (changes.map(Change::item) + message).mapTo(HashSet(), Item::id)
        app.update(listOf(message) + changes.map(Change::item) + app.items, changes, added, op = op)
        app.talk.read(app.talk.messages + ChatMessage(messageId, sentence, true, app.household.uid, null, op.getLong("time"), plan = current.plan))
        app.landed(GroceryActivity.Landing(app.chat, emptyList(), changes))
        current.offerId?.let { MealDrafts.dismiss(context, id, it) }
        MealDrafts.remove(context, id)
        draft = null
        questions = false
        changing = false
        pendingOffer = null
        pendingOfferId = null
    }

    /** A shared plan is drawn only while the flag is on and the list is a conversation. */
    fun inChat() = active()

    fun view(message: ChatMessage): PlanChatView? {
        if (!active() || message.plan == null) return null
        val ids = planThingIds(message.id, app.chat.made)
        val byId = app.items.associateBy { it.id }
        val rows = ids.mapNotNull { id ->
            val item = byId[id] ?: return@mapNotNull null
            val getter = app.household.getter(app.claimHolders[id]) ?: app.household.getter(app.getters[id])
            PlanChatRow(item, getter, getter?.isYou == true)
        }
        if (rows.isEmpty()) return null
        return PlanChatView(message, rows)
    }

    /** The paper kept by the last onSaveInstanceState, waiting for this list's data to come back. */
    private class KeptPaper(val list: String?, val id: String, val kept: List<String>)
    private var keptPaper: KeptPaper? = null

    fun openPaper(message: ChatMessage) {
        val shown = view(message) ?: return
        paperId = message.id
        keptOpen = shown.rows.filterNot { it.taken }.map { it.item.id }
        keptPaper = null
    }

    fun closePaper() {
        paperId = null
        keptOpen = emptyList()
        keptPaper = null
    }

    /** The open paper, kept the way talk.save keeps a pending delete: in the instance state, so a turn or
     *  the system closing the app in the background brings it back, and a fresh start never does. A paper
     *  still waiting for its list's data is kept the same way, so a second turn before it arrives keeps it. */
    fun save(out: Bundle) {
        val open = paperId
        if (open != null) {
            out.putString("plan.paper.id", open)
            out.putString("plan.paper.kept", keptOpen.joinToString(","))
            list?.let { out.putString("plan.paper.list", it) }
            return
        }
        val kept = keptPaper ?: return
        out.putString("plan.paper.id", kept.id)
        out.putString("plan.paper.kept", kept.kept.joinToString(","))
        kept.list?.let { out.putString("plan.paper.list", it) }
    }

    fun restore(saved: Bundle) {
        val id = saved.getString("plan.paper.id") ?: return
        keptPaper = KeptPaper(saved.getString("plan.paper.list"), id,
            saved.getString("plan.paper.kept")?.split(",")?.filter { it.isNotEmpty() }.orEmpty())
    }

    /** Brings the kept paper back once this list's data can show it; called as its data loads. */
    fun restoreSavedPaper() {
        if (paperId != null || !active()) return
        val kept = keptPaper ?: return
        val here = list
        if (here != null && kept.list != null && here != kept.list) { keptPaper = null; return }
        if (app.talk.messages.none { it.id == kept.id && it.plan != null }) return
        paperId = kept.id
        keptOpen = kept.kept
        keptPaper = null
    }

    fun canChange(message: ChatMessage) = active() && message.plan != null && app.talk.canEdit(message)

    fun startChange(message: ChatMessage) {
        if (!canChange(message)) return
        changingId = message.id
        questions = true
        changing = true
    }

    fun changingMessage(): ChatMessage? = changingId?.let { id -> app.talk.messages.firstOrNull { it.id == id && it.plan != null } }

    /** One RFC 005 edit with the new sentence and the whole plan. Nothing changed writes nothing. Nothing goes to Google. */
    fun saveChange(what: String, people: Int, at: Long) {
        val message = changingMessage() ?: return
        val clean = planWhat(what) ?: return
        if (people !in 1..50) return
        val next = Plan(clean, people, at)
        if (!next.changeable(System.currentTimeMillis(), zone)) return
        if (next == message.plan) return
        val now = System.currentTimeMillis()
        val sentence = next.sentence(now, zone)
        val op = editing(message, sentence, next) ?: return
        val before = app.items.firstOrNull { it.id == message.id }
        app.update(app.items.map { if (it.id == message.id) it.copy(name = normalized(sentence)) else it }, emptyList(),
            before = listOfNotNull(before), op = op)
        app.talk.read(app.talk.messages.map { if (it.id == message.id) it.copy(text = sentence, plan = next, edited = true) else it })
        undoPlan = Triple(message.id, message.text, message.plan!!)
    }

    /** The usual undo of a change is another edit, with the sentence and the plan as they were. */
    fun undoChange(): Boolean {
        val saved = undoPlan ?: return false
        val (id, text, plan) = saved
        // Undo is only ever about the last change: if anything else changed words since, it is about that.
        if (app.undoLabel != "undo change" || app.lastReplaced.singleOrNull()?.id != id) { undoPlan = null; return false }
        val message = app.talk.messages.firstOrNull { it.id == id } ?: return false
        if (message.plan == plan && message.text == text) { undoPlan = null; return false }
        val op = editing(message, text, plan) ?: return false
        app.update(app.items.map { if (it.id == id) it.copy(name = normalized(text)) else it }, emptyList(), op = op)
        app.talk.read(app.talk.messages.map { if (it.id == id) it.copy(text = text, plan = plan, edited = true) else it })
        undoPlan = null
        return true
    }

    fun addFromPaper(name: String) {
        val id = paperId ?: return
        if (!active()) return
        val clean = thingName(name) ?: return
        val item = Item(clean, false)
        val change = Change(item, "add", "chat", from = listOf(id))
        app.update(listOf(item) + app.items, listOf(change), setOf(item.id))
        keptOpen = keptOpen + item.id
    }
}

/** The line above the message box: the meal offer, or the closed draft. Same shape as the undo bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanBar(text: String, action: String, onAction: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).heightIn(min = 48.dp)
            .background(Color(0xFF1C1C1C), RoundedCornerShape(24.dp)).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FlowRow(Modifier.weight(1f).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, Modifier.align(Alignment.CenterVertically).semantics { liveRegion = LiveRegionMode.Polite }, color = ink,
                fontFamily = bodyFont, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            PlanPill(action, onAction)
        }
        Box(
            Modifier.width(44.dp).height(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onDismiss)
                .semantics { contentDescription = "dismiss $text" },
            contentAlignment = Alignment.Center
        ) { Text("×", color = ink, fontSize = 20.sp) }
    }
}

@Composable
private fun PlanPill(text: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.height(36.dp).clip(CircleShape).background(notice).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(text, color = Color.Black, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    }
}

/** The offer or the closed draft, drawn by GroceryScreen above the message box. */
@Composable
internal fun PlanLineBar(line: PlanLine, app: GroceryActivity) {
    val finished = PlanJobs.finished.value
    LaunchedEffect(finished) { app.plans.reload() }
    PlanLineContent(line, app)
}

@Composable
private fun PlanLineContent(line: PlanLine, app: GroceryActivity) = when (line) {
    is PlanLine.Offer -> PlanBar(
        line.offer.prompt(System.currentTimeMillis(), ZoneId.systemDefault()), "plan it",
        onAction = { app.plans.planIt(line) }, onDismiss = { app.plans.dismissOffer(line.message) })
    is PlanLine.Draft -> PlanBar(
        "your ${line.draft.what} list", "open",
        onAction = app.plans::openDraft, onDismiss = app.plans::dismissDraft)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanQuestions(
    app: GroceryActivity,
    initial: MealDraft?,
    offer: PlanOffer?,
    onFinish: (draftTheList: Boolean, what: String, people: Int, at: Long) -> Unit,
    saving: Boolean = false
) {
    val zone = remember { ZoneId.systemDefault() }
    val now = System.currentTimeMillis()
    val firstWhat = initial?.what ?: offer?.making ?: ""
    val firstPeople = initial?.people ?: app.household.members.size.coerceIn(1, 50)
    val firstAt = initial?.at ?: offer?.let { offerAt(it, now, zone) } ?: (now + 86_400_000)
    var what by rememberSaveable { mutableStateOf(firstWhat) }
    var people by rememberSaveable { mutableStateOf(firstPeople) }
    var at by rememberSaveable { mutableLongStateOf(firstAt) }
    var whenMissed by rememberSaveable { mutableStateOf(false) }
    val cleanWhat = planWhat(what)
    val ready = cleanWhat != null && Plan(cleanWhat, people, at).changeable(now, zone)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun finish(draftTheList: Boolean) {
        if (draftTheList && !ready) return
        onFinish(draftTheList, what, people, at)
    }
    ModalBottomSheet(
        onDismissRequest = { finish(false) },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        containerColor = Color(0xFF1C1C1C),
        contentColor = ink,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        dragHandle = null
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("plan a meal", Modifier.weight(1f).semantics { heading() }, fontFamily = titleFont,
                    fontSize = 20.sp, lineHeight = 24.sp, color = ink)
                Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button) { finish(false) }.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center) {
                    Text("close", color = muted, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                }
            }
            PlanQuestionRow("making") {
                PlanField(what, { what = it }, "what are you making", "making")
            }
            PlanQuestionRow("for") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(people.toString(), Modifier.width(48.dp), color = ink, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp, maxLines = 1)
                    PlanStep("one less", people > 1, "−") { people = (people - 1).coerceIn(1, 50) }
                    PlanStep("one more", people < 50, "+") { people = (people + 1).coerceIn(1, 50) }
                }
            }
            PlanQuestionRow("when") {
                PlanWhen(at, zone, whenMissed, { at = it; whenMissed = false }, { whenMissed = true })
            }
            Box(
                Modifier.fillMaxWidth().padding(top = 12.dp).height(48.dp)
                    .clip(CircleShape)
                    .background(if (ready) notice else notice.copy(alpha = 0.4f))
                    .clickable(enabled = ready, role = Role.Button) { finish(true) }
                    .semantics { contentDescription = if (saving) "save" else "draft the list" },
                contentAlignment = Alignment.Center
            ) { Text(if (saving) "save" else "draft the list", color = Color.Black, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1) }
            if (!ready) {
                Text(
                    if (cleanWhat == null) "say what you're making" else "pick a later time",
                    Modifier.padding(top = 6.dp), color = muted, fontFamily = bodyFont, fontSize = 13.sp
                )
            }
            if (!saving) Text(
                "google's gemini gets what you're making and for how many, never the chat. people at google may read it.",
                Modifier.padding(top = 10.dp), color = muted, fontFamily = bodyFont, fontSize = 13.sp, lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun PlanQuestionRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        // The column stays 68 dp, and grows only where a bigger text size needs it, so no label
        // is ever cut: "making" is the widest and fits at 1x (checked at 320 dp with 1.5x text).
        Text(label, Modifier.padding(end = 8.dp).widthIn(min = 68.dp), color = muted, fontFamily = bodyFont, fontSize = 14.sp, maxLines = 1)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { content() }
    }
}

@Composable
private fun PlanField(value: String, onValue: (String) -> Unit, placeholder: String, description: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) {
            Text(placeholder, color = muted, fontFamily = bodyFont, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BasicTextField(
            value = value,
            onValueChange = onValue,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
            textStyle = TextStyle(fontFamily = bodyFont, fontSize = 16.sp, color = ink, lineHeight = 22.sp),
            cursorBrush = SolidColor(notice),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
        )
    }
}

/** The "when" is picked, never typed: the day, then the time, both prefilled. */
@Composable
private fun PlanWhen(at: Long, zone: ZoneId, missed: Boolean, onPicked: (Long) -> Unit, onMissed: () -> Unit) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val start = Instant.ofEpochMilli(at).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun chooseTime(day: LocalDate) {
        TimePickerDialog(context, { _, hour, minute ->
            planAt(day, hour, minute, now, zone)?.let(onPicked) ?: onMissed()
        }, start.hour, start.minute, false).show()
    }
    fun chooseDay() {
        val dialog = DatePickerDialog(context, { _, year, month, day ->
            chooseTime(LocalDate.of(year, month + 1, day))
        }, start.year, start.monthValue - 1, start.dayOfMonth)
        dialog.datePicker.minDate = today.atStartOfDay(zone).toInstant().toEpochMilli()
        dialog.datePicker.maxDate = Instant.ofEpochMilli(now).atZone(zone).plusYears(1).toInstant().toEpochMilli()
        dialog.show()
    }
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                .clickable(role = Role.Button, onClick = ::chooseDay)
                .semantics { contentDescription = "when: ${whenText(at, zone)}" }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(whenText(at, zone), Modifier.weight(1f), color = ink, fontFamily = bodyFont, fontSize = 16.sp)
            Text("pick", color = muted, fontFamily = bodyFont, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
        }
        if (missed) {
            Text("pick a later time", color = notice, fontFamily = bodyFont, fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun PlanStep(description: String, enabled: Boolean, sign: String, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Color(0xFF3A3A3A)), contentAlignment = Alignment.Center) {
            Text(sign, color = if (enabled) ink else muted, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        }
    }
}

private fun offerAt(offer: PlanOffer, now: Long, zone: ZoneId): Long {
    val hour = when (offer.making) {
        "breakfast" -> 8 * 60
        "brunch" -> 10 * 60 + 30
        "lunch" -> 12 * 60 + 30
        else -> 19 * 60
    }
    val base = offer.day.atTime(hour / 60, hour % 60).atZone(zone).toInstant().toEpochMilli()
    return if (base > now) base else Instant.ofEpochMilli(now).plus(2, ChronoUnit.HOURS).toEpochMilli()
}

/** The draft on the paper that unfolds: only you see it until it is shared. */
@Composable
internal fun PlanPaper(app: GroceryActivity, draft: MealDraft, onChange: () -> Unit, onClose: () -> Unit) {
    val finished = PlanJobs.finished.value
    LaunchedEffect(finished) { app.plans.reload() }
    BackHandler(onBack = onClose)
    val canShare = app.plans.canShare(draft)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.95f))
            .pointerInput(onClose) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 420.dp).unfolding()
                .pointerInput(Unit) { detectTapGestures {} },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.weight(1f, fill = false)) {
                Paper(Modifier.fillMaxWidth(), corner = 20.dp, curl = 30.dp) {
                    // The same margin on both sides, and the bottom one clears the folded corner (30 dp).
                    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 36.dp)) {
                        PlanDraftHeading(draft.what, draft.writing, onChange, onClose)
                        if (draft.failed) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("couldn't draft this. add things yourself.", Modifier.weight(1f),
                                    color = paperMuted, fontFamily = bodyFont, fontSize = 14.sp)
                                if (!draft.writing) {
                                    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                                        .clickable(role = Role.Button, onClick = app.plans::retryDraft).padding(horizontal = 12.dp),
                                        contentAlignment = Alignment.Center) {
                                        Text("try again", color = stampRed, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textDecoration = TextDecoration.Underline)
                                    }
                                }
                            }
                            HorizontalDivider(color = paperMuted.copy(alpha = 0.4f))
                        }
                        val scroll = rememberScrollState()
                        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                            if (draft.writing) {
                                Column(Modifier.padding(vertical = 16.dp)) {
                                    Text("writing the list…", color = paperInk, fontFamily = bodyFont, fontSize = 16.sp)
                                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(28, 44, 24, 36).forEach { wide ->
                                            Box(Modifier.width(wide.dp).height(6.dp)
                                                .background(paperMuted.copy(alpha = 0.55f), RoundedCornerShape(3.dp)))
                                        }
                                    }
                                }
                            }
                            if (!draft.writing) {
                                PlanAddRow { app.plans.addThing(it) }
                                draft.things.forEachIndexed { index, thing ->
                                    PlanThingRow(thing, { app.plans.toggleThing(index) })
                                }
                            }
                        }
                        Text("only you see this until you share it", Modifier.fillMaxWidth().padding(top = 10.dp),
                            color = paperMuted, fontFamily = bodyFont, fontSize = 13.sp)
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Box(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                                    .background(if (canShare) notice else notice.copy(alpha = 0.4f))
                                    .clickable(enabled = canShare, role = Role.Button) { app.plans.share() }
                                    .semantics { contentDescription = "share with everyone" },
                                contentAlignment = Alignment.Center
                            ) { Text("share with everyone", Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                color = Color.Black, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                                textAlign = TextAlign.Center) }
                            if (!canShare && !draft.writing) {
                                val open = draft.openThings.size
                                Text(
                                    when {
                                        open == 0 -> "add something to share"
                                        open > 40 -> "share up to 40 things"
                                        else -> "pick a later time"
                                    },
                                    Modifier.padding(top = 6.dp), color = paperMuted, fontFamily = bodyFont, fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The draft's heading: its name with "change" and "fold up" beside it. When the name and both
 *  actions do not fit on one line (a long meal, or big text), the name takes the whole width —
 *  two lines at most — and the actions sit in a row under it, still above the dashed line. */
@Composable
private fun PlanDraftHeading(what: String, writing: Boolean, onChange: () -> Unit, onClose: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().perforated()) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val sideBySide = with(density) {
            val titleWide = measurer.measure(AnnotatedString(what),
                TextStyle(fontFamily = titleFont, fontSize = 20.sp, lineHeight = 24.sp)).size.width
            val action = TextStyle(fontFamily = bodyFont, fontWeight = FontWeight.SemiBold,
                fontSize = MaterialTheme.typography.bodyMedium.fontSize)
            // The actions' text, their 12 dp of padding on both sides, and the 8 dp before "fold up".
            val actionsWide = 56.dp.toPx() + measurer.measure(AnnotatedString("change"), action).size.width +
                measurer.measure(AnnotatedString("fold up"), action).size.width
            titleWide + actionsWide <= maxWidth.toPx()
        }
        if (sideBySide) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PlanPaperTitle(what, Modifier.weight(1f))
                PlanPaperAction("change", if (writing) paperMuted else paperInk, onChange, enabled = !writing)
                PlanPaperAction("fold up", paperInk, onClose, gap = true)
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                PlanPaperTitle(what, Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PlanPaperAction("change", if (writing) paperMuted else paperInk, onChange, enabled = !writing)
                    PlanPaperAction("fold up", paperInk, onClose, gap = true)
                }
            }
        }
    }
}

@Composable
private fun PlanPaperTitle(what: String, modifier: Modifier) {
    Text(what, modifier.padding(vertical = 8.dp).semantics { heading() },
        color = paperInk, fontFamily = titleFont, fontSize = 20.sp, lineHeight = 24.sp,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PlanPaperAction(text: String, color: Color, onClick: () -> Unit, enabled: Boolean = true, gap: Boolean = false) {
    Box(
        Modifier.then(if (gap) Modifier.padding(start = 8.dp) else Modifier)
            .heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = color, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)
    }
}

@Composable
private fun PlanAddRow(onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) {
                Text("add something", color = paperMuted, fontFamily = bodyFont, fontSize = 16.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(80) },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "add something" },
                textStyle = TextStyle(fontFamily = bodyFont, fontSize = 16.sp, color = paperInk, lineHeight = 22.sp),
                cursorBrush = SolidColor(paperInk),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    thingName(text)?.let { onAdd(it); text = "" }
                })
            )
        }
        if (text.isNotEmpty()) {
            Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                .clickable(role = Role.Button) {
                    thingName(text)?.let { onAdd(it); text = "" }
                }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center) {
                Text("add", color = paperInk, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textDecoration = TextDecoration.Underline)
            }
        }
    }
}

@Composable
private fun PlanThingRow(thing: MealThing, onTap: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = thing.done, role = Role.Checkbox, onValueChange = { onTap() })
            .semantics { contentDescription = if (thing.done) "bring back ${thing.name}" else "cross out ${thing.name}" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        PaperBox(thing.done)
        Text(
            thing.name,
            Modifier.weight(1f),
            color = if (thing.done) paperMuted else paperInk,
            fontFamily = bodyFont,
            fontSize = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textDecoration = if (thing.done) TextDecoration.LineThrough else null
        )
    }
}
/** One thing of a shared plan, as the chat shows it. */
internal class PlanChatRow(val item: Item, val getter: Adder?, val heldByMe: Boolean) {
    val taken get() = getter != null || item.done
}

/** A shared plan in the chat: its things and how many are taken. */
internal class PlanChatView(val message: ChatMessage, val rows: List<PlanChatRow>) {
    val count: PlanCount = planCount(rows.map {
        PlanThing(it.item.id, it.item.name, it.getter?.let { g -> if (g.isYou) "me" else g.name }, it.item.done)
    })
    val allTaken get() = count.total > 0 && count.taken == count.total
    val bringing: String? = bringingLine(rows.filter { it.heldByMe && !it.item.done }.map { it.item.name })
}

private val barTaken = Color(0xFFE8E4EA)
private val barOpen = Color(0xFF8A8A8A)

/** The piece under a plan's sentence: bars, the count, and pick something. TalkBack skips the bars. */
@Composable
internal fun PlanMessagePiece(
    view: PlanChatView,
    onPick: () -> Unit,
    onSeeList: () -> Unit
) {
    val count = view.count
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        PlanBars(count.total, view.rows.map { it.taken })
        if (view.allTaken) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TickSentIcon(Modifier.clearAndSetSemantics {}, size = 18.sp, color = ink)
                Text(takenLine(count), color = ink, fontFamily = bodyFont, style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = 0.16f))
            view.bringing?.let {
                Text(it, color = ink, fontFamily = bodyFont, style = MaterialTheme.typography.bodyMedium)
            }
            PlanTextButton("see the list", onSeeList)
        } else {
            Text(takenLine(count), Modifier.padding(top = 6.dp), color = ink, fontFamily = bodyFont, style = MaterialTheme.typography.bodyMedium)
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button, onClick = onPick)
                    .semantics { contentDescription = "pick something" }
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(notice)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) { Text("pick something", color = Color.Black, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun PlanBars(total: Int, taken: List<Boolean>) {
    if (total <= 0) return
    val hidden = Modifier.fillMaxWidth().padding(top = 2.dp).clearAndSetSemantics {}
    if (total > 10) {
        val share = taken.count { it }.toFloat() / total
        Box(hidden.height(6.dp).clip(RoundedCornerShape(3.dp)).border(1.dp, barOpen, RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(share).height(6.dp).background(barTaken, RoundedCornerShape(3.dp)))
        }
    } else {
        Row(hidden, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            taken.forEach { on ->
                Box(
                    Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp))
                        .then(if (on) Modifier.background(barTaken) else Modifier.border(1.dp, barOpen, RoundedCornerShape(3.dp)))
                )
            }
        }
    }
}

@Composable
private fun PlanTextButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart
    ) { Text(text, color = notice, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textDecoration = TextDecoration.Underline) }
}

/** The paper behind pick something. Open things first; what was open when it unfolded stays in place until it folds. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlanChatPaper(
    view: PlanChatView,
    kept: List<String>,
    onClaim: (Item) -> Unit,
    onCheck: (Item) -> Unit,
    onMore: (Item) -> Unit,
    onAdd: (String) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)
    val open = view.rows.filter { !it.taken || it.item.id in kept }
    val taken = view.rows.filter { it.taken && it.item.id !in kept }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.95f)).pointerInput(onClose) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 420.dp).unfolding()
                .pointerInput(Unit) { detectTapGestures {} },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.weight(1f, fill = false)) {
                Paper(Modifier.fillMaxWidth(), corner = 20.dp, curl = 30.dp) {
                    // The same margin on both sides, and the bottom one clears the folded corner (30 dp).
                    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 36.dp)) {
                        Row(Modifier.fillMaxWidth().perforated(), verticalAlignment = Alignment.CenterVertically) {
                            Text(view.message.plan?.what ?: view.message.text, Modifier.weight(1f).padding(vertical = 8.dp).semantics { heading() },
                                color = paperInk, fontFamily = titleFont, fontSize = 20.sp, lineHeight = 24.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                                .clickable(role = Role.Button, onClick = onClose).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                Text("fold up", color = paperInk, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)
                            }
                        }
                        Text(takenLine(view.count), Modifier.padding(vertical = 6.dp), color = paperMuted, fontFamily = bodyFont, fontSize = 14.sp)
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            (open + taken).forEach { row -> PlanChatThing(row, onClaim, onCheck, onMore) }
                            PlanChatAdd { onAdd(it) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun PlanChatThing(row: PlanChatRow, onClaim: (Item) -> Unit, onCheck: (Item) -> Unit, onMore: (Item) -> Unit) {
    val item = row.item
    Column(
        Modifier.fillMaxWidth()
            .combinedClickable(
                role = Role.Checkbox,
                onClickLabel = if (item.done) "bring back" else "cross off",
                onLongClickLabel = "other actions",
                onLongClick = { onMore(item) },
                onClick = { onCheck(item) }
            )
            .semantics {
                contentDescription = item.name + if (item.done) ", bought" else if (row.getter != null) ", " + row.getter.name + " is getting this" else ""
                this[SemanticsProperties.ToggleableState] = if (item.done) ToggleableState.On else ToggleableState.Off
            }
            .padding(vertical = 2.dp)
    ) {
        if (row.taken) {
            PlanChatBits(row, onCheck, onMore, Modifier.fillMaxWidth())
        } else {
            // A name that would get less than half the row beside the button drops the button under it instead.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val density = LocalDensity.current
                val measurer = rememberTextMeasurer()
                val nameWide = with(density) {
                    measurer.measure(AnnotatedString(item.name), TextStyle(fontFamily = bodyFont, fontSize = 16.sp)).size.width > maxWidth.toPx() / 2
                }
                if (nameWide) {
                    Column(Modifier.fillMaxWidth()) {
                        PlanChatBits(row, onCheck, onMore, Modifier.fillMaxWidth())
                        PlanChatClaim(item, onClaim, Modifier.padding(start = 32.dp, top = 2.dp))
                    }
                } else {
                    FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                        PlanChatBits(row, onCheck, onMore, Modifier.weight(1f))
                        PlanChatClaim(item, onClaim)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanChatBits(row: PlanChatRow, onCheck: (Item) -> Unit, onMore: (Item) -> Unit, modifier: Modifier = Modifier) {
    val item = row.item
    Row(modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        PaperBox(item.done)
        Text(item.name, Modifier.weight(1f), color = if (item.done) paperMuted else paperInk, fontFamily = bodyFont, fontSize = 16.sp,
            textDecoration = if (item.done) TextDecoration.LineThrough else null)
        if (row.taken && row.getter != null) {
            Box(Modifier.padding(start = 8.dp).clearAndSetSemantics {}) {
                ElementTile(row.getter.symbol, side = 28.dp, color = paperInk, edge = paperMuted, back = Color.Transparent)
            }
        }
    }
}

@Composable
private fun PlanChatClaim(item: Item, onClaim: (Item) -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button) { onClaim(item) }
            .semantics { contentDescription = "i'll get this, " + item.name }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).border(1.dp, paperMuted, RoundedCornerShape(17.dp))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) { Text("i'll get this", color = paperInk, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1) }
    }
}

@Composable
private fun PlanChatAdd(onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text("add something", color = paperMuted, fontFamily = bodyFont, fontSize = 16.sp, maxLines = 1)
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(80) },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "add something" },
                textStyle = TextStyle(fontFamily = bodyFont, fontSize = 16.sp, color = paperInk, lineHeight = 22.sp),
                cursorBrush = SolidColor(paperInk),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { thingName(text)?.let { onAdd(it); text = "" } })
            )
        }
        if (text.isNotEmpty()) {
            Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { thingName(text)?.let { onAdd(it); text = "" } }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center) {
                Text("add", color = paperInk, fontFamily = bodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textDecoration = TextDecoration.Underline)
            }
        }
    }
}
