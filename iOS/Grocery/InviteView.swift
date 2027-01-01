import SwiftUI

/// Email, then the code from that email. The words and order follow the Android screen.
@MainActor
struct SignInPanel: View {
    @ObservedObject var model: Grocery
    let reason: String
    var join = false
    @State private var email = ""
    @State private var emailLeft = false
    @State private var code = ""
    @State private var sentAt = Date.distantPast
    @State private var entering = false
    @State private var help = false
    @State private var sending = false
    @State private var left = 0

    private var emailValid: Bool { validEmail(email) }
    private var emailWrong: Bool { emailLeft && !email.trimmingCharacters(in: .whitespaces).isEmpty && !emailValid }
    private var busy: Bool { model.busy }
    private var errorText: String? {
        guard !busy, !model.message.isEmpty, model.message != Grocery.otpSentMessage,
              model.message != Grocery.signInToJoin else { return nil }
        return friendlyMessage(model.message)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !entering {
                if !reason.isEmpty && !join {
                    Text(reason).foregroundStyle(.secondary)
                }
                TextField("email", text: $email)
                    .keyboardType(.emailAddress)
                    .textContentType(.emailAddress)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .terminalField()
                    .disabled(busy)
                    .accessibilityLabel("Email")
                    .onSubmit(send)
                    .onChange(of: email) { _, _ in
                        if emailLeft { emailLeft = false }
                    }
                if emailWrong {
                    Text("use a full address, like name@example.com")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                if let errorText { statusNote(errorText) }
                Button(busy ? "sending…" : "send code", action: send)
                    .buttonStyle(NoticeButtonStyle(enabled: emailValid && !busy))
                    .disabled(!emailValid || busy)
                if emailValid {
                    Button("> have a code") { entering = true }
                        .tapTarget()
                        .disabled(busy)
                }
            } else {
                statusNote(sentAt > .distantPast ? "code sent to \(email.trimmingCharacters(in: .whitespaces))" : "code for \(email.trimmingCharacters(in: .whitespaces))")
                TextField("code", text: Binding(get: { code }, set: { enter($0) }))
                    .keyboardType(.numberPad)
                    .textContentType(.oneTimeCode)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .terminalField()
                    .disabled(busy)
                    .accessibilityLabel("Code")
                    .onSubmit { verify(code) }
                if let errorText { statusNote(errorText) }
                Button(busy && !sending ? "signing in…" : "sign in") { verify(code) }
                    .buttonStyle(NoticeButtonStyle(enabled: codeReady && !busy))
                    .disabled(!codeReady || busy)
                Button(resendLabel) {
                    sending = true
                    model.run("otp", email: email.trimmingCharacters(in: .whitespaces))
                }
                .tapTarget()
                .disabled(left > 0 || busy)
                Button("> change email") {
                    entering = false
                    code = ""
                    model.message = ""
                }
                .tapTarget()
                .disabled(busy)
                FoldRow(text: "no code?", open: help) { help.toggle() }
                if help {
                    Text("check spam. if the email has a link instead, copy it and paste it above.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .onChange(of: model.emailSent) { _, sent in
            if sent {
                entering = true
                code = ""
                sentAt = Date()
                sending = false
            }
        }
        .onChange(of: model.busy) { _, working in
            if !working { sending = false }
        }
        .onChange(of: model.uid) { _, newUid in
            if newUid != nil {
                entering = false
                model.emailSent = false
            }
        }
        .task(id: sentAt) {
            while !Task.isCancelled {
                let remain = max(0, Int(ceil(sentAt.addingTimeInterval(60).timeIntervalSinceNow)))
                left = sentAt > .distantPast ? remain : 0
                if remain == 0 { break }
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }

    private var codeReady: Bool {
        let clean = code.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.hasPrefix("https://") { return clean.count > 20 }
        return clean.count >= 6
    }

    private var resendLabel: String {
        if busy && sending { return "sending…" }
        if left > 0 { return "resend in \(left)s" }
        if sentAt > .distantPast { return "> resend" }
        return "> send code"
    }

    private func statusNote(_ text: String) -> some View {
        Text(text)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.updatesFrequently)
    }

    private func cleanCode(_ value: String) -> String {
        let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("https://") { return String(text.prefix(4096)) }
        return String(text.filter { $0.isNumber }.prefix(8))
    }

    private func enter(_ value: String) {
        let before = code
        let next = cleanCode(value)
        code = next
        guard next != before else { return }
        let pasted = next.count - before.count > 1
        let complete: Bool
        if next.hasPrefix("https://") { complete = pasted }
        else { complete = next.count == 8 || (pasted && next.count >= 6) }
        if complete, emailValid, !busy { verify(next) }
    }

    private func send() {
        emailLeft = true
        if emailValid && !busy {
            sending = true
            model.run("otp", email: email.trimmingCharacters(in: .whitespaces))
        }
    }

    private func verify(_ value: String) {
        let clean = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if emailValid && !clean.isEmpty && !busy {
            sending = false
            model.run("verify", arg: clean, email: email.trimmingCharacters(in: .whitespaces))
        }
    }
}

/// Signing in, signing out and deleting the account.
@MainActor
struct AccountView: View {
    @ObservedObject var model: Grocery
    let reason: String
    var onClose: (() -> Void)? = nil
    @State private var confirmDelete = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if let onClose {
                    HStack(alignment: .top) {
                        Text("account").font(.title(18))
                        Spacer(minLength: 8)
                        Button("done") { onClose() }.tapTarget().foregroundStyle(Color.primary)
                    }
                }
                if !model.account.configured {
                    Text("sign-in isn't available in this version.").foregroundStyle(.secondary)
                } else if model.uid == nil {
                    SignInPanel(model: model,
                                reason: reason.isEmpty ? "sign in to share lists. your personal list works without it." : reason)
                } else {
                    Text(model.busy ? "working…" : (friendlyMessage(model.message).isEmpty ? "signed in" : friendlyMessage(model.message)))
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button("> sign out") { model.run("logout") }
                        .tapTarget()
                        .disabled(model.busy)
                    Button("> delete account") { confirmDelete = true }
                        .tapTarget()
                        .foregroundStyle(.secondary)
                        .disabled(model.busy)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
        }
        .font(.system(.body, design: .monospaced))
        .background(Color(.systemBackground).ignoresSafeArea())
        .alert("delete account?", isPresented: $confirmDelete) {
            Button("delete", role: .destructive) { model.run("delete") }
            Button("cancel", role: .cancel) {}
        } message: {
            Text("this can't be undone. lists you own are deleted too, so remove their other members first. your personal list stays on this phone.")
        }
    }
}

/// An invite, before anything else the app asks. Signing in is part of it, and joining follows by itself.
@MainActor
struct InviteView: View {
    @ObservedObject var model: Grocery
    let onClose: () -> Void
    @State private var signingIn = false

    private var code: String { model.invite }
    private var ended: Bool { model.inviteState == .ended }
    private var configured: Bool { model.account.configured }
    private var usable: Bool { configured && !ended }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 8) {
                    if !ended {
                        Text((model.inviteCard?.from ?? "").isEmpty ? "you're invited to" : "\(model.inviteCard?.from ?? "") invited you to")
                            .foregroundStyle(.secondary)
                    }
                    Text(ended ? "link ended" : (model.inviteCard?.name ?? "a shared list"))
                        .font(.title(18))
                        .accessibilityAddTraits(.isHeader)
                    if let card = model.inviteCard {
                        Text(cardLine(card)).foregroundStyle(.secondary)
                    } else if model.inviteState == .loading && configured {
                        Text("loading…").foregroundStyle(.secondary)
                    }
                }
                .accessibilityElement(children: .combine)

                if !configured {
                    Text("sharing isn't available in this version.")
                } else if ended {
                    statusNote("it was turned off or replaced. ask for a new one.")
                } else {
                    if model.inviteState == .offline {
                        statusNote("can't load the invite. check your connection.")
                    }
                    Text("members and wingding's operators can see its items, home and history. members can't see your personal list.")
                        .foregroundStyle(.secondary)
                    if model.uid != nil && !model.busy && !model.message.isEmpty && model.message != Grocery.signInToJoin {
                        statusNote(friendlyMessage(model.message))
                    }
                }

                if usable && model.uid == nil {
                    SignInPanel(model: model, reason: "sign in to join.", join: true)
                }

                if !usable {
                    Button("ok") {
                        model.dismissInvite()
                        onClose()
                    }
                    .buttonStyle(NoticeButtonStyle())
                } else {
                    if model.inviteState == .offline {
                        Button("try again") { model.look() }
                            .buttonStyle(OutlineButtonStyle())
                            .disabled(model.busy)
                    }
                    if model.uid != nil {
                        Button(model.busy ? "joining…" : "join") { model.acceptInvite(code) }
                            .buttonStyle(NoticeButtonStyle(enabled: !model.busy))
                            .disabled(model.busy)
                    }
                    HStack {
                        Button("not now") { onClose() }
                            .tapTarget()
                            .foregroundStyle(Color.primary)
                            .disabled(model.busy)
                        Spacer()
                        Button("decline") {
                            model.dismissInvite()
                            onClose()
                        }
                        .tapTarget()
                        .foregroundStyle(.secondary)
                        .disabled(model.busy)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
        }
        .font(.system(.body, design: .monospaced))
        .background(Color(.systemBackground).ignoresSafeArea())
        .task(id: code) { model.look() }
        .onAppear { signingIn = model.uid == nil }
        .onChange(of: model.uid) { _, uid in
            if uid == nil {
                signingIn = true
            } else if signingIn && !model.busy && model.inviteState != .ended && configured {
                signingIn = false
                model.acceptInvite(code)
            }
        }
    }

    private func cardLine(_ card: InviteCard) -> String {
        var parts: [String] = []
        if card.people > 1 { parts.append("\(card.people) people") }
        parts.append("\(card.left) left to get")
        return parts.joined(separator: " · ")
    }

    private func statusNote(_ text: String) -> some View {
        Text(text)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.updatesFrequently)
    }
}
