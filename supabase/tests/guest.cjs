// Run against an isolated PGlite installation with node --test.
const {PGlite}=require('@electric-sql/pglite')
const assert=require('node:assert/strict')
const {randomUUID:id}=require('node:crypto')
const read=p=>require('fs').readFileSync(__dirname+'/../'+p,'utf8')
const guest='00000000-0000-0000-0000-000000000000'
async function open(...more) {
 const db=new PGlite(),[a,b]=[id(),id()]
 await db.exec(`create role anon; create role authenticated; create schema auth;
 create table auth.users(id uuid primary key,email text);
 create function auth.uid() returns uuid language sql as $$select nullif(current_setting('test.uid',true),'')::uuid$$;
 insert into auth.users values ('${a}','a@x'),('${b}','b@x');
 create publication supabase_realtime;`)
 for (const file of ['migrations/202612150001_household.sql','migrations/202612240002_lists.sql','guest/schema.sql','guest/rollback.sql','guest/schema.sql',...more]) await db.exec(read(file))
 const as=async(who,role='authenticated')=>{await db.exec('reset role');await db.query("select set_config('test.uid',$1,false)",[who??'']);await db.exec('set role '+role)}
 const rpc=async(command,house=null,arg=null,ops=[],options={})=>
  (await db.query('select public.grocery_v2($1,$2,$3,0,$4,$5) r',[command,house,arg,JSON.stringify(ops),JSON.stringify(options)])).rows[0].r
 const look=async(token,known=-1,item=null,checked=null,op=null)=>
  (await db.query('select public.grocery_guest($1,$2,$3,$4,$5) r',[token,known,item,checked,op])).rows[0].r
 const edit=async(token,item,op,name=null,remove=false)=>(await db.query(
  'select public.grocery_guest(link:=$1,item:=$2,change:=$3,name:=$4,remove:=$5) r',[token,item,op,name,remove])).rows[0].r
 return {db,a,b,as,rpc,look,edit}
}
const names=list=>list.items.map(i=>[i.name,i.done])

require('node:test')('a browser guest sees and checks one list until the link ends',async()=>{
 const {db,a,b,as,rpc,look}=await open()
 await as(a)
 const house=(await rpc('create',null,null,[],{name:'home'})).house
 const other=(await rpc('create',null,null,[],{name:'secret'})).house
 const [milk,eggs]=[id(),id()]
 const add=(item,name)=>({id:id(),kind:'list',time:1,rows:[{id:item,name,done:false,action:'add',source:'typed'}]})
 await rpc('sync',house,null,[add(milk,'milk'),add(eggs,'eggs')])
 await rpc('sync',other,null,[add(id(),'gift')])
 const token=(await rpc('invite',house)).invite

 await as(null,'anon')
 const first=await look(token)
 assert.deepEqual(Object.keys(first).sort(),['items','name','revision'],'nothing else is shown')
 assert.deepEqual([first.name,names(first)],['home',[['eggs',false],['milk',false]]])
 assert.deepEqual(await look(token,first.revision),{name:'home',revision:first.revision})
 const op=id()
 const checked=await look(token,-1,milk,true,op)
 assert.deepEqual(names(checked),[['eggs',false],['milk',true]])
 assert.equal((await look(token,-1,milk,true,op)).revision,checked.revision,'a retry changes nothing')
 assert.equal((await look(token,-1,milk,true,id())).revision,checked.revision,'already checked')
 assert.equal((await look(token,-1,id(),true,id())).revision,checked.revision,'an unknown item is ignored')
 assert.equal(await look(id()),null)
 await assert.rejects(look(token,-1,milk,null,id()))
 for (const blocked of ['select * from public.house_changes','select * from public.house_invites',`select public.grocery_items('${house}')`,
  "select public.grocery_v2('status')"]) await assert.rejects(db.query(blocked),blocked)

 await as(a)
 const sync=await rpc('sync',house)
 const change=sync.changes.at(-1)
 assert.equal(change.actor,guest)
 assert.deepEqual({...change.payload,time:0},{id:op,kind:'list',time:0,rows:[{id:milk,name:'milk',done:true,action:'check',source:'browser'}]})

 await as(null,'postgres')
 await db.query(`insert into public.house_changes(household,seq,op,actor,payload)
  select $1,1000+n,gen_random_uuid(),$2,'{"kind":"feedback"}' from generate_series(1,499) n`,[house,guest])
 await as(null,'anon')
 await assert.rejects(look(token,-1,milk,false,id()),/too many changes/)

 await as(b)
 await rpc('join',null,token)
 await as(null,'anon')
 assert.equal(await look(token),null,'joining ends the link')
 assert.equal(await look(token,-1,milk,false,id()),null)
 await as(a)
 const next=(await rpc('invite',house)).invite
 await as(null,'postgres')
 await db.exec("update public.house_invites set expires=now()-interval '1 second'")
 await as(null,'anon')
 assert.equal(await look(next),null,'a day later')
 await db.close()
})

