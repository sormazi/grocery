import Foundation

struct ReplayResult {
    var items: [Item] = []
    var stock: [String: Stock] = [:]
    var sales: [String: Sale] = [:]
    var claims: [String: Claim] = [:]
    var copiedStock: Set<String> = []
    var copiedSales: Set<String> = []
    var skippedActions: [String: Int] = [:]
    var skippedKinds: [String: Int] = [:]
}

private struct Bought {
    let item: Item
    let before: Stock?
    let after: Stock?
    let beforeToken: UUID?
    let token: UUID
    let actor: String?
    let copied: Bool
}

struct ReplayEngine {
    var list: [Item] = []
    var stock: [String: Stock] = [:]
    var sales: [String: Sale] = [:]
    private var stockOrder: [String] = []
    private var tokens: [String: UUID] = [:]
    /// Rooms people chose, by item name, the latest last.
    private var learned: [(name: String, room: String)] = []
    /// Home items and purchases (trip:item) copied from a personal list.
    private var copied = Set<String>()
    private var copiedSales = Set<String>()
    private var bought: [String: [Bought]] = [:]
    private var seen = Set<String>()
    /// Messages. An older app can buy one, and it stays out of home and of what was bought.
    private var said = Set<String>()
    /// Where each item belongs: the newest change first, and within it the order it was written.
    private var places: [String: Int] = [:]
    private var aliases: [String: String] = [:]
    /// Claim and unclaim rows in journal order. A nil holder means the last row was an unclaim.
    private var claimRows: [(target: String, holder: Claim?)] = []
    private var fromOf: [String: [String]] = [:]
    private var wasOf: [String: String] = [:]
    private var skippedActions: [String: Int] = [:]
    private var skippedKinds: [String: Int] = [:]

    private func orderedStock() -> [Stock] {
        stockOrder.compactMap { stock[$0] }
    }

    private func stockItem(named name: String) -> Stock? {
        let product = productName(name)
        let key = productKey(name)
        let all = orderedStock()
        return all.first(where: { $0.name == product })
            ?? all.first(where: { $0.name == normalized(name) })
            ?? all.first(where: { productKey($0.name) == key })
    }

    private mutating func removeStock(_ id: String) {
        stock.removeValue(forKey: id)
        tokens.removeValue(forKey: id)
        stockOrder.removeAll { $0 == id }
    }

    private mutating func putStock(_ value: Stock, token: UUID) {
        if stock[value.id] == nil { stockOrder.append(value.id) }
        stock[value.id] = value
        tokens[value.id] = token
    }

    private mutating func readStock(_ row: OpStock) -> Stock {
        let name = normalized(row.name)
        if let match = orderedStock().first(where: { $0.name == name }) {
            aliases[row.id] = match.id
            return match
        }
        let room = !row.hasPlace && wasGuessed(name, room: row.room) ? roomFor(name, learned: learned) : row.room
        let created = Stock(id: row.id, name: name, room: room, level: row.level)
        putStock(created, token: UUID())
        return created
    }

    private mutating func learn(_ name: String, _ room: String) {
        learned.removeAll { $0.name == name }
        learned.append((name: name, room: room))
    }

    private mutating func skipAction(_ action: String) {
        skippedActions[action, default: 0] += 1
    }

