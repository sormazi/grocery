// Run with: node --test invites/page.test.mjs
import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { webcrypto } from 'node:crypto'
import { listPage } from './page.mjs'

const code='36b3e1ae-0229-4139-911d-65b1d4c43555'
const other='46b3e1ae-0229-4139-911d-65b1d4c43555'
const settle=async()=>{ for(let i=0;i<12;i++) await new Promise(r=>setImmediate(r)) }

class Element {
 constructor(tag,doc) {
  this.tagName=tag.toUpperCase(); this.doc=doc; this.children=[]; this.parent=null
  this.attrs={}; this.id=''; this.className=''; this.dataset={}; this.hidden=false; this.disabled=false
  this.value=''; this.own=''; this.checked=false
 }
 get textContent(){ return this.own+this.children.map(c=>c.textContent).join('') }
 set textContent(v){ for(const c of this.children)c.parent=null; this.children=[]; this.own=String(v) }
 set innerHTML(v){ throw Error('HTML must not be used') }
 get firstChild(){ return this.children[0]??null }
 get lastChild(){ return this.children.at(-1)??null }
 get isConnected(){ return this===this.doc.root || !!this.parent?.isConnected }
 append(...els){ for(const e of els){ if(e.parent)e.remove(); e.parent=this; this.children.push(e) } }
 insertBefore(e,ref){
  if(!ref)return this.append(e)
  if(e.parent)e.remove()
  this.children.splice(this.children.indexOf(ref),0,e); e.parent=this
 }
 remove(){ if(this.parent){ this.parent.children=this.parent.children.filter(c=>c!==this); this.parent=null } }
 get classList(){
  const el=this
  const set=()=>new Set(el.className.split(/\s+/).filter(Boolean))
  return {
   toggle(c,force){ const s=set(),on=force??!s.has(c); if(on)s.add(c);else s.delete(c);el.className=[...s].join(' ');return on },
   contains(c){return set().has(c)}
  }
 }
 setAttribute(k,v){this.attrs[k]=String(v)}
 getAttribute(k){return this.attrs[k]??null}
 all(){return this.children.flatMap(c=>[c,...c.all()])}
 querySelector(s){
  return this.all().find(e=>s.startsWith('.')?e.classList.contains(s.slice(1)):s.startsWith('#')?e.id===s.slice(1):e.tagName===s.toUpperCase())??null
 }
 contains(e){return e===this||this.all().includes(e)}
 focus(){this.doc.activeElement=this}
 showModal(){this.open=true}
 close(){this.open=false}
 scrollIntoView(){}
 click(){
  if(this.disabled||this.hidden)return
  this.focus()
  if(this.tagName==='INPUT'&&this.type==='checkbox'){this.checked=!this.checked;this.onchange?.({target:this});return}
  this.onclick?.({preventDefault(){}})
 }
}

