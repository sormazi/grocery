package app.grocerylist.local

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.concurrent.TimeUnit

internal data class CloudSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val email: String,
    val expiresAt: Long
)

internal data class CloudMember(val userId: String, val role: String, val joinedAt: String)
internal data class CloudInvite(val id: String, val expiresAt: String, val usedAt: String?, val revokedAt: String?)
internal data class CloudListItem(
    val id: String, val name: String, val checked: Boolean, val position: Int,
    val updatedAt: String, val updatedBy: String, val deletedAt: String?
)
internal data class CloudStock(
    val id: String, val name: String, val room: String, val level: String,
    val updatedAt: String, val updatedBy: String, val deletedAt: String?
)
internal data class CloudPurchase(
    val id: String, val tripId: String, val itemId: String, val name: String,
    val purchasedAt: String, val deletedAt: String?
)
internal data class HouseholdSummary(
    val id: String, val name: String, val role: String, val ownerId: String,
    val members: List<CloudMember>, val invites: List<CloudInvite>
)
internal data class SharedSnapshot(
    val list: List<CloudListItem>, val inventory: List<CloudStock>, val purchases: List<CloudPurchase>
)
internal data class QueuedCloudChange(val id: String, val action: String, val payload: JSONObject)

private class SessionVault(context: Context) {
    private val prefs = context.getSharedPreferences("secure-session", Context.MODE_PRIVATE)
    private val alias = "grocery-supabase-session"

    @Synchronized fun load(): CloudSession? {
        return runCatching {
            val encoded = prefs.getString("session", null) ?: return null
            val encrypted = JSONObject(String(Base64.decode(encoded, Base64.NO_WRAP), StandardCharsets.UTF_8))
            val iv = Base64.decode(encrypted.getString("iv"), Base64.NO_WRAP)
            val ciphertext = Base64.decode(encrypted.getString("data"), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val value = JSONObject(String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8))
            CloudSession(value.getString("access"), value.getString("refresh"), value.getString("user"),
                value.getString("email"), value.getLong("expires"))
        }.getOrElse { clear(); null }
    }

    @Synchronized fun save(session: CloudSession) {
        val value = JSONObject().put("access", session.accessToken).put("refresh", session.refreshToken)
            .put("user", session.userId).put("email", session.email).put("expires", session.expiresAt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = JSONObject().put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(cipher.doFinal(value.toString().toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP))
        prefs.edit().putString("session", Base64.encodeToString(encrypted.toString().toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)).commit()
    }

    @Synchronized fun clear() { prefs.edit().clear().commit() }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
}

internal class HouseholdClient(context: Context) {
    private val app = context.applicationContext
    private val vault = SessionVault(app)
    private val prefs = app.getSharedPreferences("cloud-household", Context.MODE_PRIVATE)
    private val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val anonKey = BuildConfig.SUPABASE_ANON_KEY
    private val http = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS).build()
    private val arrivalHttp = http.newBuilder().callTimeout(2, TimeUnit.SECONDS)
        .connectTimeout(1, TimeUnit.SECONDS).readTimeout(1, TimeUnit.SECONDS).build()
    private val monitor = Any()
    @Volatile private var current: CloudSession? = null
    val configured get() = baseUrl.startsWith("https://") && anonKey.isNotBlank()
    val session: CloudSession? get() = current ?: vault.load().also { current = it }
    val activeHouseholdId: String? get() = prefs.getString("householdId", null)
    fun migrationConfirmed(householdId: String) = prefs.getBoolean("migrated:${session?.userId}:$householdId", false)
    fun markMigrationConfirmed(householdId: String) {
        prefs.edit().putBoolean("migrated:${session?.userId}:$householdId", true).apply()
    }

    fun sendCode(email: String) {
        checkConfigured()
        request("/auth/v1/otp", "POST", JSONObject().put("email", email.trim()).put("create_user", true), authenticated = false)
    }

