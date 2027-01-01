import Foundation

final class FakeToken: LiveCancelToken {
    var cancelled = false
    func cancel() { cancelled = true }
}

final class FakeScheduler: LiveScheduling {
    private struct Pending {
        let delay: TimeInterval
        let token: FakeToken
        let action: () -> Void
    }
    private var pending: [Pending] = []

    func after(_ seconds: TimeInterval, _ action: @escaping () -> Void) -> LiveCancelToken {
        let token = FakeToken()
        pending.append(Pending(delay: seconds, token: token, action: action))
        return token
    }

    func fireNext() -> TimeInterval? {
        while !pending.isEmpty {
            let next = pending.removeFirst()
            if !next.token.cancelled {
                next.action()
                return next.delay
            }
        }
        return nil
    }

    var waiting: Int { pending.filter { !$0.token.cancelled }.count }
}

final class FakeConnection: LiveConnection {
    var onOpen: (() -> Void)?
    var onMessage: ((String) -> Void)?
    var onLost: (() -> Void)?
    var sent: [String] = []
    var connected = false
    var cancelled = false

    func connect() { connected = true }
    func send(_ text: String) { sent.append(text) }
    func cancel() { cancelled = true }
    func open() { onOpen?() }
    func message(_ text: String) { onMessage?(text) }
    func lose() { onLost?() }

    func sentObject(_ index: Int) -> [String: Any] {
        guard index < sent.count, let data = sent[index].data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
        return object
    }

    var lastObject: [String: Any] { sentObject(sent.count - 1) }
}

final class FakeFactory {
    var connections: [FakeConnection] = []
    func make() -> FakeConnection {
        let connection = FakeConnection()
        connections.append(connection)
        return connection
    }
    var last: FakeConnection? { connections.last }
}

var failures = 0
func check(_ condition: Bool, _ name: String, _ detail: String = "") {
    if condition {
        print("ok: \(name)")
    } else {
        failures += 1
        print("FAIL: \(name)\(detail.isEmpty ? "" : " — \(detail)")")
    }
}

func json(_ object: [String: Any]) -> String {
    let data = try! JSONSerialization.data(withJSONObject: object)
    return String(data: data, encoding: .utf8)!
}

func joinReply(_ connection: FakeConnection, house: String = "h1") {
    connection.message(json([
        "topic": "realtime:house-\(house)", "event": "phx_reply",
        "payload": ["status": "ok", "response": [String: Any]()], "ref": "1"
    ]))
}

func changesEvent(_ connection: FakeConnection, house: String = "h1") {
    connection.message(json([
        "topic": "realtime:house-\(house)", "event": "postgres_changes",
        "payload": ["ids": [1]]
    ]))
}

