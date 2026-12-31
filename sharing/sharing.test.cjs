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
 const all=async sql=>(await db.query(sql)).rows
 return {db,as,all,
  /** Like the phone: one request for each kind. */
  share:async(key,buys=[],fixes=[])=>{
   if (buys.length!==0 || !fixes.length) await as('anon','select public.share($1,$2)',[key,JSON.stringify(buys)])
   if (fixes.length) await as('anon','select public.share($1,$2,$3)',[key,'[]',JSON.stringify(fixes)])
  },
  forget:key=>as('anon','select public.forget($1)',[key]),
  buys:()=>all('select * from sharing.purchases order by product'),
  fixes:()=>all('select * from sharing.corrections order by words')}
}
const buy=(days=1,product='milk')=>({id:id(),product,week:day(days)})
const fix=(words,rule='named',days=0)=>({id:id(),rule,words,week:day(days)})
/** Something bought every [every] days, for [times] times. */
const habit=(every,times,product='milk')=>Array.from({length:times},(_,n)=>buy(1+n*every,product))

test('keeps product and week, and never the phone\'s secret',async()=>{
 const t=await start()
 const key=secret()
 await t.share(key,[buy()])
 const [row]=await t.buys()
 assert.deepEqual(Object.keys(row).sort(),['id','person','product','received','week'])
 assert.equal(row.product,'milk')
 assert.equal(row.week.getUTCDay(),1)
 assert.notEqual(Buffer.from(row.person).toString('hex'),key)
})

test('a phone\'s purchases and corrections are not linked',async()=>{
 const t=await start()
 await t.share(secret(),[buy()],[fix('tified')])
 assert.equal((await t.buys()).length,1)
 assert.equal((await t.fixes()).length,1)
 assert.deepEqual(await t.all('select 1 from sharing.purchases join sharing.corrections using(person)'),[])
 assert.deepEqual(await t.all('select 1 from sharing.purchases p join sharing.corrections c on c.xmin=p.xmin'),[])
 await assert.rejects(t.as('anon','select public.share($1,$2,$3)',[secret(),JSON.stringify([buy()]),JSON.stringify([fix('x')])]),/bad batch/)
})

test('a resent batch is counted once',async()=>{
 const t=await start()
 const key=secret(), buys=[buy(),buy()], fixes=[fix('tified')]
 await t.share(key,buys,fixes)
 await t.share(key,buys,fixes)
 assert.equal((await t.buys()).length,2)
 assert.equal((await t.fixes()).length,1)
})

test('drops anything that is not on the product list',async()=>{
 const t=await start()
 await t.share(secret(),[{...buy(),product:'call dr smith'},buy()])
 assert.deepEqual((await t.buys()).map(r=>r.product),['milk'])
})

test('drops dates in the future or past the keeping limit',async()=>{
 const t=await start()
 await t.share(secret(),[buy(-9),buy(800),buy(30)],[fix('a','named',-9),fix('b','named',100),fix('c')])
 assert.equal((await t.buys()).length,1)
 assert.deepEqual((await t.fixes()).map(r=>r.words),['c'])
})

test('keeps short plain words and nothing that looks like a number, address or sentence',async()=>{
 const t=await start()
 const bad=['call 555 1234','a@b.com','http://x.y','one two three four five six','x'.repeat(41),'Sam','',' tified',null]
 await t.share(secret(),[],[...bad.map(words=>fix(words)),fix("o'brien gate"),fix('longer targetting problematic markets')])
 const rows=await t.fixes()
 assert.equal(rows.length,bad.length+2)
 assert.deepEqual(rows.map(r=>r.words).filter(Boolean),['longer targetting problematic markets',"o'brien gate"])
})

test('drops a rule that does not exist',async()=>{
 const t=await start()
 await t.share(secret(),[],[fix('tified','made up'),...['needed','called','missing','proposed','requested','named','claimed'].map(rule=>fix('ok',rule))])
 assert.equal((await t.fixes()).length,7)
})

