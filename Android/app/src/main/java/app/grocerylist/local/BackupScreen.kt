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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

private fun savedStores(count: Int) = if (count == 1) "1 saved store" else "$count saved stores"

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
    private var archive: Snapshot? = null
    private var afterRestore: ((String?) -> Unit)? = null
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
        work("locking backup…", "could not create a backup · try again", {
            val snapshot = database { snapshot() }
            val content = snapshot.encode(System.currentTimeMillis())
            check(decodeSnapshot(content).first == snapshot)
            Archive.seal(content, phrase)
        }) {
            if (started == visit) { sealed = it; askWhere = true } else message = "backup not saved"
        }
    }

    /** The user left the screen. A backup not yet handed to the picker would be out of date by the next visit. */
    fun leave() {
        visit++
        phrase = ""
        sealed = null
        askWhere = false
    }

    fun write(uri: Uri?) {
        val bytes = sealed
        sealed = null
        if (uri == null) { message = "backup not saved"; return }
        if (bytes == null) { message = "backup was interrupted · delete the empty file and try again"; return }
        work("saving and checking…", "could not check the saved file · save it again or choose another place", {
            app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
            check(app.contentResolver.openInputStream(uri)!!.use { it.readAtMost(Archive.FILE_LIMIT) }.contentEquals(bytes))
            System.currentTimeMillis()
        }) {
            last = it
            prefs.edit().putLong("lastBackup", it).apply()
            message = "saved and checked. now keep a copy off this phone, such as a cloud drive or computer."
        }
    }

    fun choose(uri: Uri?) {
        if (uri == null) return
        cancel()
        work("reading file…", "could not read that file · try again", {
            val bytes = app.contentResolver.openInputStream(uri)!!.use { it.readAtMost(Archive.FILE_LIMIT) }
                ?: throw BackupError("file is too large to be a grocery backup")
            bytes.also(Archive::check)
        }) { chosen = it }
    }

    /** An online copy. [restored] gets the phrase that opened it, or null when it had none. */
    fun found(copy: ByteArray, restored: (String?) -> Unit) {
        if (busy.isNotEmpty()) return
        cancel()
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
        work(label, "could not read this backup", {
            val content = open()
            val (snapshot, time) = decodeSnapshot(content)
            Triple(snapshot to decodeStores(content), time, database { previewRestore(snapshot) })
        }) { (saved, time, result) ->
            archive = saved.first
            newStores = GroceryData(app).missing(saved.second)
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
        val after = afterRestore
        val used = openedWith
        preview = null
        stale = true
        work(RESTORING, "nothing was changed · try again", { database { restore(from, expected).also { runCatching(::sortAgain) } } }, { stale = false }) {
            cancel()
            if (stores.isNotEmpty()) GroceryData(app).run { this.stores += missing(stores) }
            restored++
            message = "restored ${it.list} list items · ${it.home} home items · ${it.history} history entries" +
                if (stores.isEmpty()) "" else " · ${savedStores(stores.size)}"
            after?.invoke(used)
        }
    }

    fun cancel() {
        chosen = null
        preview = null
        archive = null
        base = null
        newStores = emptyList()
        afterRestore = null
        openedWith = null
        message = ""
    }

    override fun onCleared() = worker.shutdown()

    private companion object { const val RESTORING = "restoring…" }
}

@Composable
internal fun BackupScreen(
    model: BackupModel, modifier: Modifier = Modifier, files: Boolean = true,
    online: @Composable () -> Unit = {}, close: () -> Unit
) {
    val activity = LocalActivity.current
    DisposableEffect(model) {
        onDispose { if (activity?.isChangingConfigurations != true) model.leave() }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream"), model::write)
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), model::choose)
    LaunchedEffect(model.askWhere) {
        if (model.askWhere) {
            model.askWhere = false
            val day = java.time.LocalDate.now()
            runCatching { create.launch("grocery-$day.grocerybackup") }.onFailure { model.write(null) }
        }
    }
    val idle = model.busy.isEmpty()
    fun date(time: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time)).lowercase()

    @Composable fun note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)
    @Composable fun phraseField() = OutlinedTextField(
        model.phrase, { model.phrase = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("recovery phrase") },
        singleLine = true, enabled = idle,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
    )

    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = close) { Text(if (files) "< settings" else "< back") }
        Text("back up & restore", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 10.sp)
        if (model.busy.isNotEmpty()) note(model.busy)
        if (model.message.isNotEmpty()) note(model.message)
        val preview = model.preview
        if (preview != null) {
            note("backup from ${date(model.created)}")
            note("will add ${preview.list} list items · ${preview.home} home items · ${preview.history} history entries (${preview.purchases} purchases)")
            if (model.newStores.isNotEmpty()) note("and ${savedStores(model.newStores.size)}.")
            if (preview.present > 0) note("${preview.present} already on this phone.")
            if (preview.kept > 0) note("${preview.kept} differ. this phone's version stays.")
            if (preview.erased > 0) note("${preview.erased} were removed on this phone and stay removed.")
            note("nothing on this phone is replaced or deleted. shared lists are not touched.")
            val changes = preview.changes + model.newStores.size
            if (changes == 0) note("nothing new to restore.")
            Row {
                TextButton(enabled = idle && changes > 0, onClick = model::confirm) { Text("> confirm restore") }
                TextButton(enabled = idle, onClick = model::cancel) { Text("cancel") }
            }
        } else if (model.chosen != null) {
            note("enter the recovery phrase used for this backup.")
            phraseField()
            Row {
                TextButton(enabled = idle && model.phrase.isNotBlank(), onClick = model::unlock) { Text("> unlock & preview") }
                TextButton(enabled = idle, onClick = model::cancel) { Text("cancel") }
            }
        } else {
            online()
            if (!files) return@Column
            Text("backup file", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 9.sp)
            note("saves your personal list, home items and history in one locked file. shared lists, stores and device settings are not included.")
            note(if (model.last == 0L) "no backup saved from this phone yet." else "last backup ${date(model.last)}")
            phraseField()
            TextButton(enabled = idle, onClick = { model.phrase = Archive.suggestPhrase() }) { Text("> suggest a phrase") }
            note("use ${Archive.MIN_PHRASE} or more characters. write it down away from this phone. without it nobody can open the backup.")
            TextButton(enabled = idle && Archive.clean(model.phrase).length >= Archive.MIN_PHRASE, onClick = model::seal) {
                Text("> save backup file")
            }
            HorizontalDivider()
            TextButton(enabled = idle, onClick = { runCatching { open.launch(arrayOf("*/*")) } }) { Text("> restore from a file") }
        }
    }
}