    fun verifyCode(email: String, code: String): CloudSession {
        checkConfigured()
        val body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "email")
        val response = request("/auth/v1/verify", "POST", body, authenticated = false) as? JSONObject
            ?: throw IOException("Unexpected sign-in response.")
        val user = response.getJSONObject("user")
        return CloudSession(response.getString("access_token"), response.getString("refresh_token"),
            user.getString("id"), user.optString("email", email.trim()),
            System.currentTimeMillis() + response.optLong("expires_in", 3600) * 1000L).also {
            vault.save(it); current = it
        }
    }

    fun signOut() {
        runCatching { request("/auth/v1/logout", "POST", JSONObject(), authenticated = true) }
        current = null
        vault.clear()
    }

    fun deleteAccount() {
        val signed = requireSession()
        val response = requestRaw("/functions/v1/delete-account", "POST", JSONObject(), signed.accessToken)
        response.use {
            if (!it.isSuccessful && it.code != 204) throw apiError(it)
        }
        current = null
        vault.clear()
        prefs.edit().remove("householdId").remove("householdRole").remove("householdName").remove("userId").apply()
    }

    fun createHousehold(name: String): String = rpc("create_household", JSONObject().put("p_name", name)).toString().trim('"')
    fun createInvite(householdId: String): JSONObject {
        val result = rpc("create_household_invite", JSONObject().put("p_household_id", householdId))
        return if (result is JSONArray) result.getJSONObject(0) else result as JSONObject
    }
    fun joinHousehold(token: String): String = rpc("join_household", JSONObject().put("p_token", token)).toString().trim('"')
    fun leaveHousehold(householdId: String) { rpc("leave_household", JSONObject().put("p_household_id", householdId)) }
    fun removeMember(householdId: String, userId: String) {
        rpc("remove_household_member", JSONObject().put("p_household_id", householdId).put("p_user_id", userId))
    }
    fun revokeInvite(householdId: String, inviteId: String) {
        rpc("revoke_household_invite", JSONObject().put("p_household_id", householdId).put("p_invite_id", inviteId))
    }
    fun transferOwnership(householdId: String, userId: String) {
        rpc("transfer_household_ownership", JSONObject().put("p_household_id", householdId).put("p_user_id", userId))
    }

    fun findMembership(): Pair<String, String>? {
        val user = requireSession().userId
        val rows = array("/rest/v1/household_members?select=household_id,role&user_id=eq.$user&limit=1")
        if (rows.length() == 0) return null
        return rows.getJSONObject(0).getString("household_id") to rows.getJSONObject(0).getString("role")
    }

    fun household(id: String): HouseholdSummary {
        val house = array("/rest/v1/households?select=id,name,owner_id&id=eq.$id&limit=1")
        check(house.length() == 1) { "Household is no longer available." }
        val h = house.getJSONObject(0)
        val membersJson = array("/rest/v1/household_members?select=user_id,role,joined_at&household_id=eq.$id&order=joined_at.asc")
        val members = (0 until membersJson.length()).map { membersJson.getJSONObject(it).let { row ->
            CloudMember(row.getString("user_id"), row.getString("role"), row.getString("joined_at"))
        } }
        val invites = if (session?.userId == h.getString("owner_id")) {
            val rows = array("/rest/v1/household_invites?select=id,expires_at,used_at,revoked_at&household_id=eq.$id&order=created_at.desc")
            (0 until rows.length()).map { rows.getJSONObject(it).let { row ->
                CloudInvite(row.getString("id"), row.getString("expires_at"), row.optString("used_at").takeIf(String::isNotEmpty),
                    row.optString("revoked_at").takeIf(String::isNotEmpty))
            } }
        } else emptyList()
        return HouseholdSummary(id, h.getString("name"), findMembership()?.second ?: "member", h.getString("owner_id"), members, invites)
    }

    fun snapshot(id: String): SharedSnapshot {
        val listJson = array("/rest/v1/shared_list_items?select=id,name,checked,position,updated_at,updated_by,deleted_at&household_id=eq.$id&order=position.asc,updated_at.asc")
        val list = (0 until listJson.length()).map { listJson.getJSONObject(it).let { row ->
            CloudListItem(row.getString("id"), row.getString("name"), row.optBoolean("checked"), row.optInt("position"),
                row.getString("updated_at"), row.getString("updated_by"), row.optString("deleted_at").takeIf(String::isNotEmpty))
        } }
        val stockJson = array("/rest/v1/shared_inventory_items?select=id,name,room,level,updated_at,updated_by,deleted_at&household_id=eq.$id&order=name.asc")
        val stock = (0 until stockJson.length()).map { stockJson.getJSONObject(it).let { row ->
            CloudStock(row.getString("id"), row.getString("name"), row.getString("room"), row.getString("level"),
                row.getString("updated_at"), row.getString("updated_by"), row.optString("deleted_at").takeIf(String::isNotEmpty))
        } }
        val purchasesJson = array("/rest/v1/shared_purchases?select=id,trip_id,item_id,name,purchased_at,deleted_at&household_id=eq.$id&order=purchased_at.asc")
        val purchases = (0 until purchasesJson.length()).map { purchasesJson.getJSONObject(it).let { row ->
            CloudPurchase(row.getString("id"), row.getString("trip_id"), row.getString("item_id"), row.getString("name"),
                row.getString("purchased_at"), row.optString("deleted_at").takeIf(String::isNotEmpty))
        } }
        return SharedSnapshot(list, stock, purchases)
    }

    fun refreshArrivalList(householdId: String): List<Item>? {
        val signed = session ?: return null
        if (!configured || signed.expiresAt - System.currentTimeMillis() < 5_000) return null
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/shared_list_items?select=id,name,checked,position,deleted_at&household_id=eq.$householdId&order=position.asc,updated_at.asc")
            .header("apikey", anonKey).header("Authorization", "Bearer ${signed.accessToken}")
            .header("Accept", "application/json").build()
        val rows = arrivalHttp.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            JSONArray(response.body?.string().orEmpty())
        }
        val remote = (0 until rows.length()).map { rows.getJSONObject(it).let { row ->
            CloudListItem(row.getString("id"), row.getString("name"), row.optBoolean("checked"),
                row.optInt("position"), "", "", row.optString("deleted_at").takeIf(String::isNotEmpty))
        } }
        return Memory(app).use { memory ->
            val db = memory.readableDatabase
            val pending = db.rawQuery("SELECT entity_id FROM sync_outbox WHERE household_id=? AND user_id=?",
                arrayOf(householdId, signed.userId)).use { cursor ->
                buildSet { while (cursor.moveToNext()) cursor.getString(0)?.let(::add) }
            }
            val localById = db.listItems().associateBy(Item::id)
            val remoteIds = remote.map(CloudListItem::id).toSet()
            val merged = mutableListOf<Item>()
            remote.filter { it.deletedAt == null }.forEach { item ->
                if (item.id in pending) localById[item.id]?.let(merged::add)
                else merged += Item(item.name, item.checked, item.id)
            }
            localById.values.filter { it.id in pending && it.id !in remoteIds }
                .forEach { merged += it }
            merged
        }
    }

    fun pushChanges(householdId: String, changes: List<JSONObject>) {
        if (changes.isEmpty()) return
        val batch = JSONArray()
        changes.take(500).forEach(batch::put)
        rpc("apply_household_changes", JSONObject().put("p_household_id", householdId).put("p_changes", batch))
    }

    fun saveActiveHousehold(id: String?, role: String? = null, name: String? = null) {
        val edit = prefs.edit()
        if (id == null) edit.remove("householdId").remove("householdRole").remove("householdName")
        else edit.putString("householdId", id).putString("householdRole", role).putString("householdName", name)
        edit.putString("userId", session?.userId).apply()
    }

    fun activeUserMatches(): Boolean = session?.userId != null && prefs.getString("userId", null) == session?.userId

    fun subscribe(householdId: String, onChanged: () -> Unit): RealtimeSubscription {
        checkConfigured()
        return RealtimeSubscription(http, baseUrl, anonKey, ::requireSession, householdId, onChanged).also { it.start() }
    }

    fun deleteQueued(ids: List<String>) {
        if (ids.isEmpty()) return
        Memory(app).use { memory ->
            val db = memory.writableDatabase
            db.beginTransaction()
            try {
                db.delete("sync_outbox", "id IN (${ids.joinToString(",") { "?" }})", ids.toTypedArray())
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
    }

    fun queuedChanges(householdId: String): List<QueuedCloudChange> = Memory(app).use { memory ->
        val userId = requireSession().userId
        memory.readableDatabase.rawQuery("SELECT id,action,payload FROM sync_outbox WHERE household_id=? AND user_id=? ORDER BY created_at,id LIMIT 500",
            arrayOf(householdId, userId)).use { rows ->
            buildList { while (rows.moveToNext()) add(QueuedCloudChange(rows.getString(0), rows.getString(1), JSONObject(rows.getString(2)))) }
        }
    }

    fun pendingEntities(householdId: String): Set<String> = Memory(app).use { memory ->
        val userId = requireSession().userId
        memory.readableDatabase.rawQuery("SELECT entity_id FROM sync_outbox WHERE household_id=? AND user_id=?",
            arrayOf(householdId, userId)).use { rows ->
            buildSet { while (rows.moveToNext()) rows.getString(0)?.let(::add) }
        }
    }

    fun changeJson(change: QueuedCloudChange): JSONObject {
        val userId = requireSession().userId
        val payload = JSONObject(change.payload.toString())
        val millis = payload.optLong("at_ms", System.currentTimeMillis())
        payload.remove("at_ms")
        return payload.put("id", change.id).put("action", change.action)
            .put("updated_at", java.time.Instant.ofEpochMilli(millis).toString()).put("updated_by", userId)
    }

    private fun rpc(name: String, body: JSONObject): Any {
        val result = request("/rest/v1/rpc/$name", "POST", body, authenticated = true)
        return result
    }

    private fun array(path: String) = request(path, "GET", null, authenticated = true) as JSONArray

    private fun request(path: String, method: String, body: JSONObject?, authenticated: Boolean): Any {
        val token = if (authenticated) requireSession().accessToken else null
        val response = requestRaw(path, method, body, token)
        response.use {
            if (!it.isSuccessful) throw apiError(it)
            val text = it.body?.string().orEmpty()
            if (text.isBlank()) return JSONObject()
            return if (text.trimStart().startsWith("[")) JSONArray(text) else if (text.trimStart().startsWith("{")) JSONObject(text) else text
        }
    }

    private fun requestRaw(path: String, method: String, body: JSONObject?, token: String?): Response {
        checkConfigured()
        val builder = Request.Builder().url(baseUrl + path).header("apikey", anonKey)
            .header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        val requestBody = body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())
        builder.method(method, when (method) { "GET", "HEAD" -> null; else -> requestBody ?: ByteArray(0).toRequestBody(null) })
        return http.newCall(builder.build()).execute()
    }

    private fun apiError(response: Response): IOException {
        val text = response.body?.string().orEmpty()
        val message = runCatching { JSONObject(text).optString("msg").ifEmpty { JSONObject(text).optString("message") } }.getOrNull()
        return IOException(message?.takeIf(String::isNotBlank) ?: "Cloud request failed (${response.code}).")
    }

    private fun requireSession(): CloudSession = session?.let { value ->
        if (value.expiresAt - System.currentTimeMillis() > 60_000) value else refresh(value)
    } ?: throw IOException("Sign in to use household sync.")

    @Synchronized private fun refresh(stale: CloudSession): CloudSession = synchronized(monitor) {
        val latest = session ?: throw IOException("Sign in to use household sync.")
        if (latest.expiresAt - System.currentTimeMillis() > 60_000) return@synchronized latest
        val response = request("/auth/v1/token?grant_type=refresh_token", "POST",
            JSONObject().put("refresh_token", latest.refreshToken), authenticated = false) as JSONObject
        val user = response.getJSONObject("user")
        CloudSession(response.getString("access_token"), response.getString("refresh_token"), user.getString("id"),
            user.optString("email", latest.email), System.currentTimeMillis() + response.optLong("expires_in", 3600) * 1000L)
            .also { vault.save(it); current = it }
    }

    private fun checkConfigured() {
        if (!configured) throw IOException("Household sync needs a Supabase project URL and publishable anon key in the Android build properties.")
    }
}

