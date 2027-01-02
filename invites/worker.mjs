import card from './card.mjs'
import flags from './flags.json' with { type: 'json' }
import font from './font.mjs'
import { codePage, listPage } from './page.mjs'
import { policyPage } from './policy.mjs'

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

// Only publish the fingerprint of the existing pilot APK. Add the Play signer at release.
// One plain SHA-256 hex value or a list of them; today's setting stays one plain value.
const fingerprint = '961350159192dac2cf1c51a7d98958e156db7d7e569f2f71129891f7e98fa659'
// The app under its first id, and under the one it gets before the Play launch. Both open invite links.
export const PACKAGES = ['app.grocerylist.local', 'com.getwingding.app']
export function assetLinks(value = fingerprint) {
  const list = fingerprintList(value)
  return PACKAGES.map(name => ({
    relation: ['delegate_permission/common.handle_all_urls'],
    target: { namespace: 'android_app', package_name: name,
              sha256_cert_fingerprints: list.map(hex => hex.toUpperCase().match(/../g).join(':')) }
  }))
}
const android = assetLinks()
const headers = {
  // no-transform keeps Cloudflare from adding its own scripts to our pages. An invite link opens a list, so only our script runs there.
  'Cache-Control': 'no-store, no-transform',
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Robots-Tag': 'noindex, nofollow'
}
const html = (body, script) => new Response(body, {headers:{...headers, 'Content-Type':'text/html; charset=utf-8',
  'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; font-src 'self'; img-src data:; form-action 'none'; frame-ancestors 'none'; base-uri 'none'"
    + (script ? `; connect-src 'self'; script-src 'nonce-${script}'` : '')}})
const uuid = /^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/i
const status = code => new Response(null, {status:code, headers})

// Android opens the app when it is installed. Otherwise Play carries the invite through the install (see Referrer.kt).
// APP_ID says which of the two ids the button opens. Naming one keeps the code from other apps.
function openLink(code, link, store, app) {
  const id = PACKAGES.includes(app) ? app : PACKAGES[0]
  const fallback = store ? `${store}&referrer=${encodeURIComponent('invite='+code)}` : `${link}?app=missing`
  return `intent://join/${code}#Intent;scheme=grocerylist;package=${id};S.browser_fallback_url=${encodeURIComponent(fallback)};end`
    .replaceAll('&','&amp;')
}

const file = (data, type) => new Response(Uint8Array.from(atob(data), c => c.charCodeAt(0)),
  {headers:{'Content-Type':type, 'Cache-Control':'public, max-age=31536000, immutable'}})
const rpc = (env, name, body, wait) => fetch(`${env.SUPABASE_URL}/rest/v1/rpc/${name}`, {method:'POST', signal:AbortSignal.timeout(wait),
  headers:{apikey:env.SUPABASE_KEY, 'Content-Type':'application/json'}, body:JSON.stringify(body)})

/** Who sent the link and what it opens. The page works without it, so it never holds the page up for long. */
async function invite(env, code) {
  try {
    const answer = await rpc(env, 'invite_card', {link:code}, 2500)
    return answer.ok ? await answer.json() : null
  } catch { return null }
}

const guestNames = env => env?.GUEST_NAMES === 'on' || env?.GUEST_NAMES === true

async function list(request, env, code) {
  let body
  try { body = JSON.parse((await request.text()).slice(0,1000)) } catch { return status(400) }
  const {known=-1, item=null, done=null, op=null, name=null, remove=false, person=null, called=null, claiming=null} = body ?? {}
  const names = guestNames(env)
  const change = item !== null
  let guestId = null, guestName = null
  if (names) {
    if (person !== null && (typeof person !== 'string' || !uuid.test(person))) return status(400)
    if (called !== null) {
      if (typeof called !== 'string') return status(400)
      guestName = called.trim()
      if (!/^[^\p{Cc}/:@<>]{1,24}$/u.test(guestName)) return status(400)
    }
    if (claiming !== null && typeof claiming !== 'boolean') return status(400)
    guestId = person
  }
  // One change at a time: a check, a new item, taking one back, or claiming one through a group link.
  const kinds = [typeof done === 'boolean', typeof name === 'string' && /^[^\p{Cc}]{1,100}$/u.test(name) && uuid.test(item),
    remove === true, names && typeof claiming === 'boolean']
  if (!Number.isSafeInteger(known) || change && !(typeof item === 'string' && item.length <= 100 && uuid.test(op)
    && kinds.filter(Boolean).length === 1 && [done, name, remove || null, names ? claiming : null].filter(value => value !== null).length === 1)) return status(400)
  try {
    const args = {link:code, known, ...change && {item, change:op,
      ...name !== null ? {name} : remove ? {remove} : names && claiming !== null ? {claiming} : {checked:done}}}
    if (names) {
      if (guestId !== null) args.person = guestId
      if (guestName !== null) args.called = guestName
    }
    const answer = await rpc(env, 'grocery_guest', args, 10000)
    const result = await answer.json()
    if (!answer.ok) return status(result?.message === 'too many changes' ? 429 : 502)
    if (!result) return status(410)
    const {items, ...rest} = result
    return Response.json(names ? {...result, guest_names:true}
      : items ? {...rest, items:items.map(({by, ...item}) => item)} : result, {headers})
  } catch { return status(502) }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url), asked = url.pathname
    // getwingding.com/join/… and /privacy are the same pages as the older addresses under /grocery.
    const path = /^\/(join\/|privacy$|delete-account$)/.test(asked) ? '/grocery'+asked : asked
    const [, code, data] = path.match(/^\/grocery\/join\/([^/]+)(\/list)?$/) ?? []
    const live = env.SUPABASE_URL && env.SUPABASE_KEY
    if (data && live && uuid.test(code)) return request.method === 'POST' ? list(request,env,code) : status(405)
    if (!['GET','HEAD'].includes(request.method)) return new Response(null,{status:405})
    if (path === '/.well-known/assetlinks.json') return Response.json(android)
    if (path === '/flags.json') return new Response(JSON.stringify(flags), {headers:{...headers,
      'Cache-Control':'public, max-age=3600', 'Content-Type':'application/json; charset=utf-8'}})
    if (path === '/.well-known/apple-app-site-association' && /^[A-Z0-9]{10}$/.test(env.APPLE_TEAM_ID || '')) {
      return Response.json({applinks:{details:[{
        appIDs:PACKAGES.map(name => env.APPLE_TEAM_ID+'.'+name),
        components:[{'/':'/grocery/join/*'}, {'/':'/join/*'}]
      }]}})
    }
    if (path === '/grocery/font.woff2') return file(font, 'font/woff2')
    if (path === '/grocery/card.png') return file(card, 'image/png')
    const policy = policyPage(path, env)
    if (policy) {
      const page = html(policy)
      // Unlike invites, these are for anyone to find.
      page.headers.delete('X-Robots-Tag')
      return page
    }
    if (data || !uuid.test(code)) return new Response('invite unavailable',{status:404,headers})
    if (!live) return html(codePage(code))
    const nonce = crypto.randomUUID()
    const open = /Android/.test(request.headers.get('User-Agent')) ? openLink(code,url.origin+asked,env.STORE_URL,env.APP_ID) : ''
    return html(listPage({code, nonce, open, store:!!env.STORE_URL, origin:url.origin, link:url.origin+asked, invite:await invite(env,code),
      missing:url.searchParams.get('app') === 'missing'}), nonce)
  }
}
