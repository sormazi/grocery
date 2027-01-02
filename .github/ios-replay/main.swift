import Foundation

struct ExpectedMessage: Codable {
    var id: String
    var text: String
    var re: String?
    var edited: Bool?
    var reactions: [String: String]?

    /// The same fields the Android journal test compares: id, text, reply, edited, reactions.
    var key: String {
        let reactions = (self.reactions ?? [:]).sorted { $0.key < $1.key }
            .map { "\($0.key)=\($0.value)" }.joined(separator: ",")
        return [id, text, re ?? "", String(edited ?? false), reactions].joined(separator: "\u{1F}")
    }
}

func fmt(_ item: Item?) -> String {
    guard let item else { return "none" }
    return "\(item.name)\(item.done ? " [x]" : " [ ]")"
}

func firstDifference(expected: [Item], actual: [Item]) -> String {
    let count = max(expected.count, actual.count)
    for index in 0..<count {
        let want: Item? = index < expected.count ? expected[index] : nil
        let got: Item? = index < actual.count ? actual[index] : nil
        if want != got {
            var text = "position \(index + 1): expected \(fmt(want)), got \(fmt(got))"
            if let want, let got {
                if want.id == got.id {
                    if want.name != got.name { text += " (name differs)" }
                    if want.done != got.done { text += " (done differs)" }
                    if want.name == got.name && want.done == got.done { text += " (order differs)" }
                } else {
                    text += " (different ids)"
                }
            }
            return text
        }
    }
    return "order differs"
}

guard CommandLine.arguments.count > 1 else {
    print("usage: replay <journals.json>")
    exit(2)
}

let path = CommandLine.arguments[1]
let rawData: Data
do {
    rawData = try Data(contentsOf: URL(fileURLWithPath: path))
} catch {
    print("cannot read \(path): \(error)")
    exit(2)
}

guard let parsed = try? JSONSerialization.jsonObject(with: rawData),
      let journals = parsed as? [[String: Any]] else {
    print("journals file is not a JSON array of objects")
    exit(2)
}

var passed = 0
var messageCases = 0
var messagesCompared = 0
var claimCases = 0
var claimsCompared = 0
var unknownActions: [String: Int] = [:]
var unknownKinds: [String: Int] = [:]

for (index, journal) in journals.enumerated() {
    let about = journal["about"] as? String ?? "—"
    let number = index + 1

    if let claims = journal["claims"] as? [String: Any] {
        claimCases += 1
        claimsCompared += claims.count
    }

    guard let rawOps = journal["ops"] as? [[String: Any]],
          let expectedObject = journal["items"],
          JSONSerialization.isValidJSONObject(expectedObject) else {
        print("case \(number) (\(about)): cannot read ops or items")
        exit(1)
    }

    do {
        var engine = ReplayEngine()
        let reader = Conversation(me: nil)
        for (offset, entry) in rawOps.enumerated() {
            let payload = entry["payload"] ?? [String: Any]()
            guard JSONSerialization.isValidJSONObject(payload) else {
                print("case \(number) (\(about)): change is not a JSON object")
                exit(1)
            }
            let data = try JSONSerialization.data(withJSONObject: payload)
            let op = try JSONDecoder().decode(GroceryOp.self, from: data)
            let actor = entry["actor"] as? String
            engine.apply(op, actor: actor)
            reader.apply(op, actor: actor, seq: Int64(offset + 1), at: nil)
        }
        let result = engine.result()
        for (action, count) in result.skippedActions { unknownActions[action, default: 0] += count }
        for (kind, count) in result.skippedKinds { unknownKinds[kind, default: 0] += count }

        let expectedData = try JSONSerialization.data(withJSONObject: expectedObject)
        let expected = try JSONDecoder().decode([Item].self, from: expectedData)
        if expected != result.items {
            let difference = firstDifference(expected: expected, actual: result.items)
            print("case \(number) (\(about)): DIFFERENT - \(difference)")
            print("cases passed: \(passed) of \(journals.count), stopped at case \(number)")
            exit(1)
        }
        if let claimsObject = journal["claims"] {
            let claimsData = try JSONSerialization.data(withJSONObject: claimsObject)
            let expectedClaims = try JSONDecoder().decode([String: Claim].self, from: claimsData)
            let actualClaims = result.claims
            if expectedClaims != actualClaims {
                print("case \(number) (\(about)): claims DIFFERENT - expected \(expectedClaims), got \(actualClaims)")
                print("cases passed: \(passed) of \(journals.count), stopped at case \(number)")
                exit(1)
            }
        }
        if let messagesObject = journal["messages"] {
            guard let expectedObjects = messagesObject as? [[String: Any]] else {
                print("case \(number) (\(about)): messages is not an array of objects")
                print("cases passed: \(passed) of \(journals.count), stopped at case \(number)")
                exit(1)
            }
            let messagesData = try JSONSerialization.data(withJSONObject: expectedObjects)
            let expectedMessages = try JSONDecoder().decode([ExpectedMessage].self, from: messagesData)
            let actualMessages = reader.all.map {
                ExpectedMessage(id: $0.id, text: $0.text, re: ($0.re ?? "").isEmpty ? nil : $0.re,
                                edited: $0.edited, reactions: $0.reactions)
            }
            messageCases += 1
            messagesCompared += expectedMessages.count
            if expectedMessages.map(\.key) != actualMessages.map(\.key) {
                print("case \(number) (\(about)): messages DIFFERENT")
                print("expected: \(expectedMessages.map(\.key))")
                print("got: \(actualMessages.map(\.key))")
                print("cases passed: \(passed) of \(journals.count), stopped at case \(number)")
                exit(1)
            }
        }
        passed += 1
        print("case \(number): same")
    } catch {
        print("case \(number) (\(about)): error \(error)")
        print("cases passed: \(passed) of \(journals.count), stopped at case \(number)")
        exit(1)
    }
}

