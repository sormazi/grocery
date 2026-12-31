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

const normalize = text => String(text).trim().toLowerCase().replace(/\s+/g, ' ')
const message = (text, extra = {}) => ({
  id: text, name: normalize(text), text, say: true, action: 'add', done: false, source: 'typed', ...extra
})
const say = (...rows) => ({ kind: 'list', rows })

test('a message reads as "maya: " and follows the text rule', async () => {
  const changes = [say(message('Ok, see you at 8!\nBring ICE'))]
  assert.equal(describe(changes, 'maya'), 'maya: Ok, see you at 8! Bring ICE')
  assert.equal(describe([say(message('Win\r\nnow'))], 'maya'), 'maya: Win now')
  assert.equal(describe([say(message('Pay me', { name: 'hello' }))], 'maya'), 'maya: hello')
  assert.equal(describe([say(message('Pay me', { name: 'hello', text: undefined }))], 'maya'), 'maya: hello')

  const w = world({ house:'h', list:'home', who:'maya', changes,
    devices:[{ token:'one', user:'a' }] })
  assert.equal((await w.run()).status, 204)
  assert.equal(JSON.parse(w.sent()[0].body).message.data.text, 'maya: Ok, see you at 8! Bring ICE')
})

test('several messages are oldest first and only the newest three are shown', () => {
  assert.equal(describe([
    say(message('first')), say(message('second')), say(message('third')), say(message('fourth'))
  ], 'maya'), 'maya: second\nmaya: third\nmaya: fourth')
  assert.equal(describe([say(message('second', { id: '2' }), message('first', { id: '1' }))], 'maya'),
    'maya: first\nmaya: second')
})

test('other changes follow on their own line; lone from and buy rows keep wording', () => {
  const change = { kind: 'list', rows: [
    message("I'll get the Milk", { id: 'm1' }),
    { id: 'milk', name: 'milk', action: 'add', source: 'typed', from: ['m1'] },
    { id: 'eggs', name: 'eggs', action: 'add', source: 'typed' }
  ] }
  assert.equal(describe([change], 'maya'), "maya: I'll get the Milk\nmaya added eggs")
  assert.equal(describe([change, { kind: 'undo' }], 'maya'),
    "maya: I'll get the Milk\nmaya added eggs, undid a purchase")
  assert.equal(describe([say({ id: 'milk', name: 'milk', action: 'add', source: 'typed', from: ['earlier'] })], 'maya'),
    'maya added milk')
  assert.equal(describe([{ kind: 'buy', rows: [{ id: 'milk', name: 'milk', from: ['earlier'] }] }], 'maya'),
    'maya bought milk')
  assert.equal(describe([
    say(message('make a list', { id: 'm1' })),
    { kind: 'buy', rows: [{ id: 'milk', name: 'milk', from: ['m1'] }] }
  ], 'maya'), 'maya: make a list')
})

test('other say rows and restored rows send nothing', () => {
  const others = say(
    { id: 'm1', name: 'see you at 9', action: 'edit', say: true, text: 'See you at 9', source: 'typed' },
    { id: 'm1', name: 'see you at 8', action: 'delete', say: true, source: 'typed' },
    { id: 'm1', name: 'reaction', action: 'react', say: true, emoji: '👍', source: 'typed' },
    { id: 'm2', name: 'check?', action: 'check', say: true, source: 'typed' }
  )
  assert.equal(describe([others], 'maya'), '')
  assert.equal(describe([say(message('old words', { source: 'restore' }))], 'maya'), '')
  assert.equal(describe([say({ id: 'milk', name: 'milk', action: 'add', source: 'restore' })], 'maya'), '')
})

test('changes from older apps keep today\'s wording', () => {
  assert.equal(describe([say({ id: 'milk', name: 'milk', action: 'add', source: 'typed', text: 'MILK' })], 'maya'),
    'maya added milk')
  assert.equal(describe([
    say({ id: 'milk', name: 'milk', action: 'add', source: 'typed' }),
    say({ id: 'milk', name: 'milk', action: 'check', source: 'typed' })
  ], 'maya'), 'maya checked off milk')
})

