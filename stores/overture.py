"""Builds the store files the server reads, from Overture's free places data.

    pip install duckdb
    python3 overture.py 2026-12-16.0 'raw/*.parquet'

Get the parquet files of a release (about 13 GB) from
s3://overturemaps-us-west-2/release/<release>/theme=places/type=place/ first.
Writes tiles/, which is deployed with the server and never committed.
"""
import collections, hashlib, json, math, pathlib, re, shutil, sys, unicodedata
import duckdb

KINDS = ['grocery', 'pharmacy', 'hardware', 'electronics', 'pet', 'liquor', 'general']  # one letter each in a tile
DEPTH = 16   # squares of about 300 to 600 meters
LEAF = 800   # most stores in one file, unless a single smallest square holds more

TYPES = {
    'grocery_store': 'grocery', 'organic_grocery_store': 'grocery', 'korean_grocery_store': 'grocery',
    'indian_grocery_store': 'grocery', 'asian_grocery_store': 'grocery', 'international_grocery_store': 'grocery',
    'mexican_grocery_store': 'grocery', 'kosher_grocery_store': 'grocery', 'russian_grocery_store': 'grocery',
    'japanese_grocery_store': 'grocery',
    'pharmacy': 'pharmacy', 'drugstore': 'pharmacy',
    'hardware_store': 'hardware', 'electronics_store': 'electronics', 'pet_store': 'pet',
    'liquor_store': 'liquor', 'beer_wine_spirits_store': 'liquor',
    'department_store': 'general', 'discount_store': 'general', 'superstore': 'grocery general',
}
# Overture files too many contractors, wholesalers and snack shops under these, so only known chains count.
CHAIN_TYPES = ['home_improvement_store', 'do_it_yourself_store', 'warehouse_club_store', 'wholesale_grocer',
               'hardware_home_and_garden_store', 'shopping', 'specialty_foods_store', 'convenience_store']
CHAINS = [(re.compile(pattern), kinds) for pattern, kinds in [
    (r'^walmart( supercenter)?$', 'grocery pharmacy electronics general pet'),
    (r'^walmart neighborhood market$', 'grocery pharmacy'),
    (r'^target( store)?$', 'grocery electronics general pet'),
    (r'^(costco( wholesale)?|sams club|bjs( wholesale club)?)$', 'grocery electronics general'),
    (r'^((the )?home depot|lowes( home improvement)?|menards|b and q|bunnings( warehouse)?|leroy merlin|obi|bauhaus|hornbach|canadian tire|rona)$', 'hardware'),
    (r'^(aldi|lidl|trader joes|whole foods( market)?|westside market( nyc)?|c ?town( supermarkets?)?)$', 'grocery'),
    (r'^(cvs|walgreens|duane reade)( pharmacy)?$', 'pharmacy'),
]]
# Overture gives small shops of these types a chain's brand by mistake, so only their name counts.
NAME_ONLY = {'specialty_foods_store', 'convenience_store'}
# Some stores are only listed by a counter inside them, so the counter stands for the store.
COUNTERS = {'wegmans catering': ('Wegmans', 'grocery'), 'cvs beauty': ('CVS', 'pharmacy')}
COUNTER_TYPES = ['caterer']
# Chains that shut down but are still listed as open.
GONE_US = re.compile(r'^(rite aid|radio ?shack|kmart)\b')
JUNK = re.compile(r'\b(restaurant|cafe|coffee|bagels?|pizza|pizzeria|grill|bbq|chicken|burgers?|tacos?|quesadillas|sushi|ramen|'
    r'bistro|catering|froyo|ice cream|snack|antiques?|furniture|vape|smoke|tobacco|cannabis|dispensary|wholesalers?|distributors?|'
    r'distribution|distributing|importers?|imports?|exports?|logistics|consult\w*|marketing|media|studio|design|solutions|software|'
    r'cleaning|repairs?|services?|salon|spa|clinic|hospital|health center|student health|pharmaceuticals?|laborator\w+|veterinary|'
    r'grooming|groomers?|boarding|kennels?|blinds|shoes?|satellite|security|contractors?|construction|headquarters|corporate|'
    r'distribution center|warehouse office|atm|gas station|optical|vision center|photo center|tire center|auto care|bakery|deli department|'
    r'kiosk|coinstar|fuel center|money center|garden center|coming soon|closed|test)\b')