print("")
print("cases passed: \(passed) of \(journals.count)")
print("messages compared: \(messagesCompared) in \(messageCases) cases")
print("claims compared: \(claimsCompared) in \(claimCases) cases")
let actionText = unknownActions.keys.sorted().map { "\($0) \(unknownActions[$0] ?? 0)" }.joined(separator: ", ")
print("unknown actions skipped: \(actionText.isEmpty ? "none" : actionText)")
let kindText = unknownKinds.keys.sorted().map { "\($0) \(unknownKinds[$0] ?? 0)" }.joined(separator: ", ")
print("unknown kinds skipped: \(kindText.isEmpty ? "none" : kindText)")

// Unknown fields (`from`, `was`, `text`, `say`, `emoji`) and unknown actions stay out of the list.
do {
    let rowText = """
    [
     {"id":"a0000000-0000-4000-8000-000000000001","name":"milk","done":false,"action":"add","source":"chat","from":["line-1"],"was":"milk","text":"Milk","say":true},
     {"id":"a0000000-0000-4000-8000-000000000002","name":"coffee","done":false,"action":"claim","source":"manual","who":"a"},
     {"id":"a0000000-0000-4000-8000-000000000003","name":"hello there","done":false,"action":"say","source":"chat"},
     {"id":"a0000000-0000-4000-8000-000000000004","name":"bread","done":false,"action":"react","source":"chat"},
     {"id":"a0000000-0000-4000-8000-000000000005","name":"eggs","done":false,"action":"teleport","source":"manual"}
    ]
    """
    let rows = try JSONDecoder().decode([OpRow].self, from: Data(rowText.utf8))
    var engine = ReplayEngine()
    engine.apply(GroceryOp(kind: "list", rows: rows), actor: "a")
    let items = engine.result().items
    let names = items.map { $0.name }
    let skipped = engine.result().skippedActions.keys.sorted().joined(separator: ", ")
    let encoded = items.first.flatMap { try? JSONEncoder().encode($0) }.flatMap { String(data: $0, encoding: .utf8) } ?? ""
    print("")
    print("self-check: list from rows with unknown fields and actions = \(names.joined(separator: ", "))")
    print("self-check: item written to the list = \(encoded)")
    print("self-check: unknown actions skipped = \(skipped)")
    guard names == ["milk"], skipped == "react, say, teleport",
          !encoded.contains("from"), !encoded.contains("was"), !encoded.contains("text") else {
        print("self-check failed")
        exit(1)
    }
} catch {
    print("self-check error: \(error)")
    exit(1)
}

