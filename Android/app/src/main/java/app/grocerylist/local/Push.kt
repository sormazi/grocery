package app.grocerylist.local

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

private const val LIST_CHANGES = "shared-list-changes"
private const val LIST_MESSAGES = "shared-list-messages"
private const val LIST_LINK = "grocerylist://list/"
private const val LINES = "groceryLines"
private const val ALERTED = "groceryAlerted"
private const val MESSAGES = "groceryMessages"
private const val LIST_CHANGE_ID = 5
private const val MESSAGE_ID = 6
private const val WEEK = 7 * 86_400_000L

private data class Line(val who: String, val text: String, val time: Long)

internal fun sharedListId(intent: Intent): String? =
    intent.dataString?.takeIf { it.startsWith(LIST_LINK) }?.removePrefix(LIST_LINK)

internal fun senderLetters(name: String): String {
    val parts = name.lowercase().split(Regex("[^\\p{L}]+")).filter(String::isNotEmpty)
    val own = parts.firstOrNull() ?: return name.trim().codePoints().toArray().take(1)
        .joinToString("") { String(Character.toChars(it)) }.ifEmpty { "?" }
    return own.take(1).uppercase() + own.drop(1).take(1)
}

/** Makes a list active before the screen opens. Ignores lists this account can't see. */
internal fun openSharedList(context: Context, id: String) {
    val prefs = context.getSharedPreferences("house", 0)
    val uid = prefs.getString("uid", null) ?: return
    if (summaries(prefs.getString("lists", null) ?: "[]").none { it.id == id }) return
    prefs.edit().putString("house", id).putString("file", "shared-$uid-$id.db").commit()
}

/** Notifications about what other members do on shared lists. */
internal class Push(private val context: Context) {
    companion object { private var tried = 0L }

    private val prefs = context.getSharedPreferences("house", 0)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val shortcuts get() = context.getSystemService(ShortcutManager::class.java)

    init { pruneShortcuts() }

    private fun channelOn(id: String) =
        manager.getNotificationChannel(id)?.importance != NotificationManager.IMPORTANCE_NONE

    val allowed: Boolean get() = manager.areNotificationsEnabled() && (
        if (manager.getNotificationChannel(LIST_MESSAGES) == null) channelOn(LIST_CHANGES)
        else channelOn(LIST_CHANGES) || channelOn(LIST_MESSAGES)
    )

    fun muted(list: String) = list in prefs.getStringSet("muted", null).orEmpty()
    fun mute(list: String, on: Boolean) {
        val now = prefs.getStringSet("muted", null).orEmpty()
        prefs.edit().putStringSet("muted", if (on) now + list else now - list).apply()
        if (on) clear(list)
    }

    fun clear(list: String) {
        manager.cancel(list, LIST_CHANGE_ID)
        manager.cancel(list, MESSAGE_ID)
    }

