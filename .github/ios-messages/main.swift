import Foundation

var passed = 0
var failed = 0

func check(_ condition: Bool, _ name: String) {
    if condition {
        passed += 1
        print("ok: \(name)")
    } else {
        failed += 1
        print("FAIL: \(name)")
    }
}

func same<T: Equatable>(_ got: T, _ want: T, _ name: String) {
    if got == want {
        passed += 1
        print("ok: \(name)")
    } else {
        failed += 1
        print("FAIL: \(name)")
        print("  want: \(want)")
        print("  got:  \(got)")
    }
}

func opFromJSON(_ text: String) throws -> GroceryOp {
    try JSONDecoder().decode(GroceryOp.self, from: Data(text.utf8))
}

func summary(_ messages: [ChatMessage]) -> [String] {
    messages.map { message in
        let reactions = message.reactions.sorted { $0.key < $1.key }.map { "\($0.key)=\($0.value)" }.joined(separator: ",")
        return [message.id, message.text, message.re ?? "", String(message.edited), reactions,
                message.said ? "said" : "line", message.by ?? ""].joined(separator: "\u{1F}")
    }
}

let U1 = "10000000-0000-4000-8000-000000000001"
let U2 = "10000000-0000-4000-8000-000000000002"
let GUEST = "00000000-0000-0000-0000-000000000000"

// MARK: - Writing and reading back

