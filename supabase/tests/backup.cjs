// Run against an isolated PGlite installation with node --test.
const {PGlite}=require('@electric-sql/pglite')
const assert=require('node:assert/strict')
const {randomUUID:id}=require('node:crypto')
const sql=p=>require('fs').readFileSync(__dirname+'/../'+p,'utf8')
const text=s=>Buffer.from(s).toString('base64')
require('node:test')('owner-only access, retention, replacement, limits and account deletion',async()=>{
 const db=new PGlite()
 const [a,b]=[id(),id()]
 const [old,next]=[id(),id()]
 const user=u=>db.query("select set_config('test.uid',$1,false)",[u??''])
 const rpc=async(call,...args)=>(await db.query(`select public.${call} r`,args)).rows[0].r
 const save=(device,s,all=false)=>rpc('save_backup($1,$2,$3)',device,text(s),all)
 const list=async()=>(await rpc('list_backups()')).copies
 const read=async copy=>Buffer.from((await rpc('read_backup($1)',copy.id)).content,'base64').toString()
 const admin=async work=>{ await db.exec('reset role'); const r=await work(); await db.exec('set role authenticated'); return r }
 const age=(device,days)=>admin(()=>db.query(`update backups set day=day-${days},saved_at=saved_at-interval '${days} days' where device=$1`,[device]))
 await db.exec(`create role anon; create role authenticated; create schema auth;
 create table auth.users(id uuid primary key,email text);
 create function auth.uid() returns uuid language sql as $$select nullif(current_setting('test.uid'),'')::uuid$$;
 grant usage on schema auth to authenticated,anon;
 insert into auth.users values ('${a}','a'),('${b}','b');`)
 await db.exec(sql('backup/schema.sql'))
 await db.exec(sql('backup/rollback.sql'))
 await db.exec(sql('backup/schema.sql'))
 await db.exec('set role authenticated')

 await user(a)
 assert.deepEqual(await list(),[])
 // One copy a day for each phone. A long copy keeps its bytes across base64 line breaks.
 await save(old,'first')
 await save(old,'x'.repeat(500))
 const [copy]=await list()
 assert.equal((await list()).length,1)
 assert.equal(copy.device,old)
 assert.equal(await read(copy),'x'.repeat(500))

 // Another account, a signed-out caller and a direct query all get nothing.
 await user(b)
 assert.deepEqual(await list(),[])
 assert.deepEqual(await rpc('read_backup($1)',copy.id),{})
 await save(next,'theirs')
 await rpc('delete_backups()')
 await assert.rejects(db.query('select * from backups'),/permission denied/)
 await assert.rejects(db.query('delete from backups'),/permission denied/)
 await user(null)
 for (const call of ['list_backups()','delete_backups()',`read_backup('${copy.id}')`,`save_backup('${old}','eA==')`])
  await assert.rejects(rpc(call),/unauthorized/)
 await db.exec('reset role; set role anon')
 for (const call of ['list_backups()','delete_backups()',`read_backup('${copy.id}')`,`save_backup('${old}','eA==')`])
  await assert.rejects(rpc(call),/permission denied/)
 await db.exec('reset role; set role authenticated')

 // Only the newest three days stay, and a busy new phone never pushes out the old phone's copies.
 await user(a)
 for (let n=0;n<4;n++) { await age(old,1); await save(old,'old'+n) }
 assert.deepEqual(await Promise.all((await list()).map(read)),['old3','old2','old1'])
 await age(old,30)
 for (let n=0;n<5;n++) { await age(next,1); await save(next,'new'+n) }
 assert.deepEqual(await Promise.all((await list()).map(read)),['new4','new3','new2','old3','old2','old1'])
 await save(id(),'third')
 assert.equal((await list()).length,7)
 await save(id(),'fourth')
 assert.ok(!(await list()).some(c=>c.device===old))

 // Limits, then replacing everything, then deleting the account.
 await assert.rejects(save(next,''),/violates check/)
 await assert.rejects(rpc('save_backup($1,$2)',next,'A'.repeat(2900001)),/bad backup/)
 await assert.rejects(rpc('save_backup($1,$2)',next,'A'.repeat(2800000)),/violates check/)
 await assert.rejects(rpc('save_backup($1,$2)',next,'***'))
 await save(next,'after erase',true)
 assert.deepEqual(await Promise.all((await list()).map(read)),['after erase'])
 await admin(()=>db.query('delete from auth.users where id=$1',[a]))
 assert.equal(await admin(async()=>(await db.query('select count(*)::int n from backups')).rows[0].n),0)
 await assert.rejects(save(next,'ghost'),/foreign key/)
 await db.close()
})
