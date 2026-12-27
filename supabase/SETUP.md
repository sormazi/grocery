# Household pilot

1. In a dedicated Supabase project enable email sign-in and signups. With default templates, long-press the confirmation or magic link, copy it without opening, then paste into Grocery with the same email. Numeric codes also work with templates containing `{{ .Token }}`. Configure SMTP for recipients outside the project team.
2. Apply `migrations/202612150001_household.sql` once using the SQL editor. It enables RLS and publishes household revision and membership changes to Realtime.
3. Set Gradle properties `SUPABASE_URL` (https://PROJECT_REF.supabase.co) and `SUPABASE_PUBLISHABLE_KEY` (sb_publishable_…) and keep the existing `groceryVoiceUrl` property. Rebuild the signed APK. Keep privileged keys off devices.
4. Sign in through Home → household on two devices. Create a household and share a single-use invite. Paste the link if the receiving app does not open it. Review and confirm any personal import separately. Make overlapping changes offline, reconnect and compare both lists. Confirm one shared purchase on both devices, check the count, then remove the second member and verify access is revoked.

Sync runs while the app is open and catches up on resume. Background arrivals use the last local snapshot. The server keeps an ordered household journal. Members can read prior shared activity. Leaving as the last owner deletes that household. Sign out restores the personal database.

## 1.16 pilot

Apply 202612240002_lists.sql after 1.15. The legacy RPC stays on the first membership. The guarded rollback refuses to discard new list metadata or multiple memberships. Test in an isolated environment with @electric-sql/pglite installed using `node --test supabase/tests/lists.cjs`.

For public email login configure a verified sender under Supabase Auth SMTP, set both confirmation and magic-link templates to include `{{ .Token }}`, then test a non-team inbox. Keep SMTP credentials on Supabase. Sign-in links remain a fallback.

The pilot uses https://grocery-invite.grocery-pilot-7c61985.workers.dev/grocery/join/UUID. Deploy from invites/ with Wrangler. Add the Play app signing fingerprint before distribution. Set the Worker variable APPLE_TEAM_ID only after confirming the signed application identifier prefix, bundle ID and associated domains entitlement. Only accept trusted links. Any recipient with an unused code can redeem it for 24 hours. Generating a new invite replaces the previous one.

The invite page can show the live list. Until it is set up it only shows the code.

1. Run supabase/guest/schema.sql in the SQL editor. It is kept out of migrations so that a merge cannot apply it. It adds one function, grocery_guest, that visitors can call with a valid invite code. It returns the list's name and items, and can check or uncheck an item. It never returns members, stock or purchases. A list accepts 500 browser changes a day. Undo it with supabase/guest/rollback.sql.
2. From invites/, run `npx wrangler secret put SUPABASE_URL` and `npx wrangler secret put SUPABASE_KEY` with the project URL and the publishable key (never the service key), then `npx wrangler deploy`.
3. Once the app is on Play, set STORE_URL to https://play.google.com/store/apps/details?id=app.grocerylist.local in wrangler.jsonc. People without the app then go to Play, and the app offers the invite after the install.

An invite works in the browser for as long as the code itself: 24 hours, until someone joins with it, or until a new one is made. Tests: `node --test invites/worker.test.mjs` and, with PGlite, `node --test supabase/tests/guest.cjs`.

Shared list changes remain in the other members' journal after a member leaves. Account deletion removes owned lists only after all other members have been removed. Local personal storage remains on this device when signing out.