do {
    same(withoutControls("a\u{0}b\r\nc\td\u{7}"), "ab\nc\td", "control characters go, line breaks and tabs stay")
    same(typed("  Ok, see you at 8! \n"), "Ok, see you at 8!", "typed trims the ends")
    same(typed(String(repeating: "a", count: 2_500)), String(repeating: "a", count: 2_000), "the limit is 2,000")
    same(typed(String(repeating: "a", count: 1_999) + "🎉"), String(repeating: "a", count: 1_999),
         "an emoji is not cut in half at the limit")
    same(typed(String(repeating: "a", count: 1_998) + "🎉b"), String(repeating: "a", count: 1_998) + "🎉",
         "text up to the limit keeps the whole emoji")
    let family = "👨‍👩‍👧‍👦"
    same(typed(String(repeating: "a", count: 1_989) + family), String(repeating: "a", count: 1_989) + family,
         "a family emoji fits exactly at the 2,000 limit")
    same(typed(String(repeating: "a", count: 1_990) + family), String(repeating: "a", count: 1_990),
         "a family emoji is not cut in half")
    same(typed(String(repeating: "a", count: 1_989) + family + "b"), String(repeating: "a", count: 1_989) + family,
         "words after the limit are cut")
    check(saying(id: "empty", text: " \n\u{0} ") == nil, "nothing typed is no message")

    let text = "Ok, see you at 8!\n\tBring ICE"
    guard let add = saying(id: "m1", text: "  \(text) \n", re: "m0", time: 100) else {
        print("could not build a message")
        exit(1)
    }
    let row = add.rows?.first
    same(row?.name, "ok, see you at 8! bring ice", "the name is the normalized text")
    same(row?.text, text, "the words keep capitals, commas, line breaks and tabs")
    same(row?.re, "m0", "a reply carries the message it answers")
    same(row?.done, false, "a message is not done")
    same(row?.say, true, "a message row carries say")
    same(row?.action, "add", "a message row is an add")
    same(row?.source, "typed", "a message row is typed")

    var cache = CacheFile()
    cache.record(add, actor: U1)
    let read = conversation(cache, me: U1)
    same(read.count, 1, "one message is read back")
    same(read.first?.text, text, "the words are read back exactly")
    same(read.first?.re, "m0", "the reply is read back")
    same(read.first?.by, U1, "this phone's unsent message has its author")
    same(read.first?.seq, nil, "this phone's unsent message has no seq")
    same(read.first?.said, true, "the message is marked as said")

    let saved = try JSONEncoder().encode(cache)
    let loaded = try JSONDecoder().decode(CacheFile.self, from: saved)
    same(conversation(loaded, me: U1).map(\.text), [text], "the journal keeps the words and the reply")

    let nul = saying(id: "mN", text: "Hi\u{0} there", time: 101)
    same(nul?.rows?.first?.text, "Hi there", "a NUL character is removed")
    same(nul?.rows?.first?.name, "hi there", "the name has no NUL character")

    let base = ChatMessage(id: "m1", text: "ok", said: true, by: U1, seq: 1, time: 1)
    check(editing(base, text: " ok ") == nil, "spaces around the same words are no edit")
    check(editing(base, text: " \n ") == nil, "empty text is no edit")
    guard let capitalEdit = editing(base, text: "OK", time: 102) else {
        print("could not edit capitals")
        exit(1)
    }
    let editRow = capitalEdit.rows?.first
    same(editRow?.text, "OK", "an edit keeps capitals")
    same(editRow?.name, "ok", "an edit carries the normalized name")
    same(editRow?.action, "edit", "an edit is an edit row")
    same(editRow?.say, true, "an edit carries say")
    let delete = deleting(base, time: 103)
    guard let react = reacting(base, emoji: "👍", time: 104) else {
        print("could not build react")
        exit(1)
    }
    same(delete.rows?.first?.say, true, "a delete carries say")
    same(delete.rows?.first?.action, "delete", "a delete is a delete row")
    same(react.rows?.first?.say, true, "a reaction carries say")
    same(react.rows?.first?.action, "react", "a reaction is a react row")
    same(react.rows?.first?.emoji, "👍", "a reaction carries its emoji")
    same(react.rows?.first?.name, "reaction", "a reaction carries the fixed name")
    check(reacting(base, emoji: String(repeating: "x", count: 33)) == nil, "a reaction longer than 32 is not written")

    var edited = cache
    edited.record(capitalEdit, actor: U1)
    let afterCapitalEdit = conversation(edited, me: U1)
    same(afterCapitalEdit.first?.text, "OK", "an edit of capitals only is read")
    same(afterCapitalEdit.first?.edited, true, "an edit of capitals only shows edited")

    let oldEdit = try opFromJSON("""
    {"kind":"list","id":"e2","time":105,"rows":[
      {"id":"m2","name":"hello all","action":"edit","say":true,"source":"typed"}
    ]}
    """)
    let c2 = Conversation(me: U1)
    c2.apply(saying(id: "m2", text: "Hello", time: 1)!, actor: U1, seq: 1, at: nil)
    c2.apply(oldEdit, actor: U2, seq: 2, at: nil)
    same(c2.all.first?.text, "hello all", "an edit without text shows its name")
    same(c2.all.first?.edited, true, "an edit without text marks edited")
} catch {
    print("writing test error: \(error)")
    exit(1)
}

// MARK: - Replies, reactions, restored messages and plans

