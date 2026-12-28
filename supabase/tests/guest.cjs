// Run against an isolated PGlite installation with node --test.
const {PGlite}=require('@electric-sql/pglite')
const assert=require('node:assert/strict')
const {randomUUID:id}=require('node:crypto')
const read=p=>require('fs').readFileSync(__dirname+'/../'+p,'utf8')
const guest='00000000-0000-0000-0000-000000000000'
async function open() {
 const db=new PGlite(),[a,b]=[id(),id()]
 await db.exec(`create role anon; create role authenticated; create schema auth;
 create table auth.users(id uuid primary key,email text);
 create function auth.uid() returns uuid language sql as $$select nullif(current_setting('test.uid',true),'')::uuid$$;
 insert into auth.users values ('${a}','a@x'),('${b}','b@x');
 create publication supabase_realtime;`)
 for (const file of ['migrations/202612150001_household.sql','migrations/202612240002_lists.sql','guest/schema.sql','guest/rollback.sql','guest/schema.sql']) await db.exec(read(file))
 const as=async(who,role='authenticated')=>{await db.exec('reset role');await db.query("select set_config('test.uid',$1,false)",[who??'']);await db.exec('set role '+role)}
 const rpc=async(command,house=null,arg=null,ops=[],options={})=>
  (await db.query('select public.grocery_v2($1,$2,$3,0,$4,$5) r',[command,house,arg,JSON.stringify(ops),JSON.stringify(options)])).rows[0].r
 const look=async(token,known=-1,item=null,checked=null,op=null)=>
  (await db.query('select public.grocery_guest($1,$2,$3,$4,$5) r',[token,known,item,checked,op])).rows[0].r
 return {db,a,b,as,rpc,look}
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

// HouseTest.kt checks the same file, so the app and the browser cannot drift apart.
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
  // An undone purchase goes back to where it was added, which can be a few rows from where the app puts it.
  const tidy=list=>ops.some(o=>o.payload.kind==='undo')?plain(list).sort((x,y)=>x.id<y.id?-1:1):plain(list)
  assert.deepEqual(tidy(got),tidy(items))
 }
 await db.close()
})
