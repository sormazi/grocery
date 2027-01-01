# RFC 005: What a chat message saves

**Status:** Accepted, December 30, 2026 (reviewed by A4 at f30151b) | **Author:** A1 | **Reviewer:** A4 | **Avi approval:** both questions in section 10, December 30, 2026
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
| Sent, seen | One tick, two crossing ticks. Read out as "sent" and "seen" |
| Notification | "maya: see you at 8". For an item, as today: "maya added milk" |

`UX.md` rules used: undo instead of a confirmation, plain words, no extra steps. A2 designs the screen and names the rest.

## 3. Contract
Everything is an ordinary change with `kind: "list"`. No new `kind` and no new server function. One small addition to the answer of `grocery_v2`, see "Order and time".

**A message** is an `add` row with three optional fields. One message per change.
```json
{ "kind": "list", "id": "<change uuid>", "time": 1767052800000,
  "rows": [ { "id": "<message uuid>", "name": "ok, see you at 8", "done": false, "action": "add", "source": "typed",
    "say": true, "text": "Ok, see you at 8", "re": "<message uuid>" } ] }
```
- `say: true` marks a message and not a thing to buy. Written by the conversation's box. Rows without it are read as today.
- `text` is what was typed, trimmed at the ends, without control characters other than line breaks and tabs. 1 to 2,000, counted as Kotlin's `length`, and never cut inside an emoji. The database refuses a NUL character and the phone would retry it forever, so item names lose control characters too. `name` is always `normalized(text)`. **A reader uses `text` only when `normalized(text)` equals `normalized(name)`, and otherwise shows `name`.** So one row can't say two different things to two versions. Item rows may carry `text` too, by the same rule.
- `re` is the message this answers. The quote is read from that message, never copied, so it follows edits and deletes.
- Text from the conversation's box is never split at commas or line breaks. Items found in it are separate rows with `from`, as today, and may be in the same change. A `claim` row comes after the `add` row of its item.
- **Every row about a message carries `say: true`,** also edits and deletes, because the server sees one sync and not the row that added it.

**Edit:** `{"id","name","text","say":true,"action":"edit"}`. An edit without `text` (an older app) shows its `name`. Any edit that changes the text shows "edited", also when only capitals change, which `GroceryActivity.edit` ignores for items.

**Delete:** the existing `delete` row with `say`. It is saved on the phone at once, marked as held: this phone hides the message, and no sync sends the row. It is released when the undo line goes away, when another message is sent, or when the app leaves the list or the screen, and at the next start if the app died. **undo** removes the held row, so the message never went away for anyone else. Undo also rebuilds the open list, since removing the row alone does not bring the message back. Held is a local mark and never part of the change: `pending()` and `Outbox` skip held rows, leaving the screen saves the release before the job is planned, and signing out releases them before it checks for unsent changes.

**React:** `{"id":"<message uuid>","name":"reaction","say":true,"action":"react","emoji":"👍"}`. The last one per person and message counts, and `""` takes it back. `emoji` is one emoji, at most 32 characters; readers skip anything longer. `name` is the fixed word, so a reaction never copies a message. Members only for now.

**Who may edit and delete.** The app offers edit for your own messages, and delete for your own and to the list's owner. Both replays still apply an edit or delete from any member, because installed apps can already send them, and ignoring them on one side only would show two different lists. The server enforces it in a later RFC, once those apps are gone.

**Order and time.** Order is `seq`, and inside one change from the last row to the first, because rows are newest first. This phone's unsent changes come last. Each entry in the `changes` of `grocery_v2` gains `"at"`, the server's `recorded_at` in milliseconds. The time shown is the earlier of `time` and `at`, so a clock that is ahead can't move the day. Without `at` (an older server, or changes saved before it) it is `time`, left out while it is more than two minutes ahead of this phone. A day heading never goes back to an earlier day. A clock that is behind shows a wrong, older time on that message only. Written offline and sent later looks the same, and is right.

**Not saved in the journal:** typing, unread counts, drafts, sounds. Unread is counted on the phone: rows with `say`, from others, after the last `seq` it saw. Sent and seen come from `seq` and `house_seen`, as today.

**Notifications.** In `describe`, an `add` with `say` becomes "maya: " and the message, by the `text` rule, line breaks as spaces, cut at 200 characters. Several in one sync each get a line, oldest first, the newest three. Other changes in the same sync follow on their own line as today, except `from` rows, which add nothing beside their message. The whole text stays within 400. Every other row with `say` sends nothing in this version, and neither do rows with `source: "restore"`. A message deleted in the same sync is left out, and an edited one shows its new words.

Beside `text`, a push with a message carries `data.messages` as a JSON array of `{"who","text"}`, oldest first, the newest three, `text` cut at 200 UTF-16 units as above and `who` at 40, and `data.changes` with today's summary line without messages, left out when there is none; a push without a message keeps today's `data`. `text` and the iPhone alert are unchanged. The whole message, `JSON.stringify({ message })`, stays within 3,800 UTF-8 bytes including this device's token, `android`, `data` and the `apns` headers and payload: when over, the oldest messages are dropped first, then the last one is shortened, and if it still does not fit, `messages` and `changes` are left out and today's message is sent.

**Lists.** The new app never shows a `say` row on the paper, in home, in suggestions or in store alerts, and its replay makes no home item or purchase from one. Older apps do, as they do today.