    mutating func apply(_ op: GroceryOp, actor: String?) {
        let rows = op.rows ?? []
        switch op.kind {
        case "list", "import":
            var additions: [Item] = []
            for row in rows {
                let key = row.id
                let name = normalized(row.name)
                let index = list.firstIndex(where: { $0.id == key })
                let action = row.action ?? "add"
                if action == "add" && row.say == true && !seen.contains(key) { said.insert(key) }
                switch action {
                case "add":
                    if let from = row.from, !from.isEmpty { fromOf[key] = from }
                    if let was = row.was { wasOf[key] = was }
                    let fresh = seen.insert(key).inserted
                    if fresh && (op.kind != "import" ||
                        !(list + additions).contains(where: { normalized($0.name) == name })) {
                        additions.append(Item(id: key, name: name, done: row.done ?? false))
                    }
                case "delete", "undo":
                    if let index { list.remove(at: index) }
                case "edit":
                    if let index { list[index].name = name }
                case "check", "uncheck":
                    if let index { list[index].done = row.done ?? false }
                case "claim":
                    if let holder = claimHolder(op: op, actor: actor) {
                        claimRows.append((target: key, holder: holder))
                    }
                case "unclaim":
                    claimRows.append((target: key, holder: nil))
                default:
                    skipAction(action)
                }
            }
            list.insert(contentsOf: additions, at: 0)
            for item in additions.reversed() {
                places[item.id] = -places.count
            }
            let imported = op.kind == "import"
            for row in op.stockRows ?? [] {
                let before = stock.count
                let item = readStock(row)
                if stock.count > before && (imported || row.copied == true) { copied.insert(item.id) }
            }
            for row in op.sales ?? [] {
                let key = row.stock
                guard let item = stock[aliases[key] ?? key] else { continue }
                let sale = Sale(row: row.row, name: item.name, time: row.time, trip: row.trip, stock: item.id)
                let saleKey = "\(row.trip):\(item.id)"
                if sales[saleKey] == nil {
                    sales[saleKey] = sale
                    if imported || row.copied == true { copiedSales.insert(saleKey) }
                }
            }
        case "buy":
            var batch: [Bought] = []
            for row in rows {
                guard let index = list.firstIndex(where: { $0.id == row.id && $0.done }) else { continue }
                let item = list.remove(at: index)
                if said.contains(item.id) {
                    batch.append(Bought(item: item, before: nil, after: nil, beforeToken: nil, token: UUID(),
                                        actor: actor, copied: false))
                    continue
                }
                let name = productName(item.name)
                let prior = stockItem(named: item.name)
                let beforeToken = prior.flatMap { tokens[$0.id] }
                let updated = prior.map { Stock(id: $0.id, name: $0.name, room: $0.room, level: "have") }
                    ?? Stock(id: item.id, name: name, room: roomFor(name, learned: learned), level: "have")
                let token = UUID()
                putStock(updated, token: token)
                let first = copied.remove(updated.id) != nil
                let saleKey = "\(op.id):\(updated.id)"
                if sales[saleKey] == nil {
                    sales[saleKey] = Sale(row: item.id, name: updated.name, time: op.time, trip: op.id, stock: updated.id)
                }
                batch.append(Bought(item: item, before: prior, after: updated, beforeToken: beforeToken, token: token,
                                    actor: actor, copied: first))
            }
            bought[op.id] = batch
        case "undo":
            guard let trip = op.trip, let batch = bought[trip] else { return }
            if let actor, batch.contains(where: { $0.actor != actor }) { return }
            bought[trip] = nil
            for change in batch.reversed() {
                // Things added since the purchase stay above it.
                let place = places[change.item.id] ?? 1
                let below = list.firstIndex(where: { (places[$0.id] ?? 1) > place })
                list.insert(change.item, at: below ?? list.count)
                guard let after = change.after else { continue }
                let key = after.id
                sales.removeValue(forKey: "\(trip):\(key)")
                if tokens[key] == change.token {
                    if let before = change.before {
                        putStock(before, token: change.beforeToken ?? UUID())
                    } else {
                        removeStock(key)
                    }
                    if change.copied { copied.insert(key) }
                }
            }
        case "stock":
            guard let value = op.stockId else { return }
            let real = aliases[value] ?? value
            guard let prior = stock[real] else { return }
            guard let patch = op.patch else {
                removeStock(real)
                return
            }
            let requested = normalized(patch.name ?? prior.name)
            let name = orderedStock().contains(where: { $0.name == requested }) ? prior.name : requested
            let room = patch.room ?? prior.room
            let updated = Stock(id: prior.id, name: name, room: room, level: patch.level ?? prior.level)
            putStock(updated, token: UUID())
            if patch.hasLevel { copied.remove(real) }
            if patch.room != nil {
                learn(updated.name, room)
            }
        default:
            skippedKinds[op.kind, default: 0] += 1
        }
    }

    private func claimHolder(op: GroceryOp, actor: String?) -> Claim? {
        if let guest = op.guest, !guest.id.isEmpty {
            return Claim(member: nil, guest: guest.id, name: guest.name)
        }
        guard let actor, actor != "00000000-0000-0000-0000-000000000000", !actor.isEmpty else { return nil }
        return Claim(member: actor)
    }

    /// An item's id, the ids in its `from`, and the ids it had before, followed through every earlier delete.
    private func claimTargets(_ itemId: String) -> Set<String> {
        func withWas(_ id: String) -> [String] {
            var found: [String] = []
            var current: String? = id
            var seen = Set<String>()
            while let id = current, seen.insert(id).inserted {
                found.append(id)
                current = wasOf[id]
            }
            return found
        }
        var all = Set(withWas(itemId))
        if let from = fromOf[itemId] {
            for id in from { all.formUnion(withWas(id)) }
        }
        return all
    }

    private func holder(for itemId: String, members: Set<String>?) -> Claim? {
        let targets = claimTargets(itemId)
        var found: Claim? = nil
        for row in claimRows where targets.contains(row.target) {
            guard let next = row.holder else {
                found = nil
                continue
            }
            // A claim by someone who is no longer a member doesn't count.
            if let members, let member = next.member, !members.contains(member) { continue }
            found = next
        }
        return found
    }

