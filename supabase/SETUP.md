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

## Shared list notifications

When a member changes a shared list, the other members' phones are notified, even with the app closed. Each sync queues one row, and the database calls the `notify` function with that row's single-use id. The function writes the text and sends it through Firebase Cloud Messaging. The list name, the member's name and the item names pass through Google, so the privacy policy must say so. Nothing is sent until every step below is done, and a failed notification never blocks a sync.

1. In the Firebase console add Firebase to a Google Cloud project, then add an Android app with the package name `app.grocerylist.local`. Download `google-services.json` to `Android/app/`, which Git ignores, or pass its path as the Gradle property `groceryFirebaseJson`. Without it the app builds with notifications hidden.
2. In Firebase under Project settings, Service accounts, generate a private key. Keep that file off devices and out of Git and chat.
3. From the repository root, with PROJECT_REF and the key's path filled in:

       npx supabase login
       npx supabase functions deploy notify --project-ref PROJECT_REF
       npx supabase secrets set --project-ref PROJECT_REF FCM_SERVICE_ACCOUNT="$(cat PATH_TO_KEY.json)"

4. In the SQL editor run `migrations/202612270003_notifications.sql`, then:

       insert into public.push_target(url) values ('https://PROJECT_REF.supabase.co/functions/v1/notify');

5. Install the new build on two phones with different accounts in one shared list. Open the list on both, close the app on one, and add an item on the other.

To pause notifications, run `delete from public.push_target;`. To remove them, run `rollback/117.sql`, before `rollback/116.sql` if that is also needed. If nothing arrives, look at the function's log and at `net._http_response`.

Tests: `node --test supabase/tests/notify.test.mjs`, and `node --test supabase/tests/notifications.cjs` with @electric-sql/pglite installed.