test('refuses weak secrets and oversized or broken batches',async()=>{
 const t=await start()
 await assert.rejects(t.share('abc',[buy()]),/bad secret/)
 await assert.rejects(t.share(secret(),Array.from({length:201},()=>buy())),/bad batch/)
 await assert.rejects(t.share(secret(),[],Array.from({length:51},()=>fix('x'))),/bad batch/)
 await assert.rejects(t.as('anon','select public.share($1,null,null)',[secret()]),/bad batch/)
 await assert.rejects(t.share(secret(),{}),/bad batch/)
 assert.equal((await t.buys()).length+(await t.fixes()).length,0)
})

test('one phone has a daily limit for each kind',async()=>{
 const t=await start()
 const key=secret()
 for (let i=0;i<5;i++) await t.share(key,Array.from({length:200},()=>buy()))
 await assert.rejects(t.share(key,[buy()]),/try later/)
 for (let i=0;i<2;i++) await t.share(key,[],Array.from({length:50},()=>fix('x')))
 await assert.rejects(t.share(key,[],[fix('x')]),/try later/)
 await t.share(secret(),[buy()],[fix('x')])
 await t.forget(key)
 assert.equal((await t.buys()).length,1)
})

test('the project has a daily limit, and forgetting still works then',async()=>{
 for (const [column,limit,send] of [['purchases',50000,[[buy()],[]]],['corrections',5000,[[],[fix('x')]]]]) {
  const t=await start()
  const key=secret()
  await t.share(key,[buy()],[fix('x')])
  await t.db.query(`update sharing.days set ${column}=${limit}`)
  await assert.rejects(t.share(secret(),...send),/try later/)
  await t.forget(key)
  assert.equal((await t.buys()).length+(await t.fixes()).length,0)
  assert.equal((await t.all('select * from sharing.days'))[0][column],limit)
 }
})

test('forgetting removes both kinds from that phone and nothing else',async()=>{
 const t=await start()
 const mine=secret(), other=secret()
 await t.share(mine,[buy(),buy(200)],[fix('x')])
 await t.share(other,[buy()],[fix('y')])
 await t.forget(mine)
 assert.equal((await t.buys()).length,1)
 assert.deepEqual((await t.fixes()).map(r=>r.words),['y'])
 await t.forget(other)
 assert.equal((await t.buys()).length+(await t.fixes()).length,0)
})

test('a request that arrives after forgetting is not stored',async()=>{
 const t=await start(), mine=secret(), full=secret()
 await t.forget(mine)
 await t.forget(mine)
 await assert.rejects(t.share(mine,[buy()]),/forgotten/)
 await assert.rejects(t.share(mine,[],[fix('tified')]),/forgotten/)
 await t.share(secret(),[buy()])
 assert.equal((await t.all('select * from sharing.purchases')).length,1)
 await t.db.query('update sharing.forgotten set day=current_date-2')
 await t.db.query('select sharing.expire()')
 assert.deepEqual(await t.all('select * from sharing.forgotten'),[])
 await t.db.query("insert into sharing.forgotten select sha256(convert_to(n::text,'UTF8')) from generate_series(1,100000) n")
 await t.share(full,[buy()])
 await t.forget(full)
 assert.equal((await t.all('select * from sharing.purchases')).length,1)
 assert.equal((await t.all('select count(*)::int as n from sharing.forgotten'))[0].n,100000)
})

test('app users cannot read or change the tables directly',async()=>{
 const t=await start()
 for (const role of ['anon','authenticated']) {
  for (const table of ['purchases','corrections','products','days','forgotten','usual','wrong_words','wrong_rules'])
   await assert.rejects(t.as(role,'select * from sharing.'+table),/permission denied/)
  await assert.rejects(t.as(role,'select sharing.expire()'),/permission denied/)
 }
 await assert.rejects(t.as('authenticated','select public.forget($1)',[secret()]),/permission denied/)
 await assert.rejects(t.as('authenticated','select public.share($1)',[secret()]),/permission denied/)
})

