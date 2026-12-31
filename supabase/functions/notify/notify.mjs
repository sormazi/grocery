// Turns one sync of a shared list into a push for every other member's phones.
const SCOPE = 'https://www.googleapis.com/auth/firebase.messaging'
const verbs = { add:'added', check:'checked off', uncheck:'unchecked', edit:'changed', delete:'removed', undo:'removed' }

const lineBreaks = /\r\n|[\r\n\u000B\u000C\u0085]/g
const clip = (text, most) => {
  const letters = [...text]
  return letters.length > most ? letters.slice(0, most - 1).join('') + '…' : text
}
const segmenter = typeof Intl !== 'undefined' && Intl.Segmenter
  ? new Intl.Segmenter(undefined, { granularity: 'grapheme' }) : null
const clipLetters = (text, most) => {
  const value = String(text ?? '')
  const letters = segmenter ? Array.from(segmenter.segment(value), part => part.segment) : [...value]
  return letters.length > most ? letters.slice(0, most - 1).join('') + '…' : value
}
const normalize = text => String(text ?? '').trim().toLowerCase().replace(/\s+/g, ' ')

const isRestored = row => row.source === 'restore'
const isFrom = row => row.from !== undefined && row.from !== null
const isMessage = row => row.say === true && (row.action ?? 'add') === 'add'

function messageText(row) {
  const name = normalize(row.name)
  const text = typeof row.text === 'string' ? row.text : ''
  const shown = text.length > 0 && normalize(text) === name ? text : name
  return clipLetters(shown.replace(lineBreaks, ' '), 200)
}

/** What a member did, such as "added milk and eggs, checked off bread", or messages and other changes on their own lines. */
export function describe(changes, who = '') {
  const actor = who || 'someone'
  const messages = []
  const items = new Map()
  const notes = []
  for (const { kind, rows } of changes ?? []) {
    if (kind === 'import') notes.push('copied in their personal list')
    if (kind === 'undo') notes.push('undid a purchase')
    if (kind === 'list') {
      const list = rows ?? []
      for (let i = list.length - 1; i >= 0; i--) {
        const row = list[i]
        if (row && !isRestored(row) && isMessage(row)) messages.push(messageText(row))
      }
      for (const row of list) {
        if (!row || isRestored(row) || row.say === true || isFrom(row)) continue
        const { id, name, action } = row
        const verb = verbs[action]
        const before = items.get(id)?.verb
        if (!verb) continue
        // Cancelled out before anyone else saw it.
        if (verb === 'removed' && before === 'added' || verb === 'unchecked' && before === 'checked off') items.delete(id)
        else items.set(id, { verb: verb === 'changed' && before ? before : verb, name })
      }
    }
    if (kind === 'buy') for (const row of rows ?? []) {
      if (!row || isRestored(row) || row.say === true || isFrom(row)) continue
      const { id, name } = row
      items.set(id, { verb:'bought', name })
    }
  }
  const groups = new Map()
  for (const { verb, name } of items.values()) groups.set(verb, [...groups.get(verb) ?? [], clip(String(name ?? ''), 40)])
  const summary = [...groups].map(([verb, names]) => {
    const shown = names.length > 4 ? [...names.slice(0, 3), `${names.length - 3} more`] : names
    const last = shown.pop()
    return `${verb} ${shown.length ? shown.join(', ') + ' and ' : ''}${last}`
  }).concat(new Set(notes).size ? [...new Set(notes)] : []).join(', ')
  const lines = messages.slice(-3).map(text => `${actor}: ${text}`)
  if (summary) lines.push(who ? `${who} ${summary}` : summary)
  return clipLetters(lines.join('\n'), 400)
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
    const what = describe(work?.changes, work?.who || 'someone')
    if (!what || !work.devices.length) return new Response(null, { status: 204 })
    const token = await googleToken(account, send)
    const text = clipLetters(what, 400)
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
