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

Shared list changes remain in the other members' journal after a member leaves. Account deletion removes owned lists only after all other members have been removed. Local personal storage remains on this device when signing out.
