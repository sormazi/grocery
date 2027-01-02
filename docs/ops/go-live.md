# Go live

**Live today:** `Unverified` for every step below. This page is written from the repository; nobody opened or checked the live project to make it.

**Rules for every step**
- Every live step needs **Avi's written yes** for that exact action. An approval covers one action once.
- Deploy Workers and functions only from the newest `main`. Before each deploy, note which commit is live now (today it is `Unverified`) and who is watching.
- Do the steps in the order below. The policy promises behavior before it is switched on; SQL goes before the pages and apps that call it; the app goes before any flag that names its `versionCode`.
- Guest names and meal drafts have their detailed checks and flag switches in [deploy-guest-names-and-drafts.md](deploy-guest-names-and-drafts.md). Follow that file for those details; this page gives the combined order and the shared dependencies.

## 1. Policy text

**Needs Avi's written yes.**
- **Depends on:** the policy change on the newest `main`, and the Invite Worker secrets `POLICY_OPERATOR` and `POLICY_EMAIL` (set them as in [PRIVACY.md](../../invites/PRIVACY.md) if the pages are not live yet).
- **Command:** from `invites/`, update the date secret and deploy the newest `main` with `GUEST_NAMES` off and `flags.json` empty (the checked-in values):

  ```sh
  cd invites
  npx wrangler secret put POLICY_DATE
  npx wrangler deploy
  ```

  This deploy also puts the current Invite Worker code live with guest names and flags off; step 6 checks it.
