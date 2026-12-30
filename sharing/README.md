# Opt-in data that improves the app

Off for everyone until they tap **share**, and absent from builds without the two properties below. The contract is [RFC 004](../docs/rfcs/004-opt-in-data.md). It is never sold, not even as totals.

It cannot be on without asking: Google Play's [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311) wants a disclosure and a tap to accept before collection that people would not expect, and leaving the screen does not count as a yes. Keep the two buttons equal.

## What leaves the phone
- **Purchases:** a random row id, a product from `Android/app/src/main/res/raw/products.txt` and the Monday of that week. Names that do not end in a listed product are dropped on the phone, and the server drops them again.
- **Corrections** ("not an item"): a random row id, the week, which chat rule made the suggestion, and the suggested words only if the person marking them also wrote them.
- With each request, a random secret for that phone. The server stores a hash of it, a different one for each kind, and each kind goes in its own request, so the two are not linked. Rows that arrive seconds apart can still be guessed to belong together while few people share.

Everything waits a day on the phone, so what is undone is not sent. On shared lists, only the person who confirms a purchase shares it. **Stop and delete** removes every row stored under the secret and retries until the server confirms. Deleting the account in the app does the same. After the app is removed nobody can find the rows, and they stay until they expire.

## Turning it on
Each step on a live project needs Avi's own yes.
1. Create a **separate** Supabase project on a plan that does not pause, because a paused project cannot delete old rows. Do not use the one with accounts and lists, and do not move these files into `supabase/migrations`.
2. Run `schema.sql`, then `products.sql`. Undo with `rollback.sql`, which also deletes all rows.
3. Enable the pg_cron extension and run `select cron.schedule('expire-sharing','17 4 * * *','select sharing.expire()');`. The consent screen promises deletion after 24 months and 90 days, and nothing is deleted without this.
4. Publish the policy text from RFC 004, section 7, and update the Play Data safety form.
5. Build with `-PGROCERY_SHARING_URL=… -PGROCERY_SHARING_KEY=sb_publishable_…`. The build stops if only one is set or if the URL is the main project's.

## Using it
- `sharing.usual`: how often a product is usually bought, from 20 people or more. `usual.cjs` turns it into the list inside the app. Its first lines say how. Read the change before a release.
- `sharing.wrong_words`: phrases that five people or more marked as not an item. Fix the rule, and add the phrase to `ChatPicksTest`.
- `sharing.wrong_rules`: which rule is reported most. It does not say which fails most.

The project owner can still open the raw rows, so keep the number of logins small.

## Known limits
- Anyone can take the public key out of the app and send made-up rows. There are daily limits per phone and for the whole project. Check `sharing.days` for spikes before relying on the numbers.
- Android only.

## Tests
`node --test sharing/sharing.test.cjs` with `@electric-sql/pglite` installed. After editing the product list, run `node sharing/products.cjs` and then `products.sql` on the server.
