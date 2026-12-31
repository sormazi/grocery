import Foundation

func md(_ text: String) -> String {
    text.replacingOccurrences(of: "|", with: "\\|").replacingOccurrences(of: "\n", with: " ")
}

func fmtItem(_ item: Item?) -> String {
    guard let item else { return "none" }
    return "\(item.name)\(item.done ? " [x]" : " [ ]")"
}

func diffText(expected: [Item], actual: [Item]) -> String {
    var parts: [String] = []
    let count = max(expected.count, actual.count)
    var index = 0
    while index < count {
        let want: Item? = index < expected.count ? expected[index] : nil
        let got: Item? = index < actual.count ? actual[index] : nil
        if want != got {
            var piece = "position \(index + 1): expected \(fmtItem(want)), got \(fmtItem(got))"
            if let want, let got {
                if want.id == got.id {
                    var reasons: [String] = []
                    if want.name != got.name { reasons.append("name differs") }
                    if want.done != got.done { reasons.append("done differs") }
                    piece += reasons.isEmpty ? " (order differs)" : " (same id, \(reasons.joined(separator: ", ")))"
                } else {
                    piece += " (id expected \(want.id), got \(got.id))"
                }
            }
            parts.append(piece)
            if parts.count >= 4 { break }
        }
        index += 1
    }
    return parts.isEmpty ? "order differs" : parts.joined(separator: "; ")
}

func opFromPayload(_ object: Any) throws -> GroceryOp {
    let data = try JSONSerialization.data(withJSONObject: object)
    return try JSONDecoder().decode(GroceryOp.self, from: data)
}

guard CommandLine.arguments.count > 1 else {
    print("usage: replay <journals.json>")
    exit(1)
}

let path = CommandLine.arguments[1]
let rawData: Data
do {
    rawData = try Data(contentsOf: URL(fileURLWithPath: path))
} catch {
    print("cannot read \(path): \(error)")
    exit(1)
}

var journals: [[String: Any]] = []
if let parsed = try? JSONSerialization.jsonObject(with: rawData),
   let array = parsed as? [[String: Any]] {
    journals = array
} else {
    print("journals file is not a JSON array of objects")
    exit(1)
}

print("### Journals replay (iOS Models.swift + Replay.swift)")
print("")
print("File: `supabase/tests/journals.json` from `main` (\(journals.count) cases). Each case is replayed with `ReplayEngine` in file order; the result is compared with the expected open list: ids, names, done and order.")
print("")
print("| Case | About | Same or different | What differs |")
print("| --- | --- | --- | --- |")

var sameCount = 0
var differentCount = 0
for (index, journal) in journals.enumerated() {
    let about = (journal["about"] as? String) ?? ""
    let opsRaw = (journal["ops"] as? [[String: Any]]) ?? []
    let itemsRaw = (journal["items"] as? [[String: Any]]) ?? []
    do {
        var engine = ReplayEngine()
        for entry in opsRaw {
            let payloadObject: Any = entry["payload"] ?? entry
            let op = try opFromPayload(payloadObject)
            let actor = entry["actor"] as? String
            engine.apply(op, actor: actor)
        }
        let actual = engine.result().items
        let expectedData = try JSONSerialization.data(withJSONObject: itemsRaw)
        let expected = try JSONDecoder().decode([Item].self, from: expectedData)
        let same = expected == actual
        if same {
            sameCount += 1
            print("| \(index + 1) | \(md(about)) | same | |")
        } else {
            differentCount += 1
            print("| \(index + 1) | \(md(about)) | different | \(md(diffText(expected: expected, actual: actual))) |")
        }
    } catch {
        differentCount += 1
        print("| \(index + 1) | \(md(about)) | error | \(md("\(error)")) |")
    }
}

print("")
print("Summary: \(sameCount) same, \(differentCount) different, of \(journals.count).")
print("")
print("### Unknown fields and actions")
print("")

let unknownRowsText = """
[
 {"id":"a0000000-0000-4000-8000-000000000001","name":"milk","done":false,"action":"add","source":"chat","from":["line-1"]},
 {"id":"a0000000-0000-4000-8000-000000000002","name":"coffee","done":false,"action":"claim","source":"manual","who":"a"},
 {"id":"a0000000-0000-4000-8000-000000000003","name":"hello there","done":false,"action":"say","source":"chat"},
 {"id":"a0000000-0000-4000-8000-000000000004","name":"bread","done":false,"action":"react","source":"chat"}
]
"""