    /** Tells the server where to reach this phone. Repeats weekly, or when the account or address changes. */
    fun register(api: HouseApi, network: Executor) {
        pruneShortcuts()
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
        runCatching {
            val sm = shortcuts ?: return@runCatching
            val ids = sm.dynamicShortcuts.map { it.id }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && ids.isNotEmpty()) sm.removeLongLivedShortcuts(ids)
            sm.removeAllDynamicShortcuts()
        }
        clearAllNotifications()
        val token = prefs.getString("pushTo", null)?.substringAfter(' ') ?: return
        tried = 0
        runCatching { api.device(token, false) }
        runCatching { Tasks.await(FirebaseMessaging.getInstance().deleteToken(), 5, TimeUnit.SECONDS) }
    }

    private fun clearAllNotifications() {
        manager.activeNotifications.forEach {
            if (it.id == LIST_CHANGE_ID || it.id == MESSAGE_ID) manager.cancel(it.tag, it.id)
        }
    }

    private fun currentListIds(): Set<String> =
        summaries(prefs.getString("lists", null) ?: "[]").mapNotNull { it.id }.toSet()

    private fun removeShortcuts(sm: ShortcutManager, ids: List<String>) {
        if (ids.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) sm.removeLongLivedShortcuts(ids)
        sm.removeDynamicShortcuts(ids)
    }

    private fun pruneShortcuts() {
        runCatching {
            val sm = shortcuts ?: return@runCatching
            val keep = currentListIds()
            val stale = sm.dynamicShortcuts.filter { it.id !in keep }.map { it.id }
            removeShortcuts(sm, stale)
        }
    }

    private fun ensureShortcut(list: String, title: String) {
        runCatching {
            val sm = shortcuts ?: return@runCatching
            if (list !in currentListIds()) return@runCatching
            val intent = Intent(context, GroceryActivity::class.java)
                .setAction(Intent.ACTION_VIEW).setData(Uri.parse(LIST_LINK + list))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val shortcut = ShortcutInfo.Builder(context, list)
                .setShortLabel(title)
                .setLongLabel(title)
                .setIcon(Icon.createWithResource(context, R.drawable.ic_grocery))
                .setIntent(intent)
                .setLongLived(true)
                .build()
            val existing = sm.dynamicShortcuts.filter { it.id != list }.sortedBy { it.lastChangedTimestamp }
            val limit = sm.maxShortcutCountPerActivity
            if (limit <= 0) return@runCatching
            val overflow = (existing.size + 1 - limit).coerceAtLeast(0)
            removeShortcuts(sm, existing.take(overflow).map { it.id })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                sm.pushDynamicShortcut(shortcut)
            } else {
                sm.setDynamicShortcuts(existing.drop(overflow) + shortcut)
            }
        }
    }

    private fun ensureChannels() {
        val changes = manager.getNotificationChannel(LIST_CHANGES) ?: NotificationChannel(
            LIST_CHANGES, "Shared list changes", NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "What other members do on your shared lists"
        }.also { manager.createNotificationChannel(it) }
        if (manager.getNotificationChannel(LIST_MESSAGES) == null) {
            val lowered = changes.importance < NotificationManager.IMPORTANCE_DEFAULT
            val silent = changes.sound == null
            val messages = NotificationChannel(LIST_MESSAGES, "Messages",
                if (lowered) changes.importance else NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Messages on your shared lists"
                if (silent) setSound(null, null) else setSound(changes.sound, changes.audioAttributes)
                if (!lowered && !silent) {
                    enableVibration(true)
                    changes.vibrationPattern?.let { setVibrationPattern(it) }
                } else {
                    enableVibration(false)
                }
            }
            manager.createNotificationChannel(messages)
        }
    }

    private fun parseMessages(raw: String?): List<Pair<String, String>>? {
        if (raw.isNullOrBlank()) return null
        return try {
            val array = JSONArray(raw)
            if (array.length() == 0) return null
            val out = ArrayList<Pair<String, String>>(array.length())
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val who = item.opt("who") as? String ?: return null
                val text = item.opt("text") as? String ?: return null
                if (who.isBlank() || text.isBlank()) return null
                out.add(who to text)
            }
            out
        } catch (_: Exception) { null }
    }

    private fun parseSaved(raw: String?, now: Long): List<Line> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val out = ArrayList<Line>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val who = item.opt("who") as? String ?: continue
                val text = item.opt("text") as? String ?: continue
                if (who.isBlank() || text.isBlank()) continue
                out.add(Line(who, text, item.optLong("time", now)))
            }
            out
        } catch (_: Exception) { emptyList() }
    }

    private fun openPending(list: String, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(context, requestCode, Intent(context, GroceryActivity::class.java)
            .setAction(Intent.ACTION_VIEW).setData(Uri.parse(LIST_LINK + list))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** One notification per list. New changes join it, and it only makes a sound again after a quiet spell. */
    @SuppressLint("MissingPermission")
    fun show(data: Map<String, String>, now: Long = System.currentTimeMillis()): Boolean {
        val list = data["house"] ?: return false
        pruneShortcuts()
        if (data["user"] != prefs.getString("uid", null) || muted(list) || Household.visible == list) return false
        val messages = parseMessages(data["messages"])
        val text = data["text"]?.takeIf(String::isNotBlank)
        if (messages == null && text == null) return false
        ensureChannels()
        if (!manager.areNotificationsEnabled()) return false
        var shown = false
        if (messages != null && channelOn(LIST_MESSAGES)) {
            showMessages(list, data["list"]?.ifBlank { null } ?: "shared list", messages, now)
            shown = true
        }
        val change = if (messages != null) data["changes"]?.takeIf(String::isNotBlank) else text
        if (change != null && channelOn(LIST_CHANGES)) {
            showChange(list, data, change, now)
            shown = true
        }
        return shown
    }

    private fun showChange(list: String, data: Map<String, String>, text: String, now: Long) {
        val before = manager.activeNotifications.firstOrNull { it.tag == list && it.id == LIST_CHANGE_ID }?.notification?.extras
        val lines = (before?.getStringArray(LINES).orEmpty().toList() + text).takeLast(6)
        val alerted = before?.getLong(ALERTED) ?: 0
        val quiet = now - alerted in 0..120_000
        val open = openPending(list, LIST_CHANGE_ID)
        val style = if (lines.size == 1) Notification.BigTextStyle().bigText(text)
            else Notification.InboxStyle().also { box -> lines.asReversed().forEach(box::addLine) }
        manager.notify(list, LIST_CHANGE_ID, Notification.Builder(context, LIST_CHANGES)
            .setSmallIcon(R.drawable.ic_grocery)
            .setContentTitle(data["list"]?.ifBlank { null } ?: "shared list")
            .setContentText(text).setStyle(style)
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(quiet)
            .addExtras(Bundle().apply {
                putStringArray(LINES, lines.toTypedArray())
                putLong(ALERTED, if (quiet) alerted else now)
            }).build())
    }

    private fun tile(who: String): Icon {
        val size = 64
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(255, 138, 102))
        val letters = senderLetters(who)
        val parts = letters.codePoints().toArray().map { String(Character.toChars(it)) }
        val first = parts.firstOrNull() ?: "?"
        val rest = parts.drop(1).joinToString("")
        val large = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; typeface = Typeface.DEFAULT_BOLD; textSize = 36f; textAlign = Paint.Align.LEFT
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; typeface = Typeface.DEFAULT_BOLD; textSize = 24f; textAlign = Paint.Align.LEFT
        }
        val gap = 1f
        val total = large.measureText(first) + if (rest.isEmpty()) 0f else gap + small.measureText(rest)
        val left = (size - total) / 2f
        val baseline = size / 2f - (large.descent() + large.ascent()) / 2f
        canvas.drawText(first, left, baseline, large)
        if (rest.isNotEmpty()) {
            canvas.drawText(rest, left + large.measureText(first) + gap, baseline, small)
        }
        return Icon.createWithBitmap(bitmap)
    }

    private fun showMessages(list: String, title: String, incoming: List<Pair<String, String>>, now: Long) {
        val before = manager.activeNotifications.firstOrNull { it.tag == list && it.id == MESSAGE_ID }?.notification?.extras
        val saved = parseSaved(before?.getString(MESSAGES), now)
        val all = (saved + incoming.map { (who, text) -> Line(who, text, now) }).takeLast(6)
        ensureShortcut(list, title)
        val people = HashMap<String, Person>()
        fun person(who: String): Person = people.getOrPut(who) {
            Person.Builder().setName(who).setKey(who).setIcon(tile(who)).build()
        }
        val style = Notification.MessagingStyle(Person.Builder().setName("you").build())
            .setConversationTitle(title)
            .setGroupConversation(true)
        all.forEach { line -> style.addMessage(Notification.MessagingStyle.Message(line.text, line.time, person(line.who))) }
        val publicVersion = Notification.Builder(context, LIST_MESSAGES)
            .setSmallIcon(R.drawable.ic_grocery)
            .setContentTitle("new message")
            .build()
        val stored = JSONArray()
        all.forEach { line -> stored.put(JSONObject().put("who", line.who).put("text", line.text).put("time", line.time)) }
        manager.notify(list, MESSAGE_ID, Notification.Builder(context, LIST_MESSAGES)
            .setSmallIcon(R.drawable.ic_grocery)
            .setContentTitle(title)
            .setStyle(style)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setShortcutId(list)
            .setContentIntent(openPending(list, MESSAGE_ID))
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .addExtras(Bundle().apply { putString(MESSAGES, stored.toString()) })
            .build())
    }
}

class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) { Push(applicationContext).show(message.data) }

    /** The next time the app opens it sends the new address. */
    override fun onNewToken(token: String) =
        applicationContext.getSharedPreferences("house", 0).edit().remove("pushTo").apply()
}
