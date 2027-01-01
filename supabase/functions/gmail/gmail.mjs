// Signs someone in with a Gmail address that Google confirms on their phone, instead of a code by email.
// https://developer.android.com/identity/digital-credentials/email-verification
const ISSUER = 'https://verifiablecredentials-pa.googleapis.com'
const KEYS = ISSUER + '/.well-known/vc-public-jwks'
// Who the answer was made for: the app, by the certificate it is signed with. Add the Play signer at release, as in invites/worker.mjs.
export const APPS = ['961350159192dac2cf1c51a7d98958e156db7d7e569f2f71129891f7e98fa659']
const HEX = /^[0-9a-f]{64}$/i
function fingerprintList(value) {
  let items
  if (Array.isArray(value)) items = value
  else if (typeof value === 'string') {
    const text = value.trim()
    if (!text) return []
    if (text.startsWith('[')) {
      try { items = JSON.parse(text) } catch { return [] }
    } else if (text.includes(',')) items = text.split(',').map(part => part.trim())
    else items = [text]
  } else return []
  if (!Array.isArray(items) || !items.length) return []
  if (!items.every(item => typeof item === 'string' && HEX.test(item))) return []
  return items.map(item => item.toLowerCase())
}
export function audiencesFor(apps = APPS) {
  return fingerprintList(apps).flatMap(app => {
    const print = Uint8Array.from(app.match(/../g), pair => parseInt(pair, 16))
    return [base64(print), base64url(print)].map(hash => 'origin:android:apk-key-hash:' + hash)
  })
}
const LIFE = 5 * 60, SKEW = 60

const text = new TextEncoder()
const base64 = bytes => btoa(String.fromCharCode(...new Uint8Array(bytes))).replaceAll('=', '')
const base64url = bytes => base64(bytes).replaceAll('+', '-').replaceAll('/', '_')
const bytes = value => Uint8Array.from(atob(value.replaceAll('-', '+').replaceAll('_', '/')), c => c.charCodeAt(0))
const json = value => JSON.parse(new TextDecoder().decode(bytes(value)))
const sha256 = async value => base64url(await crypto.subtle.digest('SHA-256', text.encode(value)))

class Refused extends Error {}
const must = (fact, why) => { if (!fact) throw new Refused(why) }

function secret(env) {
  const keys = JSON.parse(env.SUPABASE_SECRET_KEYS || '{}')
  return keys.default ?? Object.values(keys)[0] ?? env.SUPABASE_SERVICE_ROLE_KEY
}
async function server(env, send, path, body) {
  const key = secret(env), headers = { 'Content-Type':'application/json', apikey: key }
  // Only the older key is a token. New keys are refused in this header.
  if (!key.startsWith('sb_')) headers.Authorization = 'Bearer ' + key
  const response = await send(env.SUPABASE_URL + path, { method:'POST', headers, body: JSON.stringify(body) })
  if (!response.ok) throw new Error(`${path} ${response.status}`)
  return response.json()
}

/** Signed with the server's own key, so a request it did not make, or an old one, is recognised without storing it. */
async function stamp(env, value) {
  const key = await crypto.subtle.importKey('raw', text.encode('grocery gmail ' + secret(env)), { name:'HMAC', hash:'SHA-256' }, false, ['sign'])
  return base64url(await crypto.subtle.sign('HMAC', key, text.encode(value)))
}
async function newNonce(env, now) {
  const value = `${now + LIFE}.${base64url(crypto.getRandomValues(new Uint8Array(16)))}`
  return `${value}.${await stamp(env, value)}`
}
async function ours(env, nonce, now) {
  const [until, random, mark] = nonce.split('.')
  return Number(until) >= now && mark === await stamp(env, `${until}.${random}`)
}

async function signed(jwt, jwk, algorithms) {
  const [head, body, signature, more] = jwt.split('.')
  must(signature && more === undefined, 'not a token')
  const { alg } = json(head)
  must(algorithms.includes(alg), 'algorithm')
  const [kind, how] = alg === 'EdDSA' ? [{ name:'Ed25519' }, { name:'Ed25519' }]
    : [{ name:'ECDSA', namedCurve:'P-256' }, { name:'ECDSA', hash:'SHA-256' }]
  const { kty, crv, x, y } = jwk
  const key = await crypto.subtle.importKey('jwk', y ? { kty, crv, x, y } : { kty, crv, x }, kind, false, ['verify'])
  return crypto.subtle.verify(how, key, bytes(signature), text.encode(`${head}.${body}`))
}

