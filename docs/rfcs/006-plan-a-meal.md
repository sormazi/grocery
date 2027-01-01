# RFC 006: Planning a meal together

**Status:** Accepted January 1, 2027 (reviewed by Agent 5 at ca855cb) | **Author:** A1 | **Built by:** A3 (server), A7 (app), A5 (reminders) | **Avi approval:** flow, words and privacy sentence, December 31, 2026. Publishing the policy and each deploy still need a yes. Avi approved the drawings on December 31, 2026 too
**Tickets:** G-410 (drafting on the server), G-411 (plan in the app), G-412 (reminders)

## 1. Problem and goal
"dinner at mine friday, tacos?" turns into twenty messages about who brings what. Goal: one person drafts the shopping list in a minute, everyone takes something, and nothing is forgotten. Not here: recipes, allergies, prices, splitting costs, asking who comes, and an app that writes in the chat by itself.

## 2. What people see

| Moment | Words |
|---|---|
| You wrote about a meal | Above your message box, only for you: "plan tacos for friday?" with **plan it** and a way to dismiss it. Also always in the list's menu: "plan a meal" |
| The questions | "making", "for" (people), "when", and **draft the list**. Under that button: "google's gemini gets what you're making and for how many, never the chat. people at google may read it." |
| The draft, only for you | Things with amounts on the paper list. Tap to cross out, type to add. "only you see this until you share it", **share with everyone** |
| While it is written | "writing the list…" |
| No draft came back, or offline | "couldn't draft this. add things yourself." with **try again**. The rest works |
| Closed before sharing | The offer line says "your tacos list" with **open** |
| In the chat | "tacos for 5, friday 7 pm. who's getting what?", "6 of 10 taken" and **pick something**, which opens the paper with open things first |
| Everything is taken | "all 10 taken", "you're bringing 6 limes and 2 bags ice" if you hold something, and **see the list** |
| Each open thing | **i'll get this**, as in RFC 003 |
| The evening before | "tacos tomorrow: limes, ice and cheese still need someone" |
| The day itself | "tacos tonight: you're bringing limes" ("tacos today" for a meal before 5 pm) |

`UX.md` rules used: ask only what we can't guess, prefill the rest, one main action, undo instead of a confirmation, plain words. A drafted list is a suggestion until a person shares it.

## 3. Contract

### The plan is a message
An RFC 005 message with one more optional field, and its things as ordinary rows in the same change:
```json
{ "kind": "list", "id": "<change uuid>", "time": 1767052800000, "rows": [
  { "id": "<message uuid>", "name": "tacos for 5, friday 7 pm. who's getting what?", "done": false, "action": "add", "source": "typed",
    "say": true, "text": "tacos for 5, friday 7 pm. who's getting what?",
    "plan": { "what": "tacos", "for": 5, "at": 1767398400000 } },
  { "id": "<item uuid>", "name": "6 limes", "done": false, "action": "add", "source": "chat", "from": ["<message uuid>"] } ] }
```
- **A valid `plan`** sits on a row with `say: true`. `what` is 1 to 60 long after trimming, without control characters or line breaks. `for` is a whole number from 1 to 50. `at` is the start in milliseconds. Every length in this RFC counts like Kotlin's and JavaScript's `length`. Anything else (`null`, a missing field, `for: 51`) is no plan: the rest of the row works as if `plan` were not there.
- **Changing it** is an RFC 005 `edit` row, with `say: true`, that carries `text` and the whole `plan`. In `seq` order, every edit sets the text, an edit with a valid plan replaces the whole plan, and any other edit keeps the plan. A message that was not shared as a plan never becomes one by an edit. An edit counts when the text **or** the plan differs, both when written and when read. As in RFC 005 the replay takes edits from any member. The app offers them only to the person who made the plan.
- **The sentence.** The app writes it from the plan's fields, at sharing and again at every change, in the author's time zone. The day is a weekday when it is less than 7 days away, otherwise a date ("tacos for 5, fri jan 22, 7 pm"). A plan has no other way to edit its text. Only an older app can make the two disagree. Then the message shows its text as it is, and the paper, the count and the reminders follow `plan`.
- **Limits when sharing or changing:** `at` lies between now and one year from now, and a plan is shared with 1 to 40 things. Changing it later doesn't look at the number of things. Without a thing, **share with everyone** is off. Things crossed out in the draft are not shared.
- **After a change** the things stay as they are, also when the meal or the number of people changed. The change has the usual undo, which is another edit.
- **Deleting it** is the RFC 005 `delete` row, the only way to end a plan early. Its things stay on the list, because someone may already have them. The undo right after sharing takes back both.
- A list can have several plans. Nothing stops two people from planning the same dinner, and each can delete theirs.
- Sharing and changing work offline and are sent later, like any message.
- **A backup doesn't keep `plan`.** A restored plan is an ordinary message, without a count or reminders. `plan` on a row with `source: "restore"` is no plan.

