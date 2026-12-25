package app.grocerylist.local

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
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

/** Survives rotation and the document picker. The recovery phrase is never stored. */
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
    /** Sealed bytes waiting for the user to pick where they go. */
    private var sealed: ByteArray? = null
    var askWhere by mutableStateOf(false)
    var chosen by mutableStateOf<ByteArray?>(null)
        private set
    var preview by mutableStateOf<RestoreCounts?>(null)
        private set
    var created by mutableLongStateOf(0)
        private set
    private var archive: Snapshot? = null
    private var base: Snapshot? = null
    var restored by mutableIntStateOf(0)
        private set

    private fun <T> work(label: String, failure: String, body: () -> T, done: (T) -> Unit) {
        if (busy.isNotEmpty()) return
        busy = label
        message = ""
        worker.execute {
            // OutOfMemoryError on a small phone must read as a failed backup, not a crash.
            val result = runCatching(body)
            main.post {
                busy = ""
                result.onSuccess(done).onFailure { message = (it as? BackupError)?.display ?: failure }
            }
        }
    }

    /** Runs behind pending list writes, so a snapshot never misses or splits one. */
    private fun <T> database(body: android.database.sqlite.SQLiteDatabase.() -> T): T = try {
        Memory.queue.submit(Callable { Memory(app, "memory.db").use { it.writableDatabase.body() } }).get()
    } catch (e: ExecutionException) { throw e.cause ?: e }

    fun seal(phrase: String) = work("locking backup…", "could not create a backup · try again", {
        val snapshot = database { snapshot() }
        val content = snapshot.encode(System.currentTimeMillis())
        check(decodeSnapshot(content).first == snapshot)
        Archive.seal(content, phrase)
    }) { sealed = it; askWhere = true }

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

    fun unlock(phrase: String) {
        val file = chosen ?: return
        work("unlocking…", "could not read this backup", {
            val (snapshot, time) = decodeSnapshot(Archive.open(file, phrase))
            Triple(snapshot, time, database { previewRestore(snapshot) })
        }) { (snapshot, time, result) ->
            archive = snapshot
            created = time
            base = result.first
            preview = result.second
        }
    }

    fun confirm() {
        val from = archive ?: return
        val expected = base ?: return
        preview = null
        work("restoring…", "nothing was changed · try again", { database { restore(from, expected) } }) {
            cancel()
            restored++
            message = "restored ${it.list} list items · ${it.home} home items · ${it.history} history entries"
        }
    }

    fun cancel() {
        chosen = null
        preview = null
        archive = null
        base = null
        message = ""
    }

    override fun onCleared() = worker.shutdown()
}

@Composable
internal fun BackupScreen(model: BackupModel, modifier: Modifier = Modifier, close: () -> Unit) {
    // Not saveable: a phrase must not reach saved instance state.
    var phrase by remember { mutableStateOf("") }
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
        phrase, { phrase = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("recovery phrase") },
        singleLine = true, enabled = idle,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
    )

    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = close) { Text("< inventory") }
        Text("back up & restore", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 10.sp)
        if (model.busy.isNotEmpty()) note(model.busy)
        if (model.message.isNotEmpty()) note(model.message)
        val preview = model.preview
        if (preview != null) {
            note("backup from ${date(model.created)}")
            note("will add ${preview.list} list items · ${preview.home} home items · ${preview.history} history entries (${preview.purchases} purchases)")
            if (preview.present > 0) note("${preview.present} already on this phone.")
            if (preview.kept > 0) note("${preview.kept} differ. this phone's version stays.")
            if (preview.erased > 0) note("${preview.erased} were removed on this phone and stay removed.")
            note("nothing on this phone is replaced or deleted. shared lists are not touched.")
            if (preview.changes == 0) note("nothing new to restore.")
            Row {
                TextButton(enabled = idle && preview.changes > 0, onClick = model::confirm) { Text("> confirm restore") }
                TextButton(enabled = idle, onClick = model::cancel) { Text("cancel") }
            }
        } else if (model.chosen != null) {
            note("enter the recovery phrase used for this backup.")
            phraseField()
            Row {
                TextButton(enabled = idle && phrase.isNotBlank(), onClick = { model.unlock(phrase) }) { Text("> unlock & preview") }
                TextButton(enabled = idle, onClick = model::cancel) { Text("cancel") }
            }
        } else {
            note("saves your personal list, home items and history in one locked file. shared lists, stores and device settings are not included.")
            note(if (model.last == 0L) "no backup saved from this phone yet." else "last backup ${date(model.last)}")
            phraseField()
            TextButton(enabled = idle, onClick = { phrase = Archive.suggestPhrase() }) { Text("> suggest a phrase") }
            note("use ${Archive.MIN_PHRASE} or more characters. write it down away from this phone. without it nobody can open the backup.")
            TextButton(enabled = idle && Archive.clean(phrase).length >= Archive.MIN_PHRASE, onClick = { model.seal(phrase) }) {
                Text("> save backup file")
            }
            HorizontalDivider()
            TextButton(enabled = idle, onClick = { runCatching { open.launch(arrayOf("*/*")) } }) { Text("> restore from a file") }
        }
    }
}