// A stock row reads `place` first; a stock item writes both `room` and `place`.
do {
    let rowText = "{\"id\":\"b0000000-0000-4000-8000-000000000001\",\"name\":\"soap\",\"room\":\"bathroom\",\"place\":\"kitchen\",\"level\":\"have\"}"
    let row = try JSONDecoder().decode(OpStock.self, from: Data(rowText.utf8))
    let oldText = "{\"id\":\"b0000000-0000-4000-8000-000000000002\",\"name\":\"soap\",\"room\":\"kitchen\",\"level\":\"have\"}"
    let old = try JSONDecoder().decode(OpStock.self, from: Data(oldText.utf8))
    let encoded = try JSONEncoder().encode(OpStock(id: "b0000000-0000-4000-8000-000000000003",
                                                  name: "soap", room: "self-care", level: "have"))
    let encodedText = String(data: encoded, encoding: .utf8) ?? ""
    print("self-check: stock row with room bathroom and place kitchen reads \(row.room)")
    print("self-check: stock row with only room reads \(old.room)")
    print("self-check: stock row written = \(encodedText)")
    guard row.room == "kitchen", old.room == "kitchen",
          encodedText.contains("\"room\":\"bathroom\""), encodedText.contains("\"place\":\"self-care\"") else {
        print("stock self-check failed")
        exit(1)
    }
} catch {
    print("stock self-check error: \(error)")
    exit(1)
}

func opsFromJSON(_ text: String) throws -> [GroceryOp] {
    try JSONDecoder().decode([GroceryOp].self, from: Data(text.utf8))
}

// Review 1: history keeps fields and changes this app does not know yet.
do {
    let changesText = """
    [
     {"seq":1,"actor":"a","payload":{"kind":"list","id":"c0000000-0000-4000-8000-000000000001","time":1,"rows":[{"id":"i1","name":"milk","done":false,"action":"add","say":true,"text":"Milk","from":["line-1"],"was":"old-id","emoji":"🥛"}],"future":{"a":[1,2]}}},
     {"seq":2,"actor":"a","payload":{"kind":"list","id":"c0000000-0000-4000-8000-000000000002","time":2,"rows":"not-a-list","extra":{"deep":[1,2]}}},
     {"seq":3,"actor":"b","payload":{"kind":"list","id":"c0000000-0000-4000-8000-000000000003","time":3,"rows":[{"id":"i2","name":"eggs","done":false,"action":"add"}]}}
    ]
    """
    let changes = try JSONSerialization.jsonObject(with: Data(changesText.utf8)) as? [[String: Any]] ?? []
    let (merged, remote) = JournalMerge.applyChanges(changes, to: CacheFile())
    let saved = try JSONEncoder().encode(merged)
    let again = try JSONDecoder().decode(CacheFile.self, from: saved)
    let first = again.journal.first
    let fields = first?.payload.fields
    let row = fields?["rows"]?.arrayValue?.first?.fields
    let kept = row?["emoji"]?.stringValue == "\u{1f95b}" && row?["text"]?.stringValue == "Milk" &&
        row?["from"] != nil && row?["was"]?.stringValue == "old-id" && fields?["future"] != nil
    let unreadable = again.journal.count == 3 && again.journal[1].op == nil && again.journal[1].jsonObject["extra"] != nil
    let names = ListReplay.replay(again).items.map { $0.name }
    print("self-check: history keeps unknown fields = \(kept), keeps undecodable change = \(unreadable), replay = \(names.joined(separator: ", "))")
    guard remote, kept, unreadable, names == ["eggs", "milk"] else {
        print("history self-check failed")
        exit(1)
    }
} catch {
    print("history self-check error: \(error)")
    exit(1)
}

// Review 2: a bought message stays out of home and sales, and undo brings the item back.
do {
    let ops = try opsFromJSON("""
    [
     {"kind":"list","id":"op-b1","time":1,"rows":[{"id":"h1","name":"hello there","done":true,"action":"add","say":true},{"id":"m1","name":"milk","done":true,"action":"add"}]},
     {"kind":"buy","id":"trip-b1","time":2,"rows":[{"id":"h1","name":"hello there","done":true},{"id":"m1","name":"milk","done":true}]},
     {"kind":"undo","id":"op-b3","time":3,"trip":"trip-b1"}
    ]
    """)
    var engine = ReplayEngine()
    engine.apply(ops[0], actor: "a")
    engine.apply(ops[1], actor: "a")
    let afterBuy = engine.result()
    let stockNames = afterBuy.stock.values.map { $0.name }.sorted()
    let messageOut = afterBuy.items.isEmpty && stockNames == ["milk"] && afterBuy.sales.count == 1
    engine.apply(ops[2], actor: "a")
    let afterUndo = engine.result()
    let back = afterUndo.items.map { $0.name }.sorted()
    print("self-check: bought message out of home = \(messageOut), stock = \(stockNames.joined(separator: ", ")), undo items = \(back.joined(separator: ", "))")
    guard messageOut, afterUndo.stock.isEmpty, afterUndo.sales.isEmpty, back == ["hello there", "milk"] else {
        print("message buy self-check failed")
        exit(1)
    }
} catch {
    print("message buy self-check error: \(error)")
    exit(1)
}

