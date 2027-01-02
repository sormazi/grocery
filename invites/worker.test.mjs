// Run with: node --test invites/worker.test.mjs
import test from 'node:test'
import assert from 'node:assert/strict'
import worker, { assetLinks } from './worker.mjs'

const code = '36b3e1ae-0229-4139-911d-65b1d4c43555', op = '9f1c0a52-7f0e-4c55-8a7e-2d1b6f0f3c11'
const env = {SUPABASE_URL:'https://db.example', SUPABASE_KEY:'public'}
const pixel = {'User-Agent':'Mozilla/5.0 (Linux; Android 16; Pixel 9)'}
const ask = (path, init, vars = env) => worker.fetch(new Request('https://invite.example'+path, init), vars)
const post = body => ask(`/grocery/join/${code}/list`, {method:'POST', body:typeof body === 'string' ? body : JSON.stringify(body)})
let calls, answer
test.beforeEach(() => {
  calls = []
  answer = () => Response.json({name:'home', revision:3, items:[]})
  globalThis.fetch = async (url, init) => { calls.push({url, ...init, body:JSON.parse(init.body)}); return answer() }
})

const page = async (vars = env, headers = pixel) => (await ask('/grocery/join/'+code, {headers}, vars)).text()
const meta = (text, name) => text.match(new RegExp(`property="og:${name}" content="([^"]*)"`))?.[1]

