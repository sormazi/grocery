package app.grocerylist.local

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatPicksTest {
    /** "a: chips? | m: sure" as a chat, oldest first. */
    private fun chat(text: String) = text.split('|').mapIndexed { at, line ->
        val (by, said) = line.trim().split(": ", limit = 2)
        Said("$at", by, said)
    }
    private fun picks(text: String) = chatPicks(chat(text)).joinToString { it.name }
    private fun check(vararg cases: Pair<String, String>) = assertEquals(
        cases.joinToString("\n") { (said, wanted) -> "$said => $wanted" }, cases.joinToString("\n") { (said, _) -> "$said => ${picks(said)}" }
    )

    @Test fun thePlanFromARealList() {
        val said = chat("a: same for medicines | a: like cream sunscreen | a: toothpaste | a: shampoo | a: chips? | m: chips | a: something to drink? wine? | a: savugnon blanc? | m: whichever you want | m: hii")
        assertEquals(listOf("cream sunscreen", "toothpaste", "shampoo", "chips", "wine", "savugnon blanc"), chatPicks(said).map { it.name })
        assertEquals("both lines about chips", listOf("4", "5"), chatPicks(said).first { it.name == "chips" }.lines)
    }

    @Test fun aQuestionWaitsForSomeoneElse() = check(
        "a: sauvignon blanc?" to "",
        "a: sauvignon blanc? | m: whatever you'd like" to "sauvignon blanc",
        "a: wine? | a: yes" to "",
        "a: wine? | m: yes" to "wine",
        "a: wine? | m: 👍🏽" to "wine",
        "a: wine? | m: sounds good" to "wine",
        "a: wine? | m: i don't mind" to "wine",
        "a: wine? | m: hmm" to "",
        "a: wine? | m: lol" to "",
        "a: wine? | m: idk" to "",
        "a: wine? | m: i love wine" to "wine",
        "a: wine? | a: let's get wine" to "wine",
        "a: wine? | m: red wine" to "red wine",
        "a: red wine or white wine? | m: red" to "red wine",
        "a: wine or beer? | m: either works" to "wine, beer",
        "a: should we get wine? | m: yeah" to "wine",
        "a: how about some beer | m: ok" to "beer",
        "a: do you guys want ice cream? | m: yesss" to "ice cream",
        "a: maybe cake | m: perfect" to "cake",
        "a: maybe cake" to "",
        "a: wine? | m: beer?" to ""
    )

    @Test fun aNoIsANo() = check(
        "a: wine? | m: no" to "",
        "a: wine? | m: nah, beer" to "beer",
        "a: wine? | m: no thanks" to "",
        "a: wine? | m: we have wine" to "",
        "a: wine? | m: already got it" to "",
        "a: chips | m: no chips please" to "",
        "a: wine? | m: ew" to "",
        "a: chips | m: we already have chips | a: salsa" to "salsa",
        "a: wine? | m: yes | m: actually skip the wine" to ""
    )

    @Test fun yesAnswersTheLastQuestion() = check(
        "a: wine? | a: are you home? | m: yes" to "",
        "a: wine? | a: are you home? | m: whichever you want" to "wine",
        "a: do we have milk? | m: no" to "milk",
        "a: do we have milk? | m: yes" to "",
        "a: is there any butter left? | m: nope" to "butter"
    )

    @Test fun askingForItIsEnough() = check(
        "a: can you get milk?" to "milk",
        "a: please get some milk" to "milk",
        "a: we need napkins and ice" to "napkins, ice",
        "a: don't forget the eggs!" to "eggs",
        "a: we're out of butter" to "butter",
        "a: we have no milk" to "milk",
        "a: chips, salsa and beer" to "chips, salsa, beer",
        "a: yes and chips" to "chips",
        "a: 2 bottles of wine" to "2 bottles of wine",
        "a: milk if they have it" to "milk",
        "a: mac and cheese" to "mac and cheese",
        "a: salt and vinegar chips" to "salt and vinegar chips",
        "a: half and half" to "half and half",
        "a: dr. pepper" to "dr. pepper",
        "a: nice biscuits" to "nice biscuits",
        "a: disposable cups | m: disposable cups" to "disposable cups"
    )

    /** Said in ways the rules were not written around. */
    @Test fun otherWaysToSayIt() = check(
        "a: pizza or sushi? | m: ooh sushi" to "sushi",
        "a: should i bring dessert? | m: that would be great" to "dessert",
        "a: hummus? | m: yes please and pita" to "hummus, pita",
        "a: gin? | m: no way | a: vodka? | m: go for it" to "vodka",
        "a: what about snacks? | m: popcorn!" to "popcorn",
        "a: i'll bring the wine | m: great" to "",
        "a: chips? | m: i'm allergic | a: ok" to "",
        "a: anyone want coffee? | m: me!" to "coffee",
        "a: tequila? | m: i hate tequila" to "",
        "a: we should get limes" to "limes",
        "a: cheese? | m: where's the party? | a: sam's | m: ok" to "",
        "a: can someone grab ice on the way?" to "ice",
        "a: do we need cups? | m: yup" to "cups",
        "a: do we need cups? | m: nope" to "",
        "a: gochugaru? | m: sure thing" to "gochugaru",
        "a: beer? | s: no | m: yes" to "",
        "a: wine? beer? | m: just beer" to "beer",
        "a: how are you? | m: good" to "",
        "a: brownies? | m: brownies!!" to "brownies"
    )

    @Test fun talkIsLeftOut() = check(
        "a: where are you? | m: on my way | a: lol | m: see you at 8" to "",
        "a: pizza was great last night" to "",
        "a: i need to go | m: ok" to "",
        "a: something for tonight?" to "",
        "a: sam and avi at eight | m: hey | a: lol | m: thanks" to ""
    )
}