# Company registrations are often just an office, so their name has to say it is a store.
SHOP = re.compile(r'market|mart\b|grocer|food|deli|bodega|super|pharmac|drug|apothecary|chemist|hardware|liquor|wines?\b|spirits|'
    r'pet|dollar|discount|store|trader joe|whole foods|cvs|walgreens|rite aid|duane reade|aldi|lidl|kroger|safeway|publix|wegmans|best buy')
SUFFIX = re.compile(r'[\s,]+(inc|llc|l\.l\.c|corp|corporation|ltd|co|company|incorporated|limited)\.?$', re.I)
GENERIC = {'the', 'store', 'stores', 'shop', 'market', 'supermarket', 'pharmacy', 'grocery', 'and', 'of', 'nyc', 'inc', 'llc', 'corp', 'co'}


def plain(name):
    name = ''.join(c for c in unicodedata.normalize('NFKD', name) if not unicodedata.combining(c)).casefold()
    return ' '.join(re.sub(r'[^\w\s]', '', name.replace('&', ' and ')).split())


def display(name):
    name = ' '.join(name.split())
    while SUFFIX.search(name): name = SUFFIX.sub('', name)
    if plain(name) in COUNTERS: return COUNTERS[plain(name)][0]
    return name[:80]


def kinds_for(name, brand, kind_type, only_registered, country):
    """The kinds of store this is, or nothing if it should be left out."""
    words = plain(name)
    if not re.search(r'[^\W\d_]{2}', words) or country == 'US' and GONE_US.search(words): return set()
    if words in COUNTERS: return set(COUNTERS[words][1].split())
    small = kind_type in NAME_ONLY
    for text in (words, '' if small else plain(brand or '')):
        for pattern, kinds in CHAINS:
            if small and text == 'bjs': continue  # corner shops, not the warehouse club
            if pattern.search(text) and not JUNK.search(words): return set(kinds.split())
    if kind_type not in TYPES or JUNK.search(words): return set()
    if only_registered and not SHOP.search(words): return set()
    kinds = set(TYPES[kind_type].split())
    if kinds == {'grocery'} and re.search(r'\b(wines?|liquors?|spirits)\b', words) and not re.search(r'market|grocer|food', words):
        return {'liquor'}
    return kinds


def square(lat, lon, depth=DEPTH):
    """The same square names as square() in overture.mjs."""
    x = min(int((lon + 180) / 360 * 2 ** depth), 2 ** depth - 1)
    y = min(int((lat + 90) / 180 * 2 ** depth), 2 ** depth - 1)
    return ''.join(str((x >> i & 1) + 2 * (y >> i & 1)) for i in reversed(range(depth)))


def meters(a, b):
    x = (b['lon'] - a['lon']) * math.cos(math.radians(a['lat']))
    return math.hypot(x, b['lat'] - a['lat']) * 111_195


def same(a, b):
    """Two rows for one shop: close together with the same name, or the same kind at the same address."""
    far = meters(a, b)
    if far <= 200 and a['key'] and a['key'] == b['key'] and a['kinds'] == b['kinds'] and a['address'] and a['address'] == b['address']: return True
    if far > 150: return False
    if a['words'] == b['words']: return True
    if far > 60: return False
    if a['kinds'] & b['kinds'] and a['address'] and a['address'] == b['address']: return True
    one, two = a['key'], b['key']
    return bool(one and two) and (one <= two or two <= one)


