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
const LONG_TOKEN = 't'.repeat(200)
const messageBytes = message => Buffer.byteLength(JSON.stringify({ message }), 'utf8')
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
  const w = world({ house:'h', list:'home', who:'maya', changes, devices:[{ token: LONG_TOKEN, user:'a' }] })
  assert.equal((await w.run()).status, 204)
  const sent = JSON.parse(w.sent()[0].body).message
  assert.ok(sent.data.text.length <= 400)
  assert.ok(messageBytes(sent) <= 3800)
})



test('adds apns for iPhones and keeps Android fields byte for byte', async () => {
  const before = Math.floor(Date.now() / 1000)
  const w = world(work)
  assert.equal((await w.run()).status, 204)
  const after = Math.floor(Date.now() / 1000)
  const sent = w.sent().map(c => JSON.parse(c.body).message)
  assert.equal(sent.length, 2)
  for (const [i, message] of sent.entries()) {
    const user = i === 0 ? 'a' : 'b', token = i === 0 ? 'one' : 'two'
    assert.equal(JSON.stringify({ token: message.token, android: message.android, data: message.data }),
      JSON.stringify({ token, android: { priority:'HIGH', ttl:'21600s' },
        data: { user, house:'h', list:'home', text:'leo added milk' } }))
    assert.deepEqual(Object.keys(message), ['token', 'android', 'data', 'apns'])
    assert.equal(Object.hasOwn(message, 'notification'), false)
    assert.equal(message.apns.headers['apns-push-type'], 'alert')
    assert.equal(message.apns.headers['apns-priority'], '10')
    assert.match(message.apns.headers['apns-expiration'], /^\d+$/)
    const expires = Number(message.apns.headers['apns-expiration'])
    assert.ok(expires >= before + 6 * 60 * 60 && expires <= after + 6 * 60 * 60)
    assert.deepEqual(message.apns.payload.aps,
      { alert: { title:'home', body:'leo added milk' }, sound:'default', 'thread-id':'h' })
  }
})

test('a list without a name uses Wingding for the iPhone title', async () => {
  for (const list of [null, undefined, '', '   ']) {
    const w = world({ ...work, list, devices: [{ token:'one', user:'a' }] })
    assert.equal((await w.run()).status, 204)
    const message = JSON.parse(w.sent()[0].body).message
    assert.equal(message.apns.payload.aps.alert.title, 'Wingding')
    assert.equal(message.apns.payload.aps['thread-id'], 'h')
    if (list !== undefined) assert.equal(message.data.list, list)
    else assert.equal(Object.hasOwn(message.data, 'list'), false)
  }
})

test('the longest emoji text stays under 3800 bytes in the whole message', async () => {
  const family = '👨‍👩‍👧‍👦'
  const changes = [
    say(message('a'.repeat(180) + family, { id:'m1' })),
    say(message('b'.repeat(180) + family, { id:'m2' })),
    say(message('c'.repeat(180) + family, { id:'m3' }))
  ]
  const text = describe(changes, 'maya')
  assert.ok(text.length <= 400 && text.length > 380)
  assert.ok(text.includes(family))
  const w = world({ house:'h', list:'home', who:'maya', changes, devices:[{ token: LONG_TOKEN, user:'a' }] })
  assert.equal((await w.run()).status, 204)
  const raw = w.sent()[0].body
  assert.ok(Buffer.byteLength(raw, 'utf8') <= 3800)
  const sent = JSON.parse(raw).message
  assert.equal(sent.data.text, text)
  assert.equal(sent.apns.payload.aps.alert.body, text)
  assert.ok(sent.apns.payload.aps.alert.body.includes(family))
  assert.ok(messageBytes(sent) <= 3800)
})

test('a missing Apple key leaves the iPhone token and still reaches Android', async () => {
  const devices = [{ token:'iphone-token', user:'a' }, { token:'android-token', user:'b' }]
  const w = world({ ...work, devices }, token => token === 'iphone-token' ? 401 : 200)
  const errors = [], original = console.error
  console.error = (...args) => errors.push(args.join(' '))
  let response
  try { response = await w.run() } finally { console.error = original }
  assert.equal(response.status, 502)
  assert.deepEqual(w.sent().map(c => JSON.parse(c.body).message.token), ['iphone-token', 'android-token'])
  assert.equal(w.calls.filter(c => c.url.includes('forget')).length, 0)
  const android = JSON.parse(w.sent()[1].body).message
  assert.equal(android.data.text, 'leo added milk')
  assert.equal(android.apns.payload.aps.alert.body, 'leo added milk')
  const logged = errors.join('\n')
  for (const word of ['iphone-token', 'android-token', 'milk', 'leo']) assert.ok(!logged.includes(word))
})

const sentFor = async (changes, who = 'maya', extra = {}) => {
  const w = world({ house:'h', list:'home', who, changes, devices:[{ token: LONG_TOKEN, user:'a' }], ...extra })
  assert.equal((await w.run()).status, 204)
  return JSON.parse(w.sent()[0].body).message
}

