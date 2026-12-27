// Run with @electric-sql/pglite installed: node --test sharing/sharing.test.cjs
const {PGlite}=require('@electric-sql/pglite')
const assert=require('node:assert/strict')
const test=require('node:test')
const {randomUUID:id,randomBytes}=require('node:crypto')
const read=p=>require('fs').readFileSync(__dirname+'/'+p,'utf8')
const secret=()=>randomBytes(32).toString('hex')
const day=n=>new Date(Date.now()-n*864e5).toISOString().slice(0,10)

async function start() {
 const db=new PGlite()
 // Supabase gives these roles everything in public by default. The schema must not rely on that being off.
 await db.exec(`create role anon; create role authenticated;
  alter default privileges in schema public grant all on tables to anon,authenticated;
  alter default privileges in schema public grant execute on functions to anon,authenticated;`)
 await db.exec(read('schema.sql'))
 await db.exec(read('products.sql'))
 const as=async(role,sql,args)=>{
  await db.exec('set role '+role)
  try { return (await db.query(sql,args)).rows } finally { await db.exec('reset role') }
 }
 return {db,as,
  share:(key,rows,state='NY')=>as('anon','select public.share_purchases($1,$2,$3)',[key,state,JSON.stringify(rows)]),
  forget:key=>as('anon','select public.forget_purchases($1)',[key]),
  rows:async()=>(await db.query('select * from sharing.purchases order by product')).rows}
}
const milk=(days=1)=>({id:id(),product:'milk',week:day(days)})

test('keeps product, week and state, and never the phone\'s secret',async()=>{
 const t=await start()
 const key=secret()
 await t.share(key,[milk()])
 const [row]=await t.rows()
 assert.deepEqual(Object.keys(row).sort(),['id','person','product','received','state','week'])
 assert.equal(row.product,'milk')
 assert.equal(row.state,'NY')
 assert.equal(row.week.getUTCDay(),1)
 assert.notEqual(Buffer.from(row.person).toString('hex'),key)
})

test('a resent batch is counted once',async()=>{
 const t=await start()
 const key=secret(), batch=[milk(),milk()]
 await t.share(key,batch)
 await t.share(key,batch)
 assert.equal((await t.rows()).length,2)
})

test('drops anything that is not on the product list',async()=>{
 const t=await start()
 await t.share(secret(),[{...milk(),product:'call dr smith'},milk()])
 assert.deepEqual((await t.rows()).map(r=>r.product),['milk'])
})

test('drops dates in the future or past the keeping limit',async()=>{
 const t=await start()
 await t.share(secret(),[milk(-9),milk(800),milk(30)])
 assert.equal((await t.rows()).length,1)
})

test('state can be left out but not invented',async()=>{
 const t=await start()
 await t.share(secret(),[milk()],null)
 assert.equal((await t.rows())[0].state,null)
 await assert.rejects(t.share(secret(),[milk()],'Brooklyn'))
})

test('refuses weak secrets and oversized batches',async()=>{
 const t=await start()
 await assert.rejects(t.share('abc',[milk()]))
 await assert.rejects(t.share(secret(),Array.from({length:201},()=>milk())))
 assert.equal((await t.rows()).length,0)
})

test('forgetting removes everything from that phone and nothing else',async()=>{
 const t=await start()
 const mine=secret(), other=secret()
 await t.share(mine,[milk(),milk(200)])
 await t.share(other,[milk()])
 await t.forget(mine)
 assert.equal((await t.rows()).length,1)
 await t.forget(other)
 assert.equal((await t.rows()).length,0)
})

test('app users cannot read or change the tables directly',async()=>{
 const t=await start()
 for (const role of ['anon','authenticated']) {
  for (const table of ['purchases','products','totals','trends'])
   await assert.rejects(t.as(role,'select * from sharing.'+table),/permission denied/)
  await assert.rejects(t.as(role,'select sharing.expire()'),/permission denied/)
 }
 await assert.rejects(t.as('authenticated','select public.forget_purchases($1)',[secret()]),/permission denied/)
})

test('trends hide groups with fewer than 20 people',async()=>{
 const t=await start()
 const send=async n=>{ for (let i=0;i<n;i++) await t.share(secret(),[milk(),milk()]) }
 await send(19)
 assert.equal((await t.db.query('select * from sharing.trends')).rows.length,0)
 await send(1)
 const rows=(await t.db.query('select * from sharing.trends order by place')).rows
 assert.deepEqual(rows.map(r=>[r.place,Number(r.people),Number(r.purchases)]),[['NY',20,40],['US',20,40]])
 assert.ok(!('person' in rows[0]))
})

test('trends count the whole country even when no single state is big enough',async()=>{
 const t=await start()
 for (let i=0;i<20;i++) await t.share(secret(),[milk()],[null,'NY','CA'][i%3])
 const rows=(await t.db.query('select * from sharing.trends')).rows
 assert.deepEqual(rows.map(r=>[r.place,Number(r.people)]),[['US',20]])
})

test('expiry turns old rows into totals and drops small groups',async()=>{
 const t=await start()
 for (let i=0;i<20;i++) await t.share(secret(),[milk(3)])
 await t.share(secret(),[{...milk(3),product:'eggs'}])
 await t.db.query("update sharing.purchases set week=week-interval '25 months'")
 await t.share(secret(),[milk(3)])
 await t.db.query('select sharing.expire()')
 await t.db.query('select sharing.expire()')
 assert.equal((await t.rows()).length,1)
 const kept=(await t.db.query('select * from sharing.trends order by place')).rows
 assert.deepEqual(kept.map(r=>[r.product,r.place,Number(r.people)]),[['milk','NY',20],['milk','US',20]])
})

test('the server list matches the list inside the app',()=>{
 const {sql}=require('./products.cjs')
 assert.equal(read('products.sql'),sql())
})