    func result(members: Set<String>? = nil) -> ReplayResult {
        var claims: [String: Claim] = [:]
        for item in list {
            if let claim = holder(for: item.id, members: members) { claims[item.id] = claim }
        }
        return ReplayResult(items: list, stock: stock, sales: sales, claims: claims,
                            copiedStock: copied, copiedSales: copiedSales,
                            skippedActions: skippedActions, skippedKinds: skippedKinds)
    }
}

enum ListReplay {
    /// Replays the journal. Changes not sent yet carry no actor, so a pending claim counts as
    /// [pendingActor] (the signed-in member) and shows on the list before the server returns it.
    static func replay(_ cache: CacheFile, members: Set<String>? = nil, pendingActor: String? = nil) -> ReplayResult {
        let acked = cache.journal.filter { $0.seq != nil }
            .sorted { ($0.seq ?? 0) < ($1.seq ?? 0) }
        let pending = cache.journal.filter { $0.seq == nil }
        var engine = ReplayEngine()
        for entry in acked + pending {
            guard let op = entry.op else { continue }
            let actor = entry.seq == nil ? (pendingActor ?? entry.actor) : entry.actor
            engine.apply(op, actor: actor)
        }
        return engine.result(members: members)
    }

    /// Who added each item of a shared list, by item id. Changes this phone hasn't sent yet are left out.
    static func authors(_ cache: CacheFile) -> [String: String] {
        let acked = cache.journal.filter { $0.seq != nil && $0.actor != nil }
            .sorted { ($0.seq ?? 0) < ($1.seq ?? 0) }
        var found: [String: String] = [:]
        for entry in acked {
            guard let op = entry.op, op.kind == "list" || op.kind == "import", let actor = entry.actor else { continue }
            for row in op.rows ?? [] where (row.action ?? "add") == "add" {
                if found[row.id] == nil { found[row.id] = actor }
            }
        }
        return found
    }

    static func inventory(_ result: ReplayResult, clearedAt: Int64) -> [InventoryItem] {
        let activeSales = result.sales.values.filter { sale in
            result.stock[sale.stock] != nil && sale.time > clearedAt
        }
        return result.stock.values.map { item in
            let matching = activeSales.filter { $0.stock == item.id }
            return InventoryItem(id: item.id, name: item.name, room: item.room, level: item.level,
                                 count: matching.count, last: matching.map(\.time).max() ?? 0)
        }.sorted { $0.name < $1.name }
    }
}

// MARK: - Product names, from Android Amount.kt and Rooms.kt

private let amountNumber = #"(?:\d+\s+\d/\d|\d+/\d|\d+(?:[.,]\d+)?)"#
private let amountWord = #"(?:an?\s+)?dozen|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"#
private let amountMeasure = "kg|kgs|g|gr|grams?|mg|lbs?|pounds?|oz|ounces?|ml|cl|l|liters?|litres?|gal|gallons?|qts?|quarts?|pts?|pints?|cups?"
private let amountContainer = "packs?|packets?|packages?|pkgs?|bags?|box|boxes|cans?|tins?|jars?|bottles?|cartons?|tubs?|tubes?|bunch|bunches|loaf|loaves|heads?|cases?|rolls?|bars?|sticks?|pieces?|pcs?|slices?|trays?|dozen"

private let timesPattern = "^\\d{1,3}\\s*[x×]\\s*(?=\\p{L})"
private let measuredPattern = "^\(amountNumber)\\s*(?:\(amountMeasure))\\.?\\s+(?:of\\s+)?(?=\\S)"
private let countedPattern = "^(?:\\d{1,2}(?:[.,]\\d+)?|\\d+\\s+\\d/\\d|\\d/\\d|\(amountWord))\\s+(?:of\\s+)?(?=\\p{L})"
private let containedPattern = "^(?:\(amountContainer))\\s+(of\\s+)?(?!(?:open|cutt|hold|seal|stopp|warm|cool)ers?\\b|(?:clip|rack|cap|lid|tie|brush|spring|tray|stool)(?:e?s)?\\b)(?=\\S)"
private let afterPattern = "(?:\\s+[x×]\\s?\\d{1,3}|\\s*\\(\\s*[x×]?\\s*\\d{1,3}\\s*[x×]?\\s*\\))$"
private let kindPattern = "^(?:v|volts?|hours?|hrs?|ply|percent|grains?|inch|in|ft|foot|feet|way|minutes?|mins?|days?|years?|spices?|ingredients?|alarm|watts?|w|star|layer|bean|cheese|seed)\\b"
private let amountUnitPattern = "^(?:\(amountMeasure)|\(amountContainer))$"

