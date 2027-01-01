import Foundation
import Dispatch

/// How long a sign-in token must still be valid to use it without a refresh.
/// The live connection keeps a longer margin than other requests.
enum LiveTokenPolicy {
    static let normalMarginMs: Int64 = 60_000
    static let liveMarginMs: Int64 = 120_000
    static let wakeBeforeMs: Int64 = 90_000
    static let minWaitMs: Int64 = 1_000

    static func fresh(_ expiresAt: Int64, nowMs: Int64, marginMs: Int64) -> Bool {
        expiresAt > nowMs + marginMs
    }

    static func waitMs(expiresAt: Int64, nowMs: Int64) -> Int64 {
        max(minWaitMs, expiresAt - nowMs - wakeBeforeMs)
    }
}

/// A live connection. The app uses URLSessionWebSocketTask; tests use a fake.
protocol LiveConnection: AnyObject {
    var onOpen: (() -> Void)? { get set }
    var onMessage: ((String) -> Void)? { get set }
    var onLost: (() -> Void)? { get set }
    func connect()
    func send(_ text: String)
    func cancel()
}

protocol LiveCancelToken: AnyObject {
    func cancel()
}

protocol LiveScheduling: AnyObject {
    func after(_ seconds: TimeInterval, _ action: @escaping () -> Void) -> LiveCancelToken
}

/// Schedules a retry on the main queue.
final class DispatchLiveScheduler: LiveScheduling {
    private final class Token: LiveCancelToken {
        let item: DispatchWorkItem
        init(_ item: DispatchWorkItem) { self.item = item }
        func cancel() { item.cancel() }
    }

    func after(_ seconds: TimeInterval, _ action: @escaping () -> Void) -> LiveCancelToken {
        let item = DispatchWorkItem(block: action)
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: item)
        return Token(item)
    }
}

/// Counts phones, not just people, as Android's Presence does.
final class Presence {
    private var connections: [String: Set<String>] = [:]
    var users: Set<String> { Set(connections.keys) }

    func clear() {
        connections.removeAll()
    }

    func receive(event: String, payload: [String: Any]) {
        if event == "presence_state" {
            connections.removeAll()
            join(payload)
        } else {
            if let joins = payload["joins"] { join(joins) }
            if let leaves = payload["leaves"] { leave(leaves) }
        }
    }

    private func join(_ raw: Any) {
        eachRef(raw) { user, ref in
            connections[user, default: []].insert(ref)
        }
    }

    private func leave(_ raw: Any) {
        eachRef(raw) { user, ref in
            guard var refs = connections[user] else { return }
            refs.remove(ref)
            if refs.isEmpty { connections.removeValue(forKey: user) } else { connections[user] = refs }
        }
    }

    private func eachRef(_ raw: Any, _ body: (String, String) -> Void) {
        guard let map = raw as? [String: Any] else { return }
        for (user, value) in map {
            guard let info = value as? [String: Any],
                  let metas = info["metas"] as? [[String: Any]] else { continue }
            for meta in metas {
                body(user, meta["phx_ref"] as? String ?? "")
            }
        }
    }
}

/// One live connection for the open shared list. An event only asks for a sync.
final class LiveUpdates {
    /// A join that gets no answer in this time counts as a lost connection.
    static let joinAnswerTimeout: TimeInterval = 10

    private let house: String
    private let uid: String
    private let makeConnection: () -> LiveConnection
    private let scheduler: LiveScheduling
    private let sync: (_ done: @escaping () -> Void) -> Void
    private let onJoined: () -> Void
    private let onPresence: (Set<String>) -> Void
    private let onLost: () -> Void

    private var token: String
    private var connection: LiveConnection?
    private var generation = 0
    private var joined = false
    private var closed = false
    private var backoff: TimeInterval = 1
    private var retryToken: LiveCancelToken?
    private var joinTimeout: LiveCancelToken?
    private var syncing = false
    private var syncAgain = false
    private let presence = Presence()

    var isJoined: Bool { joined && !closed }
    var isClosed: Bool { closed }

    init(house: String, uid: String, token: String,
         scheduler: LiveScheduling = DispatchLiveScheduler(),
         makeConnection: @escaping () -> LiveConnection,
         sync: @escaping (_ done: @escaping () -> Void) -> Void,
         onJoined: @escaping () -> Void = {},
         onPresence: @escaping (Set<String>) -> Void = { _ in },
         onLost: @escaping () -> Void = {}) {
        self.house = house
        self.uid = uid
        self.token = token
        self.scheduler = scheduler
        self.makeConnection = makeConnection
        self.sync = sync
        self.onJoined = onJoined
        self.onPresence = onPresence
        self.onLost = onLost
    }

    var topic: String { "realtime:house-\(house)" }

    func connect() {
        guard !closed else { return }
        if connection != nil { return }
        retryToken?.cancel()
        retryToken = nil
        joinTimeout?.cancel()
        joinTimeout = nil
        generation += 1
        let epoch = generation
        let next = makeConnection()
        connection = next
        next.onOpen = { [weak self] in self?.opened(epoch) }
        next.onMessage = { [weak self] text in self?.received(epoch, text) }
        next.onLost = { [weak self] in self?.lost(epoch) }
        next.connect()
    }