### Its things, and "6 of 10 taken"
- **Its things** are the items whose `from` names the message. Every member can add one from the plan's paper, which writes `from`, and delete or buy one, as on any list. An item that was on the list before is not part of the plan, even with the same name. Sharing always adds rows of its own and never changes an older one.
- **Counted by item id, never by product**, as RFC 003 does for claims. Two "6 limes" of one plan are two things. A different "6 limes" that is crossed out changes nothing here.
- **Taken** means that someone holds it, or that it is crossed out or bought. Deleted things are in neither number. With no things left, the message shows only its text.
- **Nobody can claim the message itself.** RFC 003 lets a claim name a message, which would take all its things at once. For a message with a valid plan the app never writes such a row, and "i'll get this" as a reply to it claims nothing. `Plan.kt` also ignores such a claim when it receives one. **pick something** is the way.
- One function in `Plan.kt` answers all of this, for the message and for the reminders.

### The offer
Worked out on the phone, only from a message its owner just sent. It appears when the message has both:
1. a meal word (dinner, lunch, brunch, breakfast, bbq, barbecue, cookout, potluck, picnic) or a dish from a fixed list in `Plan.kt`, and
2. today, tonight, tomorrow, a weekday or a date that isn't over.

It stays away when the message has "was", "were", "had" or "went", and when the list has an open plan for that day. "making" is filled with the dish, else with the meal word. It never sends anything, and shows once for each message. Dismissing is remembered on this phone only. A1 adds the 30 test messages to the ticket.

### The draft before sharing
Kept on this phone only, one for each list, until it is shared, dismissed or its time has passed. Leaving the list, signing out or being removed deletes it. It is not in the backup and no one else is told. Starting a plan while there is a draft opens that draft. Changing the meal or the number of people never asks Google again by itself: it needs another tap on **draft the list**, which replaces all drafted things, crossed out or not, and keeps the ones the person typed. Changing the time sends nothing. While an undo is showing, the offer line waits for it.

### Drafting
`POST /draft` on the voice server (`relay/`):
```
content-type: application/json    content-length: required, 1 to 400
x-time, x-attestation: exactly as /infer, with the same 60 seconds and the same keys
x-signature: base64, over the bytes of  x-time + "\n/draft\n"  and then the body's bytes as received
{ "meal": "tacos", "people": 5 }
→ 200 { "items": ["16 tortillas", "6 limes"] }
```

| Answer | When |
|---|---|
| 400 | Wrong content type or length, not JSON, a missing, extra or invalid field. `meal` and `people` follow `what` and `for` |
| 401, 403 | As `/infer` |
| 404 | Another path, or not `POST` |
| 409 | This phone already used this `x-time` or a later one for a draft |
| 429 | Over a limit, or Google answers 429 |
| 502 | Any other failure at Google, more than 10 seconds, or an answer that isn't the fixed format |

The app shows the same words for all of them. The signature names the path, so a signed request for one path can't be used for the other. `/infer` does not change.
- **Cleaning the answer**, in this order: trim, lower case without a locale, drop what is empty, longer than 40, repeated, or has a control character, a line break, `://` or `www.`, then keep the first 20. Nothing left is 200 with `[]`, and the app treats `[]` as no draft.
- The model gets `meal` as data, with a fixed answer format, like the voice request. It is asked for groceries and things for the table only, and for nothing when the meal isn't something to eat or drink.
- **Limits**, in a counter of their own (a second object of the same class, or a class of its own), so voice and drafts never use up each other: 10 a day and 5 a minute for each phone, 20 new phones a day, and `DAILY_DRAFTS` for everyone, 200 unless Avi changes it. A missing or invalid `DAILY_DRAFTS` refuses every draft. A day is a UTC day. A call counts from the moment it passes the limits, also when Google then fails.
- Nothing is saved. Neither `meal` nor the items are logged. Status, duration, token counts and cost may be, as for voice.
- Asking twice drafts twice. The app sends one request at a time and none by itself.

### Reminders
Each phone works them out from its own copy of the list. No server part.

| | Evening before | The day itself |
|---|---|---|
| Set for | 6 pm | 10 am, only when the meal starts at 11 am or later |
| Still sent when late | Until 10 pm | Until the meal starts |
| Who | Every member with the app, when something isn't taken | Someone who holds things that are neither crossed out nor bought |

