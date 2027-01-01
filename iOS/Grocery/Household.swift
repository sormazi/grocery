import Foundation

extension Grocery {
    func resume() {
        active = true
        lastCountRefresh = .distantPast
        if account.configured && uid != nil && !busy {
            run("status")
        }
        if isSharedActive {
            ensurePolling()
            triggerSync()
        }
    }

    func pause() {
        active = false
        pollTask?.cancel()
        pollTask = nil
        syncAgain = false
    }

    func triggerSync() {
        guard isSharedActive, active else { return }
        ensurePolling()
        Task { await syncActive() }
    }

    func ensurePolling() {
        guard pollTask == nil else { return }
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 15_000_000_000)
                if Task.isCancelled { break }
                guard let self else { return }
                if self.active && self.isSharedActive {
                    await self.syncActive()
                }
            }
        }
    }

    func hasPending(_ url: URL) -> Bool {
        guard let cache = LocalStore.load(CacheFile.self, from: url) else { return false }
        return cache.journal.contains { $0.seq == nil }
    }

    func applyChanges(_ changes: [[String: Any]], to cache: CacheFile) -> (CacheFile, Bool) {
        JournalMerge.applyChanges(changes, to: cache)
    }

    func syncActive() async {
        guard isSharedActive, active else { return }
        if syncing {
            syncAgain = true
            return
        }
        syncing = true
        let listId = activeListId
        let user = uid
        var iterations = 0
        while iterations < 20, active, uid == user, activeListId == listId {
            iterations += 1
            guard let user, let listId else { break }
            let url = LocalStore.listURL(uid: user, listId: listId)
            let snapshot = LocalStore.load(CacheFile.self, from: url) ?? CacheFile()
            let after = snapshot.journal.compactMap { $0.seq }.max() ?? 0
            let pending = Array(snapshot.journal.filter { $0.seq == nil }.prefix(50).map { $0.jsonObject })
            do {
                let response = try await account.rpc("sync", house: listId, after: after, ops: pending)
                guard active, uid == user, activeListId == listId else { break }
                let houseValue = response["house"]
                if houseValue == nil || houseValue is NSNull {
                    LocalStore.delete(url)
                    lostList(listId)
                    break
                }
                let revision = (response["revision"] as? NSNumber)?.int64Value ?? after
                let changes = response["changes"] as? [[String: Any]] ?? []
                let latest = LocalStore.load(CacheFile.self, from: url) ?? snapshot
                let (updated, remote) = applyChanges(changes, to: latest)
                guard LocalStore.save(updated, to: url) else {
                    message = "storage error · check list"
                    break
                }
                if activeListId == listId && uid == user {
                    if remote { undoBatchId = nil }
                    activeCache = updated
                    rebuildActive()
                }
                offline = false
                retryDelay = 2_000_000_000
                let cursor = updated.journal.compactMap { $0.seq }.max() ?? 0
                let hasPending = updated.journal.contains { $0.seq == nil }
                if cursor >= revision && !hasPending { break }
            } catch let error as AccountError {
                offline = true
                if !error.network { message = error.display }
                break
            } catch {
                offline = true
                break
            }
        }
        syncing = false
        if syncAgain && active && isSharedActive {
            syncAgain = false
            Task { await syncActive() }
        }
    }

    func lostList(_ listId: String) {
        if activeListId == listId {
            activeListId = nil
            ownerId = nil
            members = []
            outgoingInvite = ""
            inviteLinkOn = false
            loadCacheForActive()
            saveDirectory()
        }
        if let user = uid, !busy, account.configured {
            run("status")
        }
        _ = listId
    }

    func saveDirectory() {
        guard let uid else { return }
        let shared = lists.filter { $0.id != nil }
        let state = DirectoryState(lists: shared, house: activeListId, ownerId: ownerId, members: members)
        _ = LocalStore.save(state, to: LocalStore.directoryURL(uid))
    }

    func switchActive(_ next: String?, user: String) {
        if next == activeListId {
            if next == nil, let index = lists.firstIndex(where: { $0.id == nil }) {
                lists[index].unchecked = items.filter { !$0.done }.count
            }
            saveDirectory()
            return
        }
        activeListId = next
        outgoingInvite = ""
        inviteLinkOn = false
        if let next, let entry = lists.first(where: { $0.id == next }) {
            ownerId = entry.ownerId ?? ownerId
        } else if next == nil {
            ownerId = nil
            members = []
        }
        loadCacheForActive()
        saveDirectory()
        if next != nil {
            ensurePolling()
            triggerSync()
        }
    }

    func selectList(id: String?) {
        guard !busy else { return }
        guard lists.contains(where: { $0.id == id }), id != activeListId else { return }
        activeListId = id
        outgoingInvite = ""
        inviteLinkOn = false
        if id == nil {
            ownerId = nil
            members = []
        } else {
            ownerId = lists.first(where: { $0.id == id })?.ownerId
            members = []
        }
        loadCacheForActive()
        saveDirectory()
        if id != nil {
            ensurePolling()
            triggerSync()
            if uid != nil && account.configured && !busy { run("status") }
        }
    }

    func createList(name: String, temporary: Bool) {
        guard let clean = listName(name) else {
            message = "use 1–48 characters"
            return
        }
        run("create", options: ["name": clean, "temporary": temporary])
    }

    func renameList(name: String) {
        guard let clean = listName(name) else {
            message = "use 1–48 characters"
            return
        }
        if activeListId == nil {
            UserDefaults.standard.set(clean, forKey: Grocery.personalNameKey)
            lists = lists.map { entry in
                guard entry.id == nil else { return entry }
                var copy = entry
                copy.name = clean
                return copy
            }
            message = ""
            return
        }
        run("rename", options: ["name": clean, "temporary": false])
    }

    func deleteList() {
        guard activeListId != nil, isOwner else { return }
        run("drop_list")
    }

    func acceptInvite(_ linkOrCode: String) {
        guard let code = inviteCode(linkOrCode) else {
            message = "invalid invitation"
            return
        }
        invite = code
        UserDefaults.standard.set(code, forKey: Grocery.pendingInviteKey)
        if uid != nil {
            run("join", arg: code)
        } else {
            message = Grocery.signInToJoin
        }
    }

    func dismissInvite() {
        invite = ""
        inviteCard = nil
        inviteState = .loading
        UserDefaults.standard.removeObject(forKey: Grocery.pendingInviteKey)
    }

    func receiveInvite(_ text: String) {
        guard let code = inviteCode(text) else { return }
        invite = code
        UserDefaults.standard.set(code, forKey: Grocery.pendingInviteKey)
        look()
    }

    /// A link or code from a pasted message or the lists screen.
    func offerInvite(_ text: String) {
        receiveInvite(text)
    }

    /// Finds out what the invite opens. Joining works without it, so only a link that has ended stops anything.
    func look() {
        let code = invite
        guard account.configured, !code.isEmpty else { return }
        inviteCard = nil
        inviteState = .loading
        Task {
            do {
                let found = try await account.inviteCard(code)
                guard invite == code else { return }
                inviteCard = found
                inviteState = found == nil ? .ended : .ready
                // Already on it, from another phone or before this one kept track. The server then only opens the list.
                if found?.house != nil, uid != nil, !busy { run("join", arg: code) }
            } catch let error as AccountError {
                guard invite == code else { return }
                inviteState = error.network ? .offline : .ready
            } catch {
                guard invite == code else { return }
                inviteState = .offline
            }
        }
    }

    func handleIncomingURL(_ url: URL) {
        let value = url.absoluteString
        guard value.hasPrefix("grocerylist://join/") || value.hasPrefix(inviteBase) ||
                value.hasPrefix("https://sormazi.github.io/grocery/join/") else { return }
        receiveInvite(value)
    }

    func retryFailed() {
        guard !busy, !retryCommand.isEmpty else { return }
        run(retryCommand, arg: retryArg, email: retryEmail, options: retryOptions)
    }

    func run(_ command: String, arg: String? = nil, email: String = "", options: [String: Any] = [:]) {
        guard !busy else { return }
        guard account.configured else {
            message = "shared lists are not set up on this phone. your list still works here."
            return
        }
        if command == "leave" || command == "drop_list" {
            if hasPending(activeCacheURL()) {
                message = "wait for changes to finish sending"
                return
            }
        } else if command == "logout" || command == "delete" {
            if let current = uid {
                for id in LocalStore.cachedListIds(current) {
                    if hasPending(LocalStore.listURL(uid: current, listId: id)) {
                        message = "wait for changes to finish sending"
                        return
                    }
                }
            }
        }
        if command != "verify" && command != "status" {
            retryCommand = command
            retryArg = arg
            retryHasArg = arg != nil
            retryEmail = email
            retryOptions = options
        } else if command == "verify" {
            retryCommand = ""
        }
        busy = true
        message = ""
        let currentHouse = activeListId
        let user = uid
        Task {
            do {
                if command == "otp" {
                    try await account.otp(email: email)
                    busy = false
                    emailSent = true
                    message = Grocery.otpSentMessage
                    return
                }
                if command == "verify" {
                    let newUid = try await account.verify(email: email, codeOrLink: arg ?? "")
                    let status = try await account.rpc("status", house: nil, after: 0, ops: [], options: [:])
                    uid = account.uid ?? newUid
                    activeListId = nil
                    ownerId = nil
                    members = []
                    emailSent = false
                    retryCommand = ""
                    message = ""
                    busy = false
                    if let nowUid = uid {
                        let count = items.filter { !$0.done }.count
                        lists = [ListSummary(id: nil, name: personalName, temporary: false, ownerId: nil, unchecked: count)]
                        applyDirectory(status, command: "verify", user: nowUid)
                        refreshInactiveCounts(user: nowUid)
                    }
                    return
                }
                if command == "logout" {
                    await account.logout()
                    finishSignOut(message: "")
                    busy = false
                    return
                }
                if command == "delete" {
                    _ = try await account.rpc("delete", house: currentHouse, after: 0, ops: [], options: [:])
                    await account.logout()
                    finishSignOut(message: "account deleted")
                    busy = false
                    return
                }
                let response = try await account.rpc(command, house: currentHouse, arg: arg, after: 0,
                                                     ops: [], options: options)
                guard uid == user else {
                    busy = false
                    return
                }
                busy = false
                if let currentUid = uid {
                    applyDirectory(response, command: command, user: currentUid)
                }
            } catch let error as AccountError {
                busy = false
                if command == "verify" { uid = account.uid }
                if command == "status" { offline = true }
                message = error.display
            } catch {
                busy = false
                if command == "status" { offline = true }
                message = "connection unavailable · retry"
            }
        }
    }

    func finishSignOut(message note: String) {
        if let old = uid { LocalStore.removeUserCaches(old) }
        account.clearSession()
        uid = nil
        activeListId = nil
        ownerId = nil
        members = []
        lists = [ListSummary(id: nil, name: personalName, temporary: false, ownerId: nil)]
        invite = ""
        UserDefaults.standard.removeObject(forKey: Grocery.pendingInviteKey)
        outgoingInvite = ""
        inviteLinkOn = false
        emailSent = false
        offline = false
        retryCommand = ""
        loadCacheForActive()
        message = note
    }

    func applyDirectory(_ response: [String: Any], command: String, user: String) {
        guard let rawLists = response["lists"] as? [[String: Any]] else {
            message = "refresh lists"
            return
        }
        var parsed: [ListSummary] = []
        for raw in rawLists {
            guard let data = try? JSONSerialization.data(withJSONObject: raw),
                  let entry = try? JSONDecoder().decode(ListSummary.self, from: data),
                  let id = entry.id, !id.isEmpty else { continue }
            parsed.append(entry)
        }
        let old = lists
        var personal = old.first(where: { $0.id == nil }) ??
            ListSummary(id: nil, name: personalName, temporary: false, ownerId: nil)
        if activeListId == nil { personal.unchecked = items.filter { !$0.done }.count }
        let shared = parsed.map { entry -> ListSummary in
            var copy = entry
            copy.unchecked = old.first(where: { $0.id == entry.id })?.unchecked
            if let activeId = activeListId, entry.id == activeId {
                copy.unchecked = items.filter { !$0.done }.count
            }
            return copy
        }
        lists = [personal] + shared
        offline = false
        let allowed = Set(shared.compactMap { $0.id })
        for id in LocalStore.cachedListIds(user) where !allowed.contains(id) {
            LocalStore.delete(LocalStore.listURL(uid: user, listId: id))
        }
        let next: String? = (response["house"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        ownerId = response["owner"] as? String
        members = (response["members"] as? [[String: Any]] ?? []).compactMap { object in
            guard let id = object["id"] as? String else { return nil }
            return Member(id: id, name: object["name"] as? String ?? "")
        }
        let linkOn = (response["link"] as? Bool) ?? false
        switchActive(next, user: user)
        inviteLinkOn = linkOn && activeListId != nil
        if !inviteLinkOn { outgoingInvite = "" }
        if command == "invite", let code = response["invite"] as? String, !code.isEmpty {
            outgoingInvite = code
            let name = activeList.name
            shareInvite = ShareItem(text: inviteShareText(code, list: name))
        }
        if command == "join" { dismissInvite() }
        if command == "join", let joined = lists.first(where: { $0.id == activeListId }) {
            message = "you joined \(joined.name)."
        }
        if command == "status" { refreshInactiveCounts(user: user) }
    }

    func refreshInactiveCounts(user: String) {
        guard uid == user else { return }
        updateLocalCounts()
        guard active, account.configured, !refreshingCounts else { return }
        let now = Date()
        if lastCountRefresh != .distantPast, now.timeIntervalSince(lastCountRefresh) < 60 { return }
        refreshingCounts = true
        lastCountRefresh = now
        let entries = lists.filter { $0.id != nil && $0.id != activeListId }
        Task {
            defer { refreshingCounts = false }
            for entry in entries {
                guard uid == user, active else { return }
                guard let id = entry.id else { continue }
                let url = LocalStore.listURL(uid: user, listId: id)
                let cache = LocalStore.load(CacheFile.self, from: url) ?? CacheFile()
                let after = cache.journal.compactMap { $0.seq }.max() ?? 0
                let pending = Array(cache.journal.filter { $0.seq == nil }.prefix(50).map { $0.jsonObject })
                do {
                    let response = try await account.rpc("sync", house: id, after: after, ops: pending)
                    guard uid == user, active else { return }
                    let houseValue = response["house"]
                    if houseValue == nil || houseValue is NSNull {
                        LocalStore.delete(url)
                        if !busy { run("status") }
                        continue
                    }
                    let latest = LocalStore.load(CacheFile.self, from: url) ?? cache
                    let (updated, _) = applyChanges(response["changes"] as? [[String: Any]] ?? [], to: latest)
                    if LocalStore.save(updated, to: url) {
                        let count = ListReplay.replay(updated).items.filter { !$0.done }.count
                        if let index = lists.firstIndex(where: { $0.id == id }) {
                            lists[index].unchecked = count
                        }
                    }
                    offline = false
                } catch let error as AccountError {
                    if !error.network { message = error.display }
                } catch {
                    continue
                }
            }
            updateLocalCounts()
        }
    }

    func updateLocalCounts() {
        for index in lists.indices {
            let id = lists[index].id
            if id == nil {
                if activeListId != nil, let uid,
                   let cache = LocalStore.load(CacheFile.self, from: LocalStore.personalURL()) {
                    lists[index].unchecked = ListReplay.replay(cache).items.filter { !$0.done }.count
                }
                continue
            }
            if let id, id == activeListId {
                lists[index].unchecked = items.filter { !$0.done }.count
                continue
            }
            if let id, let uid,
               let cache = LocalStore.load(CacheFile.self, from: LocalStore.listURL(uid: uid, listId: id)) {
                lists[index].unchecked = ListReplay.replay(cache).items.filter { !$0.done }.count
            }
        }
    }
}
