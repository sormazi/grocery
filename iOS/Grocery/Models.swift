import Foundation
import CoreLocation
import CryptoKit

struct Item: Codable, Identifiable, Equatable {
    var id: String
    var name: String
    var done: Bool

    init(id: String = UUID().uuidString.lowercased(), name: String, done: Bool = false) {
        self.id = id
        self.name = name
        self.done = done
    }
}

struct Store: Codable, Identifiable, Equatable {
    var id: String
    var name: String
    var latitude: Double
    var longitude: Double

    init(id: String = UUID().uuidString.lowercased(), name: String, latitude: Double, longitude: Double) {
        self.id = id
        self.name = name
        self.latitude = latitude
        self.longitude = longitude
    }
}

struct StoreMatch: Identifiable {
    let id = UUID()
    let label: String
    let coordinate: CLLocationCoordinate2D
}

struct LegacyGroceryData: Codable {
    var items: [Item] = []
    var stores: [Store] = []
    var visits: Set<String> = []
}

struct DeviceData: Codable {
    var stores: [Store] = []
    var visits: Set<String> = []
    var oneTimeStore: Store?
}

struct ListSummary: Codable, Identifiable, Equatable {
    var id: String?
    var name: String
    var temporary: Bool
    var ownerId: String?
    var unchecked: Int?

    enum CodingKeys: String, CodingKey {
        case id, name, temporary, unchecked
        case ownerId = "owner"
    }

    init(id: String?, name: String, temporary: Bool, ownerId: String?, unchecked: Int? = nil) {
        self.id = id
        self.name = name
        self.temporary = temporary
        self.ownerId = ownerId
        self.unchecked = unchecked
    }
}

struct Member: Codable, Identifiable, Equatable {
    var id: String
    var name: String
}

struct Stock: Codable, Equatable {
    var id: String
    var name: String
    var room: String
    var level: String

    enum CodingKeys: String, CodingKey { case id, name, room, place, level }

    init(id: String, name: String, room: String, level: String) {
        self.id = id
        self.name = name
        self.room = room
        self.level = level
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        level = try c.decode(String.self, forKey: .level)
        room = storedRoom(place: try? c.decode(String.self, forKey: .place),
                          room: try? c.decode(String.self, forKey: .room)) ?? "other"
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(name, forKey: .name)
        try c.encode(olderRoom[room] ?? room, forKey: .room)
        try c.encode(room, forKey: .place)
        try c.encode(level, forKey: .level)
    }
}

struct InventoryItem: Identifiable, Equatable {
    var id: String
    var name: String
    var room: String
    var level: String
    var count: Int
    var last: Int64

    var stock: Stock { Stock(id: id, name: name, room: room, level: level) }
}

struct Sale: Equatable {
    var row: String
    var name: String
    var time: Int64
    var trip: String
    var stock: String
}

struct Nudge: Identifiable, Equatable {
    var id: String { name }
    var name: String
    var days: Int
    var score: Double
}

struct FeedbackEvent: Codable, Equatable {
    var name: String
    var action: String
    var time: Int64
}

struct OpRow: Codable, Equatable {
    var id: String
    var name: String
    var done: Bool?
    var action: String?
    var source: String?

    init(id: String, name: String, done: Bool? = nil, action: String? = nil, source: String? = nil) {
        self.id = id
        self.name = name
        self.done = done
        self.action = action
        self.source = source
    }
}

struct OpStock: Codable, Equatable {
    var id: String
    var name: String
    var room: String
    var level: String
    var copied: Bool?

    enum CodingKeys: String, CodingKey { case id, name, room, place, level, copied }

    init(id: String, name: String, room: String, level: String, copied: Bool? = nil) {
        self.id = id
        self.name = name
        self.room = room
        self.level = level
        self.copied = copied
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        level = try c.decode(String.self, forKey: .level)
        room = storedRoom(place: try? c.decode(String.self, forKey: .place),
                          room: try? c.decode(String.self, forKey: .room)) ?? "other"
        copied = try? c.decode(Bool.self, forKey: .copied)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(name, forKey: .name)
        try c.encode(olderRoom[room] ?? room, forKey: .room)
        try c.encode(room, forKey: .place)
        try c.encode(level, forKey: .level)
        try c.encodeIfPresent(copied, forKey: .copied)
    }
}

struct OpSale: Codable, Equatable {
    var stock: String
    var row: String
    var time: Int64
    var trip: String

    init(stock: String, row: String, time: Int64, trip: String) {
        self.stock = stock
        self.row = row
        self.time = time
        self.trip = trip
    }
}

