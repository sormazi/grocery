package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import java.text.Normalizer

internal val rooms = listOf("kitchen", "bathroom", "cleaning", "other")

/**
 * What belongs where, on the phone so that sorting works offline. The first group with a match wins: food words are
 * also scents and flavours ("coconut shampoo", "chicken dog treats"), so food comes late. The longest phrase is matched
 * first, which is how exceptions are written: "sponge cake" is listed as food and hides "sponge".
 * Plurals, accents, small slips and joined or split words ("dishsoap", "tooth paste") need no entry of their own.
 */
private val groups = listOf(
    "other" to """
        dog, cat, puppy, kitten, pet, bird, hamster, rabbit food, rabbit pellets, fish food, fish tank, aquarium, litter, kibble, leash, bird seed, flea collar,
        purina, friskies, fancy feast, meow mix, milk bone, greenies, whiskas, pedigree, iams, blue buffalo, temptations, churu,
        horse feed, chicken feed, hay
    """,
    "cleaning" to """
        cleaner, cleaning, detergent, laundry, bleach, disinfectant, disinfecting, disinfectant wipe, degreaser, descaler, wipe, sponge, scrubber, scrub brush,
        scouring pad, scouring powder, steel wool, brillo, sos pad, dish soap, dish liquid, dish detergent, dish brush, dish wand, dish glove, dishwashing, dishwashing liquid, dishwasher, washing up liquid, washing powder, washing liquid,
        rinse aid, fabric softener, fabric conditioner, fabric spray, dryer sheet, dryer ball, scent booster, starch spray, stain remover, stain stick, wrinkle release, lint roller, lint brush, color catcher, clothespin, clothes pin,
        trash bag, garbage bag, bin bag, bin liner, trash liner, rubbish bag, compost bag, contractor bag, trash can, garbage can, recycling bag, paper towel, kitchen towel, kitchen roll, shop towel,
        mop, broom, dustpan, duster, dusting, vacuum, squeegee, plunger, toilet brush, toilet bowl brush, toilet tablet, toilet wand, rubber glove, cleaning glove, latex glove, microfiber, microfibre, dust cloth, rag, chamois,
        air freshener, air spray, room spray, odor eliminator, carpet freshener, carpet powder, furniture polish, wood polish, silver polish, floor polish, floor wax, limescale remover, lime remover, rust remover, mold remover, mildew remover,
        cleaning vinegar, washing soda, borax, ammonia, magic eraser, melamine sponge, bar keeper friend, barkeeper friend, goo gone, scrub daddy, drain opener, drain unclogger, drano, liquid plumr, septic treatment,
        clorox, lysol, windex, tide, tide pod, persil, ariel, gain flings, arm and hammer detergent, downy, bounce sheet, lenor, comfort softener, oxiclean, oxi clean, vanish, shout spray, spray and wash, woolite, dreft, all free clear,
        dawn, palmolive, fairy liquid, joy dish, cascade, finish tab, finish quantum, jet dry, ajax, comet powder, cif, pine sol, pinesol, fabuloso, mr clean, simple green, easy off, scrubbing bubbles, febreze, glade, air wick, airwick, pledge,
        swiffer, bona, murphy oil, zep, bounty, viva towel, brawny, hefty, glad bag, scotch brite, o cedar, libman, mrs meyers, mrs meyer, seventh generation, bissell, calgon, resolve carpet, endust, method spray, chlorox,
        mop bucket, cleaning bucket
    """,
    "bathroom" to """
        shampoo, body wash, shower gel, shower cream, shower oil, bubble bath, bath bomb, bath salt, bath oil, bath towel, bath mat, bath rug, bath tissue, bath toy, epsom salt, epsom, soap, hand sanitizer, sanitizer, hand wash, handwash, face wash,
        cleanser, facial, face cleaner, face mask, sheet mask, face cream, face scrub, face towel, face cloth, washcloth, wash cloth, hand towel, body scrub, body spray, body mist, body oil, body cream, body butter, body lotion, exfoliator, exfoliant, toner, serum, hyaluronic acid, salicylic acid, retinol, niacinamide, micellar water, witch hazel,
        moisturizer, moisturiser, moisturizing cream, lotion, hand cream, foot cream, eye cream, night cream, day cream, cold cream, shea butter, cocoa butter, baby oil, massage oil, hair oil, beard oil, tea tree oil, argan oil, castor oil, essential oil, vaseline, petroleum jelly, aquaphor, aloe gel, aloe vera gel, glycerin,
        lip balm, lip gloss, lip liner, lipstick, chapstick, mascara, eyeliner, eyeshadow, eye shadow, eyebrow, concealer, bronzer, highlighter makeup, setting spray, setting powder, makeup, make up, makeup remover, makeup wipe, false eyelash, eyelash, beauty blender, perfume, cologne, fragrance, aftershave, after shave, talcum powder, baby powder, body powder,
        toothpaste, toothbrush, tooth brush, whitening strip, mouthwash, mouth wash, mouth guard, denture, floss, dental, interdental, water pick, waterpik, tongue scraper, retainer cleaner, retainer case, orthodontic wax,
        toilet paper, toilet roll, toilet tissue, toilet seat, loo roll, tp, tissue, facial tissue, flushable wipe, baby wipe, wet wipe, face wipe, facial wipe, makeup removing wipe, feminine wipe, body wipe, moist wipe, intimate wash, bidet, shower, bathtub, bath,
        deodorant, antiperspirant, razor, razor blade, shaver, shaving, shaving cream, shave gel, shaving gel, shave cream, wax strip, hair removal, nair, tweezer, nail polish, nail varnish, nail polish remover, nail clipper, nail file, emery board, cuticle, acetone, press on nail,
        hair spray, hairspray, hair gel, hair mousse, hair wax, hair dye, hair color, hair mask, hair serum, hair tie, hair clip, hair brush, hairbrush, hair band, hair cream, pomade, bobby pin, scrunchie, headband, loofah, shower curtain, bath sponge, body sponge, makeup sponge, makeup brush, konjac sponge, pumice stone,
        cotton ball, cotton swab, cotton bud, cotton round, cotton pad, cotton wool, q tip, tampon, sanitary pad, sanitary napkin, sanitary towel, maxi pad, panty liner, pantyliner, menstrual, menstrual cup, period underwear, condom, lubricant, lube, pregnancy test, ovulation test,
        diaper, nappy, pull up diaper, diaper cream, diaper rash cream, training pant, incontinence,
        sunscreen, sun screen, sunblock, sun cream, after sun, tanning, self tanner, spf, bandage, band aid, first aid, gauze, medical tape, neosporin, antibiotic, antiseptic, hydrogen peroxide, peroxide, rubbing alcohol, isopropyl alcohol, isopropyl, thermometer, heating pad, ice pack, blister, hydrocortisone, calamine,
        medicine, medication, prescription, painkiller, pain relief, pain reliever, ibuprofen, acetaminophen, paracetamol, aspirin, naproxen, antihistamine, allergy, antacid, laxative, stool softener, cough, cough drop, cough syrup, cold medicine, cold and flu, throat lozenge, lozenge, nasal spray, nasal strip, saline, eye drop, ear drop, ear plug, earplug, contact solution, contact lens, lens solution, covid test, fever reducer, melatonin, sleep aid, nicotine, nicotine gum, inhaler, insulin,
        vitamin, multivitamin, supplement, probiotic, prebiotic capsule, fish oil, cod liver oil, omega 3, iron tablet, zinc, magnesium, calcium tablet, folic acid, biotin, ashwagandha, turmeric capsule, creatine capsule,
        dove, olay, nivea, neutrogena, cetaphil, cerave, aveeno, eucerin, garnier, loreal, l oreal, maybelline, clinique, the ordinary, la roche posay, pantene, head and shoulder, head shoulder, herbal essence, tresemme, suave, irish spring, dial soap, softsoap, dr bronner, old spice, axe body, native deodorant, degree deodorant, right guard, speed stick, gillette, venus razor, schick, harrys razor,
        colgate, crest, sensodyne, oral b, listerine, scope mouthwash, aquafresh, arm and hammer toothpaste, polident, charmin, cottonelle, quilted northern, angel soft, scott tissue, andrex, kleenex, puffs tissue, tampax, kotex, always pad, playtex, u by kotex, huggies, pampers, luvs, desitin, carmex, burts bee, blistex, eos,
        advil, tylenol, motrin, aleve, excedrin, midol, bayer, benadryl, claritin, zyrtec, allegra, flonase, sudafed, mucinex, nyquil, dayquil, robitussin, theraflu, vicks, vaporub, halls, ricola, tums, rolaids, pepto, pepto bismol, imodium, miralax, metamucil, pepcid, alka seltzer, visine, icy hot, bengay, bengay cream, airborne, emergen c,
        conditioner, hair, hair care, haircare, body, face, lip, skincare, skin care, suncare, sun care, bb cream, cc cream, wrinkle cream, anti wrinkle, contour, false nail, nail art, nail kit, nail glue, nail care, manicure, pedicure, depilatory, hygiene, eau de toilette, eau de parfum, eye pencil, eye gel, eye mask, eyelid, lens case, breast pump, nursing pad, breast pad
    """,
    "other" to """
        battery, light bulb, lightbulb, bulb, candle, candlestick, wick, match, matchbox, lighter, lighter fluid, firewood, fire starter, charcoal, propane, bbq grill, flashlight, extension cord, power strip, charger, charging, usb, usb cable, hdmi, lightning cable, phone case, screen protector, headphone, earbud, airpod, memory card, sd card, adapter, printer, ink cartridge, toner cartridge, printer ink, printer paper, laptop, keyboard, mouse pad,
        duct tape, scotch tape, masking tape, packing tape, painters tape, electrical tape, tape, glue, super glue, superglue, screw, nail gun, picture nail, wall hook, command hook, command strip, zip tie, string light, twine, hammer, screwdriver, drill, wrench, plier, tape measure, sandpaper, paint, paintbrush, paint brush, paint roller, caulk, spackle, wd 40, motor oil, engine oil, antifreeze, coolant, windshield washer fluid, washer fluid, windshield, car wash, car wax, car freshener, car charger, tire, gasoline, gas can, air filter, furnace filter, hvac filter, humidifier, space heater, lamp, lampshade, picture frame,
        flower, bouquet, rose bouquet, houseplant, plant pot, flower pot, planter, vase, potting soil, potting mix, soil, mulch, compost, fertilizer, plant food, garden hose, gardening glove, grass seed, flower seed, vegetable seed, weed killer, insect repellent, bug spray, bug repellent, off spray, mosquito, mosquito repellent, ant trap, ant bait, roach trap, roach spray, raid, mouse trap, mousetrap, rat trap, fly trap, moth ball, mothball, citronella, rock salt, ice melt, snow shovel, shovel, rake,
        card, birthday card, greeting card, gift card, thank you card, gift wrap, wrapping paper, gift bag, gift box, gift, ribbon, tissue paper, balloon, party favor, party hat, party decoration, streamer, confetti, birthday candle, christmas light, christmas tree, ornament, decoration, wreath, tinsel, stocking stuffer, easter basket,
        stamp, envelope, notebook, notepad, note pad, sticky note, post it, index card, binder, paper clip, staple, stapler, pen, pencil, pencil lead, eraser, marker, sharpie, highlighter, crayon, colored pencil, copy paper, construction paper, graph paper, poster board, scissors, calculator, planner, calendar, coloring book, magazine, newspaper, shipping box, cardboard box, bubble wrap, packing peanut, moving box,
        sock, underwear, shirt, tshirt, t shirt, pants, jeans, shoe, shoes, shoe polish, shoelace, insole, slipper, winter glove, mitten, winter hat, scarf, jacket, coat, sweater, bra, tights, legging, umbrella, sunglasses, reading glasses, hanger, sewing kit, sewing thread, thread, needle, safety pin, yarn, backpack, tote bag, luggage tag, wallet, watch battery,
        pillow, pillowcase, bed sheet, bedsheet, sheet set, blanket, duvet, comforter, mattress, mattress protector, curtain, rug, towel, laundry basket, storage bin, storage box, toy, toy car, lego, puzzle, board game, playing card, play doh, doll, stuffed animal, tennis ball, yoga mat, bike, bike pump, book light,
        cigarette, cigar, tobacco, vape, rolling paper, lottery ticket, incense, sage bundle, passport, padlock, tent, ice chest, sleeping bag, beach towel, beach chair, dry cleaning, duracell, energizer, eveready, elmers, kingsford,
        apple watch, tomato plant, basil plant, herb plant, legal pad, picture hook, box fan, ceiling fan, desk fan, wine cooler bag, baseball hat, paperback, varnish, chicken wire, wallpaper, house key, key ring, keychain, wire hanger
    """,
    "kitchen" to """
        food, snack, lunch, dinner, breakfast, meal, leftover, produce, fruit, vegetable, veggie, grocery, organic, sauce, dressing, dip, spread, seasoning, spice, herb, marinade, rub, gravy, paste, puree, powder drink, drink, beverage, dessert, frozen dinner, microwave dinner, tv dinner, meal kit, sandwich, wrap, bar, bite, crisp, cracker, roll, loaf, slice, fillet, filet, patty, nugget, tender, wing, drumstick, breast, thigh, rib, ribs, cutlet, broth, stock, bouillon, bouillon cube, soup, stew, chowder, chili, chilli, curry, casserole, stir fry, batter, dough, crust, filling, topping, sprinkle, frosting, icing, glaze, syrup, extract, flavoring, food coloring, sweetener, pickle, relish, chutney,
        milk, milk alternative, oat milk, almond milk, soy milk, soymilk, rice milk, coconut milk, buttermilk, condensed milk, evaporated milk, half and half, half half, cream, creamer, whipped cream, cool whip, sour cream, creme fraiche, crema, custard, yogurt, yoghurt, kefir, lassi, skyr, butter, margarine, ghee, lard, shortening, crisco, egg, egg white, cheese, cheddar, mozzarella, parmesan, parmigiano, pecorino, feta, brie, camembert, gouda, gruyere, manchego, provolone, ricotta, mascarpone, burrata, halloumi, paneer, queso, queso fresco, monterey jack, pepper jack, colby, swiss, havarti, muenster, goat cheese, blue cheese, gorgonzola, string cheese, babybel, velveeta,
        apple, banana, orange, clementine, mandarin, tangerine, satsuma, grapefruit, pomelo, lemon, lime, grape, berry, strawberry, blueberry, raspberry, blackberry, cranberry, cherry, peach, nectarine, apricot, plum, pear, mango, mangoes, papaya, pineapple, kiwi, melon, watermelon, cantaloupe, honeydew, pomegranate, fig, date, prune, raisin, currant, guava, lychee, dragon fruit, passion fruit, passionfruit, persimmon, starfruit, jackfruit, durian, coconut, plantain, rhubarb, acai, avocado, avo, applesauce,
        tomato, potato, sweet potato, yam, cassava, yuca, taro, onion, shallot, scallion, leek, chive, garlic, ginger, turmeric, galangal, lemongrass, carrot, parsnip, turnip, rutabaga, beet, beetroot, radish, daikon, celery, celeriac, fennel, cucumber, zucchini, courgette, squash, pumpkin, eggplant, aubergine, okra, pepper, capsicum, jalapeno, habanero, serrano, poblano, chipotle, broccoli, broccolini, cauliflower, cabbage, bok choy, pak choi, brussels sprout, brussel sprout, sprout, kale, chard, collard, spinach, arugula, rocket, lettuce, romaine, iceberg, salad, salad kit, coleslaw, slaw, watercress, endive, radicchio, greens, mushroom, shiitake, portobello, truffle, corn, pea, snap pea, edamame, green bean, asparagus, artichoke, cilantro, coriander, parsley, basil, mint, thyme, rosemary, oregano, sage, dill, tarragon, bay leaf, bay leaves, curry leaf, curry leaves, seaweed, nori, kelp, kombu, bamboo shoot, water chestnut, olive, caper, sauerkraut, kimchi, butter lettuce,
        chicken, beef, steak, brisket, sirloin, ribeye, ground meat, meat, meatball, meatloaf, mince, pork, pork chop, bacon, ham, prosciutto, pancetta, salami, pepperoni, sausage, bratwurst, chorizo, hot dog, corn dog, frankfurter, deli, cold cut, lunch meat, lunchables, jerky, turkey, duck, lamb, veal, goat, venison, bison, bologna, pastrami, liver, oxtail, spam, burger, hamburger, fish, fish stick, salmon, lox, tuna, cod, tilapia, halibut, haddock, trout, bass, snapper, catfish, mahi mahi, sardine, anchovy, mackerel, herring, shrimp, prawn, crab, lobster, scallop, clam, razor clam, mussel, oyster, squid, calamari, octopus, caviar, roe, seafood, surimi, sushi, sashimi, tofu, tempeh, seitan, vegan, plant based, impossible burger, beyond burger, beyond meat,
        bread, breadcrumb, panko, crouton, toast, sourdough, baguette, ciabatta, focaccia, brioche, bun, bagel, english muffin, muffin, croissant, scone, biscuit, tortilla, taco, taco shell, burrito, enchilada, tamale, tostada, quesadilla, fajita, pita, naan, roti, chapati, paratha, lavash, dosa, idli, samosa, injera, crumpet, pretzel, pancake, waffle, french toast, crepe, donut, doughnut, danish pastry, pastry, cinnamon roll, cake, cupcake, cheesecake, sponge cake, pie, tart, brownie, cookie, macaron, wafer, ladyfinger,
        rice, risotto, arborio, basmati, jasmine rice, quinoa, couscous, bulgur, barley, farro, millet, buckwheat, polenta, grits, cornmeal, cornstarch, corn starch, corn flour, tapioca, semolina, flour, atta, besan, maida, masa, yeast, gluten, baking, baking soda, baking powder, baking mix, bicarbonate, cream of tartar, gelatin, agar, xanthan gum, pasta, spaghetti, angel hair, angel hair pasta, macaroni, penne, rigatoni, fusilli, linguine, fettuccine, lasagna, lasagne, ravioli, tortellini, gnocchi, orzo, noodle, ramen, udon, soba, pho, vermicelli, rice noodle, rice cake, rice paper, pad thai, lo mein, chow mein, mac and cheese, mac n cheese, mac cheese, mac, oat, oatmeal, porridge, muesli, granola, cereal, bran, wheat, wheat germ, rye, flax, flaxseed, chia, chia seed, hemp heart, sesame, sesame seed, sunflower seed, pumpkin seed, poppy seed, pepita, bean, black bean, kidney bean, refried bean, lentil, chickpea, garbanzo, dal, daal, dahl, chana, rajma, urad, toor, moong, falafel, hummus,
        salt, sugar, stevia, splenda, honey, agave, maple syrup, molasses, corn syrup, jaggery, cinnamon, nutmeg, clove, cardamom, cumin, paprika, cayenne, saffron, sumac, zaatar, za atar, masala, garam masala, five spice, allspice, vanilla, everything bagel, chili powder, chili flake, red pepper flake, msg, oil, olive oil, vegetable oil, canola, cooking spray, pam spray, vinegar, balsamic, soy sauce, tamari, coconut amino, fish sauce, oyster sauce, hoisin, teriyaki, sriracha, tabasco, hot sauce, chili crisp, chilli crisp, chili oil, chili sauce, sambal, gochujang, gochugaru, doenjang, miso, mirin, sake, dashi, wasabi, worcestershire, ketchup, catsup, mustard, mayonnaise, mayo, aioli, ranch, vinaigrette, bbq sauce, barbecue sauce, tahini, pesto, marinara, alfredo, salsa, salsa verde, pico de gallo, guacamole, guac, tzatziki, harissa, chimichurri, peanut butter, almond butter, nut butter, pb, pbj, nutella, jam, jelly, marmalade, preserve, marmite, vegemite, tamarind, furikake,
        nut, peanut, almond, cashew, walnut, pecan, pistachio, hazelnut, macadamia, pine nut, brazil nut, trail mix, chip, tortilla chip, potato chip, crisps, popcorn, rice cracker, pork rind, cheese puff, puff pastry, phyllo, filo, granola bar, protein bar, protein, protein powder, protein shake, whey, collagen, creatine, energy bar, fruit snack, gummy bear, gummy, candy, candy cane, cotton candy, candy floss, chocolate, cocoa, cacao, hot chocolate, marshmallow, caramel, toffee, fudge, licorice, lollipop, gum, chewing gum, breath mint, ice cream, ice cream cone, gelato, sorbet, sherbet, frozen yogurt, froyo, popsicle, ice pop, ice lolly, mochi, boba, pudding, jello, jell o, trifle, tiramisu, halva, baklava, gulab jamun, matzo, challah, hash brown, tater tot, french fry, fries, frozen fry, onion ring, dumpling, gyoza, potsticker, wonton, spring roll, egg roll, bao, pierogi, pizza, hot pocket, tofurky, infant formula, baby formula, formula, baby food, baby cereal,
        water, ice, ice cube, sparkling, seltzer, club soda, tonic water, soda, pop, soda pop, cola, coke, sprite, pepsi, ginger ale, root beer, lemonade, limeade, juice, cider, smoothie, shake, coffee, espresso, cold brew, coffee pod, coffee filter, k cup, kcup, nespresso, latte, cappuccino, decaf, tea, tea bag, chai, matcha, yerba mate, kombucha, coconut water, vitamin water, vitamin d milk, electrolyte, sports drink, energy drink, body armor, bodyarmor, wine, champagne, prosecco, beer, lager, ale, stout, ipa, hard seltzer, vodka, gin, rum, whiskey, whisky, bourbon, scotch, tequila, mezcal, brandy, cognac, liqueur, vermouth, aperol, bitters, cocktail, cocktail mixer, margarita, margarita mix, sangria, liquor, alcohol,
        foil, aluminum foil, aluminium foil, tin foil, plastic wrap, saran wrap, cling film, cling wrap, clingfilm, wax paper, parchment, parchment paper, baking paper, ziploc, ziplock, zip lock, freezer bag, sandwich bag, storage bag, food storage, food container, tupperware, lunch box, lunch bag, paper bag, paper plate, paper bowl, paper cup, plastic cup, solo cup, plastic fork, plastic spoon, cutlery, silverware, napkin, straw, toothpick, skewer, cupcake liner, muffin liner, water filter, brita, brita filter, water bottle, thermos,
        pan, pot, frying pan, skillet, wok, saucepan, stockpot, baking sheet, baking tray, baking dish, muffin tin, cake pan, cookie sheet, cooling rack, cutting board, chopping board, knife, knives, fork, spoon, spatula, ladle, whisk, tong, peeler, grater, colander, strainer, can opener, bottle opener, corkscrew, measuring cup, measuring spoon, mixing bowl, bowl, plate, mug, cup, glass, wine glass, dish rack, dish towel, dishcloth, dish cloth, tea towel, oven mitt, pot holder, apron, blender, toaster, kettle, microwave, air fryer, air fryer liner, rice cooker, slow cooker, instant pot, coffee maker, food processor, meat thermometer, pastry brush, basting brush, vegetable brush, grill brush, salad spinner, rolling pin, cookie cutter, chopstick, shaker, cocktail shaker, cooking thermometer, candy thermometer, dish drying rack, kitchen glove, kitchen scale, kitchen, kitchen scissors, kitchen shears,
        dove chocolate, dove dark chocolate, dove milk chocolate, dove ice cream, dove promise, crest of wheat, perfect bar, clif bar, clif, kind bar, larabar, rxbar, quest bar, nature valley, nutri grain, pop tart, poptart, cheerio, frosted flake, froot loop, rice krispie, corn flake, lucky charm, cocoa puff, raisin bran, special k, chex, kelloggs, quaker, oreo, chips ahoy, biscoff, lotus biscoff, nutter butter, fig newton, milano, digestive, digestive biscuit, hobnob, jaffa cake, pocky, goldfish, goldfish cracker, cheez it, ritz, triscuit, wheat thin, saltine, graham cracker, animal cracker, dorito, cheeto, frito, lays, ruffles, pringle, tostitos, takis, sunchip, funyun, pirates booty, skinnypop, smartfood, snickers, twix, kitkat, kit kat, reeses, hershey, m m, skittle, starburst, sour patch, sour patch kid, haribo, twizzler, jolly rancher, tic tac, altoid, trident gum, orbit gum, extra gum, ferrero rocher, lindt, ghirardelli, toblerone, cadbury, milka, godiva,
        laoganma, lao gan ma, laogangma, kewpie, heinz, hellmanns, best foods, frenchs mustard, raos, prego, ragu, barilla, buitoni, kraft, annies, campbells, progresso, swanson, maruchan, nissin, shin ramyun, buldak, samyang, indomie, maggi, cup noodle, kikkoman, huy fong, tajin, goya, old bay, lawrys, mccormick, hidden valley, a1 sauce, franks red hot, cholula, tapatio, valentina, chobani, fage, oikos, yoplait, siggis, danone, activia, philadelphia, land o lakes, kerrygold, oatly, silk milk, califia, almond breeze, fairlife, horizon milk, lactaid, eggo, digiorno, totinos, stouffers, lean cuisine, amys, trader joe, ben and jerry, ben jerry, haagen dazs, talenti, magnum ice cream, klondike, tyson, perdue, oscar mayer, hillshire, jimmy dean, boars head, johnsonville, morningstar, gardein, birds eye, green giant, dole, del monte, chiquita, driscolls, ocean spray, tropicana, simply orange, minute maid, welchs, motts, capri sun, kool aid, gatorade, powerade, liquid iv, liquid i v, red bull, monster energy, celsius, prime hydration, la croix, lacroix, perrier, pellegrino, san pellegrino, topo chico, bubly, polar seltzer, spindrift, liquid death, fiji water, evian, dasani, aquafina, smartwater, poland spring, dr pepper, mountain dew, mtn dew, fanta, 7 up, 7up, canada dry, schweppes, olipop, poppi, snapple, arizona tea, lipton, twinings, starbucks, folgers, dunkin, nescafe, lavazza, illy, maxwell house, peets, budweiser, bud light, coors, corona, heineken, modelo, stella artois, guinness, white claw, truly seltzer, ensure, pediasure, soylent, huel, enfamil, similac, gerber,
        kumquat, rooibos, hake, plaice, turbot, carp, pike, perch, eel, monkfish, swordfish, sole fillet, gherkin, flatbread, breadstick, chestnut, anise, star anise, fenugreek, spelt, amaranth, raclette, nougat, mousse, terrine, foie gras, pate, quiche, quiches, legume, wakame, tabbouleh, dolma, offal, heart, confit, goji, gooseberry, elderberry, elderflower, mulberry, comte, quark, curd, emmental, edam, jarlsberg, asiago, romano, schnitzel, kielbasa, andouille, mortadella, omelette, rabbit, sponge finger, sponge pudding, veggie dog, chili dog, turkey dog, cheese dog, body armour, black eyed pea, eye round, eye of round, eye round steak, honeycomb, lavender honey, brocoli, brocolli, grain, flake, cheese curl, vegetarian, ice bucket, kitchen twine, grenadine, simple syrup, tonic, spritz, erythritol, monk fruit, allulose, cookie dough, tapenade, antipasto, charcuterie, kebab, kabob, gyro, shawarma, poke, arepa, empanada, pozole, menudo, carnitas, al pastor, barbacoa, tortilla strip, tteokbokki, kimbap, gimbap, bulgogi, katsu, tempura, tonkatsu, congee, char siu, laksa, rendang, satay, biryani, tikka masala, korma, vindaloo, saag, palak, pappadam, papadum, poha, upma, sooji, rava, methi, ajwain, hing, jeera, haldi, amchur, bhindi, karela, lauki, methi leaf, curry powder, bouquet garni, italian seasoning, adobo, sazon, crabmeat, lychees, soursop, kiwifruit, blackcurrant, redcurrant, lingonberry, bilberry, muskmelon, peppercorn, caraway, spearmint, sorrel, seed, laurel, sole, seabream, pollock, whiting, cuttlefish, crayfish, shellfish, shark, mutton, boar, tripe, lardon, merguez, rillette, tagliatelle, gingerbread, rusk, madeleine, marzipan, panna cotta, limoncello, ouzo, armagnac, fritter, meat pie, dairy, cheese ball, frozen, canned, kohlrabi, jicama, tomatillo, nopales, microgreen, bean sprout, water cracker, crispbread, melba toast, oatcake, shortbread, macaroon, eclair, profiterole, cannoli, panettone, stollen, strudel, turnover, danish
    """,
    // Words that are only toiletries when no food is named: "blush" but not "blush wine", "pads" but not "pad see ew noodles".
    "bathroom" to """
        pad, blush, comb, foundation, primer, plaster, mask, skin, eye, wax, lash
    """
)