do {
    let conversationReader = Conversation(me: U1)
    let original = saying(id: "m1", text: "Where are you?", time: 1)!
    conversationReader.apply(original, actor: U2, seq: 1, at: nil)
    let reply = saying(id: "m2", text: "On my way", re: "m1", time: 2)!
    conversationReader.apply(reply, actor: U1, seq: 2, at: nil)
    same(quote(for: conversationReader.all[1], in: conversationReader.all),
         MessageQuote(author: U2, text: "Where are you?", missing: false), "a reply reads its quote")
    conversationReader.apply(deleting(conversationReader.all[0], time: 3), actor: U2, seq: 3, at: nil)
    let afterDelete = conversationReader.all
    same(afterDelete.map(\.id), ["m2"], "a deleted message leaves the conversation")
    same(afterDelete.first?.re, "m1", "a reply keeps the id of a deleted message")
    same(quote(for: afterDelete[0], in: afterDelete),
         MessageQuote(author: nil, text: "message deleted", missing: true), "a reply to a deleted message reads message deleted")

    let reactConversation = Conversation(me: U1)
    let party = saying(id: "p1", text: "Party?", time: 1)!
    reactConversation.apply(party, actor: U1, seq: 1, at: nil)
    let partyMessage = reactConversation.all[0]
    reactConversation.apply(reacting(partyMessage, emoji: "👍")!, actor: U2, seq: 2, at: nil)
    reactConversation.apply(reacting(partyMessage, emoji: "❤️")!, actor: U2, seq: 3, at: nil)
    reactConversation.apply(reacting(partyMessage, emoji: "🎉")!, actor: U1, seq: 4, at: nil)
    same(reactConversation.all[0].reactions, [U2: "❤️", U1: "🎉"], "the last reaction of each person counts")
    reactConversation.apply(reacting(partyMessage, emoji: "")!, actor: U1, seq: 5, at: nil)
    same(reactConversation.all[0].reactions, [U2: "❤️"], "an empty reaction takes it back")
    reactConversation.apply(reacting(partyMessage, emoji: "👎")!, actor: GUEST, seq: 6, at: nil)
    same(reactConversation.all[0].reactions, [U2: "❤️"], "a reaction by a browser guest is skipped")
    let long = String(repeating: "x", count: 33)
    let longRow = OpRow(id: "p1", name: "reaction", action: "react", source: "typed", say: true, emoji: long)
    reactConversation.apply(GroceryOp(kind: "list", time: 7, rows: [longRow]), actor: U2, seq: 7, at: nil)
    same(reactConversation.all[0].reactions, [U2: "❤️"], "a reaction longer than 32 is skipped when read")
    reactConversation.apply(deleting(partyMessage, time: 8), actor: U1, seq: 8, at: nil)
    reactConversation.apply(reacting(partyMessage, emoji: "👍")!, actor: U2, seq: 9, at: nil)
    same(reactConversation.all.isEmpty, true, "a reaction to a deleted or unknown message changes nothing")

    let restoredOp = try opFromJSON("""
    {"kind":"list","id":"r-op","time":100,"rows":[
      {"id":"r1","name":"old words","text":"Old Words","say":true,"action":"add","source":"restore","at":500}
    ]}
    """)
    let restored = Conversation(me: "owner")
    restored.apply(restoredOp, actor: U2, seq: 5, at: nil)
    let restoredMessage = restored.all[0]
    same(restoredMessage.text, "Old Words", "a restored message shows its words")
    same(restoredMessage.by, nil, "a restored message has no author")
    same(restoredMessage.time, 500, "a restored message shows its own time")
    same(unread(restored.all, me: "owner", seen: 0).isEmpty, true, "a restored message is not unread")
    same(canEditMessage(restoredMessage, me: "owner"), false, "nobody can edit a restored message")
    same(canDeleteMessage(restoredMessage, me: "owner", ownerId: "owner"), true, "the owner can delete a restored message")
    same(canDeleteMessage(restoredMessage, me: U2, ownerId: "owner"), false, "a member cannot delete a restored message")

    let planOp = try opFromJSON("""
    {"kind":"list","id":"plan-op","time":100,"rows":[
      {"id":"plan1","name":"tacos for 5, friday 7 pm. who's getting what?","text":"tacos for 5, friday 7 pm. who's getting what?",
       "say":true,"action":"add","source":"typed",
       "plan":{"what":"tacos","for":5,"at":1767398400000}}
    ]}
    """)
    let planEdit = try opFromJSON("""
    {"kind":"list","id":"plan-edit","time":101,"rows":[
      {"id":"plan1","name":"tacos for 5, friday 7 pm. who's getting what?","text":"tacos for 5, friday 7 pm. who's getting what?",
       "say":true,"action":"edit","source":"typed",
       "plan":{"what":"tacos","for":6,"at":1767398400000}}
    ]}
    """)
    let planConversation = Conversation(me: U1)
    planConversation.apply(planOp, actor: U1, seq: 1, at: nil)
    planConversation.apply(planEdit, actor: U1, seq: 2, at: nil)
    same(planConversation.all.first?.text, "tacos for 5, friday 7 pm. who's getting what?",
         "a plan message shows its text")
    same(planConversation.all.first?.edited, false, "an edit that changes only the plan is no edit")
} catch {
    print("reply test error: \(error)")
    exit(1)
}