do {
    let rowData = Data(unknownRowsText.utf8)
    let decodedRows = try JSONDecoder().decode([OpRow].self, from: rowData)
    var engine = ReplayEngine()
    engine.apply(GroceryOp(kind: "list", rows: decodedRows), actor: "a")
    let names = engine.result().items.map { $0.name }
    print("- `claim` row: \(names.contains("coffee") ? "shown as a grocery item" : "skipped")")
    print("- `say` row: \(names.contains("hello there") ? "shown as a grocery item" : "skipped")")
    print("- `react` row: \(names.contains("bread") ? "shown as a grocery item" : "skipped")")
    print("- `add` row with `from`: \(names.contains("milk") ? "shown as a grocery item (the `from` field is dropped)" : "skipped")")
    let firstRow = try JSONEncoder().encode(decodedRows[0])
    let firstRowText = String(data: firstRow, encoding: .utf8) ?? ""
    print("- what the iPhone keeps from a row: `\(firstRowText)`")

    let stockText = "{\"id\":\"b0000000-0000-4000-8000-000000000001\",\"name\":\"soap\",\"room\":\"bathroom\",\"place\":\"medicine\",\"level\":\"have\"}"
    let stockData = Data(stockText.utf8)
    let stockRow = try JSONDecoder().decode(OpStock.self, from: stockData)
    var home = ReplayEngine()
    home.apply(GroceryOp(kind: "import", stockRows: [stockRow]), actor: nil)
    let rooms = home.result().stock.values.map { "\($0.name): room=\($0.room)" }.sorted()
    print("- stock row with `room` and `place`: \(rooms.joined(separator: ", ")) (`place` is dropped; Android's old app uses `place` first when it is present)")
} catch {
    print("- unknown field check failed: \(error)")
}

print("")
print("### A change from the iPhone app, read back")
print("")

do {
    var ops: [GroceryOp] = []
    let milkId = "c0000000-0000-4000-8000-000000000001"
    let eggsId = "c0000000-0000-4000-8000-000000000002"
    let breadId = "c0000000-0000-4000-8000-000000000003"
    let soapId = "c0000000-0000-4000-8000-000000000004"
    ops.append(GroceryOp(kind: "list", id: "op-1", time: 1, rows: [
        OpRow(id: milkId, name: "milk", done: false, action: "add", source: "typed"),
        OpRow(id: eggsId, name: "2 eggs", done: false, action: "add", source: "typed"),
        OpRow(id: breadId, name: "bread", done: false, action: "add", source: "chat")
    ]))
    ops.append(GroceryOp(kind: "list", id: "op-2", time: 2, rows: [
        OpRow(id: breadId, name: "sourdough bread", done: false, action: "edit", source: "manual")
    ]))
    ops.append(GroceryOp(kind: "list", id: "op-3", time: 3, rows: [
        OpRow(id: breadId, name: "sourdough bread", done: true, action: "check", source: "manual")
    ]))
    ops.append(GroceryOp(kind: "buy", id: "trip-1", time: 4, rows: [
        OpRow(id: breadId, name: "sourdough bread", done: true)
    ]))
    ops.append(GroceryOp(kind: "undo", id: "op-5", time: 5, trip: "trip-1"))
    ops.append(GroceryOp(kind: "import", id: "op-6", time: 6, stockRows: [
        OpStock(id: soapId, name: "soap", room: "bathroom", level: "have")
    ]))
    ops.append(GroceryOp(kind: "stock", id: "op-7", time: 7, stockId: soapId, patch: OpPatch(room: "kitchen", level: "low")))

    var engine = ReplayEngine()
    for op in ops {
        engine.apply(op, actor: "a")
    }
    let result = engine.result()
    print("- actions the iPhone writes: `add`, `edit`, `check`, `uncheck`, `delete`, `undo` (list), `buy`, `undo` (trip), `import`, `stock`")
    print("- the last public release (`Android/.../old/HouseLogTest8.kt`) handles each of these actions and ignores unknown fields")
    print("- the iPhone never writes `from`, `who` or `place`, so the old app reads its rows through the fields it knows")
    print("- replayed items after add, edit, check, buy, undo, import and stock patch: \(result.items.map { "\($0.name)\($0.done ? " [x]" : " [ ]")" }.joined(separator: ", "))")
    let stockText = result.stock.values.map { "\($0.name): room=\($0.room), level=\($0.level)" }.sorted().joined(separator: "; ")
    print("- replayed home items: \(stockText)")
    let encodedFirst = (try? JSONEncoder().encode(ops[0])).flatMap { String(data: $0, encoding: .utf8) } ?? ""
    print("- first encoded change: `\(encodedFirst)`")
    print("- not run here: the Kotlin `OldAppReplayTest` itself (this branch has no Android CI job)")
} catch {
    print("- iPhone change check failed: \(error)")
}
