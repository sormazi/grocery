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
    @State private var draft = ""
    @State private var showStores = false
    @State private var showLists = false
    @State private var showHome = false
    @State private var editItem: Item?
    @State private var editName = ""
    @State private var purchasedExpanded = false
    @AppStorage("walkthroughSeen") private var walkthroughSeen = false
    @SceneStorage("groceryTourStep") private var tourStep = -1
    @FocusState private var itemFocused: Bool

    private var spotlight: Bool { (0..<7).contains(tourStep) }
    private var permissionSheet: Binding<Bool> {
        Binding(get: { tourStep >= 7 }, set: { if !$0 && tourStep >= 7 { finishWalkthrough() } })
    }

    var body: some View {
        Group {
            if showHome {
                HomeView(model: model, close: { showHome = false }, openLists: { showLists = true })
            } else {
                mainScreen
            }
        }
        .font(.system(.body, design: .monospaced))
        .tint(.white)
        .background(Color.black.ignoresSafeArea())
        .sheet(isPresented: $showStores) { StoresView(model: model) }
        .sheet(isPresented: $showLists) { ListsView(model: model) }
        .sheet(isPresented: permissionSheet) { permissionPageView }
        .alert("Edit item", isPresented: Binding(get: { editItem != nil }, set: { if !$0 { editItem = nil } })) {
            TextField("Item", text: $editName)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            Button("Save") {
                if let item = editItem { model.edit(item, name: editName) }
                editItem = nil
            }
            Button("Cancel", role: .cancel) { editItem = nil }
        }
        .onAppear {
            if !walkthroughSeen && tourStep == -1 && model.openListSignal == 0 {
                if model.items.isEmpty && model.stores.isEmpty { tourStep = 0 }
                else { walkthroughSeen = true }
            }
            model.resume()
        }
        .onChange(of: model.openListSignal) { _, _ in
            finishWalkthrough()
            showStores = false
            showLists = false
            showHome = false
            editItem = nil
        }
        .onChange(of: model.invite) { _, value in
            if !value.isEmpty && !spotlight { showLists = true }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background {
                model.finishSpeech(save: false)
                model.pause()
            }
            if phase == .active {
                model.resume()
            }
        }
        .onChange(of: model.items) { _, items in
            if !items.contains(where: { $0.done }) { purchasedExpanded = false }
        }
    }

    private var activeItems: [Item] { model.items.filter { !$0.done } }
    private var checkedItems: [Item] { model.items.filter { $0.done } }

    private var selectorLabel: String {
        let open = activeItems.count
        return "\(model.activeList.name) · \(open) open"
    }

    private var mainScreen: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .center) {
                Text("grocery")
                    .font(.custom("PressStart2P-Regular", size: 18))
                    .foregroundStyle(.white)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Button {
                    itemFocused = false
                    showLists = true
                } label: {
                    HStack(spacing: 4) {
                        Text(selectorLabel).lineLimit(1)
                        Text("v").font(.caption2)
                    }
                    .padding(.horizontal, 8)
                    .frame(minHeight: 44)
                    .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 8))
                    .tourTarget(5)
                }
                .accessibilityLabel("Lists, current list \(model.activeList.name), \(activeItems.count) open")
            }
            HStack(spacing: 0) {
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
                Button(action: model.toggleMic) {
                    Text(model.listening ? "stop" : (model.transcribing ? "…" : "mic"))
                        .frame(minWidth: 50, minHeight: 44)
                }
                .disabled(model.transcribing && !model.listening)
                .tourTarget(1)
                .accessibilityLabel(model.listening ? "Stop recording" : "Dictate items")
            }
            .padding(.leading, 4)
            .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 8))
            if !spotlight && model.historyNotice {
                HStack(alignment: .center) {
                    Text("grocery now saves list and purchase history on this phone to predict restocks. erase it in stores.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 4)
                    Button("ok", action: model.acknowledgeHistory).tapTarget()
                }
            }
            if !model.status.isEmpty {
                Text(model.status).font(.caption).foregroundStyle(.secondary)
            }
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 0) {
                        if spotlight && activeItems.isEmpty {
                            Text("[ ] milk · example")
                                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                .tourTarget(2)
                        }
                        if !spotlight && !model.review.isEmpty {
                            reviewChoices
                        }
                        ForEach(activeItems) { item in
                            row(item, firstTarget: activeItems.first?.id == item.id)
                        }
                        if !checkedItems.isEmpty {
                            Button {
                                purchasedExpanded.toggle()
                            } label: {
                                Text("\(purchasedExpanded ? "v" : ">") purchased (\(checkedItems.count))")
                                    .frame(minHeight: 44, alignment: .leading)
                            }
                            .accessibilityLabel(purchasedExpanded ? "Collapse purchased" : "Expand purchased")
                            if purchasedExpanded {
                                Button("> confirm purchases", action: model.confirmPurchases)
                                    .frame(minHeight: 44, alignment: .leading)
                                    .accessibilityLabel("Confirm purchases")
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
                    if step == 2 {
                        if let id = activeItems.first?.id { proxy.scrollTo(id, anchor: .top) }
                    }
                }
            }
            if !spotlight && !itemFocused && draft.isEmpty && !showStores && !showLists &&
                !showHome && editItem == nil && model.review.isEmpty && !model.historyNotice {
                RestockView(model: model)
            }
            HStack(spacing: 12) {
                Button("stores (\(model.stores.count))") {
                    itemFocused = false
                    showStores = true
                }
                .tapTarget()
                .tourTarget(3)
                Button("home") {
                    itemFocused = false
                    showHome = true
                }
                .tapTarget()
                .tourTarget(4)
                Button("how to use") {
                    itemFocused = false
                    tourStep = 0
                }
                .tapTarget()
                Spacer(minLength: 4)
                if model.canUndoAdd || model.undoTrip {
                    Button(model.undoTrip ? "undo" : "undo add", action: model.undo)
                        .tapTarget()
                        .accessibilityLabel(model.undoTrip ? "Undo purchases" : "Undo add")
                }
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

    private func spotlightHole(targets: [Int: Anchor<CGRect>], geometry: GeometryProxy) -> CGRect? {
        if tourStep == 0 {
            let input = targets[0].map { geometry[$0] }
            let plus = targets[10].map { geometry[$0] }
            if let input, let plus { return input.union(plus) }
            return input ?? plus
        }
        let anchors = [0: 0, 1: 1, 2: 2, 3: 4, 4: 5, 5: 4, 6: 3]
        guard let index = anchors[tourStep] else { return nil }
        return targets[index].map { geometry[$0] }
    }

    private func row(_ item: Item, firstTarget: Bool) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                Button {
                    model.toggle(item)
                } label: {
                    Text(item.done ? "[x]" : "[ ]")
                        .frame(width: 44, height: 44)
                        .anchorPreference(key: TourTargets.self, value: .bounds) {
                            firstTarget ? [2: $0] : [:]
                        }
                }
                .accessibilityLabel(item.done ? "Uncheck \(item.name)" : "Check \(item.name)")
                Button {
                    editName = item.name
                    editItem = item
                } label: {
                    Text(item.name)
                        .strikethrough(item.done)
                        .foregroundStyle(item.done ? Color.secondary : Color.primary)
                        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .accessibilityLabel("Edit \(item.name)")
                Button {
                    model.delete(item)
                } label: {
                    Text("×")
                        .foregroundStyle(.secondary)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel("Delete \(item.name)")
            }
            Divider().overlay(.white.opacity(0.12))
        }
        .id(item.id)
    }

    private var reviewChoices: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("> review").font(.footnote).foregroundStyle(.secondary).padding(.vertical, 6)
            ForEach(model.review, id: \.self) { name in
                HStack {
                    Text(name).frame(maxWidth: .infinity, alignment: .leading)
                    Button("[+]") { model.reviewItem(name, accept: true) }
                        .tapTarget()
                        .accessibilityLabel("Add \(name)")
                    Button("dismiss") { model.reviewItem(name, accept: false) }
                        .tapTarget()
                        .accessibilityLabel("Dismiss \(name)")
                }
                Divider().overlay(.white.opacity(0.12))
            }
        }
    }

    private var permissionPageView: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    permissionPage
                    if !model.status.isEmpty {
                        Text(model.status).foregroundStyle(.secondary)
                    }
                    tourButtons(last: tourStep == 10)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(20)
            }
            .background(Color.black.ignoresSafeArea())
            .navigationTitle(permissionTitle)
            .navigationBarTitleDisplayMode(.inline)
            .tint(.white)
            .font(.system(.body, design: .monospaced))
            .onAppear { model.refreshReminderPermissions() }
        }
    }

    private var permissionTitle: String {
        switch tourStep {
        case 7: return "notifications"
        case 8: return "precise location"
        case 9: return "background location"
        default: return "test arrival alert"
        }
    }

    @ViewBuilder
    private var permissionPage: some View {
        switch tourStep {
        case 7:
            Text("Show your unchecked groceries in an arrival notification.")
            Text(model.alertsEnabled ? "enabled" : "missing").foregroundStyle(.secondary)
            if !model.alertsEnabled {
                Button("allow notifications", action: model.notificationsForTour).tapTarget()
                Button("open notification settings", action: model.openNotificationSettings).tapTarget()
            } else {
                Button("open notification settings", action: model.openNotificationSettings).tapTarget()
            }
            Text("Focus can silence alerts. Allow Grocery and turn on Time Sensitive notifications in Settings if needed.")
                .font(.footnote).foregroundStyle(.secondary)
        case 8:
            Text("Precise location helps Grocery detect when you reach a saved store.")
            Text(model.preciseEnabled ? "enabled" : "missing").foregroundStyle(.secondary)
            if !model.preciseEnabled {
                Button("allow precise location", action: model.preciseLocationForTour).tapTarget()
                Button("open Grocery settings", action: model.openGrocerySettings).tapTarget()
            } else {
                Button("open Grocery settings", action: model.openGrocerySettings).tapTarget()
            }
            Text("In Settings, turn on Precise Location for Grocery.").font(.footnote).foregroundStyle(.secondary)
        case 9:
            Text("For reminders with the app closed, choose Always in Location settings.")
            Text(model.backgroundEnabled ? "enabled" : "missing").foregroundStyle(.secondary)
            if !model.backgroundEnabled {
                Button("allow background location", action: model.backgroundLocationForTour).tapTarget()
                Button("open Grocery settings", action: model.openGrocerySettings).tapTarget()
            } else {
                Button("open Grocery settings", action: model.openGrocerySettings).tapTarget()
            }
            Text("iOS needs Always and Precise Location for store reminders.").font(.footnote).foregroundStyle(.secondary)
        default:
            Text("Tap the test notification to open your list.")
            Button("Test arrival alert", action: model.testArrivalAlert).tapTarget()
            Text("Optional: allow Grocery through Focus and turn on Time Sensitive notifications in Settings.")
                .font(.footnote).foregroundStyle(.secondary)
        }
    }

    private func spotlightOverlay(_ hole: CGRect?, size: CGSize) -> some View {
        let hole = hole?.insetBy(dx: -2, dy: -2)
        let titles = ["checklist", "voice", "check off", "inventory", "collaboration", "invitations", "store reminders"]
        let captions = [
            "Type a grocery and tap +. Entries stay lowercase and keep multiword names.",
            "Tap mic to dictate. Say 'next' between items. Microphone and speech permissions are requested only when needed.",
            "Tap [ ] when you pick up an item. Purchased items move to the purchased section and home inventory when you confirm.",
            "Open home for inventory by room with have, low or out status and purchase history.",
            "Open lists to switch between personal and shared lists. Each list keeps its own data and unchecked count. Temporary lists hide restock hints.",
            "Sign in with your email, then invite members or accept an invitation. Links open in Grocery and ask before joining.",
            "Save stores by address, coordinates or nearby search. Grocery reminds you when you arrive and can test the alert."
        ]
        let step = max(0, min(tourStep, titles.count - 1))
        return ZStack(alignment: (hole?.midY ?? 0) > size.height / 2 ? .top : .bottom) {
            Path { path in
                path.addRect(CGRect(origin: .zero, size: size))
                if let hole { path.addRoundedRect(in: hole, cornerSize: CGSize(width: 6, height: 6)) }
            }
            .fill(.black.opacity(0.77), style: FillStyle(eoFill: true))
            .accessibilityHidden(true)
            if let hole {
                RoundedRectangle(cornerRadius: 6).stroke(.white, lineWidth: 2)
                    .frame(width: hole.width, height: hole.height)
                    .position(x: hole.midX, y: hole.midY)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 8) {
                Text("\(step + 1)/7 · \(titles[step])")
                    .accessibilityAddTraits(.isHeader)
                Text(captions[step])
                tourButtons()
            }
            .padding(14)
            .frame(maxWidth: 420)
            .background(Color(white: 0.09), in: RoundedRectangle(cornerRadius: 12))
            .padding(8)
        }
        .foregroundStyle(.white)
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
                            Divider().overlay(.white.opacity(0.12))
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
