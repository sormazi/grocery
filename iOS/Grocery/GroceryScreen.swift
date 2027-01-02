import SwiftUI

private struct TourTargets: PreferenceKey {
    static var defaultValue: [Int: Anchor<CGRect>] { [:] }
    static func reduce(value: inout [Int: Anchor<CGRect>], nextValue: () -> [Int: Anchor<CGRect>]) {
        value.merge(nextValue()) { _, new in new }
    }
}

private extension View {
    func tourTarget(_ index: Int) -> some View {
        anchorPreference(key: TourTargets.self, value: .bounds) { [index: $0] }
    }
}

@MainActor
struct GroceryScreen: View {
    @ObservedObject var model: Grocery
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var draft = ""
    @State private var showLists = false
    @State private var showInvite = false
    @State private var showAccount = false
    @State private var inviteAfterLists = false
    @State private var editItem: Item?
    @State private var editName = ""
    @State private var purchasedExpanded = false
    @AppStorage("walkthroughSeen") private var walkthroughSeen = false
    @SceneStorage("groceryTourStep") private var tourStep = -1
    @FocusState private var itemFocused: Bool

    private var spotlight: Bool { (0..<4).contains(tourStep) }
    private var activeItems: [Item] { model.items.filter { !$0.done } }
    private var checkedItems: [Item] { model.items.filter { $0.done } }

    private var statusLine: String {
        if model.busy { return "" }
        if model.offline { return "offline · changes go out when you're back online." }
        if !model.message.isEmpty && model.message != Grocery.otpSentMessage && model.message != Grocery.signInToJoin {
            return friendlyMessage(model.message)
        }
        return model.status
    }

