import SwiftUI

@MainActor
final class Grocery: NSObject, ObservableObject {
    // Active list and local state
    @Published var items: [Item] = []
    /// The open list's conversation, oldest first. Read from the journal, never from the open list.
    @Published var messages: [ChatMessage] = []
    /// Deleted just now, and can still come back.
    @Published var deletedMessage: ChatMessage?
    var heldDeleteOpId: String?
    /// Who is getting each item, by item id.
    @Published var claims: [String: Claim] = [:]
    /// Who added each item, by item id.
    @Published var authors: [String: String] = [:]
    @Published var inventory: [InventoryItem] = []
    @Published var suggestions: [Nudge] = []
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
    var personalName: String { UserDefaults.standard.string(forKey: Grocery.personalNameKey) ?? "personal" }
    @Published var ownerId: String?
    @Published var members: [Member] = []
    @Published var invite = ""
    @Published var inviteCard: InviteCard?
    @Published var inviteState: InviteState = .loading
    @Published var emailSent = false
    @Published var busy = false
    @Published var message = ""
    @Published var offline = false
    /// Members with this list open now. Filled by the live connection.
    @Published var present = Set<String>()
    var live: LiveUpdates?
    var liveListId: String?
    var liveGeneration = 0
    var liveTokenTask: Task<Void, Never>?
    var networkWatch: NetworkWatch?
    var networkUp = true
    @Published var shareInvite: ShareItem?
    @Published var outgoingInvite = ""
    /// True while the owner's group invite link is on.
    @Published var inviteLinkOn = false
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

    static let pendingInviteKey = "grocery.pendingInvite"
    static let historyNoticeKey = "grocery.historyNoticeSeen"
    static let walkthroughSeenKey = "walkthroughSeen"
    static let otpSentMessage = "check your email for a sign-in code."
    static let signInToJoin = "sign in to join"
    static let personalNameKey = "grocery.personalName"

    /// True when the app was launched for pictures on the simulator.
    static var pictureMode: Bool {
        #if DEBUG
        return !(ProcessInfo.processInfo.environment["GROCERY_PICTURE"] ?? "").isEmpty
        #else
        return false
        #endif
    }

    /// True when the app was launched by UI tests on the simulator.
    static var uiTestMode: Bool {
        #if DEBUG
        return ProcessInfo.processInfo.environment["GROCERY_UI_TEST"] == "1"
        #else
        return false
        #endif
    }

    /// UI tests start from empty storage when they ask for it.
    static func resetForTests() {
        #if DEBUG
        guard ProcessInfo.processInfo.environment["GROCERY_TEST_RESET"] == "1" else { return }
        if let bundle = Bundle.main.bundleIdentifier {
            UserDefaults.standard.removePersistentDomain(forName: bundle)
        }
        UserDefaults.standard.synchronize()
        LocalStore.clearAll()
        Keychain.delete()
        #endif
    }

    var activeList: ListSummary {
        if let found = lists.first(where: { $0.id == activeListId }) { return found }
        if let id = activeListId { return ListSummary(id: id, name: "shared list", temporary: false, ownerId: ownerId) }
        return ListSummary(id: nil, name: personalName, temporary: false, ownerId: nil)
    }

    var isOwner: Bool { uid != nil && uid == ownerId }
    var isSharedActive: Bool { activeListId != nil && uid != nil }

    override init() {
        Grocery.resetForTests()
        super.init()
        sessionStarted = nowMs()
        let defaults = UserDefaults.standard
        if Grocery.pictureMode || Grocery.uiTestMode {
            defaults.set(true, forKey: Grocery.historyNoticeKey)
            defaults.set(true, forKey: Grocery.walkthroughSeenKey)
        }
        let legacyData = defaults.data(forKey: "grocery")
        let legacy = legacyData.flatMap { try? JSONDecoder().decode(LegacyGroceryData.self, from: $0) }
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
        if legacy != nil, legacyData != nil,
           LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) != nil {
            defaults.removeObject(forKey: "grocery")
        }
        account.loadSession()
        uid = account.uid
        // The app may have died while a delete could still be undone. It said the message was deleted, so it is.
        if let uid {
            let urls = LocalStore.cachedListIds(uid).map { LocalStore.listURL(uid: uid, listId: $0) }
            MessageFiles.releaseHeld(at: urls)
        }
        invite = defaults.string(forKey: Grocery.pendingInviteKey) ?? ""
        historyNotice = !defaults.bool(forKey: Grocery.historyNoticeKey)
        if let uid, let directory = LocalStore.load(DirectoryState.self, from: LocalStore.directoryURL(uid)) {
            var personal = ListSummary(id: nil, name: personalName, temporary: false, ownerId: nil)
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
        heldDeleteOpId = nil
        deletedMessage = nil
        rebuildActive()
    }

