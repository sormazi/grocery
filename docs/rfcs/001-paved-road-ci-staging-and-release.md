# RFC 001: Paved road: CI, staging and release

**Status:** Draft | **Author:** A1 | **Built by:** A3 | **Avi approval:** needed for each item marked **[Avi]**

## 1. Problem and goal
Four agents are about to change one repository that has no CI, no staging and no branch protection. All live SQL was applied by hand. Goal: a bad change is caught by a machine, tried on a copy, and can be turned off without a new app. Not in scope: a new database host or an analytics product.

## 2. What people see
Nothing, except fewer bugs. A flag that is off shows no trace: no disabled button, no "coming soon".

## 3. Contract

### 3.1 CI, on every pull request and on `main`
Four required checks, in parallel, under ten minutes each. No secrets in any of them, and `permissions: contents: read`. Actions are pinned to a full commit. Forks get the same jobs.

| Check | Runs |
|---|---|
| `android` | JDK 17. `testDebugUnitTest checkTour lintDebug assembleDebug assembleRelease`, with **no** Supabase settings. Uploads the test report only on failure. Whether lint is clean today is `Unverified`: start it from a baseline file |
| `server` | `node --test` for `relay`, `stores`, `invites`, `supabase/tests`, `sharing`. `python3 stores/overture_test.py` with `duckdb`. Every SQL file on an empty PGlite, then rollback, then again |
| `secrets` | `gitleaks` on the whole history with a pinned version. Blocks `google-services.json`, `*.jks`, `*.keystore`, `*.p12`. Allowed values are listed one by one with a reason |
| `contracts` | The rules below |

`contracts` fails when:
- `HouseLog.kt` or `grocery_items` changes without `journals.json`, unless a commit says `Replay-unchanged: <why>`.
- The four copies of the app fingerprint differ.
- A root rule file passes 150 lines.
- The newest commit has no review line (see `OWNERSHIP.md`). This one starts as a warning.

A `nightly` job, not required: open the release build on an API 29 and an API 36 emulator and finish the tutorial. This is where R8 crashes show up (ADR 004).

Branch protection on `main`: the four checks, resolved conversations, no force-push, no deletion, squash only. **[Avi]** Turn on GitHub secret scanning and push protection. **[Avi]**

### 3.2 Database baseline and staging
Today `supabase/migrations/` holds three files, and the live database also has `guest`, `group`, `invite`, `seen`, `backup` and `functions/gmail`, applied by hand.

1. **First switch off production deploys in Supabase's GitHub integration.** It runs on every push to `main` and fails with "Remote migration versions not found in local migrations directory", last seen December 30, 2026. Repairing the history in step 5 would make it succeed, and from then on a merge would change the live database. **[Avi]**
2. Read the live schema only: `supabase db dump --schema public`. No data. **[Avi]**
3. Build an empty database from the repository in the documented order, and compare. Every difference is a finding. Nothing is fixed silently.
4. Move the hand-applied files into `migrations/` in the order they went live.
5. On live, run `supabase migration repair --status applied` for exactly those versions, so they are recorded and **not run again**. **[Avi]**
6. From then on every change is a new migration with a rollback file. Files outside `migrations/` are no longer applied by hand.

Staging is a **second Supabase project** with its own keys, Firebase app and test accounts. No live data is ever copied to it. **[Avi: cost]** A migration reaches live only after it ran on staging and A4's old-app test passed there.

### 3.3 Cloudflare
Each Worker gets an `[env.staging]` with its own name, storage and secrets. A pull request that touches a Worker gets a preview version that talks to **staging only**. Live deploys are a manual GitHub workflow in a protected environment, which prints the live version, the new commit and the undo command. **[Avi, each time]**

### 3.4 Flags
No vendor, no user id, no server that learns who asked.

`GET /flags.json` on the invite Worker, a static file, cached for one hour:
```json
{ "v": 1, "flags": { "live_shopping": { "min": 40, "percent": 10 } } }
```
- On when `versionCode >= min` **and** `bucket(flag) < percent`. `bucket` is `SHA-256(random install number + ":" + flag)` reduced to 0–99, worked out **on the phone**. The install number never leaves it.
- Missing flag, malformed file or no answer: use the last good copy for up to seven days, then off.
- Read when the app starts. A flag never changes while a screen is open.
- A flag hides an entry point. It never changes how a saved change is read: a phone with the flag off still replays what others wrote.
- A list has several phones. Someone with the flag off must still see a correct list.
- A debug build can force a flag with a Gradle property. No switch inside the app.
- Changing a percentage is a one-line pull request and a deploy. **[Avi]**

### 3.5 Signing and Play
- **One key for GitHub and Play.** Make a new RSA 4096 key and enroll it as our own app signing key with Play App Signing before open testing, with a separate upload key. Two different app keys would mean the GitHub app and the Play app cannot update each other.
- Today's public APK is signed with a debug key. Before asking anyone to reinstall, test **APK Signature Scheme v3 rotation**: all supported phones (API 29+) understand it, and it worked with throwaway keys on December 29, 2026. Updating on a real phone, and what attestation reports afterwards, are `Unverified`.
- Every server that checks the fingerprint must accept the old **and** the new one before the first app with the new key. `APK_SIGNER` in the relay and stores Workers takes one today.
- Avi keeps the key, with a second offline copy. No agent and no CI job ever holds it. **[Avi]**
- Target API 36, which Play already requires. Not 37 yet: that adds the location button rules.
- `versionCode` rises for every build given to anyone. All test builds so far share 26.
- Track order: internal, closed, then 10%, 50%, 100%.

### 3.6 Crashes and telemetry
1. **Start with Play's own Android vitals.** No library and no new recipient. It covers Play installs only.
2. If that is not enough: our own endpoint, off by default, asked for separately. It sends only the exception **class**, our own stack frames, `versionCode`, API level and screen name.
3. **Never** the exception message, an item, list or member name, location, store, audio, account or list id. A test throws an error with a known word in the message and fails if the word is in the report.
4. Item 2 changes the policy first. **[Avi]**

## 4. Replay and `journals.json`
Not changed. The `contracts` check protects it.

## 5. Old clients
Old apps never ask for flags. Baseline work must leave the live schema identical, proven by comparing dumps before and after. Preview Workers never serve live links.

## 6. Onboarding
None.

## 7. Privacy and vendors
Flags add no new data. The Worker sees an IP address, as it does for invites today. Staging holds invented data only.

## 8. Rollout and rollback
CI, then branch protection, then the baseline, then staging, then flags, then signing. Each is its own pull request. CI and flags can be reverted. The baseline is undone by repairing the same versions to `reverted`. **An enrolled signing key cannot be undone.**

## 9. Verification
- A pull request that breaks `HouseLog.kt` on purpose goes red. So does one with a fake key in it.
- An empty staging project built from `migrations/` has the same schema dump as live.
- With the flag file missing, malformed and at 0%, the app opens and the feature is absent.
- One old phone and one new phone update from the current public APK to a rotated one and keep their lists.

## 10. Alternatives and open questions
- Supabase branching: needs the paid plan, and shares a blast radius with live. A second project is simpler.
- Firebase Remote Config or LaunchDarkly: a new recipient of user data for a file we can host.
- Crashlytics: good, but exception messages can contain item names, and it is one more recipient.

## 11. Work split
All A3. A4 writes the old-app test and the emulator run. A1 reviews the baseline comparison and the signing plan.
