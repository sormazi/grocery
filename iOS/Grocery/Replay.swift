import Foundation

struct ReplayResult {
    var items: [Item] = []
    var stock: [String: Stock] = [:]
    var sales: [String: Sale] = [:]
}

struct Bought {
    let item: Item
    let before: Stock?
    let after: Stock
    let position: Int
    let actor: String?
}

struct ReplayEngine {
    var list: [Item] = []
    var stock: [String: Stock] = [:]
    var sales: [String: Sale] = [:]
    private var bought: [String: [Bought]] = [:]
    private var seen = Set<String>()
    private var aliases: [String: String] = [:]

    private mutating func readStock(_ row: OpStock) -> Stock {
        let name = normalized(row.name)
        if let match = stock.values.first(where: { $0.name == name }) {
            aliases[row.id] = match.id
            return match
        }
        let created = Stock(id: row.id, name: name, room: row.room, level: row.level)
        stock[row.id] = created
        return created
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
                switch action {
                case "add":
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
                default:
                    break
                }
            }
            list.insert(contentsOf: additions, at: 0)
            op.stockRows?.forEach { _ = readStock($0) }
            op.sales?.forEach { row in
                let key = row.stock
                guard let item = stock[aliases[key] ?? key] else { return }
                let sale = Sale(row: row.row, name: item.name, time: row.time, trip: row.trip, stock: item.id)
                let saleKey = "\(row.trip):\(item.id)"
                if sales[saleKey] == nil { sales[saleKey] = sale }
            }
        case "buy":
            var batch: [Bought] = []
            for row in rows {
                guard let index = list.firstIndex(where: { $0.id == row.id && $0.done }) else { continue }
                let item = list.remove(at: index)
                let name = normalized(item.name)
                let prior = stock.values.first(where: { $0.name == name })
                var updated = prior ?? Stock(id: item.id, name: name, room: roomFor(name), level: "have")
                updated.level = "have"
                stock[updated.id] = updated
                let saleKey = "\(op.id):\(updated.id)"
                if sales[saleKey] == nil {
                    sales[saleKey] = Sale(row: item.id, name: name, time: op.time, trip: op.id, stock: updated.id)
                }
                batch.append(Bought(item: item, before: prior, after: updated, position: index, actor: actor))
            }
            bought[op.id] = batch
        case "undo":
            guard let trip = op.trip, let batch = bought[trip] else { return }
            if let actor, batch.contains(where: { $0.actor != actor }) { return }
            bought[trip] = nil
            for change in batch.reversed() {
                list.insert(change.item, at: min(change.position, list.count))
                let key = change.after.id
                sales.removeValue(forKey: "\(trip):\(key)")
                if stock[key] == change.after {
                    if let before = change.before { stock[key] = before } else { stock.removeValue(forKey: key) }
                }
            }
        case "stock":
            guard let value = op.stockId else { return }
            let real = aliases[value] ?? value
            guard let prior = stock[real] else { return }
            guard let patch = op.patch else {
                stock.removeValue(forKey: real)
                return
            }
            let requested = normalized(patch.name ?? prior.name)
            let name = stock.values.contains(where: { $0.name == requested }) ? prior.name : requested
            stock[real] = Stock(id: prior.id, name: name,
                                room: patch.room ?? prior.room,
                                level: patch.level ?? prior.level)
        default:
            break
        }
    }

    func result() -> ReplayResult {
        ReplayResult(items: list, stock: stock, sales: sales)
    }
}

enum ListReplay {
    static func replay(_ cache: CacheFile) -> ReplayResult {
        let acked = cache.journal.filter { $0.seq != nil }
            .sorted { ($0.seq ?? 0) < ($1.seq ?? 0) }
        let pending = cache.journal.filter { $0.seq == nil }
        var engine = ReplayEngine()
        for entry in acked + pending {
            engine.apply(entry.payload, actor: entry.actor)
        }
        return engine.result()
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