// 1. Join settings, presence, lost and back with 1, 2, 4, 8, 16, 30 seconds.
do {
    let scheduler = FakeScheduler()
    let factory = FakeFactory()
    var syncCalls = 0
    var joinCalls = 0
    var lostCalls = 0
    var seenPresence: [Set<String>] = []
    let live = LiveUpdates(
        house: "h1", uid: "me", token: "token-1", scheduler: scheduler,
        makeConnection: { factory.make() },
        sync: { done in syncCalls += 1; done() },
        onJoined: { joinCalls += 1 },
        onPresence: { seenPresence.append($0) },
        onLost: { lostCalls += 1 }
    )
    live.connect()
    let first = factory.last!
    check(first.connected, "connection starts")
    first.open()
    let join = first.sentObject(0)
    let payload = join["payload"] as? [String: Any] ?? [:]
    let config = payload["config"] as? [String: Any] ?? [:]
    let presence = config["presence"] as? [String: Any] ?? [:]
    let changes = config["postgres_changes"] as? [[String: Any]] ?? []
    let household = changes.first { ($0["table"] as? String) == "households" }
    let members = changes.first { ($0["table"] as? String) == "house_members" }
    check(join["topic"] as? String == "realtime:house-h1" && join["event"] as? String == "phx_join",
          "joins realtime:house-h1")
    check(payload["access_token"] as? String == "token-1", "join carries the access token")
    check(presence["enabled"] as? Bool == true && presence["key"] as? String == "me",
          "presence settings match Android")
    check(changes.count == 2 && household?["filter"] as? String == "id=eq.h1" &&
          household?["schema"] as? String == "public" && household?["event"] as? String == "*" &&
          members != nil && members?["filter"] == nil,
          "watches households and house_members")

    joinReply(first)
    let track = first.sentObject(1)
    check(track["event"] as? String == "presence" && track["ref"] as? String == "presence" &&
          (track["payload"] as? [String: Any])?["event"] as? String == "track",
          "tracks presence after join")
    check(joinCalls == 1 && syncCalls == 1 && live.isJoined, "syncs once after join")

    let state: [String: Any] = [
        "me": ["metas": [["phx_ref": "1"]]],
        "maya": ["metas": [["phx_ref": "2"], ["phx_ref": "3"]]]
    ]
    first.message(json(["topic": "realtime:house-h1", "event": "presence_state", "payload": state]))
    check(seenPresence.last == Set(["me", "maya"]), "presence state lists people")
    first.message(json(["topic": "realtime:house-h1", "event": "presence_diff",
                        "payload": ["leaves": ["maya": ["metas": [["phx_ref": "2"]]]]]]))
    check(seenPresence.last == Set(["me", "maya"]), "one of two phones leaving keeps the person here")
    first.message(json(["topic": "realtime:house-h1", "event": "presence_diff",
                        "payload": ["leaves": ["maya": ["metas": [["phx_ref": "3"]]]],
                                    "joins": ["priya": ["metas": [["phx_ref": "4"]]]]]]))
    check(seenPresence.last == Set(["me", "priya"]), "last phone leaving removes the person")

    first.lose()
    check(lostCalls == 1 && !live.isJoined, "lost connection is noticed")
    check(seenPresence.last == Set(), "presence clears on loss")
    let delay = scheduler.fireNext()
    check(delay == 1, "first retry waits 1 second")
    check(factory.connections.count == 2, "retry opens a new connection")
    let second = factory.last!
    second.open()
    joinReply(second)
    check(joinCalls == 2 && syncCalls == 2 && live.isJoined, "connection comes back and syncs again")

    live.retryNow()
    check(factory.connections.count == 3, "retryNow opens at once after dropping")
    let third = factory.last!
    third.open()
    joinReply(third)

    // Backoff: failures before a join wait 1, 2, 4, 8, 16, 30, 30 seconds.
    let backoffScheduler = FakeScheduler()
    let backoffFactory = FakeFactory()
    let failing = LiveUpdates(
        house: "h2", uid: "me", token: "t", scheduler: backoffScheduler,
        makeConnection: { backoffFactory.make() },
        sync: { done in done() }
    )
    failing.connect()
    var delays: [TimeInterval] = []
    for _ in 0..<7 {
        backoffFactory.last!.lose()
        if let next = backoffScheduler.fireNext() { delays.append(next) }
    }
    check(delays == [1, 2, 4, 8, 16, 30, 30], "retry waits 1, 2, 4, 8, 16, 30, 30",
          "got \(delays)")
    failing.close()
}

// 2. Two quick events during a sync mean one more sync afterwards.
do {
    let scheduler = FakeScheduler()
    let factory = FakeFactory()
    var syncCalls = 0
    var held: (() -> Void)?
    let live = LiveUpdates(
        house: "h1", uid: "me", token: "t", scheduler: scheduler,
        makeConnection: { factory.make() },
        sync: { done in
            syncCalls += 1
            if syncCalls == 1 { held = done } else { done() }
        }
    )
    live.connect()
    let connection = factory.last!
    connection.open()
    joinReply(connection)
    check(syncCalls == 1 && held != nil, "join starts the first sync")
    changesEvent(connection)
    changesEvent(connection)
    check(syncCalls == 1, "events during a sync wait")
    held?()
    held = nil
    check(syncCalls == 2, "two quick events during a sync give one more sync", "got \(syncCalls)")
    changesEvent(connection)
    check(syncCalls == 3, "a later event syncs again")
    live.close()
}

