package app.grocerylist.local

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

private fun some(count: Int, one: String, many: String) = if (count == 1) "1 $one" else "$count $many"
private fun savedStores(count: Int) = some(count, "saved store", "saved stores")

/** Leaves out what there is none of. */
private fun summary(counts: RestoreCounts, stores: Int, own: Int, lists: Int = 0) = listOfNotNull(
    counts.list.takeIf { it > 0 }?.let { some(it, "list item", "list items") },
    counts.home.takeIf { it > 0 }?.let { some(it, "home item", "home items") },
    counts.history.takeIf { it > 0 }?.let { some(it, "history entry", "history entries") },
    stores.takeIf { it > 0 }?.let(::savedStores),
    own.takeIf { it > 0 }?.let { some(it, "private list", "private lists") },
    lists.takeIf { it > 0 }?.let { some(it, "shared list", "shared lists") }
).joinToString(" · ")

/** Survives rotation and the document picker. The recovery phrase lives in memory only, until the user leaves the screen. */
internal class BackupModel(app: Application) : AndroidViewModel(app) {
    private val app get() = getApplication<Application>()
    private val prefs = app.getSharedPreferences("grocery_ui", 0)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    var busy by mutableStateOf("")
        private set
    var message by mutableStateOf("")
        private set
    var last by mutableLongStateOf(prefs.getLong("lastBackup", 0))
        private set
    var phrase by mutableStateOf("")
    private var openedWith: String? = null
    private var visit = 0
    /** Sealed bytes waiting for the user to pick where they go. */
    private var sealed: ByteArray? = null
    var askWhere by mutableStateOf(false)
    var chosen by mutableStateOf<ByteArray?>(null)
        private set
    var preview by mutableStateOf<RestoreCounts?>(null)
        private set
    var created by mutableLongStateOf(0)
        private set
    /** Saved stores in an online copy that this phone does not have yet. */
    var newStores by mutableStateOf(emptyList<Store>())
        private set
    /** Private lists in the backup that are not on this phone, or that hold more than they do here. */
    var newPrivate by mutableStateOf(emptyList<PrivateCopy>())
        private set
    /** Shared lists in the backup that this account is not in. */
    var newLists by mutableStateOf(emptyList<ListCopy>())
        private set
    /** Make new lists from [newLists]. Off until picked, because signing in with another email brings back the real ones. */
    var bring by mutableStateOf(false)
    /** The restore made lists on the server that the screen has not loaded. */
    var brought = false
    private var archive: Snapshot? = null
    private var afterRestore: ((String?) -> Unit)? = null
    /** The backup being previewed came from the server, not from a file. */
    var online by mutableStateOf(false)
        private set
    private var base: Snapshot? = null
    var restored by mutableIntStateOf(0)
        private set
    /** From the start of a restore until the screen shows its rows. A failed restore changes nothing and clears it. */
    var stale by mutableStateOf(false)
        private set
    fun reloaded() { if (busy != RESTORING) stale = false }

    private fun <T> work(label: String, failure: String, body: () -> T, failed: () -> Unit = {}, done: (T) -> Unit) {
        if (busy.isNotEmpty()) return
        busy = label
        message = ""
        worker.execute {
            // OutOfMemoryError on a small phone must read as a failed backup, not a crash.
            val result = runCatching(body)
            main.post {
                busy = ""
                result.onSuccess(done).onFailure { failed(); message = (it as? BackupError)?.display ?: failure }
            }
        }
    }

    /** Runs behind pending list writes, so a snapshot never misses or splits one. */
    private fun <T> database(body: android.database.sqlite.SQLiteDatabase.() -> T): T = try {
        Memory.queue.submit(Callable { Memory(app, "memory.db").use { it.writableDatabase.body() } }).get()
    } catch (e: ExecutionException) { throw e.cause ?: e }

    fun seal() {
        val phrase = phrase
        val started = visit
        work("locking backup…", "couldn't create the file. try again.", {
            val snapshot = database { snapshot() }
            val own = database { app.privateCopies() }
            val stores = GroceryData(app).stores
            val lists = try { Household.network.submit(Callable { sharedCopiesForFile(app) }).get() }
                catch (e: ExecutionException) { throw e.cause ?: e }
            val content = snapshot.encode(System.currentTimeMillis(), stores, lists, own)
            check(decodeSnapshot(content).first == snapshot && decodeStores(content) == stores && decodeLists(content) == lists && decodePrivate(content) == own)
            Archive.seal(content, phrase)
        }) {
            if (started == visit) { sealed = it; askWhere = true } else message = "file not saved"
        }
    }

