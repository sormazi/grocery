import { Buffer } from 'node:buffer';
import { createPublicKey, verify } from 'node:crypto';
import { infer } from './gemini.mjs';

const seen = new Map();

export default {
  async fetch(request, env) {
    const fail = status => new Response(null, { status });
    if (request.method !== 'POST' || new URL(request.url).pathname !== '/infer') return fail(404);
    if (!env.GROCERY_DEVICE_PUBLIC_KEY || !env.GEMINI_API_KEY) return fail(403);
    const size = Number(request.headers.get('content-length'));
    if (!Number.isInteger(size) || size <= 44 || size > 640044 ||
        request.headers.get('content-type') !== 'audio/wav') return fail(400);
    const time = request.headers.get('x-time');
    if (!/^\d{13}$/.test(time) || Math.abs(Date.now() - Number(time)) > 60000) return fail(401);
    const audio = Buffer.from(await request.arrayBuffer());
    const signature = Buffer.from(request.headers.get('x-signature') ?? '', 'base64');
    const key = createPublicKey({ key: Buffer.from(env.GROCERY_DEVICE_PUBLIC_KEY, 'base64'), format: 'der', type: 'spki' });
    if (!verify('sha256', Buffer.concat([Buffer.from(time), audio]), key, signature)) return fail(401);
    for (const [id, expires] of seen) if (expires < Date.now()) seen.delete(id);
    if (seen.has(time)) return fail(409);
    seen.set(time, Number(time) + 60000);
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
