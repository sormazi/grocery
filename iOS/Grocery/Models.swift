import Foundation
import CoreLocation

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
    var say: Bool?
    var from: [String]?
    var was: String?
    var text: String?
    var re: String?
    var emoji: String?
    /// The time shown for a restored message, in milliseconds.
    var at: Int64?

    enum CodingKeys: String, CodingKey { case id, name, done, action, source, say, from, was, text, re, emoji, at }

    init(id: String, name: String, done: Bool? = nil, action: String? = nil, source: String? = nil,
         say: Bool? = nil, from: [String]? = nil, was: String? = nil, text: String? = nil,
         re: String? = nil, emoji: String? = nil, at: Int64? = nil) {
        self.id = id
        self.name = name
        self.done = done
        self.action = action
        self.source = source
        self.say = say
        self.from = from
        self.was = was
        self.text = text
        self.re = re
        self.emoji = emoji
        self.at = at
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        done = try? c.decode(Bool.self, forKey: .done)
        action = try? c.decode(String.self, forKey: .action)
        source = try? c.decode(String.self, forKey: .source)
        say = try? c.decode(Bool.self, forKey: .say)
        from = c.contains(.from) ? ((try? c.decode([String].self, forKey: .from)) ?? []) : nil
        was = try? c.decode(String.self, forKey: .was)
        text = try? c.decode(String.self, forKey: .text)
        re = try? c.decode(String.self, forKey: .re)
        emoji = try? c.decode(String.self, forKey: .emoji)
        at = try? c.decode(Int64.self, forKey: .at)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(name, forKey: .name)
        try c.encodeIfPresent(done, forKey: .done)
        try c.encodeIfPresent(action, forKey: .action)
        try c.encodeIfPresent(source, forKey: .source)
        try c.encodeIfPresent(say, forKey: .say)
        try c.encodeIfPresent(from, forKey: .from)
        try c.encodeIfPresent(was, forKey: .was)
        try c.encodeIfPresent(text, forKey: .text)
        try c.encodeIfPresent(re, forKey: .re)
        try c.encodeIfPresent(emoji, forKey: .emoji)
        try c.encodeIfPresent(at, forKey: .at)
    }
}

struct OpStock: Codable, Equatable {
    var id: String
    var name: String
    var room: String
    var level: String
    var copied: Bool?
    /// True when the row carried `place`, as new rows do. Kept out of the JSON.
    var hasPlace: Bool

    enum CodingKeys: String, CodingKey { case id, name, room, place, level, copied }

    init(id: String, name: String, room: String, level: String, copied: Bool? = nil, hasPlace: Bool = true) {
        self.id = id
        self.name = name
        self.room = room
        self.level = level
        self.copied = copied
        self.hasPlace = hasPlace
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        level = try c.decode(String.self, forKey: .level)
        hasPlace = c.contains(.place)
        room = storedRoom(place: try? c.decode(String.self, forKey: .place),
                          room: try? c.decode(String.self, forKey: .room)) ?? "other"
        copied = try? c.decode(Bool.self, forKey: .copied)
    }

    static func == (first: OpStock, second: OpStock) -> Bool {
        first.id == second.id && first.name == second.name && first.room == second.room &&
            first.level == second.level && first.copied == second.copied && first.hasPlace == second.hasPlace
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
    var copied: Bool?

    init(stock: String, row: String, time: Int64, trip: String, copied: Bool? = nil) {
        self.stock = stock
        self.row = row
        self.time = time
        self.trip = trip
        self.copied = copied
    }
}

struct OpPatch: Codable, Equatable {
    var name: String?
    var room: String?
    var level: String?
    /// True when the change carried `level`. Kept out of the JSON.
    var hasLevel: Bool

    enum CodingKeys: String, CodingKey { case name, room, place, level }

    init(name: String? = nil, room: String? = nil, level: String? = nil) {
        self.name = name
        self.room = room
        self.level = level
        self.hasLevel = level != nil
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try? c.decode(String.self, forKey: .name)
        hasLevel = c.contains(.level)
        level = try? c.decode(String.self, forKey: .level)
        if c.contains(.place) || c.contains(.room) {
            room = storedRoom(place: try? c.decode(String.self, forKey: .place),
                              room: try? c.decode(String.self, forKey: .room)) ?? "other"
        } else {
            room = nil
        }
    }

