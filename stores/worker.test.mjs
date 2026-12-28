import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { generateKeyPairSync, sign } from 'node:crypto';
import worker, { handler, StoreQuota } from './worker.mjs';

const db = new DatabaseSync(':memory:');
const env = { MONTHLY_LIMIT: '3', DEVICE_DAILY_LIMIT: '30', DAILY_JOINS: '2', PROVIDER: 'google', GOOGLE_PLACES_KEY: 'secret' };
const quota = new StoreQuota({ storage: { transactionSync: f => f(), sql: {
  exec(query, ...args) { const rows = db.prepare(query).all(...args); return { toArray: () => rows }; }
} } }, env);
env.QUOTA = { idFromName: () => 'stores', get: () => ({ fetch: (url, init) => quota.fetch(new Request(url, init)) }) };
const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });

// Google's documented response shapes.
let calls = [], reply;
global.fetch = async (url, init) => {
  assert.notEqual(init.redirect, 'error', 'Workers refuse it');
  calls.push({ url, ...init });
  return reply();
};
const search = () => Response.json({ places: [{ id: 'ChIJ_one-1', location: { latitude: 40.73, longitude: -73.99 } }] });
const details = () => Response.json({ displayName: { text: 'Corner Market', languageCode: 'en' },
  types: ['supermarket', 'grocery_store', 'store'], businessStatus: 'OPERATIONAL' });

let now = Date.now();
async function send(query, { time = ++now, target = handler(() => publicKey), headers = {} } = {}) {
  const body = Buffer.from(typeof query === 'string' ? query : JSON.stringify(query));
  const signature = sign('sha256', Buffer.concat([Buffer.from(String(time)), body]), privateKey).toString('base64');
  return target(new Request('https://example.com/stores', { method: 'POST', body, headers: {
    'content-length': String(body.length), 'x-time': String(time), 'x-signature': signature, ...headers
  } }), env);
}
const near = { op: 'near', lat: 40.73, lon: -73.99, kinds: ['grocery', 'general'] };

assert.equal((await send(near, { target: worker.fetch })).status, 401, 'no attestation');
assert.equal((await send(near, { headers: { 'x-signature': 'bad' } })).status, 401);
assert.equal((await send(near, { time: Date.now() - 70000 })).status, 401);
for (const bad of ['{', 'null', { op: 'toString' }, { ...near, kinds: ['casino'] }, { ...near, kinds: [] }, { ...near, lat: 91 },
  { op: 'describe', id: '../places:searchNearby' }]) assert.equal((await send(bad)).status, 400);
assert.equal(calls.length, 0, 'nothing invalid reaches Google');

reply = search;
let result = await send(near);
assert.deepEqual(await result.json(), { stores: [{ id: 'ChIJ_one-1', lat: 40.73, lon: -73.99 }], full: false });
assert.equal(calls[0].headers['x-goog-fieldmask'], 'places.id,places.location');
const sent = JSON.parse(calls[0].body);
assert.equal(new Set(sent.includedTypes).size, sent.includedTypes.length);

reply = details;
result = await send({ op: 'describe', id: 'ChIJ_one-1' });
assert.deepEqual(await result.json(), { name: 'Corner Market', credit: 'Google Maps', kinds: ['grocery'] });
assert.equal(calls[1].url, 'https://places.googleapis.com/v1/places/ChIJ_one-1');
reply = () => Response.json({ displayName: { text: 'Gone' }, types: ['supermarket'], businessStatus: 'CLOSED_PERMANENTLY' });
assert.deepEqual((await (await send({ op: 'describe', id: 'x' })).json()).kinds, []);

const replay = ++now;
reply = () => new Response('secret', { status: 403 });
assert.equal((await send(near, { time: replay })).status, 502);
assert.equal((await send(near, { time: replay })).status, 409);
assert.equal((await send(near)).status, 502);
const before = calls.length;
assert.equal((await send(near)).status, 429, 'monthly cap, failed calls included');
assert.equal(calls.length, before);