// MARK: - Order, time, unread and seen

do {
    let second = OpRow(id: "two", name: "second", done: false, action: "add", source: "typed", say: true, text: "Second")
    let first = OpRow(id: "one", name: "first", done: false, action: "add", source: "typed", say: true, text: "First")
    let twoRows = GroceryOp(kind: "list", id: "two-rows", time: 1, rows: [second, first])
    let c = Conversation(me: U1)
    c.apply(twoRows, actor: U1, seq: 1, at: nil)
    same(c.all.map(\.text), ["First", "Second"], "rows in one change are read from last to first")

    var cache = CacheFile()
    cache.journal.append(JournalEntry(seq: 2, actor: U2, payload: saying(id: "s2", text: "Server", time: 2)!))
    cache.journal.append(JournalEntry(seq: nil, actor: U1, payload: saying(id: "p1", text: "Local", time: 1)!))
    same(conversation(cache, me: U1).map(\.id), ["s2", "p1"], "this phone's unsent changes come last")

    let pendingActor = Conversation(me: U1)
    pendingActor.apply(saying(id: "p2", text: "Mine", time: 1)!, actor: nil, seq: nil, at: nil)
    same(pendingActor.all.first?.by, U1, "an unsent message without an actor belongs to this phone")

    let day: Int64 = 86_400_000
    let now = 20_000 * day
    var timeCache = CacheFile()
    let ahead = saying(id: "ahead", text: "ahead", time: now + 4 * day)!
    let offline = saying(id: "offline", text: "offline", time: now - 3 * day)!
    let today = saying(id: "today", text: "today", time: now - 5)!
    let oldServer = saying(id: "old server", text: "old server", time: now + 4 * day)!
    timeCache.journal = [
        JournalEntry(seq: 1, actor: U2, payload: ahead, at: now - 2 * day),
        JournalEntry(seq: 2, actor: U1, payload: offline, at: now - day),
        JournalEntry(seq: 3, actor: U1, payload: today, at: now),
        JournalEntry(seq: 4, actor: U2, payload: oldServer, at: nil),
    ]
    let timed = conversation(timeCache, me: U1)
    same(timed.map { $0.shownTime(now: now) }, [now - 2 * day, now - 3 * day, now - 5, nil],
         "the time shown is the earlier of time and the server's at")
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(secondsFromGMT: 0)!
    let days = dayHeadings(timed, now: now, calendar: calendar).map { date in
        date.map { Int64($0.timeIntervalSince1970 / 86_400) }
    }
    same(days, [19_998, 19_998, 19_999, 19_999], "a day heading never goes back and a hidden time does not move it")
    same(unread(timed, me: U1, seen: 3).map(\.text), ["old server"], "unread counts others after the last seen seq")
    same(unread(timed, me: U1, seen: 0).map(\.text), ["ahead", "old server"], "unread does not count this phone's messages")

    let changesText = """
    [{"seq":7,"actor":"\(U2)","at":\(now - day),"payload":{
       "kind":"list","id":"at-op","time":\(now + 4 * day),"rows":[
         {"id":"at-m","name":"at","text":"At","say":true,"action":"add","source":"typed","done":false}
       ]}}]
    """
    let changes = try JSONSerialization.jsonObject(with: Data(changesText.utf8)) as? [[String: Any]] ?? []
    let (withAt, _) = JournalMerge.applyChanges(changes, to: CacheFile())
    same(withAt.journal.first?.at, now - day, "the journal keeps the server's at")
    same(conversation(withAt, me: U1).first?.time, now - day, "a message uses the server's at when it is earlier")

    let waiting = ChatMessage(id: "d1", text: "x", said: true, by: U1, seq: nil, time: 0)
    let sent = ChatMessage(id: "d2", text: "x", said: true, by: U1, seq: 3, time: 0)
    same(deliveryState(waiting, seenSeq: 5), "waiting to send", "an unsent message waits to send")
    same(deliveryState(sent, seenSeq: nil), "sent", "a sent message is sent without a seen seq")
    same(deliveryState(sent, seenSeq: 2), "sent", "a message after the seen seq is sent")
    same(deliveryState(sent, seenSeq: 3), "seen", "a message up to the seen seq is seen")
    same(deliveryState(sent, seenSeq: 4), "seen", "a message before the seen seq is seen")
    let seenAnswer: [String: Any] = ["sharing": true, "others": [
        ["id": U2, "seq": 7, "sharing": true],
        ["id": "u3", "seq": 9, "sharing": false],
        ["id": "u4", "seq": 4, "sharing": true],
    ]]
    check(Seen(answer: seenAnswer)?.byAll == 4, "seen by all ignores people who do not share")
    check(Seen(answer: [:]) == nil, "an empty seen answer means the list is gone")
    check(Seen(answer: ["sharing": false])?.sharing == false, "someone who stops sharing tells nobody")

    let savedCache = try JSONEncoder().encode(withAt)
    let savedText = String(data: savedCache, encoding: .utf8) ?? ""
    check(!savedText.contains("\"unread\"") && !savedText.contains("\"seen\""),
          "unread and seen are not saved in the journal")

    let own = ChatMessage(id: "u1", text: "Mine", said: true, by: U1, seq: 2, time: 0)
    let other = ChatMessage(id: "u2", text: "Theirs", said: true, by: U2, seq: 3, time: 0)
    let line = ChatMessage(id: "u3", text: "milk", said: false, by: U2, seq: 4, time: 0)
    same(unread([own, other, line], me: U1, seen: 1).map(\.id), ["u2"], "unread skips own messages and lines that are not messages")
} catch {
    print("time test error: \(error)")
    exit(1)
}

