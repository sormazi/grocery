# G-223: iPhone live updates (ticket 3)

Report for A1 (comment 8273405720 on #112). Branch `a4/G-223-ios-live`
at `9374551` on `a4/G-222-ios-lists` (`6406b88`). Draft pull request
#118, base `a4/G-222-ios-lists`. Not for merge. No file under `Android/`
was changed.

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
- **Token.** `AccountClient.liveToken()` returns the current token and
  expiry and refreshes it through the existing auth code. A task wakes
  90 seconds before expiry, refreshes, and calls
  `LiveUpdates.updateToken`; a joined connection receives an
  `access_token` event. A reconnect uses the newest token. The
  connection sends the Android heartbeat and a WebSocket ping every 25
  seconds.
- **Who is here.** `Grocery.present` is filled from presence state/diffs.
  `Presence` counts phones by `phx_ref`, like Android's `Presence`. The
  list header shows up to three member badges, people here first, with
  the coral border when here, and its spoken label adds
  `"<names> here now"`. The member rows in list settings say `here now`
  for present members. `seen` and `typing` broadcasts are ignored.
- **Tests with a fake connection** (`.github/ios-live/main.swift`, compile
  `Live.swift` only, run in the `ios` job): lost and back (sync again on
  rejoin, presence cleared), delays 1, 2, 4, 8, 16, 30, 30 and
  `retryNow`, two quick events during a sync (one extra sync), switching
  lists in the middle (old connection closed, its later events and loss
  do nothing), unknown `seen`/`typing`/opaque events, broken messages
  (not JSON, `{}`, `[]`), a new token reaches the open connection and
  is used on reconnect, presence counts phones, and close cancels a
  waiting retry.

## 2. Checks and results

- **Live tests locally**: built and ran with Swift 6.0.3 on Linux
  (`Live.swift` + `.github/ios-live/main.swift`): all 36 checks **passed**.
- **Replay**: `Models.swift`, `Replay.swift` and `journals.json` are not
  changed. Local Linux replay on this branch still passes 33 of 33 with
  all self-checks.
- **GitHub `ios` job on `9374551`**: **passed** — Simulator build without
  signing, replay of 33 journals, and the 36 live update checks.
- **GitHub `ui` job on `9374551`**: **passed** — the 7 inherited G-222
  Simulator UI tests. The fake Python server has no WebSocket support, so
  on this branch the live connection fails and retries quietly while the
  existing sync flows still work.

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
- **Token refresh timing** was checked by code and fake test (updateToken
  sends `access_token`; reconnect uses it), not against a real expiring
  JWT.
- **Android differences**: retry wait is 1–30 seconds as A1 asked
  (Android uses 2–60); iOS sends `access_token` in-band before expiry
  (Android's heartbeat closes and reconnects when near expiry); iOS has
  no `seen` UI yet, so `seen` is ignored with `typing` as instructed.