    /** The user left the screen. A backup not yet handed to the picker would be out of date by the next visit. */
    fun leave() {
        visit++
        phrase = ""
        if (busy.isEmpty()) message = ""
        sealed = null
        askWhere = false
    }

    fun write(uri: Uri?) {
        val bytes = sealed
        sealed = null
        if (uri == null) { message = "file not saved"; return }
        if (bytes == null) { message = "backup interrupted. delete the empty file and try again."; return }
        work("saving and checking…", "couldn't check the file. save it again.", {
            app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
            check(app.contentResolver.openInputStream(uri)!!.use { it.readAtMost(Archive.FILE_LIMIT) }.contentEquals(bytes))
            System.currentTimeMillis()
        }) {
            last = it
            prefs.edit().putLong("lastBackup", it).apply()
            message = "file saved. keep a copy off this phone."
        }
    }

    fun choose(uri: Uri?) {
        if (uri == null) return
        cancel()
        work("reading file…", "couldn't read that file. try another.", {
            val bytes = app.contentResolver.openInputStream(uri)!!.use { it.readAtMost(Archive.FILE_LIMIT) }
                ?: throw BackupError("file is too large to be a wingding backup")
            bytes.also(Archive::check)
        }) { chosen = it }
    }

    /** An online copy. [restored] gets the phrase that opened it, or null when it had none. */
    fun found(copy: ByteArray, restored: (String?) -> Unit) {
        if (busy.isNotEmpty()) return
        cancel()
        online = true
        afterRestore = restored
        if (Archive.packed(copy)) return read("reading backup…", null) { Archive.unpack(copy) }
        try { Archive.check(copy); chosen = copy } catch (e: BackupError) { message = e.display }
    }

    fun unlock() {
        val file = chosen ?: return
        val phrase = phrase
        read("unlocking…", phrase) { Archive.open(file, phrase) }
    }

    private fun read(label: String, phrase: String?, open: () -> ByteArray) {
        work(label, "couldn't read this backup. try another.", {
            val content = open()
            val (snapshot, time) = decodeSnapshot(content)
            val own = decodePrivate(content)
            Triple(Triple(snapshot, decodeStores(content), decodeLists(content)), time, database { previewRestore(snapshot) to app.missingPrivate(own) })
        }) { (saved, time, found) ->
            val (result, own) = found
            newPrivate = own
            archive = saved.first
            newStores = GroceryData(app).missing(saved.second)
            newLists = missingLists(app, saved.third)
            openedWith = phrase
            created = time
            base = result.first
            preview = result.second
        }
    }

    fun confirm() {
        val from = archive ?: return
        val expected = base ?: return
        if (busy.isNotEmpty()) return
        val stores = newStores
        val own = newPrivate
        val lists = if (bring) newLists else emptyList()
        val after = afterRestore
        val used = openedWith
        preview = null
        stale = true
        work(RESTORING, "nothing changed. try again.", {
            val counts = database { restore(from, expected) }
            // The phone's own part is saved by now, so a failure here is told and can be tried again.
            val ownBack = own.isEmpty() || runCatching { database { app.restorePrivate(own) } }.isSuccess
            Triple(counts, ownBack, lists.isEmpty() || runCatching {
                Household.network.submit { bringBack(app, CloudBackup.server?.invoke(app) ?: HouseApi(app), lists) }.get()
            }.isSuccess)
        }, { stale = false }) { (counts, ownBack, listsBack) ->
            cancel()
            brought = lists.isNotEmpty()
            if (stores.isNotEmpty()) GroceryData(app).run { this.stores += missing(stores) }
            restored++
            val done = summary(counts, stores.size, if (ownBack) own.size else 0, if (listsBack) lists.size else 0)
            message = listOfNotNull("restored $done".takeIf { done.isNotEmpty() },
                "couldn't bring back every list. restore again to finish.".takeIf { !listsBack || !ownBack }).joinToString(". ")
            after?.invoke(used)
        }
    }