internal class RealtimeSubscription(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val anonKey: String,
    private val session: () -> CloudSession,
    private val householdId: String,
    private val onChanged: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var closed = false
    private var ref = 0
    private var reconnectDelay = 2_000L
    private val heartbeat = object : Runnable {
        override fun run() {
            val current = socket
            if (closed || current == null) return
            current.send(JSONObject().put("topic", "phoenix").put("event", "heartbeat")
                .put("payload", JSONObject()).put("ref", (++ref).toString()).toString())
            handler.postDelayed(this, 25_000)
        }
    }

    @Synchronized fun start() = connect()

    @Synchronized private fun connect() {
        if (closed || socket != null) return
        val wsUrl = baseUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") +
            "/realtime/v1/websocket?apikey=${encode(anonKey)}&vsn=1.0.0"
        socket = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectDelay = 2_000L
                val current = runCatching { session() }.getOrNull() ?: run { webSocket.close(1000, "session expired"); return }
                val next = (++ref).toString()
                val changes = JSONArray()
                listOf("shared_list_items", "shared_inventory_items", "shared_purchases", "household_members").forEach { table ->
                    changes.put(JSONObject().put("event", "*").put("schema", "public").put("table", table)
                        .put("filter", "household_id=eq.$householdId"))
                }
                val config = JSONObject().put("broadcast", JSONObject().put("ack", false).put("self", false))
                    .put("presence", JSONObject().put("key", "")).put("postgres_changes", changes)
                val join = JSONObject().put("topic", "realtime:household:$householdId").put("event", "phx_join")
                    .put("payload", JSONObject().put("config", config).put("access_token", current.accessToken))
                    .put("ref", next).put("join_ref", next)
                webSocket.send(join.toString())
                handler.removeCallbacks(heartbeat)
                handler.postDelayed(heartbeat, 25_000)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = runCatching { JSONObject(text) }.getOrNull() ?: return
                val event = message.optString("event")
                if (event == "postgres_changes") onChanged()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = reconnect()
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = reconnect()
        })
    }

    @Synchronized private fun reconnect() {
        socket = null
        handler.removeCallbacks(heartbeat)
        if (closed) return
        val delay = reconnectDelay
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(60_000L)
        handler.postDelayed({ connect() }, delay)
    }

    @Synchronized fun stop() {
        closed = true
        handler.removeCallbacks(heartbeat)
        socket?.close(1000, "screen closed")
        socket = null
    }
    private fun encode(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}



