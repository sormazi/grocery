// Run with node --test. Google, the phone and Supabase are stand-ins that sign with their own keys.
import test from 'node:test'
import assert from 'node:assert/strict'
import { handle, APPS } from '../functions/gmail/gmail.mjs'

const NOW = 1_798_000_000
const env = { SUPABASE_URL:'https://db', SUPABASE_SECRET_KEYS:'{"default":"sb_secret_x"}' }
const b64 = value => Buffer.from(value).toString('base64url')
const pair = name => crypto.subtle.generateKey(name === 'Ed25519' ? { name } : { name:'ECDSA', namedCurve:'P-256' }, true, ['sign', 'verify'])
const [google, phone, stranger] = await Promise.all([pair('Ed25519'), pair('P-256'), pair('Ed25519')])
const strangerPhone = await pair('P-256')
const jwk = key => crypto.subtle.exportKey('jwk', key.publicKey)
const sign = async (key, head, body) => {
  const unsigned = b64(JSON.stringify(head)) + '.' + b64(JSON.stringify(body))
  const how = head.alg === 'EdDSA' ? { name:'Ed25519' } : { name:'ECDSA', hash:'SHA-256' }
  return unsigned + '.' + b64(new Uint8Array(await crypto.subtle.sign(how, key.privateKey, Buffer.from(unsigned))))
}
const hash = async value => b64(new Uint8Array(await crypto.subtle.digest('SHA-256', Buffer.from(value))))
const originOf = app => 'origin:android:apk-key-hash:' + Buffer.from(app, 'hex').toString('base64').replaceAll('=', '')
const origin = originOf(APPS[0])

/** What Android hands the app. Each option breaks one thing. */
async function answer(nonce, { facts = {}, claims = {}, proof = {}, issuer = google, holder = phone, after = x => x, old = false, aud = origin } = {}) {
  const all = { email:'Sam@gmail.com', email_verified:true, hd:'', ...facts }
  const shown = Object.entries(all).map(([name, value]) => b64(JSON.stringify(['salt-' + name, name, value])))
  const issued = await sign(issuer, { alg:'EdDSA', typ:'dc+sd-jwt' }, { iss:'https://verifiablecredentials-pa.googleapis.com', vct:'UserInfoCredential',
    iat: NOW - 100, exp: NOW + 1000, cnf: { jwk: await jwk(phone) }, _sd: await Promise.all(shown.map(hash)), _sd_alg:'sha-256', ...claims })
  const signedPart = [issued, ...shown].join('~') + '~'
  const bound = await sign(holder, { alg:'ES256', typ:'kb+jwt' }, { iat: NOW, aud, nonce, sd_hash: await hash(signedPart), ...proof })
  const vp_token = { user_info_query: [after(signedPart) + bound] }
  return old ? { vp_token } : { protocol:'openid4vp-v1-unsigned', data: { vp_token } }
}
function world() {
  const used = new Set(), calls = []
  const send = async (url, options) => {
    calls.push({ url, ...options })
    if (url.endsWith('vc-public-jwks')) return Response.json({ keys: [await jwk(stranger2), await jwk(google)] })
    const body = JSON.parse(options.body)
    if (url.endsWith('gmail_nonce')) { const fresh = !used.has(body.value); used.add(body.value); return Response.json(fresh) }
    if (url.endsWith('generate_link')) return Response.json({ hashed_token:'one-time', verification_type:'signup' })
    return new Response(null, { status: 404 })
  }
  const ask = (body, at = NOW, vars = env, apps) => handle(new Request('https://f', { method:'POST', body: JSON.stringify(body) }), vars, send, at, apps)
  const nonce = async () => (await (await ask({})).json()).nonce
  return { ask, nonce, calls }
}
const stranger2 = await pair('Ed25519')
const quiet = async work => { const log = console.error; const said = []; console.error = (...x) => said.push(x.join(' ')); try { await work(said) } finally { console.error = log } }

test('a Gmail address that Google confirms signs in once', () => quiet(async said => {
  const { ask, nonce, calls } = world()
  const good = { answer: await answer(await nonce()) }
  const first = await ask(good)
  assert.equal(first.status, 200)
  assert.deepEqual(await first.json(), { email:'sam@gmail.com', token_hash:'one-time' })
  const made = calls.find(c => c.url.endsWith('generate_link'))
  assert.deepEqual(JSON.parse(made.body), { type:'magiclink', email:'sam@gmail.com' })
  assert.equal(made.headers.apikey, 'sb_secret_x')
  assert.equal(made.headers.Authorization, undefined)
  assert.equal((await ask(good)).status, 403, 'the same answer again')
  assert.deepEqual(said, ['gmail used'], 'no address in the log')
  assert.equal((await ask({ answer: await answer(await nonce(), { old: true }) })).status, 200, 'the format from before August 2026')
}))

