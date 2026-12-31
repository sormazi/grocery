package app.grocerylist.local

import android.content.SharedPreferences

/**
 * What someone said is not an item, so it isn't offered again. It stays on this phone, and goes when they sign out.
 *
 * A name that is no product we know is never offered again. A product we do know can be talk today and needed tomorrow
 * ("apple is suing them", "we need an apple"), so only the lines it was found in are left out.
 */
internal class NotItems(private val prefs: SharedPreferences) {
    private val all get() = prefs.getString(KEY, null)?.split('\n').orEmpty().filter(String::isNotEmpty)

    private fun marks(pick: ChatPick): List<String> = productKey(pick.name).let { key ->
        if (productAt(pick.name) == null) listOf(key) else pick.lines.map { "$it:$key" }
    }

    fun add(picks: List<ChatPick>) = save((all + picks.flatMap(::marks)).distinct().takeLast(MOST))
    /** Someone changed their mind. */
    fun remove(picks: List<ChatPick>) = picks.flatMap(::marks).toSet().let { gone -> if (all.any(gone::contains)) save(all - gone) }

    fun leftOut(picks: List<ChatPick>): List<ChatPick> {
        val marks = all.ifEmpty { return picks }.toSet()
        return picks.filterNot { marks.containsAll(marks(it)) }
    }

    private fun save(marks: List<String>) = prefs.edit().putString(KEY, marks.joinToString("\n")).apply()

    private companion object {
        const val KEY = "notItems"
        const val MOST = 1_000
    }
}
