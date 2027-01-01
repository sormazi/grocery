// Run with: node relay/attest.test.mjs
import assert from 'node:assert/strict';
import { X509Certificate } from 'node:crypto';
import { attestedKey, fingerprints } from './attest.mjs';

// A made-up phone's certificates in the layout of a real one, under a test root. Valid until 2036.
const root = '63:13:82:55:DF:A3:E1:C1:ED:8B:4C:CA:C3:98:57:12:E6:24:6A:A9:7D:64:1B:83:06:16:7C:80:90:18:5F:E6';
const chain = [
  'MIICGDCCAb2gAwIBAgIUevi9b1odqkFPszZYcSskk7Gl82MwCgYIKoZIzj0EAwIwDjEMMAoGA1UEAwwDa2V5MB4XDTI2MTIyNzAwNDk0NFoXDTM2MTIyNTAwNDk0NFowDzENMAsGA1UEAwwEbGVhZjBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABCl31b825858lThpF3aBphbkV9rdS+yTwj3L8aZGXLU6bFJ7TgCBc4Ux8zFUKKfUUbodq8V9yWxACURsar3RM1ijgfcwgfQwDAYDVR0TAQH/BAIwADCB4wYKKwYBBAHWeQIBEQSB1DCB0QICASwKAQECAgEsCgEBBCCvHJiqVaI01Lqtu2Q7qoiBUVW/8a7ZPYPxObsYS93aCwQAMEu/hUVHBEUwQzEdMBsEFWFwcC5ncm9jZXJ5bGlzdC5sb2NhbAICABgxIgQglhNQFZGS2sLPHFGn2YlY4VbbfX5Wny9xEpiR9+mPplkwUL+FQEwwSgQgM1lxneYeU05Df0K25M+nRPUO80Bq9cgcfYS4vG6Jmu4BAf8KAQAEIHF5gaRsySS1ENCOUjoQhMp4/hlO0KYx4SEY6k5rCQ+oMAoGCCqGSM49BAMCA0kAMEYCIQCZcpmePa5PrzvLNBbXjBr/t3HCw+XLTAkL0zDhKR3BxAIhAOdh15iWxL8px3QRsa6e1B6mZgvZvOuEkmXJX7kEAJJX',
  'MIIBUDCB16ADAgECAhRBRApiQm4i+TFJJ5jHdR9ablPwVDAKBggqhkjOPQQDAzAOMQwwCgYDVQQDDANtaWQwHhcNMjYxMjI3MDA0OTQ0WhcNMzYxMjI1MDA0OTQ0WjAOMQwwCgYDVQQDDANrZXkwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAASgvR2KS+1BjoPs0V1OevAGx1a7C5PVSkcz8zRKbSqeAm2s/OqmETZ1n1BkZ81TVti8Vju6OuMxU6MOk5HuotdNoxMwETAPBgNVHRMBAf8EBTADAQH/MAoGCCqGSM49BAMDA2gAMGUCMQDiNeUC6Ahz4vavKDkfK/mH5ZHOsXocGYLDPKwh2HNBTdlilKeArHgs/03mOiURmv4CMFDvH31o1DYXae4Vg1JJcJNXlspQN9bSaRTokf++VKBksOg++dEFIOn6BpSfEXy1ng==',
  'MIIBbjCB9aADAgECAhQFxd3/CJ3pUzYVwQX3hMS5FsfmATAKBggqhkjOPQQDAzAPMQ0wCwYDVQQDDARyb290MB4XDTI2MTIyNzAwNDk0NFoXDTM2MTIyNTAwNDk0NFowDjEMMAoGA1UEAwwDbWlkMHYwEAYHKoZIzj0CAQYFK4EEACIDYgAExXVlkGmy1lDyQxwNcbVrTNPcDX26qzEu4ywjb6+7pGsg/lTgfdGi+87u58mXZXyOjizTmTQnfq7v9lxkWBvcdAgZmlQgGBymC2W9QyADlq8iHWFPPKJrZ7l83qTzgW76oxMwETAPBgNVHRMBAf8EBTADAQH/MAoGCCqGSM49BAMDA2gAMGUCMQCx3rMXO8WvOpOQMHlod7wVTN64u+Tmtwc1N3D7+vyfAkGM7HtXY76HhPzCD8mMQc4CMBhSSwW8hynWfyWRvHOjZ9wJtlXyadiFJk47fzOF0sqM1YWONtfhNEO+jDbIEVu7Bg==',
  'MIIBbzCB9qADAgECAhRxSruRNjwwm8b/dJsOxt9MR4EjWjAKBggqhkjOPQQDAzAPMQ0wCwYDVQQDDARyb290MB4XDTI2MTIyNzAwNDk0NFoXDTM2MTIyNTAwNDk0NFowDzENMAsGA1UEAwwEcm9vdDB2MBAGByqGSM49AgEGBSuBBAAiA2IABKioqceCYgKlA0APABFXfaZ3iDlvsQG7w2e0hOXxtMVJgvrSlhKQ+eDSigNH9T9KKqm8SUNdf7AZaaLGs9LeaA4xWpjScnt3Pdeptz1ERxErdrRv83A1eUS3UcDu5XJ+YqMTMBEwDwYDVR0TAQH/BAUwAwEB/zAKBggqhkjOPQQDAwNoADBlAjEA0NWG1LI60JC2I9/xDLRITZqeheQVHE+GIP1DKlGaEXHzekwqqvcLuoqqP5cJqMdSAjBIIjC70MfxWHyhc9qVAdMQ4IWV637cv2ikGy5qqGxT0rr8IyrJC5hMtDEmUoCB3fI='
];
const signer = '961350159192dac2cf1c51a7d98958e156db7d7e569f2f71129891f7e98fa659', header = chain.join(',');
// A second made-up chain under its own root with a different application certificate digest.
const newSigner = 'b'.repeat(64);
const newRoot = '73:16:5A:F3:23:48:1F:E1:BA:DB:4D:E3:07:C9:7B:54:EC:90:30:84:1C:B4:FF:68:23:F4:E1:C3:B8:C7:D0:DA';
const newChain = [
  'MIICFjCCAbygAwIBAgIJALTbvt8F5ualMAkGByqGSM49BAEwHDEaMBgGA1UEAwwRR3JvY2VyeSBUZXN0IFJvb3QwHhcNMjYxMjMxMjEyMTUyWhcNMzYxMjI4MjEyMTUyWjAPMQ0wCwYDVQQDDARsZWFmMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEp6MYjEpcf765tw2rjNLCjR9KkkpGB/D+TSQR4meIsdt2lxbfVwBexnW/6YdOV9ATLw5JwSyT5dv7wfDvBgXjhKOB9DCB8TAJBgNVHRMEAjAAMIHjBgorBgEEAdZ5AgERBIHUMIHRAgIBLAoBAQICASwKAQEEIK8cmKpVojTUuq27ZDuqiIFRVb/xrtk9g/E5uxhL3doLBAAwS7+FRUcERTBDMR0wGwQVYXBwLmdyb2NlcnlsaXN0LmxvY2FsAgIAGDEiBCC7u7u7u7u7u7u7u7u7u7u7u7u7u7u7u7u7u7u7u7u7uzBQv4VATDBKBCAzWXGd5h5TTkN/Qrbkz6dE9Q7zQGr1yBx9hLi8boma7gEB/woBAAQgcXmBpGzJJLUQ0I5SOhCEynj+GU7QpjHhIRjqTmsJD6gwCQYHKoZIzj0EAQNJADBGAiEA0NAA0t70VtdRQgPDe/TOixY6u7/KiQgF50ZtqNgRE7YCIQDj7D+4QiG4k5jXrRHL6qlTiEU7rTtPl4EbWpcAAcp7+A==',
  'MIIBUTCB+KADAgECAgkA4u0aKDJ1250wCgYIKoZIzj0EAwIwHDEaMBgGA1UEAwwRR3JvY2VyeSBUZXN0IFJvb3QwHhcNMjYxMjMxMjEyMTUyWhcNMzYxMjI4MjEyMTUyWjAcMRowGAYDVQQDDBFHcm9jZXJ5IFRlc3QgUm9vdDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABNrVtUX7ggKdZIHfGE3tIZTNauFyQ+CvP6NcBHjaS0xzMtyADwxaCO8Dgj0tuYOa4JM6Lbibrm96T8DkT+JwvtSjIzAhMA8GA1UdEwEB/wQFMAMBAf8wDgYDVR0PAQH/BAQDAgIEMAoGCCqGSM49BAMCA0gAMEUCIGQ2lbgcdB/BFMxNyEMC6ar+n12uThvPiHiRYEzO71/xAiEA9dewVUY378EYn/9S82TIa3iH23jRuV5Srk3+rr0fxLQ='
].join(',');