private func firstMatch(_ pattern: String, in text: String) -> String? {
    guard let range = text.range(of: pattern, options: .regularExpression) else { return nil }
    return String(text[range])
}

/// What an item is, without how many: "2 bags of ice" is "ice".
func productName(_ name: String) -> String {
    let line = normalized(name)
    let trimmed = line.replacingOccurrences(of: afterPattern, with: "", options: .regularExpression)
    let bare = trimmed.isEmpty ? line : trimmed
    for pattern in [timesPattern, measuredPattern] {
        if let hit = firstMatch(pattern, in: bare) {
            return String(bare.dropFirst(hit.count))
        }
    }
    guard let counted = firstMatch(countedPattern, in: bare) else { return bare }
    let rest = String(bare.dropFirst(counted.count))
    if rest.range(of: kindPattern, options: .regularExpression) != nil { return bare }
    // The word list of known product names (startsWithKnownNumber) is not part of this base yet.
    if rest.range(of: amountUnitPattern, options: .regularExpression) != nil { return bare }
    guard let inside = firstMatch(containedPattern, in: rest) else { return rest }
    return String(rest.dropFirst(inside.count))
}

/// The same for every way of writing one product: amount, plural and spacing do not count.
func productKey(_ name: String) -> String {
    let product = productName(name)
    let key = productWords(product).map(stem).joined()
    return key.isEmpty ? product : key
}

// MARK: - Restock suggestions (unchanged from the v1.16 iPhone base)

struct PatternState {
    var dates: [Int64] = []
    var shown: Int64 = 0
    var accepted: Int64 = 0
    var rejected: Int64 = 0

    private static let dayMs: Double = 86_400_000

    func predict(name: String, now: Int64) -> Nudge? {
        guard dates.count >= 4, Double(now - rejected) >= 7 * PatternState.dayMs else { return nil }
        let recent = dates.suffix(9)
        let gaps = zip(recent, recent.dropFirst())
            .map { Double($1 - $0) / PatternState.dayMs }
            .filter { $0 >= 1 }
            .sorted()
        guard gaps.count >= 3 else { return nil }
        let typical = (gaps[(gaps.count - 1) / 2] + gaps[gaps.count / 2]) / 2
        let age = Double(now - (dates.last ?? 0)) / PatternState.dayMs
        let early = rejected > accepted && Double(now - rejected) < 90 * PatternState.dayMs
        let learned = accepted > rejected && (dates.last ?? 0) >= accepted && accepted > 0
        if age < typical * (early ? 1.2 : 1.0) || age > typical * 2.5 { return nil }
        let variation = gaps.map { abs($0 - typical) / typical }.reduce(0, +) / Double(gaps.count)
        let score = 0.77 + 0.03 * Double(gaps.count - 3) - variation * 0.65
            - (age / typical - 1) * 0.12 + (early ? -0.08 : (learned ? 0.05 : 0))
        guard score >= 0.60 else { return nil }
        return Nudge(name: name, days: Int(typical.rounded()), score: score)
    }
}

enum Nudges {
    static let dayMs: Int64 = 86_400_000

    static func suggestions(result: ReplayResult, cache: CacheFile, open: Set<String>,
                            now: Int64, started: Int64) -> [Nudge] {
        var rows: [(name: String, action: String, time: Int64, order: Int)] = []
        var index = 0
        for sale in result.sales.values where sale.time > cache.historyClearedAt {
            guard let item = result.stock[sale.stock] else { continue }
            rows.append((item.name, "purchase", sale.time, index))
            index += 1
        }
        for event in cache.feedback where event.time > cache.historyClearedAt {
            rows.append((event.name, event.action, event.time, index))
            index += 1
        }
        rows.sort { $0.time == $1.time ? $0.order < $1.order : $0.time < $1.time }
        var history: [String: PatternState] = [:]
        for row in rows {
            if open.contains(row.name) { continue }
            var pattern = history[row.name] ?? PatternState()
            switch row.action {
            case "purchase": pattern.dates.append(row.time)
            case "shown": pattern.shown = row.time
            case "accept": pattern.accepted = row.time
            default: pattern.rejected = row.time
            }
            history[row.name] = pattern
        }
        let nudges = history.keys.sorted().compactMap { name -> Nudge? in
            guard let pattern = history[name] else { return nil }
            if pattern.shown < started && now - pattern.shown < dayMs { return nil }
            return pattern.predict(name: name, now: now)
        }.sorted { first, second in
            first.score == second.score ? first.name < second.name : first.score > second.score
        }
        return Array(nudges.prefix(3))
    }
}
