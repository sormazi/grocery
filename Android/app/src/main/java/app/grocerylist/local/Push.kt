package app.grocerylist.local

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

internal const val LIST_CHANGES = "shared-list-changes"
private const val LIST_LINK = "grocerylist://list/"
private const val LINES = "groceryLines"
private const val ALERTED = "groceryAlerted"
private const val WEEK = 7 * 86_400_000L

internal fun sharedListId(intent: Intent): String? =
    intent.dataString?.takeIf { it.startsWith(LIST_LINK) }?.removePrefix(LIST_LINK)

/** Makes a list active before the screen opens. Ignores lists this account can't see. */
internal fun openSharedList(context: Context, id: String) {
    val prefs = context.getSharedPreferences("house", 0)
    val uid = prefs.getString("uid", null) ?: return
    if (summaries(prefs.getString("lists", null) ?: "[]").none { it.id == id }) return
    prefs.edit().putString("house", id).putString("file", "shared-$uid-$id.db").commit()
}

/** What a tap on a notification about a list does. */
internal fun opensList(context: Context, list: String): PendingIntent =
    PendingIntent.getActivity(context, 5, Intent(context, GroceryActivity::class.java)
        .setAction(Intent.ACTION_VIEW).setData(Uri.parse(LIST_LINK + list))
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

/** Changes nothing when it is there already, also not what the person set. */
internal fun createListChannel(context: Context) = context.getSystemService(NotificationManager::class.java)
    .createNotificationChannel(NotificationChannel(LIST_CHANGES, "Shared list changes",
        NotificationManager.IMPORTANCE_DEFAULT).apply { description = "What other members do on your shared lists" })

/** Notifications about what other members do on shared lists. */
internal class Push(private val context: Context) {
    companion object { private var tried = 0L }

    private val prefs = context.getSharedPreferences("house", 0)
    private val manager = context.getSystemService(NotificationManager::class.java)

    val allowed: Boolean get() = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(LIST_CHANGES)?.importance != NotificationManager.IMPORTANCE_NONE

    fun muted(list: String) = list in prefs.getStringSet("muted", null).orEmpty()
    fun mute(list: String, on: Boolean) {
        val now = prefs.getStringSet("muted", null).orEmpty()
        prefs.edit().putStringSet("muted", if (on) now + list else now - list).apply()
        if (on) clear(list) else PlanAlarms.changed(context)
    }

    fun clear(list: String) = manager.cancel(list, 5)

    /** Tells the server where to reach this phone. Repeats weekly, or when the account or address changes. */
    fun register(api: HouseApi, network: Executor) {
        val uid = prefs.getString("uid", null)
        val now = SystemClock.elapsedRealtime()
        if (!BuildConfig.PUSH || uid == null || !allowed || tried != 0L && now - tried < 600_000) return
        tried = now
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            val age = System.currentTimeMillis() - prefs.getLong("pushAt", 0)
            if (prefs.getString("pushTo", null) == "$uid $token" && age in 0..WEEK) return@addOnSuccessListener
            network.execute {
                if (prefs.getString("uid", null) != uid) return@execute
                runCatching { api.device(token, true) }.onSuccess {
                    prefs.edit().putString("pushTo", "$uid $token").putLong("pushAt", System.currentTimeMillis()).apply()
                }
            }
        }
    }

    /** Signing out stops pushes from both ends, so one of them failing is not enough to leak the list. */
    fun forget(api: HouseApi) {
        val token = prefs.getString("pushTo", null)?.substringAfter(' ') ?: return
        tried = 0
        runCatching { api.device(token, false) }
        runCatching { Tasks.await(FirebaseMessaging.getInstance().deleteToken(), 5, TimeUnit.SECONDS) }
    }

    /** One notification per list. New changes join it, and it only makes a sound again after a quiet spell. */
    @SuppressLint("MissingPermission")
    fun show(data: Map<String, String>, now: Long = System.currentTimeMillis()): Boolean {
        val list = data["house"] ?: return false
        val text = data["text"]?.takeIf(String::isNotBlank) ?: return false
        if (data["user"] != prefs.getString("uid", null) || muted(list) || Household.visible == list) return false
        manager.createNotificationChannel(NotificationChannel(LIST_CHANGES, "Shared list changes",
            NotificationManager.IMPORTANCE_DEFAULT).apply { description = "What other members do on your shared lists" })
        if (!allowed) return false
        val before = manager.activeNotifications.firstOrNull { it.tag == list && it.id == 5 }?.notification?.extras
        val lines = (before?.getStringArray(LINES).orEmpty().toList() + text).takeLast(6)
        val alerted = before?.getLong(ALERTED) ?: 0
        val quiet = now - alerted in 0..120_000
        val open = PendingIntent.getActivity(context, 5, Intent(context, GroceryActivity::class.java)
            .setAction(Intent.ACTION_VIEW).setData(Uri.parse(LIST_LINK + list))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val style = if (lines.size == 1) Notification.BigTextStyle().bigText(text)
            else Notification.InboxStyle().also { box -> lines.asReversed().forEach(box::addLine) }
        manager.notify(list, 5, Notification.Builder(context, LIST_CHANGES)
            .setSmallIcon(R.drawable.ic_grocery)
            .setContentTitle(data["list"]?.ifBlank { null } ?: "shared list")
            .setContentText(text).setStyle(style)
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(quiet)
            .addExtras(Bundle().apply {
                putStringArray(LINES, lines.toTypedArray())
                putLong(ALERTED, if (quiet) alerted else now)
            }).build())
        return true
    }
}

class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) { Push(applicationContext).show(message.data) }

    /** The next time the app opens it sends the new address. */
    override fun onNewToken(token: String) =
        applicationContext.getSharedPreferences("house", 0).edit().remove("pushTo").apply()
}