test('a message edited or deleted in the same sync uses the latest state', () => {
  const edited = [
    say(message('See you at 8', { id: 'm1' })),
    say({ id: 'm1', name: 'see you at 9', action: 'edit', say: true, text: 'See you at 9', source: 'typed' })
  ]
  assert.equal(describe(edited, 'maya'), 'maya: See you at 9')
  const noText = [
    say(message('Hello', { id: 'm2' })),
    say({ id: 'm2', name: 'hello all', action: 'edit', say: true, source: 'typed' })
  ]
  assert.equal(describe(noText, 'maya'), 'maya: hello all')
  const deleted = [
    say(message('oops wrong chat', { id: 'm3' })),
    say({ id: 'm3', name: 'oops wrong chat', action: 'delete', say: true, source: 'typed' })
  ]
  assert.equal(describe(deleted, 'maya'), '')
  assert.equal(describe([...deleted, say({ id: 'milk', name: 'milk', action: 'add', source: 'typed' })], 'maya'),
    'maya added milk')
})

test('drops the oldest message lines first when text is over 400', () => {
  const changes = [
    say(message('x'.repeat(200))),
    say(message('y'.repeat(200))),
    say(message('running late, start without me'))
  ]
  const text = describe(changes, 'maya')
  assert.equal(text, `maya: ${'y'.repeat(200)}\nmaya: running late, start without me`)
  assert.ok(text.length <= 400)
  const withSummary = describe([...changes, { kind: 'undo' }], 'maya')
  assert.ok(withSummary.includes('maya: running late, start without me'))
  assert.ok(withSummary.includes('maya undid a purchase'))
  assert.ok(withSummary.length <= 400)
  const longActor = 'a'.repeat(390)
  const onlyNewest = describe([say(message('hi'))], longActor)
  assert.equal(onlyNewest, `${longActor}: hi`)
  const over = describe([say(message('hi')), { kind: 'undo' }], longActor)
  assert.equal(over, `${longActor}: hi`)
})

test('cuts count UTF-16 characters and stay under FCM byte limits', () => {
  const family = '👨‍👩‍👧‍👦'
  const many = family.repeat(80)
  const changes = [say(message(many)), say(message(many)), say(message(many))]
  const text = describe(changes, 'maya')
  assert.ok(text.length <= 400)
  assert.ok(Buffer.byteLength(text, 'utf8') <= 4096)
  assert.ok(text.includes('…'))
  const marks = 'a' + '\u0301'.repeat(1999)
  const single = describe([say(message(marks))], 'maya')
  assert.ok(single.length <= 'maya: '.length + 200)
  assert.ok(single.endsWith('…'))
  assert.doesNotThrow(() => encodeURIComponent(single))
  assert.ok(Buffer.byteLength(single, 'utf8') <= 4096)
  const familyLine = describe([say(message('a'.repeat(188) + family + 'bb'))], 'maya')
  assert.equal(familyLine, `maya: ${'a'.repeat(188)}${family}…`)
  assert.equal(familyLine.length, 'maya: '.length + 200)
})

test('the whole notification stays within 400 characters', async () => {
  const changes = [say(message('x'.repeat(200))), say(message('y'.repeat(200))), say(message('z'.repeat(200)))]
  const text = describe(changes, 'maya')
  assert.ok(text.length <= 400)
  assert.ok(text.includes('maya: ' + 'z'.repeat(200)))
  const w = world({ house:'h', list:'home', who:'maya', changes, devices:[{ token:'one', user:'a' }] })
  assert.equal((await w.run()).status, 204)
  const sent = JSON.parse(w.sent()[0].body).message.data.text
  assert.ok(sent.length <= 400)
})