test('a message adds messages beside today\'s text and iPhone alert', async () => {
  const changes = [say(message('Ok, see you at 8!'))]
  const sent = await sentFor(changes)
  assert.deepEqual(JSON.parse(sent.data.messages), [{ who:'maya', text:'Ok, see you at 8!' }])
  assert.equal(Object.hasOwn(sent.data, 'changes'), false)
  assert.equal(sent.data.text, 'maya: Ok, see you at 8!')
  assert.deepEqual(sent.apns.payload.aps,
    { alert:{ title:'home', body:'maya: Ok, see you at 8!' }, sound:'default', 'thread-id':'h' })
  assert.ok(messageBytes(sent) <= 3800)
})

test('several messages go oldest first, newest three, with who cut at 40', async () => {
  const sent = await sentFor([
    say(message('first')), say(message('second')), say(message('third')), say(message('fourth'))
  ])
  assert.deepEqual(JSON.parse(sent.data.messages).map(({ text }) => text), ['second', 'third', 'fourth'])
  assert.ok(JSON.parse(sent.data.messages).every(({ who }) => who === 'maya'))
  const long = await sentFor([say(message('hi'))], 'm'.repeat(60))
  assert.deepEqual(JSON.parse(long.data.messages), [{ who:'m'.repeat(39) + '…', text:'hi' }])
  assert.ok(JSON.parse(long.data.messages)[0].who.length <= 40)
})

test('a message and an item in one sync split into messages and changes', async () => {
  const changes = [{ kind:'list', rows: [
    message("I'll get the Milk", { id:'m1' }),
    { id:'milk', name:'milk', action:'add', source:'typed', from:['m1'] },
    { id:'eggs', name:'eggs', action:'add', source:'typed' }
  ] }]
  const sent = await sentFor(changes)
  assert.deepEqual(JSON.parse(sent.data.messages), [{ who:'maya', text:"I'll get the Milk" }])
  assert.equal(sent.data.changes, 'maya added eggs')
  assert.equal(sent.data.text, "maya: I'll get the Milk\nmaya added eggs")
  assert.equal(sent.apns.payload.aps.alert.body, sent.data.text)
})

test('only an item leaves data exactly as today', async () => {
  const sent = await sentFor([list(['add', 'milk'])], 'leo')
  assert.equal(JSON.stringify(sent.data),
    JSON.stringify({ user:'a', house:'h', list:'home', text:'leo added milk' }))
})

test('an edit and a delete in the same sync reach messages', async () => {
  const changes = [
    say(message('See you at 8', { id:'m1' })),
    say({ id:'m1', name:'See you at 9', text:'See you at 9', action:'edit', say:true, source:'typed' }),
    say(message('oops wrong chat', { id:'m2' })),
    say({ id:'m2', name:'oops wrong chat', action:'delete', say:true, source:'typed' }),
    say(message('still here', { id:'m3' }))
  ]
  const sent = await sentFor(changes)
  assert.deepEqual(JSON.parse(sent.data.messages), [
    { who:'maya', text:'See you at 9' }, { who:'maya', text:'still here' }
  ])
  assert.equal(sent.data.text, 'maya: See you at 9\nmaya: still here')
})

test('size limit counts emoji, quotes and long Japanese in UTF-8 bytes', async () => {
  const family = '👨‍👩‍👧‍👦'
  const changes = [
    say(message(`"hi" ${family}`, { id:'m1' })),
    say(message('あ'.repeat(200), { id:'m2' })),
    say(message('"'.repeat(200), { id:'m3' }))
  ]
  const sent = await sentFor(changes)
  assert.ok(messageBytes(sent) <= 3800)
  const messages = JSON.parse(sent.data.messages)
  assert.ok(messages.length >= 1 && messages.length <= 3)
  assert.ok(messages.length > 0)
  for (const { text } of messages) assert.ok(text.length <= 200)
  const first = await sentFor([say(message(`"hi" ${family}`, { id:'m1' }))])
  assert.deepEqual(JSON.parse(first.data.messages), [{ who:'maya', text:`"hi" ${family}` }])
})

test('over 3800 bytes drops oldest messages first', async () => {
  const long = 'あ'.repeat(400)
  // Long actor text and the messages array push all three over the limit.
  const changes = [
    say(message('あ'.repeat(200), { id:'m1' })),
    say(message('い'.repeat(200), { id:'m2' })),
    say(message('う'.repeat(200), { id:'m3' }))
  ]
  const sent = await sentFor(changes, long)
  assert.ok(messageBytes(sent) <= 3800)
  const messages = JSON.parse(sent.data.messages)
  assert.equal(messages.length, 1)
  assert.equal(messages[0].text, 'う'.repeat(200))
  assert.equal(sent.data.text, describe(changes, long))
  // A short unicode-free set stays complete.
  const short = await sentFor([say(message('oldest')), say(message('middle')), say(message('newest'))])
  assert.deepEqual(JSON.parse(short.data.messages).map(({ text }) => text), ['oldest', 'middle', 'newest'])
})

