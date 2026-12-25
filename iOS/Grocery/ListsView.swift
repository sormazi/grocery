import SwiftUI
import UIKit

@MainActor
struct ListsView: View {
    @ObservedObject var model: Grocery
    @Environment(\.dismiss) private var dismiss
    @State private var email = ""
    @State private var code = ""
    @State private var link = ""
    @State private var inviteText = ""
    @State private var newName = ""
    @State private var newTemporary = false
    @State private var renameName = ""
    @State private var showRename = false
    @State private var confirmAction = ""
    @State private var confirmArgument = ""
    @State private var importPreview: PersonalImportPreview?
    @State private var previewBusy = false

    private var emailValid: Bool { validEmail(email) }
    private var inviteToken: String? { inviteCode(inviteText) }
    private var canRetry: Bool {
        !model.busy && !model.retryCommand.isEmpty && !model.message.isEmpty &&
            model.message != "use the code or link from your email" &&
            model.message != "personal items copied" &&
            model.message != "account deleted" &&
            model.message != "sync pending changes first"
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .center) {
                    Text("lists")
                        .font(.custom("PressStart2P-Regular", size: 18))
                        .accessibilityAddTraits(.isHeader)
                    Spacer()
                    Button("done") { dismiss() }.tapTarget()
                }
                Text("personal and shared lists · offline edits sync per list.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                ForEach(model.lists) { entry in
                    Button {
                        model.selectList(id: entry.id)
                    } label: {
                        HStack(spacing: 8) {
                            Text(entry.id == model.activeListId ? "[x]" : "[ ]")
                            Text(entry.name + (entry.temporary ? " · temporary" : ""))
                                .lineLimit(1)
                            Spacer()
                            Text(countLabel(entry)).font(.footnote).foregroundStyle(.secondary)
                        }
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                    }
                    .disabled(model.busy)
                    .accessibilityLabel("\(entry.name)\(entry.temporary ? ", temporary" : ""), \(entry.id == model.activeListId ? "active" : "inactive"), \(countLabel(entry))")
                    Divider().overlay(.white.opacity(0.12))
                }
                listControls
                createListForm
                Divider().overlay(.white.opacity(0.12))
                householdSection
                if model.account.configured {
                    Divider().overlay(.white.opacity(0.12))
                    invitationSection
                }
                footerMessages
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
        }
        .background(Color.black.ignoresSafeArea())
        .font(.system(.body, design: .monospaced))
        .tint(.white)
        .buttonStyle(.plain)
        .onAppear {
            inviteText = model.invite
            model.updateLocalCounts()
            if let uid = model.uid { model.refreshInactiveCounts(user: uid) }
        }
        .onChange(of: model.invite) { _, value in
            if value.isEmpty {
                if inviteCode(inviteText) != nil { inviteText = "" }
            } else {
                inviteText = value
            }
        }
        .onChange(of: model.uid) { _, value in
            if value == nil {
                code = ""
                link = ""
                importPreview = nil
            }
        }
        .sheet(item: $model.shareInvite) { item in
            ShareSheet(items: [item.text])
        }
        .alert(confirmTitle, isPresented: Binding(get: { !confirmAction.isEmpty },
                                                 set: { if !$0 { confirmAction = ""; confirmArgument = "" } })) {
            Button(confirmAction == "join" ? "join" : "confirm", role: confirmRole) {
                let action = confirmAction
                let argument = confirmArgument
                confirmAction = ""
                confirmArgument = ""
                switch action {
                case "join": model.acceptInvite(argument)
                case "remove": model.run("remove", arg: argument)
                case "leave": model.run("leave")
                case "drop_list": model.run("drop_list")
                case "delete": model.run("delete")
                default: break
                }
            }
            Button("Cancel", role: .cancel) {
                confirmAction = ""
                confirmArgument = ""
            }
        } message: {
            Text(confirmBody)
        }
    }

    private func countLabel(_ entry: ListSummary) -> String {
        if entry.id == model.activeListId {
            return "\(model.items.filter { !$0.done }.count) open"
        }
        if let unchecked = entry.unchecked { return "\(unchecked) open" }
        return "–"
    }

    @ViewBuilder
    private var listControls: some View {
        if model.activeListId != nil {
            if model.isOwner {
                Button("> rename list") {
                    renameName = model.activeList.name
                    showRename = true
                }
                .tapTarget()
                .disabled(model.busy)
                if model.members.contains(where: { $0.id != model.uid }) {
                    Text("remove other members before deleting this list or account.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                Button("> delete list") { confirmAction = "drop_list" }
                    .tapTarget()
                    .disabled(model.busy)
                .alert("rename list", isPresented: $showRename) {
                    TextField("list name", text: $renameName)
                    Button("Save") { model.renameList(name: renameName) }
                    Button("Cancel", role: .cancel) {}
                }
            } else {
                Button("> leave list") { confirmAction = "leave" }
                    .tapTarget()
                    .disabled(model.busy)
            }
        }
    }

    private var createListForm: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("create list").font(.footnote).foregroundStyle(.secondary)
            TextField("list name", text: $newName)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .terminalField()
                .disabled(model.busy)
                .accessibilityLabel("New list name")
            Button(newTemporary ? "[x] temporary" : "[ ] temporary") { newTemporary.toggle() }
                .tapTarget()
                .disabled(model.busy)
                .accessibilityLabel("Temporary list\(newTemporary ? ", selected" : "")")
            Text("temporary lists hide restock hints.").font(.footnote).foregroundStyle(.secondary)
            Button("> create list") {
                let valid = listName(newName) != nil
                model.createList(name: newName, temporary: newTemporary)
                if valid {
                    newName = ""
                    newTemporary = false
                }
            }
            .tapTarget()
            .disabled(model.busy || newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }

    @ViewBuilder
    private var householdSection: some View {
        Text("household").font(.custom("PressStart2P-Regular", size: 14)).accessibilityAddTraits(.isHeader)
        if !model.account.configured {
            Text("account and shared lists are unavailable in this build. local shopping still works.")
                .font(.footnote)
                .foregroundStyle(.secondary)
        } else if model.uid == nil {
            signInForm
        } else {
            signedInSection
        }
    }

    private var signInForm: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("sign in or recover with your email. personal lists stay on this phone.")
                .font(.footnote)
                .foregroundStyle(.secondary)
            TextField("email", text: $email)
                .keyboardType(.emailAddress)
                .textContentType(.emailAddress)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .terminalField()
                .disabled(model.busy)
                .accessibilityLabel("Email")
            if !email.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !emailValid {
                Text("enter a valid email address").font(.footnote).foregroundStyle(.secondary)
            }
            Button(model.emailSent ? "> resend email" : "> send email") {
                model.run("otp", email: email.trimmingCharacters(in: .whitespacesAndNewlines))
            }
            .tapTarget()
            .disabled(!emailValid || model.busy)
            if model.emailSent || emailValid {
                Text("check your email for a 6–8 digit code or a sign-in link. paste either one here.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                TextField("code", text: $code)
                    .keyboardType(.numberPad)
                    .textContentType(.oneTimeCode)
                    .terminalField()
                    .disabled(model.busy)
                    .accessibilityLabel("Email code")
                    .onChange(of: code) { _, value in
                        let filtered = String(value.filter { $0.isNumber }.prefix(8))
                        if filtered != code { code = filtered }
                    }
                Button("> sign in with code") {
                    model.run("verify", arg: code, email: email.trimmingCharacters(in: .whitespacesAndNewlines))
                }
                .tapTarget()
                .disabled(!emailValid || code.isEmpty || model.busy)
                TextField("or paste the email link", text: $link)
                    .keyboardType(.URL)
                    .textContentType(.URL)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .terminalField()
                    .disabled(model.busy)
                    .accessibilityLabel("Email sign-in link")
                Button("> sign in with link") {
                    model.run("verify", arg: link.trimmingCharacters(in: .whitespacesAndNewlines),
                              email: email.trimmingCharacters(in: .whitespacesAndNewlines))
                }
                .tapTarget()
                .disabled(!emailValid || link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || model.busy)
            }
        }
    }

    private var signedInSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("signed in").font(.footnote).foregroundStyle(.secondary)
            HStack(spacing: 12) {
                Button("sign out") { model.run("logout") }.tapTarget().disabled(model.busy)
                Button("delete account") { confirmAction = "delete" }.tapTarget().disabled(model.busy)
            }
            if model.activeListId != nil {
                Text("you · \(model.isOwner ? "owner" : "member")").font(.footnote).foregroundStyle(.secondary)
                Text("members").font(.footnote).foregroundStyle(.secondary)
                ForEach(model.members) { member in
                    HStack {
                        Text("\(member.name.isEmpty ? String(member.id.prefix(8)) : member.name)\(member.id == model.uid ? " · you" : "")\(member.id == model.ownerId ? " · owner" : "")")
                            .frame(maxWidth: .infinity, alignment: .leading)
                        if model.isOwner && member.id != model.uid {
                            Button("remove") {
                                confirmArgument = member.id
                                confirmAction = "remove"
                            }
                            .tapTarget()
                            .disabled(model.busy)
                            .accessibilityLabel("Remove \(member.name)")
                        }
                    }
                    .frame(minHeight: 40)
                }
                if model.isOwner {
                    Button("> invite member · link expires in 24h") { model.run("invite") }
                        .tapTarget()
                        .disabled(model.busy)
                }
                if !model.outgoingInvite.isEmpty {
                    Text("invite code: \(model.outgoingInvite)")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                    HStack(spacing: 12) {
                        Button("copy invite code") { UIPasteboard.general.string = model.outgoingInvite }
                            .tapTarget()
                        Button("share invite") {
                            let code = model.outgoingInvite
                            model.shareInvite = ShareItem(text: "Join my grocery list: grocerylist://join/\(code)\nCode: \(code)")
                        }
                        .tapTarget()
                    }
                }
                Text("shared list, home inventory and purchase history · personal stores and reminders stay here.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                importSection
            }
        }
    }

    @ViewBuilder
    private var importSection: some View {
        if let preview = importPreview {
            Text("will copy \(preview.listItems) list items · \(preview.homeItems) home items · \(preview.purchases) purchases")
                .font(.footnote)
            Text("\(preview.overlaps) matching entries will be skipped.")
                .font(.footnote)
                .foregroundStyle(.secondary)
            Text("purchase history is included when tied to current home items. stores, reminders and device settings stay personal.")
                .font(.footnote)
                .foregroundStyle(.secondary)
            HStack(spacing: 12) {
                Button("> confirm copy") {
                    model.importPersonal(preview)
                    importPreview = nil
                }
                .tapTarget()
                .disabled(preview.listItems + preview.homeItems + preview.purchases == 0 || model.busy)
                Button("cancel") { importPreview = nil }.tapTarget()
            }
        } else {
            Button(previewBusy ? "reading personal data…" : "> preview personal data import") {
                previewBusy = true
                importPreview = model.personalImportPreview()
                previewBusy = false
            }
            .tapTarget()
            .disabled(previewBusy || model.busy)
        }
    }

    private var invitationSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("invitation").font(.footnote).foregroundStyle(.secondary)
            TextField("invite link or code", text: $inviteText)
                .keyboardType(.URL)
                .textContentType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .terminalField()
                .disabled(model.busy)
                .accessibilityLabel("Invite link or code")
            if !inviteText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && inviteToken == nil {
                Text("invite link or code is not valid.").font(.footnote).foregroundStyle(.secondary)
            }
            if model.uid == nil && inviteToken != nil {
                Text("sign in before joining · this invite stays here.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            if let token = inviteToken {
                Button("> review invite") {
                    confirmArgument = token
                    confirmAction = "join"
                }
                .tapTarget()
                .disabled(model.uid == nil || model.busy)
            }
            if !model.invite.isEmpty {
                Button("dismiss invite") {
                    model.dismissInvite()
                    inviteText = ""
                }
                .tapTarget()
                .disabled(model.busy)
            }
        }
    }

    @ViewBuilder
    private var footerMessages: some View {
        if model.offline {
            Text("offline · changes will retry when connected").font(.footnote).foregroundStyle(.secondary)
        }
        if model.busy {
            Text("working…").font(.footnote).foregroundStyle(.secondary)
        }
        if !model.message.isEmpty {
            Text(model.message).font(.footnote)
            if canRetry {
                Button("retry", action: model.retryFailed).tapTarget().disabled(model.busy)
            }
        }
    }

    private var confirmRole: ButtonRole? {
        confirmAction == "join" ? nil : .destructive
    }

    private var confirmTitle: String {
        switch confirmAction {
        case "join": return "join list?"
        case "remove": return "remove member?"
        case "leave": return "leave list?"
        case "drop_list": return "delete list?"
        case "delete": return "delete account?"
        default: return ""
        }
    }

    private var confirmBody: String {
        switch confirmAction {
        case "join":
            return "The list shares its list, home inventory and purchase history with its members. Your personal data stays here until you separately preview and confirm a copy. Saved stores, reminders and device settings stay personal."
        case "remove":
            return "This member will lose access to this list. Shared data remains for the other members."
        case "leave":
            return "You will lose access to this list's shared list and home inventory. Your personal data stays on this phone."
        case "drop_list":
            if model.isOwner && model.members.contains(where: { $0.id != model.uid }) {
                return "As owner, remove other members first. Deleting removes this shared list. Your personal data stays on this phone."
            }
            return "Deleting removes this shared list. Your personal data stays on this phone."
        case "delete":
            return "This permanently deletes your account. If you own a shared list, its shared data may also be deleted. Your personal data on this phone stays here."
        default:
            return ""
        }
    }
}

