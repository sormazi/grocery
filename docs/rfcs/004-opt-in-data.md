# RFC 004: Opt-in data that improves the app

**Status:** Draft | **Author:** A1 | **Review:** A3 (owns `sharing/`), A4 | **Avi approval:** collect with consent, never sell, and the wording in sections 2 and 7, December 30, 2026. Still needed for the live database, the policy page, the flag and one new sentence in section 2
**Tickets:** replaces G-006 (remove purchase sharing)

## 1. Problem and goal
The app needs four purchases of an item before it says "running low", so new people wait weeks. And it sometimes suggests chat words as things to buy ("tified", from "notified").

Goal: people who say yes send two small things. **Purchases** tell us how often a product is usually bought, so predictions can start sooner. **Corrections** ("not an item") tell us which chat rules fail. Neither is ever sold, not even as totals. No server predicts for one person, and nothing here reads a list.

The code from PR 21 (`Sharing.kt`, `SharingScreen.kt`, `sharing/`) was never switched on and has no server, so its contract can still change freely.

## 2. What people see
The question keeps its place (after a finished trip) and its two equal buttons, **no thanks** and **share**. New words:

> **help grocery get better?**
> optional. grocery sends us common items you buy, and words you mark as "not an item".
> **what we get:** the item and week, under a random id. if you mark your own words as "not an item", those words, which can come from a chat.
> **what we don't get:** your name, email or location, the rest of a message, or words other people wrote. health items and uncommon items you buy stay on this phone.
> **what we do with it:** improve predictions and suggestions in the app. we never sell it, not even as totals.
> **if you change your mind:** stop and delete in settings. usual gaps already worked out stay. purchases are deleted after 24 months, words after 90 days.

- The optional state is removed from the screen, the request and the database.
- "Not an item" itself is built separately. It works for everyone and sends nothing by itself.
- A prediction that comes from other people must not claim to know this person. Today: "usually every 21 days. it has been 24." New, not yet approved: **"most people buy it every 21 days. it has been 24."**
- Rules used: one question per screen, equal choices, plain words. Movement: none new.

## 3. Contract
A separate Supabase project that holds no accounts and no lists. `sharing/schema.sql` is replaced, not migrated.

```sql
sharing.products    (name text primary key, category text)
sharing.purchases   (person bytea, id uuid, product text references sharing.products, week date,
                     received date, primary key (person, id))
sharing.corrections (person bytea, id uuid, rule text, words text null, week date,
                     received date, primary key (person, id))
-- row level security on, all grants revoked. person = sha256 of a secret only the phone holds

function public.share(secret text, purchases jsonb default '[]', corrections jsonb default '[]') returns void
function public.forget(secret text) returns void
-- both: security definer, search_path '', granted to anon only
```

`purchases`: `[{"id":"<uuid>","product":"milk","week":"2026-12-28"}]`, at most 200.
`corrections`: `[{"id":"<uuid>","rule":"proposed","words":"tified","week":"2026-12-28"}]`, at most 50.

- **Repeated call:** the same `id` is stored once, so a retry is safe. A lock per person makes `share` and `forget` run one after the other.
- **Errors:** `bad secret`, `bad batch`, `try later`. The phone keeps the rows and tries at the next opening.
- A product that is not listed is dropped. A `rule` that is not listed drops the row. `week` becomes that week's Monday. Weeks older than 24 months (purchases) or 90 days (corrections) are dropped.
- `words` must match `^[a-z]+([ '-][a-z]+){0,4}$` and be 40 characters or fewer. Otherwise the server stores null, and the rule still counts.

**`rule`** says how `readChat` turned a line into a suggestion:

| Value | The line was read as |
|---|---|
| `needed` | "chicken is needed", "milk is gone" |
| `called` | "can you get milk?", "should i get wine?" |
| `missing` | "we have no milk", "do we have milk?" |
| `proposed` | "should we get chips?", "maybe chips" |
| `requested` | "get chips", "i want chips" |
| `claimed` | "i'll get the wine" |
| `named` | a product on its own |

`ChatPick` gains `rule`, set by the line that first raised it. It is worked out again at each reading and never saved in the journal.

**On the phone, before anything is queued:**
1. Consent is on.
2. `words` are the suggested words exactly as shown, in lower case. They are included only if **every** line in `ChatPick.lines` was written by this person on this account. If any was not, or the author is unknown or a browser guest, `words` is null.
3. `words` is also null when they do not fit the pattern above, or name something for health or medicine.
4. The row waits one day. Undoing "not an item" within that day removes it.

Entry points: `Sharing.bought(trip, names)` as today, `Sharing.corrected(id, words, rule, mine)` and `Sharing.uncorrected(id)`. Stop, undo and delete work as they do now, for both kinds.

**Reports**, readable by the project owner only:
- `sharing.usual(product, days, people)`: each person's middle gap between weeks, for people with at least three different weeks of that product. Then the middle of those, only where 20 people or more remain.
- `sharing.wrong_words(words, rule, people)`: only phrases sent by five people or more.
- `sharing.wrong_rules(week, rule, corrections)`: counts, no words.

**Back to the phone:** the usual gaps ship inside the app as `res/raw/usual.txt` (`coffee: 21`), made from `sharing.usual` by `sharing/usual.cjs`, and are checked by a person before a release. The earlier plan had phones download the table. That would make every phone contact a new server, also for people who said no.