    static func == (first: OpPatch, second: OpPatch) -> Bool {
        first.name == second.name && first.room == second.room &&
            first.level == second.level && first.hasLevel == second.hasLevel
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

struct Guest: Codable, Equatable {
    var id: String
    var name: String?
}

/// Who is getting an item: a member, or a guest from a link, with a name when one was given.
struct Claim: Codable, Equatable {
    var member: String?
    var guest: String?
    var name: String?

    enum CodingKeys: String, CodingKey { case member, guest, name }

    init(member: String? = nil, guest: String? = nil, name: String? = nil) {
        self.member = member
        self.guest = guest
        self.name = name
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        member = try? c.decode(String.self, forKey: .member)
        guest = try? c.decode(String.self, forKey: .guest)
        name = try? c.decode(String.self, forKey: .name)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encodeIfPresent(member, forKey: .member)
        try c.encodeIfPresent(guest, forKey: .guest)
        try c.encodeIfPresent(name, forKey: .name)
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
    var guest: Guest?

    enum CodingKeys: String, CodingKey {
        case kind, id, time, rows, stock, patch, trip, sales, guest
    }

    init(kind: String, id: String = UUID().uuidString.lowercased(), time: Int64 = nowMs(),
         rows: [OpRow]? = nil, stockId: String? = nil, stockRows: [OpStock]? = nil,
         patch: OpPatch? = nil, trip: String? = nil, sales: [OpSale]? = nil, guest: Guest? = nil) {
        self.kind = kind
        self.id = id
        self.time = time
        self.rows = rows
        self.stockId = stockId
        self.stockRows = stockRows
        self.patch = patch
        self.trip = trip
        self.sales = sales
        self.guest = guest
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
        guest = try? c.decode(Guest.self, forKey: .guest)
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
        try c.encodeIfPresent(guest, forKey: .guest)
    }

    func jsonObject() -> [String: Any] {
        guard let data = try? JSONEncoder().encode(self),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
        return object
    }
}

/// Any JSON value, kept exactly as it came from the server.
enum JSONValue: Codable, Equatable {
    case null
    case bool(Bool)
    case integer(Int64)
    case number(Double)
    case string(String)
    case array([JSONValue])
    case object([String: JSONValue])

    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { self = .null; return }
        if let value = try? c.decode(Bool.self) { self = .bool(value); return }
        if let value = try? c.decode(Int64.self) { self = .integer(value); return }
        if let value = try? c.decode(Double.self) { self = .number(value); return }
        if let value = try? c.decode(String.self) { self = .string(value); return }
        if let value = try? c.decode([JSONValue].self) { self = .array(value); return }
        if let value = try? c.decode([String: JSONValue].self) { self = .object(value); return }
        throw DecodingError.dataCorruptedError(in: c, debugDescription: "unsupported json value")
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .null: try c.encodeNil()
        case .bool(let value): try c.encode(value)
        case .integer(let value): try c.encode(value)
        case .number(let value): try c.encode(value)
        case .string(let value): try c.encode(value)
        case .array(let value): try c.encode(value)
        case .object(let value): try c.encode(value)
        }
    }

    static func from(_ any: Any) -> JSONValue? {
        guard JSONSerialization.isValidJSONObject(["v": any]),
              let data = try? JSONSerialization.data(withJSONObject: ["v": any]),
              let decoded = try? JSONDecoder().decode([String: JSONValue].self, from: data) else { return nil }
        return decoded["v"]
    }

    var any: Any {
        switch self {
        case .null: return NSNull()
        case .bool(let value): return value
        case .integer(let value): return NSNumber(value: value)
        case .number(let value): return value
        case .string(let value): return value
        case .array(let value): return value.map { $0.any }
        case .object(let value): return value.mapValues { $0.any }
        }
    }

    var fields: [String: JSONValue]? {
        if case .object(let value) = self { return value }
        return nil
    }

    var stringValue: String? {
        if case .string(let value) = self { return value }
        return nil
    }

    var arrayValue: [JSONValue]? {
        if case .array(let value) = self { return value }
        return nil
    }
}

struct JournalEntry: Codable, Equatable {
    var seq: Int64?
    var actor: String?
    var payload: JSONValue
    /// The server's time for this change, in milliseconds, when it said.
    var at: Int64?
    /// Local mark for a delete that can still be undone. Never part of the change.
    var held: Bool?

