# UX.md — interface rules

Read this before designing or revising any UI. When you finish a screen,
name which rules drove the layout. Goal: minimize confusion, effort, and
mistakes; help the user finish their task as fast as possible.

Tiebreaker when rules conflict: task completion > consistency > decoration.
Never apply these mechanically.

## Choices and structure
- One clear purpose per screen. Remove irrelevant or low-priority options.
- Break complicated decisions and long content into small steps/groups.
- Recommend an option when the user may struggle to choose.
- Preselect the safest, most common option. Defaults must be easy to change
  and never create unexpected commitments.
- Show essentials first; reveal advanced options only when relevant.
- Put the most important information first and the final action at the end.
- Never ask the user to remember information between screens; prefill what
  they already provided.

## Layout and hierarchy
- Group related labels, controls, and information together; use spacing,
  not borders, to show relationships.
- One dominant call to action per section; secondary actions stay quiet.
- Similar elements look and behave the same. Never give different actions
  the same visual treatment. Reuse components before creating new ones.
- Use familiar patterns: navigation, search, settings, and account where
  users expect them. Do not invent a pattern without a meaningful advantage.
- Remove decoration and visual noise. The hierarchy must read at a glance.

## Targets and reach
- Minimum touch target 44pt, with spacing between targets. No tiny icon as
  the only way to act; enlarge the hit area around important controls.
- Place actions beside the content they affect; form submission near the
  final input.
- On mobile, primary actions sit in the bottom third (one-thumb reach).

## Feedback and motion
- Acknowledge every action within ~400ms. Show loading/success states when
  results are not instant; optimistic updates when safe.
- Animate state changes (added, checked off, reordered), not decoration.
  List interactions must feel instant; ~300ms spring is the ceiling, not
  the target.
- Respect reduced-motion. Every screen needs empty, loading, and error
  states — design all three, not just the happy path.

## Accessibility floor
- Contrast: 4.5:1 body text, 3:1 large text and UI components.
- Every interactive element has a screen-reader label; state (selected,
  disabled, expanded) is announced, not only colored.
- Never encode meaning in color alone.

## Errors
- Accept reasonable input variations; explain requirements before submission.
- Disable impossible actions instead of erroring after the tap.
- Destructive actions get undo, not confirmation dialogs. The exception is
  what cannot be undone (delete backups, account, list or history; replace
  backups): ask once, and say what is lost.
- After an error: preserve the user's work, say what went wrong in plain
  language, say exactly how to fix it, offer retry/restore/cancel.

## Flow completion
- Minimize steps; remove unnecessary confirmations and screens. Shortcuts
  for frequent actions.
- Show progress in multi-step flows; save progress; make resuming easy.
- End every flow with a clear completion state: what was accomplished and
  what happens next. Never end on an empty or ambiguous screen.

## Wingding: list first
- The app opens on the list. Only two things come before it, once: the
  permissions, then the tutorial over the list. No welcome, sign-in or backup
  screen. Test: after those, a new user adds an item within five seconds.
- Someone who comes from an invite came for that list, so the invite opens
  first: join, then the permissions and the tutorial. Signing in is part of it.
- The tutorial is shown to everyone, new or returning. After an update it shows
  only the steps that are new or changed. It can be skipped and replayed.
- A feature and its step (`Lesson` in Onboarding.kt) change together, in the
  same pull request. TourTest fails when they no longer match.
- A new list is private and on the phone unless sharing is picked.
- A shared list used as a chat reads in the order it was said. What people agree
  to buy is offered above the box; once made, "to buy" comes first and "chat"
  below it, without checkboxes. Nothing in the chat is moved or removed. From then
  on a product you ask for or claim goes on it as you say it, and one undo takes back
  both. What someone else said, or what might be talk, is still offered.
- When two or more people talk in a shared list, it is shown as a conversation: their
  messages, and what there is to buy on a paper that floats on top, at the right to
  begin with. It has no "chat" and "to buy" headings. A tap opens the paper and checks
  things off, a drag moves it off a message. Stores, home and settings are then behind
  the list's name. Shared lists nobody talks in, and the tutorial, stay a plain list.
  So does one that is mostly groceries, because messages have no checkboxes. What is
  checked is always on the paper, where it can be unchecked.
  (Replaces the rule above where `CONVERSATION` is on. It is off until it was tried.)