test('refuses anything Google, this phone or this app did not make', () => quiet(async said => {
  const { ask, nonce, calls } = world()
  const swap = part => part.replace(b64(JSON.stringify(['salt-email', 'email', 'Sam@gmail.com'])), b64(JSON.stringify(['salt-email', 'email', 'eve@gmail.com'])))
  const bad = {
    signature: { issuer: stranger }, holder: { holder: strangerPhone }, contents: { after: swap },
    issuer: { claims: { iss:'https://evil' } }, type: { claims: { vct:'Other' } }, expired: { claims: { exp: NOW - 1000 } },
    audience: { proof: { aud:'origin:android:apk-key-hash:other' } }, 'holder time': { proof: { iat: NOW - 1000 } },
    nonce: { proof: { nonce:`${NOW + 100}.x.y` } }, claim: { claims: { _sd: [] } }
  }
  for (const [why, how] of Object.entries(bad)) {
    said.length = 0
    assert.equal((await ask({ answer: await answer(await nonce(), how) })).status, 403, why)
    assert.deepEqual(said, ['gmail ' + why])
  }
  for (const facts of [{ email:'sam@work.com' }, { email_verified:false }, { hd:'work.com' }, { email:'sam@gmail.com.evil.com' }, { email:'a@b@gmail.com' }])
    assert.equal((await ask({ answer: await answer(await nonce(), { facts }) })).status, 403, JSON.stringify(facts))
  const late = await nonce()
  assert.equal((await ask({ answer: await answer(late, { proof: { iat: NOW + 400 }}) }, NOW + 400)).status, 403, 'a request from too long ago')
  for (const junk of [{ answer: 1 }, { answer: {} }, { answer: { data: { vp_token: { user_info_query: ['a.b.c~d'] } } } }, { answer: { vp_token: { user_info_query: ['~'] } } }])
    assert.equal((await ask(junk)).status, 403, JSON.stringify(junk))
  assert.ok(!calls.some(c => c.url.endsWith('generate_link')), 'nobody was signed in')
}))

test('APPS takes one plain value or a list, and refuses unknown, empty or broken lists', () => quiet(async () => {
  const { ask, nonce } = world()
  const newApp = 'b'.repeat(64), unknown = 'c'.repeat(64)
  const attempt = async (apps, aud = origin) =>
    ask({ answer: await answer(await nonce(), { aud }) }, NOW, env, apps)
  assert.equal((await attempt(APPS[0])).status, 200, 'one plain value as today')
  assert.equal((await attempt(APPS)).status, 200, 'today\'s one-entry list')
  assert.equal((await attempt([APPS[0], newApp], originOf(newApp))).status, 200, 'new certificate in a two-entry list')
  assert.equal((await attempt([newApp], origin)).status, 403, 'unknown certificate is refused')
  assert.equal((await attempt([], origin)).status, 403, 'empty list refuses everyone')
  assert.equal((await attempt(APPS[0] + ',', origin)).status, 403, 'a broken entry refuses everyone')
  assert.equal((await attempt([APPS[0], 'bad'], origin)).status, 403, 'a broken entry in a list refuses everyone')
  assert.equal((await attempt([APPS[0], 'g'.repeat(64)], origin)).status, 403, 'a non-hex entry refuses everyone')
  assert.ok(originOf(unknown) !== originOf(newApp))
}))
test('answers for another server are not taken here, and a broken server is not a refusal', () => quiet(async () => {
  const { ask, nonce } = world()
  const other = { ...env, SUPABASE_SECRET_KEYS:'{"default":"sb_secret_y"}' }
  assert.equal((await ask({ answer: await answer(await nonce()) }, NOW, other)).status, 403)
  const down = await handle(new Request('https://f', { method:'POST', body: JSON.stringify({ answer: await answer(await nonce()) }) }), env,
    async () => new Response(null, { status: 500 }), NOW)
  assert.equal(down.status, 502)
  assert.equal((await handle(new Request('https://f'), env)).status, 405)
}))
