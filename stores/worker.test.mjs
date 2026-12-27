import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { generateKeyPairSync, sign } from 'node:crypto';
import worker, { handler, StoreQuota } from './worker.mjs';

const db = new DatabaseSync(':memory:');
const env = { MONTHLY_LIMIT: '3', DEVICE_DAILY_LIMIT: '30', DAILY_JOINS: '2', GOOGLE_PLACES_KEY: 'secret' };
const quota = new StoreQuota({ storage: { transactionSync: f => f(), sql: {
  exec(query, ...args) { const rows = db.prepare(query).all(...args); return { toArray: () => rows }; }
} } }, env);
env.QUOTA = { idFromName: () => 'stores', get: () => ({ fetch: (url, init) => quota.fetch(new Request(url, init)) }) };
const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });

// Google's documented response shapes.
let calls = [], reply;
global.fetch = async (url, init) => { calls.push({ url, ...init }); return reply(); };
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