struct OpPatch: Codable, Equatable {
    var name: String?
    var room: String?
    var level: String?

    enum CodingKeys: String, CodingKey { case name, room, place, level }

    init(name: String? = nil, room: String? = nil, level: String? = nil) {
        self.name = name
        self.room = room
        self.level = level
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try? c.decode(String.self, forKey: .name)
        level = try? c.decode(String.self, forKey: .level)
        if c.contains(.place) || c.contains(.room) {
            room = storedRoom(place: try? c.decode(String.self, forKey: .place),
                              room: try? c.decode(String.self, forKey: .room)) ?? "other"
        } else {
            room = nil
        }
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encodeIfPresent(name, forKey: .name)
        if let room {
            try c.encode(olderRoom[room] ?? room, forKey: .room)
            try c.encode(room, forKey: .place)
        }
        try c.encodeIfPresent(level, forKey: .level)
    }
}

struct GroceryOp: Codable, Equatable {
    var kind: String
    var id: String
    var time: Int64
    var rows: [OpRow]?
    var stockId: String?
    var stockRows: [OpStock]?
    var patch: OpPatch?
    var trip: String?
    var sales: [OpSale]?

    enum CodingKeys: String, CodingKey {
        case kind, id, time, rows, stock, patch, trip, sales
    }

    init(kind: String, id: String = UUID().uuidString.lowercased(), time: Int64 = nowMs(),
         rows: [OpRow]? = nil, stockId: String? = nil, stockRows: [OpStock]? = nil,
         patch: OpPatch? = nil, trip: String? = nil, sales: [OpSale]? = nil) {
        self.kind = kind
        self.id = id
        self.time = time
        self.rows = rows
        self.stockId = stockId
        self.stockRows = stockRows
        self.patch = patch
        self.trip = trip
        self.sales = sales
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = try c.decode(String.self, forKey: .kind)
        id = try c.decode(String.self, forKey: .id)
        time = try c.decode(Int64.self, forKey: .time)
        rows = try c.decodeIfPresent([OpRow].self, forKey: .rows)
        if let value = try? c.decode(String.self, forKey: .stock) { stockId = value }
        if let value = try? c.decode([OpStock].self, forKey: .stock) { stockRows = value }
        patch = try c.decodeIfPresent(OpPatch.self, forKey: .patch)
        trip = try c.decodeIfPresent(String.self, forKey: .trip)
        sales = try c.decodeIfPresent([OpSale].self, forKey: .sales)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(kind, forKey: .kind)
        try c.encode(id, forKey: .id)
        try c.encode(time, forKey: .time)
        try c.encodeIfPresent(rows, forKey: .rows)
        if let stockId { try c.encode(stockId, forKey: .stock) }
        else if let stockRows { try c.encode(stockRows, forKey: .stock) }
        try c.encodeIfPresent(patch, forKey: .patch)
        try c.encodeIfPresent(trip, forKey: .trip)
        try c.encodeIfPresent(sales, forKey: .sales)
    }

    func jsonObject() -> [String: Any] {
        guard let data = try? JSONEncoder().encode(self),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
        return object
    }
}

struct JournalEntry: Codable, Equatable {
    var seq: Int64?
    var actor: String?
    var payload: GroceryOp
}

struct CacheFile: Codable {
    var journal: [JournalEntry] = []
    var feedback: [FeedbackEvent] = []
    var historyClearedAt: Int64 = 0
}

struct DirectoryState: Codable {
    var lists: [ListSummary] = []
    var house: String?
    var ownerId: String?
    var members: [Member] = []
}

struct ShareItem: Identifiable {
    let id = UUID()
    let text: String
}

struct PersonalImportPreview: Identifiable {
    let id = UUID()
    let listItems: Int
    let homeItems: Int
    let purchases: Int
    let overlaps: Int
    let payload: GroceryOp
}

func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

func newId() -> String { UUID().uuidString.lowercased() }

func normalized(_ name: String) -> String {
    name.trimmingCharacters(in: .whitespacesAndNewlines)
        .lowercased()
        .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
}

let rooms = ["kitchen", "bathroom", "cleaning", "other"]
let levels = ["have", "low", "out"]

/// Rooms that earlier versions know under another name. They are written in `room`, the real one in `place`.
let olderRoom = ["self-care": "bathroom", "medicine": "bathroom", "baby": "bathroom", "pets": "other", "household": "other"]

/// The room from `place` first, then `room`. Nil when neither names a room this app knows.
func storedRoom(place: String?, room: String?) -> String? {
    [place, room].compactMap { $0 }.first { rooms.contains($0) }
}

