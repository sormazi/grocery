package app.grocerylist.local

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Online backup of the personal list. The rules are described in BACKUP.md, the server side is in supabase/backup/.

internal interface BackupServer { fun call(function: String, body: JSONObject): JSONObject }

/** Keeps the recovery phrase on this phone, so a locked backup can be saved without asking for it each time. */
internal interface PhraseBox {
    fun seal(phrase: String): String
    fun open(sealed: String): String
}

private object KeystoreBox : PhraseBox {
    private const val ALIAS = "grocery-backup"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            generateKey()
        }
    }
    override fun seal(phrase: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(phrase.toByteArray()), Base64.NO_WRAP)
    }
    override fun open(sealed: String): String {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }
}

/** What is remembered between launches, and the save itself. [save] blocks: call it on [Household.network]. */
internal object CloudBackup {
    var server: ((Context) -> BackupServer)? =
        if (BuildConfig.CLOUD_BACKUP && BuildConfig.SUPABASE_URL.isNotBlank()) { context -> HouseApi(context) } else null
    var box: PhraseBox = KeystoreBox
    const val LIMIT = 2 shl 20
    const val JOB = 71

    fun prefs(context: Context) = context.getSharedPreferences("cloud_backup", Context.MODE_PRIVATE)
    private fun user(context: Context) = context.getSharedPreferences("house", Context.MODE_PRIVATE).getString("uid", null)

    /** On belongs to one account. Signing in as someone else never sends this phone's list to them. */
    fun on(context: Context): Boolean {
        val user = user(context) ?: return false
        return server != null && prefs(context).getString("on", null) == user
    }

    /** Random for each install, so a new phone's copies sit next to the old one's instead of replacing them. */
    fun device(context: Context): String = prefs(context).run {
        getString("device", null) ?: UUID.randomUUID().toString().also { edit().putString("device", it).commit() }
    }

    fun turnOn(context: Context, phrase: String?) {
        val user = user(context) ?: throw AccountError("sign in again")
        val edit = prefs(context).edit().putString("on", user).remove("saved").remove("last").remove("problem").remove("paused")
        if (phrase == null) edit.remove("phrase") else edit.putString("phrase", box.seal(phrase))
        check(edit.commit())
    }

    /** Null saves without a phrase. The next save also removes every copy made under the old choice. */
    fun setPhrase(context: Context, phrase: String?) {
        val edit = prefs(context).edit().putInt("replace", prefs(context).getInt("replace", 0) + 1)
        if (phrase == null) edit.remove("phrase") else edit.putString("phrase", box.seal(phrase))
        check(edit.commit())
    }

    /** After erasing history, so older online copies do not keep it. Remembered until a save goes through. */
    fun replaceCopies(context: Context) {
        if (on(context) || prefs(context).contains("paused")) prefs(context).run { edit().putInt("replace", getInt("replace", 0) + 1).commit() }
    }

    /** Stops saving from this phone. The copies stay online, and the phrase stays here so nothing is ever saved unlocked by surprise. */
    fun pause(context: Context) {
        val user = prefs(context).getString("on", null) ?: return
        check(prefs(context).edit().putString("paused", user).remove("on").commit())
        context.getSystemService(JobScheduler::class.java).cancel(JOB)
    }

    /** Picks up after [pause] with the same phrase. False when this account did not pause here. */
    fun resume(context: Context): Boolean {
        val user = user(context) ?: return false
        if (prefs(context).getString("paused", null) != user) return false
        return prefs(context).edit().putString("on", user).remove("paused").remove("problem").commit()
    }

    fun forget(context: Context) {
        val device = device(context)
        prefs(context).edit().clear().putString("device", device).commit()
        context.getSystemService(JobScheduler::class.java).cancel(JOB)
    }

    private class Content(val replace: Int, val snapshot: Snapshot, val stores: List<Store>)

    fun save(context: Context, server: BackupServer) {
        if (!on(context)) return
        val prefs = prefs(context)
        // Read together on the list's own queue, so an erase is either fully in this copy or fully in the next.
        val content = try {
            Memory.queue.submit(Callable {
                Content(prefs.getInt("replace", 0), Memory(context, "memory.db").use { it.writableDatabase.snapshot() }, GroceryData(context).stores)
            }).get()
        } catch (e: ExecutionException) { throw e.cause ?: e }
        val replace = content.replace > prefs.getInt("replaced", 0)
        val nothing = content.stores.isEmpty() && content.snapshot.run { checklist.isEmpty() && stock.isEmpty() && events.isEmpty() && retired.isEmpty() }
        if (nothing && !replace) return
        val sealed = prefs.getString("phrase", null)
        val print = MessageDigest.getInstance("SHA-256").digest("${content.snapshot}${content.stores}".toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (!replace && print == prefs.getString("saved", null)) return
        val bytes = content.snapshot.encode(System.currentTimeMillis(), content.stores).let { plain ->
            // A phrase that cannot be read must never turn into an unlocked copy.
            if (sealed == null) Archive.pack(plain) else Archive.seal(plain, runCatching { box.open(sealed) }.getOrNull()
                ?: throw AccountError("enter your recovery phrase again"))
        }
        if (bytes.size > LIMIT) throw AccountError("too much history to save online. export a file instead.")
        val response = server.call("save_backup", JSONObject().put("device", device(context))
            .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP)).put("replace_all", replace))
        val at = response.getLong("saved_ms")
        // The user may have signed out or changed the phrase while this was on its way.
        if (!on(context)) return
        prefs.edit().putString("saved", print).putLong("last", at).putInt("replaced", content.replace).remove("problem").commit()
    }

    /** Called when the app leaves the screen. Android runs it once there is a connection, even after the app is closed. */
    fun schedule(context: Context) {
        if (!on(context)) return
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(JobInfo.Builder(JOB, ComponentName(context, CloudJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
    }
}

class CloudJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val server = CloudBackup.server?.invoke(applicationContext) ?: return false
        Household.network.execute {
            val error = runCatching { CloudBackup.save(applicationContext, server) }.exceptionOrNull()
            // No connection is worth another try. A refusal is shown in settings and tried again after the next visit.
            if (error != null && error !is IOException && CloudBackup.on(applicationContext)) CloudBackup.prefs(applicationContext).edit()
                .putString("problem", (error as? AccountError)?.display ?: (error as? BackupError)?.display ?: "couldn't save online").commit()
            jobFinished(params, error is IOException)
        }
        return true
    }
    override fun onStopJob(params: JobParameters) = true
}

