// Run against an isolated PGlite installation with node --test.
const {PGlite}=require('@electric-sql/pglite')
const assert=require('node:assert/strict')
const {randomUUID:id}=require('node:crypto')
const read=p=>require('fs').readFileSync(__dirname+'/../'+p,'utf8')
require('node:test')('members learn how far the others have seen, unless either side stops sharing',async()=>{
 const db=new PGlite(),[a,b,c,d]=[id(),id(),id(),id()]
 await db.exec(`create role anon; create role authenticated; create schema auth;
 create table auth.users(id uuid primary key,email text);
 create function auth.uid() returns uuid language sql as $$select nullif(current_setting('test.uid',true),'')::uuid$$;
 insert into auth.users values ('${a}','a@x'),('${b}','b@x'),('${c}','c@x'),('${d}','d@x');
 create publication supabase_realtime;`)
 for (const file of ['migrations/202612150001_household.sql','migrations/202612240002_lists.sql','guest/schema.sql','group/schema.sql',
  'seen/schema.sql','seen/rollback.sql','seen/schema.sql']) await db.exec(read(file))
 const as=async(who,role='authenticated')=>{await db.exec('reset role');await db.query("select set_config('test.uid',$1,false)",[who??'']);await db.exec('set role '+role)}
 const rpc=async(command,house=null,arg=null,ops=[],options={})=>
  (await db.query('select public.grocery_v2($1,$2,$3,0,$4,$5) r',[command,house,arg,JSON.stringify(ops),JSON.stringify(options)])).rows[0].r
 const seen=async(house,upto=0,share=null)=>(await db.query('select public.list_seen($1,$2,$3) r',[house,upto,share])).rows[0].r
 const far=r=>Object.fromEntries(r.others.map(o=>[o.id,o.sharing?o.seq:null]))
 const rows=async()=>{await db.exec('reset role');return (await db.query('select user_id,seq,sharing from public.house_seen')).rows}

 await as(a)
 const house=(await rpc('create',null,null,[],{name:'home'})).house
 const link=(await rpc('invite',house,null,[],{group:true})).invite
 for (const who of [b,c]) { await as(who); await rpc('join',null,link) }
 await as(a)
 await rpc('sync',house,null,[1,2,3].map(()=>({id:id(),kind:'list',time:1,rows:[{id:id(),name:'milk',action:'add'}]})))
 assert.deepEqual(far(await seen(house,3)),{[b]:0,[c]:0},'nobody opened it yet')
 await as(b)
 assert.deepEqual(far(await seen(house,2)),{[a]:3,[c]:0})
 await seen(house,1)
 await as(c)
 assert.deepEqual(far(await seen(house,99)),{[a]:3,[b]:2},'never goes back')
 await as(a)
 assert.deepEqual(far(await seen(house)),{[b]:2,[c]:3},'never past the newest change')

 await as(c)
 assert.deepEqual(await seen(house,3,false),{sharing:false})
 assert.deepEqual(await seen(house,3),{sharing:false},'stays off')
 assert.equal((await rows()).find(r=>r.user_id===c).seq,0,'nothing is kept')
 await as(a)
 assert.deepEqual(far(await seen(house)),{[b]:2,[c]:null})
 await as(c)
 assert.deepEqual(far(await seen(house,3,true)),{[a]:3,[b]:2})

 await as(d)
 assert.deepEqual(await seen(house,3),{},'only members')
 await assert.rejects(db.query('select * from public.house_seen'))
 await as(null)
 await assert.rejects(seen(house),/unauthorized/)
 await as(null,'anon')
 await assert.rejects(seen(house))

 await as(b); await rpc('leave',house)
 await as(a)
 assert.deepEqual(far(await seen(house)),{[c]:3})
 await rpc('remove',house,c)
 assert.deepEqual((await rows()).map(r=>r.user_id),[a],'leaving forgets it')
 await as(a); await rpc('drop_list',house)
 assert.deepEqual(await rows(),[])
})
