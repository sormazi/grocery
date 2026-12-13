import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { generateKeyPairSync, sign } from 'node:crypto';
import worker, { VoiceQuota } from './worker.mjs';

const db = new DatabaseSync(':memory:');
const env = { DAILY_CENTS:'10', GEMINI_API_KEY:'test' };
const ctx = { storage: { transactionSync: f => f(), sql: {
  exec(query,...args) {
    const rows = db.prepare(query).all(...args);
    return { toArray: () => rows };
  }
}}};
const quota = new VoiceQuota(ctx, env);
env.QUOTA = { idFromName: () => 'voice', get: () => ({
  fetch: (url,init) => quota.fetch(new Request(url,init))
}) };
const {publicKey,privateKey} = generateKeyPairSync('ec',{namedCurve:'prime256v1'});
env.GROCERY_DEVICE_PUBLIC_KEY = publicKey.export({format:'der',type:'spki'}).toString('base64');
const audio = Buffer.alloc(3244);
audio.write('RIFF');
audio.writeUInt32LE(audio.length-8,4);
audio.write('WAVEfmt ',8);
audio.write('1000000001000100803e0000007d000002001000',16,'hex');
audio.write('data',36);
audio.writeUInt32LE(audio.length-44,40);
let calls = 0;
global.fetch = async () => {
  calls++;
  return Response.json({candidates:[{content:{parts:[{text:'{"clear":["milk"],"review":[]}'}]}}]});
};
const now = Date.now();
async function send(time, extra={}) {
  const signature = sign('sha256',Buffer.concat([Buffer.from(String(time)), audio]),privateKey);
  return (await worker.fetch(new Request('https://example.com/infer',{method:'POST',body:audio,headers:{
    'content-length':String(audio.length),'content-type':'audio/wav','x-time':String(time),
    'x-signature':signature.toString('base64'), ...extra
  }}),env)).status;
}
assert.equal(await send(now,{'x-signature':'bad'}),401);
assert.equal(await send(now,{'x-attestation':'bad,bad'}),401);
assert.equal(await send(now-70000),401);
assert.equal(await send(now),200);
assert.equal(await send(now),409);
env.REVOKED=db.prepare("SELECT id FROM usage WHERE id!='global'").get().id;
assert.equal(await send(now+1),403);
env.REVOKED='';
env.DAILY_CENTS='1';
assert.equal(await send(now+2),429);
assert.equal(calls,1);
env.DAILY_CENTS='100';
for(let i=0;i<5;i++) assert.equal(quota.reserve('new',now+i,true,now),204);
assert.equal(quota.reserve('new',now+6,true,now),429);
for(let i=1;i<20;i++) assert.equal(quota.reserve('install'+i,now,true,now),204);
assert.equal(quota.reserve('overflow',now,true,now),429);
console.log('relay checks passed');