// MARK: - Rows with a from key that is not a list of strings

do {
    let rows: [(String, String, Bool)] = [
        ("from missing", "", true),
        ("from empty", ",\"from\":[]", false),
        ("from null", ",\"from\":null", false),
        ("from number", ",\"from\":7", false),
        ("from list with number", ",\"from\":[\"a\",7]", false),
    ]
    for (index, item) in rows.enumerated() {
        let (name, from, isMessage) = item
        let text = "{\"kind\":\"list\",\"id\":\"from-op-\(index)\",\"time\":10,\"rows\":[{\"id\":\"f1\",\"name\":\"first\",\"action\":\"add\",\"source\":\"typed\",\"say\":true,\"text\":\"First\"\(from)}]}"
        let op = try opFromJSON(text)
        let wantFrom: [String]? = isMessage ? nil : []
        same(op.rows?.first?.from, wantFrom, "\(name) decodes as nil only when the key is missing")
        let direct = Conversation(me: U1)
        direct.apply(op, actor: U2, seq: 1, at: nil)
        same(direct.all.map(\.text), isMessage ? ["First"] : [], "\(name) directly: only a missing key is a message")
        var cache = CacheFile()
        cache.journal.append(JournalEntry(seq: 1, actor: U2, payload: op))
        let saved = try JSONEncoder().encode(cache)
        let loaded = try JSONDecoder().decode(CacheFile.self, from: saved)
        same(loaded.journal.first?.op?.rows?.first?.from, wantFrom,
             "\(name) keeps nil or [] after writing and reading the cache")
        same(conversation(loaded, me: U1).map(\.text), isMessage ? ["First"] : [],
             "\(name) after writing and reading the cache: only a missing key is a message")
    }
} catch {
    print("from test error: \(error)")
    exit(1)
}

// MARK: - Held deletes

let fm = FileManager.default
let tempDirectory = fm.temporaryDirectory.appendingPathComponent("grocery-ios-messages-\(UUID().uuidString)", isDirectory: true)
try? fm.createDirectory(at: tempDirectory, withIntermediateDirectories: true)
defer { try? fm.removeItem(at: tempDirectory) }

