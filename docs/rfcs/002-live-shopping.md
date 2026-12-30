# RFC 002: Live shopping: "maya is shopping"

**Status:** Draft | **Author:** A1 | **Built by:** A2 (app), A3 (SQL on staging, push) | **Avi approval:** tap only, two hours and no location, December 30, 2026. Still needed for the words and the policy text

## 1. Problem and goal
Two people buy the same milk, or someone remembers the eggs after the other person has left the shop. Goal: when a member says they are shopping, the others know in time to add something. It does not say where they are, share a location, or start by itself.

## 2. What people see
Only on lists with another member, signed in.

| Moment | Words |
|---|---|
| Quiet text button under the list name | **i'm shopping** |
| The same place, for the shopper | "you're shopping · **stop**" |
| The same place, for the others | "maya is shopping" |
| Two people | "maya and leo are shopping" |
| Three or more | "maya and 2 others are shopping" |
| Push to the other members | "maya is shopping. add what you need" |
| Offline when tapped | "no connection. the others won't know yet" and the button stays |

- **done shopping** stays the one main button. It also ends the live state, also when nothing was crossed out.
- It ends by itself after two hours. No question asked, no notification.
- Never the name of a store. Never offered by a store alert in this version.
- Rules used: one dominant action per section, essentials first, acknowledge within 400 ms, no meaning in color alone.
- Movement: `Appearing` for the line. A screen reader announces it once.

## 3. Contract
**Not a journal change.** The journal is permanent and later members can read it. A record of when each person was out of the house must not be in it (ADR 001).

```sql
create table public.house_trips (
 household uuid not null,
 user_id uuid not null,
 started timestamptz not null default now(),
 until timestamptz not null,
 told timestamptz,                       -- when the others were last notified
 primary key (household, user_id),
 foreign key (user_id, household) references public.house_members(user_id, household) on delete cascade
);
create index house_trips_until on public.house_trips(until);
-- row level security on, all grants revoked

-- shopping: null reads, true starts, false stops
function public.list_trips(house uuid, shopping boolean default null) returns jsonb
-- security definer, search_path '', authenticated only
```
Answer: `{"shopping":[{"id":"<member uuid>","since":1767052800000,"until":1767060000000}]}`, oldest first, the caller included. `{}` for someone who is not a member, the same as `list_seen`.

- **Start** when already shopping changes nothing, so a repeated request is safe. Otherwise `started=now()`, `until=now()+2 hours`.
- **Stop** sets `until=now()`. The row stays only to limit notifications.
- Every call first deletes rows, for any list, whose `until` is more than two hours ago.
- Start and stop run `update households set revision=revision`, as `join` does. Open apps get the usual signal and ask again. The number does not rise, so nothing is replayed and the existing push trigger stays silent.
- The app calls `list_trips` next to `list_seen` at each refresh, and hides an entry when its `until` passes, without a request.
- The app never queues a start. "I'm shopping" that arrives two hours late is wrong.

These rules ran correctly in PGlite on December 30, 2026: repeated start and stop, a non-member, a removed member, no journal row, and no push from the signal itself. The push part below was not tried.

**Push.** `push_queue` gets a nullable `note text check (note in ('shopping'))`. `list_trips` adds one row when a trip starts and `told` is null or more than two hours old, then sets `told`. `push_take` returns `note`, takes the sender from a new `who uuid` column, and sends to every other member. `notify.mjs` turns the note into the sentence above. Muting a list covers this too.

## 4. Replay and `journals.json`
Not changed. No case needed, because nothing is written to the journal.

## 5. Old clients

| Client | What happens |
|---|---|
| Last public Android app | Shows the push, because it prints whatever text the server sends. Shows no line, and has no button |
| New app, old server | `list_trips` is missing: hide the button for that session, no error |
| Browser guests | See nothing. A link can be forwarded, and strangers should not learn who is out |
| Backup and restore | Not included |

## 6. Onboarding
`Lesson.Lists` gains no words. Add `Lesson.Shopping`, shown once to people with a shared list: **"i'm shopping"**, "tap it before you go. the others can add what you forgot."

## 7. Privacy and vendors
Other members learn that someone is shopping now, which also says they are probably not at home. So: a tap every time, never automatic, no place, two hours at most, and nobody outside the list.

Policy text to publish first:
> When you tap "i'm shopping" on a shared list, the other members see that you are shopping, for up to two hours, and may get a notification. We don't record where you are. We don't keep a history of your trips.

"No history" is kept by deleting the row. A row of an inactive service could outlive the two hours until the next call by anyone. Server logs keep the request for as long as Supabase keeps logs. No new company: the push goes through Firebase, as today.

## 8. Flag, rollout, rollback
`live_shopping`, off by default. Order: policy, `notify` function (accepts the note, does nothing without it), SQL, app with the flag off, flag for Avi's version, 10%, 100%. Undo: flag to 0, then drop the function and table. No list data is touched.

## 9. Verification
- `supabase/tests/trips.cjs`: start twice, stop twice, non-member, removed member, two members, expiry, one push in two hours, journal and revision unchanged, rollback.
- `notify.test.mjs`: the sentence, a missing name, and that an ordinary sync still reads the same.
- Android: the line for one, two and three people; expiry without network; hidden when the function is missing; "done shopping" ends it.
- Two phones: A taps, B gets the push within 30 seconds and adds eggs, A sees eggs. A finishes, and the line leaves B's phone.

## 10. Alternatives and open questions
- A journal action: simplest to build, and a permanent record of people's movements. Rejected.
- Realtime presence only: gone when the phone locks, and no push. Rejected.
- Starting when the phone reaches a saved store: broadcasts location by inference. Rejected.
- Two hours was chosen over one, so a weekly shop with travel fits.

## 11. Work split
| Slice | Owner | Can start |
|---|---|---|
| SQL, push note, tests | A3, reviewed by A1 | When Accepted |
| App against a fake answer | A2 | When Accepted |
| Two-phone script, old app test | A4 | When Accepted |