test('the invite says who and what, and the preview only what the owner chose', async () => {
  answer = () => Response.json({name:'friday party', from:'avi', group:true, people:3, left:2})
  const text = await page()
  assert.deepEqual([calls.length, calls[0].url, calls[0].body], [1, 'https://db.example/rest/v1/rpc/invite_card', {link:code}])
  assert.match(text, /avi invited you to<\/p>\n<h1 id="name">friday party</)
  assert.equal(meta(text,'title'), 'avi invited you to “friday party”')
  assert.equal(meta(text,'image'), 'https://invite.example/grocery/card.png')
  assert.equal(meta(text,'url'), 'https://invite.example/grocery/join/'+code)
  answer = () => Response.json({name:'friday party', from:'', group:true, people:1, left:2})
  assert.equal(meta(await page(),'title'), "you&#39;re invited to “friday party”")
  // A link from an app that never asked, and one for a single person.
  for (const quiet of [{name:'friday party', group:true, people:1}, {name:'friday party', group:false, people:1}]) {
    answer = () => Response.json(quiet)
    const head = (await page()).split('</head>')[0]
    assert.equal(meta(head,'title'), 'a shared grocery list')
    assert.doesNotMatch(head, /friday/)
  }
  const image = await ask('/grocery/card.png')
  assert.equal(image.headers.get('Content-Type'), 'image/png')
  assert.ok((await image.arrayBuffer()).byteLength < 100_000)
})
test('names cannot put anything else on the page', async () => {
  answer = () => Response.json({name:'<script>alert(1)</script>"', from:`"><img src=x onerror='x'>`, group:true, people:'<b>'})
  const text = await page()
  assert.doesNotMatch(text, /<img|<script>alert|<b>|onerror='/)
  assert.match(text, /data-people="0"/)
})
test('the page still opens when the invite cannot be looked up', async () => {
  for (const broken of [() => { throw Error('down') }, () => new Response('x',{status:404}), () => Response.json(null)]) {
    answer = broken
    const text = await page()
    assert.match(text, /<h1 id="name">shared list</)
    assert.equal(meta(text,'title'), 'a shared grocery list')
  }
  const answered = await ask('/grocery/join/'+code, {headers:pixel})
  const nonce = (await answered.text()).match(/<script nonce="([^"]+)"/)[1]
  assert.match(answered.headers.get('Content-Security-Policy'), new RegExp(`script-src 'nonce-${nonce}'`))
  for (const bad of ['/grocery/join/x', '/grocery/join/<script>', '/']) assert.equal((await ask(bad)).status, 404)
})
test('the app is only offered where there is one to get', async () => {
  const play = {...env, STORE_URL:'https://play.google.com/store/apps/details?id=app.grocerylist.local'}
  assert.match(await page(play), /id="pitch" hidden>.*<\/p><a class="go" [^>]+>get the app</)
  assert.match(await page(), /class="go" [^>]+>open in the wingding app</)
  for (const text of [await page(), await page(play, {})]) assert.doesNotMatch(text.split('<script nonce')[0], /id="pitch"/)
})
test('the button opens the app, or carries the invite through Play', async () => {
  const link = async (vars, headers = pixel) => (await (await ask('/grocery/join/'+code, {headers}, vars)).text()).match(/class="go" href="([^"]+)"/)?.[1]
  assert.match(await link(env), new RegExp(`^intent://join/${code}#Intent;scheme=grocerylist;package=app.grocerylist.local;`))
  assert.match(decodeURIComponent(await link(env)), new RegExp(`fallback_url=https://invite.example/grocery/join/${code}\\?app=missing;end$`))
  const play = await link({...env, STORE_URL:'https://play.google.com/store/apps/details?id=app.grocerylist.local'})
  const fallback = new URL(decodeURIComponent(play.match(/fallback_url=([^;]+);/)[1]))
  assert.equal(fallback.searchParams.get('referrer'), 'invite='+code)
  assert.equal(await link(env, {}), undefined, 'the app is only on Android')
})
test('passes on a look or a check, and nothing malformed', async () => {
  assert.deepEqual(await (await post({known:2})).json(), {name:'home', revision:3, items:[]})
  await post({item:'a', done:true, op, link:'other', extra:1})
  assert.deepEqual(calls.map(c => c.body), [{link:code, known:2}, {link:code, known:-1, item:'a', checked:true, change:op}])
  assert.equal(calls[0].headers.apikey, 'public')
  for (const bad of ['', 'x', {known:'1'}, {item:'a', done:'yes', op}, {item:'a', done:true}, {item:'x'.repeat(200), done:true, op}])
    assert.equal((await post(bad)).status, 400, JSON.stringify(bad))
  assert.equal(calls.length, 2)
  assert.equal((await ask(`/grocery/join/${code}/list`)).status, 405)
})
test('passes on a new item or its removal, one at a time', async () => {
  await post({item:op, name:'chips', op})
  await post({item:op, remove:true, op})
  assert.deepEqual(calls.map(c => c.body), [{link:code, known:-1, item:op, change:op, name:'chips'}, {link:code, known:-1, item:op, change:op, remove:true}])
  for (const bad of [{item:op, name:'', op}, {item:op, name:'x'.repeat(101), op}, {item:op, name:'a\nb', op}, {item:'a', name:'chips', op}, {item:op, name:'chips'},
    {item:op, name:'chips', done:true, op}, {item:op, name:'chips', remove:true, op}, {item:op, name:5, done:true, op}, {item:op, remove:'yes', op}, {item:op, op}])
    assert.equal((await post(bad)).status, 400, JSON.stringify(bad))
  assert.equal(calls.length, 2)
})
test('says why it failed', async () => {
  answer = () => Response.json(null)
  assert.equal((await post({})).status, 410)
  answer = () => Response.json({message:'too many changes'}, {status:400})
  assert.equal((await post({})).status, 429)
  answer = () => Response.json({message:'private detail'}, {status:500})
  assert.deepEqual([(await post({})).status, await (await post({})).text()], [502, ''])
  answer = () => { throw new Error('offline') }
  assert.equal((await post({})).status, 502)
})
test('flags are a static file cached for an hour', async () => {
  const res = await ask('/flags.json')
  assert.equal(res.status, 200)
  assert.equal(res.headers.get('Content-Type'), 'application/json; charset=utf-8')
  assert.equal(res.headers.get('Cache-Control'), 'public, max-age=3600')
  assert.deepEqual(await res.json(), {v:1, flags:{}})
  assert.equal(calls.length, 0)
  assert.equal((await ask('/flags.json', {method:'POST'})).status, 405)
})
test('shows only the code until the list is connected', async () => {
  const page = await ask('/grocery/join/'+code, {headers:pixel}, {})
  assert.ok((await page.text()).includes(code))
  assert.doesNotMatch(page.headers.get('Content-Security-Policy'), /script-src/)
  assert.equal((await ask(`/grocery/join/${code}/list`, {method:'POST', body:'{}'}, {})).status, 405)
})