// Review 3: undoing two purchases of the same thing keeps the earlier token.
do {
    let ops = try opsFromJSON("""
    [
     {"kind":"list","id":"op-c1","time":1,"rows":[{"id":"m1","name":"milk","done":true,"action":"add"}]},
     {"kind":"buy","id":"t1","time":2,"rows":[{"id":"m1","name":"milk","done":true}]},
     {"kind":"list","id":"op-c3","time":3,"rows":[{"id":"m2","name":"milk","done":true,"action":"add"}]},
     {"kind":"buy","id":"t2","time":4,"rows":[{"id":"m2","name":"milk","done":true}]},
     {"kind":"undo","id":"op-c5","time":5,"trip":"t2"},
     {"kind":"undo","id":"op-c6","time":6,"trip":"t1"}
    ]
    """)
    var engine = ReplayEngine()
    for op in ops[0...3] { engine.apply(op, actor: "a") }
    let bought = engine.result()
    engine.apply(ops[4], actor: "a")
    let oneUndone = engine.result()
    let keptAfterSecondUndo = oneUndone.stock.count == 1 && oneUndone.stock.values.first?.name == "milk"
    engine.apply(ops[5], actor: "a")
    let bothUndone = engine.result()
    print("self-check: two purchases undone leave stock \(bothUndone.stock.count), after second undo stock \(oneUndone.stock.count), sales \(bothUndone.sales.count)")
    guard bought.stock.count == 1, keptAfterSecondUndo, bothUndone.stock.isEmpty,
          bothUndone.sales.isEmpty, bothUndone.items.count == 2 else {
        print("double purchase undo self-check failed")
        exit(1)
    }
} catch {
    print("double purchase undo self-check error: \(error)")
    exit(1)
}

// Review 4: `copied` ends on a level change, and a copied sale counts outside an import.
do {
    let ops = try opsFromJSON("""
    [
     {"kind":"import","id":"op-d1","time":1,"rows":[],"stock":[{"id":"s1","name":"soap","room":"bathroom","place":"bathroom","level":"have"},{"id":"s2","name":"brush","room":"bathroom","place":"bathroom","level":"have"}],"sales":[]},
     {"kind":"list","id":"op-d2","time":2,"rows":[],"sales":[{"stock":"s1","row":"r1","time":10,"trip":"t1"}]},
     {"kind":"list","id":"op-d3","time":3,"rows":[],"stock":[{"id":"s3","name":"razor","room":"bathroom","place":"bathroom","level":"have","copied":true}],"sales":[{"stock":"s1","row":"r2","time":11,"trip":"t2","copied":true}]},
     {"kind":"stock","id":"op-d4","time":4,"stock":"s1","patch":{"level":"low"}}
    ]
    """)
    var engine = ReplayEngine()
    for op in ops { engine.apply(op, actor: "a") }
    let result = engine.result()
    let saleRow = try JSONDecoder().decode(OpSale.self, from: Data("{\"stock\":\"s1\",\"row\":\"r\",\"time\":1,\"trip\":\"t\",\"copied\":true}".utf8))
    let stockText = result.copiedStock.sorted().joined(separator: ", ")
    let salesText = result.copiedSales.sorted().joined(separator: ", ")
    print("self-check: copied stock = \(stockText), copied sales = \(salesText), sale copied field = \(saleRow.copied == true)")
    guard result.copiedStock == Set(["s2", "s3"]), result.copiedSales == Set(["t2:s1"]), saleRow.copied == true else {
        print("copied self-check failed")
        exit(1)
    }
} catch {
    print("copied self-check error: \(error)")
    exit(1)
}

