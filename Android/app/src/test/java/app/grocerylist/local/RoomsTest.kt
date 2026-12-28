package app.grocerylist.local

import org.junit.Assert.assertEquals
import org.junit.Test

/** Names written the way people type or say them, brands and slips included. */
class RoomsTest {
    private val expected = mapOf(
        "kitchen" to """
            perfect bar dark chocolate/peanut butter; laogangma chilli crisp; lao gan ma; biscoff biscuits; basil tomato sauce
            milk; oat milk; oatmilk; 2 lb ground beef; eggs 12 pack; a dozen eggs; sourdough loaf; avocados; strawberries; cherry tomatoes; baby spinach; green onions
            trader joe's mandarin orange chicken; mac & cheese; mac n cheese; cheerios; oreos; doritos; la croix; diet coke; coke zero; kombucha; cold brew; red bull
            kimchi; gochujang; sriracha; paneer; basmati rice; toor dal; garam masala; ghee; tahini; hummus; miso paste; nori; tofu; tempeh; ramen; udon; dumplings
            baking soda; baking powder; vanilla extract; coconut oil; cooking spray; apple cider vinegar; honey nut cheerios; cotton candy; rice krispies treats
            sponge cake; angel hair pasta; razor clams; pad thai noodles; hot dogs; hot dog buns; butter lettuce; dove chocolate; vitamin water; body armor
            ziploc bags; aluminum foil; tin foil; parchment paper; paper plates; napkins; coffee filters; frying pan; wine; ipa; birthday cake; ice; gum; protein powder
            frozen pizza; ice cream; ben and jerry's; popsicles; tortillas; guac; salsa verde; rotisserie chicken; deli turkey; salmon fillets; bagels; everything bagel seasoning
        """,
        "bathroom" to """
            shampoo; kids shampoo; coconut oil shampoo; honey almond body wash; toothpaste; tooth paste; mint toothpaste; colgate; crest whitening strips; electric toothbrush heads
            toilet paper; toiletpaper; tp; charmin; hand soap; lavender hand soap; bar soap; dove soap; mouthwash; listerine; dental floss; q-tips; cotton balls; cotton swabs
            deodorant; old spice; razor blades; shaving cream; tampons; pads; tissues; kleenex; shower curtain; bath towels; loofah; dry shampoo; conditioner; shampoo for dry hair
        """,
        "self-care" to """
            face wash; cerave moisturizer; hand cream; body butter; shea butter lotion; lip balm; chapstick; sunscreen; nail polish remover; makeup wipes; mascara; foundation
            hair ties; hair spray; hair dye; face masks; sheet masks; micellar water; tea tree oil; epsom salt; bath bombs; vitamin c serum; retinol; perfume; aftershave; nail file; body lotion
        """,
        "medicine" to """
            advil; ibuprofen; children's tylenol; vitamin c; vitamin d3 gummies; multivitamins; cough drops; cough syrup; contact solution; eye drops; band-aids; neosporin; rubbing alcohol
            allergy pills; claritin; antacids; tums; pepto bismol; melatonin; fish oil; probiotics; prescription; thermometer; hydrocortisone cream; calamine lotion; surgical masks; heating pad
        """,
        "baby" to """
            diapers; size 3 diapers; pampers; huggies; baby wipes; diaper cream; baby shampoo; baby lotion; baby powder; baby food; baby formula; similac; pacifiers; baby bottles; sippy cup; nursing pads
        """,
        "pets" to """
            dog food; cat food; cat litter; dog shampoo; chicken dog treats; bird seed; fish food; puppy pads; purina; flea collar; cat toys
        """,
        "household" to """
            aa batteries; light bulbs; candles; vanilla candle; duct tape; extension cord; screws; air filter; motor oil; charcoal; lighter; matches; wd-40; super glue; potting soil; flowers; ant traps; bug spray
            printer paper; pens; notebook; stamps; envelopes
        """,
        "cleaning" to """
            dish soap; dishsoap; lemon dish soap; dawn; dishwasher pods; dishwasher detergent; cascade pods; laundry detergent; tide pods; laundry soap; fabric softener; dryer sheets
            bleach; clorox wipes; disinfecting wipes; lysol; windex; glass cleaner; toilet bowl cleaner; bathroom cleaner; oven cleaner; all purpose cleaner; cleaning vinegar; drano
            sponges; scrub daddy; magic eraser; steel wool; paper towels; paper towel; bounty; trash bags; garbage bags; bin bags; swiffer refills; mop; broom; dustpan; toilet brush
            rubber gloves; vacuum bags; febreze; air freshener; stain remover; oxiclean; orange scented floor cleaner; lint roller; microfiber cloths; furniture polish
        """,
        "other" to """
            birthday card; gift wrap; phone charger; usb c cable; socks; balloons; umbrella
            12; ???; x9
        """
    )

