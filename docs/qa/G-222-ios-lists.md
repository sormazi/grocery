# G-222: iPhone sign in, join, shared lists and claims

Report for A1 (review comment 8271016801 on #104 and comment 8276996522 on
#112) and Agent 5. Branch `a4/G-222-ios-lists` at `7fb221c` on top of
`a4/G-221-ios-base` (`b7a6bbf`). Draft pull request #112. Not for merge. No
file under `Android/` was changed. The only
`supabase/` change is `supabase/tests/journals.json`, brought from `main`
(33 cases, 10 with `claims`) so the replay compares claims.

## 1. Rules used

From `UX.md`:

- **Grocery: list first.** The app opens on the list. Sign-in is asked only
  when someone shares or joins, then finishes what they started (`sign in to
  share "<name>".`, `sign in to join.`). An invite opens first, before the
  list. One notice line above the list.
- **Grocery: words.** Lowercase; titles and buttons 1–3 words; supporting
  text one short sentence. No internal words: offline text says "changes go
  out when you're back online." (Android says "offline · changes sync
  later."; "sync" is on the no-internal-words list, so the word changed, the
  meaning did not). Server messages go through `friendlyMessage`. What is
  shared and who can read it is said where the choice is made (join and
  create list forms).
- **Grocery: look.** Black, white, monospace; Courier Prime Bold for titles
  only; coral for the one main action (`done shopping`, `send code`, `join`,
  `create`, `ok`) and for what the app noticed (`> invited to a list ·
  review`). `> text` opens or does something; `FoldRow` hides list settings,
  copy personal items and no-code help. One `done`/back button top right.
- **Targets and reach.** Touch targets at least 44pt; the add box and
  `done shopping` sit in the bottom third; row actions sit beside the row.
- **Accessibility floor.** Every control has a screen-reader label; checked
  state is `[x]`/`[ ]` plus a label, not color alone; claims read "you're
  getting it", "<name> is getting it", "leo, from the link", "someone with
  the link"; adder badge reads "added by <name>"; a darker/lighter palette
  follows light and dark through system colors. Titles scale with Dynamic
  Type and rows restack at accessibility text sizes.