// 3. Switching lists in the middle: an old connection cannot touch the new list.
do {
    let oldScheduler = FakeScheduler()
    let oldFactory = FakeFactory()
    var oldSyncs = 0
    var oldLost = 0
    var oldPresence: [Set<String>] = []
    let old = LiveUpdates(
        house: "old-list", uid: "me", token: "t", scheduler: oldScheduler,
        makeConnection: { oldFactory.make() },
        sync: { done in oldSyncs += 1; done() },
        onPresence: { oldPresence.append($0) },
        onLost: { oldLost += 1 }
    )
    old.connect()
    let oldConnection = oldFactory.last!
    oldConnection.open()
    joinReply(oldConnection, house: "old-list")
    check(oldSyncs == 1, "old list is joined")

    old.close()
    check(old.isClosed && oldConnection.cancelled, "switching closes the old connection")
    check(oldPresence.last == Set(), "switching clears old presence")
    oldConnection.message(json(["topic": "realtime:house-old-list", "event": "postgres_changes"]))
    oldConnection.lose()
    check(oldSyncs == 1 && oldLost == 0, "nothing from the closed connection runs")

    let newScheduler = FakeScheduler()
    let newFactory = FakeFactory()
    var newSyncs = 0
    var newPresence: [Set<String>] = []
    let new = LiveUpdates(
        house: "new-list", uid: "me", token: "t", scheduler: newScheduler,
        makeConnection: { newFactory.make() },
        sync: { done in newSyncs += 1; done() },
        onPresence: { newPresence.append($0) }
    )
    new.connect()
    let newConnection = newFactory.last!
    newConnection.open()
    let join = newConnection.sentObject(0)
    check(join["topic"] as? String == "realtime:house-new-list", "new connection joins the new list")
    joinReply(newConnection, house: "new-list")
    check(newSyncs == 1 && new.isJoined, "new list syncs once")
    oldConnection.open()
    oldConnection.message(json(["topic": "realtime:house-old-list", "event": "postgres_changes"]))
    oldConnection.lose()
    check(newSyncs == 1 && newPresence.isEmpty && new.isJoined,
          "old connection events do not touch the new list")
    newConnection.message(json(["topic": "realtime:house-old-list", "event": "presence_state",
                                "payload": ["stranger": ["metas": [["phx_ref": "9"]]]]]))
    new.close()
}

// 4. Unknown events, a broken message and a new token.
do {
    let scheduler = FakeScheduler()
    let factory = FakeFactory()
    var syncCalls = 0
    var lostCalls = 0
    var presence: [Set<String>] = []
    let live = LiveUpdates(
        house: "h1", uid: "me", token: "old", scheduler: scheduler,
        makeConnection: { factory.make() },
        sync: { done in syncCalls += 1; done() },
        onPresence: { presence.append($0) },
        onLost: { lostCalls += 1 }
    )
    live.connect()
    let connection = factory.last!
    connection.open()
    joinReply(connection)
    check(syncCalls == 1, "joined before unknown events")

    connection.message(json(["topic": "realtime:house-h1", "event": "broadcast",
                              "payload": ["type": "broadcast", "event": "seen", "payload": [:]]]))
    connection.message(json(["topic": "realtime:house-h1", "event": "broadcast",
                              "payload": ["type": "broadcast", "event": "typing", "payload": [:]]]))
    connection.message(json(["topic": "realtime:house-h1", "event": "something_new",
                              "payload": ["value": 1]]))
    connection.message("this is not json")
    connection.message("[]")
    connection.message("{}")
    check(syncCalls == 1 && lostCalls == 0 && live.isJoined,
          "seen, typing, unknown events and broken messages are ignored")
    check(scheduler.waiting == 0 && factory.connections.count == 1, "broken message keeps the connection")

    live.updateToken("new")
    let tokenMessage = connection.lastObject
    check(tokenMessage["event"] as? String == "access_token" &&
          (tokenMessage["payload"] as? [String: Any])?["access_token"] as? String == "new",
          "new token reaches the open connection")

    connection.lose()
    _ = scheduler.fireNext()
    let again = factory.last!
    again.open()
    let join = again.sentObject(0)
    check((join["payload"] as? [String: Any])?["access_token"] as? String == "new",
          "reconnect joins with the new token")
    live.close()
}

// 5. close cancels a waiting retry and stops callbacks.
do {
    let scheduler = FakeScheduler()
    let factory = FakeFactory()
    var lostCalls = 0
    var syncCalls = 0
    let live = LiveUpdates(
        house: "h1", uid: "me", token: "t", scheduler: scheduler,
        makeConnection: { factory.make() },
        sync: { done in syncCalls += 1; done() },
        onLost: { lostCalls += 1 }
    )
    live.connect()
    let connection = factory.last!
    connection.open()
    connection.lose()
    check(scheduler.waiting == 1 && lostCalls == 1, "loss schedules a retry")
    live.close()
    check(scheduler.waiting == 0 && scheduler.fireNext() == nil, "close cancels the retry")
    check(factory.connections.count == 1 && syncCalls == 0, "close opens nothing new")
}