func save(_ cache: CacheFile, to url: URL) -> Bool {
    guard let data = try? JSONEncoder().encode(cache) else { return false }
    do {
        try data.write(to: url, options: .atomic)
        return true
    } catch {
        return false
    }
}

func load(_ url: URL) -> CacheFile? {
    guard let data = try? Data(contentsOf: url) else { return nil }
    return try? JSONDecoder().decode(CacheFile.self, from: data)
}

do {
    let hello = saying(id: "m1", text: "Hello", time: 100)!
    var base = CacheFile()
    base.journal.append(JournalEntry(seq: 1, actor: U1, payload: hello))
    let message = conversation(base, me: U1)[0]
    let delete = deleting(message, time: 200)

    var held = base
    held.record(delete, actor: U1, held: true)
    same(held.pendingEntries.isEmpty, true, "a held delete does not go out")
    same(conversation(held, me: U1).isEmpty, true, "a held delete hides the message here")
    same(ListReplay.replay(held).items.isEmpty, true, "a held delete hides the message in the open list")
    check(!delete.jsonObject().description.contains("held"), "held is not part of the change")
    check(!held.journal[1].jsonObject.description.contains("held"), "the change saved with a held mark carries no held field")

    let onDisk = tempDirectory.appendingPathComponent("held.json")
    check(save(held, to: onDisk), "a held delete is saved")
    let reloaded = load(onDisk) ?? CacheFile()
    same(reloaded.journal.count, 2, "the journal keeps the held delete after a restart")
    same(reloaded.journal[1].held, true, "the held mark is kept after a restart")
    same(reloaded.pendingEntries.isEmpty, true, "a restart still does not send a held delete")
    same(conversation(reloaded, me: U1).isEmpty, true, "a restart still hides the message")

    var undo = held
    check(undo.takeBackHeld(opId: delete.id), "undo removes the held row")
    same(conversation(undo, me: U1).map(\.text), ["Hello"], "undo brings the message back")
    same(ListReplay.replay(undo).items.map(\.name), ["hello"], "undo rebuilds the open list")
    check(!undo.takeBackHeld(opId: delete.id), "undo works only once")

    var released = base
    released.record(delete, actor: U1, held: true)
    check(released.releaseHeld(), "undo going away releases the held delete")
    same(released.pendingEntries.count, 1, "a released delete goes out")
    let releasedEntry = released.pendingEntries[0]
    same(releasedEntry.op?.rows?.first?.say, true, "the released delete carries say")
    check(!releasedEntry.jsonObject.description.contains("held"), "a released change carries no held field")
    same(conversation(released, me: U1).isEmpty, true, "the released delete still hides the message here")

    let ackText = """
    [{"seq":2,"actor":"\(U1)","at":300,"payload":\(String(data: try JSONSerialization.data(withJSONObject: releasedEntry.jsonObject), encoding: .utf8)!)}]
    """
    let ackChanges = try JSONSerialization.jsonObject(with: Data(ackText.utf8)) as? [[String: Any]] ?? []
    let (acked, _) = JournalMerge.applyChanges(ackChanges, to: released)
    same(acked.pendingEntries.isEmpty, true, "a synced delete is not sent again")
    same(acked.journal.last?.seq, 2, "a synced delete gets its seq")
    same(conversation(acked, me: U1).isEmpty, true, "a synced delete keeps the message hidden")

    var another = base
    another.record(delete, actor: U1, held: true)
    another.record(saying(id: "m2", text: "Another", time: 400)!, actor: U1)
    same(another.pendingEntries.map { $0.op?.rows?.first?.id }, ["m1", "m2"], "another message releases the held delete, which goes first")
    same(conversation(another, me: U1).map(\.text), ["Another"], "after another message the deleted message stays hidden")
    same(another.journal.first(where: { $0.opId == delete.id })?.held, nil, "the released delete has no held mark")

    var twoHeld = base
    twoHeld.record(delete, actor: U1, held: true)
    let secondDelete = deleting(ChatMessage(id: "m2", text: "Second", said: true, by: U1, seq: 2, time: 250), time: 260)
    twoHeld.record(secondDelete, actor: U1, held: true)
    same(twoHeld.journal.first(where: { $0.opId == delete.id })?.held, nil, "a new held delete releases the one before")
    same(twoHeld.journal.first(where: { $0.opId == secondDelete.id })?.held, true, "the new held delete stays held")

    // Sign-out releases held changes before it checks for unsent changes.
    let signOutURL = tempDirectory.appendingPathComponent("signout.json")
    check(save(held, to: signOutURL), "the sign-out cache is saved")
    check(MessageFiles.releaseHeld(at: signOutURL), "sign-out releases the held delete")
    same(MessageFiles.hasPending(at: signOutURL), true, "sign-out then sees the delete as unsent and waits")
    same(load(signOutURL)?.pendingEntries.map { $0.op?.rows?.first?.id }, ["m1"], "the released delete is what waits to go out")

    // The app leaves the list or the app: every cached list releases its held changes.
    let leaveA = tempDirectory.appendingPathComponent("leave-a.json")
    let leaveB = tempDirectory.appendingPathComponent("leave-b.json")
    check(save(held, to: leaveA) && save(held, to: leaveB), "two list caches are saved")
    check(MessageFiles.releaseHeld(at: [leaveA, leaveB]), "leaving releases held changes in every list")
    same(MessageFiles.hasPending(at: leaveA) && MessageFiles.hasPending(at: leaveB), true,
         "both lists have their delete ready to go out")

    // The app died while the delete could still be undone: the next start releases it.
    let diedURL = tempDirectory.appendingPathComponent("died.json")
    check(save(held, to: diedURL), "the cache is saved before the app dies")
    let afterDeath = load(diedURL) ?? CacheFile()
    same(afterDeath.pendingEntries.isEmpty, true, "right after a restart the held delete is still held")
    check(MessageFiles.releaseHeld(at: diedURL), "the next start releases the held delete")
    same(load(diedURL)?.pendingEntries.map { $0.op?.rows?.first?.id }, ["m1"], "the next start sends the delete")
    same(conversation(load(diedURL) ?? CacheFile(), me: U1).isEmpty, true, "the next start keeps the message hidden")
} catch {
    print("held test error: \(error)")
    exit(1)
}

