import Foundation

// What people say on a shared list: how it is saved and how it is read back. The contract is docs/rfcs/005-messages.md.

private let messageLongest = 2_000
private let reactionLongest = 32
/// How far a sender's clock may be ahead of this phone before its time is not shown.
private let clockAhead: Int64 = 120_000
let restoredSource = "restore"
let guestActor = "00000000-0000-0000-0000-000000000000"
let messageDeleted = "message deleted"

/// Other apps end a line with these too.
private let lineBreakPattern = "\r\n|[\r\u{000B}\u{000C}\u{0085}]"

/// Without control characters, which the database refuses. A refused change would hold up everything behind it.
func withoutControls(_ text: String) -> String {
    let lines = text.replacingOccurrences(of: lineBreakPattern, with: "\n", options: .regularExpression)
    var kept = String.UnicodeScalarView()
    for scalar in lines.unicodeScalars {
        let value = scalar.value
        let control = value <= 0x1F || (value >= 0x7F && value <= 0x9F)
        if scalar == "\n" || scalar == "\t" || !control {
            kept.append(scalar)
        }
    }
    return String(kept)
}

private func trimEnd(_ text: String) -> String {
    guard let last = text.lastIndex(where: { !$0.isWhitespace }) else { return "" }
    return String(text[...last])
}

/// What someone typed, as it may be saved: nothing changed but the ends, control characters and the length.
/// The length counts UTF-16 units, like Kotlin's `length`, and never cuts inside an emoji.
func typed(_ text: String) -> String {
    let clean = withoutControls(text).trimmingCharacters(in: .whitespacesAndNewlines)
    if clean.utf16.count <= messageLongest { return clean }
    var end = clean.startIndex
    var units = 0
    for character in clean {
        let next = clean.index(after: end)
        let count = String(character).utf16.count
        if units + count > messageLongest { break }
        units += count
        end = next
    }
    return trimEnd(String(clean[..<end]))
}

private func messageRow(_ id: String, _ name: String, _ action: String) -> OpRow {
    OpRow(id: id, name: name, action: action, source: "typed", say: true)
}

/// A message, and in the same change what goes on the shopping list because of it, which comes after it.
/// Nil when nothing was typed. [re] is the message this answers.
func saying(id: String = newId(), text: String, re: String? = nil, also: [OpRow] = [],
            time: Int64 = nowMs()) -> GroceryOp? {
    let clean = typed(text)
    let name = normalized(clean)
    if name.isEmpty { return nil }
    var message = messageRow(id, name, "add")
    message.done = false
    message.text = clean
    if let re { message.re = re }
    return GroceryOp(kind: "list", time: time, rows: [message] + also)
}

/// Nil when nothing changed. A change of capitals only counts.
func editing(_ message: ChatMessage, text: String, time: Int64 = nowMs()) -> GroceryOp? {
    let clean = typed(text)
    let name = normalized(clean)
    if name.isEmpty || clean == message.text { return nil }
    var row = messageRow(message.id, name, "edit")
    row.text = clean
    return GroceryOp(kind: "list", time: time, rows: [row])
}

func deleting(_ message: ChatMessage, time: Int64 = nowMs()) -> GroceryOp {
    let row = messageRow(message.id, normalized(message.text), "delete")
    return GroceryOp(kind: "list", time: time, rows: [row])
}

/// An empty [emoji] takes this person's reaction back. The name is a fixed word, so a reaction never copies a message.
/// Nil when the emoji is longer than the contract allows.
func reacting(_ message: ChatMessage, emoji: String, time: Int64 = nowMs()) -> GroceryOp? {
    if emoji.utf16.count > reactionLongest { return nil }
    var row = messageRow(message.id, "reaction", "react")
    row.emoji = emoji
    return GroceryOp(kind: "list", time: time, rows: [row])
}

/// A line in the conversation. [said] is false for lines from before messages were marked, from older apps and from the browser.
/// [by] is nil when nobody can be named: a restored message.
/// [seq] is nil until it is sent. [time] is from the sender's phone, and never later than when the server got it, if that is known.
struct ChatMessage: Equatable {
    var id: String
    var text: String
    var said: Bool
    var by: String?
    var seq: Int64?
    var time: Int64
    var re: String?
    var edited: Bool = false
    var reactions: [String: String] = [:]