- **Errors.** Impossible actions are disabled (`send code` until the email
  looks like an address, `join with code` continue until a link or code is
  pasted, `create` until the name has 1–48 characters). Error lines give the
  problem and the fix ("use a full address, like name@example.com", "check
  the link or code."). Destructive delete list, leave list and remove member
  ask once and name what is lost; undo purchase/undo add is the undo for
  checking off and adding.
- **Feedback and motion.** Busy labels (`sending…`, `signing in…`,
  `loading…`, `joining…`, `copying…`, `checking…`) and a status line updated
  as state changes; offline is a plain line, not an alert.

From the Android screens on `main` (order and words copied):

- `ListUi.kt`: lists sheet (`lists`, `> new list`, `invite`, `> join with
  code`, `invite link or code`, `> continue`, `cancel`, `list settings`,
  `only the owner can rename this list.`, `> delete list` / `> leave list`
  with their loss text, member rows and remove, `> copy personal items`,
  `members will see N list items, M home items and P purchases.`, `N already
  here are skipped.`, `nothing new to copy.`, list kinds `only you`,
  `only you · temporary`, `shared`, `temporary`, `N open`).
- `InviteScreen.kt` / `RFC003.md` section 3: "you're invited to", "<from>
  invited you to", list name, card line, "link ended", "it was turned off or
  replaced. ask for a new one.", the members/operators sentence, "sign in to
  join.", "not now", "decline", "join", "joining…".
- `GroceryScreen.kt`: list header (list name, `[lists] · kind · N open`),
  row suffix ` · you` / ` · <name>` / ` · leo` / ` · ?`, `added by <name>`,
  the item window claim button (`i'll get this`, `i can't get this`, `i'll
  get this instead`, `you're getting this.`, `<name> is getting this.`),
  `done shopping`, `all checked off. tap done shopping.`, `type an item
  below and tap +.`, purchased fold, `undo purchase` / `undo add`.
- `HouseholdScreen.kt` / `Household.kt`: `invite_card` RPC body `{"link":
  code}` and `{name, from, people, left, house?}`; guest name `leo` and
  unnamed `?`.

## 2. What changed

- **Sign in** (`InviteView.swift`, new): `SignInPanel` uses the existing
  email-code code in `Account.swift` (otp, verify, resend wait, paste of a
  link or 6–8 digit code, `> have a code`, `> change email`, `no code?`).
  `AccountView` adds `done`, sign out and delete account with what is lost.
  No new auth method, no new server call.
- **Join**: pasted link/code in the lists sheet (`> join with code`) and
  `grocerylist://join/<code>` plus the existing web link go through
  `inviteCode` / `receiveInvite`. The invite screen shows the card and
  explanation first; for a signed-out person the sign-in form is part of
  it, and after sign-in it joins by itself. Links that open the app wait
  for signing in; "not now" keeps the invite pending, "decline" clears it.
- **Shared lists** (`ListsView.swift`, rewritten): rows show `[x]`/`[ ]`,
  name, kind and open count; `invite` for the owner with the link once
  turned on; new list form with `temporary · no restock ideas` toggle and
  sign-in first; list settings fold:   rename (owner only, `only the owner can rename this list.`), members with
  remove, `> copy personal items` preview and copy, `> delete list` / `> leave
  list` with Android text. While the owner's group link is on (`inviteLinkOn`
  from the server's `link`), the owner also sees Android's `> turn off link`;
  its alert (`turn off link?`, `turn off` / `cancel`) sends `uninvite` and the
  button goes away. Switching lists, losing the list and signing out clear the
  link state.
- **Claims** (`Models.swift`, `Replay.swift`, `GroceryScreen.swift`,
  `Household.swift`, `Grocery.swift`): `Claim` and per-item set of claims,
  one claim per member or guest per item; a new claim replaces an earlier
  one and its `was` chain; a claim from a member who is no longer in the
  member list does not count; guest claims stay. `from` is the member who
  claimed; `was` chains to an earlier claim. `authors` records who added an
  item. On screen: suffix ` · you` / ` · maya` / ` · leo` / ` · ?` with the
  spoken label, `M` adder badge for items added by someone else, "added by
  <name>" in the item window, and the claim button with Android's three
  labels. Claims are compared in the replay harness, not skipped.
- **Offline**: changes stay in the phone's pending queue and are sent once,
  oldest first, in `Household.syncActive` (`after_seq` from the server's
  echoed changes; pending rows stay until the server returns them; a
  change already sent is not sent twice). The list shows "offline · changes
  go out when you're back online." and the action is tried again with
  `retry`. No live server or key is used; `GROCERY_TEST_SERVER` and
  `GROCERY_TEST_UID` exist only in `#if DEBUG` and only read environment
  values.
- **Fonts and look** (`Theme.swift`, `GroceryApp.swift`, `Info.plist`,
  `project.pbxproj`): `CourierPrime-Bold.ttf` from `google/fonts`
  (`ofl/courierprime`) with its `OFL.txt` replaces Press Start 2P
  (`PressStart2P-Regular.ttf` and its OFL entry removed). Titles use
  `CourierPrime-Bold` relative to body text; all other text is the system
  monospace. The forced dark scheme is removed; colors follow the system in
  light and dark. New shared pieces: `NoticeButtonStyle`, `OutlineButtonStyle`,
  `ToggleRow`, `FoldRow`, `ShareSheet`.
- **Self-checks and check job** (`.github/ios-replay/main.swift`,
  `.github/workflows/ios.yml`): the replay now counts claims as compared
  (not skipped) and adds a self-check for member filtering and authors.
  `ios.yml` adds an error annotation with the failing build or replay lines
  so failures are readable in the check-run. It also builds Release for the
  Simulator without signing and fails if `NSAllowsLocalNetworking` is in the
  built app's `Info.plist`.
- **Pictures** (`.github/ios-pictures/shoot.sh`,
  `.github/workflows/ios-pictures.yml`, `.github/ios-fake/server.py`): a
  fake local server serves `/auth/v1/otp`, `/auth/v1/verify`,
  `/auth/v1/token`, `/auth/v1/logout`, `/rest/v1/rpc/invite_card` and
  `grocery_v2` (`status`, `sync`, `create`, `rename`, `invite`, `join`,
  `leave`, `drop_list`, `remove`, `uninvite`) with test data only; `/test/reset`
  takes `link: true` to start with a group link on, and `/test/state` reports
  `links`. `shoot.sh` boots an
  available iPhone Simulator, sets appearance and text size, installs the
  Debug build and takes 16 screenshots: sign in, empty list, list with
  claims (`milk · maya`, `eggs · ?`, `bread · leo`, badge `M`), and join,
  each in light and dark, normal and largest text. Picture mode is
  `#if DEBUG` and only reacts to `GROCERY_PICTURE` / `GROCERY_TEST_*`
  environment values; the join picture passes a `grocerylist://join/...`
  link through the same `receiveInvite` path, because `simctl openurl` left
  the system "Open in Grocery?" prompt over later pictures.
- **UI tests and debug network rule** (`iOS/GroceryUITests/`,
  `.github/ios-ui/run.sh`, `.github/ios-fake/server.py`,
  `.github/workflows/ios.yml`): a new `ui` job boots an iPhone Simulator,
  runs the Debug app against the stateful fake server and taps: sign in
  with a code, join from a pasted link, add, undo add, check off, done
  shopping, undo purchase, claim and release, rename, leave, and an
  offline change that goes out once after the server returns. Test-only
  environment hooks (`GROCERY_UI_TEST`, `GROCERY_TEST_RESET`) are inside
  `#if DEBUG`. The owner-control tests on `ef582ce` cover remove a member,
  turn off the invite link (take back the invitation), delete a list and copy
  personal items, each with its cancel path. `NSAllowsLocalNetworking` is
  only in Debug builds: `Info.plist` keeps it under `#if DEBUG`; plist
  preprocessing is on for Debug (with `DEBUG=1`) and Release (without
  `DEBUG`), so Release drops the block. The `ios` job builds Release for the
  Simulator without signing and fails if the built app's `Info.plist` has
  `NSAllowsLocalNetworking`. Joining from the lists sheet now waits for the
  sheet to close before showing the invite.
- **Journals**: `supabase/tests/journals.json` is the 33-case version from
  `main` / `a3/RFC-003-guest-server` (10 claims cases).

## 3. Checks and results

- **Replay**: on the `ios` job of `7fb221c`, and locally with
  Swift 6.0.3 on Linux (`Models.swift`, `Replay.swift`,
  `.github/ios-replay/main.swift`): **33 of 33** cases pass, `claims
  compared: 12 in 10 cases`, unknown actions skipped `react` 8,
  `teleport` 1, unknown kinds none. Claims filter self-check: claims 2,
  after member left 1, authors 2. Pending claim self-check: a claim before
  sync shows the signed-in member, a pending unclaim clears it, and a
  pending claim without an actor is not counted.
- **A5 review fix (comment 8272073040)**: a claim tapped offline now shows
  at once. `Grocery.commit` stamps pending shared changes with the signed-in
  member as `actor` (the server payload still sends only the change), and
  `ListReplay.replay` takes `pendingActor` for pending entries saved without
  one; `Grocery.rebuildActive` passes the signed-in `uid`. Self-check:
  `pending claim = me, without actor = 0, after pending unclaim = 0`.
- **Build**: GitHub `ios` job builds Debug and Release for the Simulator
  without signing, checks the Release `Info.plist`, and runs the replay; it
  passed on `7fb221c`. `InviteView.swift` and all changed screens compile
  there.
- **UI tests (Simulator, fake server)**: the `ui` job passed on `7fb221c`
  (and on `ef582ce`): all 11 tests passed (`** TEST SUCCEEDED **` in the
  kept output). The 7
  earlier tests still pass: `testSignInWithCode`, `testJoinFromPastedLink`,
  `testAddCheckDoneAndUndo` (add, undo add, check off, done shopping,
  undo purchase shows the purchased fold again and `0 open`),
  `testClaimAndRelease` (`i'll get this`, then `i can't get this`),
  `testRenameList`, `testLeaveList` (as non-owner), and
  `testOfflineChangeGoesOutOnce` (server down, add bread, offline line,
  server up, offline line clears and exactly one add op arrives).
  New on `ef582ce`:
  `testRemoveMemberWithCancel` (cancel keeps maya on the server and the
  screen; remove deletes her from the server and the row),
  `testTurnOffInvitationWithCancel` (starts with the fake server's link on;
  cancel keeps it on; turn off reaches the server and the button goes away),
  `testDeleteListWithCancel` (cancel keeps the list on the server; delete
  removes it and the app returns to the personal list), and
  `testCopyPersonalItemsWithCancel` (adds tea on the personal list; cancel
  sends no op; copy sends one `import` op and shows `Edit tea` on the shared
  list).
- **GitHub checks on `7fb221c`**: `ios`, `ui`, `pictures`, `server`,
  `contracts` and `secrets` **passed**; `Supabase Preview` skipped.
  `android` failed in "Test and build" because Robolectric could not fetch
  `org.robolectric:android-all-instrumented:14-robolectric-10818077-i7`
  from Maven; all 15 `TourTest` cases failed with that fetch error in the
  `android-test-report` artifact. No Android file changed, and the same
  Android tree passed `android` on `a4/G-223-ios-live` at `43273c7`.
- **Local networking only in Debug**: `cpp -P -DDEBUG=1 iOS/Grocery/Info.plist`
  contains `NSAllowsLocalNetworking` once; `cpp -P iOS/Grocery/Info.plist`
  has none, and both outputs parse as plists. `INFOPLIST_PREPROCESS = YES`
  is on both Debug (with `DEBUG=1`) and Release (no definitions). The
  Release build step in the `ios` check passed on `7fb221c` and found no
  `NSAllowsLocalNetworking` in the built app's `Info.plist`.
- **Pictures**: taken by `ios-pictures` on `7fb221c` with the fake
  server. All 16 were looked at: sign in (reason line, email field, `send
  code`, `done`), empty personal list (header kind line, guidance, add box,
  `how to use`), shared list with claims (header, `[ ] coffee` with `M`
  badge, `[ ] milk · maya`, `[ ] eggs · ?`, `[ ] bread · leo`), and join
  (`maya invited you to`, list name, card line, share text, sign-in form,
  `not now` / `decline`) — normal and largest text, light and dark.
  At largest text title and header wrap, and rows restack claim and badge
  under the name instead of cutting to `...`; the join screen scrolls to
  the buttons. One run had the simulator's own notification banner over
  the dark list picture; the final run was clean.

Decisions and adaptations:

- Offline wording drops "sync" (see above). The G-221 empty guidance is
  kept as Android says it in `GroceryScreen.kt` ("type an item below and
  tap +.").
- The item window (`ItemSheet`) and the list settings use the Android words
  but iOS sheets/folds instead of Compose dialogs; delete/leave/remove use
  an iOS alert naming what is lost.
- List rows show `[ ]`/`[x]`, name, claim suffix and adder badge; the
  Android `ItemDialog` claim button appears in the item sheet.
- The join picture uses the `#if DEBUG` environment hook instead of
  `simctl openurl`, to avoid the system prompt; the real custom-scheme and
  web-link handlers are unchanged.

## 4. What was not checked

- **Not on a Mac, a signed build or an iPhone.** Only GitHub's Simulator
  builds (Debug and Release) without signing and the fake-server pictures.
  The Release app was built and its `Info.plist` checked, but it was not
  run.
- **UI tests are automated, on a Simulator, against the fake server.** They
  cover sign in with a code, join from a pasted link, add and undo add,
  check off, done shopping, undo purchase, claim and release, rename, leave,
  remove member, turn off the invite link, delete list, copy personal items
  (each with cancel), and the offline change. No one tapped them by hand, on
  a device, or against the real server. The iOS share sheet from `invite` was
  not driven; the turn-off test starts with the fake server's link on.
- **No live server, no keys.** Nothing ran against Supabase, the Workers or
  the real email flow. The fake server only proves the request/response
  shapes used by the screens shown.
- **Tests on Android and the JS suites** were not run here; the new
  journals file is the one from `main`. Android `checkTour` was not run
  because no Android file changed.
- **Left for later tickets**: word lists, home view, backup, stores, voice,
  notifications, app icon, TestFlight.
