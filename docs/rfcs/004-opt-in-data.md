# RFC 004: Opt-in data that improves the app

**Status:** Accepted, December 30, 2026 (architect review of a47adde) | **Author:** A1 | **Review:** A3 (owns `sharing/`), A4 | **Avi approval:** collect with consent, never sell, and the wording in sections 2 and 7, December 30, 2026. The deletion wording and about $10 a month for the live project were approved the same day. Still needed, one by one: creating the live database, publishing the policy page, each merge, the flag, and the new prediction sentence in section 2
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
> **if you change your mind:** stop and delete in settings, before you remove the app. usual gaps already worked out stay. purchases are deleted after 24 months, words after 90 days.

- The optional state is removed from the screen, the request and the database.
- "Not an item" itself is built separately. It works for everyone and sends nothing by itself.
- A prediction that comes from other people must not claim to know this person. Today: "usually every 21 days. it has been 24." New, not yet approved: **"often bought every 21 days. it has been 24."** Not "most people": the number is a middle value from the people who said yes.
- Rules used: one question per screen, equal choices, plain words. Movement: none new.

## 3. Contract
A separate Supabase project that holds no accounts and no lists. `sharing/schema.sql` is replaced, not migrated.

```sql
sharing.products    (name text primary key, category text)
sharing.purchases   (person bytea, id uuid, product text references sharing.products, week date,
                     received date, primary key (person, id))
sharing.corrections (person bytea, id uuid, rule text, words text null, week date,
                     received date, primary key (person, id))
sharing.days        (day date primary key, purchases int, corrections int)   -- counts only, for the daily cap
sharing.forgotten   (person bytea primary key, day date)   -- ids that asked to be deleted, for two days
-- row level security on, all grants revoked
-- person = sha256(kind || ':' || secret), kind is 'purchases' or 'corrections'. Only the phone holds the secret

function public.share(secret text, purchases jsonb default '[]', corrections jsonb default '[]') returns void
function public.forget(secret text) returns void
-- both: security definer, search_path '', granted to anon only
```

`purchases`: `[{"id":"<uuid>","product":"milk","week":"2026-12-28"}]`, at most 200.
`corrections`: `[{"id":"<uuid>","rule":"proposed","words":"tified","week":"2026-12-28"}]`, at most 50.

- **The two kinds are not linked.** The phone sends one secret, and the server makes a different `person` for each kind. A call carries one kind: with both it answers `bad batch`, because rows written together share a transaction number. The phone sends two calls. Rows that arrive seconds apart can still be guessed to belong together while few people share. `forget` works out both ids and deletes both.
- **Repeated call:** the same `id` is stored once, so a retry is safe. A lock per person makes `share` and `forget` run one after the other.
- **Late call:** a `share` that arrives after `forget` answers `forgotten` and stores nothing. For this the purchases id is kept for two days, with no rows left beside it. At most 100,000 are kept, and past that `forget` still deletes.
- **Limits:** per person and day, 1,000 purchases and 100 corrections. For the whole project and day, 50,000 purchases and 5,000 corrections. Over any of them the call answers `try later` and stores nothing. `forget` has no limit and always works. The project numbers are raised as real use grows.
- **Errors:** `bad secret`, `bad batch`, `try later`, `forgotten`. The phone keeps the rows and tries at the next opening. At most 1,000 purchases and 100 corrections wait on the phone. After that the oldest are dropped.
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
3. `words` is also null when they do not fit the pattern above, or when `roomFor` puts the phrase or any single word of it in `medicine`, `self-care`, `bathroom` or `baby`. That covers medicines, pregnancy tests and tampons, which are in `bathroom`. `roomFor` knows products, not conditions, so a short list of health words (conditions, treatments, body, mental health, pregnancy) is checked for each word too. No list is complete.
4. It is a suggestion that `readChat` made. A word someone tapped by hand is never sent. If the reading no longer finds the suggestion, nothing is sent.
5. The row waits one day. Undoing "not an item" within that day removes it.

