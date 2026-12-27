// Turns one sync of a shared list into a push for every other member's phones.
const SCOPE = 'https://www.googleapis.com/auth/firebase.messaging'
const verbs = { add:'added', check:'checked off', uncheck:'unchecked', edit:'changed', delete:'removed', undo:'removed' }

const clip = (text, most) => {
  const letters = [...text]
  return letters.length > most ? letters.slice(0, most - 1).join('') + '…' : text
}

/** What a member did, such as "added milk and eggs, checked off bread". Empty when others needn't know. */
export function describe(changes) {
  const items = new Map()
  const notes = []
  for (const { kind, rows } of changes ?? []) {
    if (kind === 'import') notes.push('copied in their personal list')
    if (kind === 'undo') notes.push('undid a purchase')
    if (kind === 'buy') for (const { id, name } of rows ?? []) items.set(id, { verb:'bought', name })
    if (kind === 'list') for (const { id, name, action } of rows ?? []) {
      const verb = verbs[action]
      const before = items.get(id)?.verb
      if (!verb) continue
      // Cancelled out before anyone else saw it.
      if (verb === 'removed' && before === 'added' || verb === 'unchecked' && before === 'checked off') items.delete(id)
      else items.set(id, { verb: verb === 'changed' && before ? before : verb, name })
    }
  }
  const groups = new Map()
  for (const { verb, name } of items.values()) groups.set(verb, [...groups.get(verb) ?? [], clip(String(name ?? ''), 40)])
  return [...groups].map(([verb, names]) => {
    const shown = names.length > 4 ? [...names.slice(0, 3), `${names.length - 3} more`] : names
    const last = shown.pop()
    return `${verb} ${shown.length ? shown.join(', ') + ' and ' : ''}${last}`
  }).concat(new Set(notes).size ? [...new Set(notes)] : []).join(', ')
}

const base64url = bytes => btoa(String.fromCharCode(...new Uint8Array(bytes)))
  .replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')

let login = { until: 0 }
async function googleToken(account, send) {
  if (login.email === account.client_email && login.until > Date.now()) return login.token
  const encode = value => base64url(new TextEncoder().encode(JSON.stringify(value)))
  const now = Math.floor(Date.now() / 1000)
  const unsigned = encode({ alg:'RS256', typ:'JWT' }) + '.' +
    encode({ iss: account.client_email, scope: SCOPE, aud: account.token_uri, iat: now, exp: now + 3600 })
  const der = Uint8Array.from(atob(account.private_key.replace(/-----[^-]+-----|\s/g, '')), c => c.charCodeAt(0))
  const key = await crypto.subtle.importKey('pkcs8', der, { name:'RSASSA-PKCS1-v1_5', hash:'SHA-256' }, false, ['sign'])
  const signature = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(unsigned))
  const response = await send(account.token_uri, { method:'POST', body: new URLSearchParams({
    grant_type:'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: unsigned + '.' + base64url(signature) }) })
  if (!response.ok) throw new Error(`google sign-in ${response.status}`)
  const { access_token, expires_in } = await response.json()
  login = { email: account.client_email, token: access_token, until: Date.now() + (expires_in - 300) * 1000 }
  return access_token
}

function database(env, send) {
  const keys = JSON.parse(env.SUPABASE_SECRET_KEYS || '{}')
  const key = keys.default ?? Object.values(keys)[0]
  const headers = { 'Content-Type':'application/json', apikey: key ?? env.SUPABASE_SERVICE_ROLE_KEY }
  // Only the older key is a token. New keys are refused in this header.
  if (!key) headers.Authorization = 'Bearer ' + env.SUPABASE_SERVICE_ROLE_KEY
  return async (name, args) => {
    const response = await send(`${env.SUPABASE_URL}/rest/v1/rpc/${name}`, { method:'POST', headers, body: JSON.stringify(args) })
    if (!response.ok) throw new Error(`${name} ${response.status}`)
    const text = await response.text()
    return text ? JSON.parse(text) : null
  }
}

export async function handle(request, env, send = fetch) {
  if (request.method !== 'POST') return new Response(null, { status: 405 })
  const { id } = await request.json().catch(() => ({})) ?? {}
  if (!/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(id)) return new Response(null, { status: 400 })
  try {
    if (!env.FCM_SERVICE_ACCOUNT) throw new Error('FCM_SERVICE_ACCOUNT is not set')
    const account = JSON.parse(env.FCM_SERVICE_ACCOUNT)
    const rpc = database(env, send)
    const work = await rpc('push_take', { ticket: id })
    const what = describe(work?.changes)
    if (!what || !work.devices.length) return new Response(null, { status: 204 })
    const token = await googleToken(account, send)
    const text = clip(`${work.who || 'someone'} ${what}`, 400)
    const results = await Promise.allSettled(work.devices.map(async device => {
      const message = { token: device.token, android: { priority:'HIGH', ttl:'21600s' },
        data: { user: device.user, house: work.house, list: work.list, text } }
      const post = () => send(`https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`, {
        method:'POST', headers: { Authorization:'Bearer ' + token, 'Content-Type':'application/json' },
        body: JSON.stringify({ message }) })
      let response = await post()
      if (response.status === 429 || response.status >= 500) {
        await new Promise(resolve => setTimeout(resolve, env.RETRY_MS ?? 2000))
        response = await post()
      }
      // The app was uninstalled or its token was replaced.
      if (response.status === 404) await rpc('push_forget', { device: device.token })
      else if (!response.ok) throw new Error(`fcm ${response.status}`)
    }))
    const failed = results.filter(r => r.status === 'rejected')
    if (failed.length) throw new Error(`${failed.length} of ${results.length} failed, ${failed[0].reason.message}`)
    return new Response(null, { status: 204 })
  } catch (error) {
    console.error('notify', error.message) // Never logs items, names or tokens.
    return new Response(null, { status: 502 })
  }
}