    /// Nil while the sender's clock is ahead of this phone's.
    func shownTime(now: Int64) -> Int64? {
        time <= now + clockAhead ? time : nil
    }
}

/// Reads the conversation from the changes, in their order. What older apps check off or buy stays in it: only a delete takes a message out.
final class Conversation {
    private let me: String?
    private var byId: [String: ChatMessage] = [:]
    private var order: [String] = []
    /// Added once, so a repeated id never comes back.
    private var ids = Set<String>()

    /// Oldest first.
    var all: [ChatMessage] { order.compactMap { byId[$0] } }

    init(me: String? = nil) {
        self.me = me
    }

    /// [at] is when the server got it, or nil when it didn't say.
    func apply(_ op: GroceryOp, actor: String?, seq: Int64?, at: Int64?) {
        if op.kind != "list" && op.kind != "import" { return }
        let time = at.map { min(op.time, $0) } ?? op.time
        var added: [ChatMessage] = []
        for row in op.rows ?? [] {
            let id = row.id
            let old = byId[id]
            switch row.action ?? "add" {
            case "add":
                let fresh = ids.insert(id).inserted
                if fresh && row.from == nil {
                    let restored = row.source == restoredSource
                    let who = restored ? nil : (actor ?? me)
                    let reply = (row.re ?? "").isEmpty ? nil : row.re
                    let shown = restored ? (row.at ?? time) : time
                    added.append(ChatMessage(id: id, text: words(row), said: row.say == true, by: who,
                                             seq: seq, time: shown, re: reply))
                }
            case "edit":
                if let old {
                    let next = words(row)
                    if next != old.text {
                        var changed = old
                        changed.text = next
                        changed.edited = true
                        byId[id] = changed
                    }
                }
            case "delete", "undo":
                if let index = order.firstIndex(of: id) {
                    order.remove(at: index)
                    byId.removeValue(forKey: id)
                }
            case "react":
                let emoji = row.emoji ?? ""
                if let old, let who = actor ?? me, who != guestActor, emoji.utf16.count <= reactionLongest {
                    var reactions = old.reactions
                    if emoji.isEmpty { reactions.removeValue(forKey: who) } else { reactions[who] = emoji }
                    var changed = old
                    changed.reactions = reactions
                    byId[id] = changed
                }
            default:
                break
            }
        }
        // Rows are newest first.
        for message in added.reversed() {
            byId[message.id] = message
            order.append(message.id)
        }
    }

    /// The words as typed, but only when they are the words that every other version shows.
    private func words(_ row: OpRow) -> String {
        let name = normalized(row.name)
        if let text = row.text, !text.isEmpty, normalized(text) == name { return text }
        return name
    }
}

/// Reads the journal in its order: changes the server answered first, then this phone's unsent changes.
func conversation(_ cache: CacheFile, me: String?) -> [ChatMessage] {
    let result = Conversation(me: me)
    let acked = cache.journal.filter { $0.seq != nil }.sorted { ($0.seq ?? 0) < ($1.seq ?? 0) }
    let pending = cache.journal.filter { $0.seq == nil }
    for entry in acked + pending {
        guard let op = entry.op else { continue }
        result.apply(op, actor: entry.actor, seq: entry.seq, at: entry.at)
    }
    return result.all
}

/// The day each message stands under. A heading never goes back to an earlier day, and a time that isn't shown doesn't move it.
func dayHeadings(_ messages: [ChatMessage], now: Int64, calendar: Calendar = .current) -> [Date?] {
    var day: Date?
    return messages.map { message in
        if let shown = message.shownTime(now: now) {
            let own = calendar.startOfDay(for: Date(timeIntervalSince1970: Double(shown) / 1000))
            if day == nil || own > day! { day = own }
        }
        return day
    }
}

/// Messages from others after the last change this phone had [seen]. Never saved in the journal.
func unread(_ messages: [ChatMessage], me: String?, seen: Int64) -> [ChatMessage] {
    messages.filter { $0.said && $0.by != nil && $0.by != me && ($0.seq ?? 0) > seen }
}

/// Waiting to send, sent, or seen, from [seq] and how far the others have seen the list.
func deliveryState(_ message: ChatMessage, seenSeq: Int64?) -> String {
    guard let seq = message.seq else { return "waiting to send" }
    if let seenSeq, seq <= seenSeq { return "seen" }
    return "sent"
}