Entry points: `Sharing.bought(trip, names)` as today, `Sharing.corrected(id, words, rule, mine)` and `Sharing.uncorrected(id)`. Stop, undo and delete work as they do now, for both kinds.

**Reports**, readable by the project owner only:
- `sharing.usual(product, days, people)`: each person's middle gap between weeks, for people with at least three different weeks of that product **and** at least 12 weeks between their first and last purchase of anything. Then the middle of those, only where 20 people or more remain and the result is 42 days or less. Without the 12 weeks, only fast buyers would count at first. Gaps longer than half of that time cannot be measured fairly, so they are left out.
- `sharing.wrong_words(words, rule, people)`: only phrases sent by five people or more.
- `sharing.wrong_rules(week, rule, corrections)`: counts, no words. It shows which rule is reported most, not which fails most, because we don't know how often each rule was right.

**Back to the phone:** the usual gaps ship inside the app as `res/raw/usual.txt` (`coffee: 21`), made from `sharing.usual` by `sharing/usual.cjs`, and are checked by a person before a release. The earlier plan had phones download the table. That would make every phone contact a new server, also for people who said no.

`usual.cjs` replaces the whole file, so before measured numbers ship, estimates must be kept and marked, and "often lasts" stays for estimates only.

**Prediction:** for a product with a line in `usual.txt` and purchases on two or three **different days**. `Pattern.dates` holds every purchase, so the days are counted first.
- The gap is the larger of the usual gap and the person's own middle gap. Someone who buys every 60 days is not nudged at 25.
- It appears after 1.2 times that gap, and not after 2.5 times. "Still have it" silences it as today.
- The score is .59, below every real pattern (.60 and up).
- From the fourth different day, only the person's own rhythm counts. One day is not enough: many things are bought once.
- `Memory.kt` finds the line with `Products.match(name)`, the same rule that decides what is sent, so "organic whole milk" uses the line for milk. At most one borrowed prediction shows per listed product, and none once any name for that product has four days of its own. The age counts from the newest purchase of any of its names, so whole milk isn't due the day after organic milk. Names are matched once per product and kept in memory.

**Deleting:** `sharing.expire()` runs daily with pg_cron and deletes purchases after 24 months and corrections after 90 days. It keeps no totals. It must keep running, so the project may not be one that pauses (section 10).

The SQL above ran correctly in PGlite on December 30, 2026: retries, all limits, the two unlinked ids, the pattern, both thresholds, the 12 weeks, forgetting, expiry, closed tables, and schema, undo, schema. pg_cron was not tried.

Changed after acceptance and accepted by the architect, on December 30, 2026: one kind for each call, the private rooms and the health word list, and the last sentences about borrowed predictions. The policy line "tries to leave out" is new and needs Avi's yes together with the policy.

Also accepted by the architect, on December 31, 2026: `sharing.forgotten` and the `forgotten` answer (section 3), found in the review of the app. Before it, a `share` still on its way when someone stopped was stored after the delete, and nobody could remove it.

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
> If you agree, we also collect corrections. When you mark a suggestion as "not an item", we receive the week and which app rule made the suggestion. If you wrote the suggested words yourself, we also receive those words, which may come from a list you use as a chat. We do not receive the rest of the message, the list, or words that other people wrote. The app tries to leave out words with numbers, email addresses, links or health terms, but it cannot recognize every personal detail. We use corrections only to improve suggestions, and never sell them.
>
> You can stop at any time in settings. The app then deletes the purchases and corrections you sent. Do this before you remove the app or change phones: only your phone knows the random identifier, so afterwards we cannot find your rows, also not by email. What is left is deleted after 24 months for purchases and 90 days for corrections. Results already worked out from many people stay, and do not identify you. Supabase stores this data for us, and its request logs include IP addresses for a limited time.

