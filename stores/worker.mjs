import { Buffer } from 'node:buffer';
import { verify, createHash } from 'node:crypto';
import { attestedKey } from '../relay/attest.mjs';
import * as google from './google.mjs';
import * as overture from './overture.mjs';
export { StoreQuota } from './quota.mjs';

const providers = { google, overture };
const { kinds } = overture;

const ops = {
  near: q => Number.isFinite(q.lat) && Math.abs(q.lat) <= 90 && Number.isFinite(q.lon) && Math.abs(q.lon) <= 180 &&
    Array.isArray(q.kinds) && q.kinds.length > 0 && q.kinds.length <= kinds.length &&
    q.kinds.every(kind => kinds.includes(kind)),
  describe: q => typeof q.id === 'string' && /^[\w-]{1,512}$/.test(q.id)
};

export const handler = keyFor => async (request, env) => {
  const fail = status => new Response(null, { status });
  if (request.method !== 'POST' || new URL(request.url).pathname !== '/stores') return fail(404);
  if (!env.QUOTA || !Object.hasOwn(providers, env.PROVIDER) || !providers[env.PROVIDER].ready(env)) return fail(403);
  const size = Number(request.headers.get('content-length'));
  if (!Number.isInteger(size) || size <= 0 || size > 2000) return fail(400);
  const time = request.headers.get('x-time');
  if (!/^\d{13}$/.test(time) || Math.abs(Date.now() - Number(time)) > 60000) return fail(401);
  const body = Buffer.from(await request.arrayBuffer());
  if (body.length !== size) return fail(400);
  let id;
  try {
    const key = await keyFor(request.headers.get('x-attestation') ?? '', env.APK_SIGNER);
    const signature = Buffer.from(request.headers.get('x-signature') ?? '', 'base64');
    if (!verify('sha256', Buffer.concat([Buffer.from(time), body]), key, signature)) return fail(401);
    id = createHash('sha256').update(key.export({ format: 'der', type: 'spki' })).digest('hex');
  } catch { return fail(401); }
  let query;
  try { query = JSON.parse(body); } catch { return fail(400); }
  if (!query || !Object.hasOwn(ops, query.op) || !ops[query.op](query)) return fail(400);
  const quota = await env.QUOTA.get(env.QUOTA.idFromName('stores')).fetch('https://quota/check', {
    method: 'POST', body: JSON.stringify({ id, time: Number(time), op: query.op })
  });
  if (!quota.ok) return fail(quota.status);
  try {
    // Phones keep a store for weeks, so one found through Overture is still described by it after a switch.
    const provider = query.op === 'describe' && overture.owns(query.id) ? overture : providers[env.PROVIDER];
    const result = await provider[query.op](query, env);
    return Response.json(result, { headers: { 'cache-control': 'no-store' } });
  } catch (error) {
    // Never log the query: it holds a location.
    console.log({ event: 'stores_failed', op: query.op, error: error.message });
    return fail(502);
  }
};
export default { fetch: handler(attestedKey) };