internal fun android.database.sqlite.SQLiteDatabase.observeSharedClock(
    snapshot: SharedSnapshot, householdId: String, userId: String
) {
    (snapshot.list.map { it.id to it.updatedAt } + snapshot.inventory.map { it.id to it.updatedAt }).forEach { (id, updatedAt) ->
        val timestamp = runCatching { java.time.Instant.parse(updatedAt).toEpochMilli() }.getOrNull() ?: return@forEach
        execSQL("""INSERT INTO sync_clock(household_id,user_id,entity_id,last_at) VALUES(?,?,?,?)
            ON CONFLICT(household_id,user_id,entity_id) DO UPDATE SET last_at=MAX(sync_clock.last_at,excluded.last_at)""",
            arrayOf(householdId, userId, id, timestamp))
    }
}

internal fun android.database.sqlite.SQLiteDatabase.mergeSharedSnapshot(
    snapshot: SharedSnapshot, pending: Set<String>, householdId: String, userId: String, migrationConfirmed: Boolean
) {
    observeSharedClock(snapshot, householdId, userId)
    val protected = pending + rawQuery("SELECT entity_id FROM sync_outbox WHERE household_id=? AND user_id=?",
        arrayOf(householdId, userId)).use { rows ->
        buildSet { while (rows.moveToNext()) rows.getString(0)?.let(::add) }
    }
    val pendingPurchases = rawQuery("SELECT action,payload FROM sync_outbox WHERE household_id=? AND user_id=? AND action IN ('purchase','purchase_delete')",
        arrayOf(householdId, userId)).use { rows ->
        buildSet { while (rows.moveToNext()) {
            val payload = JSONObject(rows.getString(1))
            add("${payload.optString("trip_id")}:${payload.optString("item_id")}")
        } }
    }
    val localItems = listItems()
    val remoteIds = snapshot.list.map(CloudListItem::id).toSet()
    val tombstones = snapshot.list.filter { it.deletedAt != null }.map(CloudListItem::id).toSet()
    val localById = localItems.associateBy(Item::id)
    val merged = mutableListOf<Item>()
    snapshot.list.filter { it.deletedAt == null }.sortedWith(compareBy(CloudListItem::position, CloudListItem::updatedAt, CloudListItem::id))
        .forEach { cloud ->
            val local = localById[cloud.id]
            if (cloud.id in protected) local?.let(merged::add)
            else merged += Item(cloud.name, cloud.checked, cloud.id)
        }
    localItems.filter { item -> item.id !in tombstones && (item.id in protected || item.id !in remoteIds) }
        .filterNot { item -> merged.any { it.id == item.id } }.forEach { merged.add(it) }
    saveList(merged)

    val localStock = rawQuery("SELECT id,name,room,level FROM stock ORDER BY rowid", null).use { rows ->
        buildList { while (rows.moveToNext()) add(Stock(rows.getString(0), rows.getString(1), rows.getString(2), rows.getString(3))) }
    }
    val localByName = localStock.associateBy { normalized(it.name) }
    val remoteDeleted = snapshot.inventory.filter { it.deletedAt != null }.map(CloudStock::id).toSet()
    for (id in remoteDeleted) if (id !in protected) delete("stock", "id=?", arrayOf(id))
    val remoteActive = snapshot.inventory.filter { it.deletedAt == null }
        .groupBy { normalized(it.name) }.values.map { rows ->
            rows.maxWithOrNull(compareBy<CloudStock>({ it.updatedAt }, { it.updatedBy }, { it.id }))!!
        }
    for (cloud in remoteActive) {
        val local = localByName[normalized(cloud.name)]
        if (cloud.id in protected || local?.id?.let { it in protected } == true) continue
        if (local != null && local.id != cloud.id) {
            execSQL("""DELETE FROM events WHERE stock_id=? AND action='purchase' AND EXISTS
                (SELECT 1 FROM events e WHERE e.trip_id=events.trip_id AND e.stock_id=? AND e.action='purchase')""",
                arrayOf(local.id, cloud.id))
            execSQL("UPDATE events SET stock_id=? WHERE stock_id=?", arrayOf(cloud.id, local.id))
            delete("stock", "id=?", arrayOf(local.id))
        }
        val keepLocal = local != null && (local.id in protected || !migrationConfirmed && local.id != cloud.id)
        val room = if (keepLocal) local!!.room else cloud.room
        val level = if (keepLocal) local!!.level else cloud.level
        execSQL("INSERT OR REPLACE INTO stock(id,name,room,level) VALUES(?,?,?,?)",
            arrayOf(cloud.id, normalized(cloud.name), room, level))
    }
    for (local in localStock) {
        if (local.id in protected || local.id in snapshot.inventory.map(CloudStock::id) ||
            local.id in remoteDeleted || remoteActive.any { normalized(it.name) == normalized(local.name) }
        ) continue
        if (local.name !in remoteActive.map(CloudStock::name)) {
            // Local-only rows are retained so pulling shared data never erases phone data.
            execSQL("INSERT OR IGNORE INTO stock(id,name,room,level) VALUES(?,?,?,?)",
                arrayOf(local.id, local.name, local.room, local.level))
        }
    }

    for (purchase in snapshot.purchases) {
        if ("${purchase.tripId}:${purchase.itemId}" in pendingPurchases) continue
        if (purchase.deletedAt != null) {
            delete("events", "trip_id=? AND item_id=? AND action='purchase'", arrayOf(purchase.tripId, purchase.itemId))
            continue
        }
        val stock = rawQuery("SELECT id,name FROM stock WHERE name=?", arrayOf(normalized(purchase.name))).use { rows ->
            if (rows.moveToFirst()) rows.getString(0) to rows.getString(1) else null
        } ?: run {
            val id = snapshot.inventory.firstOrNull { normalized(it.name) == normalized(purchase.name) }?.id
                ?: java.util.UUID.nameUUIDFromBytes("grocery-household-history:${purchase.name}".toByteArray(StandardCharsets.UTF_8)).toString()
            id to normalized(purchase.name)
        }
        val at = runCatching { java.time.Instant.parse(purchase.purchasedAt).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        execSQL("INSERT OR IGNORE INTO events(item_id,name,action,source,at_ms,trip_id,stock_id,value) VALUES(?,?,'purchase','household',?,?,?,'have')",
            arrayOf(purchase.itemId, stock.second, at, purchase.tripId, stock.first))
    }
}