/** The address in Google's answer. Throws unless Google signed it, for this phone, this app and this request. */
export async function verifiedEmail(answer, now, send, isOurs, apps = APPS) {
  const audiences = audiencesFor(apps)
  const vp = (answer?.data ?? answer)?.vp_token?.user_info_query
  const token = Array.isArray(vp) ? vp[0] : vp
  must(typeof token === 'string' && token.length < 20000, 'no credential')
  const parts = token.split('~'), holder = parts.pop(), [issued, ...shown] = parts
  must(holder && issued, 'no holder')

  const claims = json(issued.split('.')[1])
  must(claims.iss === ISSUER, 'issuer')
  must(claims.vct === 'UserInfoCredential', 'type')
  must(claims.exp > now - SKEW && !(claims.nbf > now + SKEW), 'expired')
  const response = await send(KEYS)
  if (!response.ok) throw new Error(`keys ${response.status}`)
  const { keys } = await response.json()
  // Google's keys carry no id, so each is tried.
  const checks = await Promise.all(keys.map(key => signed(issued, key, [key.crv === 'P-256' ? 'ES256' : 'EdDSA']).catch(() => false)))
  must(checks.some(Boolean), 'signature')

  // Proof that it comes from the phone it was issued to, and was made for this request.
  must(claims.cnf?.jwk && await signed(holder, claims.cnf.jwk, ['ES256', 'EdDSA']), 'holder')
  must(json(holder.split('.')[0]).typ === 'kb+jwt', 'holder type')
  const proof = json(holder.split('.')[1])
  must(audiences.includes(proof.aud), 'audience')
  must(proof.iat > now - LIFE - SKEW && proof.iat < now + SKEW, 'holder time')
  must(typeof proof.nonce === 'string' && await isOurs(proof.nonce), 'nonce')
  must((claims._sd_alg ?? 'sha-256') === 'sha-256', 'hash')
  must(proof.sd_hash === await sha256(parts.join('~') + '~'), 'contents')

  const facts = { ...claims }
  for (const part of shown) {
    must(claims._sd?.includes(await sha256(part)), 'claim')
    const [, name, value] = json(part)
    must(typeof name === 'string' && !(name in facts), 'claim name')
    facts[name] = value
  }
  // Google only vouches for an address today when it runs the mailbox. Anyone else gets a code by email.
  must(facts.email_verified === true && !facts.hd && /^[^\s@]+@(gmail|googlemail)\.com$/i.test(facts.email), 'address')
  return { email: facts.email.toLowerCase(), nonce: proof.nonce }
}

const reply = (body, status = 200) => Response.json(body, { status, headers: { 'Cache-Control':'no-store' } })

/** Without an answer it hands out a request number. With one it returns a token that /auth/v1/verify takes once. */
export async function handle(request, env, send = fetch, now = Math.floor(Date.now() / 1000), apps = APPS) {
  if (request.method !== 'POST') return new Response(null, { status: 405 })
  const raw = await request.text()
  if (raw.length > 30000) return new Response(null, { status: 413 })
  try {
    let body
    try { body = JSON.parse(raw || '{}') } catch { throw new Refused('not json') }
    if (!body?.answer) return reply({ nonce: await newNonce(env, now) })
    let found
    try { found = await verifiedEmail(body.answer, now, send, nonce => ours(env, nonce, now), apps) }
    // Anything that can't be read is refused like anything that isn't right.
    catch (error) { throw error instanceof SyntaxError || error instanceof TypeError || error instanceof DOMException ? new Refused('unreadable') : error }
    must(await server(env, send, '/rest/v1/rpc/gmail_nonce', { value: found.nonce }) === true, 'used')
    const link = await server(env, send, '/auth/v1/admin/generate_link', { type:'magiclink', email: found.email })
    return reply({ email: found.email, token_hash: link.hashed_token ?? link.properties?.hashed_token })
  } catch (error) {
    console.error('gmail', error.message) // Never logs addresses or tokens.
    return error instanceof Refused ? reply({ message:'gmail not confirmed' }, 403) : new Response(null, { status: 502 })
  }
}