// InviteTest.kt checks the same file, so the app and the browser cannot drift apart.
require('node:test')('works out the same list as the app',async()=>{
 const {db,a,as,rpc}=await open()
 const journals=JSON.parse(require('fs').readFileSync(process.env.JOURNALS??__dirname+'/journals.json','utf8'))
 await as(a)
 const house=(await rpc('create',null,null,[],{name:'home'})).house
 await as(null,'postgres')
 for (const {ops,items} of journals) {
  await db.exec('truncate public.house_changes')
  await db.query(`insert into public.house_changes(household,seq,op,actor,payload)
   select $1,n,(o->'payload'->>'id')::uuid,(o->>'actor')::uuid,o->'payload' from jsonb_array_elements($2::jsonb) with ordinality x(o,n)`,[house,JSON.stringify(ops)])
  const got=(await db.query('select public.grocery_items($1) r',[house])).rows[0].r
  const plain=list=>list.map(({id,name,done})=>({id,name,done}))
  assert.deepEqual(plain(got),plain(items))
 }
 await db.close()
})

const group=['group/schema.sql','group/rollback.sql','group/schema.sql']
require('node:test')('a group link lasts until the owner turns it off, and guests can add',async()=>{
 const {db,a,b,as,rpc,look,edit}=await open(...group)
 const [c,d]=[id(),id()]
 await db.exec(`insert into auth.users values ('${c}','c@x'),('${d}','d@x')`)
 await as(a)
 const made=await rpc('create',null,null,[],{name:'party'})
 const house=made.house
 assert.equal(made.link,false)
 const milk=id()
 await rpc('sync',house,null,[{id:id(),kind:'list',time:1,rows:[{id:milk,name:'milk',done:false,action:'add',source:'typed'}]}])
 const first=await rpc('invite',house,null,[],{group:true}),token=first.invite
 assert.equal(first.link,true)
 assert.equal((await rpc('invite',house,null,[],{group:true})).invite,token,'sharing again gives the same link')
 assert.equal((await rpc('invite',house)).invite,token,'an older app does not break it')
 assert.equal((await rpc('status',house)).invite,undefined)

 for (const who of [b,c]) { await as(who); const joined=await rpc('join',null,token); assert.equal(joined.house,house); assert.equal(joined.link,undefined,'only the owner is told') }
 await rpc('uninvite',house).then(()=>assert.fail(),e=>assert.match(e.message,/forbidden/))

 await as(null,'anon')
 const [chips,op]=[id(),id()]
 const added=await edit(token,chips,op,'  Chips \n& Dip ')
 assert.deepEqual([added.add,names(added)],[true,[['chips & dip',false],['milk',false]]])
 assert.equal((await edit(token,chips,op,'chips & dip')).revision,added.revision,'a retry changes nothing')
 assert.equal((await edit(token,chips,id(),'other')).revision,added.revision,'an id counts once')
 assert.equal((await edit(token,milk,id(),null,true)).revision,added.revision,"a member's item stays")
 const checked=await look(token,-1,chips,true,id())
 assert.deepEqual(names(checked),[['chips & dip',true],['milk',false]])
 const gone=await edit(token,chips,id(),null,true)
 assert.deepEqual(names(gone),[['milk',false]])
 assert.equal((await edit(token,chips,id(),'chips')).revision,gone.revision,'a removed id does not come back')
 for (const bad of ['','  ','x'.repeat(101),'a\u0007b']) await assert.rejects(edit(token,id(),id(),bad),/bad change/)
 await assert.rejects(edit(token,id(),null,'x'),/bad change/)

 await as(a)
 const rows=(await rpc('sync',house)).changes.slice(1).map(x=>[x.actor,x.payload.rows[0]])
 assert.deepEqual(rows.map(x=>x[1].action),['add','check','delete'])
 assert.deepEqual(rows[0],[guest,{id:chips,name:'chips & dip',done:false,action:'add',source:'browser'}])

 await as(null,'postgres')
 await db.query(`insert into public.house_changes(household,seq,op,actor,payload)
  select $1,1000+n,gen_random_uuid(),$2,'{"kind":"feedback"}' from generate_series(1,497) n`,[house,guest])
 await as(null,'anon')
 await assert.rejects(edit(token,id(),id(),'more'),/too many changes/)

 await as(null,'postgres')
 await db.query(`insert into auth.users select gen_random_uuid(),'u'||n from generate_series(1,47) n`)
 await db.query(`insert into public.house_members(user_id,household) select id,$1 from auth.users where email like 'u%'`,[house])
 await as(d)
 await assert.rejects(rpc('join',null,token),/list full/)

 await as(a)
 assert.equal((await rpc('uninvite',house)).link,false)
 assert.equal((await rpc('status',house)).members.length,50,'members stay')
 await as(null,'anon')
 assert.equal(await look(token),null)
 assert.equal(await edit(token,id(),id(),'x'),null)
 await as(d)
 await assert.rejects(rpc('join',null,token),/invite expired/)
 await as(a)
 const next=(await rpc('invite',house,null,[],{group:true})).invite
 assert.notEqual(next,token)
 await rpc('remove',house,b)
 await as(b)
 await assert.rejects(rpc('join',null,next),/invite expired/,'a removed member cannot use the link to return')
 await db.close()
})
require('node:test')('links from older apps stay for one person and one day, and cannot add',async()=>{
 const {db,a,b,as,rpc,look,edit}=await open(...group)
 await as(a)
 const house=(await rpc('create',null,null,[],{name:'home'})).house
 const item=id()
 await rpc('sync',house,null,[{id:id(),kind:'list',time:1,rows:[{id:item,name:'milk',done:false,action:'add',source:'typed'}]}])
 const token=(await rpc('invite',house)).invite
 await as(null,'anon')
 assert.equal((await look(token)).add,false)
 assert.deepEqual(names(await look(token,-1,item,true,id())),[['milk',true]])
 await assert.rejects(edit(token,id(),id(),'eggs'),/bad change/)
 await as(b)
 await rpc('join',null,token)
 await as(null,'anon')
 assert.equal(await look(token),null)
 await as(a)
 const last=(await rpc('invite',house)).invite
 await as(null,'postgres')
 await db.exec("update public.house_invites set expires=now()-interval '1 second'")
 await as(null,'anon')
 assert.equal(await look(last),null)
 await as(a)
 const shared=(await rpc('invite',house,null,[],{group:true})).invite
 await as(null,'postgres')
 await db.exec(read('group/rollback.sql'))
 await as(null,'anon')
 assert.equal(await look(shared),null,'the undo script ends group links')
 await db.close()
})

