// Journals written by today's app: claims, chat 'from' lists and unknown fields.
// The browser replay (grocery_items) must ignore all of them and keep every item the same.
const {PGlite}=require('@electric-sql/pglite')
const assert=require('node:assert/strict')
const {randomUUID:id}=require('node:crypto')
const read=p=>require('fs').readFileSync(__dirname+'/../'+p,'utf8')

async function open() {
 const db=new PGlite(),a=id()
 await db.exec(`create role anon; create role authenticated; create schema auth;
 create table auth.users(id uuid primary key,email text);
 create function auth.uid() returns uuid language sql as $$select nullif(current_setting('test.uid',true),'')::uuid$$;
 insert into auth.users values ('${a}','a@x');
 create publication supabase_realtime;`)
 for (const file of ['migrations/202612150001_household.sql','migrations/202612240002_lists.sql','guest/schema.sql','guest/rollback.sql','guest/schema.sql']) await db.exec(read(file))
 return {db,a}
}

require('node:test')('the browser replay ignores claims and unknown fields written by today\'s app',async()=>{
 const {db,a}=await open()
 const milk='10000000-0000-0000-0000-000000000001'
 const eggs='10000000-0000-0000-0000-000000000002'
 const bread='10000000-0000-0000-0000-000000000003'
 const add='11000000-0000-0000-0000-000000000001'
 const claim='11000000-0000-0000-0000-000000000002'
 const unclaim='11000000-0000-0000-0000-000000000003'
 const edit='11000000-0000-0000-0000-000000000004'
 const check='11000000-0000-0000-0000-000000000005'
 const buy='11000000-0000-0000-0000-000000000006'
 const undo='11000000-0000-0000-0000-000000000007'
 const stock='11000000-0000-0000-0000-000000000008'
 const patch='11000000-0000-0000-0000-000000000009'
 const ops=[
  // Today's listOperation writes 'from' for an item made from a chat line, and may add unknown fields.
  {id:add,time:1,kind:'list',futureField:{v:2},rows:[
    {id:milk,name:'Milk',done:false,action:'add',source:'manual',unknownRowField:'ignored'},
    {id:eggs,name:'2 eggs',done:false,action:'add',source:'typed'},
    {id:bread,name:'bread',done:false,action:'add',source:'chat',from:['line-1']}
  ]},
  // Claims are list changes. The browser replay must skip them.
  {id:claim,time:2,kind:'list',rows:[{id:milk,name:'Milk',done:false,action:'claim',source:'manual'}]},
  {id:unclaim,time:3,kind:'list',rows:[{id:milk,name:'Milk',done:false,action:'unclaim',source:'manual'}]},
  {id:edit,time:4,kind:'list',unknown:['x'],rows:[{id:bread,name:'sourdough bread',done:false,action:'edit',source:'manual'}]},
  {id:check,time:5,kind:'list',rows:[{id:bread,name:'sourdough bread',done:true,action:'check',source:'manual'}]},
  {id:buy,time:6,kind:'buy',device:'phone',rows:[{id:bread,name:'sourdough bread',done:true}]},
  {id:undo,time:7,kind:'undo',trip:buy,note:'ignored'},
  // Home items with room/place and unknown fields.
  {id:stock,time:8,kind:'import',rows:[],sales:[],unknown:'value',stock:[
    {id:'20000000-0000-0000-0000-000000000001',name:'soap',room:'bathroom',place:'medicine',level:'have',extra:true},
    {id:'20000000-0000-0000-0000-000000000002',name:'pills',room:'bathroom',place:'self-care',level:'low'}
  ]},
  {id:patch,time:9,kind:'stock',stock:'20000000-0000-0000-0000-000000000001',unknown:1,
    patch:{name:'soap',room:'bathroom',place:'baby',level:'low'}},
  {id:'11000000-0000-0000-0000-000000000010',time:10,kind:'list',rows:[{id:bread,name:'sourdough bread',done:false,action:'claim',source:'manual',who:'a'}]},
  {id:'11000000-0000-0000-0000-000000000011',time:11,kind:'list',rows:[{id:eggs,name:'3 eggs',done:false,action:'edit',source:'manual'}]}
 ]
 await db.exec('reset role')
 await db.query("select set_config('test.uid',$1,false)",[a])
 await db.exec('set role authenticated')
 const house=(await db.query('select public.grocery_v2($1,$2,$3,0,$4,$5) r',['create',null,null,'[]',JSON.stringify({name:'home'})])).rows[0].r.house
 await db.exec('reset role')
 await db.query(`insert into public.house_changes(household,seq,op,actor,payload)
  select $1,n,(o->>'id')::uuid,$2,o from jsonb_array_elements($3::jsonb) with ordinality x(o,n)`,
  [house,a,JSON.stringify(ops)])
 const got=(await db.query('select public.grocery_items($1) r',[house])).rows[0].r
 const tidy=got.map(({id,name,done})=>({id,name,done})).sort((x,y)=>x.id<y.id?-1:1)
 assert.deepEqual(tidy,[
  {id:milk,name:'milk',done:false},
  {id:eggs,name:'3 eggs',done:false},
  {id:bread,name:'sourdough bread',done:true}
 ])
 await db.close()
})
