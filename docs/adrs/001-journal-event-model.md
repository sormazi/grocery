# ADR 001: A shared list is a journal, replayed in two places

**Status:** Accepted, records what is built | **Date:** December 30, 2026

## Context
Members edit offline and at the same time. The server must not have to understand every feature, and a browser with no app must still show the list.

## Decision
A shared list is an ordered, append-only journal in `house_changes`. The server gives each change a number (`seq`) and does not merge. Each phone replays the journal in `HouseLog.kt`. For browsers, the SQL function `grocery_items` (`supabase/guest/schema.sql`) replays the same journal into the open items only. `supabase/tests/journals.json` holds journals with their right answers, and both replays are tested against it.

## Consequences
- A change is safe to send again: `(household, op)` is unique.
- An unknown `action` inside `kind: "list"` is skipped by old apps and by SQL. That is how features ship without breaking anyone. Checked on December 29, 2026 with `claim`, `unclaim` and `react`.
- An unknown `kind` is refused by `grocery_v2` with `bad change`, and a refused change blocks that phone's queue. The server has to accept a new kind first.
- Rows need `id` and `name`, changes need `id`, `kind` and `time`. Installed apps throw without them, for everyone on the list.
- `actor` comes from the session, never from the payload. All zeros means a browser guest.
- The journal only grows, and nothing in it expires. Whoever joins later can read all of it. **Anything short-lived or sensitive, such as who is shopping now, does not belong in it.**
- Cost grows with history. `grocery_items` took about 40 ms for 500 changes, 270 ms for 5,000 and 840 ms for 10,000 in PGlite on December 29, 2026. Live timing is `Unverified`. Snapshots will be needed.

## Known gaps
- `journals.json` has 14 journals, and only one has `claim` and `unclaim`. None checks who holds an item (RFC 003).
- An undone purchase puts each item back by when it was added, below anything newer. App versions before this rule put it back at its old row number, so their order can differ until they update.

## Changing it takes
An RFC, both replays in one pull request, new journals, and proof that the last public app still reads a list written by the new one. Snapshots also need an answer for phones that were offline since before the snapshot.