    var body: some View {
        mainScreen
            .font(.system(.body, design: .monospaced))
            .tint(.primary)
            .background(Color(.systemBackground).ignoresSafeArea())
            .sheet(isPresented: $showLists) {
                ListsView(model: model, onReviewInvite: {
                    showLists = false
                    inviteAfterLists = true
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
                        guard inviteAfterLists, !model.invite.isEmpty else { return }
                        inviteAfterLists = false
                        showInvite = true
                    }
                })
            }
            .fullScreenCover(isPresented: $showInvite) {
                InviteView(model: model, onClose: { showInvite = false })
            }
            .sheet(isPresented: $showAccount) {
                AccountView(model: model, reason: "", onClose: { showAccount = false })
            }
            .sheet(item: $editItem) { item in
                ItemSheet(model: model, item: item, startName: editName, close: { editItem = nil })
            }
            .onAppear {
                if Grocery.pictureMode {
                    walkthroughSeen = true
                    tourStep = -1
                    #if DEBUG
                    let env = ProcessInfo.processInfo.environment
                    if env["GROCERY_PICTURE"] == "sign-in" {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { showAccount = true }
                    }
                    if env["GROCERY_PICTURE"] == "join", let link = env["GROCERY_TEST_INVITE"], !link.isEmpty {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { model.receiveInvite(link) }
                    }
                    #endif
                } else if !walkthroughSeen && tourStep == -1 {
                    if model.items.isEmpty { tourStep = 0 } else { walkthroughSeen = true }
                }
                if !model.invite.isEmpty { showInvite = true }
                model.resume()
            }
            .onChange(of: model.invite) { _, value in
                if value.isEmpty {
                    inviteAfterLists = false
                    showInvite = false
                } else if !spotlight && !showLists && !inviteAfterLists {
                    showInvite = true
                }
            }
            .onChange(of: model.uid) { _, uid in
                if uid != nil { showAccount = false }
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active { model.resume() } else { model.pause() }
            }
            .onChange(of: model.items) { _, items in
                if !items.contains(where: { $0.done }) { purchasedExpanded = false }
            }
    }

    private var mainScreen: some View {
        VStack(alignment: .leading, spacing: 12) {
            Button {
                itemFocused = false
                showLists = true
            } label: {
                HStack(alignment: .center, spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(model.activeList.name)
                            .font(.title(18))
                            .lineLimit(2)
                            .fixedSize(horizontal: false, vertical: true)
                            .multilineTextAlignment(.leading)
                            .foregroundStyle(Color.primary)
                            .accessibilityAddTraits(.isHeader)
                        Text("[lists] · \(listKind) · \(activeItems.count) open")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
                    if model.activeListId != nil && model.members.count > 1 {
                        HStack(spacing: 4) {
                            ForEach(headerMembers) { member in
                                Text(memberInitial(member))
                                    .font(.system(.footnote, design: .monospaced))
                                    .frame(width: 32, height: 32)
                                    .background(Color.primary.opacity(0.1), in: RoundedRectangle(cornerRadius: 6))
                                    .overlay(RoundedRectangle(cornerRadius: 6).stroke(
                                        isHere(member) ? Color.notice : Color.secondary.opacity(0.5),
                                        lineWidth: isHere(member) ? 2 : 1))
                                    .accessibilityHidden(true)
                            }
                            if model.members.count > 3 {
                                Text("+\(model.members.count - 3)")
                                    .font(.footnote)
                            }
                        }
                    }
                }
                .contentShape(Rectangle())
                .tourTarget(5)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(headerLabel)
            .accessibilityAddTraits(.isButton)

            if !spotlight && !model.invite.isEmpty {
                Button("> invited to a list · review") {
                    showInvite = true
                }
                .foregroundStyle(Color.notice)
                .tapTarget()
            }

            if !spotlight && model.historyNotice {
                HStack(alignment: .center) {
                    Text("wingding now saves list and purchase history on this phone to predict restocks.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 4)
                    Button("ok", action: model.acknowledgeHistory).tapTarget()
                }
            }
            if !spotlight && !statusLine.isEmpty {
                Text(statusLine)
                    .font(.footnote)
                    .accessibilityAddTraits(.updatesFrequently)
            }

            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 0) {
                        if spotlight && activeItems.isEmpty {
                            Text("[ ] milk · example")
                                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                .tourTarget(2)
                        }
                        if !spotlight && model.items.isEmpty {
                            Text("type an item below and tap +.")
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        } else if !spotlight && activeItems.isEmpty && !checkedItems.isEmpty {
                            Text("all checked off. tap done shopping.")
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        }
                        ForEach(activeItems) { item in
                            row(item, firstTarget: activeItems.first?.id == item.id)
                        }
                        if !checkedItems.isEmpty {
                            FoldRow(text: "purchased (\(checkedItems.count))", open: purchasedExpanded) {
                                purchasedExpanded.toggle()
                            }
                            if purchasedExpanded {
                                ForEach(checkedItems) { item in
                                    row(item, firstTarget: false)
                                }
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: tourStep) { _, step in
                    if step == 1 {
                        if let id = activeItems.first?.id { proxy.scrollTo(id, anchor: .top) }
                    }
                }
            }

            if !spotlight {
                HStack {
                    Spacer()
                    if let undo = undoLabel {
                        Button(undo, action: model.undo)
                            .tapTarget()
                            .accessibilityLabel(undo == "undo purchase" ? "Undo purchases" : undo)
                    }
                }
                .font(.footnote)
            }
            if !spotlight && !checkedItems.isEmpty && !itemFocused && draft.isEmpty {
                Button("done shopping", action: model.confirmPurchases)
                    .buttonStyle(NoticeButtonStyle())
                    .accessibilityLabel("done shopping")
            }

            if !spotlight && !itemFocused && draft.isEmpty && !showLists &&
                editItem == nil && !model.historyNotice && checkedItems.isEmpty {
                RestockView(model: model)
            }

            HStack(spacing: 4) {
                Text(">").padding(.leading, 10)
                TextField("add an item", text: $draft)
                    .focused($itemFocused)
                    .submitLabel(.done)
                    .onSubmit(add)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .tourTarget(0)
                    .accessibilityLabel("Add an item")
                Button(action: add) {
                    Text("+").frame(width: 44, height: 44)
                }
                .accessibilityLabel("Add item")
                .tourTarget(10)
            }
            .padding(.leading, 4)
            .background(Color.primary.opacity(0.07), in: RoundedRectangle(cornerRadius: 8))

            HStack(spacing: 12) {
                Button("how to use") {
                    itemFocused = false
                    tourStep = 0
                }
                .tapTarget()
                Spacer(minLength: 4)
            }
            .font(.footnote)
        }
        .buttonStyle(.plain)
        .padding(20)
        .allowsHitTesting(!spotlight)
        .accessibilityHidden(spotlight)
        .overlayPreferenceValue(TourTargets.self) { targets in
            if spotlight {
                GeometryReader { geometry in
                    let hole = spotlightHole(targets: targets, geometry: geometry)
                    spotlightOverlay(hole, size: geometry.size)
                }
            }
        }
    }

    private var listKind: String {
        if model.activeListId == nil { return model.activeList.temporary ? "only you · temporary" : "only you" }
        return model.activeList.temporary ? "temporary" : "shared"
    }

    private func isHere(_ member: Member) -> Bool {
        member.id != model.uid && model.present.contains(member.id)
    }

    private var hereMembers: [Member] {
        model.members.filter(isHere)
    }

    private var headerMembers: [Member] {
        let here = hereMembers
        let rest = model.members.filter { !here.contains($0) }
        return Array((here + rest).prefix(3))
    }

    private func memberInitial(_ member: Member) -> String {
        let name = member.name.isEmpty ? String(member.id.prefix(1)) : member.name
        return String(name.prefix(1)).uppercased()
    }

    private var headerLabel: String {
        var parts = [displayName, "\(activeItems.count) open", "change or edit lists"]
        let here = hereMembers
        if !here.isEmpty {
            parts.append("\(here.map { $0.name.isEmpty ? String($0.id.prefix(8)) : $0.name }.joined(separator: ", ")) here now")
        }
        return parts.joined(separator: ", ")
    }

    private var displayName: String {
        let entry = model.activeList
        if entry.id == nil && entry.name == "personal" { return "personal list" }
        if entry.id == nil { return entry.name }
        return entry.temporary ? "shared · \(entry.name) · temporary" : "shared · \(entry.name)"
    }

    private var undoLabel: String? {
        if model.undoTrip { return "undo purchase" }
        if model.canUndoAdd { return "undo add" }
        return nil
    }

    private func spotlightHole(targets: [Int: Anchor<CGRect>], geometry: GeometryProxy) -> CGRect? {
        if tourStep == 0 {
            let input = targets[0].map { geometry[$0] }
            let plus = targets[10].map { geometry[$0] }
            if let input, let plus { return input.union(plus) }
            return input ?? plus
        }
        let anchors = [1: 2, 2: 5, 3: 5]
        guard let index = anchors[tourStep] else { return nil }
        return targets[index].map { geometry[$0] }
    }

    private func row(_ item: Item, firstTarget: Bool) -> some View {
        VStack(spacing: 0) {
            HStack(alignment: dynamicTypeSize.isAccessibilitySize ? .top : .center, spacing: 0) {
                Button {
                    model.toggle(item)
                } label: {
                    Text(item.done ? "[x]" : "[ ]")
                        .frame(minWidth: 44, minHeight: 44)
                        .anchorPreference(key: TourTargets.self, value: .bounds) {
                            firstTarget ? [2: $0] : [:]
                        }
                }
                .accessibilityLabel(item.done ? "Uncheck \(item.name)" : "Check \(item.name)")
                Button {
                    editName = item.name
                    editItem = item
                } label: {
                    if dynamicTypeSize.isAccessibilitySize {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.name)
                                .strikethrough(item.done)
                                .foregroundStyle(item.done ? Color.secondary : Color.primary)
                                .fixedSize(horizontal: false, vertical: true)
                            if let getter = model.getter(item) {
                                Text(getter.text)
                                    .foregroundStyle(.secondary)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .accessibilityLabel(getter.spoken)
                            }
                        }
                        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                    } else {
                        HStack(spacing: 0) {
                            Text(item.name)
                                .strikethrough(item.done)
                                .foregroundStyle(item.done ? Color.secondary : Color.primary)
                            if let getter = model.getter(item) {
                                Text(" · \(getter.text)")
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                                    .accessibilityLabel(getter.spoken)
                            }
                            Spacer(minLength: 0)
                            if let adder = model.adder(item) {
                                Text(adder.initial)
                                    .font(.system(size: 12, weight: .regular, design: .monospaced))
                                    .frame(width: 24, height: 24)
                                    .background(Color.primary.opacity(0.1), in: RoundedRectangle(cornerRadius: 6))
                                    .accessibilityLabel("added by \(adder.name)")
                            }
                        }
                        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                }
                .accessibilityLabel(rowLabel(item))
                VStack(spacing: 2) {
                    if let adder = model.adder(item), dynamicTypeSize.isAccessibilitySize {
                        Text(adder.initial)
                            .font(.system(size: 12, weight: .regular, design: .monospaced))
                            .frame(width: 24, height: 24)
                            .background(Color.primary.opacity(0.1), in: RoundedRectangle(cornerRadius: 6))
                            .accessibilityLabel("added by \(adder.name)")
                    }
                    Button {
                        model.delete(item)
                    } label: {
                        Text("×")
                            .foregroundStyle(.secondary)
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .accessibilityLabel("Delete \(item.name)")
                }
            }
            Divider().overlay(Color.primary.opacity(0.12))
        }
        .id(item.id)
    }

    private func rowLabel(_ item: Item) -> String {
        if let getter = model.getter(item) {
            return "Edit \(item.name), \(getter.spoken)"
        }
        return "Edit \(item.name)"
    }

    private func spotlightOverlay(_ hole: CGRect?, size: CGSize) -> some View {
        let hole = hole?.insetBy(dx: -2, dy: -2)
        let titles = ["checklist", "check off", "lists", "invitations"]
        let captions = [
            "Type a grocery and tap +. Entries stay lowercase and keep multiword names.",
            "Tap [ ] when you pick up an item. Purchased items move to the purchased section and go to home when you tap done shopping.",
            "Open lists to switch between personal and shared lists. Each list keeps its own data and open count. Temporary lists hide restock hints.",
            "Sign in with your email only when you share or join. Links open Wingding and ask before joining."
        ]
        let step = max(0, min(tourStep, titles.count - 1))
        return ZStack(alignment: (hole?.midY ?? 0) > size.height / 2 ? .top : .bottom) {
            Path { path in
                path.addRect(CGRect(origin: .zero, size: size))
                if let hole { path.addRoundedRect(in: hole, cornerSize: CGSize(width: 6, height: 6)) }
            }
            .fill(Color.black.opacity(0.77), style: FillStyle(eoFill: true))
            .accessibilityHidden(true)
            if let hole {
                RoundedRectangle(cornerRadius: 6).stroke(Color.white, lineWidth: 2)
                    .frame(width: hole.width, height: hole.height)
                    .position(x: hole.midX, y: hole.midY)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 8) {
                Text("\(step + 1)/\(titles.count) · \(titles[step])")
                    .accessibilityAddTraits(.isHeader)
                Text(captions[step])
                tourButtons(last: step == titles.count - 1)
            }
            .padding(14)
            .frame(maxWidth: 420)
            .background(Color(white: 0.09), in: RoundedRectangle(cornerRadius: 12))
            .padding(8)
        }
        .foregroundStyle(Color.white)
        .font(.system(.body, design: .monospaced))
    }

    private func tourButtons(last: Bool = false) -> some View {
        HStack {
            Button("skip", action: finishWalkthrough)
            Spacer()
            if tourStep > 0 { Button("back") { tourStep -= 1 } }
            Button(last ? "finish" : "next") {
                if last { finishWalkthrough() } else { tourStep += 1 }
            }
        }
        .buttonStyle(.bordered)
        .tint(.white)
        .frame(minHeight: 44)
    }

    private func finishWalkthrough() {
        walkthroughSeen = true
        tourStep = -1
    }

    private func add() {
        guard !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        model.add(draft)
        draft = ""
    }
}

/// The item's window: edit its words, see who added it, and say "i'll get this".
@MainActor
private struct ItemSheet: View {
    @ObservedObject var model: Grocery
    let item: Item
    @State var startName: String
    let close: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("edit item").font(.title(18)).accessibilityAddTraits(.isHeader)
                    Spacer()
                    Button("done") { close() }.tapTarget()
                }
                TextField("item", text: $startName)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .terminalField()
                    .accessibilityLabel("Item")
                if let adder = model.adder(item) {
                    Text("added by \(adder.name)")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                if model.isSharedActive && model.uid != nil && !item.done {
                    claimSection
                }
                HStack(spacing: 8) {
                    Button("save") {
                        model.edit(item, name: startName)
                        close()
                    }
                    .buttonStyle(OutlineButtonStyle(enabled: !startName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty))
                    .disabled(startName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    Button("cancel") { close() }
                        .buttonStyle(OutlineButtonStyle())
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
        }
        .font(.system(.body, design: .monospaced))
        .background(Color(.systemBackground).ignoresSafeArea())
    }

    @ViewBuilder
    private var claimSection: some View {
        let getter = model.getter(item)
        VStack(alignment: .leading, spacing: 8) {
            if let getter {
                Text(getter.text == "you" ? "you're getting this." : "\(getter.text) is getting this.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            Button(claimButtonLabel(getter?.text)) {
                let on = getter?.text != "you"
                model.claim(item, on: on)
                close()
            }
            .buttonStyle(OutlineButtonStyle())
        }
    }

    private func claimButtonLabel(_ getter: String?) -> String {
        if getter == nil { return "i'll get this" }
        if getter == "you" { return "i can't get this" }
        return "i'll get this instead"
    }
}

@MainActor
private struct RestockView: View {
    @ObservedObject var model: Grocery
    @State private var visible = false

    private var rows: [Nudge] {
        model.suggestions.filter { row in
            !model.items.contains(where: { normalized($0.name) == row.name })
        }
    }

    var body: some View {
        if rows.isEmpty {
            EmptyView()
        } else {
            VStack(alignment: .leading, spacing: 0) {
                if visible {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 0) {
                            Divider().overlay(Color.primary.opacity(0.12))
                            Text("> running low?").padding(.vertical, 6)
                            ForEach(rows) { row in
                                Button {
                                    model.feedback([row], action: "accept")
                                } label: {
                                    HStack {
                                        Text("[+] \(row.name)")
                                        Spacer()
                                        Text("usually every \(row.days)d").font(.footnote).foregroundStyle(.secondary)
                                    }
                                    .frame(minHeight: 44)
                                    .contentShape(Rectangle())
                                }
                                .accessibilityLabel("Add \(row.name), usually every \(row.days) days")
                            }
                            HStack(spacing: 12) {
                                if rows.count > 1 {
                                    Button("[+] add all") { model.feedback(rows, action: "accept") }.tapTarget()
                                }
                                Button("dismiss") { model.feedback(rows, action: "dismiss") }.tapTarget()
                            }
                        }
                    }
                    .frame(maxHeight: 220)
                }
            }
            .task(id: rows.map(\.name).joined(separator: ",")) {
                visible = false
                try? await Task.sleep(for: .milliseconds(450))
                if Task.isCancelled { return }
                visible = true
                try? await Task.sleep(for: .milliseconds(350))
                if !Task.isCancelled { model.feedback(rows, action: "shown") }
            }
        }
    }
}
