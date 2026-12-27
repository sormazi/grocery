# Opt-in purchase sharing

Off for everyone until they tap **share**. The app asks everyone once when setup ends, or the next time it opens if they already finished setup. Someone who arrives from a store alert or an invite is asked after their next trip. The switch is in settings.

It cannot be on without asking: Google Play's [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311) wants a disclosure and a tap to accept before collection that people would not expect, and leaving the screen does not count as a yes. Keep the two buttons equal.

Builds without the three properties below never mention it.

## What leaves the phone
Per item: a random row id, a product from `Android/app/src/main/res/raw/products.txt` and the Monday of that week. Per request: a random secret for that phone and a state, if one was picked. The server stores only a hash of the secret. Names that do not end in a listed product are dropped on the phone, and the server drops them again.

Purchases wait a day on the phone so an undone trip is not sent. On shared lists, only the person who confirms the purchase shares it. **stop and delete** removes every row stored under the secret and retries until the server confirms. Deleting the account does the same.

## Turning it on
1. Create a **separate** Supabase project. Do not use the one with accounts and lists, and do not move these files into `supabase/migrations`.
2. Run `schema.sql`, then `products.sql`.
3. Enable the pg_cron extension and run `select cron.schedule('expire-purchases','17 4 * * *','select sharing.expire()');`. The consent screen promises deletion after 24 months, and nothing is deleted without this.
4. Publish a privacy policy. It must cover this data, the 24 months, deletion, and the IP addresses that Supabase keeps in its request logs. Update the Play Data safety form.
5. Build with `-PGROCERY_SHARING_URL=… -PGROCERY_SHARING_KEY=sb_publishable_… -PGROCERY_PRIVACY_URL=https://…`. The build stops if only some are set or if the URL is the main project's.

Read results from `sharing.trends`, which shows only groups of 20 or more people. The project owner can still open the raw rows, so keep the number of logins small.

## Known limits
- Anyone can take the public key out of the app and send made-up purchases. Each secret is capped at about 5,000 rows a day, but secrets are free. Check for spikes before relying on the numbers.
- Totals already made from expired rows stay after someone deletes.
- Android only.

## Tests
`node --test sharing/sharing.test.cjs` with `@electric-sql/pglite` installed. After editing the product list, run `node sharing/products.cjs` and then `products.sql` on the server.