private const val LONGEST = 4
private val marks = Regex("\\p{M}+")
private val apostrophes = Regex("['’`]")
private val plural = Regex("(o|ch|sh|ss|x)es$")
private val breaks = Regex("[^\\p{L}\\p{N}]+")

/** One form for a word however it is written, not a real singular: "cookies" and "cookie" both end as "cooky". */
private fun stem(word: String) = when {
    word.length > 3 && word.endsWith("ies") -> word.dropLast(3) + "y"
    word.length > 2 && word.endsWith("ie") -> word.dropLast(2) + "y"
    word.length < 4 -> word
    plural.containsMatchIn(word) -> word.dropLast(2)
    word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") -> word.dropLast(1)
    else -> word
}
private fun words(name: String) = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(marks, "")
    .replace(apostrophes, "").replace("&", " and ").split(breaks).filter(String::isNotEmpty)
private fun List<String>.key() = joinToString("") { stem(it) }

/** Each phrase without its spaces, and the group it belongs to. */
private val index: Map<String, Int> by lazy {
    buildMap { groups.forEachIndexed { group, (_, names) -> names.split(',').forEach { putIfAbsent(words(it).key(), group) } } }
}
private val slips by lazy { index.keys.filter { it.length >= 5 }.groupBy { it[0] } }

