# G-220: Does the iPhone app build? (check, don't merge)

Check for A1 (comment 8265551029 on #15). Branch `a4/G-220-ios-check` from
`agent/v1.16-ios` (`9d5b37a`). The check runs on GitHub's `macos-26` runner
without signing and without live settings. Nothing is merged.

The results below are also in the `ios-check` annotation on the pull request.
Full screenshots and logs are in the workflow run artifacts
`ios-check-screenshots` and `ios-check-output` (kept for 7 days, not in Git).

## 1. Does it compile?

Yes, for the iOS Simulator without signing (`xcodebuild -project
iOS/Grocery.xcodeproj -scheme Grocery -sdk iphonesimulator
CODE_SIGNING_ALLOWED=NO build`). The app also installs and starts in the
Simulator.

Two small fixes were needed, one commit each. No behavior changes:

1. `iOS/Grocery/Replay.swift`: `ReplayEngine.readStock` is now `mutating`
   (it changes `stock` and `aliases`).
2. `iOS/Grocery/Account.swift`: the conditional cast `item as? SecKey` is now
   `item as! SecKey` (Swift rejects the conditional downcast to this
   CoreFoundation type; the call succeeds only in the `errSecSuccess` branch).

Not checked: signed build for a real iPhone, TestFlight, and a build on a
Mac. Signing needs an Apple team and profile; that is not part of this check.

## 2. Does it read a list the way we do?

`supabase/tests/journals.json` from latest `main` (23 cases) replayed with
`Models.swift` and `Replay.swift` in file order:

| Case | About | Same or different | What differs |
| --- | --- | --- | --- |
| 1 | — | different | Order: expected `eggs, bread [x], milk`, got `bread [x], eggs, milk`. Undo puts the bought item back at the top; expected puts it after items added later. |
| 2–13 | — | same | |
| 14 | — | different | First difference at position 5: expected `bread [ ], soap [x], rice [ ], rice [x]`, got `soap [x], bread [ ], soap [x], rice [ ]`. Order differs around items restored by undo. |
| 15–23 | chat, reactions, older app, claims | same | |

Summary: 21 same, 2 different, of 23.

**Fields and actions the iPhone does not know**

- `claim`, `say`, `react`: skipped. They do not show up as grocery items.
- `from`: dropped when a row is decoded; the `add` row still shows as an
  item.
- `room` with `place` in a stock row: the iPhone keeps `room` and drops
  `place`. This contradicts `AGENTS.md` rule 6 ("`room` is the category old
  apps know, `place` is the real one. Write both, read `place` first").

**A change from this app, read back by the old app**

- The iPhone writes these actions: `add`, `edit`, `check`, `uncheck`,
  `delete`, `undo` (list), `buy`, `undo` (trip), `import`, `stock`.
- The last public release (`Android/.../old/HouseLogTest8.kt`) handles every
  one of them and ignores fields it does not know. The iPhone never writes
  `from`, `who` or `place`.
- Answer by code comparison: yes, the old app reads a change from this app
  the same way.
- Not run here: the Kotlin `OldAppReplayTest` itself. This branch has no
  Android CI job.

## 3. What it looks like

Screenshots in the Simulator: first start, empty list, a list with ten
made-up items, one item edited, and the lists sheet ("settings"), at normal
text and at the largest accessibility text size. The app has **no settings
screen**; the closest screen is the "lists" sheet, opened here through an
invite link (`grocerylist://join/...`) with ten made-up items behind it.

**UX.md audit**

| UX.md rule | Result |
| --- | --- |
| Opens on the list; permissions then tutorial come once before it | Pass: first start shows the list with tour step 1/7 over it. |
| Invite opens first and signing in is part of it | Partly: the invite link opens the lists sheet, but this build has empty server settings, so it says "account and shared lists are unavailable in this build". |
| Tutorial shows new/changed steps after an update | Fail: only a `walkthroughSeen` flag (`GroceryScreen.swift:27,61-63,442`); a returning user sees nothing new after an update. "how to use" replays the whole tour. |
| All permissions asked at the start, each with what it is for | Fail: microphone is asked when tapping mic (`Voice.swift`), location/notifications from tour steps 7–10 or stores (`Stores.swift`). |
| Every screen has empty, loading and error states | Fail: the empty list is a blank black area after the tour (`GroceryScreen.swift:157-207`). Loading/error text exists for network actions. |
| Destructive actions get undo, not confirmation | Fail: delete (`×`, `Grocery.swift:277-284`) has no undo; undo exists only for add and purchases. |
| No internal words: sync, inventory, build | Fail: "offline edits sync per list" (`ListsView.swift:41`), "unavailable in this build" (`ListsView.swift:196`, `Account.swift:152,191`), "home inventory" (`GroceryScreen.swift:392`, `ListsView.swift:310`). |
| Minimum touch target 44pt; no tiny icon as the only way | Partly: `tapTarget()` sets only a 44pt height (`Theme.swift:11-13`); short text buttons such as "home" are narrower than 44pt. Delete is a tiny `×` glyph as the only way to delete (44pt frame, `GroceryScreen.swift:279-288`). |
| Never cut: what is uploaded | Fail: the relay uploads audio (`Voice.swift:120-147`) but no screen says audio goes to Google Gemini (the Android lesson does). |
| Layout holds at largest text | Fail: see below. |
| Lowercase, short titles/buttons, familiar patterns | Mostly pass; headings and buttons are lowercase. No settings screen exists for sign-in, backup or tour replay. |
| Screen-reader labels and state not by color only | Pass in code: check/delete/edit buttons have labels; selected list uses `[x]` plus "active" label; no meaning only by color. |
| Contrast | Pass in the pictures: white and grey monospaced text on black. |

**Largest text (accessibility-extra-extra-extra-large): the screens break**

- Tour panel: caption is cut off ("Entries stay lowercase and keep…") and
  "skip" wraps to "ski/p" (`GroceryScreen.swift:398-438`). The panel does not
  scroll.
- List header: "grocery" breaks into "gro/cer/y"; the list selector is cut
  to "per…v".
- Rows: item names are cut to "…milk"; the `[ ]` check box is no longer
  visible in the 44×44 frame (`GroceryScreen.swift:266-272`), so checking an
  item off is not possible from the picture. "sour-dough bread" wraps over
  several lines.
- Bottom bar: "stores (0) home how to use" wraps as "store s (0)", "how to
  use".
- Lists sheet: the title "lists" wraps to "list s"; the list row is cut to
  "[x] per…".

## 4. What is missing against Android `main` and the chat in #95

| Feature | Needed for the small first app | On iPhone | Rough days |
| --- | --- | --- | --- |
| Sign in (email code/link) | yes | yes in code (`Account.swift`, `ListsView.swift`); needs server settings at build time; not tested against a server here | 1–2 to test/fix |
| Open an invite link | yes | partly: `grocerylist://join/…` works; an `https://` invite needs Associated Domains and the hosted link file, not present; join needs server settings | 1–2 |
| One shared list (create, rename, delete, members, sync) | yes | yes in code (`Household.swift`, `ListsView.swift`); not tested against a server here | 1–2 to test/fix |
| Chat with the paper list (#95, G-303) | yes | no (`Chat.kt`, `ChatList.kt`, `ChatPicks.kt`, `Messages.kt` have no iPhone side) | 8–12 |
| Notifications | yes | partly: local arrival alert and test alert exist; no remote push for shared-list changes; no time-sensitive entitlement | 2–4 |
| Home inventory and restock hints | yes | yes in code (`HomeView.swift`, `Nudges`) | 1–2 to check |
| Voice input | yes | partly: recording, relay signing and phone speech fallback exist, but the relay does not accept the iPhone signature today, so it falls back to phone speech | 2–4 |
| Nearby store discovery | no | partly: uses Apple MapKit directly, not our stores worker | 2–4 |
| Backup and restore, recovery phrase | no | no (`Backup.kt`, `Cloud.kt` have no iPhone side) | 4–6 |
| Settings screen, replay tour, privacy link | no | no (only "how to use" and the lists sheet) | 1–2 |
| Tutorial steps shown after update | no | no (one tour, shown once) | 1–2 |
| App icon and privacy manifest | yes for TestFlight | no asset catalog, no app icon; privacy manifest lists no collected data | 1–2 |

## 5. Recommendation

- Go on from these files; do not start again. The Simulator build and app
  start work, and 21 of 23 shared journal cases match.
- `Replay.swift`: rewrite (undo order; read `place` first and write both room
  and place; keep `from`/`who`). `Models.swift`: keep (add the missing row
  fields). Keep all 12 other Swift files: `Grocery.swift`,
  `GroceryScreen.swift`, `GroceryApp.swift`, `Household.swift`,
  `Account.swift`, `Stores.swift`, `StoresView.swift`, `ListsView.swift`,
  `HomeView.swift`, `Voice.swift`, `Storage.swift`, `Theme.swift`. Leave out:
  none.
- Before a small first app: fix largest-text layout and tour, add an empty
  state and delete undo, remove internal words, add the settings screen,
  app icon, signing/entitlements and privacy manifest.
- Needed for that app: sign in + invite link + one shared list (about 2–4
  days to finish and test), notifications (about 2–4 days), chat with the
  paper list (about 8–12 days).
- Backup/restore (about 4–6 days) and our nearby-store service (about 2–4
  days) come later.
