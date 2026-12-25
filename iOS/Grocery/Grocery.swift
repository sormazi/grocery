import SwiftUI
import CoreLocation
import UserNotifications
import AVFoundation
import Speech
import MapKit

@MainActor
final class Grocery: NSObject, ObservableObject, CLLocationManagerDelegate {
    // Active list and local state
    @Published var items: [Item] = []
    @Published var inventory: [InventoryItem] = []
    @Published var suggestions: [Nudge] = []
    @Published var review: [String] = []
    @Published var status = ""
    @Published var canUndoAdd = false
    @Published var undoTrip = false
    @Published var historyNotice = false
    @Published var activeListId: String?

    var activeCache = CacheFile()
    var addedIds = Set<String>()
    var undoBatchId: String?
    var sessionStarted: Int64 = 0
    var impressions = Set<String>()

    // Account and lists
    let account = AccountClient()
    @Published var uid: String?
    @Published var lists: [ListSummary] = [ListSummary(id: nil, name: "personal", temporary: false, ownerId: nil)]
    @Published var ownerId: String?
    @Published var members: [Member] = []
    @Published var invite = ""
    @Published var emailSent = false
    @Published var busy = false
    @Published var message = ""
    @Published var offline = false
    @Published var shareInvite: ShareItem?
    @Published var outgoingInvite = ""
    var retryCommand = ""
    var retryArg: String?
    var retryHasArg = false
    var retryEmail = ""
    var retryOptions: [String: Any] = [:]
    var syncing = false
    var syncAgain = false
    var syncTask: Task<Void, Never>?
    var pollTask: Task<Void, Never>?
    var retryDelay: UInt64 = 2_000_000_000
    var generation = 0
    var active = false
    var refreshingCounts = false
    var lastCountRefresh = Date.distantPast

    // Device stores and location
    @Published var stores: [Store] = []
    @Published var oneTimeStore: Store?
    var visits = Set<String>()
    @Published var matches: [StoreMatch] = []
    @Published var searching = false
    @Published var discoveryResults: [NearbyStore] = []
    @Published var discovering = false
    @Published var discoveryMessage = ""
    @Published var discoveryItemCount = 0
    @Published var preciseEnabled = false
    @Published var backgroundEnabled = false
    @Published var alertsEnabled = false
    @Published var openListSignal = 0
    let location = CLLocationManager()
    let geocoder = CLGeocoder()
    let notifications = UNUserNotificationCenter.current()
    var pendingStore: String?
    var locatingStore = false
    var locatingDiscovery = false
    var pendingNearby = false
    var pendingLocationAfterNotifications = false
    var nearbySearch: MKLocalSearch?

    // Voice
    @Published var listening = false
    @Published var transcribing = false
    let relaySigner = RelaySigner()
    var recorder: AVAudioRecorder?
    var recordingURL: URL?
    var speechTimeout: Task<Void, Never>?
    var nativeSpeechFile: URL?
    var nativeSpeechTask: SFSpeechRecognitionTask?

    static let pendingInviteKey = "grocery.pendingInvite"
    static let historyNoticeKey = "grocery.historyNoticeSeen"
    static let walkthroughSeenKey = "walkthroughSeen"

    var activeList: ListSummary {
        if let found = lists.first(where: { $0.id == activeListId }) { return found }
        if let id = activeListId { return ListSummary(id: id, name: "shared list", temporary: false, ownerId: ownerId) }
        return ListSummary(id: nil, name: "personal", temporary: false, ownerId: nil)
    }

    var isOwner: Bool { uid != nil && uid == ownerId }
    var isSharedActive: Bool { activeListId != nil && uid != nil }

