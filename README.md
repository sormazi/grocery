# Grocery

A no-nonsense grocery checklist that pings you whenever you arrive at the store.


### Cloudflare voice deployment

From relay/, deploy wrangler.jsonc with Wrangler 4. Store GEMINI_API_KEY and GROCERY_DEVICE_PUBLIC_KEY as Worker secrets. The Worker rejects requests until both are present. Set the Android build property groceryVoiceUrl to the deployed HTTPS URL followed by /infer. The first unauthorized mic attempt offers **copy public key**. Register that public key with **wrangler secret put GROCERY_DEVICE_PUBLIC_KEY**. This pilot trusts one device at a time. Replacing the public key removes the previous device's access. Signed requests expire after a minute. Replay detection is local to each Worker isolate.



### Android 1.15 · shared households and arrivals

Grocery remains usable offline without an account. The optional household connection uses email one-time codes only; it does not offer passwords or Google sign-in. Local list, inventory, stores, arrival preferences, voice credentials, and purchase history remain on the device until a signed-in user previews and confirms the household migration. List edits, checkoffs, deletions, inventory changes, confirmed purchases, and purchase undo are queued in SQLite and reconciled idempotently. Household changes arrive through Supabase Realtime; there is no periodic polling. Personal stores, location, notification settings, and voice-device credentials are not uploaded.

#### Supabase setup

1. Create a Supabase project and enable Email OTP in Authentication. Configure a custom SMTP provider and an email template that sends the OTP token. Supabase's built-in sender is best-effort, restricted to project-team addresses, and limited to two messages per hour; custom SMTP is needed for real users. Add SPF/DKIM/DMARC records for the sending domain.
2. Link this repository to the project, apply `supabase/migrations/202606150001_shared_households.sql`, and deploy `supabase/functions/delete-account`. The Edge Function verifies the caller's session before using the server-only service-role key to delete that user's account. The database migration enables RLS and installs membership-checked RPCs, expiring one-use invites, shared tables, and Realtime publication entries.
3. Put the project URL and its publishable/anon key in your **user-level** `~/.gradle/gradle.properties` as `grocerySupabaseUrl=https://YOUR_PROJECT.supabase.co` and `grocerySupabaseAnonKey=YOUR_PUBLISHABLE_KEY`. These values are not privileged. Never put a service-role key in the Android build, Gradle properties, or this repository. With no values set, the app still builds and works locally, while cloud controls remain unavailable.
4. Build with `cd Android && ./gradlew :app:assembleRelease`. The current release variant is signed with Gradle's local debug signing key for sideloading; it is not a Play Store production signature. Use the same signing key as the installed v1.14 app to upgrade in place. Account deletion removes that account's cloud data; deleting the household owner also cascades the household's shared data, while local device data remains.

Supabase's Free plan is estimated at **$0/month within its current included quotas** (50,000 monthly active users, 500 MB database, 5 GB egress, 2 million Realtime messages/month, and 200 peak connections). Free projects can pause after a week of inactivity. Custom SMTP may have separate provider costs; usage beyond Supabase quotas can require a paid plan. Check [current Supabase pricing](https://supabase.com/pricing), [SMTP setup](https://supabase.com/docs/guides/auth/auth-smtp), and [Auth rate limits](https://supabase.com/docs/guides/auth/rate-limits) before launch.

#### Arrival behavior and verification

Android keeps a 150 m geofence as a silent detection zone, adds a 15-second native dwell opportunity, then requests at most two fresh high-accuracy fixes. The audible notification is sent only with a fix no older than five seconds, reported accuracy at most 15 m, and a measured distance at most 35 m from the saved store coordinate. The saved coordinate is the entrance proxy: for the closest match, save the entrance itself rather than a broad street address. GPS, Google Play services, background-location permission, battery optimization, and device-vendor policies can delay or suppress background geofence delivery; this does not run continuous GPS. Test the arrival radius and pass-through/re-entry behavior on physical Android devices before relying on reminders.

Run `python3 scripts/check_v115.py` for the offline source/security invariant checks and `supabase test db` for the pgTAP policy checks after applying the migration. Live email delivery, two-account collaboration, RLS isolation against a running Supabase project, Android device geofences, upgrade signing compatibility, and the APK size delta still require project SMTP/keys, physical Android devices, and the prior signed v1.14 APK.