async function open({enabled=true,add=true,storage=new Map(),link=code,items,legacy=false}={}) {
 const doc={addEventListener(){},hidden:false,title:''}
 const make=tag=>new Element(tag,doc)
 doc.root=make('main');doc.body=make('body');doc.activeElement=doc.body
 doc.root.dataset={code:link,people:'0'}
 for(const id of ['items','loading','shared','problem','join','bar','add','new','hint','status','name','ended','why','retry','copy']){
  const e=make(id==='new'?'input':id==='add'?'form':'div');e.id=id;doc.root.append(e)
 }
 doc.querySelector=s=>s==='main'?doc.root:doc.root.querySelector(s)
 doc.getElementById=id=>doc.root.all().find(e=>e.id===id)??null
 doc.createElement=make
 Object.defineProperty(doc,'cookie',{get(){return ''},set(){throw Error('cookies must not be used')}})
 const server={enabled,add,revision:1,calls:[],legacy,fail:false,
  items:items??[
   {id:'wine',name:'wine',done:false},
   {id:'chips',name:'chips',done:false},
   {id:'milk',name:'milk',done:false},
   {id:'bread',name:'bread',done:true}
  ]}
 let scheduled=null
 const fetch=async(url,init)=>{
  const body=JSON.parse(init.body);server.calls.push(body)
  if(server.fail)throw Error('offline')
  let changed=false
  const item=server.items.find(i=>i.id===body.item)
  if(typeof body.claiming==='boolean'){
   if(body.claiming&&item&&!item.by){item.by={you:true};changed=true}
   if(!body.claiming&&item?.by?.you){delete item.by;changed=true}
  }else if(body.name){server.items.push({id:body.item,name:body.name,done:false});changed=true}
  else if(typeof body.done==='boolean'&&item){item.done=body.done;changed=true}
  if(changed)server.revision++
  const answer={name:'party',revision:server.revision,add:server.add}
  if(!server.legacy)answer.guest_names=server.enabled
  if(body.known!==server.revision){
   answer.items=JSON.parse(JSON.stringify(server.items))
   // A server without a person cannot tell this browser which claim is its own.
   if(!body.person)for(const i of answer.items)if(i.by?.you)i.by={member:true}
  }
  return {status:200,ok:true,json:async()=>answer}
 }
 const context=vm.createContext({
  document:doc,crypto:webcrypto,fetch,AbortSignal,
  localStorage:{getItem:k=>storage.get(k)??null,setItem:(k,v)=>storage.set(k,String(v)),removeItem:k=>storage.delete(k)},
  setTimeout:(fn,ms)=>{if(ms===0)setImmediate(fn);else scheduled={fn,ms};return 1},clearTimeout:()=>{scheduled=null},
  addEventListener(){}
 })
 const html=listPage({code:link,nonce:'n',origin:'https://invite.example',invite:{name:'party',group:add},missing:false,open:'',store:false})
 const script=html.match(/<script nonce="n">([\s\S]*?)<\/script>/)[1]
 vm.runInContext(script,context)
 await settle()
 const $=doc.getElementById
 const poll=async()=>{while(scheduled&&scheduled.ms===0){const s=scheduled;scheduled=null;await s.fn();await settle()}if(scheduled){const s=scheduled;scheduled=null;await s.fn();await settle()}}
 return {doc,$,server,storage,poll,html,
  row:id=>$('i-'+id),
  claim:id=>$('i-'+id).querySelector('.claim'),
  name:id=>$('i-'+id).querySelector('.name').textContent,
  answer:async(name)=>{
   const d=$('guest-question');assert.ok(d,'name question is open')
   if(name===null)d.all().find(e=>e.tagName==='BUTTON'&&e.textContent==='skip').click()
   else { $('guest-name').value=name;d.querySelector('form').onsubmit({preventDefault(){}}) }
   await settle()
  }
 }
}

test('flag off, an old server and single-use links keep the previous page',async()=>{
 for(const options of [{enabled:false},{legacy:true},{enabled:true,add:false}]){
  const p=await open({...options,items:[{id:'wine',name:'wine',done:false,by:{name:'leo'}},{id:'chips',name:'chips',done:false}]})
  assert.equal(p.name('wine'),'wine')
  assert.equal(p.claim('wine'),null)
  p.row('chips').querySelector('input').click();await settle()
  assert.equal(p.$('guest-question'),null)
  if(options.add!==false){
   p.$('new').value='ice';p.$('add').onsubmit({preventDefault(){}});await settle()
   assert.equal(p.$('guest-question'),null)
  }
  for(const c of p.server.calls)assert.ok(!('person' in c)&&!('called' in c)&&!('claiming' in c))
  assert.equal([...p.storage.keys()].some(k=>k.startsWith('guest-')),false)
 }
});

test('looking and crossing out do not ask; the first claim asks and then completes',async()=>{
 const p=await open()
 assert.equal(p.$('guest-question'),null)
 assert.equal(p.claim('bread').hidden,true)
 p.row('chips').querySelector('input').click();await settle()
 assert.equal(p.$('guest-question'),null)
 assert.equal(p.server.items.find(i=>i.id==='chips').done,true)
 const button=p.claim('wine')
 assert.equal(button.textContent,"i'll get this")
 assert.equal(button.ariaLabel,"i'll get this, wine")
 button.click();await settle()
 const d=p.$('guest-question')
 assert.ok(d.open)
 assert.equal(p.$('guest-label').textContent,'your name')
 assert.equal(p.$('guest-note').textContent,'people on this list will see it')
 assert.ok(!p.server.calls.some(c=>'claiming' in c))
 await p.answer('  maya  ')
 assert.equal(p.$('guest-question'),null)
 assert.equal(p.name('wine'),'wine · you')
 assert.equal(p.claim('wine').textContent,'never mind')
 const sent=p.server.calls.find(c=>c.claiming===true)
 assert.equal(sent.called,'maya');assert.match(sent.person,/^[a-f0-9-]{36}$/)
 p.claim('wine').click();await settle()
 assert.equal(p.name('wine'),'wine')
 assert.equal(p.server.calls.filter(c=>c.claiming===false).length,1)

 const again=await open({storage:p.storage,items:[{id:'wine',name:'wine',done:false,by:{you:true}}]})
 assert.equal(again.name('wine'),'wine · you')
 again.claim('wine').click();await settle()
 assert.equal(again.$('guest-question'),null)

 const elsewhere=await open({storage:p.storage,link:other})
 elsewhere.claim('wine').click();await settle()
 assert.ok(elsewhere.$('guest-question'))
 await elsewhere.answer(null)
 assert.notEqual(elsewhere.server.calls.find(c=>c.claiming).person,sent.person)
})

