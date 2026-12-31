package app.grocerylist.local

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Everyone on a shared list is an element, as in the periodic table: two letters of their name, and a small number for
// how many things they are getting.

private const val VOWELS = "aeiou"

/**
 * The symbol of each of [people], ids and names in the order they joined. Whoever joined first gets the first two letters,
 * and someone who would get the same gets another letter of their own name, the way gold and silver did. It depends on
 * nothing else, so everyone sees the same ones, and someone new changes nobody's. Whoever is only in [known] has left: what
 * they said is still there, so they get what nobody on the list has.
 */
internal fun symbols(people: List<Pair<String, String>>, known: Map<String, String> = emptyMap()): Map<String, String> {
    val taken = HashSet<String>()
    return (people + known.toList().sortedBy { it.first }).distinctBy { it.first }.associate { (id, name) -> id to choices(name).first(taken::add) }
}

private fun choices(name: String): Sequence<String> = sequence {
    val parts = name.lowercase().split(Regex("[^\\p{L}]+")).filter(String::isNotEmpty)
    val own = parts.firstOrNull()
    if (own == null) {
        // Nothing but digits or an emoji.
        val sign = name.trim().codePoints().toArray().take(1).joinToString("") { String(Character.toChars(it)) }.ifEmpty { "?" }
        yield(sign)
        for (more in generateSequence(2, Int::inc)) yield("$sign$more")
        return@sequence
    }
    val first = own.take(1).uppercase()
    val rest = own.drop(1)
    if (rest.isEmpty() && parts.size == 1) yield(first)
    // Maya, Maya K, Mark, and then whatever else is in the name.
    val letters = rest.take(1) + parts.drop(1).lastOrNull().orEmpty().take(1) + rest.takeLast(1) +
        rest.filter { it !in VOWELS } + rest.filter { it in VOWELS }
    letters.toList().distinct().forEach { yield("$first$it") }
    yield(first)
    ('a'..'z').forEach { yield("$first$it") }
    for (more in generateSequence(2, Int::inc)) yield("$first$more")
}

/** Someone's tile. [count] is how many things they are getting, and [name] is only there where it can be read. */
@Composable
internal fun ElementTile(
    symbol: String, modifier: Modifier = Modifier, here: Boolean = false, count: Int = 0, name: String? = null,
    side: Dp = 24.dp, color: Color = ink, edge: Color = Color(0xFF8A8A8A), back: Color = charcoal
) {
    val shape = RoundedCornerShape(4.dp)
    val big = side >= 32.dp
    // The number's own line, as tall as its text, so large text doesn't put it on the letters.
    val corner = with(LocalDensity.current) { 11.sp.toDp() }
    Box(modifier.sizeIn(side, side).background(back, shape).border(if (here) 2.dp else 1.dp, if (here) notice else edge, shape), Alignment.Center) {
        Column(Modifier.padding(start = 4.dp, end = 4.dp, top = if (big) corner else 0.dp, bottom = if (big) 3.dp else 0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(symbol, color = color, fontSize = if (big) 16.sp else 12.sp, lineHeight = if (big) 18.sp else 14.sp, fontWeight = if (big) FontWeight.Bold else null, maxLines = 1, softWrap = false)
            if (name != null) Text(name, Modifier.widthIn(max = 44.dp), color = muted, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (big && count > 0) Text("$count", Modifier.align(Alignment.TopStart).padding(top = 1.dp, start = 4.dp), color = muted, fontSize = 10.sp, lineHeight = 12.sp)
    }
}

/** Beside an item someone else added. Your own items have none. */
@Composable
internal fun AdderBadge(adder: Adder) = ElementTile(adder.symbol, Modifier.padding(start = 8.dp).clearAndSetSemantics { contentDescription = "added by ${adder.name}" })
