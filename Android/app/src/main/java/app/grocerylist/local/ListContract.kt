package app.grocerylist.local

/** A null id is the local personal list. Null count means not yet cached. */
internal data class ListSummary(
    val id: String?, val name: String, val temporary: Boolean,
    val ownerId: String?, val unchecked: Int? = null
)

internal interface ListDirectory {
    val lists: List<ListSummary>
    val activeList: ListSummary
    fun selectList(id: String?)
    fun createList(name: String, temporary: Boolean)
    fun renameList(name: String)
    fun acceptInvite(linkOrCode: String)
    fun dismissInvite()
    fun deleteList()
}

internal val Household.directory: ListDirectory get() = this

internal const val INVITE_URL = "https://grocery-invite.grocery-pilot-7c61985.workers.dev/grocery/join/"

internal fun inviteCode(value: String): String? {
    val input=value.trim()
    val raw=when {
        input.startsWith(INVITE_URL) -> input.removePrefix(INVITE_URL)
        input.startsWith("https://sormazi.github.io/grocery/join/") -> input.substringAfter("/join/")
        input.startsWith("grocerylist://join/") -> input.removePrefix("grocerylist://join/")
        else -> input
    }
    return runCatching { java.util.UUID.fromString(raw).toString() }.getOrNull()
        ?.takeIf { it.equals(raw, true) }
}

internal const val PERSONAL = "personal"

/** The personal list has no server row, so its name stays on this phone. */
internal var android.content.Context.personalName: String
    get() = getSharedPreferences("grocery_ui", 0).getString("personalName", null) ?: PERSONAL
    set(value) = getSharedPreferences("grocery_ui", 0).edit().putString("personalName", value).apply()

internal fun summaries(json: String, personal: String = PERSONAL): List<ListSummary> = buildList {
    add(ListSummary(null, personal, false, null))
    org.json.JSONArray(json).objects().forEach {
        add(ListSummary(it.getString("id"), it.getString("name"),
            it.getBoolean("temporary"), it.getString("owner")))
    }
}