- **Worked when:** `https://getwingding.com/privacy` and `https://getwingding.com/delete-account` answer 200 and show the new text and date. The older `/grocery/privacy` and `/grocery/delete-account` addresses answer the same. The text includes messages and reactions, typing, dinner reminders, `flags.json`, and “your phone's settings”.
- **Undo:** revert the policy change on `main` and, from `invites/`, run `npx wrangler deploy` (needs Avi's written yes). `npx wrangler secret delete POLICY_DATE` takes both pages down (404).
- **Older app:** notices nothing; its privacy link still reaches the older `/grocery/privacy` address.

## 2. Arrival time in `grocery_v2` (`supabase/group/schema.sql`)

**Needs Avi's written yes.**
- **Depends on:** step 1, and the earlier `supabase/guest/schema.sql` database functions already being live (`Unverified`). Do this **before** step 3: `supabase/names/schema.sql` replaces `grocery_guest`, and this file would replace it back with the older version if run after it.
- **Command:** in the live Supabase project's SQL editor, run `supabase/group/schema.sql` from the repository root. Do not add it to `migrations/` (see `supabase/CLAUDE.md`).

  ```sql
  -- check: returns true when grocery_v2 carries the arrival time
  select pg_get_functiondef('public.grocery_v2(text,uuid,uuid,bigint,jsonb,jsonb)'::regprocedure) like '%''at''%' as has_at;
  ```
- **Worked when:** `has_at` is `true`; a sync from the current app still returns its changes and creates/joins lists.
- **Undo:** run `supabase/group/rollback.sql` in the SQL editor. If step 3 is already applied, run `supabase/names/rollback.sql` first (and `supabase/invite/rollback.sql` before the group rollback if the invite schema is being removed too, as in [SETUP.md](../../supabase/SETUP.md)).
- **Older app:** ignores the new `at` field and keeps syncing and showing the same open list. If the group-link part of this file was not live before, older apps still make their 24-hour, one-person links; group links continue to work as in [SETUP.md](../../supabase/SETUP.md).

## 3. `supabase/names/schema.sql`

**Needs Avi's written yes.**
- **Depends on:** steps 1 and 2; the current `supabase/group/schema.sql` must already be live.
- **Command:** in the live Supabase SQL editor, run `supabase/names/schema.sql` from the repository root. Nothing goes in `migrations/`.

  ```sql
  select proname, pg_get_function_identity_arguments(oid)
  from pg_proc where proname in ('grocery_claims','grocery_guest');
  ```
- **Worked when:** the query shows `grocery_claims(uuid)` and the ten-argument `grocery_guest`; a guest link still lists and checks off items while the Invite Worker's `GUEST_NAMES` is off.
- **Undo:** first set `"GUEST_NAMES": "off"` in `invites/wrangler.jsonc` and deploy from `invites/`. Then run `supabase/names/rollback.sql` in the SQL editor (see [deploy-guest-names-and-drafts.md](deploy-guest-names-and-drafts.md)). Rows already written stay in the journal and are skipped by older apps.
- **Older app:** skips `guest`, `claim`, `unclaim` and `was`; its list stays right. A browser page left open from before the deploy sends fewer arguments and the defaults apply.

## 4. `notify` function

**Needs Avi's written yes.**
- **Depends on:** step 1, and the existing notification setup (`supabase/migrations/202612270003_notifications.sql`, the `FCM_SERVICE_ACCOUNT` secret and `push_target`, all `Unverified`). If those are not there, do steps 1–4 of “Shared list notifications” in [SETUP.md](../../supabase/SETUP.md) first. Deploy from the newest `main`.
- **Command:** from the repository root:

  ```sh
  npx supabase functions deploy notify --project-ref PROJECT_REF
  ```
- **Worked when:** two phones signed in to the same shared list, with the app closed on one, receive a notification when the other adds an item or sends a message; a message notification names the sender and keeps `text` and the iPhone alert unchanged.
- **Undo:** from the previous live commit on `main`, run the same deploy command from the repository root. To pause notifications at once, run `delete from public.push_target;` in the live SQL editor; put the row back with `insert into public.push_target(url) values ('https://PROJECT_REF.supabase.co/functions/v1/notify');` (see [SETUP.md](../../supabase/SETUP.md)).
- **Older app:** keeps receiving its normal notification; the new `messages` and `changes` data fields are ignored by apps that don't read them, and the iPhone alert is unchanged.

## 5. Relay Worker with dinner drafts

**Needs Avi's written yes.**
- **Depends on:** step 1; the existing Relay Worker secret `GEMINI_API_KEY` and `QUOTA` binding (`Unverified`); newest `main`. No new secret, binding or migration.
- **Command:** from `relay/`:

  ```sh
  cd relay
  npx wrangler deploy
  ```

  `relay/wrangler.jsonc` already sets `DAILY_DRAFTS` to `"200"`.
- **Worked when:** after step 7, from `relay/` run `npx wrangler tail` while asking the app to draft a meal list: the log shows `grocery_draft` with status 200 and neither the meal nor the items, and the app shows drafted items. A draft returns 429 when `DAILY_DRAFTS` is `0`. (The signed `/draft` call needs the new app, so this check follows the app.)
- **Undo:** set `"DAILY_DRAFTS": "0"` in `relay/wrangler.jsonc` and run `npx wrangler deploy` from `relay/` (stops drafts at once, even while `/flags.json` is cached), or deploy the previous relay commit. No data or schema to undo; `/infer` is unchanged.
- **Older app:** notices nothing; it only uses `/infer`, which is unchanged, and never calls `/draft`.

## 6. Invite Worker

**Needs Avi's written yes.**
- **Depends on:** steps 1–3, and newest `main`. The checked-in `invites/wrangler.jsonc` keeps `GUEST_NAMES` off and `invites/flags.json` empty for this step.
- **Command:** from `invites/`:

  ```sh
  cd invites
  npx wrangler deploy
  ```

  Skip the deploy only if step 1 already deployed this exact `main` commit; still run the checks. Deploy again if `main` has moved since step 1.
- **Worked when:** `https://getwingding.com/flags.json` returns `{"v":1,"flags":{}}` with a one-hour cache; `https://getwingding.com/.well-known/assetlinks.json` lists both app ids; `https://getwingding.com/join/<code>` and the older `grocery-invite...workers.dev/grocery/join/<code>` load the invite page; the old app can still join and check off items. Guest lists have no `guest_names` field and items have no `by` field while the flag is off.
- **Undo:** from `invites/` with the previous Worker commit checked out, run `npx wrangler deploy` (needs Avi's written yes). Keep `workers_dev` on so older links keep working; policy pages stay until reverted in step 1.
- **Older app:** old `grocerylist://` links and the old Worker address keep working. New `https://getwingding.com/join/...` links stay in the browser on phones with the old app id (`app.grocerylist.local`); it does not ask for flags and sees no guest names until the flags in step 8 are on.

## 7. App

**Needs Avi's written yes.**
- **Depends on:** steps 1–6. `invites/flags.json` is still empty and `GUEST_NAMES` is still `off`; the policy and all server pieces above are live.
- **Command:** choose a `versionCode` higher than any build given to anyone (the checked-in value is `28`), and from the repository root build an unsigned release app from the newest `main` commit whose GitHub `android` check is green. The private settings file holds the literal `name=value` lines listed by `tools/test-build.sh`; never commit it:

  ```sh
  tools/test-build.sh <main-commit> <versionCode> <versionName> <private-settings-file> <output.apk>
  ```

  The script builds with `-PGROCERY_CONVERSATION=true`, so the conversation, messages, reactions and typing ship in the release. Then Avi signs it and publishes it as in [docs/play/signing.md](../play/signing.md) and [docs/PLAYBOOK.md](../PLAYBOOK.md).
- **Worked when:** the release installs over the current public version on a real phone without losing lists; shared-list chat and typing work; a shared list's moves sync on two phones; a message notification arrives; the privacy link opens `https://getwingding.com/privacy`; the plan menu is still hidden because `plan_meal` is off.
- **Undo:** an app cannot be rolled back, only replaced by a higher `versionCode`. Turn flags off first to hide their features (step 8 and the guest-names flag), then publish a fixed build; server steps can be undone in reverse order.
- **Older app:** keeps working against the new server. Messages from the new app show to an older app as ordinary list items in lower case with line breaks as spaces; replies look like plain lines, reactions are skipped, and plans show as ordinary messages and items. The browser page behaves like the older app.

## 8. `flags.json` (turn features on)

**Needs Avi's written yes.**
- **Depends on:** step 7; use the released app's `versionCode` in the rule, and keep `invites/flags.json` on newest `main`. Start with `plan_meal`, only together with the conversation. `GUEST_NAMES` is a separate Worker variable and is turned on after the app in the same way; see [deploy-guest-names-and-drafts.md](deploy-guest-names-and-drafts.md).
- **Command:** edit `invites/flags.json` from the repository root, for example:

  ```json
  {"v":1,"flags":{"plan_meal":{"min":<released versionCode>,"percent":<0-100>}}}
  ```

  Then from `invites/`:

  ```sh
  cd invites
  npx wrangler deploy
  ```
- **Worked when:** `https://getwingding.com/flags.json` returns the `plan_meal` rule. After the phone's saved copy is an hour old and the app starts again, the menu/offer appears, drafting returns items, and a drafted plan can be shared. A phone below `min` or outside `percent` stays off.
- **Undo:** remove `plan_meal` from `invites/flags.json` (or set `percent` to `0`) and run `npx wrangler deploy` from `invites/`. Plans already made become ordinary messages and their reminders stop; turning it on again makes them plans again and remakes reminders whose window has not passed. Because the phone and `/flags.json` are cached for an hour, turn `DAILY_DRAFTS` to `0` in `relay/` to stop drafts at once.
- **Older app:** never asks for flags, so nothing changes for it; plan messages and their items remain ordinary messages and items, and reminders stop while the flag is off.

## Checked here and not tried

- Checked in the repository on `main` and the policy branch: the commands and file paths above, the `flags.json` shape (`invites/flags.json`, `invites/worker.mjs`), the Worker var defaults (`invites/wrangler.jsonc`, `relay/wrangler.jsonc`), the app build command (`tools/test-build.sh`, `Android/app/build.gradle`), and the SQL/file order (`supabase/group/schema.sql`, `supabase/names/schema.sql`, `supabase/CLAUDE.md`).
- `Unverified`/not tried: the live Supabase project and SQL editor, live Worker and function deploys, live secrets, Cloudflare custom-domain routing, Play Console and signing, and every live "worked when" check. This page does not look at the live project.
