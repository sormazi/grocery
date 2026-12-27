// Open store data from Overture Maps, built by overture.py and deployed with the Worker. Nothing leaves our server.
export const kinds = ['grocery', 'pharmacy', 'hardware', 'electronics', 'pet', 'liquor', 'general']; // same order as overture.py
const RADIUS = 5000, MOST = 20, DEPTH = 16, FILES = 40; // the free plan allows 50 reads a request
const ID = /^([0-3]{16})-[0-9a-f]{12}$/;

export const owns = id => ID.test(id);
export const ready = env => Boolean(env.TILES);

let index; // kept while the Worker stays loaded, which is never longer than one deployment
async function read(env, name) {
  const response = await env.TILES.fetch('https://tiles/' + name);
  if (!response.ok) throw Error('tile ' + response.status);
  return response;
}
const squares = async env => index ??= new Set((await (await read(env, 'index.json')).json()).squares);

function box(name) {
  let x = 0, y = 0;
  for (const digit of name) { x = x * 2 + (digit & 1); y = y * 2 + (digit >> 1); }
  const size = 2 ** name.length;
  return { south: y / size * 180 - 90, north: (y + 1) / size * 180 - 90, west: x / size * 360 - 180, east: (x + 1) / size * 360 - 180 };
}
const wrap = lon => ((lon + 540) % 360) - 180;
const meters = (lat, lon, toLat, toLon) =>
  Math.hypot((wrap(toLon - lon)) * Math.cos((lat + toLat) / 2 * Math.PI / 180), toLat - lat) * 111195;
// Distance to the closest edge of a square, or 0 inside it.
function reach(lat, lon, { south, north, west, east }) {
  const middle = (west + east) / 2, half = (east - west) / 2, off = wrap(lon - middle);
  return meters(lat, lon, Math.min(Math.max(lat, south), north), lon - off + Math.min(Math.max(off, -half), half));
}
// Walks down from the whole world, skipping squares too far away.
function around(all, lat, lon) {
  const found = [], todo = [''];
  while (todo.length) {
    const name = todo.pop(), away = name ? reach(lat, lon, box(name)) : 0;
    if (away > RADIUS) continue;
    if (all.has(name)) found.push({ name, away });
    else if (name.length < DEPTH) for (const digit of '0123') todo.push(name + digit);
  }
  return found.sort((a, b) => a.away - b.away);
}

export async function near({ lat, lon, kinds: wanted }, env) {
  const letters = wanted.map(kind => String(kinds.indexOf(kind)));
  let stores = [], cut = false;
  const files = around(await squares(env), lat, lon);
  for (const [i, { name, away }] of files.entries()) {
    // Files come closest first, so stop once nothing in the rest could be closer.
    if (stores.length > MOST && stores[MOST - 1].away <= away) break;
    if (i === FILES) { cut = true; break; }
    for (const line of (await (await read(env, name + '.txt')).text()).split('\n')) {
      const [id, y, x, sells] = line.split('\t', 4);
      if (!letters.some(letter => sells.includes(letter))) continue;
      const store = { id, lat: Number(y), lon: Number(x) }, away = meters(lat, lon, store.lat, store.lon);
      if (away <= RADIUS) stores.push({ away, store });
    }
    stores = stores.sort((a, b) => a.away - b.away).slice(0, MOST + 1);
  }
  return { stores: stores.slice(0, MOST).map(({ store }) => store), full: cut || stores.length >= MOST };
}

export async function describe({ id }, env) {
  const all = await squares(env), square = id.match(ID)?.[1] ?? '';
  let name = '';
  while (name.length < square.length && !all.has(name)) name = square.slice(0, name.length + 1);
  const line = all.has(name) && (await (await read(env, name + '.txt')).text()).split('\n').find(row => row.startsWith(id + '\t'));
  // Newer data may have dropped the store, and then it sells nothing.
  if (!line) return { name: 'a store', credit: 'Overture Maps', kinds: [] };
  const [, , , sells, title] = line.split('\t');
  return { name: title, credit: 'Overture Maps', kinds: [...sells].map(letter => kinds[letter]) };
}
