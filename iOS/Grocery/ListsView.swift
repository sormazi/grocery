import SwiftUI
import UIKit

@MainActor
struct ListsView: View {
    @ObservedObject var model: Grocery
    let onReviewInvite: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var showCreate = false
    @State private var createName = ""
    @State private var createTemporary = false
    @State private var joinExpanded = false
    @State private var joinText = ""
    @State private var settingsOpen = false
    @State private var renameName = ""
    @State private var confirm = ""
    @State private var removing = ""
    @State private var showAccount = false
    @State private var accountReason = ""
    @State private var pendingCreate: (name: String, temporary: Bool)?
    @State private var preview: PersonalImportPreview?
    @State private var previewBusy = false

    private var createNamed: Bool { listName(createName.trimmingCharacters(in: .whitespacesAndNewlines)) != nil }
    private var joinToken: String? { inviteCode(joinText) }
    private var ownsActive: Bool { model.uid != nil && model.isOwner }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("lists")
                            .font(.title(18))
                            .accessibilityAddTraits(.isHeader)
                        if model.account.configured && model.busy {
                            Text("loading…").foregroundStyle(.secondary)
                        }
                    }
                    Spacer(minLength: 8)
                    Button("done") { dismiss() }.tapTarget().foregroundStyle(Color.primary)
                }
                if model.account.configured && !model.busy {
                    if model.offline && model.uid != nil {
                        statusNote("offline · changes go out when you're back online.")
                    } else if !model.message.isEmpty && model.message != Grocery.otpSentMessage && model.message != Grocery.signInToJoin {
                        statusNote(friendlyMessage(model.message))
                        if canRetry {
                            Button("retry", action: model.retryFailed).tapTarget().disabled(model.busy)
                        }
                    }
                }
                if !model.invite.isEmpty {
                    Button("> invited to a list · review") {
                        onReviewInvite()
                    }
                    .tapTarget()
                    .foregroundStyle(Color.notice)
                    .disabled(model.busy)
                }

                ForEach(model.lists) { entry in
                    let current = entry.id == model.activeListId
                    Button {
                        model.selectList(id: entry.id)
                        dismiss()
                    } label: {
                        HStack(alignment: .center) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text((current ? "[x] " : "[ ] ") + entry.name)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)
                                Text("    " + listKind(entry))
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Text(countLabel(entry))
                                .font(.footnote)
                        }
                        .frame(minHeight: 48)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(model.busy)
                    .accessibilityLabel("\(listDisplayName(entry)), \(countLabel(entry))\(current ? ", selected" : "")")
                    Divider().overlay(Color.primary.opacity(0.12))
                }

                if model.activeListId != nil && ownsActive && !showCreate {
                    Button("invite") { model.run("invite", options: ["group": true]) }
                        .buttonStyle(NoticeButtonStyle(enabled: !model.busy))
                        .disabled(model.busy)
                    Text("anyone with the link can see this list and add to it until you turn it off. if they join, they also see its home and history.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    if model.inviteLinkOn && !model.outgoingInvite.isEmpty {
                        Text("invite link: \(inviteBase)\(model.outgoingInvite)")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                    }
                    if model.inviteLinkOn {
                        Button("> turn off link") { confirm = "link" }
                            .tapTarget()
                            .disabled(model.busy)
                    }
                }

                if showCreate {
                    createForm
                } else {
                    Button("> new list") { showCreate = true }
                        .tapTarget()
                        .disabled(model.busy)
                    if model.account.configured {
                        joinCodeEntry
                    }
                    FoldRow(text: "list settings", open: settingsOpen) { settingsOpen.toggle() }
                    if settingsOpen { listSettings }
                }

                if model.account.configured {
                    Divider().overlay(Color.primary.opacity(0.12))
                    Button(model.uid == nil ? "> sign in" : "> account") {
                        accountReason = ""
                        showAccount = true
                    }
                    .tapTarget()
                    .disabled(model.busy)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
        }
        .font(.system(.body, design: .monospaced))
        .background(Color(.systemBackground).ignoresSafeArea())
        .sheet(item: $model.shareInvite) { item in
            ShareSheet(items: [item.text])
        }
        .sheet(isPresented: $showAccount) {
            AccountView(model: model, reason: accountReason, onClose: { showAccount = false })
        }
        .onAppear {
            renameName = model.activeList.name
            model.updateLocalCounts()
            if let uid = model.uid { model.refreshInactiveCounts(user: uid) }
        }
        .onChange(of: model.activeListId) { _, _ in
            renameName = model.activeList.name
            preview = nil
            settingsOpen = false
        }
        .onChange(of: model.uid) { _, uid in
            if uid != nil {
                showAccount = false
                if let pending = pendingCreate {
                    pendingCreate = nil
                    model.createList(name: pending.name, temporary: pending.temporary)
                    showCreate = false
                    createName = ""
                    createTemporary = false
                }
            } else {
                renameName = model.activeList.name
            }
        }
        .alert(confirmTitle, isPresented: Binding(get: { !confirm.isEmpty },
                                                 set: { if !$0 { confirm = "" } })) {
            Button(confirm == "delete" ? "delete" : (confirm == "leave" ? "leave" : (confirm == "link" ? "turn off" : "remove")),
                   role: .destructive) {
                let action = confirm
                confirm = ""
                switch action {
                case "leave": model.run("leave")
                case "delete": model.deleteList()
                case "link": model.run("uninvite")
                case "remove":
                    let id = removing
                    removing = ""
                    model.run("remove", arg: id)
                default: break
                }
            }
            Button("cancel", role: .cancel) { confirm = ""; removing = "" }
        } message: {
            Text(confirmBody)
        }
    }

    private var canRetry: Bool {
        !model.busy && !model.retryCommand.isEmpty && !model.message.isEmpty &&
            model.message != Grocery.otpSentMessage && friendlyMessage(model.message) != "personal items copied"
    }

    private func statusNote(_ text: String) -> some View {
        Text(text)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.updatesFrequently)
    }

    private func listKind(_ entry: ListSummary) -> String {
        if entry.id == nil {
            return entry.temporary ? "only you · temporary" : "only you"
        }
        return entry.temporary ? "temporary" : "shared"
    }

    private func listDisplayName(_ entry: ListSummary) -> String {
        if entry.id == nil && entry.name == "personal" { return "personal list" }
        if entry.id == nil { return entry.name }
        return entry.temporary ? "shared · \(entry.name) · temporary" : "shared · \(entry.name)"
    }

    private func countLabel(_ entry: ListSummary) -> String {
        if entry.id == model.activeListId {
            return "\(model.items.filter { !$0.done }.count) open"
        }
        if let unchecked = entry.unchecked { return "\(unchecked) open" }
        return "– open"
    }

    private func create() -> Bool {
        let clean = createName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard listName(clean) != nil, !model.busy else { return false }
        if model.uid == nil {
            pendingCreate = (name: clean, temporary: createTemporary)
            accountReason = "sign in to share \"\(clean)\"."
            showAccount = true
            return false
        }
        model.createList(name: clean, temporary: createTemporary)
        return true
    }

    private var createForm: some View {
        VStack(alignment: .leading, spacing: 8) {
            TextField("list name", text: $createName)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .terminalField()
                .disabled(model.busy)
                .accessibilityLabel("List name")
            if createName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false,
               listName(createName.trimmingCharacters(in: .whitespacesAndNewlines)) == nil {
                Text("use 1–48 characters").font(.footnote).foregroundStyle(.secondary)
            }
            if model.account.configured {
                Text("members and wingding's operators can see its items, home and history." + (model.uid == nil ? " you'll sign in first." : ""))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            ToggleRow(text: "temporary · no restock ideas", on: createTemporary, enabled: !model.busy) {
                createTemporary.toggle()
            }
            HStack(spacing: 8) {
                Button("cancel") {
                    showCreate = false
                    createName = ""
                    createTemporary = false
                }
                .buttonStyle(OutlineButtonStyle())
                .disabled(model.busy)
                Button("create") {
                    if create() {
                        showCreate = false
                        createName = ""
                        createTemporary = false
                    }
                }
                .buttonStyle(NoticeButtonStyle(enabled: !model.busy && createNamed))
                .disabled(model.busy || !createNamed)
            }
        }
    }

    @ViewBuilder
    private var joinCodeEntry: some View {
        if !joinExpanded {
            Button("> join with code") { joinExpanded = true }
                .tapTarget()
                .disabled(model.busy)
        } else {
            VStack(alignment: .leading, spacing: 8) {
                TextField("invite link or code", text: $joinText)
                    .keyboardType(.URL)
                    .textContentType(.URL)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .terminalField()
                    .disabled(model.busy)
                    .accessibilityLabel("Invite link or code")
                if !joinText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && joinToken == nil {
                    Text("check the link or code.").font(.footnote).foregroundStyle(.secondary)
                }
                HStack(spacing: 8) {
                    Button("> continue") {
                        if let token = joinToken {
                            let text = token
                            joinExpanded = false
                            joinText = ""
                            model.offerInvite(text)
                            onReviewInvite()
                        }
                    }
                    .tapTarget()
                    .disabled(model.busy || joinToken == nil)
                    Button("cancel") {
                        joinExpanded = false
                        joinText = ""
                    }
                    .tapTarget()
                    .disabled(model.busy)
                }
            }
        }
    }

    @ViewBuilder
    private var listSettings: some View {
        let active = model.activeList
        let shared = active.id != nil
        VStack(alignment: .leading, spacing: 8) {
            if !shared || ownsActive {
                TextField("list name", text: $renameName)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .terminalField()
                    .disabled(shared && model.busy)
                    .accessibilityLabel("List name")
                let clean = renameName.trimmingCharacters(in: .whitespacesAndNewlines)
                let changed = clean != active.name
                if changed && listName(clean) == nil {
                    Text("use 1–48 characters").font(.footnote).foregroundStyle(.secondary)
                }
                if changed {
                    HStack(spacing: 8) {
                        Button("save") {
                            model.renameList(name: clean)
                            renameName = clean
                        }
                        .buttonStyle(OutlineButtonStyle(enabled: listName(clean) != nil && !(shared && model.busy)))
                        .disabled(listName(clean) == nil || (shared && model.busy))
                        Button("cancel") {
                            renameName = active.name
                        }
                        .buttonStyle(OutlineButtonStyle())
                    }
                }
            } else {
                Text("only the owner can rename this list.").font(.footnote).foregroundStyle(.secondary)
            }

            if shared {
                if model.members.isEmpty {
                    Text(model.offline ? "members show when you're online." : "loading members…")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                ForEach(model.members) { member in
                    let you = member.id == model.uid
                    let label = member.name.isEmpty ? String(member.id.prefix(8)) : member.name
                    Divider().overlay(Color.primary.opacity(0.12))
                    HStack(spacing: 12) {
                        Text(String(label.prefix(1)).uppercased())
                            .frame(width: 32, height: 32)
                            .background(Color.primary.opacity(0.1), in: RoundedRectangle(cornerRadius: 6))
                            .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(label).lineLimit(1)
                            Text([you ? "you" : nil, member.id == active.ownerId ? "owner" : nil,
                                  (!you && model.present.contains(member.id)) ? "here now" : nil]
                                .compactMap { $0 }.joined(separator: ", "))
                                .font(.footnote)
                                .foregroundStyle(model.activeListId != nil && model.present.contains(member.id) && !you ? Color.notice : Color.secondary)
                        }
                        .accessibilityElement(children: .combine)
                        Spacer()
                        if ownsActive && !you {
                            Button("remove") {
                                removing = member.id
                                confirm = "remove"
                            }
                            .tapTarget()
                            .disabled(model.busy)
                            .accessibilityLabel("remove \(label)")
                        }
                    }
                    .frame(minHeight: 52)
                }

                copyPersonal
                Button(ownsActive ? "> delete list" : "> leave list") {
                    confirm = ownsActive ? "delete" : "leave"
                }
                .tapTarget()
                .foregroundStyle(.secondary)
                .disabled(model.busy)
            }
        }
    }

    @ViewBuilder
    private var copyPersonal: some View {
        if let found = preview {
            let total = found.listItems + found.homeItems + found.purchases
            Text(total == 0 ? "nothing new to copy."
                 : "members will see \(found.listItems) list items, \(found.homeItems) home items and \(found.purchases) purchases." +
                    (found.overlaps > 0 ? " \(found.overlaps) already here are skipped." : ""))
                .font(.footnote)
                .foregroundStyle(.secondary)
            HStack(spacing: 8) {
                if total > 0 {
                    Button("copy") {
                        model.importPersonal(found)
                        preview = nil
                    }
                    .buttonStyle(OutlineButtonStyle())
                }
                Button("cancel") { preview = nil }.tapTarget()
            }
        } else {
            Button(previewBusy ? "checking…" : "> copy personal items") {
                previewBusy = true
                preview = model.personalImportPreview()
                previewBusy = false
            }
            .tapTarget()
            .disabled(previewBusy || model.busy)
        }
    }

    private var confirmTitle: String {
        switch confirm {
        case "delete": return "delete list?"
        case "leave": return "leave list?"
        case "link": return "turn off link?"
        case "remove":
            let member = model.members.first(where: { $0.id == removing })
            let label = (member?.name.isEmpty == false ? member?.name : nil) ?? "member"
            return "remove \(label)?"
        default: return ""
        }
    }

    private var confirmBody: String {
        switch confirm {
        case "delete":
            return "every member loses this list, its home items and history. this can't be undone."
        case "leave":
            return "you lose access to its items, home and history. you need a new invite to come back."
        case "link":
            return "this link stops working for good. members stay, and you can make a new link."
        case "remove":
            return "they lose access to this list. its items stay."
        default:
            return ""
        }
    }
}