// Review 5: buy and a guessed stock room go through `learned`.
do {
    let ops = try opsFromJSON("""
    [
     {"kind":"list","id":"op-e1","time":1,"rows":[],"stock":[{"id":"g1","name":"gizmo","room":"kitchen","place":"kitchen","level":"have"},{"id":"p1","name":"milk powder","room":"kitchen","place":"kitchen","level":"have"}]},
     {"kind":"stock","id":"op-e2","time":2,"stock":"g1","patch":{"room":"bathroom"}},
     {"kind":"stock","id":"op-e3","time":3,"stock":"p1","patch":{"room":"cleaning"}},
     {"kind":"stock","id":"op-e4","time":4,"stock":"g1"},
     {"kind":"stock","id":"op-e5","time":5,"stock":"p1"},
     {"kind":"list","id":"op-e6","time":6,"rows":[{"id":"i1","name":"gizmo","done":true,"action":"add"}]},
     {"kind":"buy","id":"trip-e1","time":7,"rows":[{"id":"i1","name":"gizmo","done":true}]},
     {"kind":"list","id":"op-e7","time":8,"rows":[],"stock":[{"id":"p2","name":"milk powder","room":"kitchen","level":"have"}]}
    ]
    """)
    var engine = ReplayEngine()
    for op in ops { engine.apply(op, actor: "a") }
    let result = engine.result()
    let boughtRoom = result.stock["i1"]?.room ?? "none"
    let guessedRoom = result.stock["p2"]?.room ?? "none"
    print("self-check: learned room on buy = \(boughtRoom), learned room on guessed stock row = \(guessedRoom)")
    guard boughtRoom == "bathroom", guessedRoom == "cleaning" else {
        print("learned self-check failed")
        exit(1)
    }
} catch {
    print("learned self-check error: \(error)")
    exit(1)
}

// Claims from members who left do not count; guest claims stay. Authors come from who added each item.
do {
    let changesText = """
    [
     {"seq":1,"actor":"a","payload":{"kind":"list","id":"k1","time":1,"rows":[{"id":"m1","name":"milk","done":false,"action":"add"}]}},
     {"seq":2,"actor":"b","payload":{"kind":"list","id":"k2","time":2,"rows":[{"id":"m2","name":"bread","done":false,"action":"add"}]}},
     {"seq":3,"actor":"b","payload":{"kind":"list","id":"k3","time":3,"rows":[{"id":"m1","name":"milk","done":false,"action":"claim"}]}},
     {"seq":4,"actor":"00000000-0000-0000-0000-000000000000","payload":{"kind":"list","id":"k4","time":4,"guest":{"id":"g1","name":"leo"},"rows":[{"id":"m2","name":"bread","done":false,"action":"claim"}]}}
    ]
    """
    let changes = try JSONSerialization.jsonObject(with: Data(changesText.utf8)) as? [[String: Any]] ?? []
    let (cache, _) = JournalMerge.applyChanges(changes, to: CacheFile())
    let all = ListReplay.replay(cache)
    let afterLeft = ListReplay.replay(cache, members: Set(["a"]))
    let authors = ListReplay.authors(cache)
    let memberGone = afterLeft.claims["m1"] == nil && afterLeft.claims["m2"]?.name == "leo"
    let authorOk = authors["m1"] == "a" && authors["m2"] == "b"
    print("self-check: claims \(all.claims.count), after member left \(afterLeft.claims.count), authors \(authors.count)")
    guard all.claims.count == 2, memberGone, authorOk else {
        print("claims filter self-check failed")
        exit(1)
    }
} catch {
    print("claims filter self-check error: \(error)")
    exit(1)
}

// A claim or unclaim not sent yet counts for the signed-in member before the server returns it.
do {
    let ackedText = """
    [{"seq":1,"actor":"me","payload":{"kind":"list","id":"p1","time":1,"rows":[{"id":"m1","name":"milk","done":false,"action":"add"}]}}]
    """
    let acked = try JSONSerialization.jsonObject(with: Data(ackedText.utf8)) as? [[String: Any]] ?? []
    let (base, _) = JournalMerge.applyChanges(acked, to: CacheFile())
    var claimed = base
    claimed.journal.append(JournalEntry(seq: nil, actor: nil, payload: GroceryOp(kind: "list", rows: [OpRow(id: "m1", name: "milk", done: false, action: "claim", source: "manual")])))
    let before = ListReplay.replay(claimed, members: Set(["me"]), pendingActor: "me")
    let anonymous = ListReplay.replay(claimed, members: Set(["me"]))
    var released = claimed
    released.journal.append(JournalEntry(seq: nil, actor: nil, payload: GroceryOp(kind: "list", rows: [OpRow(id: "m1", name: "milk", done: false, action: "unclaim", source: "manual")])))
    let after = ListReplay.replay(released, members: Set(["me"]), pendingActor: "me")
    let ok = before.claims["m1"] == Claim(member: "me") && anonymous.claims.isEmpty && after.claims["m1"] == nil
    print("self-check: pending claim = \(before.claims["m1"]?.member ?? "none"), without actor = \(anonymous.claims.count), after pending unclaim = \(after.claims.count)")
    guard ok else {
        print("pending claim self-check failed")
        exit(1)
    }
} catch {
    print("pending claim self-check error: \(error)")
    exit(1)
}