    func refreshPersonalSummaryCount() {
        guard activeListId != nil else { return }
        let cache = LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) ?? activeCache
        let count = ListReplay.replay(cache).items.filter { !$0.done }.count
        if let index = lists.firstIndex(where: { $0.id == nil }) { lists[index].unchecked = count }
    }

    func rebuildActive() {
        let memberIds: Set<String>? = members.isEmpty ? nil : Set(members.map { $0.id })
        let result = ListReplay.replay(activeCache, members: activeListId == nil ? nil : memberIds,
                                       pendingActor: activeListId == nil ? nil : uid)
        items = result.items
        messages = activeListId == nil ? [] : conversation(activeCache, me: uid)
        claims = activeListId == nil ? [:] : result.claims
        authors = activeListId == nil ? [:] : ListReplay.authors(activeCache)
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

    @discardableResult
    func commit(_ op: GroceryOp, held: Bool = false) -> Bool {
        var cache = activeCache
        let shared = isSharedActive
        let seq: Int64? = shared ? nil : (cache.journal.compactMap { $0.seq }.max() ?? 0) + 1
        // The undo line makes way for this, so what it held back goes out.
        let released = cache.releaseHeld()
        cache.journal.append(JournalEntry(seq: seq, actor: shared ? uid : nil, payload: op,
                                          held: (held && shared) ? true : nil))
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
        if released {
            heldDeleteOpId = nil
            deletedMessage = nil
        }
        rebuildActive()
        if shared { triggerSync() }
        return true
    }

    // MARK: - Messages

    /// Sends a message, with a reply when [replyTo] is given. Returns false when nothing was typed.
    @discardableResult
    func sendMessage(_ text: String, replyTo: ChatMessage? = nil, also: [OpRow] = []) -> Bool {
        guard isSharedActive, uid != nil, let op = saying(text: text, re: replyTo?.id, also: also) else { return false }
        return commit(op)
    }

    /// False when nothing changed or this phone cannot edit the message.
    @discardableResult
    func editMessage(_ message: ChatMessage, text: String) -> Bool {
        guard isSharedActive, let latest = messages.first(where: { $0.id == message.id }),
              canEditMessage(latest, me: uid), let op = editing(latest, text: text) else { return false }
        return commit(op)
    }

    /// Saved at once and hidden here. The row goes out only after the undo line is gone.
    @discardableResult
    func deleteMessage(_ message: ChatMessage) -> Bool {
        guard isSharedActive, let latest = messages.first(where: { $0.id == message.id }),
              canDeleteMessage(latest, me: uid, ownerId: ownerId) else { return false }
        let op = deleting(latest)
        guard commit(op, held: true) else { return false }
        heldDeleteOpId = op.id
        deletedMessage = latest
        return true
    }

    /// Removes the held row and rebuilds the open list. False when it already went out.
    @discardableResult
    func undoDeleteMessage() -> Bool {
        guard let opId = heldDeleteOpId else { return false }
        var cache = activeCache
        guard cache.takeBackHeld(opId: opId) else {
            heldDeleteOpId = nil
            deletedMessage = nil
            message = "too late to undo."
            return false
        }
        guard LocalStore.save(cache, to: activeCacheURL()) else {
            status = "storage error · check list"
            return false
        }
        activeCache = cache
        heldDeleteOpId = nil
        deletedMessage = nil
        rebuildActive()
        return true
    }

    /// An empty [emoji] takes this person's reaction back.
    @discardableResult
    func reactMessage(_ message: ChatMessage, emoji: String) -> Bool {
        guard isSharedActive, let me = uid, let latest = messages.first(where: { $0.id == message.id }),
              (latest.reactions[me] ?? "") != emoji, let op = reacting(latest, emoji: emoji) else { return false }
        return commit(op)
    }

    /// Releases held deletes in the open list. True when one was released.
    @discardableResult
    func releaseHeldInActive() -> Bool {
        var cache = activeCache
        guard cache.releaseHeld() else { return false }
        guard LocalStore.save(cache, to: activeCacheURL()) else { return false }
        activeCache = cache
        heldDeleteOpId = nil
        deletedMessage = nil
        return true
    }

    /// Releases held deletes in the open list and in every cached list of this person.
    func releaseHeldChanges() {
        releaseHeldInActive()
        guard let uid else { return }
        for id in LocalStore.cachedListIds(uid) where id != activeListId {
            MessageFiles.releaseHeld(at: LocalStore.listURL(uid: uid, listId: id))
        }
    }

    func add(_ text: String) {
        let source = formattedItems(text) != nil ? "formatted" : "typed"
        addNames(splitItems(text, spoken: false), source: source)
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
        if commit(GroceryOp(kind: "buy", id: tripId, rows: rows)) {
            status = "bought \(done.count) \(done.count == 1 ? "item" : "items")."
        }
    }

    /// Puts your name on an item, or takes it off. Everyone on the list sees it.
    func claim(_ item: Item, on: Bool) {
        guard isSharedActive, uid != nil, items.contains(where: { $0.id == item.id }) else { return }
        undoBatchId = nil
        let row = OpRow(id: item.id, name: item.name, done: item.done,
                        action: on ? "claim" : "unclaim", source: "manual")
        if commit(GroceryOp(kind: "list", rows: [row])) {
            status = on ? "you're getting \(item.name)." : "\(item.name) is up for grabs."
        }
    }

    /// Who is getting an item, in the words of the list. Nil when nobody is.
    func getter(_ item: Item) -> (text: String, spoken: String)? {
        guard let claim = claims[item.id] else { return nil }
        if let member = claim.member {
            if member == uid { return ("you", "you're getting it") }
            let name = memberName(member)
            return (name, "\(name) is getting it")
        }
        if let guest = claim.guest {
            _ = guest
            if let name = claim.name, !name.isEmpty {
                return (name, "\(name), from the link")
            }
            return ("?", "someone with the link")
        }
        return nil
    }

    func memberName(_ id: String) -> String {
        if id == uid { return "you" }
        if let found = members.first(where: { $0.id == id }), !found.name.isEmpty { return found.name }
        return "someone"
    }

    /// Who added an item, when it was someone else. Nil for your own items and while names are loading.
    func adder(_ item: Item) -> (initial: String, name: String)? {
        guard let by = authors[item.id], by != uid else { return nil }
        if by == "00000000-0000-0000-0000-000000000000" { return ("?", "someone with the link") }
        if let found = members.first(where: { $0.id == by }), !found.name.isEmpty {
            return (String(found.name.prefix(1)).uppercased(), found.name)
        }
        if members.isEmpty { return nil }
        return ("?", "someone who left")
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
