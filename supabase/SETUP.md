# Household pilot

1. In a dedicated Supabase project enable email sign-in and signups. With default templates, long-press the confirmation or magic link, copy it without opening, then paste into Wingding with the same email. Numeric codes also work with templates containing `{{ .Token }}`. Configure SMTP for recipients outside the project team.
2. Apply `migrations/202612150001_household.sql` once using the SQL editor. It enables RLS and publishes household revision and membership changes to Realtime.
3. Set Gradle properties `SUPABASE_URL` (https://PROJECT_REF.supabase.co) and `SUPABASE_PUBLISHABLE_KEY` (sb_publishable_…) and keep the existing `groceryVoiceUrl` property. Rebuild the signed APK. Keep privileged keys off devices.
4. Sign in through Home → household on two devices. Create a household and share a single-use invite. Paste the link if the receiving app does not open it. Review and confirm any personal import separately. Make overlapping changes offline, reconnect and compare both lists. Confirm one shared purchase on both devices, check the count, then remove the second member and verify access is revoked.

Sync runs while the app is open and catches up on resume. Background arrivals use the last local snapshot. The server keeps an ordered household journal. Members can read prior shared activity. Leaving as the last owner deletes that household. Sign out restores the personal database.

## 1.16 pilot

Apply 202612240002_lists.sql after 1.15. The legacy RPC stays on the first membership. The guarded rollback refuses to discard new list metadata or multiple memberships. Test in an isolated environment with @electric-sql/pglite installed using `node --test supabase/tests/lists.cjs`.

For public email login configure a verified sender under Supabase Auth SMTP, set both confirmation and magic-link templates to include `{{ .Token }}`, then test a non-team inbox. Keep SMTP credentials on Supabase. Sign-in links remain a fallback.

The pilot uses https://grocery-invite.grocery-pilot-7c61985.workers.dev/grocery/join/UUID. Deploy from invites/ with Wrangler. Add the Play app signing fingerprint before distribution. Set the Worker variable APPLE_TEAM_ID only after confirming the signed application identifier prefix, bundle ID and associated domains entitlement. Only accept trusted links. Any recipient with a working code can join the list with it.

The next address is https://getwingding.com/join/UUID, with `/privacy` and `/delete-account` beside it, and the next app id is `com.getwingding.app`. The Worker, `relay/` and `stores/` accept both ids, and the older addresses keep working. To switch, in this order, each with Avi's yes:

1. Deploy `relay/`, `stores/` and `invites/`, so that both ids are accepted.
2. `routes` in invites/wrangler.jsonc connects getwingding.com. Keep `workers_dev` on for older links, and deploy. Turn on Always Use HTTPS for the domain in Cloudflare. Apps with the old id don't know this address, so a new link stays in the browser on those phones. Undo: remove the route.
3. Add the app `com.getwingding.app` in Firebase and use its google-services.json.
4. Once people have the app with the new id, set the Worker variable `APP_ID` to `com.getwingding.app`. The button on the invite page then opens that app. If `STORE_URL` is set, change its id in the same deploy, or people without the app get the old one. Undo: unset `APP_ID` and put the old `STORE_URL` back.

The invite page can show the live list. Until it is set up it only shows the code.

1. Run supabase/guest/schema.sql in the SQL editor. It is kept out of migrations so that a merge cannot apply it. It adds one function, grocery_guest, that visitors can call with a valid invite code. It returns the list's name and items, and can check or uncheck an item. It never returns members, stock or purchases. A list accepts 500 browser changes a day. Undo it with supabase/guest/rollback.sql.
2. From invites/, run `npx wrangler secret put SUPABASE_URL` and `npx wrangler secret put SUPABASE_KEY` with the project URL and the publishable key (never the service key), then `npx wrangler deploy`.
3. Once the app is on Play, set STORE_URL to https://play.google.com/store/apps/details?id=APPLICATION_ID in wrangler.jsonc, with the `applicationId` from Android/app/build.gradle. People without the app then go to Play, and the app offers the invite after the install.

### One link for a group

Run supabase/group/schema.sql after guest/schema.sql, then deploy the Worker from invites/, then release the app, in that order. The page and apps from before keep working in between.

- Current apps make a group link. It has no end date and any number of people can use it, up to 50 members on a list. The owner gets the same link each time they tap invite, until they turn it off. Removing a member turns it off too, so that person can't come back with it.
- In a browser, a group link can also add items, and take back items that were added from a browser. All browser changes share the limit of 500 a day for each list.
- Older apps keep making links for one person and 24 hours, which can't add. If a group link is on, they share that one.
- Undo it with supabase/group/rollback.sql, which ends every group link. Run that before guest/rollback.sql. Deploy the earlier Worker too, or its page offers nothing to add but still works.

Tests: `node --test invites/worker.test.mjs` and, with PGlite, `node --test supabase/tests/guest.cjs`.

### The invite card

Shows who sent a group link and the list's name, in the message preview, on the invite page and in the app. The preview reaches the chat app a link is sent with, which invites/policy.mjs says. Run supabase/invite/schema.sql after group/schema.sql, deploy the Worker from invites/, and release the app. Each step works without the next one.

- Whoever has the link, and every chat app it is sent through, can get the sender's name, the list's name, and how many members and unchecked items it has. The preview itself shows only the sender's name and the list's name.
- The preview names nothing until the owner taps invite in an app that asked for their name. "no name" leaves the person out and still names the list. Links for one person never show more than "a shared grocery list".
- "get the app" shows on Android once STORE_URL is set in invites/wrangler.jsonc.
- Undo it with supabase/invite/rollback.sql, before group/rollback.sql.

### Signing in with Gmail

Android can confirm a Gmail address without an email code, through Google Play services. The `gmail` function checks Google's signature, that the answer was made on that phone, for this app and for this request, and then gives the app a token that signs in once. Other addresses get a code by email.

1. In the SQL editor run `functions/gmail/schema.sql`.
2. From the repository root: `npx supabase functions deploy gmail --project-ref PROJECT_REF`
3. Build the app with `-PGROCERY_GMAIL_SIGN_IN=true`. Without it the button is hidden.
4. Before the Play launch add the fingerprint of Google's signing key to `APPS` in functions/gmail/gmail.mjs. Until then an app installed from Play is refused and falls back to the code.

It needs an Android phone with Google Play services 25.49 or later, and has to be tried on a real one: the tests use stand-ins for Google. To stop it, delete the function; the app then asks for the email address.

Tests: `node --test supabase/tests/gmail.test.mjs`.

### Seen

Run supabase/seen/schema.sql after group/schema.sql. It adds one table with the newest change each member has seen on each shared list, and one function, list_seen, that only members can call. It is kept out of migrations so that a merge cannot apply it. Until it is there the app shows no "seen" and no switch for it, and works as before.

- A phone reports only while the list is on screen, never from the background. Browser guests are not counted, and neither are members on an older app until they update: until then nothing is seen by everyone.
- Each member can switch it off for a list. The server then forgets how far they got and tells them nothing about others.
- Leaving a list or deleting the account deletes the row. The privacy policy must mention it.
- Undo it with supabase/seen/rollback.sql. Run that before group/rollback.sql.

Tests: `node --test supabase/tests/seen.cjs` with PGlite.

Shared list changes remain in the other members' journal after a member leaves. Account deletion removes owned lists only after all other members have been removed. Local personal storage remains on this device when signing out.

## Shared list notifications

When a member changes a shared list, the other members' phones are notified, even with the app closed. Each sync queues one row, and the database calls the `notify` function with that row's single-use id. The function writes the text and sends it through Firebase Cloud Messaging. The list name, the member's name and the item names pass through Google, so the privacy policy must say so. Nothing is sent until every step below is done, and a failed notification never blocks a sync.

1. In the Firebase console add Firebase to a Google Cloud project, then add an Android app with the `applicationId` from Android/app/build.gradle as its package name. Download `google-services.json` to `Android/app/`, which Git ignores, or pass its path as the Gradle property `groceryFirebaseJson`. Without it the app builds with notifications hidden.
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