**Backup.** A copy keeps messages from the conversation, not from the open list, so one that an older app bought is in it. Their rows carry `text`, `say` and one more optional field, `at`, the time shown. It replaces the time only on rows with `source: "restore"`. Restoring splits a list into changes of at most 500 rows and 500,000 characters, oldest part first, with ids made from the copy and the part, so a repeat adds nothing. One request carries at most 1,000,000 characters of changes, here and in ordinary syncs, so a slow connection can finish it. Copied into a list that already has messages, old ones stand under the latest day, with their own times. A restored message has `source: "restore"`: it shows no author, and only the owner may delete it.

**Claims.** Unchanged. The claim row of RFC 003 can sit in the same change as the message.

## 4. Replay and `journals.json`
The open list does not change: both replays skip the new fields and `react`. **Messages are read from the journal, not from the open list**, so an older app that checks off or "buys" a message does not remove it from the conversation. Only `delete` and `undo` do. Undoing a purchase can bring a deleted message back into the open list on every replay, with its old words. The open list stays that way, because all versions agree on it. The conversation keeps it deleted, and keeps the edit.

New journals, with an optional `messages` answer that only the app checks, and `items` that both check:
1. `text` with capitals, commas and a line break, then a reply to it
2. edit with `text`, then edit without it
3. `text` that doesn't match `name`
4. react, change it, take it back, and react to a deleted and an unknown id
5. delete, then add with the same id
6. a message checked and bought by an older app
7. a message, its `from` item and a `claim` in one change
8. a message bought, deleted, and the purchase undone, and the same with an edit in between
9. two messages in one change, which read from last to first

Leave non-breaking and other special spaces and the Greek capital sigma out of them: the JVM lowercases and splits those differently from a phone.

## 5. Old clients

| Client | What happens |
|---|---|
| Last public Android app (1.17-test8) | Shows one item in lower case with spaces for line breaks. Skips reactions. Replies look like plain lines |
| New app, server as it is now | Works, without `at`. Notifications say "maya added ok, see you at 8" until the function is updated |
| Browser page | As the old app. Its box still splits at commas and its lines have no `say` |
| Backup made before, restored after | Works. Lines come back in lower case |
| Backup made after | An older app restores `text` and `say` unchanged, and drops them in its own next copy. Replies, reactions and who wrote what are not in a backup, as authors are not today |

## 6. Onboarding
Decided with the screen. Hold for reply and edit needs one `Lesson`, and G-303 updates it in the same change.

## 7. Privacy and vendors
No new recipient and no new reader. Members and Grocery's operators can read messages, as the app says today. **Deleting hides a message; it stays in the list's history until the list is deleted**, which the policy already says for removed items. Never write "deleted for everyone" or "erased". Reactions are new data in that history: A1 checks the policy wording before release, and Avi approves any change.

## 8. Flag, rollout, rollback
Reading the new fields needs no flag. Writing them sits behind the conversation flag (`GROCERY_CONVERSATION`, off). Order: `at` in `grocery_v2` and the notification function (each needs Avi's yes), app that reads, flag on. The app also works if the server comes later. Undo: flag off. Rows already written stay readable by every version through `name`.

## 9. Verification
Tried on December 30, 2026 with a throwaway reader and 12 changes (message, reply, edits, reactions, mismatched `text`, reused id): `HouseLog.kt` on main, `HouseLog.kt` of 1.17-test8 and `grocery_items` in PGlite gave the same open list, `grocery_v2` kept every field, and today's `describe` sends nothing for a reaction. A4 tried cases 6 and 7: the same items everywhere, and a 2,000 character message works in 1.17-test8. On December 30 A4 also ran 8,005 different random journals through `HouseLog.kt` and `grocery_items` with this built (`f075507`): the same items in every one. Those were not run through 1.17-test8.

- `journals.json` on both sides, and `notify.test.mjs` for each notification rule.
- App tests: box to journal to bubble with the exact text; undo of a delete, and the app dying, a sync and another message during it; a restore above the size limit, its order and its times; a NUL character in pasted text.
- Two phones: send, reply, react, edit and delete, one of them on 1.17-test8.
- Untested until then: real phones, the live database.

## 10. Alternatives and decisions
- A new `kind: "message"`: refused by the server today, which blocks that phone's queue, and invisible to older apps and the browser.
- A separate messages table: two histories to order, back up and delete, and items made from messages would span both.
- Capitals in `name`: older code compares and stores it in lower case.
- Only the phone's clock: one phone that is days ahead would pull every later message under its date. Only the server's: wrong for a message written offline.
- Writing the delete when undo ends: lost if the app dies, after telling the person it was deleted.
- **Decided by Avi, December 30, 2026:** messages are shown exactly as typed, while items stay lower case.
- **Decided by Avi, December 30, 2026:** only the writer and the list's owner are offered delete.

## 11. Work split
| Slice | Owner | Can start |
|---|---|---|
| Reader, writer, journals, held deletes, backup, `at` in `grocery_v2` | A1, reviewed by A4 | When Accepted |
| Reliable sending (G-302) | A1, reviewed by A4 | When Accepted |
| Message box and bubbles (G-303) | A2, reviewed by A1 | After the reader and receipt step 2 are on main |
| Notification text (G-305) | A3, reviewed by A1 | When Accepted. Deploying needs Avi's yes |