// 6. Live token refresh asks for 120 seconds left; one refresh makes one request.
do {
    check(LiveTokenPolicy.normalMarginMs == 60_000 && LiveTokenPolicy.liveMarginMs == 120_000,
          "other requests keep 60 seconds and the live connection needs 120 seconds")
    let issued: Int64 = 1_000_000_000
    var expiresAt = issued + 300_000
    var access = "token-1"
    var refreshRequests = 0
    var delivered: [String] = []

    func accountToken(minValidityMs: Int64, now: Int64) -> String {
        if LiveTokenPolicy.fresh(expiresAt, nowMs: now, marginMs: minValidityMs) { return access }
        refreshRequests += 1
        access = "token-\(refreshRequests + 1)"
        expiresAt = now + 3_600_000
        return access
    }

    let wakeAt = issued + LiveTokenPolicy.waitMs(expiresAt: expiresAt, nowMs: issued)
    check(wakeAt == issued + 210_000, "the live refresh wakes 90 seconds before the token ends",
          "woke at \(wakeAt - issued) ms")

    let normal = accountToken(minValidityMs: LiveTokenPolicy.normalMarginMs, now: wakeAt)
    check(normal == "token-1" && refreshRequests == 0,
          "other requests keep the token with 90 seconds left (60 second margin)")

    let live = accountToken(minValidityMs: LiveTokenPolicy.liveMarginMs, now: wakeAt)
    delivered.append(live)
    check(live == "token-2" && refreshRequests == 1,
          "the live connection refreshes at the wake (120 second margin)",
          "requests \(refreshRequests)")
    let nextWait = LiveTokenPolicy.waitMs(expiresAt: expiresAt, nowMs: wakeAt)
    check(nextWait == 3_600_000 - 90_000, "the next wake waits for the new token", "got \(nextWait)")

    for second in 1...30 {
        let next = accountToken(minValidityMs: LiveTokenPolicy.liveMarginMs,
                                now: wakeAt + Int64(second) * 1_000)
        if next != delivered.last { delivered.append(next) }
    }
    check(refreshRequests == 1 && delivered == ["token-2"],
          "one refresh makes one request", "requests \(refreshRequests), delivered \(delivered)")
}

// 7. A join with no answer after 10 seconds counts as a lost connection.
do {
    let scheduler = FakeScheduler()
    let factory = FakeFactory()
    var syncCalls = 0
    var joinCalls = 0
    var lostCalls = 0
    let live = LiveUpdates(
        house: "h1", uid: "me", token: "t", scheduler: scheduler,
        makeConnection: { factory.make() },
        sync: { done in syncCalls += 1; done() },
        onJoined: { joinCalls += 1 },
        onLost: { lostCalls += 1 }
    )
    live.connect()
    let first = factory.last!
    first.open()
    check(first.sent.count == 1 && (first.sentObject(0)["event"] as? String) == "phx_join",
          "connection asks to join")
    check(scheduler.waiting == 1, "the join timer waits for an answer")
    let wait = scheduler.fireNext()
    check(wait == 10, "no join answer after 10 seconds counts as lost",
          "got \(String(describing: wait))")
    check(lostCalls == 1 && !live.isJoined, "join timeout reports a lost connection")
    check(first.cancelled, "join timeout closes the silent connection")
    check(syncCalls == 0 && joinCalls == 0, "a join with no answer does not sync")
    joinReply(first)
    check(syncCalls == 0 && joinCalls == 0, "a late join answer does nothing")
    let retry = scheduler.fireNext()
    check(retry == 1, "a lost join retries after 1 second", "got \(String(describing: retry))")
    let second = factory.last!
    second.open()
    joinReply(second)
    check(live.isJoined && joinCalls == 1 && syncCalls == 1, "the next connection joins and syncs once")
    check(scheduler.waiting == 0, "a join answer cancels the 10 second timer")
    live.close()
    check(scheduler.waiting == 0 && factory.connections.count == 2, "close leaves no timer running")
}

if failures > 0 {
    print("live tests failed: \(failures)")
    exit(1)
}
print("live tests passed")