// MARK: - Two phones on a fake server

final class FakeServer {
    struct Change {
        var seq: Int64
        var actor: String
        var at: Int64
        var payload: [String: Any]
    }

    private(set) var log: [Change] = []
    var offline = false
    private var clock: Int64 = 1_000

    func sync(actor: String, after: Int64, ops: [[String: Any]]) -> [String: Any]? {
        if offline { return nil }
        for op in ops {
            guard let id = op["id"] as? String else { continue }
            if log.contains(where: { $0.payload["id"] as? String == id }) { continue }
            clock += 100
            log.append(Change(seq: Int64(log.count + 1), actor: actor, at: clock, payload: op))
        }
        let changes = log.filter { $0.seq > after }.map { change -> [String: Any] in
            ["seq": NSNumber(value: change.seq), "actor": change.actor, "at": NSNumber(value: change.at),
             "payload": change.payload]
        }
        return ["house": "list-1", "revision": NSNumber(value: Int64(log.count)), "changes": changes]
    }

    func hasOp(_ id: String) -> Bool {
        log.contains { $0.payload["id"] as? String == id }
    }

    func hasRow(_ id: String) -> Bool {
        log.contains { change in
            guard let rows = change.payload["rows"] as? [[String: Any]] else { return false }
            return rows.contains { $0["id"] as? String == id }
        }
    }
}

final class Phone {
    let me: String
    let server: FakeServer
    var cache = CacheFile()

    init(me: String, server: FakeServer) {
        self.me = me
        self.server = server
    }

