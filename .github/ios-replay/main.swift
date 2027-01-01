import Foundation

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
var messagesSkipped = 0
var claimCases = 0
var claimsSkipped = 0
var unknownActions: [String: Int] = [:]
var unknownKinds: [String: Int] = [:]

for (index, journal) in journals.enumerated() {
    let about = journal["about"] as? String ?? "—"
    let number = index + 1

    if let messages = journal["messages"] as? [Any] {
        messageCases += 1
        messagesSkipped += messages.count
    }
    if let claims = journal["claims"] as? [Any] {
        claimCases += 1
        claimsSkipped += claims.count
    }

    guard let rawOps = journal["ops"] as? [[String: Any]],
          let expectedObject = journal["items"],
          JSONSerialization.isValidJSONObject(expectedObject) else {
        print("case \(number) (\(about)): cannot read ops or items")
        exit(1)
    }

    do {
        var engine = ReplayEngine()
        for entry in rawOps {
            let payload = entry["payload"] ?? [String: Any]()
            guard JSONSerialization.isValidJSONObject(payload) else {
                print("case \(number) (\(about)): change is not a JSON object")
                exit(1)
            }
            let data = try JSONSerialization.data(withJSONObject: payload)
            let op = try JSONDecoder().decode(GroceryOp.self, from: data)
            engine.apply(op, actor: entry["actor"] as? String)
        }
        let result = engine.result()
        for (action, count) in result.skippedActions { unknownActions[action, default: 0] += count }
        for (kind, count) in result.skippedKinds { unknownKinds[kind, default: 0] += count }

        let expectedData = try JSONSerialization.data(withJSONObject: expectedObject)
        let expected = try JSONDecoder().decode([Item].self, from: expectedData)
        if expected == result.items {
            passed += 1
            print("case \(number): same")
        } else {
            let difference = firstDifference(expected: expected, actual: result.items)
            print("case \(number) (\(about)): DIFFERENT - \(difference)")
            print("cases passed: \(passed) of \(journals.count), stopped at case \(number)")
            exit(1)
        }
    } catch {
        print("case \(number) (\(about)): error \(error)")
        print("cases passed: \(passed) of \(journals.count), stopped at case \(number)")
        exit(1)
    }
}

print("")
print("cases passed: \(passed) of \(journals.count)")
print("skipped messages: \(messagesSkipped) in \(messageCases) cases (later ticket; not compared)")
print("skipped claims: \(claimsSkipped) in \(claimCases) cases (later ticket; not compared)")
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
    guard names == ["milk"], skipped == "claim, react, say, teleport",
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
    let rowText = "{\"id\":\"b0000000-0000-4000-8000-000000000001\",\"name\":\"soap\",\"room\":\"bathroom\",\"place\":\"medicine\",\"level\":\"have\"}"
    let row = try JSONDecoder().decode(OpStock.self, from: Data(rowText.utf8))
    let oldText = "{\"id\":\"b0000000-0000-4000-8000-000000000002\",\"name\":\"soap\",\"room\":\"kitchen\",\"level\":\"have\"}"
    let old = try JSONDecoder().decode(OpStock.self, from: Data(oldText.utf8))
    let encoded = try JSONEncoder().encode(OpStock(id: "b0000000-0000-4000-8000-000000000003",
                                                  name: "soap", room: "self-care", level: "have"))
    let encodedText = String(data: encoded, encoding: .utf8) ?? ""
    print("self-check: stock row with room bathroom and place medicine reads \(row.room)")
    print("self-check: stock row with only room reads \(old.room)")
    print("self-check: stock row written = \(encodedText)")
    guard row.room == "medicine", old.room == "kitchen",
          encodedText.contains("\"room\":\"bathroom\""), encodedText.contains("\"place\":\"self-care\"") else {
        print("stock self-check failed")
        exit(1)
    }
} catch {
    print("stock self-check error: \(error)")
    exit(1)
}
