# RFC 006: Planning a meal together

**Status:** Draft, waits for Agent 5's review | **Author:** A1 | **Built by:** A3 (server), A2 (app), A6 (reminders) | **Avi approval:** flow, words and privacy sentence, December 31, 2026. Publishing the policy and each deploy still need a yes. The drawings are approved separately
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
  { "id": "<item uuid>", "name": "6 limes", "done": false, "action": "add", "source": "chat", "from": ["<message uuid>"] },
  { "id": "<message uuid>", "name": "tacos for 5, friday 7 pm. who's getting what?", "done": false, "action": "add", "source": "typed",
    "say": true, "text": "tacos for 5, friday 7 pm. who's getting what?",
    "plan": { "what": "tacos", "for": 5, "at": 1767398400000 } } ] }
```
- `plan` counts only on a row with `say: true`. `what` is 1 to 60 characters without control characters or line breaks, `for` a whole number from 1 to 50, `at` the start in milliseconds. A reader that finds anything else shows the message without a plan.
- **Its things** are the items whose `from` names the message. Adding one from the plan writes `from` too. Anything else on the list is not part of the plan.
- **Taken** means that someone holds it (RFC 003), or that it is crossed out or bought. Both numbers in "6 of 10 taken" leave out deleted things.
- **Changing it:** an RFC 005 `edit` row that carries `text` and the whole `plan`. An edit without `plan` keeps the plan. Only the person who made it can change it in the app.
- **Deleting it:** the RFC 005 `delete` row. The plan and its reminders end. Its things stay on the list, because someone may already have them. The undo right after sharing takes back both.
- A list can have several plans. Nothing stops two people from planning the same dinner, and either can delete theirs.
- The weekday in `text` is written once, on the author's phone. A reader draws the time from `at`, in its own time zone.
- A restored plan (`source: "restore"`) shows, and never sends a reminder.

### The offer
Worked out on the phone, only from a message its owner just sent: a meal word or a dish, and a day or time. It never reads other people's messages, never sends anything, and shows once for each message. Dismissing is remembered on this phone only.

### The draft before sharing
Kept on this phone only, one for each list, until it is shared, dismissed or its time has passed. It is not in the backup and no one else is told. Changing the meal or the number of people never asks Google again by itself: it needs another tap on **draft the list**, which replaces the drafted things and keeps the ones the person typed. Changing the time sends nothing. While an undo is showing, the offer line waits for it.

### Drafting
`POST /draft` on the voice server (`relay/`), same phone check as `/infer`:
```
content-type: application/json, at most 400 bytes
x-time, x-attestation: as today
x-signature: over  x-time + "\n/draft\n" + body
{ "meal": "tacos", "people": 5 }
→ 200 { "items": ["16 tortillas", "6 limes"] }
```
- `meal` and `people` follow the rules of `what` and `for`. Extra keys are refused with 400.
- The signature names the path, so a signed request for one path can't be used for the other. `/infer` does not change.
- The answer has 0 to 20 items, each 1 to 40 characters, lower case, groceries and things for the table only. An item with a line break, a link or a control character is dropped. `[]` when the meal is not something to eat or drink. The model gets `meal` as data, with a fixed answer format, like the voice request.
- Limits: 10 drafts a day for each phone, counted apart from voice, and a limit for everyone together that A3 sets in `wrangler.jsonc`. Over the limit: 429. Google fails or takes more than 10 seconds: 502. The app shows the same words for all of them.
- Nothing is saved, and neither `meal` nor the items are logged.
- Asking twice drafts twice. The app sends one request at a time and none by itself.

### Reminders
Each phone works them out from its own copy of the list. No server part.
- **Evening before**, 6 pm in the phone's time zone: only if some of the plan's things are not taken. Up to three names, then "and 4 more".
- **The day itself**, 10 am: only to someone who holds things of the plan that are neither crossed out nor bought. Left out when the meal starts before 11 am.
- When the time comes, the phone syncs first, for at most 10 seconds, and uses what it has if that fails. If nothing is left to say, it stays quiet.
- Set again after each sync, edit, delete, restart of the phone, change of time zone and sign-out. Never twice for the same plan and moment. A time that has passed is skipped.
- They use the existing "Shared list changes" channel and the list's own notification switch, open the list, and contain no more than the sentence above. An inexact alarm is enough: no new permission.

## 4. Replay and `journals.json`
The open list does not change: both replays skip `plan`. One new case proves it: a plan with two things, an edit of the plan, one thing claimed and bought, then the plan deleted. The expected list has the other thing.

## 5. Old clients

| Client | What happens |
|---|---|
| Last public Android app | Shows the plan's sentence as one line and the things as items, like any message today |
| App with messages but before this RFC | Shows an ordinary message. The things are on the paper list |
| Any app without `/draft` on the server | 404, so "couldn't draft this" |
| Browser page | The things with **i'll get this**, and the sentence as today's messages |
| Backup and restore | `plan` is kept in the row. No reminders from it |

## 6. Onboarding
No new step. "plan a meal" explains itself, and the offer appears when it is useful. If a `Lesson` describes the chat, it stays true.

## 7. Privacy and vendors
No new company. Google already gets voice recordings through the same server. Policy text to publish first:
> When you ask the app to draft a shopping list for a meal, we send what you typed for the meal and the number of people to Google's Gemini service. Google may use it to improve its products, and human reviewers may read it.

The table of companies gains "meals you ask us to draft a list for" for Google and Cloudflare. The chat, names, the date and the list are never sent. The Data safety form: user content, sent only when asked, not saved.

## 8. Flag, rollout, rollback
`plan_meal`, off by default, read as in RFC 001, and only together with the conversation. Order: policy, server, app with the flag off, flag. Undo: flag off. Plans already made then read as ordinary messages, and their reminders stop.

## 9. Verification
- Server: bodies that are too large, malformed or signed for the other path, limits, a slow and a broken answer from Google, items that break the rules, and that logs hold neither meal nor items.
- App: fields and their limits, the counter with claims, purchases and deletes, edit and delete, the offer on 30 example messages of which half must stay quiet, turning the phone in the middle of a draft.
- Reminders, with a fake clock: both moments, nothing open, muted list, sign-out, restart, time zone, an edited time, the same day.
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
| G-411: `Plan.kt`, `PlanScreen.kt`, the message, the offer | A2 | Accepted, drawings approved, chat on `main`, RFC 003 in the app |
| G-412: `PlanReminders.kt` | A6, reviewed by A5, A1 looks at the sync | `Plan.kt` from G-411 has its functions |
| Policy text | A3, Avi publishes | When Accepted |