const policy = {POLICY_OPERATOR:'Example <Name>', POLICY_EMAIL:'privacy@example.com', POLICY_DATE:'January 1, 2027'}
const pages = ['/grocery/privacy', '/grocery/delete-account']
test('the policy pages stay unpublished until every detail is set', async () => {
  for (const path of pages) {
    assert.equal((await ask(path)).status, 404)
    for (const name in policy) assert.equal((await ask(path, {}, {...policy, [name]:' '})).status, 404, name)
    const page = await ask(path, {}, policy), text = await page.text()
    assert.equal(page.status, 200)
    assert.equal(page.headers.get('X-Robots-Tag'), null)
    assert.doesNotMatch(page.headers.get('Content-Security-Policy'), /script-src/)
    assert.ok(text.includes('Example &#60;Name&#62;') && text.includes('mailto:privacy@example.com'))
    assert.doesNotMatch(text, /undefined|\[[A-Z ]+\]/)
    assert.equal(calls.length, 0)
  }
  assert.ok((await (await ask(pages[0], {}, policy)).text()).includes('Effective January 1, 2027'))
})
test('each policy page links to the other', async () => {
  for (const [i, path] of pages.entries()) assert.ok((await (await ask(path, {}, policy)).text()).includes(`href="${pages[1-i]}"`))
})
test('asset links take one fingerprint or a list, and refuse broken settings', async () => {
  const old = '961350159192dac2cf1c51a7d98958e156db7d7e569f2f71129891f7e98fa659'
  const newOne = 'b'.repeat(64), unknown = 'c'.repeat(64)
  const colon = hex => hex.toUpperCase().match(/../g).join(':')
  const certs = value => assetLinks(value)[0].target.sha256_cert_fingerprints
  assert.deepEqual(certs(old), [colon(old)])
  assert.deepEqual(certs([old]), [colon(old)])
  assert.deepEqual(certs([old, newOne]), [colon(old), colon(newOne)])
  assert.ok(certs([old, newOne]).includes(colon(newOne)))
  assert.ok(!certs([old]).includes(colon(unknown)), 'an unknown fingerprint is not accepted')
  assert.deepEqual(certs([]), [])
  assert.deepEqual(certs(''), [])
  assert.deepEqual(certs([old, 'broken']), [])
  assert.deepEqual(certs([old, 'g'.repeat(64)]), [])
  assert.deepEqual(await (await ask('/.well-known/assetlinks.json')).json(), assetLinks(old))
})
test('the new address and both app ids', async () => {
  const at = (path, vars = env, headers = pixel) => worker.fetch(new Request('https://getwingding.com'+path, {headers}), vars)
  assert.deepEqual(assetLinks().map(link => link.target.package_name), ['app.grocerylist.local', 'com.getwingding.app'])
  const text = await (await at('/join/'+code)).text()
  assert.match(text, new RegExp(`property="og:url" content="https://getwingding.com/join/${code}"`))
  const link = text.match(/class="go" href="([^"]+)"/)[1]
  assert.match(link, /package=app\.grocerylist\.local;/)
  assert.ok(decodeURIComponent(link).includes(`https://getwingding.com/join/${code}?app=missing;end`))
  const go = async id => (await (await at('/join/'+code, {...env, APP_ID:id})).text()).match(/package=([^;]+);/)[1]
  assert.equal(await go('com.getwingding.app'), 'com.getwingding.app')
  assert.equal(await go('com.other.app'), 'app.grocerylist.local', 'an id that is not ours is ignored')
  const posted = await worker.fetch(new Request(`https://getwingding.com/join/${code}/list`, {method:'POST', body:'{}'}), env)
  assert.equal(posted.status, 200)
  for (const path of ['/privacy', '/delete-account']) {
    assert.equal(await (await at(path, policy)).text(), await (await at('/grocery'+path, policy)).text())
    assert.equal((await at(path)).status, 404, 'unpublished there too')
  }
  const apple = await (await at('/.well-known/apple-app-site-association', {...env, APPLE_TEAM_ID:'ABCDE12345'})).json()
  assert.deepEqual(apple.applinks.details[0].appIDs, ['ABCDE12345.app.grocerylist.local', 'ABCDE12345.com.getwingding.app'])
})
test('invite pages stay out of search', async () => {
  assert.equal((await ask('/grocery/join/'+code)).headers.get('X-Robots-Tag'), 'noindex, nofollow')
})


