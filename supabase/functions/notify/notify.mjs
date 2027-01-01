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
const isHigh = code => code >= 0xD800 && code <= 0xDBFF
const isLow = code => code >= 0xDC00 && code <= 0xDFFF
const clipUtf16 = (text, most) => {
  const value = String(text ?? '')
  if (value.length <= most) return value
  let cut = Math.max(0, most - 1)
  let boundary = 0
  if (segmenter) {
    for (const part of segmenter.segment(value)) {
      const end = boundary + part.segment.length
      if (end > cut) break
      boundary = end
    }
  } else {
    for (const letter of value) {
      const end = boundary + letter.length
      if (end > cut) break
      boundary = end
    }
  }
  if (boundary > 0) cut = boundary
  if (cut > 0 && cut < value.length && isHigh(value.charCodeAt(cut - 1)) && isLow(value.charCodeAt(cut))) cut--
  return value.slice(0, cut) + '…'
}
const normalize = text => String(text ?? '').trim().toLowerCase().replace(/\s+/g, ' ')

const isRestored = row => row.source === 'restore'
const isMessage = row => row.say === true && (row.action ?? 'add') === 'add'
const fromIds = row => Array.isArray(row.from) ? row.from : row.from == null ? [] : [row.from]

function messageText(row) {
  const name = normalize(row.name)
  const text = typeof row.text === 'string' ? row.text : ''
  const shown = text.length > 0 && normalize(text) === name ? text : name
  return clipUtf16(shown.replace(lineBreaks, ' '), 200)
}

function compose(changes, who = '') {
  const actor = who || 'someone'
  const sameSyncMessages = new Set()
  for (const { kind, rows } of changes ?? []) {
    if (kind !== 'list') continue
    for (const row of rows ?? []) {
      if (row && isMessage(row)) sameSyncMessages.add(row.id)
    }
  }
  const messages = new Map()
  const order = []
  const seen = new Set()
  for (const { kind, rows } of changes ?? []) {
    if (kind !== 'list') continue
    const list = rows ?? []
    for (let i = list.length - 1; i >= 0; i--) {
      const row = list[i]
      if (!row || row.say !== true || isRestored(row)) continue
      const action = row.action ?? 'add'
      if (action === 'add') {
        if (seen.has(row.id)) continue
        seen.add(row.id)
        order.push(row.id)
        messages.set(row.id, { text: messageText(row) })
      } else if (action === 'edit') {
        const message = messages.get(row.id)
        if (message) message.text = messageText(row)
      } else if (action === 'delete') {
        messages.delete(row.id)
      }
    }
  }
  const items = new Map()
  const notes = []
  for (const { kind, rows } of changes ?? []) {
    if (kind === 'import') notes.push('copied in their personal list')
    if (kind === 'undo') notes.push('undid a purchase')
    if (kind === 'list') for (const row of rows ?? []) {
      if (!row || isRestored(row) || row.say === true || fromIds(row).some(id => sameSyncMessages.has(id))) continue
      const { id, name, action } = row
      const verb = verbs[action]
      const before = items.get(id)?.verb
      if (!verb) continue
      // Cancelled out before anyone else saw it.
      if (verb === 'removed' && before === 'added' || verb === 'unchecked' && before === 'checked off') items.delete(id)
      else items.set(id, { verb: verb === 'changed' && before ? before : verb, name })
    }
    if (kind === 'buy') for (const row of rows ?? []) {
      if (!row || isRestored(row) || row.say === true || fromIds(row).some(id => sameSyncMessages.has(id))) continue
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
  const messageEntries = order
    .map(id => messages.get(id))
    .filter(Boolean)
    .slice(-3)
    .map(message => ({ who: clipUtf16(actor, 40), text: message.text }))
  const messageLines = messageEntries.map(message => `${actor}: ${message.text}`)
  const summaryLine = summary ? (who ? `${who} ${summary}` : summary) : ''
  const changesLine = summaryLine ? clipUtf16(summaryLine, 400) : ''
  if (!messageLines.length) return { text: clipUtf16(summaryLine, 400), messages: [], changes: changesLine }
  let kept = messageLines.slice()
  const fits = lines => lines.join('\n').length <= 400
  while (kept.length > 1 && !fits(summaryLine ? [...kept, summaryLine] : kept)) kept.shift()
  let lines = summaryLine ? [...kept, summaryLine] : kept
  if (!fits(lines)) {
    lines = [kept[kept.length - 1]]
    if (lines[0].length > 400) lines[0] = clipUtf16(lines[0], 400)
  }
  return { text: lines.join('\n'), messages: messageEntries, changes: changesLine }
}

/** What a member did, such as "added milk and eggs, checked off bread", or messages and other changes on their own lines. */
export function describe(changes, who = '') {
  return compose(changes, who).text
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

const PUSH_BYTES = 3800
const utf8Bytes = value => new TextEncoder().encode(value).length

function pushData(base, parts, messageFor) {
  if (!parts.messages.length) return base
  const fits = data => utf8Bytes(JSON.stringify({ message: messageFor(data) })) <= PUSH_BYTES
  const build = list => {
    const data = { ...base, messages: JSON.stringify(list) }
    if (parts.changes) data.changes = parts.changes
    return data
  }
  let list = parts.messages.slice()
  let data = build(list)
  while (!fits(data)) {
    if (list.length > 1) {
      list = list.slice(1)
      data = build(list)
      continue
    }
    const last = list[0]
    for (let most = last.text.length - 1; most >= 1; most--) {
      const shorter = [{ who: last.who, text: clipUtf16(last.text, most) }]
      const attempt = build(shorter)
      if (fits(attempt)) return attempt
    }
    return base
  }
  return data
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
    const parts = compose(work?.changes, work?.who || 'someone')
    const what = parts.text
    if (!what || !work.devices.length) return new Response(null, { status: 204 })
    const token = await googleToken(account, send)
    const text = clipUtf16(what, 400)
    const title = typeof work.list === 'string' && work.list.trim() ? work.list : 'Wingding'
    const expiration = String(Math.floor(Date.now() / 1000) + 6 * 60 * 60)
    const android = { priority:'HIGH', ttl:'21600s' }
    const headers = { 'apns-push-type':'alert', 'apns-priority':'10', 'apns-expiration':expiration }
    const payload = { aps: { alert: { title, body: text }, sound:'default', 'thread-id':work.house } }
    const results = await Promise.allSettled(work.devices.map(async device => {
      const base = { user: device.user, house: work.house, list: work.list, text }
      const messageFor = data => ({ token: device.token, android, data, apns: { headers, payload } })
      const message = messageFor(pushData(base, parts, messageFor))
      const post = () => send(`https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`, {
        method:'POST', headers: { Authorization:'Bearer ' + token, 'Content-Type':'application/json' },
        body: JSON.stringify({ message }) })
      let response = await post()
      if (response.status === 429 || response.status >= 500) {
        await new Promise(resolve => setTimeout(resolve, env.RETRY_MS ?? 2000))
        response = await post()
      }
      // 404 UNREGISTERED includes an iPhone app removed or APNs token invalid. A missing APNs key
      // answers 401 THIRD_PARTY_AUTH_ERROR, so it is not forgotten and other phones still get theirs.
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
