// Run with node --test. Google and the database are stand-ins.
import test from 'node:test'
import assert from 'node:assert/strict'
import { generateKeyPairSync, createVerify } from 'node:crypto'
import { describe, handle } from '../functions/notify/notify.mjs'

const list = (...rows) => ({ kind:'list', rows: rows.map(([action, name, id = name]) => ({ action, name, id })) })

test('describes a sync in plain words', () => {
  assert.equal(describe([list(['add','milk'])]), 'added milk')
  assert.equal(describe([list(['add','milk'],['add','eggs'],['check','bread'])]), 'added milk and eggs, checked off bread')
  assert.equal(describe([list(...'abcdef'.split('').map(n => ['add', n]))]), 'added a, b, c and 3 more')
  assert.equal(describe([list(['check','milk']), { kind:'buy', rows:[{ id:'milk', name:'milk' }] }]), 'bought milk')
  assert.equal(describe([{ kind:'undo' }]), 'undid a purchase')
  assert.equal(describe([{ kind:'import' }]), 'copied in their personal list')
  assert.equal(describe([list(['add','x'.repeat(90)])]).length, 'added '.length + 40)
})

test('says nothing about changes that cancel out or are not the list', () => {
  assert.equal(describe([list(['add','milk']), list(['undo','milk'])]), '')
  assert.equal(describe([list(['check','milk'],['uncheck','milk'])]), '')
  assert.equal(describe([list(['add','mlk','1'],['edit','milk','1'])]), 'added milk')
  assert.equal(describe([{ kind:'stock' }, { kind:'feedback' }, list(['accept','milk'])]), '')
  assert.equal(describe(null), '')
})

const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048,
  privateKeyEncoding: { type:'pkcs8', format:'pem' }, publicKeyEncoding: { type:'spki', format:'pem' } })
const id = '0b6f4a52-7f0e-4c57-9a51-0d2f3a1b4c5d'
let account = 0
function world(work, fcm = () => 200, keys = { SUPABASE_SECRET_KEYS:'{"default":"sb_secret_x"}' }) {
  const calls = []
  const env = { SUPABASE_URL:'https://db', RETRY_MS: 0, ...keys, FCM_SERVICE_ACCOUNT: JSON.stringify({
    client_email:`robot${++account}`, private_key: privateKey, token_uri:'https://google/token', project_id:'p' }) }
  const send = async (url, options) => {
    calls.push({ url, ...options })
    if (url.includes('push_take')) return Response.json(work)
    if (url.includes('push_forget')) return new Response(null, { status: 204 })
    if (url === 'https://google/token') return Response.json({ access_token:'g', expires_in: 3600 })
    return new Response('{}', { status: fcm(JSON.parse(options.body).message.token, calls) })
  }
  const run = (body = { id }) => handle(new Request('https://f', { method:'POST', body: JSON.stringify(body) }), env, send)
  return { calls, env, run, sent: () => calls.filter(c => c.url.includes('messages:send')) }
}
const work = { house:'h', list:'home', who:'leo', changes:[list(['add','milk'])],
  devices:[{ token:'one', user:'a' }, { token:'two', user:'b' }] }

test('pushes to every device with a signed login', async () => {
  const w = world(work)
  assert.equal((await w.run()).status, 204)
  assert.deepEqual(w.sent().map(c => JSON.parse(c.body).message.data), [
    { user:'a', house:'h', list:'home', text:'leo added milk' }, { user:'b', house:'h', list:'home', text:'leo added milk' }])
  assert.equal(JSON.parse(w.sent()[0].body).message.android.priority, 'HIGH')
  const [head, claim, signature] = w.calls.find(c => c.url.endsWith('/token')).body.get('assertion').split('.')
  assert.ok(createVerify('RSA-SHA256').update(head + '.' + claim).verify(publicKey, signature, 'base64url'))
  const db = w.calls[0].headers
  assert.equal(db.apikey, 'sb_secret_x')
  assert.equal(db.Authorization, undefined)
})

test('works with the older service key', async () => {
  const w = world(work, undefined, { SUPABASE_SERVICE_ROLE_KEY:'old' })
  await w.run()
  assert.equal(w.calls[0].headers.Authorization, 'Bearer old')
})

test('forgets dead devices, retries busy ones and still reaches the rest', async () => {
  let tries = 0
  const w = world(work, token => token === 'one' ? 404 : ++tries === 1 ? 503 : 200)
  assert.equal((await w.run()).status, 204)
  assert.equal(tries, 2)
  assert.deepEqual(w.calls.filter(c => c.url.includes('forget')).map(c => JSON.parse(c.body)), [{ device:'one' }])
})

test('a used id, a bad id and a missing account send nothing', async () => {
  const used = world(null)
  assert.equal((await used.run()).status, 204)
  const bad = world(work)
  for (const body of [{}, null, { id:'x' }, { id: { a: 1 } }]) assert.equal((await bad.run(body)).status, 400)
  assert.equal(bad.calls.length, 0)
  const bare = world(work)
  delete bare.env.FCM_SERVICE_ACCOUNT
  assert.equal((await bare.run()).status, 502)
  assert.equal(bare.calls.length + used.sent().length, 0)
})