    /// Cancels the wait and connects at once.
    func retryNow() {
        guard !closed else { return }
        retryToken?.cancel()
        retryToken = nil
        backoff = 1
        dropConnection()
        connect()
    }

    func updateToken(_ next: String) {
        guard !closed, next != token else { return }
        token = next
        if joined {
            let message: [String: Any] = [
                "topic": topic,
                "event": "access_token",
                "payload": ["access_token": next],
                "ref": "access_token"
            ]
            send(message)
        }
    }

    func close() {
        guard !closed else { return }
        closed = true
        generation += 1
        retryToken?.cancel()
        retryToken = nil
        joinTimeout?.cancel()
        joinTimeout = nil
        joined = false
        connection?.onOpen = nil
        connection?.onMessage = nil
        connection?.onLost = nil
        connection?.cancel()
        connection = nil
        presence.clear()
        onPresence([])
    }

    private func dropConnection() {
        joinTimeout?.cancel()
        joinTimeout = nil
        generation += 1
        joined = false
        connection?.onOpen = nil
        connection?.onMessage = nil
        connection?.onLost = nil
        connection?.cancel()
        connection = nil
        if !presence.users.isEmpty {
            presence.clear()
            onPresence([])
        }
    }

    private func opened(_ epoch: Int) {
        guard !closed, epoch == generation, let connection else { return }
        let filters: [[String: Any]] = [
            ["event": "*", "schema": "public", "table": "households", "filter": "id=eq.\(house)"],
            ["event": "*", "schema": "public", "table": "house_members"]
        ]
        let config: [String: Any] = [
            "postgres_changes": filters,
            "presence": ["enabled": true, "key": uid]
        ]
        let join: [String: Any] = [
            "topic": topic,
            "event": "phx_join",
            "payload": ["config": config, "access_token": token] as [String: Any],
            "ref": "1"
        ]
        joinTimeout?.cancel()
        joinTimeout = scheduler.after(LiveUpdates.joinAnswerTimeout) { [weak self] in
            guard let self, !self.closed, epoch == self.generation, !self.joined else { return }
            self.joinTimeout = nil
            self.lost(epoch)
        }
        connection.send(encode(join))
    }

    private func received(_ epoch: Int, _ text: String) {
        guard !closed, epoch == generation else { return }
        guard let data = text.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data),
              let body = object as? [String: Any] else { return }
        let payload = body["payload"] as? [String: Any]
        let ref = body["ref"] as? String
        if ref == "presence" || (payload?["extension"] as? String) == "presence" { return }
        let event = body["event"] as? String ?? ""
        switch event {
        case "presence_state", "presence_diff":
            if let payload {
                presence.receive(event: event, payload: payload)
                onPresence(presence.users)
            }
        case "postgres_changes":
            if joined { requestSync() }
        case "broadcast":
            // "seen" and "typing" do not change the list. Unknown broadcasts do nothing.
            break
        case "phx_reply", "system":
            if (payload?["status"] as? String) == "error" {
                lost(epoch)
            } else if ref == "1" && !joined {
                joined = true
                joinTimeout?.cancel()
                joinTimeout = nil
                backoff = 1
                let track: [String: Any] = [
                    "topic": topic,
                    "event": "presence",
                    "payload": ["type": "presence", "event": "track", "payload": [String: Any]()] as [String: Any],
                    "ref": "presence"
                ]
                send(track)
                onJoined()
                requestSync()
            } else if event == "system" {
                requestSync()
            }
        case "phx_error", "phx_close":
            lost(epoch)
        default:
            break
        }
    }

    private func lost(_ epoch: Int) {
        guard !closed, epoch == generation else { return }
        joinTimeout?.cancel()
        joinTimeout = nil
        generation += 1
        joined = false
        connection?.onOpen = nil
        connection?.onMessage = nil
        connection?.onLost = nil
        connection?.cancel()
        connection = nil
        presence.clear()
        onPresence([])
        onLost()
        scheduleRetry()
    }

    private func scheduleRetry() {
        guard !closed else { return }
        retryToken?.cancel()
        let delay = backoff
        backoff = min(30, backoff * 2)
        retryToken = scheduler.after(delay) { [weak self] in
            guard let self, !self.closed, self.connection == nil else { return }
            self.retryToken = nil
            self.connect()
        }
    }

    private func send(_ object: [String: Any]) {
        connection?.send(encode(object))
    }

    private func encode(_ object: [String: Any]) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: object),
              let text = String(data: data, encoding: .utf8) else { return "{}" }
        return text
    }

    private func requestSync() {
        guard !closed else { return }
        if syncing {
            syncAgain = true
            return
        }
        syncing = true
        sync { [weak self] in
            self?.syncFinished()
        }
    }

    private func syncFinished() {
        syncing = false
        guard !closed, syncAgain else { return }
        syncAgain = false
        requestSync()
    }
}