internal data class Copy(val id: String, val device: String, val at: Long)

/** The online half of the backup screen. Restoring itself goes through [BackupModel], with its preview and merge rules. */
internal class CloudModel(app: Application) : AndroidViewModel(app) {
    private val app get() = getApplication<Application>()
    private val prefs = CloudBackup.prefs(app)
    private val main = Handler(Looper.getMainLooper())
    private val server by lazy { CloudBackup.server?.invoke(app) }
    val configured get() = CloudBackup.server != null

    var on by mutableStateOf(false)
        private set
    var last by mutableLongStateOf(0)
        private set
    var locked by mutableStateOf(false)
        private set
    var problem by mutableStateOf("")
        private set
    var busy by mutableStateOf("")
        private set
    var message by mutableStateOf("")
        private set
    /** The user asked for a backup and still has to sign in. */
    var wanted by mutableStateOf(false)
    var copies by mutableStateOf<List<Copy>>(emptyList())
        private set
    /** Copies from another phone were found, and the user has not yet restored or skipped them. */
    var deciding by mutableStateOf(false)
        private set

    /** What signing in is for: bringing a backup back, or saving this phone. */
    var restoring by mutableStateOf(false)
        private set
    /** While [restoring]: also back up this phone from now on. Off until the user picks it. */
    var keep by mutableStateOf(false)
    /** Paused on this phone, with copies still online. */
    var paused by mutableStateOf(false)
        private set

    init { refresh() }

    fun want(restore: Boolean) {
        restoring = restore
        keep = false
        message = ""
        wanted = true
    }

    fun pause() {
        CloudBackup.pause(app)
        copies = emptyList()
        message = ""
        refresh()
    }

    fun refresh() {
        on = CloudBackup.on(app)
        paused = prefs.contains("paused")
        last = prefs.getLong("last", 0)
        locked = prefs.contains("phrase")
        problem = prefs.getString("problem", null).orEmpty()
    }

    private fun <T> work(label: String, body: (BackupServer) -> T, done: (T) -> Unit = {}) {
        val server = server ?: return
        if (busy.isNotEmpty()) return
        busy = label
        message = ""
        Household.network.execute {
            val result = runCatching { body(server) }
            main.post {
                busy = ""
                refresh()
                result.onSuccess(done).onFailure {
                    message = (it as? AccountError)?.display ?: (it as? BackupError)?.display ?: "no connection. try again."
                }
            }
        }
    }

    private fun list(server: BackupServer) = server.call("list_backups", JSONObject()).getJSONArray("copies").objects()
        .map { Copy(it.getString("id"), it.getString("device"), it.getLong("saved_ms")) }

    /** Looks before saving anything, so a new phone offers the old one's copy first. */
    fun begin(backup: BackupModel) {
        wanted = false
        if (restoring) return work("finding backups…", ::list) {
            copies = it
            if (it.isEmpty()) message = "no backup found for this email." else open(it.first(), backup)
        }
        if (CloudBackup.resume(app)) { refresh(); return save() }
        val device = CloudBackup.device(app)
        work("finding backups…", { list(it).filter { copy -> copy.device != device } }) {
            copies = it
            deciding = it.isNotEmpty()
            if (deciding) open(it.first(), backup) else turnOn(null)
        }
    }

    fun open(copy: Copy, backup: BackupModel) = work("opening backup…", {
        val content = it.call("read_backup", JSONObject().put("copy", copy.id)).optString("content")
        if (content.isEmpty()) throw AccountError("that backup is gone. choose another.")
        Base64.decode(content, Base64.NO_WRAP)
    }) { bytes -> backup.found(bytes) { phrase -> if (on) save() else if (!restoring || keep) turnOn(phrase) } }

    /** [phrase] is the one that opened the restored copy, so a locked backup stays locked on the new phone. */
    fun turnOn(phrase: String?) = work("saving…", {
        CloudBackup.turnOn(app, phrase)
        saveOrSchedule(it)
    }) {
        copies = emptyList()
        deciding = false
    }

    fun save() = work("saving…", ::saveOrSchedule)

    fun setPhrase(phrase: String?) = work("saving…", {
        CloudBackup.setPhrase(app, phrase)
        saveOrSchedule(it)
    })

    /** Being offline is not a failure here: the job sends it later. */
    private fun saveOrSchedule(server: BackupServer) {
        try { CloudBackup.save(app, server) } catch (_: IOException) { CloudBackup.schedule(app) }
    }

    fun turnOff() = work("deleting backups…", {
        it.call("delete_backups", JSONObject())
        CloudBackup.forget(app)
    }) { copies = emptyList(); message = "backups deleted. backup is off." }

    /** Copies stay online for the next sign-in. Only this phone stops. */
    fun signedOut() {
        CloudBackup.forget(app)
        wanted = false
        copies = emptyList()
        deciding = false
        message = ""
        refresh()
    }
}