    init(seq: Int64?, actor: String?, payload: JSONValue, at: Int64? = nil, held: Bool? = nil) {
        self.seq = seq
        self.actor = actor
        self.payload = payload
        self.at = at
        self.held = held
    }

    init(seq: Int64?, actor: String?, payload op: GroceryOp, at: Int64? = nil, held: Bool? = nil) {
        var kept = JSONValue.null
        if let data = try? JSONEncoder().encode(op),
           let any = try? JSONSerialization.jsonObject(with: data),
           let value = JSONValue.from(any) {
            kept = value
        }
        self.init(seq: seq, actor: actor, payload: kept, at: at, held: held)
    }

    var opId: String? { payload.fields?["id"]?.stringValue }

    /// The change as this app reads it. Nil when it does not know the shape; the entry stays in the journal.
    var op: GroceryOp? {
        guard let fields = payload.fields else { return nil }
        let object = fields.mapValues { $0.any } as [String: Any]
        guard let data = try? JSONSerialization.data(withJSONObject: object) else { return nil }
        return try? JSONDecoder().decode(GroceryOp.self, from: data)
    }

    /// The change exactly as stored, for sending to the server.
    var jsonObject: [String: Any] {
        guard let fields = payload.fields else { return [:] }
        return fields.mapValues { $0.any }
    }
}

/// Applies changes from the server to a journal. Changes this app cannot read stay, so they are not lost.
enum JournalMerge {
    static func applyChanges(_ changes: [[String: Any]], to cache: CacheFile) -> (CacheFile, Bool) {
        var updated = cache
        var remote = false
        for change in changes {
            guard let seqNumber = change["seq"] as? NSNumber,
                  let payloadObject = change["payload"],
                  JSONSerialization.isValidJSONObject(payloadObject),
                  let payloadData = try? JSONSerialization.data(withJSONObject: payloadObject),
                  let payload = try? JSONDecoder().decode(JSONValue.self, from: payloadData) else { continue }
            let seq = seqNumber.int64Value
            let actor = change["actor"] as? String
            let at = (change["at"] as? NSNumber)?.int64Value
            if let id = payload.fields?["id"]?.stringValue,
               let index = updated.journal.firstIndex(where: { $0.opId == id }) {
                updated.journal[index].seq = seq
                updated.journal[index].actor = actor
                updated.journal[index].payload = payload
                updated.journal[index].at = at
                updated.journal[index].held = nil
            } else {
                remote = true
                updated.journal.append(JournalEntry(seq: seq, actor: actor, payload: payload, at: at))
            }
        }
        return (updated, remote)
    }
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

/// Account and server messages in the words the screens use, as on Android.
func friendlyMessage(_ message: String) -> String {
    switch message {
    case "sync pending changes first": return "changes are still going out. try again in a moment."
    case "remove members first", "remove other members first": return "remove other members first."
    case "invite expired or already used": return "invite expired. ask for a new one."
    case "list full": return "this list is full. it has 50 members."
    case "invalid invitation": return "that invite isn't valid. ask for a new one."
    case "invalid or expired sign-in link or code": return "wrong or expired code. try again or resend."
    case "copy the sign-in link from your grocery email": return "paste the whole link from the email."
    case "use the link for this email address": return "that link is for another email."
    case "try again later": return "too many tries. wait a minute."
    case "sign in again": return "signed out. sign in again."
    case "could not complete request · try again": return "something went wrong. try again."
    case "connection unavailable · retry": return "no connection. try again."
    case "refresh lists", "sync failed": return "couldn't refresh. trying again."
    default: return message
    }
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

func productWords(_ name: String) -> [String] {
    let folded = name.lowercased().decomposedStringWithCanonicalMapping
    let plain = folded.replacingOccurrences(of: "\\p{M}+", with: "", options: .regularExpression)
        .replacingOccurrences(of: "['’`]", with: "", options: .regularExpression)
        .replacingOccurrences(of: "&", with: " and ")
    return plain.split { !($0.isLetter || $0.isNumber) }.map(String.init)
}

/// One form for a word however it is written: "cookies" and "cookie" both end as "cooky".
func stem(_ word: String) -> String {
    if word.count > 3 && word.hasSuffix("ies") { return String(word.dropLast(3)) + "y" }
    if word.count > 2 && word.hasSuffix("ie") { return String(word.dropLast(2)) + "y" }
    if word.count < 4 { return word }
    if word.range(of: "(o|ch|sh|ss|x)es$", options: .regularExpression) != nil {
        return String(word.dropLast(2))
    }
    if word.hasSuffix("s") && !word.hasSuffix("ss") && !word.hasSuffix("us") {
        return String(word.dropLast(1))
    }
    return word
}

private func guessedRoom(_ name: String) -> String {
    for (room, pattern) in roomRules {
        if name.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil { return room }
    }
    return "other"
}

/// Whether [room] is what an earlier release would have guessed, so nobody has to have chosen it.
func wasGuessed(_ name: String, room: String) -> Bool {
    room == guessedRoom(name)
}

/// Where an item is most likely kept. [learned] holds the rooms people chose, by item name, the latest last.
func roomFor(_ name: String, learned: [(name: String, room: String)] = []) -> String {
    let stems = productWords(name).map(stem)
    let choices = learned.reversed().map { (productWords($0.name).map(stem), $0.room) }
    if let hit = choices.first(where: { $0.0 == stems }) { return hit.1 }
    let windows = choices.filter { choice in
        let item = choice.0
        return item.count > 1 && stems.count >= item.count &&
            (0...(stems.count - item.count)).contains { Array(stems[$0..<($0 + item.count)]) == item }
    }
    if let hit = windows.max(by: { $0.0.count < $1.0.count }) { return hit.1 }
    return guessedRoom(name)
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

let inviteBase = "https://getwingding.com/join/"
/// Links sent before the app had its own address. They keep working.
let olderInviteBase = "https://grocery-invite.grocery-pilot-7c61985.workers.dev/grocery/join/"

/// The message shared when someone invites another person to a shared list.
func inviteShareText(_ code: String, list: String) -> String {
    "add to our list \"\(list)\". no app needed:\n\(inviteBase)\(code)"
}

func inviteCode(_ value: String) -> String? {
    // People also paste the whole message, not only the link in it.
    let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
    var input = text
    if let range = text.range(of: inviteBase) ?? text.range(of: olderInviteBase), range.lowerBound > text.startIndex {
        input = String(text[range.lowerBound...])
    }
    let raw: String
    if input.hasPrefix(inviteBase) { raw = String(input.dropFirst(inviteBase.count)) }
    else if input.hasPrefix(olderInviteBase) { raw = String(input.dropFirst(olderInviteBase.count)) }
    else if input.hasPrefix("https://sormazi.github.io/grocery/join/") {
        raw = String(input.dropFirst("https://sormazi.github.io/grocery/join/".count))
    } else if input.hasPrefix("grocerylist://join/") {
        raw = String(input.dropFirst("grocerylist://join/".count))
    } else { raw = input }
    let token = raw.split(whereSeparator: { $0.isWhitespace }).first.map(String.init) ?? raw
    guard let parsed = UUID(uuidString: token), parsed.uuidString.lowercased() == token.lowercased() else { return nil }
    return parsed.uuidString.lowercased()
}

enum InviteState {
    case loading, ready, ended, offline
}

struct InviteCard: Codable, Equatable {
    var name: String
    var from: String?
    var people: Int
    var left: Int
    var house: String?

    enum CodingKeys: String, CodingKey { case name, from, people, left, house }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        from = try? c.decode(String.self, forKey: .from)
        people = (try? c.decode(Int.self, forKey: .people)) ?? 0
        left = (try? c.decode(Int.self, forKey: .left)) ?? 0
        let rawHouse = try? c.decode(String.self, forKey: .house)
        house = rawHouse?.isEmpty == false ? rawHouse : nil
    }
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