**Prediction:** when a product has two or three purchase days of its own and a line in `usual.txt`, `Pattern.predict` uses that number with a fixed score of .60, below any real pattern of this person. It appears after 1.2 times the usual gap, and not after 2.5 times. "Still have it" silences it as today. From the fourth purchase, only the person's own rhythm counts. One purchase is not enough: many things are bought once.

**Deleting:** `sharing.expire()` runs daily with pg_cron and deletes purchases after 24 months and corrections after 90 days. It keeps no totals.

The SQL above ran correctly in PGlite on December 30, 2026: retries, limits, the pattern, both thresholds, forgetting, expiry, closed tables, and schema, undo, schema. pg_cron was not tried.

## 4. Replay and `journals.json`
Not changed. Nothing is written to the journal.

## 5. Old clients

| Client | What happens |
|---|---|
| Last public Android app | Built without `GROCERY_SHARING_URL`, so it never asks and never sends |
| App without the new server | The same: without the setting, nothing is shown |
| Browser page | Not affected. Guests are never asked and send nothing |
| Backup and restore | Consent, the secret and waiting rows are not included. A new phone asks again |

## 6. Onboarding
`Lesson.Restock` says "once grocery knows your rhythm, it says what's running low." That stays true. The question is its own screen, so no `Lesson` changes.

## 7. Privacy and vendors
New data: a week, a product or a rule, and sometimes up to five words, under a random id. Received by Supabase, which already works for us. Readable by the project owner only. Words come from chats, so the filters cannot catch every private detail, and both texts say so.

Policy text to publish first:
> **Help improve Grocery (optional)**
>
> If you agree in the app, we collect the common grocery items you mark as bought and the week you bought them, stored under a random identifier made on your phone. We do not store your name, email address, account or location with them. Purchases of health items and of items that are not on our product list are not sent.
>
> We use purchases only to work out how often products are usually bought, so that the app can predict what is running low. We work this out only for products bought by at least 20 people. We never sell this data, not even as totals.
>
> If you agree, we also collect corrections. When you mark a suggestion as "not an item", we receive the week and which app rule made the suggestion. If you wrote the suggested words yourself, we also receive those words, which may come from a list you use as a chat. We do not receive the rest of the message, the list, or words that other people wrote. The app leaves out words with numbers, email addresses, links or health terms, but it cannot recognize every personal detail. We use corrections only to improve suggestions, and never sell them.
>
> You can stop at any time in settings. The app then deletes the purchases and corrections you sent. Otherwise we delete purchases after 24 months and corrections after 90 days. Results already worked out from many people stay, and do not identify you. Supabase stores this data for us, and its request logs include IP addresses for a limited time.

The policy's first paragraphs ("we do not receive them unless you use one of the features below") stay true. Play Data safety: purchase history and other user-generated content become collected, optional, for app functionality and analytics. A3 checks the exact categories when filling in the form.

## 8. Flag, rollout, rollback
Off unless built with `GROCERY_SHARING_URL` and `GROCERY_SHARING_KEY`, as today. Once `flags.json` exists (RFC 001): `opt_in_data`, 0%.

Order: this RFC, code with the flag off, a test project, Avi's phone, the live project, the policy page, the Data safety form, then the flag. Each live step needs Avi's own yes.

Undo: flag to 0 stops asking and sending. Keep `forget` running until no one is waiting for a delete, then remove the project. `usual.txt` can be emptied in any release.

## 9. Verification
- `sharing/sharing.test.cjs`: everything listed at the end of section 3.
- `SharingTest`: nothing queued without a yes; someone else's words, mixed authors, a guest and an unknown author all give null words; numbers, links and health words give null; undo within a day; stop deletes both kinds; no state is sent.
- `ChatPicksTest`: each `rule` value from its example.
- `ListsAndRestockTest`: two purchases with a usual gap give a prediction, one does not, and the fourth switches to the person's own rhythm.
- Phone: say yes, buy something, mark your own word and a friend's word, and look at the test project. Then stop and delete.
- Untested until people use it: whether the numbers are any good. With few users both thresholds show nothing at first.

## 10. Alternatives and open questions
- Reading whole chat lines to learn from them: breaks the promise not to read chats. Rejected.
- Asking the friend who wrote the words: too much interruption for a small gain. Rejected.
- A separate yes for words: clearer, but a second question. One yes now, with the words named in the first sentence. Reviewers may disagree.
- Weekly dates hide anything bought twice a week. Accepted for a starting guess.
- On a shared list only the person who finishes the trip sends it, so a gap can look longer than it is. Accepted.
- **For Avi:** is "most people buy it every 21 days. it has been 24." right? Recommendation: yes.

## 11. Work split
| Slice | Owner | Can start |
|---|---|---|
| `sharing/` SQL, tests, `usual.cjs` | A1, reviewed by A3 | When Accepted |
| `Sharing.kt`, `Memory.kt`, `usual.txt` | A1, reviewed by A4 | When Accepted |
| Consent words, the prediction sentence | A2, reviewed by A4 | When Accepted |
| `rule` on `ChatPick`, "not an item" calls `corrected` | A2, reviewed by A1 | After the on-phone "not an item" |
| Policy text in `invites/policy.mjs` | A3, approved by Avi | When Accepted, not published |
