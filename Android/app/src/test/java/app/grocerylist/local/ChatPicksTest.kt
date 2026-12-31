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

    @Test fun aBarOfSomethingIsAThingToBuyAndTheBarIsNot() {
        fun agreed(name: String) = chatPicks(listOf(Said("1", "a", "$name?"), Said("2", "b", "yes"))).map(ChatPick::name)
        for (name in listOf("snack bars", "chocolate bar", "candy bar", "cereal bars", "soap bar", "ice cream bars", "shampoo for dog", "dog food", "hot dogs")) {
            assertEquals(listOf(name), agreed(name))
            assertTrue(name, isJustAProduct(name))
        }
        for (name in listOf("the bar", "the dog", "my cat")) {
            assertEquals(name, emptyList<String>(), agreed(name))
            assertFalse(name, isJustAProduct(name))
        }
    }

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

    /** What is needed comes first: "chicken is needed" used to come out as "ed". */
    @Test fun whatIsNeededCanComeFirst() = check(
        "a: chicken is needed" to "chicken",
        "a: Chicken needed!" to "chicken",
        "a: more chicken is needed asap" to "chicken",
        "a: chicken and rice are needed for tonight" to "chicken, rice",
        "a: gochujang is needed" to "gochujang",
        "a: chicken has to be bought" to "chicken",
        "a: chicken should be picked up" to "chicken",
        "a: she needs milk" to "milk",
        "a: the milk is gone" to "milk",
        "a: milk ran out" to "milk",
        "a: milk is running low" to "milk",
        "a: we're missing milk" to "milk",
        "a: there isn't any milk" to "milk",
        "a: we could use some chicken" to "chicken",
        "a: put chicken on the list" to "chicken",
        "a: add chicken to the list" to "chicken",
        "a: is chicken needed?" to "",
        "a: is chicken needed? | m: yes" to "chicken",
        "a: is chicken needed? | m: no" to "",
        "a: chicken | m: chicken isn't needed" to "",
        "a: chicken | m: chicken is not needed" to "",
        "a: chicken is needed | m: we have chicken" to ""
    )

    @Test fun notEverythingNeededIsBought() = check(
        "a: help is needed" to "", "a: you are needed at home" to "", "a: a break is much needed" to "", "a: nothing is needed" to "",
        "a: sam is missing" to "", "a: the party is over" to "", "a: we're missing you" to "", "a: my phone is missing" to "",
        "a: what is needed? | m: chicken" to "chicken", "a: i needed that" to ""
    )

    private fun lines(text: String) = text.split(';', '\n').map(String::trim).filter(String::isNotEmpty)

    /** "just testing" was offered as "testing". What a chat is full of names nothing to buy. */
    @Test fun ordinaryChatIsNotOffered() = assertEquals("", lines("""
        just testing; testing; testing 123; test; this is a test; im testing features; itll say you; if you say ill get the wine; does it work now; it works now; new update is out
        check the group chat; avi is typing; nobody replied; where did everyone go; hahaha stop; bruh; fr; no cap; lmk; wyd; gn; ttyl; wait what; u there; yo; my bad; long day; traffic is crazy
        running behind; parking sucks; door is open; code is 1234; text me when youre here; almost there; two minutes; 5 min; friday works; bring a friend; bring your friends; get here soon
        get some sleep; get lost lol; get over it; order an uber; grab a seat; want to come over; i want to see it; need a ride; need help; we need to leave; we need more time; ill bring sam
        im getting bored; im getting tired; im getting ready; im getting a haircut; i got tickets; playlist is fire; great vibes; living room is clean; the bathroom is dirty; sam said hi
        birthday is next week; who won the game; knicks lost; so excited; cant wait; thats hilarious; get home safe; dont forget your keys; dont forget to lock the door; who wants to play cards
        i spilled the wine; i dropped the eggs lol; sam loves chicken; the milk expired; who ate my ice cream; put the milk in the fridge; coffee at 5; wine tasting on friday; its cold as ice
        lets meet at the ice cream shop; clean the rice cooker; take out the trash; i paid the water bill; got the chicken; ice on the road be careful; i need a shower
    """).filter { picks("a: $it").isNotEmpty() }.joinToString("\n") { "$it => ${picks("a: $it")}" })

    /** A shared list about work. "you are notified" was offered as "tified", and "we are no longer ..." as "longer ...". */
    @Test fun talkAboutWorkIsNotOffered() = assertEquals("", lines("""
        make sure people are notified; users are notified; we are no longer targetting problematic markets; were no longer doing that; there is no way; theres no rush; there is no point; i have no idea; we have no time
        im not sure; we have notes on that; they have nothing; i got notified; im normal; there is nobody; there are none; we have no users yet; we have no budget; were out of time; im out of office; im out of town; running low on energy
        can you invite him?; if you meant to the app?; then yes after we publish on app store; he uses iphone; hes not cool like us; android red; we need approval from legal; we need a better onboarding; add dark mode
        add a login button; add a feature to share lists; we need to fix the crash; get feedback from users; get more users; order of the screens is wrong; bring it up in the meeting; we should add notifications; we want more signups
        dont forget the deadline; forget the old design; make the logo bigger; can you add him to the group?; please add me on github; i want better colors; users want a widget; the build is broken; ship it; push the update; lets have a call
        approval is needed; more users are needed; a decision is needed asap
        need a new icon; pick up where we left off; buy in from the team; get back to me; grab the latest version; lets do a demo; we need investors; we need a landing page; id love your feedback; id like an answer
    """).filter { picks("a: $it").isNotEmpty() }.joinToString("\n") { "$it => ${picks("a: $it")}" })

    /** The lines a phone offered "instagram" for: an idea for the app, and "good idea". */
    @Test fun aGoodIdeaIsNotSomethingToBuy() = check(
        "m: lemme think | m: looks good to me | m: oh | m: how about where you can see the time of each message like on whatsapp or instagram | a: good idea | a: im going to build better chat than zuck" to "",
        "m: users are notified | a: good idea" to "",
        "m: we are no longer targetting problematic markets | a: good idea" to "",
        "m: how about chips | a: good idea" to "chips",
        "m: how about trader joes chips? | a: good idea" to "trader joes chips",
        "m: should we get wine or beer? | a: good idea" to "wine, beer",
    )

    @Test fun ideasForAnAppAreNotOffered() = assertEquals("", lines("""
        how about where you can see who read it; how about a dark mode; how about we do it on friday; what about when you scroll up; what about the colors; how about bigger bubbles; should we make it faster; maybe a sound when someone texts
        maybe voice notes; want to see a demo; do you want the link; would you like a tour; how about instagram; how about snapchat or telegram; can we have reactions; could we add gifs; should i make the button bigger; should i get the bus
        can you order the uber; who can make the logo; how about a coffee chat; what about the milk icon; how about an apple watch app; maybe we should have themes; does anyone want beta access; thoughts on the wine icon
        is there a time for each message; what about tea with investors; how about something like imessage; maybe polls; instagram; dark mode; reactions; polls; bubbles; gifs; read receipts; animations; haptics; whatsapp
    """).filter { picks("m: $it | a: good idea").isNotEmpty() || picks("m: $it? | a: yes").isNotEmpty() }.joinToString("\n"))

    @Test fun aYesAboutWorkIsNotOffered() = assertEquals("", lines("""
        demo?; want a demo?; should we do a demo?; dark mode?; what about the onboarding?; can you add a login button?; could someone make the logo bigger?; thoughts on the redesign?
        do we have analytics?; do we need permissions?; does anyone want access?; how about a new name?; can we add reactions?; can you make a poll?
    """).filter { picks("a: $it | m: yes").isNotEmpty() }.joinToString("\n") { "$it => ${picks("a: $it | m: yes")}" })

    @Test fun sayingToBuyItIsEnough() = check(
        "a: we need to buy zorbo flakes" to "zorbo flakes",
        "a: pick up zorbo flakes" to "zorbo flakes",
        "a: should we buy a zorbo? | m: yes" to "zorbo"
    )

    @Test fun aYesToAPlanIsNotOffered() = assertEquals("", lines("friday?; ready?; movie?; seriously?; beach tomorrow?; you coming?; pool party?; karaoke?; uber?; testing?; dinner tomorrow?")
        .filter { picks("a: $it | m: yes").isNotEmpty() }.joinToString("\n"))

    @Test fun thingsToBuyAreStillFound() = assertEquals("", lines("""
        chicken; chips; red wine; sauvignon blanc; disposable cups; paper plates; solo cups; sparkling water; party hats; hummus; guac; tequila; white claw; doritos; toilet paper; gochugaru
        boneless chicken thighs; lactose free milk; frozen pizza; 2 bottles of red wine; 2% milk; aa batteries; ice; trash bags; oat milk; ice cream; tortilla chips; dessert; beers
    """).filter { picks("a: $it") != it || !isJustAProduct(it) }.joinToString("\n") { "$it => ${picks("a: $it")}" })

    /** Said in ways the rules were not written around. */
    @Test fun otherWaysToSayIt() = check(
        "a: pizza or sushi? | m: ooh sushi" to "sushi",
        "a: should i bring dessert? | m: that would be great" to "dessert",
        "a: hummus? | m: yes please and pita" to "hummus, pita",
        "a: gin? | m: no way | a: vodka? | m: go for it" to "vodka",
        "a: what about snacks? | m: popcorn!" to "popcorn",
        "a: i'll bring the wine | m: great" to "wine",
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

    private fun who(text: String) = readChat(chat(text)).picks.joinToString { it.name + (it.by?.let { by -> " · $by" } ?: "") }
    private fun claimed(vararg cases: Pair<String, String>) = assertEquals(
        cases.joinToString("\n") { (said, wanted) -> "$said => $wanted" }, cases.joinToString("\n") { (said, _) -> "$said => ${who(said)}" }
    )

    @Test fun whoSaysItIsGettingIt() = claimed(
        "a: wine | m: ok i'll get the wine" to "wine · m",
        "a: wine? | m: ok i'll get the wine" to "wine · m",
        "a: wine? beer? | m: ok i'll get the wine" to "wine · m",
        "a: wine | a: ice | m: I’ll bring ice" to "wine, ice · m",
        "a: red wine | m: i can grab the wine" to "red wine · m",
        "m: i'm bringing chips and salsa" to "chips · m, salsa · m",
        "m: im gonna make guacamole" to "guacamole · m",
        "a: dessert? | m: dibs on dessert" to "dessert · m",
        "a: beer | m: beers on me" to "beer · m",
        "a: we need ice | m: i'll get it" to "ice · m",
        "a: wine? | m: i'll bring it" to "wine · m",
        "a: chicken is needed | m: i'll get it" to "chicken · m",
        "a: wine? | a: chips? | m: i'll get both" to "wine · m, chips · m",
        "m: let me get the napkins" to "napkins · m",
        "m: i'll pick up ice on the way" to "ice · m",
        "m: i'll get wine from trader joe's" to "wine · m",
        "a: wine | m: i'll get the wine | s: no i'll get the wine" to "wine · s",
        "m: we need cups. i'll get them" to "cups · m"
    )

    @Test fun aYesToBeingAskedIsAClaim() = claimed(
        "a: can you get milk? | m: sure" to "milk · m",
        "a: can you get me some milk? | m: yes" to "milk · m",
        "a: can someone bring ice? | m: me" to "ice · m",
        "a: who's bringing the wine? | m: i can" to "wine · m",
        "a: who's getting ice? | m: i got it" to "ice · m",
        "a: can you get milk? | m: no" to "milk",
        "a: can you get milk? | m: lol" to "milk",
        "a: should i bring dessert? | m: yes please" to "dessert · a",
        "a: want me to get wine? | m: yes" to "wine · a",
        "a: should i get wine? | m: no" to "",
        "a: wine? | m: yes" to "wine",
        "a: wine? | m: me!" to "wine"
    )

    @Test fun backingOutKeepsItOnTheList() = claimed(
        "a: wine | m: i'll get the wine | m: actually i can't" to "wine",
        "a: wine | m: i'll get the wine | m: sorry i can't get the wine anymore" to "wine",
        "a: wine | a: ice | m: i'll get the wine | m: i'll get ice | m: i can't bring the wine" to "wine, ice · m",
        "a: wine | a: ice | m: i'll get the wine | m: i'll get ice | m: can't make it tonight" to "wine, ice",
        "a: wine | m: i'll get the wine | s: i can't" to "wine · m",
        "a: wine | m: i'll get the wine | m: i can't wait" to "wine · m",
        "a: wine | m: i can't bring wine" to "wine",
        "a: wine | m: i'll get the wine | m: i can't get it anymore | s: i'll bring it" to "wine · s"
    )

    @Test fun otherPlansAreNotClaims() = claimed(
        "m: i'll get home by 8" to "", "m: i'll get there soon" to "", "m: i'll bring my brother" to "", "m: i'll get ready" to "",
        "m: i'll take the bus" to "", "m: i'll do the dishes" to "", "m: im getting an uber" to "", "m: i'll make it at 8" to "",
        "a: wine | m: i'm on my way" to "wine", "a: wine | m: i love wine" to "wine", "a: wine | m: did you get wine?" to "wine",
        "a: butter | m: i'll get peanut butter" to "butter, peanut butter · m",
        "a: peanut butter | m: i'll get jam" to "peanut butter, jam · m"
    )
}