test('skip claims without a name and is remembered; adding also asks only once',async()=>{
 const p=await open()
 p.row('chips').querySelector('input').click();await settle()
 p.$('new').value='ice';p.$('add').onsubmit({preventDefault(){}});await settle()
 assert.ok(p.$('guest-question'))
 await p.answer(null)
 assert.ok(p.server.items.some(i=>i.name==='ice'))
 p.claim('wine').click();await settle()
 assert.equal(p.$('guest-question'),null)
 assert.equal(p.name('wine'),'wine · you')
 assert.equal(p.server.calls.find(c=>c.claiming).called,undefined)
})

test('other guests and members are shown as text, including tags and quotes',async()=>{
 for(const hostile of ['<b>x</b>','" onmouseover="x" \'']){
  const p=await open({items:[
   {id:'wine',name:'wine',done:false},
   {id:'chips',name:'chips',done:false,by:{name:hostile}},
   {id:'milk',name:'milk',done:false,by:{member:true}}
  ]})
  assert.equal(p.name('chips'),'chips · '+hostile)
  assert.equal(p.claim('chips').hidden,true)
  assert.equal(p.name('milk'),'milk · taken')
  assert.equal(p.claim('milk').hidden,true)
  p.claim('wine').click();await settle()
  p.server.items[0].by={name:hostile};p.server.revision++
  await p.answer('maya')
  assert.equal(p.name('wine'),'wine · '+hostile)
  assert.equal(p.row('wine').querySelector('.conflict').textContent,hostile+' just took this')
  assert.ok(!p.doc.root.all().some(e=>e.tagName==='B'))
 }
})

test('invalid names keep the question open; failed claims are retried with the same change',async()=>{
 const p=await open()
 p.claim('wine').click();await settle()
 await p.answer('<b>x</b>')
 assert.ok(p.$('guest-question'))
 assert.equal(p.$('guest-error').hidden,false)
 p.server.fail=true
 await p.answer('a"b')
 assert.equal(p.name('wine'),'wine')
 p.server.fail=false
 await p.poll()
 assert.equal(p.name('wine'),'wine · you')
 const tries=p.server.calls.filter(c=>c.claiming===true)
 assert.equal(tries.length,2)
 assert.equal(tries[0].op,tries[1].op)
 assert.equal(tries[1].called,'a"b')
})

test('turning the flag off restores the old display',async()=>{
 const p=await open({items:[{id:'wine',name:'wine',done:false,by:{name:'leo'}}]})
 assert.equal(p.name('wine'),'wine · leo')
 p.server.enabled=false
 await p.poll()
 assert.equal(p.name('wine'),'wine')
 assert.equal(p.claim('wine').hidden,true)
 p.server.calls.length=0
 await p.poll()
 assert.deepEqual(p.server.calls,[{known:p.server.revision}])
})

test('new controls are large enough and respect reduced motion',async()=>{
 const p=await open()
 assert.match(p.html,/\.claim\{min-width:44px;min-height:44px/)
 assert.match(p.html,/\.guest-actions button\{min-width:44px;min-height:44px/)
 assert.match(p.html,/@media\(prefers-reduced-motion:reduce\)/)
})

test('removing a claimed item puts only the item name back in the add box',async()=>{
 const p=await open()
 p.$('new').value='ice';p.$('add').onsubmit({preventDefault(){}});await settle()
 await p.answer('maya')
 const ice=p.server.items.find(i=>i.name==='ice')
 ice.name='ice cubes';ice.by={name:'leo'};p.server.revision++
 await p.poll()
 assert.equal(p.name(ice.id),'ice cubes · leo')
 p.row(ice.id).querySelector('.remove').click();await settle()
 assert.equal(p.$('new').value,'ice cubes')
 assert.equal(p.$('hint').textContent,'removed ice cubes.')
})

test('another guest who calls themselves you is shown as taken',async()=>{
 for(const name of ['you',' YOU ','You']){
  const p=await open({items:[
   {id:'wine',name:'wine',done:false},
   {id:'chips',name:'chips',done:false,by:{name}},
   {id:'milk',name:'milk',done:false}
  ]})
  assert.equal(p.name('chips'),'chips · taken')
  assert.equal(p.claim('chips').hidden,true)
  p.claim('milk').click();await settle()
  await p.answer(null)
  assert.equal(p.name('milk'),'milk · you')
  p.server.items[0].by={name};p.server.revision++
  await p.poll()
  assert.equal(p.name('wine'),'wine · taken')
 }
})
