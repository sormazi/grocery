# G-133: iPhone messages, saved and read (ticket 4, part 1)

Report for A1 (issue #133). Folder `.worktrees/a4-ios-messages`, branch
`a4/ios-messages`, code commit `39bb3bc`
(`39bb3bc31d65d82502fef31778cb8d792a7276c2`); this report is a later
docs-only commit on the branch. Draft pull request #135 into `main`, base
`d9bd604`. Not for merge. No file under `Android/` or `supabase/` was
changed; `Replay.swift` is unchanged.

## 1. What changed

- **Reading the conversation** (`iOS/Grocery/Messages.swift`, `Conversation`,
  `conversation(_:me:)`). Reads the journal only, never the open list. A row
  with `say` is read as said; older lines are kept with `said = false`. Words
  use `text` only when `normalized(text) == normalized(name)`, otherwise
  `name`. Reads `re`, edits (an edit without `text` shows its `name`; an edit
  of capitals only counts), deletes and undo, and reactions (last per person,
  `""` takes it back, guest ignored, over 32 UTF-16 units skipped). Rows in
  one change read from the last row to the first. Server changes come in
  `seq` order, then this phone's unsent changes. A restored row
  (`source: "restore"`) has no author and uses its own `at` time.
- **Time shown.** `JournalMerge` keeps the server's `at` beside each change.
  A message's time is the earlier of its `time` and `at`; without `at` it is
  `time`, and `shownTime(now:)` hides it while more than two minutes ahead.
  `dayHeadings` never goes back to an earlier day and a hidden time does not
  move the day.
- **Writing.** `saying` (send and reply, with optional item rows after it),
  `editing`, `deleting`, `reacting`. Text is trimmed, has no ISO control
  characters except line breaks and tabs, is at most 2,000 UTF-16 units and
  never cuts inside an emoji (Swift grapheme clusters keep family emoji
  whole). Every row about a message carries `say: true`. A reaction longer
  than 32 UTF-16 units is not written.
- **Held deletes.** `Grocery.deleteMessage` saves the delete at once with a
  local `held` mark on its journal entry. The entry stays out of
  `pendingEntries`, so sync does not send it, while `Conversation` and
  `Replay.swift` hide the message here. `Grocery.undoDeleteMessage` (and
  `CacheFile.takeBackHeld`) removes the held row and rebuilds the open list.
  A new change releases earlier held rows (`CacheFile.record` and
  `Grocery.commit`), including another message. `Grocery.pause`,
  `selectList` and `switchActive` release when the app or list is left;
  `Grocery.run` releases before it checks unsent changes for leave, drop,
  sign-out and delete account; `Grocery.init` releases held rows in every
  cached list when the app starts again after dying. `held` is never in the
  change payload. `pendingEntries` and `hasPending` skip held rows.
- **The list stays right.** `Replay.swift` is not changed. Its open list
  still skips messages for home, sales and suggestions, as before; the new
  reader never builds list items.
- **Unread and seen.** `unread` counts said rows from others after the last
  seen `seq` (restored rows and own rows do not count). `deliveryState` says
  `waiting to send`, `sent` or `seen` from `seq` and the seen `seq`. `Seen`
  reads a `list_seen` answer (ignores people who do not share), and
  `AccountClient.listSeen` calls it. Nothing about unread or seen is written
  to the journal.
- **Plans are skipped.** `OpRow` does not keep `plan`; the message shows its
  text, and an edit that changes only the plan leaves `edited` false.
- **Model wiring.** `Grocery` gets `messages`, `deletedMessage`,
  `heldDeleteOpId`, `sendMessage`, `editMessage`, `deleteMessage`,
  `undoDeleteMessage`, `reactMessage`, `releaseHeldInActive` and
  `releaseHeldChanges`. `JournalEntry` gains optional local `held` and server
  `at`; `OpRow` gains optional `re`, `emoji` and restored `at`. The new
  `Messages.swift` is in the Xcode app target. No screens changed.

## 2. Tests and numbers

- **Journal cases** (`supabase/tests/journals.json` on main `d9bd604`), local
  Linux Swift 6.1.2, `Models` with only its CoreLocation distance stubbed:
  `ios-replay` passed **35 of 35 cases** for `items`, **12 messages in 10
  cases** for `messages` (all cases that have the field), **12 claims in 10
  cases**, and all self-checks. The `ios` workflow step now compares
  `messages` too (before this branch it skipped them), and that step
  passed in CI.
- **Message checks** (`.github/ios-messages/main.swift`): **141 of 141
  checks passed** locally with Swift 6.1.2 on Linux (same files as CI, with
  the CoreLocation distance stub for `Models.swift`); the new CI step
  "Message reader, writer and held delete tests" passed on macOS:
  - writing and reading back: capitals, commas, line breaks, family emoji at
    the 2,000 limit, a NUL character, a reply to a deleted message, an edit
    of capitals only, an edit without `text`, reactions, restored message,
    plan skipped;
  - order (last row to first; unsent last), `at` and wrong clocks, day
    headings, unread, delivery state, `Seen` answer, nothing about unread or
    seen saved in the journal;
  - held deletes: a sync, another message, a second held delete, sign-out
    release before the unsent check, leaving (two caches), app death and
    next start, undo hiding then rebuilding the open list;
  - two phones on an in-process fake sync server: one writes offline, a
    held delete waits while undo is possible, another message releases it,
    both end with the same conversation.
- **GitHub checks on `39bb3bc`**: `ios`, `ui`, `pictures`, `android`,
  `server`, `contracts`, `secrets` and `screenshots` all **passed**;
  `Supabase Preview` skipped. The `ios` job passed the Debug and Release
  Simulator builds without signing, the Release `Info.plist` check (no
  `NSAllowsLocalNetworking`), journal replay, the message tests and the
  live update tests. The `ui` job passed all 11 Simulator UI tests in
  `GroceryUITests` with the fake server. The `ios` job waited about 10
  minutes for a Mac (started 21:38:55 UTC) and the `ui` job waited about 5
  minutes (started 21:33:56 UTC); both ran to the end. **No check was
  cancelled.**

## 3. What was not checked, and limits

- **No Mac or Xcode in this workspace.** I did not run the app on a
  Simulator or look at the screens. CI built Debug and Release for the
  Simulator without signing and passed the existing 11 UI tests; the chat
  screen is not part of this branch. The app's new `pause`, list switch and
  sign-out calls were built and the file helpers were tested, but were not
  exercised by a UI test here.
- **No live server, no keys.** No sync or `list_seen` call reached Supabase.
  The two-phone test uses an in-process fake sync server in the harness (same
  rules: deduplicate by change id, server `seq` and `at`, `after_seq`), not
  `.github/ios-fake/server.py` (that server has one fixed account for
  screenshots and UI tests).
- **No real phone.** Background/foreground lifecycle was checked by code
  reading and the file helpers by tests, not on a device.
- **No screens, no undo timer.** Part 2 adds the chat screen and the undo
  line. This part exposes `releaseHeldInActive` / `releaseHeldChanges` for
  the moment the undo line goes away; the timer itself is not started here.
  The chat screen also does not mark a list read or call `listSeen` yet;
  `unread`, `deliveryState`, `Seen` and `AccountClient.listSeen` are ready.

## 4. Choices the RFC does not cover, and cancellations

- `Conversation.all` keeps every journal line with `said = false` for older
  or non-message rows, like Android's `Conversation`; a row with `from` is
  an item row and never becomes a message.
- Swift grapheme clusters keep joined emoji (families, flags) whole at the
  2,000 limit; Kotlin uses `BreakIterator` on the JVM/Android.
- A second held delete releases the earlier one before it is saved, matching
  Android's "a new change makes way for the undo line".
- Sign-out releases held deletes first, then checks unsent changes as before:
  a released delete makes sign-out wait with "wait for changes to finish
  sending" until sync sends it, same as Android.
- The fake two-phone server is in-process (explained above).
- The iOS app has no backup feature on this branch; restored-message reading
  and row `at` are implemented and tested from journal rows only.
- **Cancelled checks:** none. `ios` and `ui` waited for a Mac and both
  passed.
