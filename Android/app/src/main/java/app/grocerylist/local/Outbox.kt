package app.grocerylist.local

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Sends changes to shared lists that were still waiting when the app left the screen.
 *
 * It only sends. The answer is left for the next time the list is open, because a list that is open in the background
 * would not notice that its file changed. Until then the changes stay marked as waiting and are sent once more, which
 * the server ignores.
 */
internal object Outbox {
    const val JOB = 73
    /** Sends changes to one list, after the last change this phone has. */
    var send: ((Context) -> (String, Long, JSONArray) -> JSONObject)? =
        if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_PUBLISHABLE_KEY.isBlank()) null
        else { context -> HouseApi(context).let { api -> { list, after, ops -> api.rpc("sync", list, after = after, ops = ops) } } }

    /** The shared lists on this phone of whoever is signed in: id and file. */
    private fun lists(context: Context): List<Pair<String, String>> {
        val user = context.getSharedPreferences("house", 0).getString("uid", null) ?: return emptyList()
        val before = "shared-$user-"
        return context.databaseList().filter { it.startsWith(before) && it.endsWith(".db") }
            .map { it.removePrefix(before).removeSuffix(".db") to it }
    }

    /** Nobody can undo a held change any more: the screen it could be undone on is gone. Call it on [Memory.queue]. */
    fun release(context: Context) = lists(context).forEach { (_, file) ->
        runCatching { Memory(context, file).use { it.writableDatabase.release() } }
    }

    /** Called when the app leaves the screen, behind every save. Android runs the job once there is a connection, also after a restart. */
    fun schedule(context: Context) {
        Memory.queue.execute {
            // Saved before the job is planned, or it would go without them.
            release(context)
            if (send == null) return@execute
            val waiting = runCatching { lists(context).any { (_, file) ->
                Memory(context, file).use { it.readableDatabase.pending().length() > 0 }
            } }.getOrDefault(false)
            // Also when one is planned: it may be running and have looked before the newest change was typed. This one replaces it.
            if (waiting) context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(JOB, ComponentName(context, SendJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
        }
    }

    /** Blocks: call it on [Household.network]. True when it is worth trying again later. */
    fun flush(context: Context): Boolean {
        val send = send?.invoke(context) ?: return false
        var again = false
        // One list that is refused must not hold up the others.
        for ((list, file) in lists(context)) runCatching {
            val (after, batches) = Memory(context, file).use { it.readableDatabase.run { cursor() to batches() } }
            for (batch in batches) {
                // Not a member any more. The app sorts that out when it opens.
                if (!send(list, after, batch).has("house")) break
            }
        }.onFailure { if (it is IOException || it is AccountError && it.passing) again = true }
        return again
    }
}

class SendJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Household.network.execute { jobFinished(params, Outbox.flush(applicationContext)) }
        return true
    }
    override fun onStopJob(params: JobParameters) = true
}
