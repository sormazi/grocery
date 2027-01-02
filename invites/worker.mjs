import card from './card.mjs'
import font from './font.mjs'
import { codePage, listPage } from './page.mjs'
import { policyPage } from './policy.mjs'

// Only publish the fingerprint of the existing pilot APK. Add the Play signer at release.
const fingerprint = '961350159192dac2cf1c51a7d98958e156db7d7e569f2f71129891f7e98fa659'
  .toUpperCase().match(/../g).join(':')
// The app under its first id, and under the one it gets before the Play launch. Both open invite links.
export const PACKAGES = ['app.grocerylist.local', 'com.getwingding.app']
const android = PACKAGES.map(name => ({
  relation: ['delegate_permission/common.handle_all_urls'],
  target: { namespace: 'android_app', package_name: name,
            sha256_cert_fingerprints: [fingerprint] }
}))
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

async function list(request, env, code) {
  let body
  try { body = JSON.parse((await request.text()).slice(0,1000)) } catch { return status(400) }
  const {known=-1, item=null, done=null, op=null, name=null, remove=false} = body ?? {}
  const change = item !== null
  // One change at a time: a check, a new item, or taking back an item.
  const kinds = [typeof done === 'boolean', typeof name === 'string' && /^[^\p{Cc}]{1,100}$/u.test(name) && uuid.test(item), remove === true]
  if (!Number.isSafeInteger(known) || change && !(typeof item === 'string' && item.length <= 100 && uuid.test(op)
    && kinds.filter(Boolean).length === 1 && [done, name, remove || null].filter(value => value !== null).length === 1)) return status(400)
  try {
    const answer = await rpc(env, 'grocery_guest',
      {link:code, known, ...change && {item, change:op, ...name !== null ? {name} : remove ? {remove} : {checked:done}}}, 10000)
    const result = await answer.json()
    if (!answer.ok) return status(result?.message === 'too many changes' ? 429 : 502)
    return result ? Response.json(result,{headers}) : status(410)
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
