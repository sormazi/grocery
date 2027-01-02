// Runs in the visitor's browser. Every request goes to this Worker, one at a time, so answers cannot overtake each other.
const script = String.raw`
const root=document.querySelector('main'),people=+root.dataset.people,$=id=>document.getElementById(id)
const code=root.dataset.code,key='unsaved-'+code,mineKey='added-'+code
// unsaved: item id to the one change waiting for it, {done}, {name} for a new item or {gone}. mine: items added here, which can be removed here.
let mine=[],adding=false,items=[],order=[],known=-1,unsaved={},busy=false,failed=false,ended=false,full=false,timer,active=Date.now()
try { unsaved=JSON.parse(localStorage.getItem(key))||{}; mine=JSON.parse(localStorage.getItem(mineKey))||[] } catch {}
const keep=()=>{ try { Object.keys(unsaved).length?localStorage.setItem(key,JSON.stringify(unsaved)):localStorage.removeItem(key); localStorage.setItem(mineKey,JSON.stringify(mine)) } catch {} }
const uuid=()=>{ const b=crypto.getRandomValues(new Uint8Array(16)); b[6]=b[6]&15|64; b[8]=b[8]&63|128
 return [...b].map((x,i)=>([4,6,8,10].includes(i)?'-':'')+x.toString(16).padStart(2,'0')).join('') }
const say=(id,text)=>{ if ($(id).textContent!==text) $(id).textContent=text }
const count=n=>n===1?'1 change':n+' changes'
const clean=text=>text.replace(/[\p{Cc}\s]+/gu,' ').trim().toLowerCase().slice(0,80).trim()
const change=(id,what)=>{ unsaved[id]={...what,op:uuid()}; active=Date.now(); keep(); draw(); sync() }
/** The list with this browser's own additions and removals already in it. */
const shown=()=>[...Object.entries(unsaved).filter(([id,c])=>c.name&&!items.some(i=>i.id===id)).map(([id,c])=>({id,name:c.name,done:false,waiting:true})).reverse(),
 ...items.filter(i=>!unsaved[i.id]?.gone)]

function row(item) {
 const li=document.createElement('li'),label=document.createElement('label'),box=document.createElement('input')
 const mark=document.createElement('span'),name=document.createElement('span'),note=document.createElement('small')
 const remove=document.createElement('button')
 li.id='i-'+item.id; box.type='checkbox'; mark.className='mark'; mark.ariaHidden='true'; name.className='name'
 box.onchange=()=>change(item.id,{done:box.checked})
 remove.type='button'; remove.className='remove'; remove.textContent='remove'
 remove.onclick=()=>{
  const text=name.textContent
  change(item.id,{gone:true})
  // Back in the box, so a typo is quick to fix and a slip is quick to undo.
  if (!$('new').value) $('new').value=text
  say('hint','removed '+text+'.'); $('new').focus()
 }
 label.append(box,mark,name,note); li.append(label,remove)
 return li
}
function draw() {
 const list=$('items'),all=shown(),seen=new Set(all.map(i=>i.id)),first=!order.length
 order=order.filter(id=>seen.has(id))
 // Checked items start at the bottom. After that nothing moves, so a tap never lands on the wrong row.
 const fresh=all.filter(i=>!order.includes(i.id)).sort((a,b)=>a.done-b.done).map(i=>i.id)
 order=first?fresh:[...fresh,...order]
 for (const li of [...list.children]) if (!seen.has(li.id.slice(2))) li.remove()
 const byId=Object.fromEntries(all.map(i=>[i.id,i]))
 let left=0
 order.forEach((id,at)=>{
  const item=byId[id],change=unsaved[id],done=change?.done??item.done
  const li=$('i-'+id)||row(item),[box,mark,name,note]=li.firstChild.children,remove=li.lastChild
  if (!first && !li.isConnected) li.className='new'
  if (list.children[at]!==li) list.insertBefore(li,list.children[at]||null)
  box.checked=done; box.disabled=full||!!item.waiting; mark.textContent=done?'[x]':'[ ]'
  if (name.textContent!==item.name) name.textContent=item.name
  note.textContent=change&&failed?'not saved yet':''
  remove.hidden=!adding||full||item.waiting||!mine.includes(id); remove.ariaLabel='remove '+item.name
  if (!done) left++
 })
 const waiting=Object.keys(unsaved).length
 say('status',full?'this link has reached its limit for today. join in the app to keep going.'
  :!all.length?adding?'nothing here yet. add the first item.':'nothing on this list yet. new items show up here.'
  :left?(people>1?people+' people · ':'')+left+' left to get':waiting?'all checked. saving…':'all done. everyone on the list can see it.')
 $('shared').hidden=!all.length; $('add').hidden=!adding||full; root.classList.toggle('adding',adding&&!full)
 // Offered once they have put something on the list, and only where there is an app to get.
 const offer=!!$('pitch')&&mine.some(id=>seen.has(id))
 root.classList.toggle('offer',offer); if ($('pitch')) $('pitch').hidden=!offer
 $('problem').hidden=!failed
 if (failed) say('why',waiting?"can't reach the list. "+count(waiting)+' will save when you are back online.'
  :"can't reach the list. this may be out of date.")
}
function end() {
 ended=true; clearTimeout(timer)
 const lost=Object.keys(unsaved).length
 unsaved={}; keep()
 document.title='link ended · wingding'
 say('name','this link has ended')
 say('status',(lost?count(lost)+' did not save. ':'')+'the link was turned off, ran out or was replaced.')
 $('ended').hidden=false
 for (const id of ['from','items','loading','shared','problem','join','bar','add']) if ($(id)) $(id).hidden=true
}
async function sync() {
 if (busy||ended) return
 busy=true; clearTimeout(timer)
 const [item,change]=Object.entries(unsaved)[0]||[]
 const ask=!change?{known}:{item,op:change.op,...change.name?{name:change.name}:change.gone?{remove:true}:{done:change.done}}
 let more=false
 try {
  const answer=await fetch('/grocery/join/'+code+'/list',{method:'POST',headers:{'Content-Type':'application/json'},
   body:JSON.stringify(ask),signal:AbortSignal.timeout(12000)})
  if (answer.status===410) return end()
  if (answer.status===429) { full=true; unsaved={}; keep(); draw(); return }
  if (!answer.ok) throw 0
  const list=await answer.json()
  failed=false
  if (change && unsaved[item]?.op===change.op) { delete unsaved[item]; keep() }
  if (list.revision!==known) active=Date.now()
  known=list.revision; adding=!!list.add
  if (list.items) items=list.items
  for (const id in unsaved) if (!unsaved[id].name && !items.some(i=>i.id===id)) { delete unsaved[id]; keep() }
  document.title=list.name+' · wingding'
  say('name',list.name); $('loading').hidden=true
  draw()
  more=Object.keys(unsaved).length>0
 } catch {
  failed=true
  if (known<0) { $('loading').hidden=true; say('status',''); $('problem').hidden=false; say('why',"can't load the list. check your connection, then try again.") }
  else draw()
 } finally {
  busy=false; $('retry').disabled=false; say('retry','try again')
  clearTimeout(timer)
  if (!ended && !document.hidden) timer=setTimeout(sync,more?0:Date.now()-active<300000?5000:20000)
 }
}
$('add').onsubmit=event=>{
 event.preventDefault()
 const names=[...new Set($('new').value.split(',').map(clean).filter(Boolean))].slice(0,20)
 const there=names.filter(n=>shown().some(i=>i.name===n&&!(unsaved[i.id]?.done??i.done)))
 const fresh=names.filter(n=>!there.includes(n)).map(name=>[uuid(),name])
 for (const [id,name] of fresh) { unsaved[id]={name,op:uuid()}; mine.push(id) }
 $('new').value=''; $('new').focus()
 say('hint',there.length?there.join(', ')+(there.length>1?' are':' is')+' already on the list.':'')
 if (!fresh.length) return
 active=Date.now(); keep(); draw(); sync()
 $('i-'+fresh[0][0]).scrollIntoView({block:'nearest'})
}
$('copy').onclick=async()=>{
 try { await navigator.clipboard.writeText(code); say('copy','copied') }
 catch { getSelection().selectAllChildren($('code')); say('copy','selected, now copy it') }
 setTimeout(()=>say('copy','copy code'),2500)
}
$('retry').onclick=()=>{ $('retry').disabled=true; say('retry','trying…'); sync() }
document.addEventListener('visibilitychange',()=>{ clearTimeout(timer); if (!document.hidden) { active=Date.now(); sync() } })
addEventListener('online',sync)
sync()
`
const style = `
@font-face{font-family:pixel;src:url(/grocery/font.woff2) format("woff2");font-display:swap}
*{box-sizing:border-box}[hidden]{display:none!important}
html{color-scheme:dark;background:#000}
body{margin:0;color:#fff;font:16px/1.5 ui-monospace,"Roboto Mono",Menlo,monospace;-webkit-text-size-adjust:100%}
main{max-width:34rem;min-height:100vh;min-height:100dvh;margin:auto;padding:28px 20px 0;display:flex;flex-direction:column}
h1{font:20px/1.5 pixel,ui-monospace,monospace;margin:0 0 10px;overflow-wrap:anywhere}
p{margin:0}.quiet{color:#b0b0b0;font-size:14px}
ul{list-style:none;margin:20px 0 0;padding:0}
li+li{border-top:1px solid #2a2a2a}
label{display:flex;align-items:center;gap:12px;min-height:52px;padding:8px 4px;cursor:pointer;touch-action:manipulation;-webkit-tap-highlight-color:#ffffff22}
li{display:flex;align-items:center}li label{flex:1;min-width:0}
input[type=checkbox]{position:absolute;opacity:0;width:1px;height:1px}
.mark{white-space:pre;flex:none}.name{flex:1;min-width:0;overflow-wrap:anywhere;transition:color .15s}
input:checked~.name{color:#b0b0b0;text-decoration:line-through}
small{color:#ff8a66;font-size:13px;flex:none}
label:focus-within:has(:focus-visible){outline:2px solid #fff;outline-offset:-2px;border-radius:8px}
.new{animation:in .2s ease-out}@keyframes in{from{opacity:0;transform:translateY(-8px)}}
#loading{margin-top:20px}#loading i{display:block;height:20px;margin:16px 4px 32px;background:#161616;border-radius:4px}#loading i:nth-child(2){width:62%}#loading i:nth-child(3){width:78%}
#shared{margin:16px 4px 0}
details{margin:12px 0 20px}summary{min-height:48px;display:flex;align-items:center;padding:0 4px;color:#b0b0b0;font-size:14px;cursor:pointer;list-style:none}
summary::-webkit-details-marker{display:none}summary::before{content:"> ";white-space:pre}details[open] summary::before{content:"v "}
.how{padding:0 4px 12px;font-size:14px;color:#ccc}#copy{width:100%;margin-top:12px}
code{display:block;user-select:all;-webkit-user-select:all;overflow-wrap:anywhere;border:1px solid #8a8a8a;border-radius:8px;padding:12px;font:inherit}
#bar{position:sticky;bottom:0;margin:auto -20px 0;padding:12px 20px max(16px,env(safe-area-inset-bottom));background:#000}
#add{display:flex;gap:8px}#new{flex:1;min-width:0;min-height:52px;padding:0 12px;border:1px solid #8a8a8a;border-radius:8px;background:#000;color:#fff;font:inherit}#new::placeholder{color:#b0b0b0;opacity:1}
#new:focus-visible{outline:2px solid #fff;outline-offset:2px}#add button{border:0;background:#ff8a66;color:#000}
#hint{min-height:0;font-size:14px;color:#ccc}#hint:not(:empty){margin-bottom:8px}
.remove{border:0;padding:0 4px 0 12px;color:#b0b0b0;font-size:14px}
.adding .go{margin-top:8px;min-height:48px;background:none;color:#ccc;font-size:14px}.adding .go::before{content:"> ";white-space:pre}
.offer #add button{background:none;border:1px solid #8a8a8a;color:#fff}.offer .go{background:#ff8a66;color:#000;font-size:16px;min-height:52px}.offer .go::before{content:none}
#pitch{margin-top:12px;font-size:14px;color:#ccc}
#problem{display:flex;align-items:center;gap:12px;margin-bottom:12px;padding:12px;background:#161616;border-radius:8px;font-size:14px}
#problem p{flex:1}
button{min-height:48px;padding:0 16px;flex:none;border:1px solid #8a8a8a;border-radius:8px;background:none;color:#fff;font:inherit;cursor:pointer}
button:disabled{color:#b0b0b0;border-color:#6a6a6a}
.go{display:flex;align-items:center;justify-content:center;min-height:52px;border-radius:8px;background:#ff8a66;color:#000;text-decoration:none;text-align:center;padding:8px 16px}
.go:active{background:#ffa88c}a:focus-visible,button:focus-visible,summary:focus-visible{outline:2px solid #fff;outline-offset:2px;border-radius:8px}
#missing{margin-bottom:12px;font-size:14px}
@media(prefers-reduced-motion:reduce){*{animation:none!important;transition:none!important}}
`
const safe = text => String(text).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`)
export const shell = (title, body, preview = {title:'a shared grocery list', description:'open it to see the list. no app needed.'}) => `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover"><meta name="theme-color" content="#000000">
<title>${title}</title><meta property="og:site_name" content="wingding"><meta property="og:type" content="website">
<meta property="og:title" content="${preview.title}"><meta property="og:description" content="${preview.description}">
${preview.url ? `<meta property="og:url" content="${preview.url}">
<meta property="og:image" content="${preview.image}"><meta property="og:image:width" content="1200"><meta property="og:image:height" content="630">
<meta property="og:image:alt" content="a list with one item checked off"><meta name="twitter:card" content="summary_large_image">
` : ''}<link rel="icon" href="data:,">
<style>${style}</style></head>${body}</html>`
const byCode = code => `<p class="how">in the wingding app, tap lists, then join with code, and paste this:</p><code id="code">${code}</code>`

/** Only a link whose owner chose what it says about them (invite.from) names the list to the chat app it is sent through. */
export const listPage = ({code, nonce, open, store, origin, invite, missing}) => shell('shared list · wingding', `<body><main data-code="${code}" data-people="${Number(invite?.people) || 0}">
${invite?.group ? `<p id="from" class="quiet">${invite.from ? safe(invite.from)+' invited you to' : "you're invited to"}</p>
` : ''}<h1 id="name">${invite ? safe(invite.name) : 'shared list'}</h1>
<p id="status" class="quiet" role="status">loading the list…</p>
<div id="loading" aria-hidden="true"><i></i><i></i><i></i></div>
<ul id="items" role="list" aria-labelledby="name"></ul>
<p id="shared" class="quiet" hidden>changes here show up for everyone on the list.</p>
<p id="ended" hidden style="margin-top:20px">ask the person who sent it for a new one. if you joined in the app, the list is there.</p>
<noscript><style>#loading,#status,#bar,#copy{display:none!important}</style><p>this page needs javascript to show the list. you can still join with the code below.</p></noscript>
<details id="join"><summary>join with a code instead</summary>${byCode(code)}<button id="copy" type="button" aria-live="polite">copy code</button></details>
<div id="bar"><div id="problem" role="alert" hidden><p id="why"></p><button id="retry" type="button">try again</button></div>
<p id="hint" role="status"></p>
<form id="add" hidden autocomplete="off"><input id="new" aria-label="add an item" placeholder="add an item" maxlength="500" enterkeyhint="done" autocapitalize="none"><button>add</button></form>
${missing ? `<p id="missing" class="quiet">the wingding app isn't on this phone. you can keep using the list here.</p>`
  : open ? `${store ? '<p id="pitch" hidden>know when the list changes, and keep your own lists.</p>' : ''}<a class="go" href="${open}">${store ? 'get the app' : 'open in the wingding app'}</a>` : ''}</div>
</main><script nonce="${nonce}">${script}</script></body>`, {
  url:`${origin}/grocery/join/${code}`, image:`${origin}/grocery/card.png`,
  title:invite?.from == null ? 'a shared grocery list' : safe(`${invite.from ? invite.from+' invited you' : "you're invited"} to “${invite.name}”`),
  description:invite?.group ? 'see the list and add to it. no app needed.' : 'open it to see the list. no app needed.'})

export const codePage = code => shell('list invitation · wingding', `<body><main><h1>shared list invite</h1>
<p class="quiet" style="margin-bottom:20px">join the list in the app with this code.</p>${byCode(code)}</main></body>`)
