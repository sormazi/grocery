package app.grocerylist.local

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatTest {
    private fun lines(text: String) = text.split(';', '\n').map(String::trim).filter(String::isNotEmpty)

    @Test fun talkIsRecognised() = assertEquals("", lines("""
        lol; lmaooo; hahaha; ok; okay; k; yes; yesss; nope; thanks; thank you; thank you so much; hi; hey guys; hello everyone; nice; so good; ???; !!; 😂😂; ❤️; 👍🏽
        where are you; where are you?; what time?; what time is it; who's coming?; how are you; are you home?; did you get milk?; is there any milk left?; do we have eggs?
        i'm at the store; im here; i'm on my way; on my way; omw; be there in 5; running late; sorry running late; i got the milk; i already bought eggs; we have eggs
        i love you; love you; miss you; see you soon; good night; good morning; you're the best; that's so funny; it was great; avi is late; the party is at 8; pizza was great last night
        can you hear me; can you call me?; let's go; let me know; no worries; never mind; idk maybe later; btw sam is coming; i can't find it; they don't have it; got it; ok see you there
        chicken is not needed; you are needed at home; i need to go; we need to talk; i need help; what do you want for dinner?; when are you coming home; why is this list a chat; haha this is funny; did sam leave?
        cool, i'll text you in a few; when we get there call me; hey happy birthday; sounds good; have a nice day; running behind :)
    """).filterNot(::isChat).joinToString("\n"))

    /** Taking an item for chat could leave it at the store, so these matter most. */
    @Test fun thingsToBuyAreNotTalk() = assertEquals("", lines("""
        disposable cups; red cups; party hats; ice; chips; dip; milk?; oat milk or almond?; can of beans; can of beans?; cans of tomatoes; eggs!!; milk please; milk lol
        chicken is needed; more chicken needed; we need milk; we need gochugaru; i need eggs; get milk; please get milk; can you get milk; can you get milk?; can you pick up napkins?; don't forget the eggs; need to buy cups; get more ice
        milk if they have it; the yogurt i like; the oolong i like; the oolong we always get; bread you like; that cheese she likes; whatever fruit is cheap; eggs if they are on sale; milk for sam; something for the bbq
        thank you cards; good luck balloon; get well soon card; happy birthday banner; i love you card; lol surprise doll; hello kitty stickers; for him gift set
        i can't believe it's not butter; who gives a crap toilet paper; hello toothpaste; good night tea; yes to face wash; love beauty and planet shampoo; cool whip; nice biscuits; hi-chew; hi-c; so delicious ice cream
        sweet baby ray's; that's it fruit bars; life cereal; just mayo; just eggs; good culture cottage cheese; perfect bar; smart water; seventh generation; all free clear; all purpose flour; everything bagels; dawn; joy; tide
        half and half; mac and cheese; salt and vinegar chips; food for the dog; mom's pills; dad's meds; stuff for tacos; gochugaru; furikake; ube halaya; 2x4s; aa batteries; wd-40; 7up; k cups; vitamin c; 12; 🥛; 🍞🧀
        no salt chips; no sugar added jam; not dogs; dr. pepper; oh henry; yo-yo; now and later; good humor bars; good & plenty; mike and ike; a1 sauce; it cosmetics; me undies; you tiao; ready whip; hot stuff; coming home candle
    """).filter(::isChat).joinToString("\n"))

    @Test fun noKnownProductIsTalk() = assertEquals("", Fixture.context.resources.openRawResource(R.raw.products).bufferedReader().readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }.flatMap { it.replace(':', ',').split(',') }.filter(String::isNotBlank)
        .filter(::isChat).joinToString("\n"))

    @Test fun aListUsedForTalkingIsReadAsOne() {
        val talk = listOf("lol", "where are you?", "i'm here")
        val vague = "sam and avi at eight"
        assertEquals(talk.toSet() + vague, chatIn(talk + vague + "milk" + "disposable cups" + "furikake"))
        assertEquals("one joke does not make a chat", setOf("lol"), chatIn(listOf("lol", vague, "milk")))
        val shopping = listOf("milk", "eggs", "bread", "rice")
        assertEquals("mostly shopping", talk.toSet(), chatIn(talk + shopping + vague))
        assertFalse("still asked for", "we need more gochugaru" in chatIn(talk + "we need more gochugaru"))
    }

    @Test fun homeLeavesTalkOutUnlessSomeoneSortedIt() {
        fun stock(name: String, room: String = roomFor(name), level: String = "have") = Stock(name, name, room, level)
        val home = listOf(stock("milk"), stock("lol"), stock("omg", room = "cleaning"), stock("thanks", level = "low"))
        assertEquals(listOf("milk", "omg", "thanks"), home.withoutChat().map { it.name })
    }

    /** Something bought every week in one list, and the same rhythm of chatter. */
    private fun weekly(file: String, vararg names: String) = Memory(Fixture.context, file).use { memory ->
        val db = memory.writableDatabase
        val now = System.currentTimeMillis()
        for (name in names) {
            db.putStock(Stock(name, name, roomFor(name), "have"))
            for (week in 1..5) db.execSQL("""INSERT INTO events(item_id,name,action,source,at_ms,trip_id,stock_id)
                VALUES(?,?,'purchase','manual',?,?,?)""", arrayOf<Any>("$name$week", name, now - week * 7 * 86_400_000L - 3_600_000, "$name$week", name))
        }
    }
    private fun suggested(file: String) = Memory(Fixture.context, file).use {
        it.suggestions(emptySet(), System.currentTimeMillis(), 0).map(Nudge::name).toSet()
    }

    @Test fun eachListSuggestsOnlyItsOwnItemsAndNeverTalk() {
        val party = "shared-u-party.db"
        Fixture.reset()
        try {
            weekly("memory.db", "oats")
            weekly(party, "disposable cups", "where are you?", "lol")
            assertEquals(setOf("oats"), suggested("memory.db"))
            assertEquals(setOf("disposable cups"), suggested(party))
        } finally {
            Fixture.context.deleteDatabase(party)
            Fixture.reset()
        }
    }

    /** What someone copied over from their personal list says nothing about what this list needs. */
    @Test fun copiedPersonalItemsAreNotSuggestedInASharedList() {
        val shared = "shared-u-date.db"
        Fixture.reset()
        try {
            weekly("memory.db", "oats", "coffee")
            val copy = Memory(Fixture.context, "memory.db").use {
                it.writableDatabase.putStock(Stock("crisp", "laogangma chilli crisp", "kitchen", "low"))
                it.writableDatabase.exportPersonal()
            }
            fun low() = Memory(Fixture.context, shared).use { memory ->
                val db = memory.writableDatabase
                lowItems(memory.suggestions(emptySet(), System.currentTimeMillis(), 0), db.inventory().filterNot { it.id in db.copied().stock }, emptyList())
                    .map(LowItem::name).toSet()
            }
            fun happens(op: org.json.JSONObject) = Memory(Fixture.context, shared).use { it.writableDatabase.run { enqueue(op); rebuild() } }
            happens(copy)
            Memory(Fixture.context, shared).use { assertEquals("still in home", 3, it.readableDatabase.inventory().size) }
            assertEquals(emptySet<String>(), low())

            happens(operation("stock").put("stock", "crisp").put("patch", org.json.JSONObject().put("room", "other")))
            assertEquals("sorting it is not asking for it", emptySet<String>(), low())
            val crisp = Item("laogangma chilli crisp", true)
            happens(listOperation(listOf(Change(crisp, "add", "typed"))))
            val trip = operation("buy").put("rows", org.json.JSONArray().put(crisp.json()))
            happens(trip)
            happens(operation("undo").put("trip", trip.getString("id")))
            assertEquals("an undone purchase changes nothing", emptySet<String>(), low())
            happens(operation("stock").put("stock", "crisp").put("patch", org.json.JSONObject().put("level", "out")))
            assertEquals("marked in this list", setOf("laogangma chilli crisp"), low())

            for (week in 5 downTo 1) {
                val milk = Item("milk", true)
                val at = System.currentTimeMillis() - week * 7 * 86_400_000L - 3_600_000
                happens(listOperation(listOf(Change(milk, "add", "typed"))).put("time", at - 1))
                happens(operation("buy").put("time", at).put("rows", org.json.JSONArray().put(milk.json())))
            }
            assertEquals("bought in this list", setOf("milk", "laogangma chilli crisp"), low())
        } finally {
            Fixture.context.deleteDatabase(shared)
            Fixture.reset()
        }
    }

    @Test fun aRealChatIsRecognised() {
        val talk = lines("""so cool!!!; it will categorize in self care; so when you add skin care; i added automatic categorization; yess also think of more things
            adding indicators is great idea; i'm free sunday; so that it says m and a on our correspodning additions; ill add indicators of who added what in the next update""")
        assertEquals("", (talk - chatIn(talk + "milk")).joinToString("\n"))
    }
}
