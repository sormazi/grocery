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
            deodorant; old spice; razor blades; shaving cream; aftershave; face wash; cerave moisturizer; hand cream; body butter; shea butter lotion; lip balm; chapstick; sunscreen
            tampons; pads; tissues; kleenex; band-aids; advil; ibuprofen; vitamin c; cough drops; contact solution; nail polish remover; makeup wipes; baby wipes; diapers
            shower curtain; bath towels; loofah; epsom salt; hair ties; hair spray; dry shampoo; face masks; conditioner; micellar water; rubbing alcohol; tea tree oil
        """,
        "cleaning" to """
            dish soap; dishsoap; lemon dish soap; dawn; dishwasher pods; dishwasher detergent; cascade pods; laundry detergent; tide pods; laundry soap; fabric softener; dryer sheets
            bleach; clorox wipes; disinfecting wipes; lysol; windex; glass cleaner; toilet bowl cleaner; bathroom cleaner; oven cleaner; all purpose cleaner; cleaning vinegar; drano
            sponges; scrub daddy; magic eraser; steel wool; paper towels; paper towel; bounty; trash bags; garbage bags; bin bags; swiffer refills; mop; broom; dustpan; toilet brush
            rubber gloves; vacuum bags; febreze; air freshener; stain remover; oxiclean; orange scented floor cleaner; lint roller; microfiber cloths; furniture polish
        """,
        "other" to """
            aa batteries; light bulbs; dog food; cat food; cat litter; dog shampoo; chicken dog treats; bird seed; birthday card; gift wrap; stamps; phone charger; usb c cable
            candles; flowers; potting soil; printer paper; pens; duct tape; extension cord; screws; socks; air filter; motor oil; charcoal; lighter; wd-40; notebook
            asdfgh; 12; ???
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
        "lemon lysol wipes" to "cleaning", "vinegar floor cleaner" to "cleaning", "apple scented hand soap" to "bathroom",
        "oatmeal body lotion" to "bathroom", "charcoal toothpaste" to "bathroom", "strawberry lip gloss" to "bathroom",
        "peanut butter dog biscuits" to "other", "salmon cat food" to "other", "vanilla candle" to "other", "apple watch band" to "other",
        "tomato plant" to "other", "tissue paper" to "other", "starbucks gift card" to "other", "chicken wire" to "other"
    ).forEach { (typed, room) -> assertEquals(typed, room, roomFor(typed)) }

    @Test fun slipsAndPluralsStillMatch() = mapOf(
        "shampo" to "bathroom", "tooth-paste" to "bathroom", "deoderant" to "bathroom", "brocolli" to "kitchen", "bannanas" to "kitchen",
        "tomatos" to "kitchen", "yoghurt" to "kitchen", "detergant" to "cleaning", "Jalapeños" to "kitchen", "CRÈME FRAÎCHE" to "kitchen"
    ).forEach { (typed, room) -> assertEquals(typed, room, roomFor(typed)) }

    /** A near miss of an unrelated word is worse than admitting the item is unknown. */
    @Test fun unknownWordsAreNotForcedIntoARoom() =
        listOf("passport", "lamp", "table", "cable", "hammer", "book", "mouse", "bike pump", "tent", "curtains", "").forEach {
            assertEquals(it, "other", roomFor(it))
        }
}