Added to the lists on the policy page:
> **Supabase** (who receives information): also "If you agreed to help improve Grocery, purchases and corrections under a random identifier."
> **Purchases you agreed to share** (how long): "24 months, or until you stop and delete in the app."
> **Corrections you agreed to share** (how long): "90 days, or until you stop and delete in the app."

Added to the delete-account page, under "What is kept":
> If you agreed to help improve Grocery and removed the app without "stop and delete", what you sent stays until it expires: 24 months for purchases, 90 days for corrections. It is not linked to your account, so we cannot find it.

Deleting the account inside the app also deletes this data, as the code does today.

The policy's first paragraphs ("we do not receive them unless you use one of the features below") stay true. Play Data safety: purchase history and other user-generated content become collected, optional, for app functionality and analytics. A3 checks the exact categories when filling in the form.

## 8. Flag, rollout, rollback
Off unless built with `GROCERY_SHARING_URL` and `GROCERY_SHARING_KEY`, as today. Once `flags.json` exists (RFC 001): `opt_in_data`, 0%.

Order: this RFC, code with the flag off, a test project, Avi's phone, the live project, the policy page, the Data safety form, then the flag. Each live step needs Avi's own yes.

Undo: flag to 0 stops asking and sending. Keep `forget` running until no one is waiting for a delete, then remove the project. `usual.txt` can be emptied in any release.

## 9. Verification
- `sharing/sharing.test.cjs`: everything listed at the end of section 3.
- `SharingTest`: nothing queued without a yes; someone else's words, mixed authors, a guest and an unknown author all give null words; numbers, links and health words give null; undo within a day; stop deletes both kinds; no state is sent; the waiting limit; self-care and medicine words; a word tapped by hand sends nothing.
- `ChatPicksTest`: each `rule` value from its example.
- `ListsAndRestockTest`: two purchases with a usual gap give a prediction, one does not, three on one day do not, the fourth day switches to the person's own rhythm, a slow buyer is not nudged early, and "organic whole milk" finds milk.
- Phone: say yes, buy something, mark your own word and a friend's word, and look at the test project. Then stop and delete.
- Untested until people use it: whether the numbers are any good. With few users both thresholds show nothing at first.

## 10. Alternatives and open questions
- Reading whole chat lines to learn from them: breaks the promise not to read chats. Rejected.
- Asking the friend who wrote the words: too much interruption for a small gain. Rejected.
- A separate yes for words: clearer, but a second question. One yes now, with the words named in the first sentence. Reviewers may disagree.
- Weekly dates hide anything bought twice a week. Accepted for a starting guess.
- On a shared list only the person who finishes the trip sends it, so a gap can look longer than it is. Accepted.
- **The first usable gaps come about three months after people start saying yes**, and only with enough of them. Accepted: a wrong early number is worse than none.
- **For Avi, words:** is "often bought every 21 days. it has been 24." right? Recommendation: yes.
- **Cost, approved December 30, 2026:** the live project should be on Supabase's paid plan. Free projects pause after a quiet week, and a paused one cannot delete old rows. Beside the main project on the planned $25 plan, one more small project adds [about $10 a month](https://supabase.com/docs/guides/platform/manage-your-usage/compute), checked December 30, 2026. It is created only when the feature is about to be switched on, after asking again. Testing uses the free test project.

## 11. Work split
| Slice | Owner | Can start |
|---|---|---|
| `sharing/` SQL, tests, `usual.cjs` | A1, reviewed by A3 | When Accepted |
| `Sharing.kt`, `Memory.kt`, `usual.txt` | A1, reviewed by A4 | When Accepted |
| Consent words, the prediction sentence | A2, reviewed by A4 | When Accepted |
| `rule` on `ChatPick`, "not an item" calls `corrected` | A2, reviewed by A1 | When receipt step 2 is on `main`, because it changes the same files |
| Policy text in `invites/policy.mjs` | A3, approved by Avi | When Accepted, not published |