test('over 3800 bytes shortens the last message before falling back', async () => {
  const changes = [say(
    message('い'.repeat(200), { id:'m1' }),
    { id:'milk', name:'milk', action:'add', source:'typed' }
  )]
  const actor = 'あ'.repeat(200)
  const sent = await sentFor(changes, actor)
  assert.ok(messageBytes(sent) <= 3800)
  const messages = JSON.parse(sent.data.messages)
  assert.equal(messages.length, 1)
  assert.equal(messages[0].who.length, 40)
  assert.ok(messages[0].text.length < 200 && messages[0].text.endsWith('…'))
  assert.ok(sent.data.text.length <= 400)
  assert.equal(sent.apns.payload.aps.alert.body, sent.data.text)

  const huge = 'あ'.repeat(500)
  const fallback = await sentFor(changes, huge)
  assert.ok(messageBytes(fallback) <= 3800)
  assert.equal(Object.hasOwn(fallback.data, 'messages'), false)
  assert.equal(Object.hasOwn(fallback.data, 'changes'), false)
  assert.equal(fallback.data.text, fallback.apns.payload.aps.alert.body)
})

test('Agent 6 case: long list, sender, Japanese messages and 163 character token fit 3800', async () => {
  const token = 'k'.repeat(163)
  const actor = 'あ'.repeat(40)
  const changes = [
    say(message('い'.repeat(200), { id:'m1' })),
    say(message('う'.repeat(200), { id:'m2' })),
    say(message('え'.repeat(200), { id:'m3' })),
    list(['add', 'お'.repeat(40)])
  ]
  const sent = await sentFor(changes, actor, { list:'お'.repeat(48), devices:[{ token, user:'a' }] })
  assert.equal(sent.token, token)
  assert.ok(messageBytes(sent) <= 3800)
  assert.equal(sent.data.text, describe(changes, actor))
  assert.equal(sent.apns.payload.aps.alert.title, 'お'.repeat(48))
  assert.equal(sent.apns.payload.aps.alert.body, sent.data.text)
})

test('Agent 6 case: 28 character sender, short list and 200 character token fit 3800', async () => {
  const actor = 'あ'.repeat(28)
  const changes = [
    say(message('い'.repeat(200), { id:'m1' })),
    say(message('う'.repeat(200), { id:'m2' })),
    say(message('え'.repeat(200), { id:'m3' }))
  ]
  const sent = await sentFor(changes, actor, { list:'お'.repeat(4) })
  assert.equal(sent.token, LONG_TOKEN)
  assert.ok(messageBytes(sent) <= 3800)
  assert.equal(sent.data.text, describe(changes, actor))
  assert.equal(sent.apns.payload.aps.alert.body, sent.data.text)
})

test('today\'s four fields stay under 3800 bytes at the longest list and Japanese text', async () => {
  const actor = 'あ'.repeat(64)
  const names = ['い', 'う', 'え', 'お'].map(letter => letter.repeat(40))
  const changes = [
    list(...names.map((name, i) => ['add', name, `a${i}`]), ...names.map((name, i) => ['check', name, `c${i}`]))
  ]
  const text = describe(changes, actor)
  assert.equal(text.length, 400)
  const sent = await sentFor(changes, actor, { list:'か'.repeat(48) })
  assert.equal(sent.token, LONG_TOKEN)
  assert.equal(sent.data.text, text)
  assert.equal(sent.apns.payload.aps.alert.body, text)
  assert.equal(sent.apns.payload.aps.alert.title, 'か'.repeat(48))
  assert.deepEqual(Object.keys(sent.data), ['user', 'house', 'list', 'text'])
  assert.ok(messageBytes(sent) <= 3800)
})

test('two devices with tokens of different lengths each fit 3800 bytes', async () => {
  const short = 's'.repeat(64)
  const long = 'l'.repeat(200)
  const actor = 'あ'.repeat(28)
  const changes = [
    say(message('い'.repeat(200), { id:'m1' })),
    say(message('う'.repeat(200), { id:'m2' })),
    say(message('え'.repeat(200), { id:'m3' }))
  ]
  const w = world({ house:'h', list:'お'.repeat(4), who:actor, changes,
    devices:[{ token:short, user:'a' }, { token:long, user:'b' }] })
  assert.equal((await w.run()).status, 204)
  const sent = w.sent().map(c => JSON.parse(c.body).message)
  assert.deepEqual(sent.map(m => m.token), [short, long])
  for (const message of sent) assert.ok(messageBytes(message) <= 3800)
  assert.equal(sent[0].data.text, sent[1].data.text)
  assert.equal(sent[0].apns.payload.aps.alert.title, sent[1].apns.payload.aps.alert.title)
  const count = message => message.data.messages ? JSON.parse(message.data.messages).length : 0
  assert.ok(count(sent[0]) >= count(sent[1]))
})
