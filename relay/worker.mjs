import { Buffer } from 'node:buffer';
import { createPublicKey, verify, createHash } from 'node:crypto';
import { infer, draft as draftItems } from './gemini.mjs';

import { attestedKey } from './attest.mjs';
export { VoiceQuota } from './quota.mjs';

async function draftRequest(request, env, fail) {
  const size = Number(request.headers.get('content-length'));
  if (!Number.isInteger(size) || size < 1 || size > 400 ||
      request.headers.get('content-type') !== 'application/json') return fail(400);
  const time = request.headers.get('x-time');
  if (!/^\d{13}$/.test(time) || Math.abs(Date.now() - Number(time)) > 60000) return fail(401);
  const body = Buffer.from(await request.arrayBuffer());
  if (body.length !== size) return fail(400);
  let input;
  try { input = JSON.parse(body.toString('utf8')); } catch { return fail(400); }
  if (!input || typeof input !== 'object' || Array.isArray(input) ||
      Object.keys(input).length !== 2 || !Object.hasOwn(input, 'meal') || !Object.hasOwn(input, 'people')) return fail(400);
  if (typeof input.meal !== 'string') return fail(400);
  const meal = input.meal.trim();
  if (meal.length < 1 || meal.length > 60 || /[\p{Cc}\u2028\u2029]/u.test(meal)) return fail(400);
  if (!Number.isInteger(input.people) || input.people < 1 || input.people > 50) return fail(400);
  const signature = Buffer.from(request.headers.get('x-signature') ?? '', 'base64');
  const chain = request.headers.get('x-attestation');
  let id;
  try {
    const key = chain ? await attestedKey(chain,env.APK_SIGNER) :
      createPublicKey({ key: Buffer.from(env.GROCERY_DEVICE_PUBLIC_KEY, 'base64'), format: 'der', type: 'spki' });
    if (!verify('sha256', Buffer.concat([Buffer.from(time), Buffer.from('\n/draft\n'), body]), key, signature)) return fail(401);
    id = createHash('sha256').update(key.export({format:'der',type:'spki'})).digest('hex');
  } catch { return fail(401); }
  const quota = env.QUOTA.get(env.QUOTA.idFromName('draft'));
  const result = await quota.fetch('https://quota/draft', {
    method:'POST', body:JSON.stringify({id,time:Number(time),automatic:!!chain})
  });
  if (!result.ok) return fail(result.status);
  const start = performance.now();
  const metrics = {
    event: 'grocery_draft', model: 'gemini-3.1-flash-lite', status: 200,
    input: null, audioTokens: null, output: null, thinking: null, total: null, estimatedUsd: null
  };
  try {
    return Response.json({items: await draftItems(meal, input.people, env.GEMINI_API_KEY, metrics)},
      { headers: { 'cache-control': 'no-store' } });
  } catch (error) {
    metrics.status = error.status === 429 ? 429 : 502;
    return fail(metrics.status);
  } finally {
    metrics.latencyMs = Math.round(performance.now() - start);
    console.log(metrics);
  }
}

export default {
  async fetch(request, env) {
    const fail = status => new Response(null, { status });
    const path = new URL(request.url).pathname;
    if (request.method !== 'POST' || path !== '/infer' && path !== '/draft') return fail(404);
    if (!env.QUOTA || !env.GEMINI_API_KEY) return fail(403);
    if (path === '/draft') return draftRequest(request, env, fail);
    const size = Number(request.headers.get('content-length'));
    if (!Number.isInteger(size) || size <= 44 || size > 640044 ||
        request.headers.get('content-type') !== 'audio/wav') return fail(400);
    const time = request.headers.get('x-time');
    if (!/^\d{13}$/.test(time) || Math.abs(Date.now() - Number(time)) > 60000) return fail(401);
    const audio = Buffer.from(await request.arrayBuffer());
    // Only the application's fixed 16 kHz mono PCM layout fits the budget.
    if (audio.length !== size || size % 2 || audio.toString('ascii',0,4) !== 'RIFF' ||
        audio.readUInt32LE(4) !== size-8 || audio.toString('ascii',8,16) !== 'WAVEfmt ' ||
        audio.toString('hex',16,36) !== '1000000001000100803e0000007d000002001000' ||
        audio.toString('ascii',36,40) !== 'data' || audio.readUInt32LE(40) !== size-44) return fail(400);
    const signature = Buffer.from(request.headers.get('x-signature') ?? '', 'base64');
    const chain = request.headers.get('x-attestation');
    let id;
    try {
      const key = chain ? await attestedKey(chain,env.APK_SIGNER) :
        createPublicKey({ key: Buffer.from(env.GROCERY_DEVICE_PUBLIC_KEY, 'base64'), format: 'der', type: 'spki' });
      if (!verify('sha256', Buffer.concat([Buffer.from(time), audio]), key, signature)) return fail(401);
      id = createHash('sha256').update(key.export({format:'der',type:'spki'})).digest('hex');
    } catch { return fail(401); }
    const quota = env.QUOTA.get(env.QUOTA.idFromName('voice'));
    const result = await quota.fetch('https://quota/check', {
      method:'POST', body:JSON.stringify({id,time:Number(time),automatic:!!chain})
    });
    if (!result.ok) return fail(result.status);
    const start = performance.now();
    const metrics = {
      event: 'grocery_inference', model: 'gemini-3.1-flash-lite', status: 200,
      input: null, audioTokens: null, output: null, thinking: null, total: null, estimatedUsd: null
    };
    try {
      return Response.json(await infer(audio, env.GEMINI_API_KEY, metrics), { headers: { 'cache-control': 'no-store' } });
    } catch (error) {
      metrics.status = error.status === 429 ? 429 : 502;
      return fail(metrics.status);
    } finally {
      metrics.latencyMs = Math.round(performance.now() - start);
      console.log(metrics);
    }
  }
};