"Before" and "day" are days in the phone's time zone. "Late" is for alarms that Android delivers late. A phone that first learns of a plan, or of its new day, after 6 pm or 10 am skips that reminder.
- **Names:** all of them up to three, from four on the first three and "and 1 more". One notification for each plan.
- **When the time comes,** the phone syncs that plan's list, for at most 10 seconds, and uses its own copy if the connection fails. Right before posting it reads everything again from its own copy and stays quiet unless all of this is true: signed in to the same account, still a member, notifications on for this list, the plan there and not waiting to be deleted, the window still open, something to say. The server answering that the person isn't a member is not a failed connection: no reminder.
- **Once each.** The phone remembers list, message, which of the two, and the plan's day. That survives a restart. Moving the dinner to another day allows new reminders, moving the hour doesn't.
- **Set again** after each sync, share, change, delete, undo, restart, app update and change of time zone or clock. An undone delete brings back a reminder that wasn't sent, if its window is still open.
- **Taken away,** with any that are showing: the plan is deleted, the person leaves, is removed or signs out, the list is deleted, or the flag goes off.
- They use the existing "Shared list changes" channel and the list's own notification switch, open the list, and contain no more than the sentence in section 2. An inexact alarm is enough: no new permission.

## 4. Replay and `journals.json`
The open list does not change: both replays skip `plan`. One new case proves it: a plan with two things, an edit that changes only `plan`, an edit with an invalid plan, one thing claimed and bought, then the plan deleted. The expected list has the other thing. The conversation's own replay (`Conversation.apply`) changes as described above, with tests in `PlanTest`.

## 5. Old clients

| Client | What happens |
|---|---|
| Last public Android app | Shows the plan's sentence as one line and the things as items, like any message today |
| App with messages but before this RFC | Shows an ordinary message. The things are on the paper list |
| Any app without `/draft` on the server | 404, so "couldn't draft this" |
| Browser page | The things with **i'll get this**, and the sentence as today's messages |
| Backup and restore | The sentence comes back as an ordinary message, the open things as ordinary items |

## 6. Onboarding
No step changes, with the flag on or off. "chat lists" ("talk in a shared list. grocery finds what to buy and who's getting it.") stays true, and the offer appears when it is useful. `checkTour` still runs.

## 7. Privacy and vendors
No new company. Google already gets voice recordings through the same server. Policy text to publish first:
> When you ask the app to draft a shopping list for a meal, we send what you typed for the meal and the number of people to Google's Gemini service. Google may use it to improve its products, and human reviewers may read it.

The table of companies gains "meals you ask us to draft a list for" for Google and Cloudflare. The chat, names, the date and the list are never sent. The Data safety form: user content, sent only when asked, not saved.

## 8. Flag, rollout, rollback
`plan_meal`, off by default, read as in RFC 001, and only together with the conversation. Order: policy, server, app with the flag off, flag. Undo: flag off. Plans already made then read as ordinary messages, and their reminders stop. Turned on again, they are plans again, and reminders whose window hasn't passed are set. The flag only stops the app. To stop the server as well, set `DAILY_DRAFTS` to 0.

## 9. Verification
- Server: bodies that are too large, malformed or signed for the other path, limits, a slow and a broken answer from Google, items that break the rules, and that logs hold neither meal nor items.
- App: two phones changing one plan offline in both orders, an older app's edit, an edit of the day only, fields and their limits, the counter with claims, purchases and deletes, edit and delete, the offer on 30 example messages of which half must stay quiet, turning the phone in the middle of a draft.
- Reminders, with a fake clock: both moments, nothing open, muted list, sign-out, restart, time zone, an edited day and hour, a plan made on the same day before and after 10 am, late alarms, and a delete, a sign-out and a removal during the 10 seconds.
- Phones: plan on one, take things on two others, and get both reminders with the app closed. Phones that stop background work can deliver late or not at all.

## 10. Alternatives and open questions
- A new kind of change for plans: older servers refuse unknown kinds. Rejected.
- Reading the chat with a model to notice a dinner: sends private talk to a company. Rejected.
- Reminders from the server: more reliable and works for iPhones that weren't opened, but needs a new scheduled job with access to lists. Later, if phones prove unreliable.

## 11. Work split
| Slice | Owner | Can start |
|---|---|---|
| Journal case | A3, with G-410 | When Accepted |
| G-410: `/draft` in `relay/`, with tests | A3, reviewed by A1 | When Accepted |
| G-411, part 1: `Plan.kt`, `PlanDraft.kt`, no screens | A7 | Now |
| G-411, part 2: `PlanScreen.kt`, the message, the offer | A7 | Part 1 and the chat on `main`, RFC 003 in the app, drawings approved (done December 31, 2026) |
| G-412: `PlanReminders.kt` | A5, reviewed by A6, A1 looks at the sync | `Plan.kt` from G-411 has its functions |
| Policy text | A3, Avi publishes | When Accepted |
