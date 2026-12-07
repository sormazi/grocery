import { createServer } from 'node:http';
import { timingSafeEqual } from 'node:crypto';
import { pathToFileURL } from 'node:url';

const maxBytes = 256 * 1024; // A 20-second mono AAC clip is typically under 100 KiB.
const prompt = 'A spoken grocery list. Write commas between grocery items, including items separated by a pause. Preserve multiword items such as peanut butter and mac and cheese. Transcribe the spoken separator next.';

export function createRelay({ token, transcribe }) {
  const expected = Buffer.from('Bearer ' + token);
  return createServer(async (request, response) => {
    const reply = (code, data) => {
      response.writeHead(code, { 'content-type': 'application/json', 'cache-control': 'no-store' });
      response.end(JSON.stringify(data));
    };
    if (request.method !== 'POST' || request.url !== '/transcribe') {
      reply(404, { error: 'Not found' });
      return;
    }
    const received = Buffer.from(request.headers.authorization ?? '');
    if (received.length !== expected.length || !timingSafeEqual(received, expected)) {
      reply(401, { error: 'Unauthorized' });
      return;
    }
    if (request.headers['content-type'] !== 'audio/mp4') {
      reply(415, { error: 'Expected audio/mp4' });
      return;
    }
    const length = Number(request.headers['content-length']);
    if (!Number.isSafeInteger(length) || length < 1 || length > maxBytes) {
      reply(413, { error: 'Invalid clip size' });
      return;
    }
    try {
      const chunks = [];
      let bytes = 0;
      for await (const chunk of request) {
        bytes += chunk.length;
        if (bytes > maxBytes) {
          reply(413, { error: 'Clip too large' });
          return;
        }
        chunks.push(chunk);
      }
      if (bytes !== length) {
        reply(400, { error: 'Incomplete clip' });
        return;
      }
      const text = await transcribe(Buffer.concat(chunks), prompt);
      reply(200, { text });
    } catch {
      reply(502, { error: 'Transcription unavailable' });
    }
  });
}

async function openAITranscription(audio, hint, apiKey) {
  const form = new FormData();
  form.set('file', new Blob([audio], { type: 'audio/mp4' }), 'grocery.m4a');
  form.set('model', 'gpt-transcribe');
  form.set('prompt', hint);
  const result = await fetch('https://api.openai.com/v1/audio/transcriptions', {
    method: 'POST',
    headers: { Authorization: 'Bearer ' + apiKey },
    body: form,
    signal: AbortSignal.timeout(20_000),
    redirect: 'error'
  });
  if (!result.ok) throw new Error('Upstream error');
  const { text } = await result.json();
  if (typeof text !== 'string') throw new Error('Missing transcript');
  return text;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const key = process.env.OPENAI_API_KEY;
  const token = process.env.GROCERY_RELAY_TOKEN;
  if (!key || !token || token.length < 32) {
    throw new Error('Set OPENAI_API_KEY and a random GROCERY_RELAY_TOKEN of at least 32 characters');
  }
  const port = Number(process.env.PORT ?? 8787);
  createRelay({ token, transcribe: (audio, hint) => openAITranscription(audio, hint, key) })
    .listen(port, '127.0.0.1', () => console.log('Grocery relay listening on loopback port ' + port));
}