- In a conversation, what people agree on goes on the paper by itself, with one undo for the
  message and what it put there. A tap on a product in a message puts it on or takes it off.
  Other words, a long press and a screen reader open the message, where the same can be done.
  A word we do not know is suggested there first, since it may be no thing to buy.
- The mic of a conversation is on the open paper, because it hears things to buy and doesn't write down
  what is said. What it hears goes on the paper and never becomes a message. Where the audio goes is said
  there too. Folding the paper up while it records throws the recording away.
- Only products we know are offered from a chat, or what someone says to buy. When it is
  wrong anyway, "these aren't items" stops it, on that phone only. One undo brings it back.
- An offer names what it would add ("to buy: ice"), never only how many.
- People are elements, as in the periodic table: a tile with two letters of their name, in
  chats, on lists and at the top. Whoever would get the same letters gets another one of
  their own name ("Ma", "Mi", "Mk"), and never a number unless their
  name has no letters. The large tiles have how many things someone is getting in the corner. It is the same on every phone (`Elements.kt`). The
  whole name is one tap on the list's name away, in the item's window, and in what a screen reader says.
- Who is getting an item is their tile after it ("wine · Ma"), yours too, from what they say in
  the chat or from the item's window. Crossed out always means bought. The app only
  puts a name on what someone said they'd get themselves; when unsure, it doesn't.
- Any other list is grouped by the rooms of home. One main button ends the trip; undo
  is always about the last change only.
- Everything on the phone works without an account. Ask for sign-in only
  when someone shares, joins or backs up, then finish what they started.
- One line above the list is the only place the app speaks first
  (`Notice` in GroceryScreen.kt): one at a time, one per visit, dismissible.
- All permissions are asked at the start, each with what it is for. The app
  keeps working without any of them, and says what is missing where it is used.
- A permission is not consent to backup, purchase sharing or nearby stores.

## Wingding: words
- Lowercase. Titles and buttons: 1–3 words. Supporting text: one short
  sentence. Don't repeat the title in the body.
- Errors: the problem, then the fix. Success: one line that goes away.
- No internal words: sync, inventory, build, token, copy ids. New server
  messages get plain wording in `friendlyMessage`.
- Never cut: what is uploaded, who can read it, background location, what
  can't be undone. Say it where the choice is made, not earlier.
- Say "encrypted" only when a recovery phrase is set.
- Daily backup comes with signing in: preselected on the form, with what is
  saved and who can read it, and easy to switch off. Someone already signed in
  turns it on with the switch. Purchase sharing is its own choice, off until picked.

## Wingding: look
- Black and white. Text is in the phone's own font; Courier Prime Bold for headings only. Coral is for the
  one main action and for what the app noticed and the bell's button on the icon.
- One exception: the paper in a conversation is warm paper with dark ink (`Paper.kt`).
  Nothing else looks like paper. It has its own moves: new words print, a pencil crosses
  things out, a stamp lands when everything is bought, it unfolds, and it swings when the
  chat is busy, at most once in ten minutes. None of them blocks a tap.
- Reuse: `PageHeader`, `Toggle` ([on]/[off]), `Fold` (> / v), `Note`,
  `StatusNote`, `NoticeButton` (main), `OutlineButton` (other), `AppDialog`
  (the message menu opens at the message),
  and the motion in Motion.kt. `> text` opens or does something (not in the
  message menu and message box, where icons take over).
- One back button per page, top right, the same as the phone's own back.
- Rare or risky options sit behind a `Fold` or a settings row.
- Check every screen at 320 dp wide with 1.5x text.

## Checklist for every interface
1. Identify the user's primary goal.
2. Design the shortest clear path to it.
3. Make the next action visually obvious.
4. Remove anything that distracts from task completion.
5. Immediate feedback after every interaction.
6. Prevent errors before they occur.
7. Preserve user work when something goes wrong.
8. Confirm clearly when the goal is complete.