    @Test fun everydayNamesLandInTheRightRoom() {
        val wrong = expected.flatMap { (room, names) ->
            names.split(';', '\n').map(String::trim).filter(String::isNotEmpty)
                .filter { roomFor(it) != room }.map { "$it: ${roomFor(it)}, not $room" }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** A word that usually means one room, inside a name that belongs in another. */
    @Test fun theWholeNameDecides() = mapOf(
        "button mushrooms" to "kitchen", "key lime pie" to "kitchen", "garden salad" to "kitchen", "cheese balls" to "kitchen",
        "bow tie pasta" to "kitchen", "honeycomb cereal" to "kitchen", "veggie dogs" to "kitchen", "blush wine" to "kitchen",
        "pad see ew noodles" to "kitchen", "black eyed peas" to "kitchen", "rib eye steak" to "kitchen", "bucket of fried chicken" to "kitchen",
        "plant based milk" to "kitchen", "lemon lime soda" to "kitchen", "rose wine" to "kitchen", "kitchen cleaner" to "cleaning",
        "lemon lysol wipes" to "cleaning", "vinegar floor cleaner" to "cleaning", "baby spinach" to "kitchen", "baby carrots" to "kitchen", "baby bok choy" to "kitchen", "apple scented hand soap" to "bathroom",
        "oatmeal body lotion" to "self-care", "charcoal toothpaste" to "bathroom", "strawberry lip gloss" to "self-care",
        "peanut butter dog biscuits" to "pets", "salmon cat food" to "pets", "vanilla candle" to "household", "apple watch band" to "other",
        "tomato plant" to "household", "tissue paper" to "other", "starbucks gift card" to "other", "chicken wire" to "household"
    ).forEach { (typed, room) -> assertEquals(typed, room, roomFor(typed)) }

    @Test fun slipsAndPluralsStillMatch() = mapOf(
        "shampo" to "bathroom", "tooth-paste" to "bathroom", "deoderant" to "bathroom", "brocolli" to "kitchen", "bannanas" to "kitchen",
        "tomatos" to "kitchen", "yoghurt" to "kitchen", "detergant" to "cleaning", "Jalapeños" to "kitchen", "CRÈME FRAÎCHE" to "kitchen"
    ).forEach { (typed, room) -> assertEquals(typed, room, roomFor(typed)) }

    /** A near miss of an unrelated word is worse than admitting the item is unknown. */
    @Test fun unknownWordsAreNotForcedIntoARoom() =
        listOf("passport", "table", "cable", "book", "mouse", "bike pump", "tent", "").forEach {
            assertEquals(it, "other", roomFor(it))
        }

    /** Nobody can list every product. Unknown names are mostly foods and brands of food, unless they end in an everyday word. */
    @Test fun neverSeenNamesGetASensibleRoom() = mapOf(
        "zorblax" to "kitchen", "takoyaki" to "kitchen", "maman gouda bites" to "kitchen", "zorblax 12" to "kitchen", "zorblax, extra large" to "kitchen", "table for two" to "other",
        "zorblax table" to "other", "big tent" to "other", "zorblax shampoo" to "bathroom", "zorblax for dogs" to "pets"
    ).forEach { (typed, room) -> assertEquals(typed, room, roomFor(typed)) }

    @Test fun roomsPeopleChooseTeachTheRest() {
        val learned = mapOf("zorblax" to "medicine", "oat milk" to "other", "oat milk powder" to "baby", "big table" to "household", "soap" to "household")
        mapOf(
            "zorblax" to "medicine", "Oat  Milks" to "other", "zorblax 200mg" to "medicine", "vanilla oat milk" to "other",
            "organic oat milk powder" to "baby", "zorblax shampoo" to "bathroom", "small table" to "household",
            "big mouse" to "other", "dish soap" to "cleaning", "milk" to "kitchen"
        ).forEach { (typed, room) -> assertEquals(typed, room, roomFor(typed, learned)) }
        assertEquals("the latest choice counts", "pets", roomFor("small zorblax", mapOf("zorblax bar" to "baby", "zorblax" to "pets")))
    }

    /** Only guesses of the last release may move, so they have to be reproduced exactly. */
    @Test fun theLastReleaseIsRemembered() = mapOf(
        "ibuprofen" to "bathroom", "baby food" to "kitchen", "diapers" to "bathroom", "dog food" to "other", "aa batteries" to "other",
        "candles" to "other", "milk" to "kitchen", "bleach" to "cleaning", "zorblax" to "other", "lip balm" to "bathroom", "shampooo" to "bathroom"
    ).forEach { (typed, room) -> assertEquals(typed, room, roomBefore(typed)) }
}