test('guest names and claims are passed only when the Worker flag is on', async () => {
  const item = '11111111-1111-4111-8111-111111111111', guest = '22222222-2222-4222-8222-222222222222'
  const on = {...env, GUEST_NAMES:'on'}
  const send = (body, vars = on) => ask(`/grocery/join/${code}/list`, {method:'POST', body:JSON.stringify(body)}, vars)
  await send({item, op, person:guest, called:'  leo  ', claiming:true})
  await send({item, op:'33333333-3333-4333-8333-333333333333', person:guest, called:'leo', claiming:false, known:3})
  await send({known:4, person:guest, called:'leo'})
  assert.deepEqual(calls.map(c => c.body), [
    {link:code, known:-1, item, change:op, claiming:true, person:guest, called:'leo'},
    {link:code, known:3, item, change:'33333333-3333-4333-8333-333333333333', claiming:false, person:guest, called:'leo'},
    {link:code, known:4, person:guest, called:'leo'}
  ])
  calls.length = 0
  await post({item, op, done:true, person:guest, called:'leo', claiming:true})
  await post({known:2, person:guest, called:'leo'})
  assert.deepEqual(calls.map(c => c.body), [
    {link:code, known:-1, item, change:op, checked:true},
    {link:code, known:2}
  ])
})
test('guest names and claims are checked when the flag is on', async () => {
  const item = '11111111-1111-4111-8111-111111111111', guest = '22222222-2222-4222-8222-222222222222'
  const on = {...env, GUEST_NAMES:'on'}
  const send = body => ask(`/grocery/join/${code}/list`, {method:'POST', body:JSON.stringify(body)}, on)
  for (const bad of [
    {item, op, claiming:'yes', person:guest},
    {item, op, claiming:true, person:'not-a-uuid'},
    {item, op, claiming:true, person:guest, called:''},
    {item, op, claiming:true, person:guest, called:'   '},
    {item, op, claiming:true, person:guest, called:'x'.repeat(25)},
    {item, op, claiming:true, person:guest, called:'a/b'},
    {item, op, claiming:true, person:guest, called:'a:b'},
    {item, op, claiming:true, person:guest, called:'a@b'},
    {item, op, claiming:true, person:guest, called:'a\nb'},
    {item, op, claiming:true, person:guest, called:'a<b'},
    {item, op, claiming:true, person:guest, called:'a>b'},
    {item, op, claiming:true, person:guest, done:true}
  ]) assert.equal((await send(bad)).status, 400, JSON.stringify(bad))
  assert.equal(calls.length, 0)
})
test('guest names stay text, never HTML', async () => {
  const item = '11111111-1111-4111-8111-111111111111', guest = '22222222-2222-4222-8222-222222222222'
  answer = () => Response.json({name:'home', revision:1, items:[{id:item, name:'milk', done:false, by:{name:'leo & "co"'}}]})
  const res = await ask(`/grocery/join/${code}/list`, {method:'POST',
    body:JSON.stringify({known:1, person:guest, called:'leo & "co"'})}, {...env, GUEST_NAMES:'on'})
  assert.match(res.headers.get('Content-Type'), /^application\/json/)
  const text = await res.text()
  assert.ok(text.includes('leo & \\"co\\"'))
  assert.ok(!text.includes('&amp;') && !text.includes('&quot;'))
  assert.deepEqual(JSON.parse(text).items[0].by, {name:'leo & "co"'})
  assert.equal(calls[0].body.called, 'leo & "co"')
})
test('guest_names is on every list answer only when the flag is on', async () => {
  const item = '11111111-1111-4111-8111-111111111111'
  const kinds = [
    {ask:{known:-1},
      answer:{name:'home', revision:3, add:true, items:[{id:item, name:'milk', done:false, by:{name:'leo'}}]},
      off:{name:'home', revision:3, add:true, items:[{id:item, name:'milk', done:false}]}},
    {ask:{known:3}, answer:{name:'home', revision:3, add:true}, off:{name:'home', revision:3, add:true}},
    {ask:{item, op, done:true},
      answer:{name:'home', revision:4, add:true, items:[{id:item, name:'milk', done:true, by:{you:true}}]},
      off:{name:'home', revision:4, add:true, items:[{id:item, name:'milk', done:true}]}}
  ]
  const send = (body, vars) => ask(`/grocery/join/${code}/list`, {method:'POST', body:JSON.stringify(body)}, vars)
  for (const vars of [env, {...env, GUEST_NAMES:'off'}]) {
    for (const kind of kinds) {
      answer = () => Response.json(kind.answer)
      const body = await (await send(kind.ask, vars)).json()
      assert.deepEqual(body, kind.off, 'off keeps exactly the old fields')
      assert.ok(!Object.hasOwn(body, 'guest_names'))
      for (const i of body.items ?? []) assert.ok(!Object.hasOwn(i, 'by'))
    }
  }
  for (const kind of kinds) {
    answer = () => Response.json(kind.answer)
    const body = await (await send(kind.ask, {...env, GUEST_NAMES:'on'})).json()
    assert.deepEqual(body, {...kind.answer, guest_names:true})
    assert.equal(body.guest_names, true)
    for (const [i, itemOut] of (body.items ?? []).entries()) assert.deepEqual(itemOut.by, kind.answer.items[i].by)
  }
})

test('no one on the way may change a page or add a script to it', async () => {
  const set = {...env, POLICY_OPERATOR:'Someone', POLICY_EMAIL:'someone@example.com', POLICY_DATE:'January 1, 2027'}
  for (const path of ['/join/'+code, '/grocery/join/'+code, '/privacy', '/delete-account', '/join/nothing'])
    assert.match((await ask(path, {headers:pixel}, set)).headers.get('Cache-Control'), /no-store.*no-transform/, path)
})
