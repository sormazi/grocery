import { execFileSync } from 'node:child_process'
import { existsSync, readFileSync } from 'node:fs'

const eventName = process.env.GITHUB_EVENT_NAME ?? ''
const repository = process.env.GITHUB_REPOSITORY ?? ''
const prNumber = (process.env.PR_NUMBER ?? '').trim()
const headSha = (process.env.HEAD_SHA ?? '').trim() || git(['rev-parse', 'HEAD'])
const requestedBase = (process.env.BASE_SHA ?? '').trim()

const failures = []

function git(args, allowFailure = false) {
  try {
    return execFileSync('git', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim()
  } catch (error) {
    if (allowFailure) return ''
    throw error
  }
}

function hasCommit(sha) {
  if (!/^[0-9a-f]{7,40}$/i.test(sha) || /^0+$/.test(sha)) return false
  try {
    execFileSync('git', ['cat-file', '-e', `${sha}^{commit}`], { stdio: 'ignore' })
    return true
  } catch {
    return false
  }
}

let baseSha = hasCommit(requestedBase) ? requestedBase : ''
if (!baseSha) {
  const parent = git(['rev-parse', '--verify', `${headSha}^`], true)
  if (hasCommit(parent)) baseSha = parent
}

function changedFiles() {
  if (!baseSha) return []
  const out = git(['diff', '--name-only', `${baseSha}...${headSha}`], true)
    || git(['diff', '--name-only', baseSha, headSha], true)
  return out ? out.split('\n').filter(Boolean) : []
}

function commitMessages() {
  if (baseSha && hasCommit(baseSha)) {
    return git(['log', '--format=%B%x1e', `${baseSha}..${headSha}`], true)
      .split('\x1e')
      .map(message => message.trim())
      .filter(Boolean)
  }
  return [git(['log', '-1', '--format=%B', headSha], true)]
}

function showFile(rev, path) {
  if (!rev || !hasCommit(rev)) return ''
  try {
    return execFileSync('git', ['show', `${rev}:${path}`], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore']
    })
  } catch {
    return ''
  }
}

const changed = new Set(changedFiles())

const houseLog = 'Android/app/src/main/java/app/grocerylist/local/HouseLog.kt'
const journals = 'supabase/tests/journals.json'
const groceryItemsFunction = /create\s+(?:or\s+replace\s+)?function\s+public\.grocery_items\b[\s\S]*?\nend\s*\$\$;/i

function groceryItemsBody(sql) {
  const match = sql.match(groceryItemsFunction)
  return match ? match[0] : null
}

const replayChanges = []
if (changed.has(houseLog)) replayChanges.push('HouseLog.kt')
for (const file of changed) {
  if (!file.endsWith('.sql')) continue
  const before = groceryItemsBody(showFile(baseSha, file))
  const after = groceryItemsBody(showFile(headSha, file))
  if (before !== after && (before !== null || after !== null)) replayChanges.push(`${file} grocery_items`)
}
const replayUnchanged = commitMessages().some(message => /Replay-unchanged:\s*\S/.test(message))
if (replayChanges.length && !changed.has(journals) && !replayUnchanged) {
  failures.push(
    `replay changed (${replayChanges.join(', ')}) without ${journals} and no commit with "Replay-unchanged: <why>"`
  )
}

const fingerprintSources = [
  ['invites/worker.mjs', text => {
    const single = text.match(/const\s+fingerprint\s*=\s*['"]([^'"]+)['"]/)
    return hex64(single ? single[1] : text)
  }],
  ['relay/wrangler.jsonc', wranglerFingerprints],
  ['stores/wrangler.jsonc', wranglerFingerprints],
  ['supabase/functions/gmail/gmail.mjs', text => {
    const apps = text.match(/export\s+const\s+APPS\s*=\s*\[([\s\S]*?)\]/)
    return hex64(apps ? apps[1] : '')
  }]
]

function hex64(text) {
  return [...text.matchAll(/[0-9a-fA-F]{64}/g)].map(match => match[0].toLowerCase())
}

function wranglerFingerprints(text) {
  const signer = text.match(/"APK_SIGNER"\s*:\s*("[^"]*"|\[[^\]]*\])/)
  return hex64(signer ? signer[1] : '')
}

const fingerprints = new Map()
for (const [file, extract] of fingerprintSources) {
  const text = existsSync(file) ? readFileSync(file, 'utf8') : ''
  fingerprints.set(file, [...new Set(extract(text))].sort())
}
const expected = [...fingerprints.values()][0]
const mismatch = [...fingerprints.entries()].some(([, values]) =>
  values.length === 0 || JSON.stringify(values) !== JSON.stringify(expected)
)
if (mismatch) {
  failures.push(
    `the four app fingerprint copies differ: ` +
      [...fingerprints.entries()].map(([file, values]) => `${file}=${values.join(',') || 'none'}`).join('; ')
  )
}

for (const file of ['AGENTS.md', 'CLAUDE.md', 'UX.md']) {
  if (!existsSync(file)) continue
  const text = readFileSync(file, 'utf8')
  const lines = text.endsWith('\n') ? text.split('\n').length - 1 : text.split('\n').length
  if (lines > 150) failures.push(`${file} has ${lines} lines (limit 150)`)
}

function reviewMatches(body, sha) {
  const wanted = sha.toLowerCase()
  const pattern = /Review:\s*[^·\n]{1,80}?\s*·\s*([0-9a-fA-F]{7,40})\s*·\s*(?:pass|changes needed)\b/gi
  for (const match of body.matchAll(pattern)) {
    const commit = match[1].toLowerCase()
    if (commit.length >= 7 && wanted.startsWith(commit)) return true
  }
  return false
}

async function htmlReviewText() {
  const response = await fetch(`https://github.com/${repository}/pull/${prNumber}`, {
    headers: { 'User-Agent': 'grocery-ci' }
  })
  if (!response.ok) return null
  const html = await response.text()
  return html
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&middot;|&#183;/g, '·')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;|&#x27;/g, "'")
}

async function warnIfNoReviewLine() {
  if (eventName !== 'pull_request' || !repository || !prNumber) return
  try {
    let apiWorked = false
    for (let page = 1; page <= 10; page++) {
      const response = await fetch(
        `https://api.github.com/repos/${repository}/issues/${prNumber}/comments?per_page=100&page=${page}`,
        { headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'grocery-ci' } }
      )
      if (!response.ok) break
      apiWorked = true
      const comments = await response.json()
      if (comments.some(comment => typeof comment.body === 'string' && reviewMatches(comment.body, headSha))) {
        return
      }
      if (comments.length < 100) break
    }
    if (!apiWorked) {
      const pageText = await htmlReviewText()
      if (pageText === null) {
        console.log('::warning title=Review line::Could not check review line')
        return
      }
      if (reviewMatches(pageText, headSha)) return
    } else if (await htmlReviewText().then(text => text !== null && reviewMatches(text, headSha))) {
      return
    }
    console.log(`::warning title=Review line::No review line on newest commit ${headSha}`)
  } catch {
    console.log('::warning title=Review line::Could not check review line')
  }
}

await warnIfNoReviewLine()
if (failures.length) {
  for (const failure of failures) console.error(`::error title=contracts::${failure}`)
  process.exit(1)
}
console.log('contracts pass')
