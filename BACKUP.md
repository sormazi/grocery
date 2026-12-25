# Personal backup (Android 1.16)

Settings → `> backup/restore`. No account, network or new permission. Shared-list import (`exportPersonal`) is unrelated and must not be used as a backup.

## What is saved
`memory.db` remains the source of truth. An archive holds the exact `checklist` (order, checked state), `stock` and `events` rows (ids, sources, timestamps, trips, feedback, edits), plus ids of removed rows. It never holds shared caches, the sync journal, sign-in, stores, locations, reminders, voice data or settings. Checked, purchased and consumed stay distinct, and missing history is never inferred.

## Schema 4 (`memory.db` only)
- `events.uid`: random identity assigned once on upgrade, then by trigger. Row ids are reused after an erase and collide between phones, so they are never used as identity.
- `retired(kind,id,target)`: maintained by triggers when an event, list row or home item disappears (delete, undo, confirm, erase history). It holds ids only, no names. `target` records a home item merged into another by name.
- Shared caches get the version bump and nothing else.
- versionCode is 24 so Android refuses to install an older build over schema 4.

## File format 1
`GROCERYB` (8) · version `1` (1) · PBKDF2 rounds, big-endian int (4) · salt (16) · nonce (12) · AES-256-GCM ciphertext with 16-byte tag.
The key is PBKDF2-HMAC-SHA256 over the UTF-8 phrase after NFKC and trim, 600,000 rounds. The 41-byte header is additional authenticated data. Plaintext is gzipped JSON: `kind`, `format`, `id`, `created`, `checklist`, `stock`, `events`, `retired`. Limits: 8 MiB file, 32 MiB content, checked on save as well as restore.

## Restore rules
1. Authenticate, parse strictly, then dry-run the real merge in a rolled-back transaction. That is the preview.
2. Confirm re-checks that the database still equals the previewed state, applies in one transaction, verifies that all earlier rows are intact, then commits.
3. Restore only adds. A row present here keeps this phone's version. A retired id stays removed. A same-named home item absorbs the archived one, and its purchases follow.
4. On an empty phone row ids are kept exactly. Otherwise archived events are appended in order and identified by uid.
5. Confirm purchases, undo and home edits wait from the start of a restore until its rows are on screen. `confirm` and `revert` also refuse to write when home differs from what the trip expects.

A lost phrase cannot be recovered. Files saved before an erase still contain that history, and a new phone has no record of the erase unless a newer backup is restored first.

## Private cloud snapshots: not included
There is no local Supabase stack on the build machine, and live infrastructure is out of scope, so authorization, Storage and account deletion could not be verified. Remaining work:
- Private bucket or table with owner-only RLS, size limits and bounded retention, tested with two users against a local Supabase stack.
- Compare-and-swap head per account with stable snapshot ids; upload the sealed archive only.
- Phrase kept on the device with Android Keystore, opt-in, bound to the signed-in uid and cleared on sign-out or account switch.
- Offline retry, last-success status, explicit restore on a new install, delete backup.
- `grocery_v2('delete')` removes `auth.users` only. Storage objects would need deletion through the Storage API before that.
