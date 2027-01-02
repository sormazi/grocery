package app.grocerylist.local

/** A null id is the personal list, and [isPrivate] ids are more lists on this phone. Null count means not yet cached. */
internal data class ListSummary(
    val id: String?, val name: String, val temporary: Boolean,
    val ownerId: String?, val unchecked: Int? = null
)

internal interface ListDirectory {
    val lists: List<ListSummary>
    val activeList: ListSummary
    fun selectList(id: String?)
    /** On this phone only, so it needs no account. */
    fun createPrivate(name: String, temporary: Boolean)
    /** Shared, so it needs one. */
    fun createList(name: String, temporary: Boolean)
    fun renameList(name: String)
    fun acceptInvite(linkOrCode: String)
    fun dismissInvite()
    fun deleteList()
}

internal val Household.directory: ListDirectory get() = this

internal const val INVITE_URL = "https://getwingding.com/join/"

/** Every start an invite link can have. Links sent from older versions keep working. */
internal val inviteStarts = listOf(INVITE_URL, "https://grocery-invite.grocery-pilot-7c61985.workers.dev/grocery/join/",
    "https://sormazi.github.io/grocery/join/", "grocerylist://join/")

/** What is shared with a link. [group] links also let people add items in a browser. */
internal fun inviteText(code: String, list: String, group: Boolean) =
    (if (group) "add to our list \"$list\". no app needed:" else "\"$list\" on wingding. see it here, no app needed:") + "\n" + INVITE_URL + code

internal fun inviteCode(value: String): String? {
    // People also paste the whole message, not only the link in it.
    val text=value.trim()
    val at=inviteStarts.take(2).maxOf { text.indexOf(it) }
    val input=if (at>0) text.substring(at).split(Regex("\\s"))[0] else text
    val raw=input.removePrefix(inviteStarts.firstOrNull { input.startsWith(it) } ?: "")
    return runCatching { java.util.UUID.fromString(raw).toString() }.getOrNull()
        ?.takeIf { it.equals(raw, true) }
}

/** The invite this launch came from. */
internal fun inviteLink(intent: android.content.Intent): String? = intent.dataString?.takeIf { uri ->
    inviteStarts.any { uri.startsWith(it) }
}?.let(::inviteCode)

/** Which list an invite link opens, kept for links this account sent or joined with. */
internal const val LINK = "link-"

/** The list behind an invite, when this account is already on it. */
internal fun joinedList(context: android.content.Context, code: String): String? {
    val prefs = context.getSharedPreferences("house", 0)
    if (prefs.getString("uid", null) == null) return null
    val id = prefs.getString(LINK + code, null) ?: return null
    return id.takeIf { summaries(prefs.getString("lists", null) ?: "[]").any { list -> list.id == id } }
}

internal const val PERSONAL = "personal"

/** The personal list has no server row, so its name stays on this phone. */
internal var android.content.Context.personalName: String
    get() = getSharedPreferences("grocery_ui", 0).getString("personalName", null) ?: PERSONAL
    set(value) = getSharedPreferences("grocery_ui", 0).edit().putString("personalName", value).apply()

internal fun summaries(json: String, personal: String = PERSONAL, own: List<ListSummary> = emptyList()): List<ListSummary> = buildList {
    add(ListSummary(null, personal, false, null))
    addAll(own)
    org.json.JSONArray(json).objects().forEach {
        add(ListSummary(it.getString("id"), it.getString("name"),
            it.getBoolean("temporary"), it.getString("owner")))
    }
}