    /** Nothing in the backup is missing here, so an online copy counts as restored. */
    fun nothingToAdd() {
        val after = afterRestore
        val used = openedWith
        cancel()
        message = "already up to date."
        after?.invoke(used)
    }

    fun cancel() {
        chosen = null
        preview = null
        archive = null
        base = null
        newStores = emptyList()
        newLists = emptyList()
        newPrivate = emptyList()
        bring = false
        afterRestore = null
        online = false
        openedWith = null
        message = ""
    }

    override fun onCleared() = worker.shutdown()

    private companion object { const val RESTORING = "restoring…" }
}

private fun day(time: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time)).lowercase()

/** Only the time for something saved today. */
private fun moment(time: Long) = if (java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now())
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time)).lowercase() else day(time)

/** What is uploaded, and who can read it. Shown wherever backup can be turned on. */
internal const val DISCLOSURE = "every day, saves all your lists, home items, history and stores with their locations to our server. " +
    "wingding's operators can read it unless you add a recovery phrase."

internal const val RESTORE = "restore"
internal const val ENCRYPTION = "encryption"
internal const val EXPORT = "export file"

/** The switch and four things to do. [part] is the one that is open, or empty. The screen's own back button closes it. */
@Composable
internal fun BackupScreen(app: GroceryActivity, part: String, onPart: (String) -> Unit, modifier: Modifier = Modifier) {
    val model = app.backup
    val cloud = app.cloud
    val household = app.household
    val activity = LocalActivity.current
    DisposableEffect(model) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                model.leave()
                cloud.left()
                if (model.busy.isEmpty()) model.cancel()
            }
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream"), model::write)
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), model::choose)
    LaunchedEffect(model.askWhere) {
        if (model.askWhere) {
            model.askWhere = false
            val day = java.time.LocalDate.now()
            runCatching { create.launch("wingding-$day.grocerybackup") }.onFailure { model.write(null) }
        }
    }
    // The session is stored before the account status arrives, so wait for that to finish.
    LaunchedEffect(cloud.wanted, household.uid, household.busy) {
        if (cloud.wanted && household.uid != null && !household.busy) cloud.begin(model)
    }
    LaunchedEffect(Unit) { cloud.refresh() }
    val idle = model.busy.isEmpty() && cloud.busy.isEmpty()
    var confirm by rememberSaveable { mutableStateOf("") }

    val preview = model.preview
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(model.busy, model.message, cloud.busy, cloud.message.takeIf { preview == null }.orEmpty()).filter(String::isNotEmpty).forEach { StatusNote(friendlyMessage(it)) }
            when {
                preview != null -> Preview(app, preview, idle)
                model.chosen != null -> {
                    Note("enter this backup's recovery phrase.")
                    PhraseField(model.phrase, idle, { model.phrase = it }) { if (model.phrase.isNotBlank()) model.unlock() }
                    NoticeButton("unlock", idle && model.phrase.isNotBlank(), Modifier.fillMaxWidth(), model::unlock)
                    Note("without the phrase, this backup can't be opened.", quiet = true)
                }
                cloud.wanted && household.uid == null -> SignInForm(household)
                cloud.wanted -> StatusNote("signing in…")
                part == RESTORE -> {
                    val another = { cloud.switchEmail(); household.run("logout") }
                    if (cloud.none && household.uid != null) NoticeButton("use another email", idle && !household.busy, Modifier.fillMaxWidth(), another)
                    else if (cloud.configured && cloud.copies.isEmpty()) {
                        if (household.uid == null) Note("sign in with the email you used before.")
                        NoticeButton(if (household.uid == null) "sign in" else "find backup", idle, Modifier.fillMaxWidth()) { cloud.want(restore = true) }
                    } else Copies(app, idle)
                    if (cloud.configured && household.uid != null) {
                        if (cloud.switching && !household.busy && household.message.isNotEmpty()) StatusNote(friendlyMessage(household.message))
                        if (!cloud.none) TextButton(enabled = idle && !household.busy, onClick = another) { Text("> use another email") }
                        Note(if (cloud.on) "signs you out and stops backups. saved ones stay online." else "signs you out first.", quiet = true)
                    }
                    TextButton(enabled = idle, onClick = { runCatching { open.launch(arrayOf("*/*")) } }) { Text("> choose file") }
                }
                part == ENCRYPTION -> Encryption(app, idle) { confirm = it }
                part == EXPORT -> {
                    val ready = idle && Archive.clean(model.phrase).length >= Archive.MIN_PHRASE
                    Note("one locked file with all your lists, home items, history and stores.")
                    PhraseField(model.phrase, idle, { model.phrase = it }) { if (ready) model.seal() }
                    Note("write it down. without it, nobody can open the file.", quiet = true)
                    TextButton(enabled = idle, onClick = { model.phrase = Archive.suggestPhrase() }) { Text("> generate") }
                    NoticeButton("save file", ready, Modifier.fillMaxWidth(), model::seal)
                    if (model.last > 0) Note("last saved · ${moment(model.last)}", quiet = true)
                }
                else -> {
                    if (cloud.configured) {
                        Toggle("backup", cloud.on || cloud.starting, idle) {
                            if (cloud.on || cloud.starting) cloud.pause() else if (household.uid != null) cloud.enable() else cloud.want(restore = false)
                        }
                        if (cloud.needsPhrase) {
                            val ready = idle && model.phrase.isNotBlank()
                            fun start() = cloud.startWith(model.phrase) { model.phrase = "" }
                            Note("enter the recovery phrase of your older backups to start.")
                            PhraseField(model.phrase, idle, { model.phrase = it }) { if (ready) start() }
                            NoticeButton("start", ready, Modifier.fillMaxWidth(), ::start)
                            TextButton(enabled = idle, onClick = { cloud.turnOn(null) }) { Text("> go without") }
                            Note("wingding's operators can read new backups then.", quiet = true)
                        } else if (cloud.starting) {
                            if (idle) OutlineButton("try again", onClick = cloud::enable)
                        } else if (!cloud.on) Note(DISCLOSURE)
                        else {
                            Note(if (cloud.last == 0L) "nothing saved yet"
                                else "last saved · ${moment(cloud.last)}" + if (cloud.checked > cloud.last) ". nothing new since." else "", quiet = true)
                            if (cloud.problem.isNotEmpty()) {
                                StatusNote("last backup failed: ${friendlyMessage(cloud.problem)}")
                                OutlineButton("try again", idle, onClick = cloud::save)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Column {
                        TextButton(enabled = idle, onClick = {
                            onPart(RESTORE)
                            if (cloud.configured && household.uid != null) cloud.want(restore = true)
                        }) { Text("> $RESTORE") }
                        if (cloud.on) TextButton(enabled = idle, onClick = { onPart(ENCRYPTION) }) {
                            Text("> $ENCRYPTION · ${if (cloud.locked) "on" else "off"}")
                        }
                        TextButton(enabled = idle, onClick = { onPart(EXPORT) }) { Text("> $EXPORT") }
                        if (cloud.configured && household.uid != null)
                            TextButton(enabled = idle, onClick = { confirm = "delete" }) { Text("> delete backups", color = muted) }
                    }
                }
            }
        }
        // Under the thumb, and in view however long the text above is.
        if (preview != null) Row(Modifier.padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview.changes + model.newStores.size + model.newPrivate.size > 0 || model.bring) {
                OutlineButton("cancel", idle, onClick = model::cancel)
                NoticeButton("restore", idle, Modifier.weight(1f), model::confirm)
            } else NoticeButton("done", idle, Modifier.weight(1f), model::nothingToAdd)
        }
    }
    if (confirm.isNotEmpty()) {
        val (title, text, action) = when (confirm) {
            "delete" -> Triple("delete backups?", "every online backup is deleted and backup turns off. this can't be undone. this phone keeps its data.", "delete")
            "decrypt" -> Triple("remove encryption?", "online backups are replaced with one that wingding's operators can read.", "remove")
            else -> Triple("replace backups?", "online backups are replaced with one that only this phrase opens. we can't recover a lost phrase.", "replace")
        }
        AppDialog(
            onDismissRequest = { confirm = "" }, title = { Text(title) }, text = { Text(text) },
            confirmButton = {
                TextButton(onClick = {
                    when (confirm) {
                        "delete" -> cloud.turnOff()
                        "decrypt" -> cloud.setPhrase(null)
                        else -> { cloud.setPhrase(model.phrase); model.phrase = "" }
                    }
                    if (confirm != "delete") onPart("")
                    confirm = ""
                }) { Text(action) }
            },
            dismissButton = { TextButton(onClick = { confirm = "" }) { Text("cancel") } }
        )
    }
}

