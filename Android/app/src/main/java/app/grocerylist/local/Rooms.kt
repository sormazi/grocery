package app.grocerylist.local

import android.database.sqlite.SQLiteDatabase
import java.text.Normalizer

internal val rooms = listOf("kitchen", "bathroom", "self-care", "medicine", "cleaning", "baby", "pets", "household", "other")

private class Group(val room: String, val before: String, val names: String)

/**
 * What belongs where, on the phone so that sorting works offline. The first group with a match wins: food words are
 * also scents and flavours ("coconut shampoo", "chicken dog treats"), so food comes late. The longest phrase is matched
 * first, which is how exceptions are written: "sponge cake" is listed as food and hides "sponge".
 * Plurals, accents, small slips and joined or split words ("dishsoap", "tooth paste") need no entry of their own.
 * [Group.before] and the "+" in front of a phrase say what the last release with four rooms knew: its groups had that
 * room, and it did not have that phrase. [roomBefore] needs both, to tell its guesses from rooms people chose.
 */
private val groups = listOf(
    Group("pets", "other", """
        dog, cat, puppy, kitten, pet, bird, hamster, rabbit food, rabbit pellets, fish food, fish tank, aquarium, litter, kibble, leash, bird seed, flea collar, purina, friskies, fancy feast, meow mix, milk bone, greenies,
        whiskas, pedigree, iams, blue buffalo, temptations, churu, horse feed, chicken feed, hay, +puppy pad, +pet hair, +poop bag, +dog poop bag, +chew toy, +catnip, +pet store, +fish flake, +guinea pig, +hamster bedding,
        +heartworm, +flea, +flea treatment, +tick collar, +frontline, +nexgard, +blue wilderness, +rawhide, +bully stick, +turtle food, +reptile, +crickets, +tidy cat, +sheba, +hills science, +royal canin, +chewy, +doggy, +kennel,
        +pet carrier, +pet bed, +aspca, +veterinary, +vet visit, +hamster wheel, +bird cage, +goldfish food, +dog bed, +scratching post, +cat tree, +wet nose, +beneful, +rachael ray nutrish, +nutrish, +orijen, +acana, +wellness
        core, +taste of the wild, +natural balance, +pup peroni, +beggin strip, +dentastix, +feliway, +arm and hammer litter, +fresh step, +worlds best litter, +aquarium gravel, +parakeet, +chinchilla, +hedgehog, +suet
    """),
    Group("cleaning", "cleaning", """
        cleaner, cleaning, detergent, laundry, bleach, disinfectant, disinfecting, disinfectant wipe, degreaser, descaler, wipe, sponge, scrubber, scrub brush, scouring pad, scouring powder, steel wool, brillo, sos pad, dish soap,
        dish liquid, dish detergent, dish brush, dish wand, dish glove, dishwashing, dishwashing liquid, dishwasher, washing up liquid, washing powder, washing liquid, rinse aid, fabric softener, fabric conditioner, fabric spray,
        dryer sheet, dryer ball, scent booster, starch spray, stain remover, stain stick, wrinkle release, lint roller, lint brush, color catcher, clothespin, clothes pin, trash bag, garbage bag, bin bag, bin liner, trash liner,
        rubbish bag, compost bag, contractor bag, trash can, garbage can, recycling bag, paper towel, kitchen towel, kitchen roll, shop towel, mop, broom, dustpan, duster, dusting, vacuum, squeegee, plunger, toilet brush, toilet
        bowl brush, toilet tablet, toilet wand, rubber glove, cleaning glove, latex glove, microfiber, microfibre, dust cloth, rag, chamois, air freshener, air spray, room spray, odor eliminator, carpet freshener, carpet powder,
        furniture polish, wood polish, silver polish, floor polish, floor wax, limescale remover, lime remover, rust remover, mold remover, mildew remover, cleaning vinegar, washing soda, borax, ammonia, magic eraser, melamine
        sponge, bar keeper friend, barkeeper friend, goo gone, scrub daddy, drain opener, drain unclogger, drano, liquid plumr, septic treatment, clorox, lysol, windex, tide, tide pod, persil, ariel, gain flings, arm and hammer
        detergent, downy, bounce sheet, lenor, comfort softener, oxiclean, oxi clean, vanish, shout spray, spray and wash, woolite, dreft, all free clear, dawn, palmolive, fairy liquid, joy dish, cascade, finish tab, finish
        quantum, jet dry, ajax, comet powder, cif, pine sol, pinesol, fabuloso, mr clean, simple green, easy off, scrubbing bubbles, febreze, glade, air wick, airwick, pledge, swiffer, bona, murphy oil, zep, bounty, viva towel,
        brawny, hefty, glad bag, scotch brite, o cedar, libman, mrs meyers, mrs meyer, seventh generation, bissell, calgon, resolve carpet, endust, method spray, chlorox, mop bucket, cleaning bucket, +scrubbing, +freshener, +dish
        rag, +lint, +purifier filter, +dust mop, +feather duster, +dusting spray, +lens cleaner, +screen cleaner, +jewelry cleaner, +brass polish, +shoe deodorizer, +deodorizer, +dehumidifier bag, +damprid, +disposal cleaner,
        +garbage disposal, +grout, +tile cleaner, +shower cleaner, +tilex, +kaboom, +lime away, +clr, +bar keepers, +bon ami, +soft scrub, +ecover, +biokleen, +puracy, +blueland, +dropps, +caldrea, +better life, +dr beckmann,
        +zout, +tide to go, +rit dye remover, +color safe bleach, +whitener, +clothes softener, +suavitel, +purex, +wisk, +roomba, +dyson, +dirt devil, +eureka, +scrubbing brush, +bottle cleaner, +cleaning cloth, +chux, +handi
        wipe, +wettex, +jif cleaner, +flash cleaner, +domestos, +harpic, +dettol, +surf excel, +compactor bag, +force flex, +ruffies
    """),
    Group("baby", "bathroom", """
        baby oil, baby powder, baby wipe, diaper, nappy, pull up diaper, diaper cream, diaper rash cream, training pant, huggies, pampers, luvs, desitin, breast pump, nursing pad, breast pad, +baby shampoo, +baby lotion, +baby
        wash, +baby soap, +baby bath, +baby bottle, +baby sunscreen, +baby toothpaste, +baby toothbrush, +baby detergent, +baby laundry detergent, +baby monitor, +baby clothes, +baby blanket, +baby sock, +baby toy, +onesie, +bib,
        +burp cloth, +swaddle, +pacifier, +binky, +teether, +teething, +teething ring, +gripe water, +sippy cup, +bottle nipple, +bottle brush, +bottle warmer, +breast milk bag, +milk storage bag, +nipple cream, +crib, +crib
        sheet, +stroller, +car seat, +bassinet, +diaper bag, +diaper pail bag, +diaper genie, +swim diaper, +boogie wipe, +aquaphor baby, +johnsons baby, +water wipe, +honest diaper, +bassinet sheet, +baby food pouch, +baby
        carrier, +playpen, +high chair, +booster seat, +potty training, +pull ups, +night light baby, +teether toy, +munchkin, +dr brown, +philips avent, +comotomo, +medela, +haakaa, +lansinoh, +boppy, +boudreaux, +butt paste, +a
        and d ointment, +triple paste, +balmex, +aveeno baby, +the honest company, +honest company, +seventh generation diaper, +dreft baby, +nosefrida, +saline drops baby, +little remedies, +mylicon, +infant tylenol, +infant
        advil, +pedialyte, +mam pacifier, +tommee tippee, +nanobebe, +skip hop, +fisher price
    """),
    Group("bathroom", "bathroom", """
        shampoo, conditioner, body wash, shower gel, shower cream, shower oil, bath towel, bath mat, bath rug, bath tissue, bath toy, soap, hand sanitizer, sanitizer, hand wash, handwash, washcloth, wash cloth, hand towel, face
        towel, face cloth, toothpaste, toothbrush, tooth brush, whitening strip, mouthwash, mouth wash, mouth guard, denture, floss, dental, interdental, water pick, waterpik, tongue scraper, retainer cleaner, retainer case,
        orthodontic wax, toilet paper, toilet roll, toilet tissue, toilet seat, loo roll, tp, tissue, facial tissue, flushable wipe, wet wipe, feminine wipe, body wipe, moist wipe, intimate wash, bidet, shower, bathtub, bath,
        deodorant, antiperspirant, razor, razor blade, shaver, shaving, shaving cream, shave gel, shaving gel, shave cream, loofah, shower curtain, bath sponge, body sponge, cotton ball, cotton swab, cotton bud, cotton round,
        cotton pad, cotton wool, q tip, tampon, sanitary pad, sanitary napkin, sanitary towel, maxi pad, panty liner, pantyliner, menstrual, menstrual cup, period underwear, condom, lubricant, lube, incontinence, hygiene, dove,
        pantene, head and shoulder, head shoulder, herbal essence, tresemme, suave, irish spring, dial soap, softsoap, dr bronner, old spice, axe body, native deodorant, degree deodorant, right guard, speed stick, gillette, venus
        razor, schick, harrys razor, colgate, crest, sensodyne, oral b, listerine, scope mouthwash, aquafresh, arm and hammer toothpaste, polident, charmin, cottonelle, quilted northern, angel soft, scott tissue, andrex, kleenex,
        puffs tissue, tampax, kotex, always pad, playtex, u by kotex, +face soap, +tooth powder, +bath robe, +bathrobe, +soap dispenser, +soap dish, +toothbrush holder, +toilet, +hygienic, +underarm, +bar of soap, +body bar, +mens
        shave, +cartridge razor, +safety razor, +beard trimmer, +nose hair trimmer, +teeth whitening, +toothpick floss, +plackers, +glide floss, +floss pick, +tongue cleaner, +arc toothbrush, +sonicare, +water flosser, +act
        mouthwash, +therabreath, +hello toothpaste, +toms of maine, +marvis, +parodontax, +efferdent, +fixodent, +dove men, +axe spray, +secret deodorant, +sure deodorant, +arrid, +mitchum, +dry idea, +schmidts, +zest soap, +ivory
        soap, +irish spring soap, +caress, +lever 2000, +cetaphil bar, +yardley, +method hand soap, +purell, +germ x, +vo5, +garnier fructis, +fructis, +nexxus, +redken, +paul mitchell, +biolage, +selsun blue, +nizoral, +denorex,
        +t gel, +dandruff, +mane n tail, +kirkland toilet paper, +presto toilet, +who gives a crap, +cushelle, +bathroom tissue, +kleenex box, +u kotex, +stayfree, +carefree liner, +always infinity, +l tampon, +thinx, +diva cup,
        +summers eve, +vagisil, +monistat, +tena, +trojan, +durex, +skyn, +k y jelly, +astroglide, +shower cap, +shower liner, +shower head, +shower mat, +shower gel refill, +toilet spray, +poo pourri, +clairol shampoo
    """),
    Group("self-care", "bathroom", """
        bubble bath, bath bomb, bath salt, bath oil, epsom salt, epsom, face wash, cleanser, facial, face cleaner, face mask, sheet mask, face cream, face scrub, body scrub, body spray, body mist, body oil, body cream, body
        butter, body lotion, exfoliator, exfoliant, toner, serum, hyaluronic acid, salicylic acid, retinol, niacinamide, micellar water, witch hazel, moisturizer, moisturiser, moisturizing cream, lotion, hand cream, foot cream,
        eye cream, night cream, day cream, cold cream, shea butter, cocoa butter, massage oil, hair oil, beard oil, tea tree oil, argan oil, castor oil, essential oil, vaseline, petroleum jelly, aquaphor, aloe gel, aloe vera gel,
        glycerin, lip balm, lip gloss, lip liner, lipstick, chapstick, mascara, eyeliner, eyeshadow, eye shadow, eyebrow, concealer, bronzer, highlighter makeup, setting spray, setting powder, makeup, make up, makeup remover,
        makeup wipe, false eyelash, eyelash, beauty blender, perfume, cologne, fragrance, aftershave, after shave, talcum powder, body powder, face wipe, facial wipe, makeup removing wipe, wax strip, hair removal, nair, tweezer,
        nail polish, nail varnish, nail polish remover, nail clipper, nail file, emery board, cuticle, acetone, press on nail, hair spray, hairspray, hair gel, hair mousse, hair wax, hair dye, hair color, hair mask, hair serum,
        hair tie, hair clip, hair brush, hairbrush, hair band, hair cream, pomade, bobby pin, scrunchie, headband, makeup sponge, makeup brush, konjac sponge, pumice stone, sunscreen, sun screen, sunblock, sun cream, after sun,
        tanning, self tanner, spf, olay, nivea, neutrogena, cetaphil, cerave, aveeno, eucerin, garnier, loreal, l oreal, maybelline, clinique, the ordinary, la roche posay, carmex, burts bee, blistex, eos, hair, hair care,
        haircare, body, face, lip, skincare, skin care, suncare, sun care, bb cream, cc cream, wrinkle cream, anti wrinkle, contour, false nail, nail art, nail kit, nail glue, nail care, manicure, pedicure, depilatory, eau de
        toilette, eau de parfum, eye pencil, eye gel, eye mask, eyelid, +self care, +selfcare, +skincare set, +spa, +clay mask, +eye patch, +pimple patch, +acne, +acne patch, +acne cream, +panoxyl, +sauna, +gua sha, +jade roller,
        +curling iron, +hair dryer, +blow dryer, +hair straightener, +flat iron, +leave in conditioner, +hair treatment, +shower steamer, +heating eye mask, +lip mask, +lip scrub, +body balm, +balm, +beard balm, +bronzing, +henna,
        +wig, +hair extension, +sol de janeiro, +bath and body works, +drunk elephant, +tatcha, +laneige, +glossier, +fenty, +nyx, +revlon, +covergirl, +essie, +opi, +sally hansen, +paulas choice, +differin, +thayers, +bio oil,
        +supergoop, +coppertone, +banana boat, +hawaiian tropic, +moroccanoil, +olaplex, +shea moisture, +cantu, +gel nail, +curler, +hair roller, +keratin, +hair relaxer, +hair bleach, +toner hair, +brow gel, +lash glue, +lash
        serum, +blending sponge, +nail buffer, +foot file, +foot peel, +callus remover, +bath soak, +bath tea, +aromatherapy, +diffuser oil, +essential oil diffuser, +lavender oil, +eucalyptus oil, +peppermint oil, +rose water
        toner, +rosewater, +parfum, +eyelash curler, +setting mist, +tinted moisturizer, +sunless tanner, +blemish, +anti aging, +collagen mask, +dark spot, +hydrocolloid, +benzoyl peroxide, +glycolic, +glycolic acid, +azelaic
        acid, +snail mucin, +cosrx, +innisfree, +etude, +missha, +beauty of joseon, +some by mi, +dr jart, +sulwhasoo, +shiseido, +sk ii, +estee lauder, +lancome, +clarins, +dior, +chanel, +mac lipstick, +urban decay, +too faced,
        +rare beauty, +huda, +morphe, +colourpop, +wet n wild, +rimmel, +elf cosmetics, +e l f, +physicians formula, +almay, +revlon colorstay, +mary kay, +sephora, +ulta, +kiehls, +aesop, +the body shop, +body shop, +la mer,
        +sunday riley, +glow recipe, +youth to the people, +first aid beauty, +vanicream, +lubriderm, +jergens, +gold bond, +curel, +amlactin, +st ives, +noxzema, +clean and clear, +stridex, +clearasil, +biore, +simple cleanser,
        +nars, +bobbi brown, +anastasia, +dyson airwrap, +revlon brush, +got2b, +gatsby, +suavecito, +layrite, +murrays, +carols daughter, +mielle, +tresemme spray, +aqua net, +elnett, +batiste, +manic panic, +arctic fox, +feria,
        +veet, +nads, +sugar wax, +waxing, +sun bum, +blue lizard, +alba botanica
    """),
    Group("medicine", "bathroom", """
        bandage, band aid, first aid, gauze, medical tape, neosporin, antibiotic, antiseptic, hydrogen peroxide, peroxide, rubbing alcohol, isopropyl alcohol, isopropyl, thermometer, heating pad, ice pack, blister, hydrocortisone,
        calamine, medicine, medication, prescription, painkiller, pain relief, pain reliever, ibuprofen, acetaminophen, paracetamol, aspirin, naproxen, antihistamine, allergy, antacid, laxative, stool softener, cough, cough drop,
        cough syrup, cold medicine, cold and flu, throat lozenge, lozenge, nasal spray, nasal strip, saline, eye drop, ear drop, ear plug, earplug, contact solution, contact lens, lens solution, covid test, fever reducer,
        melatonin, sleep aid, nicotine, nicotine gum, inhaler, insulin, vitamin, multivitamin, supplement, probiotic, prebiotic capsule, fish oil, cod liver oil, omega 3, iron tablet, zinc, magnesium, calcium tablet, folic acid,
        biotin, ashwagandha, turmeric capsule, creatine capsule, pregnancy test, ovulation test, advil, tylenol, motrin, aleve, excedrin, midol, bayer, benadryl, claritin, zyrtec, allegra, flonase, sudafed, mucinex, nyquil,
        dayquil, robitussin, theraflu, vicks, vaporub, halls, ricola, tums, rolaids, pepto, pepto bismol, imodium, miralax, metamucil, pepcid, alka seltzer, visine, icy hot, bengay, bengay cream, airborne, emergen c, lens case,
        +calamine lotion, +hydrocortisone cream, +antibiotic ointment, +ointment, +antifungal, +antifungal cream, +itch cream, +anti itch, +arnica, +surgical mask, +medical mask, +n95, +kn95, +hearing aid battery, +hearing aid,
        +pill, +pill organizer, +pill box, +tablet, +capsule, +softgel, +caplet, +vitamin gummy, +gummy vitamin, +immune support, +elderberry gummy, +elderberry syrup, +magnesium citrate, +milk of magnesia, +epipen, +blood
        pressure, +glucose, +glucose monitor, +test strip, +lancet, +syringe, +wart remover, +lice, +lice shampoo, +lice treatment, +medicated, +burn cream, +bug bite, +motion sickness, +dramamine, +loperamide, +loratadine,
        +cetirizine, +omeprazole, +famotidine, +simethicone, +gas x, +dulcolax, +senna, +prilosec, +nexium, +zantac, +dimetapp, +delsym, +chloraseptic, +cepacol, +nicorette, +plan b, +birth control, +unisom, +zzzquil, +preparation
        h, +tiger balm, +biofreeze, +salonpas, +voltaren, +lidocaine, +bacitracin, +betadine, +iodine, +knee brace, +wrist brace, +ankle brace, +compression sock, +crutches, +centrum, +nature made, +olly, +one a day, +protein
        capsule, +collagen capsule, +st johns wort, +echinacea, +coq10, +glucosamine, +iron supplement, +electrolyte tablet, +rash cream, +cold sore, +abreva, +ear wax, +debrox, +refresh tears, +systane, +biotene, +drug, +meds,
        +mg, +mcg, +rx, +pharmacy, +pain patch, +headache, +headache relief, +migraine, +flu, +flu shot, +vaccine, +nausea, +heartburn, +indigestion, +constipation, +diarrhea, +sinus rinse, +neti pot, +congestion, +decongestant,
        +expectorant, +chest rub, +sore throat, +throat spray, +itch relief, +hives, +eczema, +eczema cream, +psoriasis, +sunburn relief, +burn gel, +wound care, +dressing pad, +adhesive bandage, +butterfly closure, +steri strip,
        +cotton gauze, +saline spray, +eye wash, +artificial tears, +allergy eye drop, +antidiarrheal, +anti nausea, +antibacterial ointment, +homeopathic, +supplement powder, +chewable vitamin, +muscle rub, +joint support, +joint
        relief, +sleep gummy, +sleep support, +sleepytime vitamin, +amoxicillin, +penicillin, +azithromycin, +metformin, +lisinopril, +atorvastatin, +levothyroxine, +prednisone, +albuterol, +gabapentin, +sertraline, +adderall,
        +xanax, +viagra, +cialis, +zoloft, +prozac, +ozempic, +wegovy, +statin, +codeine, +tramadol, +morphine, +diazepam, +valium, +doxycycline, +fluconazole, +clotrimazole, +miconazole, +terbinafine, +lotrimin, +lamisil,
        +tinactin, +athletes foot, +jock itch, +ketoconazole, +acyclovir, +valtrex, +diphenhydramine, +fexofenadine, +xyzal, +levocetirizine, +pseudoephedrine, +phenylephrine, +guaifenesin, +dextromethorphan, +bismuth, +calcium
        carbonate, +magnesium glycinate, +iron pill, +vitamin b, +b complex, +vitamin d, +vitamin e, +vitamin k, +vitamin a, +niacin, +riboflavin, +folate, +selenium, +chromium, +iodide, +krill oil, +flaxseed oil capsule, +evening
        primrose, +saw palmetto, +ginkgo, +ginseng pill, +valerian, +valerian root, +milk thistle, +turmeric supplement, +curcumin, +berberine, +resveratrol, +quercetin, +inositol, +l theanine, +theanine, +gaba, +5 htp, +dhea,
        +nac, +msm, +chondroitin, +psyllium, +psyllium husk, +fiber supplement, +fiber gummy, +benefiber, +citrucel, +colace, +ex lax, +senokot, +fleet enema, +enema, +lactaid pill, +lactase, +beano, +phazyme, +mylanta, +maalox,
        +gaviscon, +emetrol, +bonine, +dramamine patch, +gravol, +panadol, +nurofen, +calpol, +lemsip, +strepsils, +voltarol, +dolo, +crocin, +combiflam, +disprin, +vicks vaporub, +zyrtec d, +claritin d, +mucinex dm, +coricidin,
        +alka, +zicam, +cold eeze, +oscillococcinum, +sambucol, +natures bounty, +garden of life, +vitafusion, +smartypants, +flintstones vitamin, +nordic naturals, +solgar, +doterra, +culturelle, +align probiotic, +florastor,
        +estroven, +cranberry pill, +uristat, +cystex, +plan b pill, +clearblue, +first response, +blood sugar, +accu chek, +onetouch, +freestyle libre, +dexcom, +oximeter, +pulse oximeter, +blood pressure monitor, +nebulizer,
        +wheelchair, +wrist splint, +compression sleeve, +ace bandage, +kt tape, +kinesio tape, +moleskin, +corn pad, +bunion, +dr scholl, +ice pack gel, +hot water bottle, +hot pack, +thermacare, +epsom foot, +smelling salts,
        +condom test, +naloxone, +narcan
    """),
    Group("household", "other", """
        battery, light bulb, lightbulb, bulb, candle, candlestick, wick, match, matchbox, lighter, lighter fluid, firewood, fire starter, charcoal, propane, bbq grill, flashlight, extension cord, power strip, adapter, printer, ink
        cartridge, toner cartridge, printer ink, printer paper, duct tape, scotch tape, masking tape, packing tape, painters tape, electrical tape, tape, glue, super glue, superglue, screw, nail gun, picture nail, wall hook,
        command hook, command strip, zip tie, string light, twine, hammer, screwdriver, drill, wrench, plier, tape measure, sandpaper, paint, paintbrush, paint brush, paint roller, caulk, spackle, wd 40, motor oil, engine oil,
        antifreeze, coolant, windshield washer fluid, washer fluid, windshield, car wash, car wax, car freshener, car charger, tire, gasoline, gas can, air filter, furnace filter, hvac filter, humidifier, space heater, lamp,
        lampshade, picture frame, flower, bouquet, rose bouquet, houseplant, plant pot, flower pot, planter, vase, potting soil, potting mix, soil, mulch, compost, fertilizer, plant food, garden hose, gardening glove, grass seed,
        flower seed, vegetable seed, weed killer, insect repellent, bug spray, bug repellent, off spray, mosquito, mosquito repellent, ant trap, ant bait, roach trap, roach spray, raid, mouse trap, mousetrap, rat trap, fly trap,
        moth ball, mothball, citronella, rock salt, ice melt, snow shovel, shovel, rake, stamp, envelope, notebook, notepad, note pad, sticky note, post it, index card, binder, paper clip, staple, stapler, pen, pencil, pencil
        lead, eraser, marker, sharpie, highlighter, crayon, colored pencil, copy paper, construction paper, graph paper, poster board, scissors, calculator, planner, calendar, shipping box, cardboard box, bubble wrap, packing
        peanut, moving box, hanger, sewing kit, sewing thread, thread, needle, safety pin, watch battery, pillow, pillowcase, bed sheet, bedsheet, sheet set, blanket, duvet, comforter, mattress, mattress protector, curtain, rug,
        towel, laundry basket, storage bin, storage box, book light, incense, sage bundle, padlock, ice chest, duracell, energizer, eveready, elmers, kingsford, tomato plant, basil plant, herb plant, legal pad, picture hook, box
        fan, ceiling fan, desk fan, wine cooler bag, varnish, chicken wire, wallpaper, house key, wire hanger, +smoke detector, +carbon monoxide detector, +fuse, +surge protector, +light switch, +outlet cover, +door stop,
        +doormat, +shelf liner, +nail hammer, +wall anchor, +drill bit, +toolbox, +ladder, +hinge, +bolt, +gorilla glue, +velcro, +rubber band, +push pin, +thumbtack, +label maker, +laminator, +white out, +correction tape, +chalk,
        +dry erase marker, +whiteboard, +clipboard, +lawn bag, +lawn mower, +sprinkler, +pool chemical, +chlorine tablet, +birdhouse, +pesticide, +water softener salt, +softener salt, +vacuum filter, +hoover, +ironing board,
        +clothes hanger, +clothes rack, +drying rack, +hamper, +furnace, +floor mat, +lumber, +plywood, +cement, +mortar, +insulation, +drywall, +epoxy, +adhesive, +sealant, +cable tie, +bungee cord, +bungee, +tarp, +saw blade,
        +handsaw, +chainsaw, +chisel, +crowbar, +hex key, +allen key, +allen wrench, +socket set, +stud finder, +wood stain, +wood filler, +putty, +putty knife, +primer paint, +spray paint, +dropcloth, +stencil, +sharpener,
        +pencil sharpener, +stapler refill, +file folder, +hole punch, +notepaper, +note card, +printer cartridge, +inkjet, +inkjet cartridge, +toner ink, +laminating pouch, +packing paper, +shipping label, +address label, +photo
        frame, +poster frame, +headlamp, +led strip, +led bulb, +halogen, +fluorescent, +thermostat, +dimmer, +power bank, +adapter plug, +router, +door handle, +doorknob, +deadbolt, +zipper bag, +screw eye, +faucet, +faucet
        aerator, +plumbers tape, +teflon tape, +drain cover, +hose nozzle, +hammock, +patio umbrella, +firepit, +fire extinguisher, +fireplace, +fireplace log, +duraflame, +kindling, +propane tank, +zippo, +lighter flint, +wick
        trimmer, +candle wax, +wax melt, +yankee candle, +scentsy, +reed diffuser, +incense stick, +centerpiece, +orchid, +orchid pot, +tulip bulb, +sunflower bouquet, +succulent, +cactus, +bonsai, +topsoil, +peat moss, +perlite,
        +vermiculite, +miracle gro, +scotts turf, +roundup, +pruner, +pruning shear, +trowel, +watering can, +wheelbarrow, +lawn fertilizer, +lawn seed, +garden soil, +garden stake, +trellis, +pest control, +bug zapper, +bug trap,
        +termite, +wasp, +wasp spray, +hornet, +bed bug, +spider spray, +deet, +terro, +black flag, +hot shot, +futon, +drawer organizer, +drawer liner, +closet rod, +closet organizer, +shoe rack, +storage container, +storage
        tote, +wastebasket, +wall clock, +alarm clock, +vacuum storage bag, +bath towel hook, +blinds, +curtain rod, +tension rod, +window film, +weatherstripping, +furniture pad, +felt pad, +dehumidifier, +air purifier,
        +purifier, +brita pitcher filter, +fridge filter, +refrigerator filter, +windshield wiper, +wiper blade, +wiper fluid, +oil filter, +car battery, +jumper cable, +tire gauge, +tire inflator, +brake fluid, +3 in 1 oil,
        +krazy glue, +loctite, +jb weld, +scotch magic tape, +scotch tape refill, +rayovac, +ge bulb, +philips hue, +sylvania, +bic lighter, +bic pen, +pilot pen, +paper mate, +ticonderoga, +crayola, +expo marker, +moleskine,
        +sketchbook, +sketch pad, +watercolor, +acrylic paint, +paint thinner, +mineral spirit, +turpentine, +lacquer, +polyurethane, +rust oleum, +minwax
    """),
    Group("other", "other", """
        charger, charging, usb, usb cable, hdmi, lightning cable, phone case, screen protector, headphone, earbud, airpod, memory card, sd card, laptop, keyboard, mouse pad, card, birthday card, greeting card, gift card, thank you
        card, gift wrap, wrapping paper, gift bag, gift box, gift, ribbon, tissue paper, balloon, party favor, party hat, party decoration, streamer, confetti, birthday candle, christmas light, christmas tree, ornament,
        decoration, wreath, tinsel, stocking stuffer, easter basket, coloring book, magazine, newspaper, sock, underwear, shirt, tshirt, t shirt, pants, jeans, shoe, shoes, shoe polish, shoelace, insole, slipper, winter glove,
        mitten, winter hat, scarf, jacket, coat, sweater, bra, tights, legging, umbrella, sunglasses, reading glasses, yarn, backpack, tote bag, luggage tag, wallet, toy, toy car, lego, puzzle, board game, playing card, play doh,
        doll, stuffed animal, tennis ball, yoga mat, bike, bike pump, cigarette, cigar, tobacco, vape, rolling paper, lottery ticket, passport, tent, sleeping bag, beach towel, beach chair, dry cleaning, apple watch, baseball hat,
        paperback, key ring, keychain, +dress, +skirt, +shorts, +pajama, +swimsuit, +bathing suit, +flip flop, +sandal, +boot, +sneaker, +necklace, +earring, +bracelet, +jewelry, +video game, +gift receipt, +party plate, +pinata,
        +costume, +halloween costume, +fishing pole, +golf ball, +basketball, +football, +soccer ball, +phone, +tablet case, +ipad, +airtag, +money order, +cash, +ticket, +parcel, +package, +christmas present, +iphone, +ipod,
        +macbook, +hdmi cable, +phone charger, +charging block, +charging cable, +airpods case, +headset, +earphone, +bluetooth speaker, +webcam, +tripod, +camera film, +polaroid film, +vinyl record, +gamecube, +nintendo,
        +playstation, +xbox, +poker chip, +chess set, +checkers game, +jigsaw, +crochet, +crochet hook, +knitting, +knitting needle, +pipe cleaner, +googly eye, +pom pom, +popsicle stick, +origami, +sewing, +dress shirt, +hoodie,
        +sweatshirt, +cardigan, +necktie, +beanie, +pantyhose, +lingerie, +briefs, +handbag, +suitcase, +luggage, +lanyard, +hair accessory, +watch strap, +skateboard, +scooter, +kayak, +ski, +snowboard, +goggles, +swim
        goggle, +pool float, +pool noodle, +floatie, +football game, +frisbee, +dumbbell, +resistance band, +jump rope, +fishing line, +fishing lure, +camping gear, +textbook, +magazine subscription, +postcard, +easter egg,
        +easter egg dye, +halloween decoration, +party bag, +goodie bag, +tablecloth, +pinata filler, +sparkler, +firework, +menorah, +dreidel, +subway card, +metrocard, +bus pass, +bus ticket, +train ticket, +stamps collect,
        +marlboro, +camel cigarette, +newport, +juul, +zyn, +elf bar, +hookah, +shisha, +rolling tray, +cannabis, +weed gummy, +thc, +lighter case
    """),
    Group("baby", "kitchen", """
        infant formula, baby formula, formula, baby food, baby cereal, enfamil, similac, gerber, pediasure, +baby snack, +baby puree, +baby puff, +baby yogurt, +toddler formula, +toddler snack, +gerber puff, +enfagrow, +earths
        best
    """),
    Group("kitchen", "kitchen", """
        food, snack, lunch, dinner, breakfast, meal, leftover, produce, fruit, vegetable, veggie, grocery, organic, sauce, dressing, dip, spread, seasoning, spice, herb, marinade, rub, gravy, paste, puree, powder drink, drink,
        beverage, dessert, frozen dinner, microwave dinner, tv dinner, meal kit, sandwich, wrap, bar, bite, crisp, cracker, roll, loaf, slice, fillet, filet, patty, nugget, tender, wing, drumstick, breast, thigh, rib, ribs,
        cutlet, broth, stock, bouillon, bouillon cube, soup, stew, chowder, chili, chilli, curry, casserole, stir fry, batter, dough, crust, filling, topping, sprinkle, frosting, icing, glaze, syrup, extract, flavoring,
        food coloring, sweetener, pickle, relish, chutney, milk, milk alternative, oat milk, almond milk, soy milk, soymilk, rice milk, coconut milk, buttermilk, condensed milk, evaporated milk, half and half, half half, cream,
        creamer, whipped cream, cool whip, sour cream, creme fraiche, crema, custard, yogurt, yoghurt, kefir, lassi, skyr, butter, margarine, ghee, lard, shortening, crisco, egg, egg white, cheese, cheddar, mozzarella, parmesan,
        parmigiano, pecorino, feta, brie, camembert, gouda, gruyere, manchego, provolone, ricotta, mascarpone, burrata, halloumi, paneer, queso, queso fresco, monterey jack, pepper jack, colby, swiss, havarti, muenster,
        goat cheese, blue cheese, gorgonzola, string cheese, babybel, velveeta, apple, banana, orange, clementine, mandarin, tangerine, satsuma, grapefruit, pomelo, lemon, lime, grape, berry, strawberry, blueberry, raspberry,
        blackberry, cranberry, cherry, peach, nectarine, apricot, plum, pear, mango, mangoes, papaya, pineapple, kiwi, melon, watermelon, cantaloupe, honeydew, pomegranate, fig, date, prune, raisin, currant, guava, lychee,
        dragon fruit, passion fruit, passionfruit, persimmon, starfruit, jackfruit, durian, coconut, plantain, rhubarb, acai, avocado, avo, applesauce, tomato, potato, sweet potato, yam, cassava, yuca, taro, onion, shallot,
        scallion, leek, chive, garlic, ginger, turmeric, galangal, lemongrass, carrot, parsnip, turnip, rutabaga, beet, beetroot, radish, daikon, celery, celeriac, fennel, cucumber, zucchini, courgette, squash, pumpkin, eggplant,
        aubergine, okra, pepper, capsicum, jalapeno, habanero, serrano, poblano, chipotle, broccoli, broccolini, cauliflower, cabbage, bok choy, pak choi, brussels sprout, brussel sprout, sprout, kale, chard, collard, spinach,
        arugula, rocket, lettuce, romaine, iceberg, salad, salad kit, coleslaw, slaw, watercress, endive, radicchio, greens, mushroom, shiitake, portobello, truffle, corn, pea, snap pea, edamame, green bean, asparagus, artichoke,
        cilantro, coriander, parsley, basil, mint, thyme, rosemary, oregano, sage, dill, tarragon, bay leaf, bay leaves, curry leaf, curry leaves, seaweed, nori, kelp, kombu, bamboo shoot, water chestnut, olive, caper, sauerkraut,
        kimchi, butter lettuce, chicken, beef, steak, brisket, sirloin, ribeye, ground meat, meat, meatball, meatloaf, mince, pork, pork chop, bacon, ham, prosciutto, pancetta, salami, pepperoni, sausage, bratwurst, chorizo,
        hot dog, corn dog, frankfurter, deli, cold cut, lunch meat, lunchables, jerky, turkey, duck, lamb, veal, goat, venison, bison, bologna, pastrami, liver, oxtail, spam, burger, hamburger, fish, fish stick, salmon, lox, tuna,
        cod, tilapia, halibut, haddock, trout, bass, snapper, catfish, mahi mahi, sardine, anchovy, mackerel, herring, shrimp, prawn, crab, lobster, scallop, clam, razor clam, mussel, oyster, squid, calamari, octopus, caviar, roe,
        seafood, surimi, sushi, sashimi, tofu, tempeh, seitan, vegan, plant based, impossible burger, beyond burger, beyond meat, bread, breadcrumb, panko, crouton, toast, sourdough, baguette, ciabatta, focaccia, brioche, bun,
        bagel, english muffin, muffin, croissant, scone, biscuit, tortilla, taco, taco shell, burrito, enchilada, tamale, tostada, quesadilla, fajita, pita, naan, roti, chapati, paratha, lavash, dosa, idli, samosa, injera,
        crumpet, pretzel, pancake, waffle, french toast, crepe, donut, doughnut, danish pastry, pastry, cinnamon roll, cake, cupcake, cheesecake, sponge cake, pie, tart, brownie, cookie, macaron, wafer, ladyfinger, rice, risotto,
        arborio, basmati, jasmine rice, quinoa, couscous, bulgur, barley, farro, millet, buckwheat, polenta, grits, cornmeal, cornstarch, corn starch, corn flour, tapioca, semolina, flour, atta, besan, maida, masa, yeast, gluten,
        baking, baking soda, baking powder, baking mix, bicarbonate, cream of tartar, gelatin, agar, xanthan gum, pasta, spaghetti, angel hair, angel hair pasta, macaroni, penne, rigatoni, fusilli, linguine, fettuccine, lasagna,
        lasagne, ravioli, tortellini, gnocchi, orzo, noodle, ramen, udon, soba, pho, vermicelli, rice noodle, rice cake, rice paper, pad thai, lo mein, chow mein, mac and cheese, mac n cheese, mac cheese, mac, oat, oatmeal,
        porridge, muesli, granola, cereal, bran, wheat, wheat germ, rye, flax, flaxseed, chia, chia seed, hemp heart, sesame, sesame seed, sunflower seed, pumpkin seed, poppy seed, pepita, bean, black bean, kidney bean,
        refried bean, lentil, chickpea, garbanzo, dal, daal, dahl, chana, rajma, urad, toor, moong, falafel, hummus, salt, sugar, stevia, splenda, honey, agave, maple syrup, molasses, corn syrup, jaggery, cinnamon, nutmeg, clove,
        cardamom, cumin, paprika, cayenne, saffron, sumac, zaatar, za atar, masala, garam masala, five spice, allspice, vanilla, everything bagel, chili powder, chili flake, red pepper flake, msg, oil, olive oil, vegetable oil,
        canola, cooking spray, pam spray, vinegar, balsamic, soy sauce, tamari, coconut amino, fish sauce, oyster sauce, hoisin, teriyaki, sriracha, tabasco, hot sauce, chili crisp, chilli crisp, chili oil, chili sauce, sambal,
        gochujang, gochugaru, doenjang, miso, mirin, sake, dashi, wasabi, worcestershire, ketchup, catsup, mustard, mayonnaise, mayo, aioli, ranch, vinaigrette, bbq sauce, barbecue sauce, tahini, pesto, marinara, alfredo, salsa,
        salsa verde, pico de gallo, guacamole, guac, tzatziki, harissa, chimichurri, peanut butter, almond butter, nut butter, pb, pbj, nutella, jam, jelly, marmalade, preserve, marmite, vegemite, tamarind, furikake, nut, peanut,
        almond, cashew, walnut, pecan, pistachio, hazelnut, macadamia, pine nut, brazil nut, trail mix, chip, tortilla chip, potato chip, crisps, popcorn, rice cracker, pork rind, cheese puff, puff pastry, phyllo, filo,
        granola bar, protein bar, protein, protein powder, protein shake, whey, collagen, creatine, energy bar, fruit snack, gummy bear, gummy, candy, candy cane, cotton candy, candy floss, chocolate, cocoa, cacao, hot chocolate,
        marshmallow, caramel, toffee, fudge, licorice, lollipop, gum, chewing gum, breath mint, ice cream, ice cream cone, gelato, sorbet, sherbet, frozen yogurt, froyo, popsicle, ice pop, ice lolly, mochi, boba, pudding, jello,
        jell o, trifle, tiramisu, halva, baklava, gulab jamun, matzo, challah, hash brown, tater tot, french fry, fries, frozen fry, onion ring, dumpling, gyoza, potsticker, wonton, spring roll, egg roll, bao, pierogi, pizza,
        hot pocket, tofurky, water, ice, ice cube, sparkling, seltzer, club soda, tonic water, soda, pop, soda pop, cola, coke, sprite, pepsi, ginger ale, root beer, lemonade, limeade, juice, cider, smoothie, shake, coffee,
        espresso, cold brew, coffee pod, coffee filter, k cup, kcup, nespresso, latte, cappuccino, decaf, tea, tea bag, chai, matcha, yerba mate, kombucha, coconut water, vitamin water, vitamin d milk, electrolyte, sports drink,
        energy drink, body armor, bodyarmor, wine, champagne, prosecco, beer, lager, ale, stout, ipa, hard seltzer, vodka, gin, rum, whiskey, whisky, bourbon, scotch, tequila, mezcal, brandy, cognac, liqueur, vermouth, aperol,
        bitters, cocktail, cocktail mixer, margarita, margarita mix, sangria, liquor, alcohol, foil, aluminum foil, aluminium foil, tin foil, plastic wrap, saran wrap, cling film, cling wrap, clingfilm, wax paper, parchment,
        parchment paper, baking paper, ziploc, ziplock, zip lock, freezer bag, sandwich bag, storage bag, food storage, food container, tupperware, lunch box, lunch bag, paper bag, paper plate, paper bowl, paper cup, plastic cup,
        solo cup, plastic fork, plastic spoon, cutlery, silverware, napkin, straw, toothpick, skewer, cupcake liner, muffin liner, water filter, brita, brita filter, water bottle, thermos, pan, pot, frying pan, skillet, wok,
        saucepan, stockpot, baking sheet, baking tray, baking dish, muffin tin, cake pan, cookie sheet, cooling rack, cutting board, chopping board, knife, knives, fork, spoon, spatula, ladle, whisk, tong, peeler, grater,
        colander, strainer, can opener, bottle opener, corkscrew, measuring cup, measuring spoon, mixing bowl, bowl, plate, mug, cup, glass, wine glass, dish rack, dish towel, dishcloth, dish cloth, tea towel, oven mitt,
        pot holder, apron, blender, toaster, kettle, microwave, air fryer, air fryer liner, rice cooker, slow cooker, instant pot, coffee maker, food processor, meat thermometer, pastry brush, basting brush, vegetable brush,
        grill brush, salad spinner, rolling pin, cookie cutter, chopstick, shaker, cocktail shaker, cooking thermometer, candy thermometer, dish drying rack, kitchen glove, kitchen scale, kitchen, kitchen scissors, kitchen shears,
        dove chocolate, dove dark chocolate, dove milk chocolate, dove ice cream, dove promise, crest of wheat, perfect bar, clif bar, clif, kind bar, larabar, rxbar, quest bar, nature valley, nutri grain, pop tart, poptart,
        cheerio, frosted flake, froot loop, rice krispie, corn flake, lucky charm, cocoa puff, raisin bran, special k, chex, kelloggs, quaker, oreo, chips ahoy, biscoff, lotus biscoff, nutter butter, fig newton, milano, digestive,
        digestive biscuit, hobnob, jaffa cake, pocky, goldfish, goldfish cracker, cheez it, ritz, triscuit, wheat thin, saltine, graham cracker, animal cracker, dorito, cheeto, frito, lays, ruffles, pringle, tostitos, takis,
        sunchip, funyun, pirates booty, skinnypop, smartfood, snickers, twix, kitkat, kit kat, reeses, hershey, m m, skittle, starburst, sour patch, sour patch kid, haribo, twizzler, jolly rancher, tic tac, altoid, trident gum,
        orbit gum, extra gum, ferrero rocher, lindt, ghirardelli, toblerone, cadbury, milka, godiva, laoganma, lao gan ma, laogangma, kewpie, heinz, hellmanns, best foods, frenchs mustard, raos, prego, ragu, barilla, buitoni,
        kraft, annies, campbells, progresso, swanson, maruchan, nissin, shin ramyun, buldak, samyang, indomie, maggi, cup noodle, kikkoman, huy fong, tajin, goya, old bay, lawrys, mccormick, hidden valley, a1 sauce,
        franks red hot, cholula, tapatio, valentina, chobani, fage, oikos, yoplait, siggis, danone, activia, philadelphia, land o lakes, kerrygold, oatly, silk milk, califia, almond breeze, fairlife, horizon milk, lactaid, eggo,
        digiorno, totinos, stouffers, lean cuisine, amys, trader joe, ben and jerry, ben jerry, haagen dazs, talenti, magnum ice cream, klondike, tyson, perdue, oscar mayer, hillshire, jimmy dean, boars head, johnsonville,
        morningstar, gardein, birds eye, green giant, dole, del monte, chiquita, driscolls, ocean spray, tropicana, simply orange, minute maid, welchs, motts, capri sun, kool aid, gatorade, powerade, liquid iv, liquid i v,
        red bull, monster energy, celsius, prime hydration, la croix, lacroix, perrier, pellegrino, san pellegrino, topo chico, bubly, polar seltzer, spindrift, liquid death, fiji water, evian, dasani, aquafina, smartwater,
        poland spring, dr pepper, mountain dew, mtn dew, fanta, 7 up, 7up, canada dry, schweppes, olipop, poppi, snapple, arizona tea, lipton, twinings, starbucks, folgers, dunkin, nescafe, lavazza, illy, maxwell house, peets,
        budweiser, bud light, coors, corona, heineken, modelo, stella artois, guinness, white claw, truly seltzer, ensure, soylent, huel, kumquat, rooibos, hake, plaice, turbot, carp, pike, perch, eel, monkfish, swordfish,
        sole fillet, gherkin, flatbread, breadstick, chestnut, anise, star anise, fenugreek, spelt, amaranth, raclette, nougat, mousse, terrine, foie gras, pate, quiche, quiches, legume, wakame, tabbouleh, dolma, offal, heart,
        confit, goji, gooseberry, elderberry, elderflower, mulberry, comte, quark, curd, emmental, edam, jarlsberg, asiago, romano, schnitzel, kielbasa, andouille, mortadella, omelette, rabbit, sponge finger, sponge pudding,
        veggie dog, chili dog, turkey dog, cheese dog, body armour, black eyed pea, eye round, eye of round, eye round steak, honeycomb, lavender honey, brocoli, brocolli, grain, flake, cheese curl, vegetarian, ice bucket,
        kitchen twine, grenadine, simple syrup, tonic, spritz, erythritol, monk fruit, allulose, cookie dough, tapenade, antipasto, charcuterie, kebab, kabob, gyro, shawarma, poke, arepa, empanada, pozole, menudo, carnitas,
        al pastor, barbacoa, tortilla strip, tteokbokki, kimbap, gimbap, bulgogi, katsu, tempura, tonkatsu, congee, char siu, laksa, rendang, satay, biryani, tikka masala, korma, vindaloo, saag, palak, pappadam, papadum, poha,
        upma, sooji, rava, methi, ajwain, hing, jeera, haldi, amchur, bhindi, karela, lauki, methi leaf, curry powder, bouquet garni, italian seasoning, adobo, sazon, crabmeat, lychees, soursop, kiwifruit, blackcurrant,
        redcurrant, lingonberry, bilberry, muskmelon, peppercorn, caraway, spearmint, sorrel, seed, laurel, sole, seabream, pollock, whiting, cuttlefish, crayfish, shellfish, shark, mutton, boar, tripe, lardon, merguez, rillette,
        tagliatelle, gingerbread, rusk, madeleine, marzipan, panna cotta, limoncello, ouzo, armagnac, fritter, meat pie, dairy, cheese ball, frozen, canned, kohlrabi, jicama, tomatillo, nopales, microgreen, bean sprout,
        water cracker, crispbread, melba toast, oatcake, shortbread, macaroon, eclair, profiterole, cannoli, panettone, stollen, strudel, turnover, danish,
        +seedless, +boneless, +skinless, +unsweetened, +sweetened, +gluten free, +sugar free, +fat free, +low fat, +low sodium, +dairy free, +keto, +kosher, +halal, +homemade, +rotisserie, +roasted, +grilled, +smoked, +fried,
        +baked, +steamed, +pickled, +salted, +crispy, +crunchy, +sliced, +diced, +minced, +chopped, +shredded, +grated, +marinated, +breaded, +stuffed, +candied, +dried, +freeze dried, +uncooked, +precooked, +microwaveable, +ready
        to eat, +takeout, +doordash, +uber eats, +refreshment, +appetizer, +entree, +side dish, +potluck, +picnic, +barbecue, +bbq, +cookout, +brunch, +supper, +dinner roll, +food coloring gel, +edible, +culinary, +gourmet,
        +tasty, +flavored, +flavour, +sweet, +savory, +salty, +sour, +spicy, +raw honey, +raw, +whole, +lite, +deli meat, +butcher, +bakery, +bistro, +seafood boil, +boil, +crawfish, +crawdad, +conch, +abalone, +sea bass,
        +branzino, +grouper, +sturgeon, +flounder, +arctic char, +mahi, +wahoo, +amberjack, +hamachi, +unagi, +uni, +ikura, +tobiko, +masago, +crab stick, +imitation crab, +gefilte fish, +whitefish, +bonito, +bonito flake,
        +escargot, +frog leg, +quail, +pheasant, +partridge, +cornish hen, +giblet, +gizzard, +tongue, +neck bone, +tenderloin, +rump roast, +chuck roast, +chuck, +flank, +flank steak, +skirt steak, +short rib, +spareribs, +baby
        back rib, +pot roast, +roast, +corned beef, +pulled pork, +carne, +carne asada, +carne picada, +pollo, +pescado, +camaron, +puerco, +res molida, +jamon, +tocino, +chicharron, +longaniza, +linguica, +soppressata, +capicola,
        +bresaola, +guanciale, +nduja, +jamon serrano, +haggis, +black pudding, +boudin, +bangers, +weenie, +wiener, +brat, +slider, +gammon, +nopal, +mole, +pasilla, +ancho, +guajillo, +arbol, +cotija, +oaxaca cheese, +crema
        mexicana, +masa harina, +hominy, +chorizo verde, +queso blanco, +dulce de leche, +cajeta, +horchata, +jamaica, +agua fresca, +jarritos, +topo, +mazapan, +pan dulce, +concha, +bolillo, +telera, +leche, +huevo, +harina,
        +arroz, +frijol, +frijoles, +azucar, +sal, +manzana, +platano, +naranja, +cebolla, +ajo, +tomate, +papa, +zanahoria, +lechuga, +aguacate, +fresa, +pina, +uva, +queso oaxaca, +mantequilla, +aceite, +cafe, +jugo, +cerveza,
        +yautia, +malanga, +name root, +yuca frita, +sofrito, +achiote, +annatto, +plantain chip, +tostone, +pupusa, +curtido, +chicha, +maduros, +chimichanga, +chalupa, +churro, +chilaquiles, +flauta, +taquito, +sope, +torta,
        +elote, +esquite, +tajin mango, +chamoy, +masoor, +moong dal, +chana dal, +urad dal, +sambar, +rasam, +sambar powder, +rasam powder, +pani puri, +bhel, +sev, +namkeen, +bhujia, +haldiram, +maggi noodles, +parle g, +parle,
        +kurkure, +lays masala, +amul, +britannia, +mtr, +patak, +shan masala, +everest masala, +deep frozen, +sharwoods, +aloo, +gobi, +mutter, +matar, +palak paneer, +dhania, +kothmir, +pudina, +adrak, +lehsun, +pyaz, +mirchi,
        +hari mirch, +elaichi, +laung, +dalchini, +kesar, +badam, +kaju, +kishmish, +pista, +akhrot, +til, +gur, +mishri, +chaat, +chaat masala, +chutney powder, +idli batter, +dosa batter, +idli rava, +appalam, +papad, +khakhra,
        +thepla, +dhokla, +kachori, +pakora, +bhajji, +barfi, +ladoo, +laddu, +jalebi, +rasgulla, +rasmalai, +kheer, +halwa, +soan papdi, +kulfi, +chapathi, +roti flour, +bajra, +jowar, +ragi, +sabudana, +makhana, +murmura, +curd
        rice, +lychee drink, +frooti, +thums up, +limca, +rooh afza, +chai masala, +wagh bakri, +taj mahal tea, +red label tea, +tapal, +soju, +makgeolli, +baijiu, +huangjiu, +shaoxing, +shaoxing wine, +sake cooking, +umeboshi,
        +natto, +konbu, +konnyaku, +shirataki, +shirataki noodle, +glass noodle, +vermicelli noodle, +dangmyeon, +japchae, +jajangmyeon, +naengmyeon, +banchan, +ssamjang, +perilla, +perilla leaf, +shiso, +daikon radish, +burdock,
        +lotus root, +water spinach, +morning glory vegetable, +gai lan, +choy sum, +yu choy, +napa, +napa cabbage, +bok, +bitter melon, +winter melon, +luffa, +chayote, +enoki, +king oyster mushroom, +wood ear, +black fungus,
        +tofu puff, +fried tofu, +yuba, +bean curd, +bean paste, +red bean, +red bean paste, +black sesame, +mung bean, +glutinous rice, +sticky rice, +sushi rice, +rice vinegar, +black vinegar, +chinkiang, +dark soy, +light soy,
        +xo sauce, +black bean sauce, +doubanjiang, +sichuan peppercorn, +szechuan, +mala, +hot pot, +haidilao, +ponzu, +yuzu, +togarashi, +karaage, +okonomiyaki, +takoyaki, +onigiri, +bento, +edamame bean, +senbei, +rice ball,
        +pandan, +kecap manis, +kaya, +kaya jam, +belacan, +shrimp paste, +nam pla, +thai basil, +galanga, +kaffir lime, +makrut, +coconut cream, +tom yum, +massaman, +green curry, +red curry, +banh mi, +bun bo, +spring roll
        wrapper, +wonton wrapper, +dumpling wrapper, +siopao, +siomai, +pancit, +lumpia, +longganisa, +adobo sauce, +calamansi, +ube, +bagoong, +patis, +datu puti, +mang tomas, +jollibee, +milo, +ovaltine, +horlicks, +vitasoy,
        +yakult, +calpis, +pocari sweat, +ramune, +white rabbit, +hi chew, +hello panda, +pepero, +choco pie, +shrimp chip, +prawn cracker, +turtle chip, +honey butter chip, +spam musubi, +poi, +taro chip, +lentil soup, +labneh,
        +laban, +labaneh, +ayran, +kashk, +shanklish, +akkawi, +kefta, +kofta, +kibbeh, +fattoush, +baba ganoush, +muhammara, +dukkah, +baharat, +ras el hanout, +freekeh, +maftoul, +molokhia, +mulukhiyah, +ful, +ful medames,
        +foul, +zereshk, +barberry, +dried lime, +orange blossom water, +orange blossom, +date syrup, +pomegranate molasses, +maamoul, +kunafa, +knafeh, +kataifi, +turkish delight, +lokum, +simit, +lahmacun, +pide, +borek, +burek,
        +sujuk, +sucuk, +pastirma, +ajvar, +cevapi, +kajmak, +spanakopita, +moussaka, +souvlaki, +pastitsio, +avgolemono, +kasseri, +kefalotyri, +taramasalata, +halvah, +injera flour, +teff, +berbere, +fufu, +garri, +gari, +egusi,
        +jollof, +suya, +palm oil, +plantain flour, +yam flour, +ogbono, +maggi cube, +kenkey, +waakye, +banku, +ackee, +saltfish, +callaloo, +jerk seasoning, +jerk sauce, +scotch bonnet, +sorrel drink, +bammy, +biltong,
        +boerewors, +chakalaka, +mealie, +rooibos tea, +borscht, +blini, +pelmeni, +vareniki, +kasha, +kvass, +tvorog, +syrniki, +smetana, +bryndza, +kolache, +kolbasa, +klobasa, +golabki, +bigos, +zurek, +paczki, +babka,
        +rugelach, +hamantaschen, +latke, +kugel, +matzah, +matzo ball, +manischewitz, +bialy, +blintz, +whitefish salad, +kreplach, +cholent, +schmaltz, +spaetzle, +knodel, +sauerbraten, +leberwurst, +liverwurst, +braunschweiger,
        +currywurst, +landjager, +pumpernickel, +rye bread, +lebkuchen, +spekulatius, +speculoos, +stroopwafel, +hagelslag, +lefse, +lutefisk, +gravlax, +lingon, +knackebrod, +wasa, +limburger, +tilsit, +butterkase, +fondue,
        +rosti, +birchermuesli, +clafoutis, +financier, +canele, +croque monsieur, +brioche bun, +pain au chocolat, +galette, +gougere, +cassoulet, +ratatouille, +bouillabaisse, +bechamel, +hollandaise, +bearnaise, +demi glace,
        +remoulade, +veloute, +roux, +mirepoix, +cornichon, +dijon, +herbes de provence, +chevre, +roquefort, +epoisses, +morbier, +reblochon, +boursin, +laughing cow, +camembert cheese, +stilton, +wensleydale, +double gloucester,
        +red leicester, +leicester, +clotted cream, +custard cream, +bourbon biscuit, +rich tea, +penguin bar, +bovril, +twiglet, +hp sauce, +branston, +brown sauce, +piccalilli, +mushy pea, +pasty, +sausage roll, +scotch egg,
        +bubble and squeak, +treacle, +golden syrup, +lemon curd, +pg tips, +yorkshire tea, +tetley, +ribena, +lucozade, +irn bru, +vimto, +walkers crisp, +quavers, +wotsits, +monster munch, +hula hoop, +maltesers, +aero,
        +smarties, +galaxy chocolate, +dairy milk, +flake bar, +curly wurly, +percy pig, +tim tam, +violet crumble, +lamington, +prosciuttini, +stracciatella, +straciatella, +bocconcini, +taleggio, +fontina, +grana padano,
        +pecorino romano, +caciocavallo, +scamorza, +orecchiette, +cavatappi, +farfalle, +pappardelle, +tagliolini, +bucatini, +ditalini, +conchiglie, +cannelloni, +manicotti, +ziti, +paccheri, +campanelle, +gemelli, +radiatori,
        +capellini, +cavatelli, +agnolotti, +arancini, +bruschetta, +caprese, +carbonara, +bolognese, +puttanesca, +arrabiata, +arrabbiata, +amatriciana, +vodka sauce, +gremolata, +pomodoro, +passata, +san marzano, +calabrian
        chili, +giardiniera, +pepperoncini, +peperoncino, +lupini, +cannellini, +borlotti, +cranberry bean, +fava, +fava bean, +broad bean, +butter bean, +lima bean, +pinto, +pinto bean, +navy bean, +great northern bean, +cowpea,
        +split pea, +lentille, +polenta tube, +gelatine, +zabaglione, +affogato, +biscotti, +amaretti, +pizzelle, +sfogliatelle, +zeppole, +crostata, +focaccia bread, +stromboli, +calzone, +piadina, +mimosa, +bellini, +spritzer,
        +aperitif, +campari, +chianti, +merlot, +cabernet, +pinot, +pinot grigio, +pinot noir, +chardonnay, +sauvignon, +sauvignon blanc, +riesling, +malbec, +syrah, +shiraz, +zinfandel, +tempranillo, +rioja, +moscato, +cava,
        +port wine, +marsala, +vinho verde, +soave, +barolo, +lambrusco, +bordeaux, +burgundy wine, +pilsner, +hefeweizen, +porter, +sour ale, +saison, +kolsch, +gose, +hazy ipa, +white ale, +cider beer, +high noon, +twisted tea,
        +smirnoff ice, +mikes hard, +cutwater, +titos, +grey goose, +absolut, +smirnoff, +ketel one, +bombay sapphire, +tanqueray, +hendricks, +bacardi, +captain morgan, +malibu, +jack daniels, +jim beam, +makers mark, +bulleit,
        +jameson, +johnnie walker, +glenlivet, +macallan, +hennessy, +remy martin, +courvoisier, +patron, +casamigos, +don julio, +jose cuervo, +espolon, +baileys, +kahlua, +cointreau, +triple sec, +grand marnier, +amaretto,
        +frangelico, +sambuca, +jagermeister, +fireball, +schnapps, +absinthe, +chartreuse, +pimms, +angostura, +sour mix, +bloody mary, +bloody mary mix, +clamato, +michelada, +piña colada mix, +daiquiri, +mojito, +margarita
        salt, +maraschino, +maraschino cherry, +eggnog, +hard cider, +angry orchard, +sam adams, +blue moon, +stella, +pabst, +miller lite, +busch, +natty light, +natural light, +michelob, +yuengling, +sierra nevada, +lagunitas,
        +dos equis, +tecate, +pacifico, +peroni, +asahi, +sapporo, +kirin, +tsingtao, +singha, +chang beer, +tiger beer, +kingfisher, +carlsberg, +amstel, +hoegaarden, +leffe, +chimay, +duvel, +oolong, +sencha, +hojicha,
        +genmaicha, +earl grey, +english breakfast, +darjeeling, +assam, +chamomile, +hibiscus tea, +peppermint tea, +peppermint, +green tea, +black tea, +white tea, +herbal tea, +bubble tea, +tapioca pearl, +thai tea, +sweet tea,
        +arnold palmer, +americano, +mocha, +macchiato, +frappuccino, +frappe, +cortado, +cold foam, +coffee bean, +instant coffee, +keurig, +aeropress, +french press, +chemex, +moka pot, +coffee syrup, +torani, +monin, +coffee
        mate, +nutpods, +chobani creamer, +silk creamer, +oatly barista, +ripple milk, +malk, +macadamia milk, +cashew milk, +hazelnut milk, +pea milk, +hemp milk, +a2 milk, +skim milk, +whole milk, +2 percent, +2 percent milk,
        +lactose free, +lactose free milk, +chocolate syrup, +hersheys syrup, +nesquik, +ovaltine malt, +swiss miss, +hot cocoa, +crystal light, +mio, +true lemon, +liquid water enhancer, +propel, +bodyarmor lyte, +celsius energy,
        +alani nu, +alani, +ghost energy, +bang energy, +reign, +rockstar energy, +c4 energy, +yerba, +guayaki, +guayaki yerba, +health ade, +gts, +brew dr, +zevia, +culture pop, +waterloo, +aha, +hint water, +core water,
        +essentia, +fiji, +voss, +deer park, +crystal geyser, +arrowhead water, +mineral water, +gerolsteiner, +distilled water, +drinking water, +gallon of water, +water jug, +sunny d, +hi c, +hawaiian punch, +v8, +naked juice,
        +bolthouse, +odwalla, +suja, +pom, +pom wonderful, +martinellis, +sparkling cider, +juicy juice, +honest kids, +apple and eve, +simply lemonade, +calypso, +fuze, +gold peak, +pure leaf, +brisk, +nestea, +barqs, +a and w,
        +mug root beer, +sunkist, +crush soda, +squirt, +fresca, +sierra mist, +starry, +mello yello, +surge soda, +big red, +cheerwine, +moxie, +jones soda, +izze, +ibc, +cream soda, +frosties, +shreddies, +weetabix, +coco pop,
        +crunchy nut, +all bran, +grape nut, +cracklin oat bran, +honey bunch of oats, +honey smack, +cinnamon toast crunch, +cap n crunch, +captain crunch, +cocoa pebble, +fruity pebble, +reeses puff, +trix, +kix, +life cereal,
        +golden graham, +golden crisp, +apple jack, +wheaties, +total cereal, +cookie crisp, +magic spoon, +kashi, +cascadian farm, +bobs red mill, +king arthur, +gold medal flour, +pillsbury, +betty crocker, +duncan hines,
        +krusteaz, +bisquick, +aunt jemima, +pearl milling, +mrs butterworth, +log cabin, +karo, +domino sugar, +c and h, +swerve, +truvia, +equal sweetener, +sweet n low, +sugar in the raw, +morton, +diamond crystal, +kosher
        salt, +sea salt, +himalayan salt, +maldon, +celtic salt, +fleur de sel, +peppercorn grinder, +trader joe seasoning, +slap ya mama, +tony chachere, +zatarain, +badia, +simply organic, +penzeys, +kinders, +stubbs, +sweet
        baby ray, +kc masterpiece, +bulls eye bbq, +a1, +lea and perrins, +primal kitchen, +sir kensington, +dukes mayo, +miracle whip, +grey poupon, +gulden, +vlasic, +claussen, +mt olive, +grillos, +bubbies, +mezzetta,
        +bertolli, +classico, +carbone, +newmans own, +de cecco, +garofalo, +banza, +ronzoni, +mueller, +san giorgio, +rice a roni, +pasta roni, +hamburger helper, +velveeta shell, +easy mac, +chef boyardee, +spaghettios, +hormel,
        +dinty moore, +starkist, +bumble bee tuna, +chicken of the sea, +wild planet, +king oscar, +bush bean, +bushs, +rotel, +hunts, +muir glen, +contadina, +cento, +mutti, +old el paso, +ortega, +rosarita, +pace salsa, +herdez,
        +la victoria, +mission tortilla, +guerrero, +siete, +late july, +food should taste good, +xochitl, +on the border, +boulder canyon, +kettle chip, +cape cod chip, +utz, +herrs, +wise chip, +zapps, +popchips, +bugles,
        +combos, +chex mix, +snyders, +rold gold, +stacys, +veggie straw, +sensible portion, +seasnax, +gimme seaweed, +that s it bar, +thats it bar, +luna bar, +think thin, +built bar, +barebells, +kirkland bar, +pure protein,
        +premier protein, +fairlife shake, +core power, +muscle milk, +orgain, +vega protein, +optimum nutrition, +gold standard whey, +isopure, +dymatize, +go macro, +aloha bar, +cliff bar, +builders bar, +bear claw, +bear naked,
        +purely elizabeth, +nature path, +quaker chewy, +fiber one, +special k bar, +fig bar, +natures bakery, +annies bunny, +bunny graham, +teddy graham, +nilla wafer, +nilla, +vienna finger, +keebler, +fudge stripe, +famous
        amos, +tates, +tate cookie, +pepperidge farm, +entenmann, +little debbie, +hostess, +twinkie, +ding dong, +ho ho, +tastykake, +moon pie, +swiss roll, +zebra cake, +honey bun, +thomas english muffin, +sara lee, +wonder
        bread, +daves killer bread, +natures own, +arnold bread, +ezekiel, +ezekiel bread, +kings hawaiian, +martins potato, +martins potato roll, +la brea, +rudis, +canyon bakehouse, +schar, +udis, +simple mill, +marys gone,
        +wasa cracker, +carr cracker, +town house cracker, +club cracker, +oyster cracker, +better cheddar, +m and m, +butterfinger, +baby ruth, +milky way, +3 musketeers, +three musketeers, +almond joy, +mounds, +payday, +heath
        bar, +100 grand, +whatchamacallit, +york peppermint, +junior mint, +milk dud, +whopper, +rolo, +werthers, +werther original, +lifesaver, +lemonhead, +nerds, +nerd rope, +sweetart, +smarties candy, +airhead, +laffy taffy,
        +now and later, +hi chew candy, +mentos, +ice breaker, +dentyne, +orbit, +eclipse gum, +5 gum, +hubba bubba, +big league chew, +swedish fish, +dots, +mike and ike, +hot tamale candy, +red hots, +good and plenty, +jelly
        belly, +jelly bean, +candy corn, +peeps, +ring pop, +push pop, +blow pop, +dum dum, +tootsie, +tootsie roll, +tootsie pop, +kinder bueno, +bueno, +nutella b ready, +raffaello, +guylian, +ritter sport, +tonys chocolonely,
        +hu chocolate, +green and black, +scharffen berger, +chocolove, +unreal candy, +justins, +smuckers, +jif, +skippy, +bonne maman, +welch grape, +teddie, +smartfood popcorn, +boom chicka pop, +orville redenbacher, +act ii
        popcorn, +pop secret, +blue diamond, +wonderful pistachio, +kirkland nut, +sunmaid, +craisin, +made good, +gogo squeez, +applesauce pouch, +mott fruit snack, +scooby snack, +fruit roll up, +fruit by the foot, +gushers,
        +yoplait gogurt, +go gurt, +danimals, +stonyfield, +noosa, +maple hill, +nancys yogurt, +wallaby, +two good, +ratio yogurt, +icelandic provisions, +so delicious, +forager, +kite hill, +cocojune, +daisy sour cream, +daisy
        cottage cheese, +good culture, +breakstone, +knudsen, +sargento, +tillamook, +cabot, +cracker barrel cheese, +belgioioso, +president brie, +alouette, +borden, +kraft single, +american cheese, +cheese stick, +cheese slice,
        +cheese dip, +spray cheese, +cheez whiz, +i cant believe its not butter, +earth balance, +miyokos, +violife, +daiya, +follow your heart, +country crock, +smart balance, +challenge butter, +plugra, +vital farm, +eggland
        best, +eggland, +pete and gerry, +just egg, +bob evans, +hidden villa, +applegate, +niman ranch, +wright bacon, +smithfield, +farmer john, +farmland, +ball park frank, +ballpark, +nathans, +nathan famous, +hebrew national,
        +vienna beef, +aidells, +bilinski, +foster farm, +bell and evans, +bell evans, +sanderson farm, +butterball, +jennie o, +honeysuckle white, +land o frost, +buddig, +bar s, +slim jim, +jack link, +chomps, +epic bar, +krave,
        +old trapper, +impossible, +beyond, +boca burger, +lightlife, +field roast, +quorn, +dr praeger, +gortons, +van de kamp, +mrs pauls, +seapak, +trident seafood, +bagel bite, +totino pizza roll, +pizza roll, +red baron,
        +tombstone, +freschetta, +california pizza kitchen, +screamin sicilian, +newmans pizza, +celeste, +tonys pizza, +marie callender, +banquet, +hungry man, +healthy choice, +smart one, +evol, +sweet earth, +saffron road,
        +kashi bowl, +devour, +stouffer mac, +ore ida, +alexia, +mccain, +cascadian farm fry, +steamfresh, +green giant riced, +riced cauliflower, +cauliflower rice, +cauliflower pizza, +zoodle, +zucchini noodle, +veggie burger,
        +chicken tender, +chicken nugget, +dino nugget, +popcorn chicken, +chicken strip, +chicken patty, +white castle, +corn on the cob, +eggo waffle, +vans waffle, +uncrustable, +toaster strudel, +toaster pastry, +jimmy dean
        sandwich, +breakfast sandwich, +breakfast burrito, +breyers, +edys, +dreyers, +turkey hill, +blue bell, +tillamook ice cream, +halo top, +enlightened, +nicks ice cream, +van leeuwen, +jenis, +yasso, +outshine, +fudgsicle,
        +drumstick cone, +dove bar, +choco taco, +dippin dot, +good humor, +creamsicle, +cool whip lite, +reddi wip, +sugar cone, +waffle cone, +gala apple, +fuji, +fuji apple, +honeycrisp, +granny smith, +pink lady, +cosmic
        crisp, +envy apple, +mcintosh, +bartlett, +bosc, +anjou, +asian pear, +navel orange, +cara cara, +blood orange, +cutie, +halo mandarin, +sumo, +sumo citrus, +key lime, +meyer lemon, +cotton candy grape, +concord grape,
        +rainier cherry, +bing cherry, +plumcot, +pluot, +aprium, +sapote, +sapodilla, +mangosteen, +rambutan, +longan, +loquat, +pitaya, +tamarillo, +quince, +feijoa, +cactus pear, +prickly pear, +medjool, +medjool date, +roma,
        +roma tomato, +heirloom, +heirloom tomato, +beefsteak tomato, +grape tomato, +campari tomato, +sun dried tomato, +russet, +yukon gold, +yukon, +red potato, +fingerling, +new potato, +japanese sweet potato, +purple potato,
        +sunchoke, +jerusalem artichoke, +celery root, +salsify, +romanesco, +rapini, +broccoli rabe, +broccoli slaw, +savoy, +spring mix, +mesclun, +mache, +frisee, +little gem, +bibb, +boston lettuce, +red leaf, +green leaf,
        +dandelion greens, +mustard greens, +turnip greens, +collard greens, +beet greens, +swiss chard, +lacinato, +purslane, +amaranth leaf, +sorrel leaf, +chervil, +marjoram, +savory herb, +lovage, +epazote, +culantro, +lemon
        balm, +lemon verbena, +fenugreek leaf, +spring onion, +green onion, +red onion, +white onion, +yellow onion, +vidalia, +pearl onion, +cipollini, +ramp, +garlic scape, +black garlic, +elephant garlic, +haricot vert, +wax
        bean, +sugar snap, +snow pea, +english pea, +pea shoot, +alfalfa, +alfalfa sprout, +corn cob, +baby corn, +hearts of palm, +bell pepper, +sweet pepper, +shishito, +thai chili, +bird eye chili, +fresno, +anaheim, +hatch,
        +hatch chile, +chile, +banana pepper, +cubanelle, +acorn squash, +butternut, +butternut squash, +delicata, +kabocha, +spaghetti squash, +pattypan, +crookneck, +cremini, +crimini, +baby bella, +button mushroom, +oyster
        mushroom, +chanterelle, +morel, +porcini, +maitake, +lion mane mushroom, +truffle oil, +spirulina, +wheatgrass, +bee pollen, +royal jelly, +manuka, +nutritional yeast, +bragg, +liquid amino, +coconut sugar, +date sugar,
        +almond flour, +coconut flour, +oat flour, +cassava flour, +tigernut, +arrowroot, +psyllium bread, +vital wheat gluten, +active dry yeast, +meringue, +meringue powder, +candy melt, +cake mix, +brownie mix, +cookie mix,
        +pie crust, +graham crust, +pie filling, +fondant, +buttercream, +whip cream, +almond paste, +sanding sugar, +powdered sugar, +icing sugar, +confectioners sugar, +caster sugar, +demerara, +turbinado, +muscovado, +panela,
        +piloncillo, +malt, +malt powder, +buttermilk powder, +milk powder, +powdered milk, +dry milk, +cream of coconut, +coco lopez, +coconut flake, +shredded coconut, +coconut chip, +coconut butter, +cashew butter, +sunbutter,
        +sunflower butter, +cookie butter, +speculoos spread, +apple butter, +chocolate spread, +avocado oil, +sesame oil, +grapeseed oil, +peanut oil, +sunflower oil, +safflower oil, +corn oil, +truffle salt, +walnut oil,
        +pumpkin puree, +bone broth, +better than bouillon, +knorr, +swanson broth, +pacific food, +imagine soup, +rao soup, +ramen noodle, +cup of noodles, +instant noodle, +top ramen, +neoguri, +chapagetti, +chapaghetti,
        +nongshim, +paldo, +mama noodle, +mi goreng, +lee kum kee, +lao gan, +lky, +pearl river bridge, +san j, +mae ploy, +thai kitchen, +chaokoh, +aroy d, +golden mountain, +squid brand, +red boat, +three crabs, +maesri,
        +ottogi, +chungjungone, +cj bibigo, +bibigo, +pulmuone, +sempio, +glico, +calbee, +meiji, +morinaga, +ito en, +s and b curry, +golden curry, +vermont curry, +java curry, +tbsp, +teaspoon, +tablespoon, +lb, +lbs, +oz,
        +ounce, +gallon, +dozen, +pint, +quart, +kilo, +kg, +gram, +bunch, +bushel, +carton of, +six pack, +6 pack, +bagged, +canister of, +jar, +mason jar, +tin, +can of, +crock pot, +dutch oven, +roasting pan, +sheet pan,
        +pie dish, +pie plate, +casserole dish, +ramekin, +springform pan, +bundt pan, +loaf pan, +pizza stone, +pizza cutter, +griddle, +grill pan, +panini press, +waffle iron, +waffle maker, +bread maker, +stand mixer, +hand
        mixer, +immersion blender, +ninja blender, +vitamix, +nutribullet, +kitchenaid, +tefal, +pyrex, +corelle, +corningware, +rubbermaid container, +glad container, +glad press n seal, +press n seal, +reynolds wrap, +reynolds,
        +reynolds oven bag, +slow cooker liner, +oven bag, +butcher paper, +beeswax wrap, +stasher bag, +snack bag, +sandwich container, +bento box, +ice cube tray, +ice tray, +ice maker, +popsicle mold, +tumbler, +stanley cup,
        +hydro flask, +yeti cup, +sippy straw, +wine opener, +wine stopper, +decanter, +carafe, +pitcher, +teapot, +tea infuser, +tea kettle, +milk frother, +frother, +coffee grinder, +coffee mug, +saucer, +chopstick set, +serving
        bowl, +serving spoon, +salad bowl, +soup pot, +soup bowl, +trivet, +coaster, +placemat, +zester, +microplane, +mandoline, +garlic press, +potato masher, +meat tenderizer, +kitchen timer, +baster, +turkey baster, +sieve,
        +funnel, +steamer basket, +bamboo steamer, +spice rack, +salt shaker, +pepper grinder, +pepper mill, +butter dish, +cake stand, +cake board, +piping bag, +pastry bag, +kitchen appliance, +cookware, +bakeware, +tableware,
        +dinnerware, +flatware, +utensil, +plasticware, +dixie cup, +dixie plate, +chinet, +hefty plate, +paper towel roll kitchen
    """),
    // Words that only mean this when no food is named: "blush" but not "blush wine", "pads" but not "pad see ew noodles".
    Group("bathroom", "bathroom", """
        pad, +sanitary, +grooming, +bathroom, +wash, +shave, +trimmer, +teeth, +tooth, +quip, +act rinse, +axe, +lynx, +lume, +degree, +aussie, +finesse, +matrix, +scott, +puffs, +cora, +poise, +depend, +cotton
    """),
    Group("self-care", "bathroom", """
        blush, foundation, primer, mask, skin, eye, wax, lash, comb, +nail, +developer, +brow, +glow, +hydrating, +exfoliating, +moisturizing, +cosmetics, +beauty, +salon, +gloss, +palette, +wrinkle, +under eye, +tarte, +avon,
        +origins, +fresh rose, +lush, +ponds, +burts, +benefit, +splat dye, +hawaiian
    """),
    Group("medicine", "bathroom", """
        plaster, +remedy, +relief, +dose, +iu, +refill prescription, +pain, +fever, +sinus, +throat, +itching, +itch, +rash, +wound, +chewable, +ache, +steroid, +potassium, +b12, +d3, +omega, +digestive enzyme, +enzymes,
        +now foods, +ritual vitamin, +thorne, +align, +azo, +diabetic, +diabetes, +cane, +walker, +knee, +ankle, +wrist, +splint, +sling, +compression
    """),
    Group("cleaning", "cleaning", """
        +scrub, +stain, +solvent, +dust, +method, +grove, +bluing, +snuggle, +xtra, +era, +shark vacuum, +vim, +ace detergent, +trash, +garbage, +glad
    """),
    Group("baby", "bathroom", """
        +newborn, +infant, +toddler, +maternity, +potty, +rattle, +avent, +spectra, +mustela, +frida, +nuk
    """),
    Group("household", "other", """
        +stove, +fridge, +wall, +wood, +plank, +brick, +concrete, +tile, +magnet, +hook, +wire, +rope, +tool, +level, +clamp, +vise, +folder, +paper, +packaging, +packing, +sticker, +decal, +frame, +lantern, +torch, +led,
        +light, +outlet, +fuse box, +knob, +lock, +latch, +lid, +washers, +valve, +pipe, +nozzle, +patio, +log, +butane, +plant, +rose, +tulip, +daisy, +lily, +carnation, +fern, +ivy, +seedling, +sod, +yard, +garden, +pest, +bait,
        +bug, +ortho, +combat gel, +repel, +bedding, +furniture, +appliance, +dispenser, +organizer, +closet, +shelf, +shelves, +storage, +bin, +basket, +crate, +clock, +mirror, +sheets, +quilt, +fan, +heater, +3m, +command,
        +avery, +canvas
    """),
    Group("other", "other", """
        +christmas, +present, +cable, +speaker, +camera, +film, +dvd, +console, +controller, +switch game, +dice, +chess, +craft, +craft supplies, +fabric, +felt, +bead, +glitter, +scrapbook, +clothes, +clothing, +blazer, +suit,
         +belt, +hat, +gloves, +stockings, +boxer, +robe, +vest, +polo, +uniform, +purse, +tote, +ring, +watch, +visor, +helmet, +swim, +baseball, +soccer, +volleyball, +fishing, +camping, +hiking, +map, +book, +novel,
        +journal, +souvenir, +valentine, +halloween, +party, +party supplies, +banner, +ticket stub
    """),
    Group("pets", "other", """
        +kitty, +pup, +cesar, +merrick, +zuke, +betta, +parrot, +ferret, +koi
    """)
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
private fun index(recent: Boolean): Map<String, Int> = buildMap {
    groups.forEachIndexed { group, it ->
        it.names.split(',').forEach { phrase -> if (recent || !phrase.trim().startsWith("+")) putIfAbsent(words(phrase).key(), group) }
    }
}
private val index by lazy { index(recent = true) }

/** The first group named in full. */
private fun Map<String, Int>.named(all: List<String>): Int? {
    val left = all.toMutableList<String?>()
    var best: Int? = null
    for (size in minOf(LONGEST, left.size) downTo 1) for (start in 0..left.size - size) {
        val part = left.subList(start, start + size)
        if (null in part) continue
        val group = this[part.filterNotNull().key()] ?: continue
        best = minOf(best ?: group, group)
        part.fill(null)
    }
    return best
}

/** The first group whose phrase is a typing slip away. Only for longer words, where a slip rarely spells another item. */
private fun Map<String, Int>.almostNamed(all: List<String>) = (all.map(::stem) + all.key()).mapNotNull { word ->
    if (word.length < 6 || word.any(Char::isDigit)) return@mapNotNull null
    val allowed = if (word.length < 10) 1 else 2
    keys.filter { it.length >= 5 && it[0] == word[0] }.map { it to distance(word, it, allowed) }.filter { it.second <= allowed }
        .minByOrNull { it.second }?.let { this[it.first] }
}.minOrNull()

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

/**
 * Everyday words that are neither on the list above nor likely to be food, such as "lamp". Most things people buy that
 * no list knows are foods and brands of food, so a name that ends in none of these is guessed to belong in the kitchen.
 */
private val ordinary: Set<String> by lazy {
    Memory::class.java.getResourceAsStream("/ordinary.txt")!!.bufferedReader().useLines { it.toSet() }
}

/**
 * Where an item is most likely kept. [learned] holds the rooms people chose, by item name, the latest last.
 * Always the same answer for the same input, which undo and shared lists rely on.
 */
internal fun roomFor(name: String, learned: Map<String, String> = emptyMap()): String {
    val all = words(name)
    val stems = all.map(::stem)
    val choices = learned.map { (item, room) -> words(item).map(::stem) to room }.asReversed()
    choices.firstOrNull { it.first == stems }?.let { return it.second }
    choices.filter { (item, _) -> item.size > 1 && stems.windowed(item.size).any { it == item } }
        .maxByOrNull { it.first.size }?.let { return it.second }
    index.named(all)?.let { return groups[it].room }
    // "zorblax forte" follows "zorblax", but "big table" says nothing about "big mouse".
    val last = stems.lastOrNull(::telling)
    choices.firstOrNull { (item, _) ->
        item.any { it in stems && telling(it) && it !in index && (it !in ordinary || it == last && it == item.lastOrNull(::telling)) }
    }?.let { return it.second }
    index.almostNamed(all)?.let { return groups[it].room }
    return if (last == null || last in ordinary) "other" else "kitchen"
}
/** Sizes, colours and the like, which say nothing about where the item is kept: "zorblax large" ends in "zorblax". */
private val describing by lazy { words("""
    big small large medium mini tiny giant jumbo huge extra super ultra mega regular normal plain simple original
    classic new old fresh frozen dried dry wet raw organic natural pure real whole half double triple single free
    low high dark red blue green white black yellow orange pink purple brown gray grey clear mixed assorted variety
    family value pack packs bundle pair piece pieces size sizes count ounce ounces pound pounds liter gallon gram
    grams sweet sour spicy hot cold warm mild soft hard thick thin smooth crunchy creamy rich strong good best
    better great nice favorite premium quality special limited edition brand generic cheap expensive healthy vegan
    vegetarian for the and with without from any some more less other another one two three four five six ten this
    that these those not our your local imported italian french spanish mexican chinese japanese korean indian thai
    greek american english german turkish style flavor flavored flavour scented unscented refill refills replacement
    sized
""").map(::stem).toSet() }
private fun telling(word: String) = word.length > 2 && word.none(Char::isDigit) && word !in describing

internal fun nameWords(name: String) = words(name)
internal fun stemmed(name: String) = words(name).joinToString(" ") { stem(it) }
/** "7 up" and "3 musketeers": a name we know that starts with its number. */
internal fun startsWithKnownNumber(name: String) = words(name).let { all -> all.firstOrNull()?.any(Char::isDigit) == true && startsKnown(all, 1) }
internal fun startsWithKnownPair(name: String) = startsKnown(words(name), 2)
private fun startsKnown(all: List<String>, least: Int) = (least..minOf(LONGEST, all.size)).any { all.subList(0, it).key() in index }
/** Which word the first product we know starts at, or null. Spelling slips don't count. */
internal fun productAt(name: String): Int? = words(name).let { all ->
    all.indices.firstOrNull { start -> (1..minOf(LONGEST, all.size - start)).any { all.subList(start, start + it).key() in index } }
}

/** They tell the room of what is for them, but "feed the dog" and "see you at the bar" are about the thing itself. */
private val alive = setOf("dog", "cat", "puppy", "kitten", "pet", "bird", "hamster", "bar").map(::stem).toSet()
/** Whether [all] ends in one of those and names nothing else. A "snack bar" and "shampoo for the dog" are things to buy. */
private fun aboutThemselves(all: List<String>, start: Int) = start == all.lastIndex && stem(all[start]) in alive && all.take(start).none { listOf(it).key() in index }

/** Whether [name] is something to buy, whoever makes it: "trader joes chips". What it is comes last, so "the milk icon" and "tea with investors" are not. */
internal fun namesAProduct(name: String): Boolean = words(name).let { all ->
    (maxOf(0, all.size - LONGEST) until all.size).any { all.subList(it, all.size).key() in index && !aboutThemselves(all, it) }
}
/** Whether [name] is a product with a spelling slip: "savugnon blanc". Short words are too close to each other to tell: "dots" and "oats". */
internal fun nearlyAProduct(name: String): Boolean = productAt(name) == null && words(name).let { all -> all.any { it.length >= 7 } && index.almostNamed(all) != null }

private val plainly = setOf("disposable", "reusable", "boneless", "skinless", "homemade", "leftover", "store", "bought", "aa", "aaa")
/** Whether [name] is a product we know and says nothing else: "2 bottles of red wine", but not "coffee at 5". */
internal fun isJustAProduct(name: String): Boolean = words(productKey(name)).let { all ->
    val start = (maxOf(0, all.size - LONGEST) until all.size).firstOrNull { all.subList(it, all.size).key() in index } ?: return false
    if (aboutThemselves(all, start)) return false
    all.take(start).all { stem(it) in describing || it in plainly || it.any(Char::isDigit) || listOf(it).key() in index }
}

/** The product that the word at [at] is part of: "red wine" for "wine" in "bring red wine and ice". Null when it is none we know. */
internal fun productWith(words: List<String>, at: Int): String? = (minOf(LONGEST, words.size) downTo 1).firstNotNullOfOrNull { size ->
    (maxOf(0, at - size + 1)..minOf(at, words.size - size)).map { words.subList(it, it + size).joinToString(" ") }.firstOrNull { name ->
        // "wine and" is wine, but "mac and cheese" is one thing.
        isJustAProduct(name) && ("and" !in name.split(" ") || oneWithAnd(name)) && name.split(" ").let { it.size == 1 || it.first() !in joining }
    }
}
private val joining = setOf("and", "or", "with", "some", "more", "the", "a", "an", "of", "for", "no", "your", "my", "our", "their", "his", "her")
/** Whether [word] is part of the language, and so not the name of something in a store: "how", but not "takis". */
internal fun isCommonWord(word: String) = word in ordinary || stem(word) in ordinary

/** Whether "and" is part of one product, as in "mac and cheese". */
internal fun oneWithAnd(name: String): Boolean = words(name).let { all ->
    all.indices.any { at -> all[at] == "and" && (maxOf(0, at - 2)..at).any { from -> (at + 2..minOf(all.size, from + LONGEST)).any { all.subList(from, it).key() in index } } }
}

/** What releases up to 1.16 guessed. Only used to tell their guesses from rooms people chose. */
private val first = listOf(
    "cleaning" to Regex("""\b(detergent|cleaner|bleach|sponges?|dish soap|laundry|trash bags?|paper towels?|wipes?)\b"""),
    "bathroom" to Regex("""\b(shampoo|conditioner|toothpaste|toothbrush(es)?|soap|toilet paper|deodorant|body wash|floss|razors?)\b"""),
    "kitchen" to Regex("""\b(milk|oats|eggs?|bread|butter|rice|pasta|salt|sugar|flour|fruit|apples?|bananas?|cheese|tea|coffee|beans|biscuits?|yogurt|chicken|oil|juice|tomatoes|onions?|potatoes|garlic|water|cereal|beef|fish|pepper|spinach|carrots?)\b""")
)
private fun firstRoomFor(name: String) = first.firstOrNull { it.second.containsMatchIn(name) }?.first ?: "other"

/** What the release with four rooms and a word list guessed. */
private val before by lazy { index(recent = false) }
internal fun roomBefore(name: String) = words(name).let { before.named(it) ?: before.almostNamed(it) }?.let { groups[it].before } ?: "other"

/** Whether [room] is what some earlier release would have guessed, so nobody has to have chosen it. */
internal fun wasGuessed(name: String, room: String) = room == firstRoomFor(name) || room == roomBefore(name)

/** Moves items to where they belong now if they are where the earlier release [version] put them. Rooms set by hand stay. */
internal fun SQLiteDatabase.sortAgain(version: Int) {
    val chosen = rawQuery("SELECT DISTINCT stock_id FROM events WHERE action='category'", null).use {
        buildSet { while (it.moveToNext()) add(it.getString(0)) }
    }
    val learned = learned()
    val moved = inventory().filter { it.id !in chosen && it.room == if (version < 1) firstRoomFor(it.name) else roomBefore(it.name) }
        .map { it to roomFor(it.name, learned) }.filter { (item, room) -> item.room != room }
    if (moved.isEmpty()) return
    beginTransaction()
    try {
        for ((item, room) in moved) execSQL("UPDATE stock SET room=? WHERE id=?", arrayOf(room, item.id))
        setTransactionSuccessful()
    } finally { endTransaction() }
}