let entries = {}, status = 200;
global.fetch = async (url, init) => {
  if (init.redirect === 'error') throw TypeError('Invalid redirect value'); // as Cloudflare does
  return Response.json({ entries }, { status });
};
const check = (sent = header, by = signer, trusted = new Set([root])) => attestedKey(sent, by, trusted);

const key = new X509Certificate(Buffer.from(chain[0], 'base64')).publicKey;
const newKey = new X509Certificate(Buffer.from(newChain.split(',')[0], 'base64')).publicKey;
assert.ok((await check()).equals(key), 'a genuine phone is let in');
assert.ok((await check(header, [signer, newSigner])).equals(key), 'the old certificate matches in a two-entry list');
assert.ok((await attestedKey(newChain, [signer, newSigner], new Set([newRoot]))).equals(newKey), 'a new certificate matches in a two-entry list');
assert.ok((await check(header, signer.toUpperCase())).equals(key), 'fingerprints are case-insensitive');
assert.deepEqual(fingerprints(''), []);
assert.deepEqual(fingerprints([]), []);
assert.deepEqual(fingerprints([signer, 'bad']), []);
assert.deepEqual(fingerprints([signer, newSigner]), [signer, newSigner]);
assert.deepEqual(fingerprints(`${signer},${newSigner}`), [signer, newSigner]);
assert.deepEqual(fingerprints(JSON.stringify([signer, newSigner])), [signer, newSigner]);
await assert.rejects(check(header, 'c'.repeat(64)), /invalid attestation/, 'an unknown fingerprint is refused');
await assert.rejects(check(header, [newSigner]), /invalid attestation/, 'an unknown entry in a list is refused');
await assert.rejects(check(header, []), /invalid attestation/, 'an empty list refuses everyone');
await assert.rejects(check(header, ''), /invalid attestation/, 'an empty value refuses everyone');
await assert.rejects(check(header, [signer, 'bad']), /invalid attestation/, 'a broken entry refuses everyone');
await assert.rejects(check(header, [signer, 'g'.repeat(64)]), /invalid attestation/, 'a non-hex entry refuses everyone');
// The chain ends at the test root, which is not in the default roots.
await assert.rejects(attestedKey(header, signer), /invalid attestation/, 'a chain ending at an unknown root is refused');
await assert.rejects(check(header, 'a'.repeat(64)), 'another app');
await assert.rejects(check([chain[0], ...chain.slice(2)].join(',')), 'a gap in the chain');
entries = { [new X509Certificate(Buffer.from(chain[1], 'base64')).serialNumber.toLowerCase().replace(/^0+/, '')]: { status: 'REVOKED' } };
await assert.rejects(check(), 'revoked by Google');
entries = {};
status = 302;
await assert.rejects(check(), 'a redirect is not an answer');