/** The group whose phrase is a typing slip away. Only for longer words, where a slip rarely spells another item. */
private fun nearest(word: String): Int? {
    if (word.length < 6 || word.any(Char::isDigit)) return null
    val allowed = if (word.length < 10) 1 else 2
    return slips[word[0]].orEmpty().map { it to distance(word, it, allowed) }.filter { it.second <= allowed }
        .minByOrNull { it.second }?.let { index[it.first] }
}

/** Letters added, dropped, changed or swapped with their neighbour. More than [limit] counts as [limit] + 1. */
private fun distance(a: String, b: String, limit: Int): Int {
    if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
    val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
    for (i in 1..a.length) for (j in 1..b.length) {
        val same = if (a[i - 1] == b[j - 1]) 0 else 1
        d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + same)
        if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
    }
    return d[a.length][b.length]
}

/** Where an item is most likely kept. Always the same answer for the same name, which undo and shared lists rely on. */
internal fun roomFor(name: String): String {
    val left = words(name).toMutableList<String?>()
    var best: Int? = null
    for (size in minOf(LONGEST, left.size) downTo 1) for (start in 0..left.size - size) {
        val part = left.subList(start, start + size)
        if (null in part) continue
        val group = index[part.filterNotNull().key()] ?: continue
        best = minOf(best ?: group, group)
        part.fill(null)
    }
    best = best ?: words(name).let { all -> (all.map(::stem) + all.key()).mapNotNull(::nearest).minOrNull() }
    return best?.let { groups[it].first } ?: "other"
}