/// How far the others have seen a list, from the answer of list_seen. An empty answer means the list is gone.
struct Seen: Equatable {
    var sharing: Bool
    var others: [String: Int64]
    /// Up to here everyone else has seen the list. Nil when nobody else shares what they have seen.
    var byAll: Int64? { others.values.min() }

    init(sharing: Bool, others: [String: Int64] = [:]) {
        self.sharing = sharing
        self.others = others
    }

    init?(answer: [String: Any]) {
        guard let sharing = answer["sharing"] as? Bool else { return nil }
        var values: [String: Int64] = [:]
        for raw in answer["others"] as? [[String: Any]] ?? [] {
            // Someone who doesn't share is not waited for.
            guard (raw["sharing"] as? Bool) == true, let id = raw["id"] as? String else { continue }
            if let number = raw["seq"] as? NSNumber {
                values[id] = number.int64Value
            } else if let value = raw["seq"] as? Int64 {
                values[id] = value
            } else if let value = raw["seq"] as? Int {
                values[id] = Int64(value)
            }
        }
        self.init(sharing: sharing, others: values)
    }
}

/// Who may edit and delete a message. A restored message has no author, so only the list's owner may delete it.
func canEditMessage(_ message: ChatMessage, me: String?) -> Bool {
    message.by != nil && message.by == me
}

func canDeleteMessage(_ message: ChatMessage, me: String?, ownerId: String?) -> Bool {
    canEditMessage(message, me: me) || (me != nil && me == ownerId)
}

struct MessageQuote: Equatable {
    var author: String?
    var text: String
    var missing: Bool
}

/// The quote of a reply, read from the message it answers. A deleted or unknown target reads "message deleted".
func quote(for message: ChatMessage, in messages: [ChatMessage]) -> MessageQuote? {
    guard let ref = message.re else { return nil }
    guard let target = messages.first(where: { $0.id == ref }) else {
        return MessageQuote(author: nil, text: messageDeleted, missing: true)
    }
    return MessageQuote(author: target.by, text: target.text, missing: false)
}

extension CacheFile {
    /// Unsent changes that may go out. A held delete stays here until it is released.
    var pendingEntries: [JournalEntry] {
        journal.filter { $0.seq == nil && $0.held != true }
    }

    /// Lets held changes go out with the next sync. True when there were any.
    @discardableResult
    mutating func releaseHeld() -> Bool {
        var changed = false
        for index in journal.indices where journal[index].held == true {
            journal[index].held = nil
            changed = true
        }
        return changed
    }

    /// Undoes a change that is still held. False when it already went out or was released.
    @discardableResult
    mutating func takeBackHeld(opId: String) -> Bool {
        guard let index = journal.firstIndex(where: { $0.seq == nil && $0.held == true && $0.opId == opId }) else {
            return false
        }
        journal.remove(at: index)
        return true
    }

    /// Saves a change of this phone and shows it. [held] keeps it here while it can still be undone.
    /// A new change makes way for the undo line, so earlier held changes are released first.
    mutating func record(_ op: GroceryOp, actor: String?, held: Bool = false) {
        releaseHeld()
        journal.append(JournalEntry(seq: nil, actor: actor, payload: op, held: held ? true : nil))
    }
}

/// Held changes on disk, used when the app leaves, signs out or starts again.
enum MessageFiles {
    /// Releases the held changes saved in one list's cache. True when it changed the file.
    @discardableResult
    static func releaseHeld(at url: URL) -> Bool {
        guard let data = try? Data(contentsOf: url),
              var cache = try? JSONDecoder().decode(CacheFile.self, from: data),
              cache.releaseHeld(),
              let encoded = try? JSONEncoder().encode(cache) else { return false }
        do {
            try encoded.write(to: url, options: .atomic)
            return true
        } catch {
            return false
        }
    }

    /// Releases held changes in several list caches. True when any file changed.
    @discardableResult
    static func releaseHeld(at urls: [URL]) -> Bool {
        var changed = false
        for url in urls where releaseHeld(at: url) { changed = true }
        return changed
    }

    /// True when the list has changes that still have to go out. A held change does not count until it is released.
    static func hasPending(at url: URL) -> Bool {
        guard let data = try? Data(contentsOf: url),
              let cache = try? JSONDecoder().decode(CacheFile.self, from: data) else { return false }
        return !cache.pendingEntries.isEmpty
    }
}
