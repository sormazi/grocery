# Personal backup (Android 1.16)

Settings → `> backup`, then `> export file` or `> restore`. A backup file needs no account, network or permission. Online backup is described at the end. Shared-list import (`exportPersonal`) is unrelated and must not be used as a backup.

## What is saved
`memory.db` remains the source of truth. An archive holds the exact `checklist` (order, checked state), `stock` and `events` rows (ids, sources, timestamps, trips, feedback, edits), plus ids of removed rows. A file never holds shared caches, the sync journal, sign-in, stores, locations, reminders, voice data or settings. Checked, purchased and consumed stay distinct, and missing history is never inferred.

## Schema 4 (`memory.db` only)
- `events.uid`: random identity assigned once on upgrade, then by trigger. Row ids are reused after an erase and collide between phones, so they are never used as identity.
- `retired(kind,id,target)`: maintained by triggers when an event, list row or home item disappears (delete, undo, confirm, erase history). It holds ids only, no names. `target` records a home item merged into another by name.
- Shared caches get the version bump and nothing else.
- versionCode is 24 or higher so Android refuses to install an older build over schema 4.

## File format 1
`GROCERYB` (8) · version `1` (1) · PBKDF2 rounds, big-endian int (4) · salt (16) · nonce (12) · AES-256-GCM ciphertext with 16-byte tag.
The key is PBKDF2-HMAC-SHA256 over the UTF-8 phrase after NFKC and trim, 600,000 rounds. The 41-byte header is additional authenticated data. Plaintext is gzipped JSON: `kind`, `format`, `id`, `created`, `checklist`, `stock`, `events`, `retired`. A `stock` row has `place`, the category, and `room`, the nearest one that releases with only four know. A row without `place` was written by one of those. Limits: 8 MiB file, 32 MiB content, checked on save as well as restore.

## Restore rules
1. Authenticate, parse strictly, then dry-run the real merge in a rolled-back transaction. That is the preview.
2. Confirm re-checks that the database still equals the previewed state, applies in one transaction, verifies that all earlier rows are intact, then commits.
3. Restore only adds. A row present here keeps this phone's version. A retired id stays removed. A same-named home item absorbs the archived one, and its purchases follow.
4. On an empty phone row ids are kept exactly. Otherwise archived events are appended in order and identified by uid.
5. Confirm purchases, undo and home edits wait from the start of a restore until its rows are on screen. `confirm` and `revert` also refuse to write when home differs from what the trip expects.

A lost phrase cannot be recovered. Files saved before an erase still contain that history, and a new phone has no record of the erase unless a newer backup is restored first.

## Online backup
Optional, off until someone turns it on, and hidden unless the build sets `GROCERY_CLOUD_BACKUP=true`. It uses the email sign-in shared lists already use. Code: `Cloud.kt`, `BackupScreen.kt`; sign-in is `CloudScreen.kt`. Server: `supabase/backup/`.

- **Contents:** the same snapshot as a file, plus saved stores with their coordinates. Shared lists come back by signing in. Voice, reminders, settings and purchase sharing choices are never included.
- **Format:** without a phrase, `GROCERYU` and gzipped JSON, readable by whoever can read the database. With a phrase, exactly file format 1. The phrase is kept on the phone under an Android Keystore key. If it cannot be read, nothing is saved rather than saving unlocked.
- **When:** leaving the app schedules a job that needs a connection. Unchanged content and a completely empty phone are not sent. Limit 2 MiB.
- **Kept:** one copy per UTC day for each install, the newest three days, for the three installs that saved last. The install id is random, so an empty new phone never replaces the old phone's copy.
- **New phone:** other installs' copies are looked up before anything is saved. Restore uses the preview and rules above, and leaves backup off unless "back up this phone" is picked, which then keeps the same phrase if the copy had one.
- **Replacing:** erasing history or changing the phrase deletes every older copy with the next successful save, including other phones' copies. This is remembered until it succeeds.
- **Confirming:** deleting copies, removing the phrase and replacing copies each ask once and say what is lost.
- **Stopping:** the toggle pauses backup and keeps the copies and the phrase. Erasing history while paused replaces the copies with the first save after it is turned on again. "Delete backups" deletes all copies and turns it off. Signing out stops this phone and keeps them. Deleting the account deletes them through the foreign key.
- **Two phones on one account** each keep their own copies and their own phrase choice. Backup does not sync them.
