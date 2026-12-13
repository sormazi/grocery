import { createServer } from 'node:http';
import { createPublicKey, verify } from 'node:crypto';
import { pathToFileURL } from 'node:url';

import { infer } from './gemini.mjs';
export { infer };

export function server(publicKey, predict) {
  const seen = new Map();
  return createServer({ requestTimeout: 15000 }, async (req, res) => {
    function reply(code, data = {}) {
      res.writeHead(code, { 'content-type': 'application/json', 'cache-control': 'no-store' });
      res.end(JSON.stringify(data));
    }
    if (req.method !== 'POST' || req.url !== '/infer') return reply(404);
    const size = Number(req.headers['content-length']);
    if (!Number.isInteger(size) || size <= 44 || size > 640044 || req.headers['content-type'] !== 'audio/wav') return reply(400);
    const timestamp = req.headers['x-time'];
    if (!/^\d{13}$/.test(timestamp) || Math.abs(Date.now() - Number(timestamp)) > 60000) return reply(401);
    try {
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      const audio = Buffer.concat(chunks);
      const signature = Buffer.from(req.headers['x-signature'] ?? '', 'base64');
      if (!verify('sha256', Buffer.concat([Buffer.from(timestamp), audio]), publicKey, signature)) return reply(401);
      for (const [id, expires] of seen) if (expires < Date.now()) seen.delete(id);
      if (seen.has(timestamp)) return reply(409);
      seen.set(timestamp, Number(timestamp) + 60000);
      reply(200, await predict(audio));
    } catch {
      reply(502);
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const { GEMINI_API_KEY, GROCERY_DEVICE_PUBLIC_KEY, PORT } = process.env;
  if (!GEMINI_API_KEY || !GROCERY_DEVICE_PUBLIC_KEY) throw Error('Missing relay configuration');
  const publicKey = createPublicKey({ key: Buffer.from(GROCERY_DEVICE_PUBLIC_KEY, 'base64'), format: 'der', type: 'spki' });
  server(publicKey, audio => infer(audio, GEMINI_API_KEY)).listen(Number(PORT || 8788), '127.0.0.1');
}
