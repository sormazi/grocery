# RFC 003: Browser guests with a name, who can say "i'll get this"

**Status:** Accepted December 31, 2026 | **Author:** A1 | **Built by:** A2 (page, app), A3 (Worker, staging) | **Avi:** approved the words in sections 2 and 7 on December 31, 2026. Publishing the policy and each deploy still need a yes

## 1. Problem and goal
On a party list, most people come through the browser. They all show as "?" and "someone", they cannot see who is getting what, and cannot take an item. Goal: a guest gives a first name once, takes an item, and everyone sees "wine · leo". No account. It does not prove who they are.

## 2. What people see
**Browser**

| Moment | Words |
|---|---|
| First time a guest adds or takes something | "your name" with **ok** and **skip**. "people on this list will see it" |
| Beside each open item | **i'll get this**. After: "wine · you" and **never mind** |
| Taken by another guest | "wine · leo" |
| Taken by a member | "wine · taken" |
| Someone was faster | "leo just took this" and the item updates |

**App:** "wine · leo" and the initial "L", described to a screen reader as "leo, from the link". No name: "?" and "someone with the link", as today.

- Looking and crossing out never ask for a name. A name is asked for once per link, after the tap that needs it, and the tap then completes.
- "taken" and not the member's name: that name is the first part of their email address, and the link may have been forwarded.
- Crossed out still always means bought.
- Rules used: finish what they started, prefill what we know, 44 px targets, reduced motion on the page.

## 3. Contract
**Rows.** The `actor` of a guest stays all zeros. The change gets one optional field beside `rows`:
```json
{ "kind": "list", "id": "<change uuid>", "time": 1767052800000,
  "guest": { "id": "<uuid made by the browser>", "name": "leo" },
  "rows": [ { "id": "<item uuid>", "name": "wine", "done": false, "action": "claim", "source": "browser" } ] }
```
- `guest.name`: 1 to 24 characters after trimming, no control characters and none of `/ : @ < >`. The same rule as the sender of an invite. Left out when skipped.
- `guest.id` only tells "my" claims apart. Anyone could send any value, so it never grants a permission. It is new for each link, so it cannot follow someone between lists.
- `claim` and `unclaim` are the actions members already use. `name` and `id` of the item stay required.

**Function.** Drop and create `grocery_guest` in one transaction, starting from `supabase/group/schema.sql`, with three added arguments at the end:
```sql
grocery_guest(link uuid, known bigint default -1, item text default null, checked boolean default null,
  change uuid default null, name text default null, remove boolean default false,
  person uuid default null, called text default null, claiming boolean default null)
```
- `person` and `called` become `guest.id` and `guest.name`.
- `claiming` true or false acts on an open item. Only with a group link, as with adding. Counts toward the same daily limit.
- Taking an item that someone else holds changes nothing and returns the current list. Freeing works only for a claim with the same `person`.
- Each item in the answer may carry `"by"`: `{"you":true}`, `{"name":"leo"}` or `{"member":true}`. **Never a member's name, id or a guest id.**
- Turning the link off ends it for every guest, as today.

**Who holds an item.** New function `grocery_claims(list uuid)`, internal, apart from `grocery_items`, so the open-list contract does not change:

> For each open item, look at `claim` and `unclaim` rows for its id, for the ids in its `from`, and for the ids it had before (`was`). The last one counts. A purchase needs no rule of its own: a bought item is no longer open, and undoing the purchase brings it back with its claim. *(Changed by A1, January 1, 2027)* A claim by someone who is no longer a member doesn't count.

Undoing a delete makes a new id (ADR 003). The new `add` row carries `"was": "<deleted id>"`, so whoever was getting it still is. `was` is followed back through every earlier delete. It changes nothing in the open list, and older apps and `grocery_items` skip it.

**By item, not by product.** Two "milk" items have two claims. The app matches by product today and changes to this rule.

