# Deploy guest names and meal drafts

The policy text (#110) must be on `main` before the Worker is deployed; #113 and #107 are already on `main`. [go-live.md](go-live.md) has the combined order for all the pending pieces on `main`.

Release owner only for every live step below: publishing the policy text, running live SQL, deploying a Worker, changing a Worker secret/flag, and publishing the app. Other agents test and review. Deploy Workers only from the newest `main`. No keys, addresses or account names are in this file.

Both features use the same privacy policy text PR. The privacy page is at `/privacy` and `/delete-account` (the older `/grocery/privacy` and `/grocery/delete-account` addresses still answer) and answers 404 until all three policy settings (`POLICY_OPERATOR`, `POLICY_EMAIL`, `POLICY_DATE`) are set. Publish that text once before the first feature goes live; if the two ship separately, the same publish covers both. From `invites/`, run `npx wrangler deploy` with `GUEST_NAMES` off to publish the policy text; update `POLICY_DATE` first with `npx wrangler secret put POLICY_DATE` from `invites/` when the text changes (do not commit the date or other secrets). Worked when `/privacy` and `/delete-account` show the new text for both features. Undo the text by reverting the policy change and running `npx wrangler deploy` from `invites/`.

## Guest names (RFC 003)

Order: **policy, SQL, Worker with the flag off (by the policy deploy), app that reads names, flag.**

1. **Published: privacy policy text.** The guest name sentence and the browser-name note are in the policy page. Publish once as above; if the policy was already published before this feature, go to step 2.
   - Worked when `/privacy` says that a guest who gives a name has it shown to people on the list, kept until the list is deleted, and can skip it.
2. **Deployed: the SQL functions.** Release owner only: in the live Supabase SQL editor, run `supabase/names/schema.sql` (from the repository root; it must run after the current `supabase/group/schema.sql`, including the arrival-time step in `go-live.md`; see that file's order). Nothing goes in `migrations/`.
   - Worked when this query in the SQL editor shows `grocery_claims(uuid)` and the ten-argument `grocery_guest`:
     `select proname, pg_get_function_identity_arguments(oid) from pg_proc where proname in ('grocery_claims','grocery_guest');`
   - Undo: after the flag is off, release owner only runs `supabase/names/rollback.sql` in the live SQL editor (if the group schema is also being rolled back, run this first). It restores the previous 7-argument `grocery_guest` and drops `grocery_claims`. Rows already written (`guest`, `claim`/`unclaim`, `was`) stay in the journal and are skipped by `grocery_items` and older apps. Tested on PGlite: schema, a guest claim, then rollback; the old 7-argument call still lists the item and checks it off, the claim is skipped, and `grocery_claims` is gone.
3. **Deployed: the app that reads names.** Release owner only: publish the app through the normal release process (`go-live.md` step 7); no server command and no flag for reading names. Do this before turning the flag on.
4. **Deployed: the invite Worker with the flag off.** Release owner only: confirm `"GUEST_NAMES": "off"` in `invites/wrangler.jsonc`, then from `invites/` run `npx wrangler deploy` from the newest `main`. Skip this if the policy deploy in step 1 already deployed the same Worker commit; deploy again if the Worker changed since then.
   - Worked when the old invite page and the app still load, check and add; list responses have no `guest_names` field and items have no `by` field.
5. **Deployed: the flag on.** Release owner only: set `"GUEST_NAMES": "on"` in `invites/wrangler.jsonc`, then from `invites/` run `npx wrangler deploy`.
   - Worked when a group invite page asks for a name (with skip) and offers taking an item; a list response contains `guest_names: true` and a claimed item carries `by`; the old app still reads the list.
   - Undo: set `"GUEST_NAMES": "off"` in `invites/wrangler.jsonc`, then from `invites/` run `npx wrangler deploy` (release owner only). Then undo the SQL in step 2 if needed. The policy text can stay, or be reverted with the policy change.

## Meal drafts (RFC 006)

Order: **policy, server, app with the flag off, flag.**

1. **Published: privacy policy text.** The meal-draft sentence and the Google/Cloudflare table entries are in the same policy PR. Publish once as above if not already published.
   - Worked when `/privacy` has the meal-draft paragraph and both "meals you ask us to draft a list for" entries.
2. **Deployed: the relay Worker.** Release owner only: from `relay/` run `npx wrangler deploy` from the newest `main`. `relay/wrangler.jsonc` already sets `DAILY_DRAFTS` to `"200"`. No new secret, no new Durable Object binding, class or migration entry: drafts use a second object of the existing `VoiceQuota` class through the existing `QUOTA` binding (`idFromName('draft')`), covered by the existing `v1` migration.
   - Undo: release owner only sets `DAILY_DRAFTS` to `"0"` in `relay/wrangler.jsonc` and runs `npx wrangler deploy` from `relay/` (or deploys the previous relay commit). No database schema or migration to undo; no draft content is stored.
3. **Deployed: the app with the flag off.** Release owner only: publish the app through the normal release process (`go-live.md` step 7) with `GROCERY_CONVERSATION=true` and `plan_meal` absent/off in `invites/flags.json`; the app must include the conversation feature. No server command.
4. **Check the relay (after the app).** Release owner only: with the app able to ask for a draft, from `relay/` run `npx wrangler tail` while asking for a draft. Worked when the log shows `grocery_draft` with status 200 and neither the meal nor the items, and the app shows drafted items. A draft returns 429 when `DAILY_DRAFTS` is 0.
5. **Deployed: the flag on.** Release owner only: only together with the conversation, add the RFC 001 rule for `plan_meal` to `invites/flags.json` (with the app's minimum `versionCode` and the rollout percentage), then from `invites/` run `npx wrangler deploy`.
   - Worked when the app shows the plan menu/offer and a drafted plan can be shared; `flags.json` on the invite Worker serves the `plan_meal` rule. Flag changes reach phones late because `/flags.json` is cached for an hour.
   - Undo: release owner only removes or zeroes `plan_meal` in `invites/flags.json` and runs `npx wrangler deploy` from `invites/`. Plans already made become ordinary messages and their reminders stop; turn `plan_meal` on again and they are plans again, with reminders whose window has not passed set. To stop the server as well, use the relay undo above; because `/flags.json` is cached for an hour, the relay step is the way to stop drafts at once.

## Checked here and not tried

- Tried on PGlite: the guest-name database undo (`supabase/names/schema.sql` then `supabase/names/rollback.sql`) with a guest claim row; old guest calls and checks still work afterwards.
- Not tried: live Supabase SQL editor, live invites/relay deploys and secrets, live Durable Object behavior, real Google Gemini, publishing the policy, and the real app/page. Check those in staging before the live steps where available.
