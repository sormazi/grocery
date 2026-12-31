from overture import dedupe, display, kinds_for, leaves, plain, square, LEAF, GENERIC

def row(name, lat, lon, kinds, address=''):
    return dict(id=name, name=name, words=plain(display(name)), kinds=set(kinds), lat=lat, lon=lon,
        key=frozenset(plain(display(name)).split()) - GENERIC, address=address, square=square(lat, lon))

def kinds(name, kind_type, brand=None, registered=False, country='US'):
    return kinds_for(name, brand, kind_type, registered, country)

assert square(40.7308, -73.988) == '2122301323302212'  # checked in worker.test.mjs too
assert kinds("Trader Joe's", 'grocery_store') == {'grocery'}
assert kinds('Costco Wholesale', 'warehouse_club_store') == {'grocery', 'electronics', 'general'}
assert kinds('Graybar', 'warehouse_club_store') == set()
assert kinds('Aldi', 'discount_store') == {'grocery'}
assert kinds('Walmart Pharmacy', 'pharmacy') == {'pharmacy'}
assert kinds('Rite Aid', 'pharmacy') == set()
assert kinds('Kmart', 'department_store', country='AU') == {'general'}
assert kinds('Lucy Tacos', 'grocery_store') == set()
assert kinds('Wines On 1st', 'grocery_store') == {'liquor'}
assert kinds('Ds1970 Corp', 'grocery_store', registered=True) == set()
assert kinds('Pjs Grocery', 'grocery_store', registered=True) == {'grocery'}
assert kinds('Whole Foods Market', 'specialty_foods_store') == {'grocery'}
assert kinds("Trader Joe's", 'specialty_foods_store') == {'grocery'}
assert kinds('Murrays Cheese', 'specialty_foods_store') == set()
assert kinds('CVS Pharmacy', 'shopping') == {'pharmacy'}
assert kinds('Duane Reade', 'convenience_store') == {'pharmacy'}
assert kinds('Smokes 4 Less', 'convenience_store') == set()
assert kinds('Wegmans Catering', 'caterer') == {'grocery'} and display('Wegmans Catering') == 'Wegmans'
assert kinds('Anna Catering', 'caterer') == set()
assert display('Healthy Market Place Corp.') == 'Healthy Market Place'
kept = dedupe([row('CVS Pharmacy', 40.73, -73.99, ['pharmacy']), row('Cvs', 40.7301, -73.9901, ['pharmacy']),
    row('CVS Pharmacy', 40.74, -73.99, ['pharmacy']), row('Union Supply', 40.75, -73.99, ['hardware'], '130 4th ave'),
    row('Ace Hardware', 40.7501, -73.99, ['hardware'], '130 4th ave'), row('Corner Deli', 40.75, -73.99, ['grocery'], '130 4th ave')])
assert [r['name'] for r in kept] == ['CVS Pharmacy', 'CVS Pharmacy', 'Union Supply', 'Corner Deli']
many = [row(str(n), 40 + n / 10000, -73, ['grocery']) for n in range(LEAF * 3)]
files = leaves(many)
assert sum(map(len, files.values())) == len(many) and max(map(len, files.values())) <= LEAF
assert all(r['square'].startswith(name) for name, rows in files.items() for r in rows)
assert kinds('Victoria Grocery', 'specialty_foods_store', brand='Walmart') == set()
assert kinds("BJ's", 'convenience_store') == set()
assert kinds("BJ's", 'warehouse_club_store') == {'grocery', 'electronics', 'general'}
assert kinds('CVS Beauty', 'shopping') == {'pharmacy'} and display('CVS Beauty') == 'CVS'
far = [row('CVS Beauty', 40.7300, -73.99, ['pharmacy'], '1 main st'), row('CVS Pharmacy', 40.7316, -73.99, ['pharmacy'], '1 main st')]
assert len(dedupe(far)) == 1
far[1]['address'] = '9 main st'
assert len(dedupe(far)) == 2
both = dedupe([row('Safeway Pharmacy', 40.73, -73.99, ['pharmacy']), row('Safeway', 40.7301, -73.99, ['grocery'])])
assert [(r['name'], r['kinds']) for r in both] == [('Safeway', {'pharmacy', 'grocery'})]
twins = dedupe([row('Wegmans Catering', 40.6990, -73.9788, ['grocery']), row('Wegmans', 40.6991, -73.9788, ['grocery'])])
assert [display(r['name']) for r in twins] == ['Wegmans']
print('overture checks passed')