@Composable
private fun PhraseField(value: String, enabled: Boolean, onChange: (String) -> Unit, done: () -> Unit) = OutlinedTextField(
    value, { onChange(it.take(200)) }, Modifier.fillMaxWidth(), label = { Text("recovery phrase") },
    supportingText = { Text("${Archive.MIN_PHRASE} or more characters") }, singleLine = true, enabled = enabled,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    keyboardActions = KeyboardActions(onDone = { done() })
)

@Composable
private fun Preview(app: GroceryActivity, preview: RestoreCounts, idle: Boolean) {
    val model = app.backup
    val cloud = app.cloud
    val changes = preview.changes + model.newStores.size + model.newPrivate.size + if (model.bring) model.newLists.size else 0
    Note("backup from ${day(model.created)}")
    Text(if (changes == 0) "nothing new to restore." else "adds ${summary(preview, model.newStores.size, model.newPrivate.size, if (model.bring) model.newLists.size else 0)}")
    if (preview.kept > 0) Note("${preview.kept} differ. this phone's version stays.", quiet = true)
    if (preview.erased > 0) Note("${preview.erased} you removed stay removed.", quiet = true)
    if (changes > 0) Note("nothing here is replaced or deleted.", quiet = true)
    SharedLists(app, idle)
    if (!model.online) return
    if (cloud.restoring && !cloud.on) {
        Toggle("back up this phone", cloud.keep, idle) { cloud.keep = !cloud.keep }
        Note(DISCLOSURE, quiet = true)
    }
    Older(app, idle)
}

