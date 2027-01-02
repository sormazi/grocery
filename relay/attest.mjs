import { X509Certificate } from 'node:crypto';
import { Buffer } from 'node:buffer';

// SHA-256 of Google roots from https://android.googleapis.com/attestation/root
// The third root, PQC Key Attestation CA1 (ML-DSA-87, valid from 2026-10-30), is not listed yet:
// Node can parse and verify it, but Cloudflare Workers' X509Certificate.publicKey throws
// "Unsupported key type" for ML-DSA-87 (tested with workerd 2026-12-29), so chains ending
// at it would fail in the relay and stores Workers. Add it when Workers support it.
const roots = new Set([
  'CE:DB:1C:B6:DC:89:6A:E5:EC:79:73:48:BC:E9:28:67:53:C2:B3:8E:E7:1C:E0:FB:E3:4A:9A:12:48:80:0D:FC',
  '6D:9D:B4:CE:6C:5C:0B:29:31:66:D0:89:86:E0:57:74:A8:77:6C:EB:52:5D:9E:43:29:52:0D:E1:2B:A4:BC:C0'
]);
// The app under its first id, and under the one it gets before the Play launch.
const packageNames = ['app.grocerylist.local', 'com.getwingding.app'];
function requireValid(ok) { if (!ok) throw Error('invalid attestation'); }

const HEX = /^[0-9a-f]{64}$/i;

/** One SHA-256 fingerprint as plain hex, or a list of them. Any broken entry makes the whole list empty. */
export function fingerprints(value) {
  let items;
  if (Array.isArray(value)) items = value;
  else if (typeof value === 'string') {
    const text = value.trim();
    if (!text) return [];
    if (text.startsWith('[')) {
      try { items = JSON.parse(text); } catch { return []; }
    } else if (text.includes(',')) items = text.split(',').map(part => part.trim());
    else items = [text];
  } else return [];
  if (!Array.isArray(items) || !items.length) return [];
  if (!items.every(item => typeof item === 'string' && HEX.test(item))) return [];
  return items.map(item => item.toLowerCase());
}

// Read only the signed Android key description, after X.509 verification.
function fields(bytes) {
  const result = [];
  for (let i = 0; i < bytes.length;) {
    let tag = bytes[i++] & 31;
    if (tag === 31) {
      tag = 0;
      do {
        requireValid(i < bytes.length && tag < 65536);
        tag = tag * 128 + (bytes[i++] & 127);
      } while (bytes[i-1] & 128);
    }
    let size = bytes[i++];
    if (size >= 128) {
      const n = size - 128;
      requireValid(n > 0 && n <= 3);
      size = bytes.readUIntBE(i, n);
      i += n;
    }
    requireValid(i + size <= bytes.length);
    result.push({ tag, data: bytes.subarray(i, i + size) });
    i += size;
  }
  return result;
}
const children = node => fields(node.data);
const sequence = bytes => children(fields(bytes)[0]);
function description(cert) {
  const extensions = children(sequence(cert.raw)[0]).find(n => n.tag === 3);
  if (!extensions) return;
  const ext = sequence(extensions.data).map(children)
    .find(parts => parts[0].data.toString('hex') === '2b06010401d679020111');
  if (ext) return sequence(ext.at(-1).data);
}

export async function attestedKey(header, signer, trusted = roots) {
  const signers = fingerprints(signer);
  requireValid(header.length <= 24000 && signers.length > 0);
  const parts = header.split(',');
  requireValid(parts.length >= 2 && parts.length <= 7);
  const chain = parts.map(s => new X509Certificate(Buffer.from(s,'base64')));
  requireValid(trusted.has(chain.at(-1).fingerprint256));
  for (let i = chain.length-2; i >= 0; i--) {
    const cert = chain[i], issuer = chain[i+1];
    requireValid(issuer.ca && cert.verify(issuer.publicKey) && cert.issuer === issuer.subject);
    requireValid(Date.parse(cert.validFrom) <= Date.now() && Date.now() <= Date.parse(cert.validTo));
    if (i) requireValid(!description(cert));
  }
  const [,security,,keySecurity,challenge,,software,hardware] = description(chain[0]);
  requireValid([1,2].includes(security.data[0]) && [1,2].includes(keySecurity.data[0]) && challenge.data.length === 32);
  const boot = sequence(children(hardware).find(n => n.tag === 704).data);
  requireValid(boot[1].data[0] === 255 && boot[2].data[0] === 0);
  const app = children(software).find(n => n.tag === 709);
  const [packages, digests] = sequence(children(app)[0].data);
  requireValid(children(packages).length === 1 && packageNames.includes(children(children(packages)[0])[0].data.toString()));
  requireValid(children(digests).length === 1 && signers.includes(children(digests)[0].data.toString('hex')));
  // Workers throw on redirect:'error'. With 'manual' a redirect is not ok, so it still fails.
  const response = await fetch('https://android.googleapis.com/attestation/status',
    { redirect:'manual', signal:AbortSignal.timeout(4000), cf:{cacheEverything:true,cacheTtl:1800} });
  requireValid(response.ok);
  const { entries } = await response.json();
  requireValid(entries && chain.every(c => !entries[c.serialNumber.toLowerCase().replace(/^0+/, '')]));
  return chain[0].publicKey;
}