    @discardableResult
    func sync() -> Bool {
        let after = cache.journal.compactMap { $0.seq }.max() ?? 0
        let ops = cache.pendingEntries.map { $0.jsonObject }
        guard let answer = server.sync(actor: me, after: after, ops: ops) else { return false }
        let data = (try? JSONSerialization.data(withJSONObject: answer)) ?? Data()
        let round = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? answer
        let changes = round["changes"] as? [[String: Any]] ?? []
        let (updated, _) = JournalMerge.applyChanges(changes, to: cache)
        cache = updated
        return true
    }

    func write(_ op: GroceryOp, held: Bool = false) {
        cache.record(op, actor: me, held: held)
    }

    var messages: [ChatMessage] { conversation(cache, me: me) }
}

let server = FakeServer()
let phoneA = Phone(me: U1, server: server)
let phoneB = Phone(me: U2, server: server)

    phoneB.write(saying(id: "b1", text: "Where are you?", time: 500)!)
    check(phoneB.sync(), "phone B sends its message")
    check(phoneA.sync(), "phone A receives phone B's message")
    same(phoneA.messages.map(\.text), ["Where are you?"], "phone A reads phone B's message")

    server.offline = true
    guard let b1 = phoneA.messages.first else {
        print("missing message from phone B")
        exit(1)
    }
    phoneA.write(saying(id: "a1", text: "On my way", re: b1.id, time: 600)!)
    let a1 = phoneA.messages.first(where: { $0.id == "a1" })!
    phoneA.write(editing(a1, text: "On my way!", time: 700)!)
    phoneA.write(reacting(b1, emoji: "👍", time: 800)!)
    phoneA.write(saying(id: "a2", text: "Bring ice", time: 900)!)
    let a2 = phoneA.messages.first(where: { $0.id == "a2" })!
    let deleteIce = deleting(a2, time: 1_000)
    phoneA.write(deleteIce, held: true)
    check(!phoneA.sync(), "phone A cannot sync while offline")
    same(server.log.count, 1, "offline changes do not reach the server")
    same(phoneA.cache.pendingEntries.contains(where: { $0.opId == deleteIce.id }), false,
         "the held delete waits on phone A")

    server.offline = false
    check(phoneA.sync(), "phone A syncs when the connection comes back while the delete is held")
    check(!server.hasOp(deleteIce.id), "the held delete is not sent while undo is possible")
    check(server.hasRow("a1"), "phone A's other offline changes arrive")
    same(phoneA.messages.contains(where: { $0.id == "a2" }), false, "phone A keeps the deleted message hidden")

    phoneA.write(saying(id: "a3", text: "See you at 8", time: 1_100)!)
    check(phoneA.messages.first(where: { $0.id == "a3" }) != nil, "phone A writes another message")
    check(phoneA.sync(), "phone A syncs again")
    check(server.hasOp(deleteIce.id), "sending another message releases the held delete")
    check(server.log.contains(where: { ($0.payload["id"] as? String) == deleteIce.id &&
        (($0.payload["rows"] as? [[String: Any]])?.first?["say"] as? Bool) == true }),
        "the released delete carries say")

    check(phoneB.sync(), "phone B syncs")
    same(summary(phoneA.messages), summary(phoneB.messages), "both phones end with the same conversation")
    same(phoneA.messages.map(\.id), ["b1", "a1", "a3"], "the conversation is ordered and the delete is gone")
    same(phoneA.messages.first(where: { $0.id == "a1" })?.edited, true, "the edit is on both phones")
    same(phoneA.messages.first(where: { $0.id == "a1" })?.re, "b1", "the reply is on both phones")
    same(phoneA.messages.first?.reactions, [U1: "👍"], "the reaction is on both phones")
    check(phoneA.messages.allSatisfy { $0.seq != nil }, "phone A's messages all have a seq")
    check(phoneB.messages.allSatisfy { $0.seq != nil }, "phone B's messages all have a seq")
same(Set(phoneA.messages.map(\.id)).count, phoneA.messages.count, "no message appears twice")

print("")
print("message checks passed: \(passed) of \(passed + failed)")
if failed > 0 {
    exit(1)
}