def dedupe(rows):
    """Keeps the surest row of each shop. Rows arrive surest first."""
    grid, kept = collections.defaultdict(list), []
    for row in rows:
        y, x = int(row['lat'] / .002), int(row['lon'] / .002 * max(.05, math.cos(math.radians(round(row['lat'])))))
        near = (other for i in (-1, 0, 1) for j in (-1, 0, 1) for other in grid.get((y + i, x + j), ()))
        twin = next((other for other in near if same(other, row)), None)
        if twin:
            # A supermarket and the pharmacy inside it are one place that sells both.
            if twin['words'] == row['words'] or twin['key'] and twin['key'] == row['key']:
                joined = row['kinds'] != twin['kinds']
                twin['kinds'] |= row['kinds']
                if joined and len(row['words']) < len(twin['words']): twin.update(name=row['name'], words=row['words'])  # "Safeway", not "Safeway Pharmacy"
            continue
        grid[y, x].append(row)
        kept.append(row)
    return kept


def leaves(rows):
    """Splits squares into four until each file is small."""
    todo, done = [('', rows)], {}
    while todo:
        name, inside = todo.pop()
        if name and (len(inside) <= LEAF or len(name) == DEPTH):
            done[name] = inside
            continue
        parts = collections.defaultdict(list)
        for row in inside: parts[row['square'][:len(name) + 1]].append(row)
        todo += parts.items()
    return done


def load(files):
    types = list(TYPES) + CHAIN_TYPES + COUNTER_TYPES
    # Microsoft's less certain CVS rows under 'shopping' look closed: 4 of 4 checked were gone from CVS's own list.
    cursor = duckdb.execute("""
        select id, names.primary, brand.names.primary, taxonomy.primary, (bbox.ymin + bbox.ymax) / 2, (bbox.xmin + bbox.xmax) / 2,
            addresses[1].freeform, list_distinct([s.dataset for s in sources if not starts_with(s.dataset, 'Overture')]) = ['BrightQuery'], addresses[1].country
        from read_parquet(?) where list_contains(?, taxonomy.primary) and names.primary is not null
            and coalesce(operating_status, 'open') = 'open'
            and (confidence >= .9 or (confidence >= .75 and operating_status = 'open'))
            and not (taxonomy.primary = 'shopping' and confidence < .95 and names.primary ilike 'cvs%'
                and list_distinct([s.dataset for s in sources if not starts_with(s.dataset, 'Overture')]) = ['Microsoft'])
        order by confidence desc, brand.names.primary is null, id""", [files, types])
    while batch := cursor.fetchmany(50_000):
        for id, name, brand, kind_type, lat, lon, address, registered, country in batch:
            kinds = kinds_for(name, brand, kind_type, registered, country)
            if not kinds: continue
            words = plain(display(name))
            yield dict(id=hashlib.sha256(id.encode()).hexdigest()[:12], name=display(name), words=words, kinds=kinds, lat=lat, lon=lon,
                key=frozenset(words.split()) - GENERIC, address=plain(address or ''), square=square(lat, lon))


def main(release, files):
    rows = dedupe(load(files))
    out = pathlib.Path(__file__).parent / 'tiles'
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir()
    done = leaves(rows)
    assert len(done) < 19_000, 'Cloudflare takes 20,000 files on the free plan'
    for name, inside in done.items():
        (out / f'{name}.txt').write_text('\n'.join('\t'.join([f"{r['square']}-{r['id']}", f"{r['lat']:.5f}", f"{r['lon']:.5f}",
            ''.join(str(KINDS.index(k)) for k in sorted(r['kinds'], key=KINDS.index)), r['name']]) for r in inside), 'utf-8')
    (out / 'index.json').write_text(json.dumps({'release': release, 'squares': sorted(done)}, separators=(',', ':')))
    print(len(rows), 'stores in', len(done), 'files')


if __name__ == '__main__': main(*sys.argv[1:])
