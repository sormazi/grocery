// Run against an isolated PGlite installation with node --test.
const {PGlite}=require('@electric-sql/pglite')
const assert=require('node:assert/strict')
const {randomUUID:id}=require('node:crypto')
const sql=p=>require('fs').readFileSync(__dirname+'/../'+p,'utf8')
require('node:test')('one push per sync, to the other members only, and never at the cost of a sync',async()=>{
 const db=new PGlite()
 const [a,b,c]=[id(),id(),id()]
 const as=u=>db.exec(`reset role; select set_config('test.uid','${u}',false); set role authenticated`)
 const one=async(q,args=[])=>Object.values((await db.query(q,args)).rows[0])[0]
 const rpc=(command,house=null,arg=null,ops=[],options={})=>
 one('select public.grocery_v2($1,$2,$3,0,$4,$5)',[command,house,arg,JSON.stringify(ops),JSON.stringify(options)])
 const add=name=>({id:id(),kind:'list',rows:[{id:id(),name,action:'add'}]})
 const posts=async()=>{ await db.exec('reset role'); return (await db.query('select url,body from net.posts order by n')).rows }
 await db.exec(`create role anon; create role authenticated; create role service_role; create schema auth;
 grant usage on schema public to service_role;
 create table auth.users(id uuid primary key,email text);
 create function auth.uid() returns uuid language sql as $$select current_setting('test.uid')::uuid$$;
 insert into auth.users values ('${a}','ann@x'),('${b}','bob@x'),('${c}','cat@x');
 create publication supabase_realtime;
 create schema net; create table net.posts(n serial,url text,body jsonb);
 create function net.http_post(url text,body jsonb) returns bigint language sql as
 $$insert into net.posts(url,body) values(url,body) returning n::bigint$$;`)
 for (const m of ['202612150001_household','202612240002_lists','202612270003_notifications']) await db.exec(sql(`migrations/${m}.sql`))
 await as(a)
 const house=(await rpc('create',null,null,[],{name:'home'})).house
 const token=(await rpc('invite',house)).invite
 await as(b)
 await rpc('join',null,token)
 await db.query('select public.push_device($1)',['b'.repeat(30)])
 await as(a)
 await db.query('select public.push_device($1)',['a'.repeat(30)])
 // Dormant until the function's address is stored.
 await rpc('sync',house,null,[add('salt')])
 assert.equal((await posts()).length,0)
 await db.exec("insert into public.push_target(url) values('https://f/notify')")
 await as(a)
 const batch=[add('milk'),add('eggs')]
 await rpc('sync',house,null,batch)
 await rpc('sync',house,null,batch)
 await rpc('rename',house,null,[],{name:'flat'})
 await rpc('sync',house)
 let sent=await posts()
 assert.equal(sent.length,1)
 assert.deepEqual(Object.keys(sent[0].body),['id'])
 // Members can't read tokens or take the queue.
 await as(b)
 await assert.rejects(db.query('select * from public.push_devices'))
 await assert.rejects(db.query('select public.push_take($1)',[sent[0].body.id]))
 await assert.rejects(db.query('select public.push_forget($1)',['a'.repeat(30)]))
 await db.exec('reset role; set role service_role')
 const work=await one('select public.push_take($1)',[sent[0].body.id])
 assert.equal(work.list,'flat')
 assert.equal(work.who,'ann')
 assert.deepEqual(work.changes.map(x=>x.rows[0].name),['milk','eggs'])
 assert.deepEqual(work.devices,[{token:'b'.repeat(30),user:b}])
 assert.equal(await one('select public.push_take($1)',[sent[0].body.id]),null)
 // Only the author has a phone registered, so nothing is queued.
 await as(b)
 await db.query('select public.push_device($1,false)',['b'.repeat(30)])
 await as(a)
 await rpc('sync',house,null,[add('tea')])
 assert.equal((await posts()).length,1)
 // A phone that changes hands belongs to the last person to sign in.
 await as(b)
 await db.query('select public.push_device($1)',['a'.repeat(30)])
 await db.exec('reset role')
 assert.equal(await one('select user_id from public.push_devices'),b)
 // Removed members stop getting pushes, even for one already queued.
 await as(a)
 await rpc('sync',house,null,[add('jam')])
 sent=await posts()
 await as(a)
 await rpc('remove',house,b)
 await db.exec('reset role')
 assert.deepEqual((await one('select public.push_take($1)',[sent[1].body.id])).devices,[])
 // A broken push never costs the sync.
 await as(a)
 const again=(await rpc('invite',house)).invite
 await as(b)
 await rpc('join',null,again)
 await db.exec('reset role; drop function net.http_post')
 await as(a)
 const before=Number((await rpc('sync',house)).revision)
 assert.equal(Number((await rpc('sync',house,null,[add('rice')])).revision),before+1)
 await db.exec('reset role')
 assert.equal(Number(await one('select revision from public.households')),before+1)
 await db.exec(sql('rollback/117.sql'))
 await as(a)
 assert.equal(Number((await rpc('sync',house,null,[add('oil')])).revision),before+2)
 await db.close()
})