/** Shared lists come back by signing in. The copies here are for when that is not possible. */
@Composable
private fun SharedLists(app: GroceryActivity, idle: Boolean) {
    val model = app.backup
    val here = app.household.lists.count { it.shared }
    if (here > 0) Note("${some(here, "shared list is", "shared lists are")} already here.", quiet = true)
    val missing = model.newLists
    if (missing.isEmpty()) return
    val names = missing.take(3).joinToString { it.name } + if (missing.size > 3) " and ${missing.size - 3} more" else ""
    if (app.household.uid == null) return Note("sign in to get shared lists back: $names.")
    Note("not in this account: $names. try your other email first.")
    Toggle("add as new", model.bring, idle) { model.bring = !model.bring }
    if (model.bring) Note("only you are in them until you invite others.", quiet = true)
}

/** The newest one is the suggestion. */
@Composable
private fun Copies(app: GroceryActivity, idle: Boolean) {
    val newest = app.cloud.copies.firstOrNull() ?: return
    NoticeButton("restore ${moment(newest.at)}", idle, Modifier.fillMaxWidth()) { app.cloud.open(newest, app.backup) }
    Older(app, idle)
}

@Composable
private fun Older(app: GroceryActivity, idle: Boolean) {
    var shown by rememberSaveable { mutableStateOf(false) }
    val older = app.cloud.copies.drop(1)
    if (older.isEmpty()) return
    Fold("other backups", shown) { shown = !shown }
    if (shown) older.forEach { copy ->
        TextButton(enabled = idle, onClick = { app.cloud.open(copy, app.backup) }) { Text("  ${day(copy.at)}") }
    }
}

@Composable
private fun Encryption(app: GroceryActivity, idle: Boolean, confirm: (String) -> Unit) {
    val model = app.backup
    val locked = app.cloud.locked
    val ready = idle && Archive.clean(model.phrase).length >= Archive.MIN_PHRASE
    Note(if (locked) "on. only your recovery phrase opens your backups." else "off. wingding's operators can read your backups.")
    PhraseField(model.phrase, idle, { model.phrase = it }) { if (ready) confirm("encrypt") }
    Note("write it down. you need it on a new phone, and we can't recover it.", quiet = true)
    TextButton(enabled = idle, onClick = { model.phrase = Archive.suggestPhrase() }) { Text("> generate") }
    NoticeButton(if (locked) "change phrase" else "encrypt", ready, Modifier.fillMaxWidth()) { confirm("encrypt") }
    if (locked) TextButton(enabled = idle, onClick = { confirm("decrypt") }) { Text("remove encryption", color = muted) }
}
