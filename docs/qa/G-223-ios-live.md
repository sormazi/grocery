# G-223: iPhone live updates (ticket 3)

Report for A1 (comments 8273405720 on #112 and 8274887362 on #107).
Branch `a4/G-223-ios-live` at `2041f5e`: token fix `bbf192a`, merge of
`a4/G-222-ios-lists` `ef582ce`. Draft pull request #118, base
`a4/G-222-ios-lists`. Not for merge. No file under `Android/` was changed.

## 1. What changed

- **One connection per open list, while the app is in front.**
  `Live.swift` holds the protocol state; `Realtime.swift` holds
  `URLSessionLiveConnection` on `URLSessionWebSocketTask` and
  `NetworkWatch` on `NWPathMonitor`. No new library.
- **Join.** Opens `ws(s)://<project>/realtime/v1/websocket?apikey=…&vsn=1.0.0`,
  then sends `phx_join` to `realtime:house-<list>` with the same settings
  as Android `HouseApi.subscribe`: `postgres_changes` on `households`
  (`id=eq.<list>`) and `house_members`, `presence` on with key `uid`,
  and the access token. After the join reply it sends the presence
  `track`. A session change, sign out, background or a list change
  closes the connection; every callback checks its generation, so an old
  connection cannot touch a new list.
- **Events only ask for a sync.** `postgres_changes` and `system` call
  `syncActive`; no payload is applied. Join also syncs once. Events
  during a sync set one "again" flag, so two quick events give one more
  sync afterwards.
- **Retry.** A lost connection clears presence and tries again after 1,
  2, 4, 8, 16, 30 seconds, then stays at 30 until a join succeeds
  (which resets the wait to 1 second). The 15-second check runs while
  there is no connection and stops when the connection joins; it starts
  again on loss. Coming back to the app syncs and reconnects at once;
  the network watch closes the old connection and syncs at once when the
  network returns. `retryNow()` cancels a waiting retry and connects at
  once.
- **Token.** `AccountClient.token()` keeps the 60-second margin for
  other requests; `liveToken()` asks for a token with at least 120
  seconds left (`LiveTokenPolicy`). A task wakes 90 seconds before
  expiry, refreshes once, and calls `LiveUpdates.updateToken`; a joined
  connection receives an `access_token` event. A reconnect uses the
  newest token. The connection sends the Android heartbeat and a
  WebSocket ping every 25 seconds.
- **Who is here.** `Grocery.present` is filled from presence state/diffs.
  `Presence` counts phones by `phx_ref`, like Android's `Presence`. The
  list header shows up to three member badges, people here first, with
  the coral border when here, and its spoken label adds
  `"<names> here now"`. The member rows in list settings say `here now`
  for present members. `seen` and `typing` broadcasts are ignored.
- **Tests with a fake connection** (`.github/ios-live/main.swift`, compile
  `Live.swift` only, run in the `ios` job; 42 checks): lost and back (sync
  again on rejoin, presence cleared), delays 1, 2, 4, 8, 16, 30, 30 and
  `retryNow`, two quick events during a sync (one extra sync), switching
  lists in the middle (old connection closed, its later events and loss
  do nothing), unknown `seen`/`typing`/opaque events, broken messages
  (not JSON, `{}`, `[]`), a new token reaches the open connection and
  is used on reconnect, presence counts phones, close cancels a waiting
  retry, and (new for A1's token fix) 60/120-second margins, a wake 90
  seconds before the end, and one refresh making one request.

## 2. Checks and results

- **Live tests locally**: built and ran with Swift 6.0.3 on Linux
  (`Live.swift` + `.github/ios-live/main.swift`): all 42 checks **passed**
  on `bbf192a` and on the merged tree `2041f5e`, including "one refresh
  makes one request".
- **Replay**: `Models.swift`, `Replay.swift` and `journals.json` are not
  changed. Local Linux replay still passes 33 of 33 with all self-checks.
- **GitHub `ios` job on `2041f5e`**: **passed** — Simulator build without
  signing, replay of 33 journals, and the 42 live update checks.
- **GitHub `ui` job on `2041f5e`**: **passed** — all 11 Simulator UI tests
  (the 7 inherited plus the 4 new G-222 tests with cancel). The fake Python
  server has no WebSocket support, so on this branch the live connection
  fails and retries quietly while the sync flows still work.
- **GitHub checks on `2041f5e`**: `ios`, `ui`, `pictures`, `server`,
  `contracts` and `secrets` **passed**. `android` failed once with exit
  code 1 although no Android file changed between `a51634e` and `2041f5e`;
  the same Android tree passed on `ef582ce`, and the rerun on this report
  commit **passed**.

## 3. What was not checked

- **No live server, no keys.** Nothing connected to Supabase Realtime.
  The join payload, presence and `access_token` message follow Android's
  `HouseApi.subscribe` and Supabase's protocol docs, but were only
  tested against the fake connection.
- **Not on a Mac or iPhone.** The real `URLSessionWebSocketTask`
  connection, `NWPathMonitor`, heartbeat, token task and header badges
  were not started or viewed on a Simulator here. Presence on screen is
  **Unverified**. The live connection was not seen receiving a real
  Postgres change.
- **Token refresh timing** was checked by code and the fake test (60/120
  second margins, one refresh makes one request, updateToken sends
  `access_token`; reconnect uses it), not against a real expiring JWT or
  a real `/auth/v1/token` refresh.
- **Android differences**: retry wait is 1–30 seconds as A1 asked
  (Android uses 2–60); iOS sends `access_token` in-band before expiry
  (Android's heartbeat closes and reconnects when near expiry); iOS has
  no `seen` UI yet, so `seen` is ignored with `typing` as instructed.
