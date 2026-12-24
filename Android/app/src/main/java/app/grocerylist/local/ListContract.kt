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

// Core replaces this checkpoint adapter when the implementation lands.
internal val Household.directory: ListDirectory get() = object : ListDirectory {
    override val activeList = ListSummary(house, if (house == null) "personal" else "shared", false, ownerId)
    override val lists = listOf(activeList)
    private fun pending() { message = "list update pending" }
    override fun selectList(id: String?) = pending()
    override fun createList(name: String, temporary: Boolean) = pending()
    override fun renameList(name: String) = pending()
    override fun acceptInvite(linkOrCode: String) = pending()
    override fun dismissInvite() { invite = "" }
    override fun deleteList() = pending()
}