require('node:test')('an invite card says who, what and how busy, to whoever holds the link',async()=>{
 const {db,a,b,as,rpc}=await open('group/schema.sql','invite/schema.sql','invite/rollback.sql','invite/schema.sql')
 const card=async token=>(await db.query('select public.invite_card($1) r',[token])).rows[0].r
 const from=(house,name)=>db.query('select public.invite_from($1,$2)',[house,name])
 await as(a)
 const house=(await rpc('create',null,null,[],{name:'friday party'})).house
 const add=(name,done=false)=>({id:id(),kind:'list',time:1,rows:[{id:id(),name,done,action:'add',source:'typed'}]})
 await rpc('sync',house,null,[add('ice'),add('chips'),add('cups',true)])
 const token=(await rpc('invite',house,null,[],{group:true})).invite
 await as(null,'anon')
 assert.deepEqual(await card(token),{name:'friday party',group:true,people:1,left:2},'no name until the owner gave one')
 assert.equal(await card(id()),null)
 await assert.rejects(from(house,'eve'))
 await as(b)
 await from(house,'eve')
 assert.equal((await card(token)).from,undefined,'only the owner puts a name on it')
 await as(a)
 await from(house,' avi ')
 assert.deepEqual(await card(token),{name:'friday party',from:'avi',group:true,people:1,left:2,house},'someone on the list is told so')
 for (const bad of ['x'.repeat(25),'go to evil.com/x','a@b','a\nb','<b>']) await assert.rejects(from(house,bad),bad)
 await as(b)
 assert.equal((await card(token)).house,undefined)
 await rpc('join',null,token)
 assert.deepEqual([(await card(token)).house,(await card(token)).people],[house,2])
 await as(a)
 await from(house,'')
 assert.equal((await card(token)).from,'')
 await rpc('uninvite',house)
 assert.equal(await card(token),null)
 const old=(await rpc('invite',house)).invite
 await from(house,'avi')
 assert.deepEqual([(await card(old)).from,(await card(old)).group],[undefined,false],'a link for one person carries no name')
 await db.close()
})

require('node:test')('a sign-in request with Gmail counts once, and only for the server',async()=>{
 const {db,a,as}=await open()
 await db.exec('create role service_role')
 await db.exec(read('functions/gmail/schema.sql'))
 const use=async()=>(await db.query("select public.gmail_nonce('n') r")).rows[0].r
 await as(null,'service_role')
 assert.deepEqual([await use(),await use()],[true,false])
 for (const role of ['anon','authenticated']) { await as(a,role); await assert.rejects(use()); await assert.rejects(db.query('select * from public.gmail_nonces')) }
 await db.close()
})

require('node:test')('a change says when the server got it, and a message keeps every field',async()=>{
 const {db,a,b,as,rpc}=await open(...group)
 await as(a)
 const house=(await rpc('create',null,null,[],{name:'home'})).house
 const op={id:id(),kind:'list',time:4102444800000,rows:[{id:id(),name:'ok, see you at 8',text:'Ok,\nsee you at 8',say:true,re:id(),done:false,action:'add',source:'typed'}]}
 const before=Date.now()
 const [change]=(await rpc('sync',house,null,[op])).changes
 assert.deepEqual(Object.keys(change).sort(),['actor','at','payload','seq'])
 assert.ok(Number.isInteger(change.at) && Math.abs(change.at-before)<60000,'its own clock, and not the one of the phone')
 assert.deepEqual(change.payload,op)
 assert.equal((await rpc('sync',house,null,[op])).changes[0].at,change.at,'a repeat keeps the first time')
 await db.close()
})
