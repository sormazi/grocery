# Personal backup (Android 1.16)

Settings → `> backup`, then `> export file` or `> restore`. A backup file needs no account, network or permission. Online backup is described at the end. Shared-list import (`exportPersonal`) is unrelated and must not be used as a backup.

## What is saved
`memory.db` remains the source of truth. An archive holds the exact `checklist` (order, checked state), `stock` and `events` rows (ids, sources, timestamps, trips, feedback, edits), plus ids of removed rows. It also has the saved stores with their coordinates every private list with the same rows as the personal one, and a copy of every shared list: name, items, home items and purchases. It never holds the sync journal, who the members are, sign-in, reminders, voice data or settings. Files saved before 1.17 have no stores or shared lists. Checked, purchased and consumed stay distinct, and missing history is never inferred.

## Schema 4 (`memory.db` and `private-*.db`)
- `events.uid`: random identity assigned once on upgrade, then by trigger. Row ids are reused after an erase and collide between phones, so they are never used as identity.
- `retired(kind,id,target)`: maintained by triggers when an event, list row or home item disappears (delete, undo, confirm, erase history). It holds ids only, no names. `target` records a home item merged into another by name.
- Shared caches get the version bump and nothing else.
- versionCode is 24 or higher so Android refuses to install an older build over schema 4.

## File format 1
`GROCERYB` (8) · version `1` (1) · PBKDF2 rounds, big-endian int (4) · salt (16) · nonce (12) · AES-256-GCM ciphertext with 16-byte tag.
The key is PBKDF2-HMAC-SHA256 over the UTF-8 phrase after NFKC and trim, 600,000 rounds. The 41-byte header is additional authenticated data. Plaintext is gzipped JSON: `kind`, `format`, `id`, `created`, `checklist`, `stock`, `events`, `retired`, and optionally `stores`, `lists` and `private`, which older versions ignore. Each row of `private` has `id`, `name`, `temporary` and `content` with the same four arrays. A `stock` row has `place`, the category, and `room`, the nearest one that releases with only four know. A row without `place` was written by one of those. Limits: 8 MiB file, 32 MiB content, checked on save as well as restore.

## Restore rules
1. Authenticate, parse strictly, then dry-run the real merge in a rolled-back transaction. That is the preview.
2. Confirm re-checks that the database still equals the previewed state, applies in one transaction, verifies that all earlier rows are intact, then commits.
3. Restore only adds. A row present here keeps this phone's version. A retired id stays removed. A same-named home item absorbs the archived one, and its purchases follow.
4. On an empty phone row ids are kept exactly. Otherwise archived events are appended in order and identified by uid.
5. Confirm purchases, undo and home edits wait from the start of a restore until its rows are on screen. `confirm` and `revert` also refuse to write when home differs from what the trip expects.

## Private lists
More lists for one person (`PrivateLists.kt`). They are only on the phone, need no account, and stay when someone signs out. A restore adds the ones that are missing under the same id and merges the others by the rules above. One that was deleted on this phone comes back, because that is what restoring asks for.

## Shared lists
They live on the server and come back by signing in with the same email, so a restore never touches them. The copies in a backup are for a list this account is no longer in: deleted, left, or shared under another email.

- The preview names those lists. "add as new" is off, because signing in with the right email brings back the real ones, with their members.
- When picked, each becomes a new list owned by this account with nobody else in it. Trying again after a failure fills the same new list.
- A copy is made from the phone's own copy, newer changes read from the server, and changes not sent yet. The phone's copy is not changed by this.
- Making a file without a connection works when every shared list has been opened on this phone. Otherwise it is refused rather than leaving one out.
- After leaving a list, its copy stays in older backups until they are replaced.

A lost phrase cannot be recovered. Files saved before an erase still contain that history, and a new phone has no record of the erase unless a newer backup is restored first.

## Online backup
On by default for anyone who signs in, and hidden unless the build sets `GROCERY_CLOUD_BACKUP=true`. It uses the email sign-in shared lists already use. Code: `Cloud.kt`, `BackupScreen.kt`; sign-in is `CloudScreen.kt`. Server: `supabase/backup/`.

- **Turning on:** the sign-in form has "daily backup" preselected, with what is saved and who can read it, before anything is sent. Someone who was signed in before this existed gets one line above the list instead, because Google Play wants a tap after that text. The switch on the backup page turns it on right away. Older copies are never in the way.
- **Older copies with a phrase:** backup asks for that phrase before the first save, and checks it against the older copy. "go without" saves unlocked from then on.
- **Contents:** the same as a file. Voice, reminders, settings and purchase sharing choices are never included.
- **Format:** without a phrase, `GROCERYU` and gzipped JSON, readable by whoever can read the database. With a phrase, exactly file format 1. The phrase is kept on the phone under an Android Keystore key. If it cannot be read, nothing is saved rather than saving unlocked.
- **When:** once a day, also when the app is not opened, and after leaving the app. Both need a connection. Unchanged content and a completely empty phone are not sent. The daily one stops after 7 days without opening the app, so a phone in a drawer does not keep offering its old personal list as the newest backup. Limit 2 MiB. Above it, purchases in shared lists are left out first.
- **Kept:** one copy per UTC day for each install, the newest three days, for the three installs that saved last. The install id is random, so an empty new phone never replaces the old phone's copy.
- **New phone:** its copies sit next to the other installs' ones, and restore suggests the newest of those first. Restore uses the preview and rules above, and turns backup on unless "back up this phone" is switched off. It keeps the same phrase if the copy had one.
- **Replacing:** erasing history or changing the phrase deletes every older copy with the next successful save, including other phones' copies. This is remembered until it succeeds.
- **Confirming:** deleting copies, removing the phrase and replacing copies each ask once and say what is lost.
- **Stopping:** the toggle pauses backup and keeps the copies and the phrase. Erasing history while paused replaces the copies with the first save after it is turned on again. "Delete backups" deletes all copies and turns it off. Signing out stops this phone and keeps them. Deleting the account deletes them through the foreign key.
- **Two phones on one account** each keep their own copies and their own phrase choice. Backup does not sync them.