test('usual gaps need 20 people with 12 weeks each',async()=>{
 const t=await start()
 const usual=()=>t.all('select product,days,people::int from sharing.usual')
 for (let i=0;i<20;i++) await t.share(secret(),habit(7,8,'eggs')) // seven weeks: fast buyers would come first
 for (let i=0;i<19;i++) await t.share(secret(),habit(21,6))
 assert.deepEqual(await usual(),[])
 const last=secret()
 await t.share(last,habit(21,6))
 assert.deepEqual(await usual(),[{product:'milk',days:21,people:20}])
 await t.forget(last)
 assert.deepEqual(await usual(),[])
})

test('usual gaps take the middle person, count a week once and leave out long gaps',async()=>{
 const t=await start()
 for (let i=0;i<21;i++) {
  const every=i<10?7:i<11?14:35
  await t.share(secret(),[...habit(every,every===35?4:14),...habit(every,every===35?4:14),...habit(49,4,'rice')])
 }
 assert.deepEqual(await t.all('select product,days from sharing.usual'),[{product:'milk',days:14}])
})

test('wrong words need five people, wrong rules show no words',async()=>{
 const t=await start()
 const one=secret()
 for (let i=0;i<9;i++) await t.share(one,[],[fix('tified')])
 for (let i=0;i<3;i++) await t.share(secret(),[],[fix('tified')])
 assert.deepEqual(await t.all('select * from sharing.wrong_words'),[])
 await t.share(secret(),[],[fix('tified')])
 assert.deepEqual(await t.all('select words,rule,people::int from sharing.wrong_words'),[{words:'tified',rule:'named',people:5}])
 const [rule]=await t.all('select * from sharing.wrong_rules')
 assert.deepEqual(Object.keys(rule).sort(),['corrections','rule','week'])
 assert.equal(Number(rule.corrections),13)
})

test('purchases expire after 24 months and corrections after 90 days',async()=>{
 const t=await start()
 await t.share(secret(),[buy(3),buy(3,'eggs')],[fix('old'),fix('new')])
 await t.db.query("update sharing.purchases set week=week-interval '25 months' where product='milk'")
 await t.db.query("update sharing.corrections set received=current_date-90 where words='old'")
 await t.db.query('insert into sharing.days values(current_date-91,1,1)')
 await t.db.query('select sharing.expire()')
 assert.deepEqual((await t.buys()).map(r=>r.product),['eggs'])
 assert.deepEqual((await t.fixes()).map(r=>r.words),['new'])
 assert.equal((await t.all('select * from sharing.days')).length,1)
})

test('the schema can be undone and run again',async()=>{
 const t=await start()
 await t.share(secret(),[buy()])
 await t.db.exec(read('rollback.sql'))
 assert.deepEqual(await t.all("select 1 from pg_namespace where nspname='sharing'"),[])
 assert.deepEqual(await t.all("select 1 from pg_proc where proname in ('share','forget')"),[])
 await t.db.exec(read('schema.sql'))
 await t.db.exec(read('products.sql'))
 await t.share(secret(),[buy()])
 assert.equal((await t.buys()).length,1)
})

test('the server list matches the list inside the app',()=>{
 const {sql}=require('./products.cjs')
 assert.equal(read('products.sql'),sql())
})

test('the list of usual gaps refuses numbers that should not ship',()=>{
 const {usual,header}=require('./usual.cjs')
 const products='# x\ndairy: milk, eggs\n'
 const milk={product:'milk',days:7,people:20}
 assert.equal(usual([milk,{product:'eggs',days:14,people:30}],products),header+'eggs: 14\nmilk: 7\n')
 assert.equal(usual([],products),header)
 for (const bad of [{people:19},{days:3},{days:60},{days:7.5},{product:'call dr smith'}])
  assert.throws(()=>usual([{...milk,...bad}],products))
})