**Chat.** Today each phone reads "i'll get the wine" with its own English rules (`readChat`), so two versions can disagree, and SQL cannot do it at all. From now on the phone of the person who **wrote** the line adds the `claim` row to the same change. Interpreted once, when written, by the author's phone. The row names the item or line that the message is about, or the message itself when there is none yet. When the author backs out in words (such as "actually i can't" or "i can't get the ice"), the phone adds `unclaim` rows in the same change for open items they hold that the line is about. `readChat` stays for older lines and older apps. An explicit row wins over a reading of the same line. The server never reads chat lines, so a claim made only in words by an older app looks free in the browser.

## 4. Replay and `journals.json`
The open list does not change. Add journals with an optional `claims` answer (`item id → holder`), checked by both sides:
1. claim, then unclaim by the same person
2. claim by A, then claim by B
3. claim, buy, undo the purchase: the claim is back
4. claim on a chat line, then an item made `from` it
5. claim by a guest, with and without a name
6. claim on a deleted item, on an unknown id, and on an item that came back with `was`, twice
7. claim and an ordinary check in one change
8. two items with the same name, one of them claimed

**Settled December 31, 2026:** the id rule was tried in `ChatList.kt` on main (b2a929d). 37 of 38 tests in `ChatListTest`, `OldAppReplayTest`, `BadConnectionsTest` and `ChatShoppingTest` passed unchanged. The one that failed was a deleted item coming back with its claim, and it passes with `was` (`ChatListTest` and `OldAppReplayTest` were run again with it). The trial is not merged. `was` has not been tried in SQL.

The rule in section 3 gave the right answer for cases 1 to 6 in a PGlite trial on December 30, 2026, before `was`.

## 5. Old clients

| Client | What happens |
|---|---|
| Last public Android app | Skips `guest`, `claim` and `unclaim`. The list stays right. Checked on December 29, 2026 for SQL, and by reading `HouseLog.kt` for the app |
| App with claiming but before this RFC | Shows a guest's claim as "someone" |
| Page left open since before the deploy | Sends fewer arguments, and the defaults apply. Ignores `by` |
| New page, old server | The call is refused. The Worker therefore deploys after the SQL |
| Single-use links | See and check only, as today |
| Backup and restore | Names come back with the journal of a saved copy |

## 6. Onboarding
The app's claiming lesson keeps its words. The page needs no tutorial: the button says it.

## 7. Privacy and vendors
Policy text to publish first:
> If you open a list from a link and give a name, the people on that list see it next to what you add or take. We keep it with the list until the list is deleted. You can skip it.

- The name is kept in the browser for that link only. No cookie, and no use across links.
- Nothing shows members' names to a browser.
- A guest who wants a name removed: the owner removes the item, but the change stays in the journal until the list is deleted. State this honestly. Removing names from the journal comes with account deletion work.
- Children: party links reach everyone. No other question is asked, and no name is required.

**Notifications.** A guest's claim sends nothing in this version. A guest's add says "leo added ice" instead of "someone added ice". Names are cut to 24 characters on the server.

## 8. Flag, rollout, rollback
`guest_names` for the page, set in the Worker. The app needs no flag to **read** names. Order: policy, SQL, app that reads names, Worker with the flag off, flag. Undo: flag off, then the previous function. Rows already written stay and are skipped.

## 9. Verification
- `guest.cjs`: each rule in section 3, two guests at once, limits, bad names, single-use links, ended links, and that no answer contains a member's name or id.
- `journals.json` on both sides.
- `worker.test.mjs`: names are printed as text, never as HTML.
- App: `Household` adder and getter with a guest name, and the chat claim row written once.
- Phones: guest on iPhone Safari takes the wine, a member sees "wine · leo", the owner turns the link off, and the page says so.

## 10. Alternatives and open questions
- Anonymous Supabase accounts for guests: real identities, but they count as members and users, and need deleting. Later, if guests need to come back on another device.
- A member's name to guests: only after people can choose their own display name.
- Decided by Avi: a member's claim says "taken" in the browser until display names exist.

## 11. Work split
| Slice | Owner | Can start |
|---|---|---|
| Journals and the claim replay in Kotlin | A1, checked by A4 | After the open chat pull requests merge, they change the same file |
| SQL functions and `guest.cjs`, on a local test database first | A3, reviewed by A1 | When Accepted |
| Page | A2 | When Accepted, against a fake answer |
| App reads names, writes chat claims | A2 | When Accepted |