// Overture reads our own files, so the same requests must work with no key and no outside call.
const squareOf = (lat, lon) => { // written apart from the server's own walk, and the same as square() in overture.py
  const x = Math.floor((lon + 180) / 360 * 65536), y = Math.floor((lat + 90) / 180 * 65536);
  return Array.from({ length: 16 }, (_, i) => (x >> (15 - i) & 1) + 2 * (y >> (15 - i) & 1)).join('');
};
assert.equal(squareOf(40.7308, -73.988), '2122301323302212', 'checked in overture_test.py too');
const row = (n, lat, lon, sells, name) => ({ square: squareOf(lat, lon), id: `${squareOf(lat, lon)}-${String(n).padStart(12, '0')}`, lat, lon, sells, name });
const files = {};
function lay(rows, depth) {
  for (const key of Object.keys(files)) delete files[key];
  for (const r of rows) (files[r.square.slice(0, depth) + '.txt'] ??= []).push([r.id, r.lat, r.lon, r.sells, r.name].join('\t'));
  files['index.json'] = [JSON.stringify({ squares: Object.keys(files).map(f => f.slice(0, -4)) })];
}
const reads = [];
const tiles = { fetch: async url => { const name = url.slice('https://tiles/'.length); reads.push(name);
  return files[name] ? new Response(files[name].join('\n')) : new Response(null, { status: 404 }); } };
const fresh = async () => (await import('./overture.mjs?' + Math.random()));
const spread = [];
for (let n = 0; n < 400; n++) spread.push(row(n, 40.73 + Math.sin(n * 7) * .06, -73.99 + Math.cos(n * 13) * .08, n % 9 ? '0' : '05', 'Shop ' + n));
const far = (a, b) => Math.hypot((a.lon - b.lon) * Math.cos((a.lat + b.lat) / 2 * Math.PI / 180), a.lat - b.lat) * 111195;
for (const depth of [8, 10, 12]) {
  lay(spread, depth);
  const overture = await fresh();
  for (const [kinds, letter] of [[['grocery'], '0'], [['liquor'], '5']]) {
    const found = await overture.near({ lat: 40.73, lon: -73.99, kinds }, { TILES: tiles });
    const expected = spread.filter(r => r.sells.includes(letter) && far(r, near) <= 5000).sort((a, b) => far(a, near) - far(b, near));
    assert.deepEqual(found.stores.map(r => r.id), expected.slice(0, 20).map(r => r.id), `closest stores at depth ${depth}`);
    assert.equal(found.full, expected.length >= 20);
  }
}
lay([row(1, -17.8, 179.99, '1', 'West'), row(2, -17.8, -179.99, '1', 'East')], 12);
assert.equal((await (await fresh()).near({ lat: -17.8, lon: 179.995, kinds: ['pharmacy'] }, { TILES: tiles })).stores.length, 2, 'across the date line');

lay([row(1, 40.73, -73.99, '036', 'Corner Market')], 12);
const outside = calls.length;
Object.assign(env, { PROVIDER: 'overture', TILES: tiles, MONTHLY_LIMIT: '100', DAILY_JOINS: '2' });
delete env.GOOGLE_PLACES_KEY;
result = await (await send(near)).json();
assert.deepEqual(result, { stores: [{ id: squareOf(40.73, -73.99) + '-000000000001', lat: 40.73, lon: -73.99 }], full: false });
const corner = { op: 'describe', id: result.stores[0].id };
assert.deepEqual(await (await send(corner)).json(), { name: 'Corner Market', credit: 'Overture Maps', kinds: ['grocery', 'electronics', 'general'] });
assert.deepEqual((await (await send({ ...corner, id: corner.id.slice(0, -1) + '2' })).json()).kinds, [], 'a store the data dropped');
assert.deepEqual((await (await send({ ...corner, id: 'ChIJ_one-1' })).json()).kinds, []);
env.PROVIDER = 'google';
assert.equal((await send(near)).status, 403, 'Google needs its key');
env.GOOGLE_PLACES_KEY = 'secret';
assert.equal((await (await send(corner)).json()).name, 'Corner Market', 'stores found before the switch still work');
assert.equal(calls.length, outside, 'Overture never calls out');
env.PROVIDER = 'other';
assert.equal((await send(near)).status, 403);
env.PROVIDER = 'google';

const day = Date.UTC(2027, 0, 1, 7), at = (id, t) => quota.reserve(id, t, 'near', t);
env.MONTHLY_LIMIT = '1';
db.exec("DELETE FROM used");
assert.equal(at('a', Date.UTC(2026, 11, 31, 20)), 204);
assert.equal(at('a', day), 429, 'still December in Pacific time');
assert.equal(at('a', day + 3600001), 204);
env.MONTHLY_LIMIT = '100';
env.DEVICE_DAILY_LIMIT = '2';
assert.equal(at('a', day + 3600002), 204);
assert.equal(at('a', day + 3600003), 429, 'device cap');
assert.equal(at('b', day + 3600004), 204);
assert.equal(at('c', day + 3600005), 204);
assert.equal(at('d', day + 3600006), 429, 'new device cap');
env.MONTHLY_LIMIT = '';
assert.equal(at('b', day + 3600007), 429, 'no limit set means no calls');
console.log('store checks passed');