internal fun nameWords(name: String) = words(name)
/** Which word the first product we know starts at, or null. Spelling slips don't count. */
internal fun productAt(name: String): Int? = words(name).let { all ->
    all.indices.firstOrNull { start -> (1..minOf(LONGEST, all.size - start)).any { all.subList(start, start + it).key() in index } }
}

/** What releases up to 1.16 guessed. Only used to tell their guesses from rooms people chose. */
private val earlier = listOf(
    "cleaning" to Regex("""\b(detergent|cleaner|bleach|sponges?|dish soap|laundry|trash bags?|paper towels?|wipes?)\b"""),
    "bathroom" to Regex("""\b(shampoo|conditioner|toothpaste|toothbrush(es)?|soap|toilet paper|deodorant|body wash|floss|razors?)\b"""),
    "kitchen" to Regex("""\b(milk|oats|eggs?|bread|butter|rice|pasta|salt|sugar|flour|fruit|apples?|bananas?|cheese|tea|coffee|beans|biscuits?|yogurt|chicken|oil|juice|tomatoes|onions?|potatoes|garlic|water|cereal|beef|fish|pepper|spinach|carrots?)\b""")
)
private fun earlierRoomFor(name: String) = earlier.firstOrNull { it.second.containsMatchIn(name) }?.first ?: "other"

/** Moves items an earlier release guessed wrong. A room someone set by hand is kept. */
internal fun SQLiteDatabase.sortAgain() {
    val chosen = rawQuery("SELECT DISTINCT stock_id FROM events WHERE action='category'", null).use {
        buildSet { while (it.moveToNext()) add(it.getString(0)) }
    }
    val wrong = inventory().filter { it.id !in chosen && it.room == earlierRoomFor(it.name) && it.room != roomFor(it.name) }
    if (wrong.isEmpty()) return
    beginTransaction()
    try {
        for (item in wrong) execSQL("UPDATE stock SET room=? WHERE id=?", arrayOf(roomFor(item.name), item.id))
        setTransactionSuccessful()
    } finally { endTransaction() }
}
