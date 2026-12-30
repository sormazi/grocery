# RFC 005: What a chat message saves

**Status:** Draft | **Author:** A1 | **Reviewer:** A4 | **Avi approval:** both questions in section 10, December 30, 2026
**Tickets:** G-301. Unblocks G-302 to G-306.

## 1. Problem and goal
In a shared list used as a chat, "Ok, see you at 8" arrives as "ok" and "see you at 8", in lower case, and the notification says "maya added see you at 8". A message needs its own words, replies, reactions, editing and deleting, without breaking installed apps, the browser page or the shopping list. Not here: photos, voice, typing, end-to-end encryption, how it looks.

## 2. What people see

| Moment | Words |
|---|---|
| A message | Exactly as typed: capitals, commas, line breaks, links, emoji |
| Edited | "edited" beside the time |
| Reply to a message that is gone | "message deleted" where the quote was |
| Hold your own message | **reply**, **copy**, **edit**, **delete** |
| Hold someone else's | **reply**, **copy**. The list's owner also gets **delete** |
| After delete | "message deleted" with **undo** |
| Not sent yet | "waiting to send" |
| Notification | "maya: see you at 8". For an item, as today: "maya added milk" |

`UX.md` rules used: undo instead of a confirmation, plain words, no extra steps. A2 designs the screen and names the rest.

## 3. Contract
Everything is an ordinary change with `kind: "list"`. No new `kind`, no new server function, no SQL change.

**A message** is an `add` row with three optional fields. One message per change.
```json
{ "kind": "list", "id": "<change uuid>", "time": 1767052800000,
  "rows": [ { "id": "<message uuid>", "name": "ok, see you at 8", "done": false, "action": "add", "source": "typed",
    "say": true, "text": "Ok, see you at 8", "re": "<message uuid>" } ] }
```
- `say: true` marks a message and not a thing to buy. Written by the conversation's box. Rows without it are read as today.
- `text` is what was typed, trimmed at the ends only, 1 to 2,000 characters. `name` is always `normalized(text)`. **A reader uses `text` only when `normalized(text)` equals `normalized(name)`, and otherwise shows `name`.** So one row can't say two different things to two versions. Item rows may carry `text` too, by the same rule.
- `re` is the message this answers. The quote is read from that message, never copied, so it follows edits and deletes.
- Text from the conversation's box is never split at commas or line breaks. Items found in it are separate rows with `from`, as today, and may be in the same change.

**Edit:** `{"id","name","text","action":"edit"}`. An edit without `text` (an older app) shows its `name`. Any edit that changes the words shows "edited".

**Delete:** the existing `delete` row. An id is single use, so the row is written when the undo line goes away or the app leaves the screen, whichever comes first. Undo before that writes nothing.

**React:** `{"id":"<message uuid>","name":"reaction","action":"react","emoji":"👍"}`. The last one per person and message counts, and `""` takes it back. `emoji` is one emoji, at most 32 characters; readers skip anything longer. `name` is the fixed word, so a reaction never copies a message. Members only for now.

**Who may edit and delete.** The app offers edit for your own messages, and delete for your own and to the list's owner. Both replays still apply an edit or delete from any member, because installed apps can already send them, and ignoring them on one side only would show two different lists. The server enforces it in a later RFC, once those apps are gone.

**Order and time.** Order is `seq`, then this phone's unsent changes. The time shown is the change's `time`, from the sender's phone: a time more than two minutes ahead of this phone is not shown, and a day heading never goes back to an earlier day.

**Not saved in the journal:** typing, unread counts, drafts, sounds. Unread is counted on the phone: rows with `say`, from others, after the last `seq` it saw. Sent and seen come from `seq` and `house_seen`, as today.

**Notifications.** `describe` in `notify.mjs`: a change whose rows include `say` becomes the message alone, by the `text` rule, cut to the limits there today. `from` rows in the same change add nothing. Reactions, edits and deletes of messages send nothing in this version.

**Claims.** Unchanged. The claim row of RFC 003 can sit in the same change as the message.

## 4. Replay and `journals.json`
The open list does not change: both replays skip the new fields and `react`. **Messages are read from the journal, not from the open list**, so an older app that checks off or "buys" a message does not remove it from the conversation. Only `delete` and `undo` do.

New journals, with an optional `messages` answer that only the app checks, and `items` that both check:
1. `text` with capitals, commas and a line break, then a reply to it
2. edit with `text`, then edit without it
3. `text` that doesn't match `name`
4. react, change it, take it back, and react to a deleted and an unknown id
5. delete, then add with the same id
6. a message checked and bought by an older app
7. a message, its `from` item and a `claim` in one change

## 5. Old clients

| Client | What happens |
|---|---|
| Last public Android app (1.17-test8) | Shows one item in lower case with spaces for line breaks. Skips reactions. Replies look like plain lines |
| New app, server as it is now | Works. Notifications say "maya added ok, see you at 8" until the function is updated |
| Browser page | As the old app. Its box still splits at commas and its lines have no `say` |
| Backup made before, restored after | Works. Lines come back in lower case |
| Backup made after | The app adds `text` and `say` to the saved rows, and an older app skips them. Replies, reactions and who wrote what are not in a backup, as authors are not today |

## 6. Onboarding
Decided with the screen. Hold for reply and edit needs one `Lesson`, and G-303 updates it in the same change.

## 7. Privacy and vendors
No new recipient and no new reader. Members and Grocery's operators can read messages, as the app says today. **Deleting hides a message; it stays in the list's history until the list is deleted**, which the policy already says for removed items. Never write "deleted for everyone" or "erased". Reactions are new data in that history: A1 checks the policy wording before release, and Avi approves any change.

## 8. Flag, rollout, rollback
Reading the new fields needs no flag. Writing them sits behind the conversation flag (`GROCERY_CONVERSATION`, off). Order: app that reads, notification function, flag on. Undo: flag off. Rows already written stay readable by every version through `name`.

## 9. Verification
Tried on December 30, 2026 with a throwaway reader and 12 changes (message, reply, edits, reactions, mismatched `text`, reused id): `HouseLog.kt` on main, `HouseLog.kt` of 1.17-test8 and `grocery_items` in PGlite gave the same open list, `grocery_v2` kept every field, and today's `describe` sends nothing for a reaction. Cases 6 and 7 were not tried.

- `journals.json` on both sides, and `notify.test.mjs` for each notification rule.
- App tests: box to journal to bubble with the exact text; undo of a delete, and leaving the screen during it; backup and restore.
- Two phones: send, reply, react, edit and delete, one of them on 1.17-test8.
- Untested until then: real phones, the live database.

## 10. Alternatives and decisions
- A new `kind: "message"`: refused by the server today, which blocks that phone's queue, and invisible to older apps and the browser.
- A separate messages table: two histories to order, back up and delete, and items made from messages would span both.
- Capitals in `name`: older code compares and stores it in lower case.
- The server's arrival time: needs a server change, and is wrong for a message written offline. Add it if wrong clocks prove common.
- **Decided by Avi, December 30, 2026:** messages are shown exactly as typed, while items stay lower case.
- **Decided by Avi, December 30, 2026:** only the writer and the list's owner are offered delete.

## 11. Work split
| Slice | Owner | Can start |
|---|---|---|
| Reader, writer, journals, backup rows | A1, reviewed by A4 | When Accepted |
| Reliable sending (G-302) | A1, reviewed by A4 | When Accepted |
| Message box and bubbles (G-303) | A2, reviewed by A1 | After the reader and receipt step 2 are on main |
| Notification text (G-305) | A3, reviewed by A1 | When Accepted. Deploying needs Avi's yes |