private let roomRules: [(String, String)] = [
    ("cleaning", "\\b(detergent|cleaner|bleach|sponges?|dish soap|laundry|trash bags?|paper towels?|wipes?)\\b"),
    ("bathroom", "\\b(shampoo|conditioner|toothpaste|toothbrush(es)?|soap|toilet paper|deodorant|body wash|floss|razors?)\\b"),
    ("kitchen", "\\b(milk|oats|eggs?|bread|butter|rice|pasta|salt|sugar|flour|fruit|apples?|bananas?|cheese|tea|coffee|beans|biscuits?|yogurt|chicken|oil|juice|tomatoes|onions?|potatoes|garlic|water|cereal|beef|fish|pepper|spinach|carrots?)\\b")
]

func roomFor(_ name: String) -> String {
    for (room, pattern) in roomRules {
        if name.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil { return room }
    }
    return "other"
}

private let listMarkerPattern = "^(?:[-•*]|[0-9]+[.)])\\s+"

func formattedItems(_ text: String) -> [String]? {
    let lines = text.components(separatedBy: .newlines)
        .map { $0.trimmingCharacters(in: .whitespaces) }
        .filter { !$0.isEmpty }
    guard lines.count >= 2 else { return nil }
    for line in lines {
        guard line.range(of: listMarkerPattern, options: .regularExpression) != nil else { return nil }
    }
    return lines.map { line in
        var value = line
        if let range = value.range(of: listMarkerPattern, options: .regularExpression) {
            value.removeSubrange(range)
        }
        return value.trimmingCharacters(in: .whitespaces).lowercased()
    }
}

func splitItems(_ text: String, spoken: Bool) -> [String] {
    if !spoken, let formatted = formattedItems(text) { return formatted }
    let value = spoken
        ? text.replacingOccurrences(of: "(?i)(^|[,\\s])next(?=[,\\s.!?]|$)", with: "$1,", options: .regularExpression)
        : text
    return value.components(separatedBy: CharacterSet(charactersIn: ",\n")).map { part in
        var name = part.trimmingCharacters(in: .whitespacesAndNewlines)
        if spoken {
            while let last = name.last, ".!?".contains(last) { name.removeLast() }
            name = name.trimmingCharacters(in: .whitespaces)
        }
        return name.lowercased()
    }.filter { !$0.isEmpty }
}

func inviteCode(_ value: String) -> String? {
    let input = value.trimmingCharacters(in: .whitespacesAndNewlines)
    let raw: String
    let scheme = "grocerylist://join/"
    let web = "https://sormazi.github.io/grocery/join/"
    if input.hasPrefix(web) { raw = String(input.dropFirst(web.count)) }
    else if input.hasPrefix(scheme) { raw = String(input.dropFirst(scheme.count)) }
    else { raw = input }
    guard let parsed = UUID(uuidString: raw), parsed.uuidString.lowercased() == raw.lowercased() else { return nil }
    return parsed.uuidString.lowercased()
}

func listName(_ value: String) -> String? {
    let clean = value.trimmingCharacters(in: .whitespacesAndNewlines)
    guard (1...48).contains(clean.count),
          !clean.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) }) else { return nil }
    return clean
}

func validEmail(_ value: String) -> Bool {
    let clean = value.trimmingCharacters(in: .whitespacesAndNewlines)
    return clean.range(of: "^[A-Z0-9a-z._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$", options: .regularExpression) != nil
}

func distanceMeters(_ latitude: Double, _ longitude: Double, _ store: Store) -> Double {
    CLLocation(latitude: latitude, longitude: longitude)
        .distance(from: CLLocation(latitude: store.latitude, longitude: store.longitude))
}

func sameStore(_ first: Store, _ second: Store) -> Bool {
    first.name.caseInsensitiveCompare(second.name) == .orderedSame &&
        distanceMeters(first.latitude, first.longitude, second) < 75
}

let techItemPattern = "\\b(chargers?|cables?|headphones?|electronics|adapters?|batteries)\\b"
let homeItemPattern = "\\b(detergent|soap|tissues?|shampoo|toothpaste|trash bags?|paper towels?)\\b"

func storeCoverage(kind: String, items: [Item]) -> Int {
    items.filter { !$0.done }.filter { item in
        if item.name.range(of: techItemPattern, options: [.regularExpression, .caseInsensitive]) != nil {
            return kind == "department_store" || kind == "wholesale"
        }
        if item.name.range(of: homeItemPattern, options: [.regularExpression, .caseInsensitive]) != nil {
            return kind != "convenience"
        }
        return true
    }.count
}
