// Run against an isolated PGlite installation with node --test.
const {PGlite}=require('@electric-sql/pglite')
const assert=require('node:assert/strict')
const {randomUUID:id}=require('node:crypto')
const sql=p=>require('fs').readFileSync(__dirname+'/../'+p,'utf8')
require('node:test')('legacy upgrade, rollback, multi-list isolation, replay and revocation',async()=>{
 const db=new PGlite()
 const [a,b,c]=[id(),id(),id()]
 const user=u=>db.query("select set_config('test.uid',$1,false)",[u])
 const rpc=async(command,house=null,arg=null,ops=[],options={})=>
 (await db.query('select public.grocery_v2($1,$2,$3,0,$4,$5) r',[command,house,arg,JSON.stringify(ops),JSON.stringify(options)])).rows[0].r
 await db.exec(`create role anon; create role authenticated; create schema auth;
 create table auth.users(id uuid primary key,email text);
 create function auth.uid() returns uuid language sql as $$select current_setting('test.uid')::uuid$$;
 insert into auth.users values ('${a}','a'),('${b}','b'),('${c}','c');
 create publication supabase_realtime;`)
 await db.exec(sql('migrations/202612150001_household.sql'))
 await user(a)
 const first=(await db.query("select grocery('create')->>'house' h")).rows[0].h
 const upgrade=()=>db.exec(sql('migrations/202612240002_lists.sql'))
 await upgrade()
 await db.exec(sql('rollback/116.sql'))
 await upgrade()
 await db.exec('set role authenticated')
 assert.equal((await rpc('status',first)).owner,a)
 const second=(await rpc('create',null,null,[],{name:'party',temporary:true})).house
 assert.equal((await rpc('status')).lists.length,2)
 assert.equal((await db.query("select grocery('status')->>'house' h")).rows[0].h,first)
 const token=(await rpc('invite',second)).invite
 await user(b)
 assert.deepEqual(await rpc('sync',second),{})
 assert.equal((await rpc('join',null,token)).house,second)
 await assert.rejects(rpc('rename',second,null,[],{name:'x'}))
 await assert.rejects(rpc('drop_list',second))
 const op={id:id(),kind:'list'}
 await rpc('sync',second,null,[op,op])
 await user(c)
 await assert.rejects(rpc('join',null,token))
 await user(a)
 assert.equal((await rpc('sync',second)).revision,1)
 assert.equal((await rpc('sync',first)).revision,0)
 await assert.rejects(rpc('delete'))
 await rpc('remove',second,b)
 await user(b)
 assert.deepEqual(await rpc('sync',second),{})
 await user(a)
 await rpc('drop_list',second)
 assert.equal((await rpc('status')).lists.length,1)
 await rpc('delete')
 await db.close()
})
