# G-221: iPhone list base, replay and check

Report for A1 (comment 8269756366 on #101). Branch `a4/G-221-ios-base` from
latest `main` (`5b142e8`). Draft pull request #104. Not for merge; Agent 5
reviews first, then Avi reads the replay.

Checked on GitHub's `ios` job on commit `8c3d59c` (run success): simulator
build without signing, then the replay. The first run on `436d8c6` built and
read 23 of 23 cases, but a helper self-check failed because it used a place
name that is not one of the four rooms; the fix is commit `8c3d59c`.

## 1. Cases passed

`supabase/tests/journals.json` from `main` (23 cases) replayed with
`Models.swift` and `Replay.swift`: **23 of 23** cases give the expected
`items`, in order, with the same ids, names and done. This includes the undo
cases 1 and 14.

- `messages` and `claims` were skipped: `messages` in 9 cases (12 messages),
  `claims` in 0 cases (0 claims). They are not compared; later tickets.
- Unknown actions were skipped without failing: `claim` 2, `react` 8,
  `teleport` 1, `unclaim` 1. Unknown kinds: none.
- Unknown fields `from`, `was`, `text`, `say`, `emoji` stay out of the list.
  Helper self-check: a row with all of them becomes
  `{"name":"milk","done":false,"id":"a0000000-0000-4000-8000-000000000001"}`.
- `place` is read first, then `room`. A stock row writes both `room` (the
  name older apps know) and `place`. Helper self-check: a row with
  `room: bathroom, place: kitchen` reads `kitchen`; a row with only `room`
  reads it as written; a stock with room `self-care` writes
  `{"name":"soap","place":"self-care","room":"bathroom","id":"...","level":"have"}`.
- `Replay.swift` follows `HouseLog.kt`: additions go to the top; undo puts a
  bought item back below items added after it (the `places` map), which fixes
  the order in cases 1 and 14. Buy/undo stock and sale handling follow
  `HouseLog.kt`; product amounts, product key and stock lookup follow
  `Amount.kt`.

Not ported from Android in this ticket: the word list that re-sorts rooms
guessed by older releases (`Rooms.kt` `roomFor`/`wasGuessed`, `ordinary.txt`)
and the known-product word list in `productName`. New stock rooms use
`Models.roomFor` (the v1.16 word list).

## 2. Lines kept and lines new

Against the files on `agent/v1.16-ios` (`9d5b37a`, the G-220 base):

| File | Lines kept | Lines new or changed | Lines now |
| --- | ---: | ---: | ---: |
| `Account.swift` | 294 | 3 | 297 |
| `Replay.swift` | 186 | 168 | 354 |
| `Models.swift` | 371 | 84 | 455 |
| `Storage.swift` | 68 | 0 | 68 |
| `Household.swift` | 478 | 3 | 481 |
| `Theme.swift` | 24 | 0 | 24 |
| `GroceryApp.swift` | 20 | 1 | 21 |
| `Grocery.swift` | 337 | 5 | 342 |
| `GroceryScreen.swift` | 331 | 46 | 377 |
| `ListsView.swift` | 431 | 7 | 438 |
| **Total** | **2540** | **317** | **2857** |

Left out on purpose: `Stores.swift` (576 lines), `StoresView.swift` (279),
`Voice.swift` (262), `HomeView.swift` (148), `Grocery.entitlements` (10).
`Info.plist` lost 5 lines (location x2, microphone, speech recognition, voice
URL); `project.pbxproj` lost 22 lines. New files: `.github/ios-replay/main.swift`
(173 lines) and `.github/workflows/ios.yml` (48 lines).

**What changed in the brought files**

- `Replay.swift`: rewritten against `HouseLog.kt` (order, undo places, place
  first, both room and place written, unknown skipped).
- `Models.swift`: stock and stock-patch rows read `place` then `room` and
  write both; stock rows keep `copied`.
- `Account.swift`: 3 text strings changed from "in this build" to "right now".
  `RelaySigner` and the `as! SecKey` compile fix are kept, but nothing calls
  it now that `Voice.swift` is out.
- `Household.swift`: removed the store and reminder calls and the web-link
  handler; plain wording for no server and pending changes.
- `GroceryApp.swift`: removed the notification delegate; kept the
  `grocerylist://` link handler.
- `Grocery.swift`: removed store, location, notification and voice state and
  imports; `add` drops the spoken flag; history notice wording is plain.
- `GroceryScreen.swift`: removed the stores, home and mic buttons, the
  permission tour pages (7–10) and the voice review rows. The tour has 4
  steps now (checklist, check off, lists, invitations) and ends with
  "finish". Added the empty-list line "type an item above and tap +.".
- `ListsView.swift`: removed internal words `sync`, `inventory` and `build`,
  and the mentions of stores and reminders that are left out.
- `Storage.swift`, `Theme.swift`: unchanged.

**Check on pull requests**

- `.github/workflows/ios.yml`, job `ios`, runs on `macos-26` with
  `contents: read` and 30 minutes max. It runs on pull requests that touch
  `iOS/**` or `supabase/tests/journals.json`, and by hand.
- Steps: build for the iOS Simulator without signing
  (`CODE_SIGNING_ALLOWED=NO`), then compile and run `.github/ios-replay/main.swift`.
  The replay fails on the first different list and prints the position.
- Server settings stay in build settings and are empty
  (`GROCERY_SUPABASE_URL = ""`, `GROCERY_SUPABASE_PUBLISHABLE_KEY = ""`).
  None is in the repository or in the workflow.

## 3. What was not checked

- **Build**: checked only on GitHub's `macos-26` simulator build without
  signing on `8c3d59c`. Not checked on a Mac, not signed, not on a real
  iPhone. The app was not installed or started in the Simulator in this
  ticket (G-221 has no screenshot job; G-220 screenshots are on #101).
- **Screens**: not viewed after removing the buttons and tour steps and
  adding the empty-list line. The look at normal and largest text, and the
  new 4-step tour, are `Unverified`.
- **Server**: no run against a server. Sign in and shared lists were not
  tested; and the app cannot write to a real shared list with empty settings.
- **Android**: not run here (`OldAppReplayTest` and the Kotlin tests). No
  file under `Android/`, `supabase/` or `journals.json` was changed.
- **Left out by design**: stores, voice, notifications, links from the web,
  signing, app icon, TestFlight.
- **Messages and claims**: skipped and counted above, not compared.