    override init() {
        super.init()
        sessionStarted = nowMs()
        let defaults = UserDefaults.standard
        let legacyData = defaults.data(forKey: "grocery")
        let legacy = legacyData.flatMap { try? JSONDecoder().decode(LegacyGroceryData.self, from: $0) }
        if let device = LocalStore.loadDevice() {
            stores = device.stores
            visits = device.visits
            oneTimeStore = device.oneTimeStore
        } else if let legacy {
            stores = legacy.stores
            visits = legacy.visits
            _ = LocalStore.saveDevice(DeviceData(stores: stores, visits: visits, oneTimeStore: nil))
        } else {
            _ = LocalStore.saveDevice(DeviceData())
        }
        if let existing = LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) {
            activeCache = existing
        } else {
            var cache = CacheFile()
            if let legacy, !legacy.items.isEmpty {
                let rows = legacy.items.map {
                    OpRow(id: $0.id, name: normalized($0.name), done: $0.done, action: "add", source: "migrated")
                }
                cache.journal.append(JournalEntry(seq: 1, actor: nil,
                                                  payload: GroceryOp(kind: "list", rows: rows)))
            }
            if LocalStore.save(cache, to: LocalStore.personalURL()) {
                activeCache = cache
            } else {
                activeCache = cache
                status = "storage error · check list"
            }
        }
        if legacy != nil, legacyData != nil, LocalStore.loadDevice() != nil,
           LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) != nil {
            defaults.removeObject(forKey: "grocery")
        }
        account.loadSession()
        uid = account.uid
        invite = defaults.string(forKey: Grocery.pendingInviteKey) ?? ""
        historyNotice = !defaults.bool(forKey: Grocery.historyNoticeKey)
        location.delegate = self
        if let uid, let directory = LocalStore.load(DirectoryState.self, from: LocalStore.directoryURL(uid)) {
            var personal = ListSummary(id: nil, name: "personal", temporary: false, ownerId: nil)
            personal.unchecked = ListReplay.replay(activeCache).items.filter { !$0.done }.count
            lists = [personal] + directory.lists
            activeListId = directory.house
            ownerId = directory.ownerId
            members = directory.members
        } else {
            lists[0].unchecked = ListReplay.replay(activeCache).items.filter { !$0.done }.count
        }
        if uid == nil { activeListId = nil }
        loadCacheForActive()
        if activeListId != nil { refreshPersonalSummaryCount() }
        refreshReminderPermissions()
    }

    func activeCacheURL() -> URL {
        if let id = activeListId, let uid { return LocalStore.listURL(uid: uid, listId: id) }
        return LocalStore.personalURL()
    }

    func loadCacheForActive() {
        if let id = activeListId, let uid {
            activeCache = LocalStore.load(CacheFile.self, from: LocalStore.listURL(uid: uid, listId: id)) ?? CacheFile()
        } else if let stored = LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) {
            activeCache = stored
        }
        addedIds = []
        undoBatchId = nil
        review = []
        rebuildActive()
    }

    func refreshPersonalSummaryCount() {
        guard activeListId != nil else { return }
        let cache = LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) ?? activeCache
        let count = ListReplay.replay(cache).items.filter { !$0.done }.count
        if let index = lists.firstIndex(where: { $0.id == nil }) { lists[index].unchecked = count }
    }

    func rebuildActive() {
        let result = ListReplay.replay(activeCache)
        items = result.items
        inventory = ListReplay.inventory(result, clearedAt: activeCache.historyClearedAt)
        let open = Set(items.map { normalized($0.name) })
        suggestions = activeList.temporary ? [] :
            Nudges.suggestions(result: result, cache: activeCache, open: open, now: nowMs(), started: sessionStarted)
        canUndoAdd = items.contains { addedIds.contains($0.id) }
        undoTrip = undoBatchId != nil
        if let index = lists.firstIndex(where: { $0.id == activeListId }) {
            lists[index].unchecked = items.filter { !$0.done }.count
        }
    }

    func saveDevice() {
        _ = LocalStore.saveDevice(DeviceData(stores: stores, visits: visits, oneTimeStore: oneTimeStore))
    }

    @discardableResult
    func commit(_ op: GroceryOp) -> Bool {
        var cache = activeCache
        let shared = isSharedActive
        let seq: Int64? = shared ? nil : (cache.journal.compactMap { $0.seq }.max() ?? 0) + 1
        cache.journal.append(JournalEntry(seq: seq, actor: nil, payload: op))
        if op.kind == "list" {
            for row in op.rows ?? [] {
                if let action = row.action, ["undo", "accept"].contains(action) {
                    cache.feedback.append(FeedbackEvent(name: normalized(row.name), action: action, time: op.time))
                }
            }
        }
        guard LocalStore.save(cache, to: activeCacheURL()) else {
            status = "storage error · check list"
            return false
        }
        activeCache = cache
        rebuildActive()
        if shared { triggerSync() }
        return true
    }

    func add(_ text: String, spoken: Bool = false) {
        let source: String
        if spoken { source = "system_voice" }
        else if formattedItems(text) != nil { source = "formatted" }
        else { source = "typed" }
        addNames(splitItems(text, spoken: spoken), source: source)
    }

    func addNames(_ names: [String], source: String) {
        let added = names.map { Item(name: normalized($0)) }.filter { !$0.name.isEmpty }
        guard !added.isEmpty else { return }
        var rows = added.map { OpRow(id: $0.id, name: $0.name, done: false, action: "add", source: source) }
        if source == "suggestion" {
            rows += added.map { OpRow(id: $0.id, name: $0.name, done: false, action: "accept", source: source) }
        }
        let previousAdded = addedIds
        addedIds = Set(added.map(\.id))
        undoBatchId = nil
        if !commit(GroceryOp(kind: "list", rows: rows)) {
            addedIds = previousAdded
            return
        }
        status = ""
    }

    func undo() {
        if let trip = undoBatchId {
            undoBatchId = nil
            commit(GroceryOp(kind: "undo", trip: trip))
            return
        }
        let removed = items.filter { addedIds.contains($0.id) }
        guard !removed.isEmpty else { return }
        addedIds = []
        undoBatchId = nil
        let rows = removed.map {
            OpRow(id: $0.id, name: $0.name, done: $0.done, action: "undo", source: "manual")
        }
        commit(GroceryOp(kind: "list", rows: rows))
    }

    func toggle(_ item: Item) {
        guard let current = items.first(where: { $0.id == item.id }) else { return }
        let changed = !current.done
        undoBatchId = nil
        let row = OpRow(id: current.id, name: current.name, done: changed,
                        action: changed ? "check" : "uncheck", source: "manual")
        commit(GroceryOp(kind: "list", rows: [row]))
    }

    func delete(_ item: Item) {
        guard items.contains(where: { $0.id == item.id }) else { return }
        undoBatchId = nil
        let row = OpRow(id: item.id, name: item.name, done: item.done, action: "delete", source: "manual")
        commit(GroceryOp(kind: "list", rows: [row]))
    }

    func edit(_ item: Item, name: String) {
        let clean = normalized(name)
        guard !clean.isEmpty, let current = items.first(where: { $0.id == item.id }),
              clean != normalized(current.name) else { return }
        undoBatchId = nil
        let row = OpRow(id: current.id, name: clean, done: current.done, action: "edit", source: "manual")
        commit(GroceryOp(kind: "list", rows: [row]))
    }

    func confirmPurchases() {
        let done = items.filter { $0.done }
        guard !done.isEmpty else { return }
        let tripId = newId()
        undoBatchId = tripId
        let rows = done.map { OpRow(id: $0.id, name: $0.name, done: true) }
        commit(GroceryOp(kind: "buy", id: tripId, rows: rows))
    }

    func correctStock(old: Stock, new: Stock?) {
        guard inventory.contains(where: { $0.id == old.id }) else { return }
        if let new {
            let clean = normalized(new.name)
            guard !clean.isEmpty, rooms.contains(new.room), levels.contains(new.level) else { return }
            let patch = OpPatch(name: old.name == clean ? nil : clean,
                                room: old.room == new.room ? nil : new.room,
                                level: old.level == new.level ? nil : new.level)
            undoBatchId = nil
            commit(GroceryOp(kind: "stock", stockId: old.id, patch: patch))
        } else {
            undoBatchId = nil
            commit(GroceryOp(kind: "stock", stockId: old.id))
        }
    }

    func restock(_ name: String) {
        guard !items.contains(where: { normalized($0.name) == name }) else { return }
        addNames([name], source: "home")
    }

    func feedback(_ rows: [Nudge], action: String) {
        var names: [String] = []
        for row in rows where suggestions.contains(where: { $0.name == row.name }) {
            if action == "shown" {
                if impressions.insert(row.name).inserted { names.append(row.name) }
            } else {
                names.append(row.name)
            }
        }
        names = names.filter { name in !items.contains { normalized($0.name) == name } }
        guard !names.isEmpty else { return }
        if action != "shown" {
            suggestions.removeAll { names.contains($0.name) }
        }
        if action == "accept" {
            addNames(names, source: "suggestion")
            return
        }
        let time = nowMs()
        var cache = activeCache
        for name in names {
            cache.feedback.append(FeedbackEvent(name: name, action: action, time: time))
        }
        guard LocalStore.save(cache, to: activeCacheURL()) else {
            status = "feedback unavailable"
            return
        }
        activeCache = cache
        if action == "dismiss" { rebuildActive() }
    }

    func reviewItem(_ name: String, accept: Bool) {
        guard let index = review.firstIndex(of: name) else { return }
        review.remove(at: index)
        if accept, !items.contains(where: { !$0.done && normalized($0.name) == name }) {
            addNames([name], source: "voice_review")
        }
    }

    func eraseHistory() {
        guard activeListId == nil else { return }
        var cache = activeCache
        cache.feedback = []
        cache.historyClearedAt = nowMs()
        guard LocalStore.save(cache, to: activeCacheURL()) else {
            status = "storage error · check list"
            return
        }
        activeCache = cache
        undoBatchId = nil
        impressions = []
        rebuildActive()
    }

    func acknowledgeHistory() {
        UserDefaults.standard.set(true, forKey: Grocery.historyNoticeKey)
        historyNotice = false
    }

    func personalImportPreview() -> PersonalImportPreview? {
        guard let uid, let activeId = activeListId else { return nil }
        let personalCache = LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) ?? CacheFile()
        let personal = ListReplay.replay(personalCache)
        let current = ListReplay.replay(activeCache)
        let rows = personal.items.map { OpRow(id: $0.id, name: $0.name, done: $0.done) }
        let stocks = personal.stock.values.map { OpStock(id: $0.id, name: $0.name, room: $0.room, level: $0.level) }
            .sorted { $0.name < $1.name }
        let sales = personal.sales.values.filter { personal.stock[$0.stock] != nil }.map {
            OpSale(stock: $0.stock, row: $0.row, time: $0.time, trip: $0.trip)
        }
        let importOp = GroceryOp(kind: "import", rows: rows, stockRows: stocks, sales: sales)
        var combined = activeCache
        combined.journal.append(JournalEntry(seq: nil, actor: nil, payload: importOp))
        let probeResult = ListReplay.replay(combined)
        let addedItems = max(0, probeResult.items.count - current.items.count)
        let addedStock = max(0, probeResult.stock.count - current.stock.count)
        let addedSales = max(0, probeResult.sales.count - current.sales.count)
        let total = rows.count + stocks.count + sales.count
        guard activeId == activeListId else { return nil }
        let overlaps = max(0, total - addedItems - addedStock - addedSales)
        return PersonalImportPreview(listItems: addedItems, homeItems: addedStock,
                                     purchases: addedSales, overlaps: overlaps, payload: importOp)
    }

    func importPersonal(_ preview: PersonalImportPreview) {
        guard isSharedActive, preview.payload.kind == "import" else { return }
        if commit(preview.payload) { message = "personal items copied" }
    }
}

