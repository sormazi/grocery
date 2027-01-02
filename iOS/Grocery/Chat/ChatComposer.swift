import SwiftUI

/// A member tile: two letters, a quarter-of-the-side corner, and how many things they are getting.
struct ChatElementTile: View {
    let symbol: String
    var side: CGFloat = 28
    var count: Int = 0
    var here = false
    var typing = false
    var edge: Color? = nil
    var fill: Color? = nil
    var textColor: Color = .white
    var label: String? = nil

    var body: some View {
        let big = side >= 32
        let shape = RoundedRectangle(cornerRadius: side / 4)
        let fontSize: CGFloat = side >= 60 ? 24 : side >= 44 ? 17 : side >= 32 ? 16 : 12
        let edgeColor = edge ?? (typing ? Color.chatBright : Color.chatTileEdge)
        let fillColor = fill ?? (typing ? Color.chatSurface : Color.chatTileFill)
        ZStack(alignment: .topLeading) {
            shape.fill(fillColor)
            shape.stroke(here ? Color.notice : edgeColor, lineWidth: here ? 2 : 1)
            Text(symbol)
                .font(.system(size: fontSize, weight: big ? .bold : .regular, design: .monospaced))
                .foregroundStyle(textColor)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .frame(width: side, height: side, alignment: .center)
            if big && count > 0 {
                Text("\(count)")
                    .font(.system(size: 11, weight: .regular, design: .monospaced))
                    .foregroundStyle(Color.chatMuted)
                    .padding(.top, 2)
                    .padding(.leading, 6)
            }
        }
        .frame(width: side, height: side)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(label ?? symbol))
    }
}

struct ChatHeaderMember: Identifiable, Equatable {
    let id: String
    let name: String
    let symbol: String
    var count: Int = 0
    var here = false
    var typing = false
}

/// The chat header: list name, "shared · 7 to get" or who is typing, and tiles that grow for typing.
struct ChatHeaderView: View {
    let listName: String
    let toGet: Int
    let members: [ChatHeaderMember]
    var pulse: Int = 0
    var onTapTitle: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var bump: CGFloat = 1
    @ScaledMetric(relativeTo: .body) private var titleLine: CGFloat = 21
    @ScaledMetric(relativeTo: .footnote) private var subtitleLine: CGFloat = 16

    private var stacked: Bool {
        dynamicTypeSize.isAccessibilitySize
    }

    /// Subtitle lines reserved at each text size, so the height stays the same with or without typing.
    private var subtitleLines: Int {
        if stacked { return 2 }
        if dynamicTypeSize >= .xxxLarge { return 2 }
        return 1
    }

    /// 60 is the least height for the side-by-side header. It grows with the text and keeps one height with or without typing.
    private var titleBlockHeight: CGFloat {
        max(60, 2 * titleLine + 2 + CGFloat(subtitleLines) * subtitleLine)
    }

    private var headerMinHeight: CGFloat {
        stacked ? 0 : titleBlockHeight
    }

    private var reservedSubtitleHeight: CGFloat {
        stacked ? CGFloat(subtitleLines) * subtitleLine : 0
    }

    private var typingMembers: [ChatHeaderMember] {
        members.filter(\.typing)
    }

    private var ordered: [ChatHeaderMember] {
        typingMembers + members.filter { !$0.typing }
    }

    private var visible: [ChatHeaderMember] {
        Array(ordered.prefix(3))
    }

    private var overflow: Int {
        max(0, members.count - visible.count)
    }

    private var fullTypingLine: String {
        let names = typingMembers.map(\.symbol)
        switch names.count {
        case 0: return ""
        case 1: return "\(names[0]) is typing"
        case 2: return "\(names[0]), \(names[1]) are typing"
        default: return "\(names.count) are typing"
        }
    }

    private var compactTypingLine: String {
        let names = typingMembers.map(\.symbol)
        switch names.count {
        case 0: return ""
        case 1: return "\(names[0]) typing"
        case 2: return "\(names[0]), \(names[1]) typing"
        default: return "\(names.count) typing"
        }
    }

    private var accessibilityTyping: String {
        let names = typingMembers.map(\.name).filter { !$0.isEmpty }
        switch names.count {
        case 0: return ""
        case 1: return "\(names[0]) is typing"
        case 2: return "\(names[0]), \(names[1]) are typing"
        default: return "\(names.count) are typing"
        }
    }

    private var subtitle: String {
        typingMembers.isEmpty ? "shared · \(toGet) to get" : fullTypingLine
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if stacked {
                titleButton
                tilesRow
                    .padding(.top, 4)
            } else {
                HStack(alignment: .top, spacing: 8) {
                    titleButton
                    tilesRow
                }
            }
        }
        .padding(.horizontal, 16)
        .frame(minHeight: headerMinHeight)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.22), value: typingMembers.map(\.id))
        .onChange(of: pulse) { _, _ in
            guard !reduceMotion else { return }
            withAnimation(.easeOut(duration: 0.15)) { bump = 1.04 }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                withAnimation(.easeOut(duration: 0.15)) { bump = 1 }
            }
        }
    }

    private var titleButton: some View {
        Button(action: onTapTitle) {
            VStack(alignment: .leading, spacing: 2) {
                Text(listName)
                    .font(.title(18))
                    .foregroundStyle(Color.white)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                if typingMembers.isEmpty {
                    Text(subtitle)
                        .font(.system(.footnote, design: .monospaced))
                        .foregroundStyle(Color.chatMuted)
                        .lineLimit(subtitleLines)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(minHeight: reservedSubtitleHeight, alignment: .topLeading)
                } else if subtitleLines == 1 {
                    ViewThatFits(in: .horizontal) {
                        Text(fullTypingLine)
                            .fixedSize(horizontal: true, vertical: false)
                        Text(compactTypingLine)
                            .lineLimit(1)
                    }
                    .font(.system(.footnote, design: .monospaced))
                    .foregroundStyle(Color.chatBright)
                    .contentTransition(.opacity)
                } else {
                    Text(fullTypingLine)
                        .font(.system(.footnote, design: .monospaced))
                        .foregroundStyle(Color.chatBright)
                        .lineLimit(subtitleLines)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(minHeight: reservedSubtitleHeight, alignment: .topLeading)
                        .contentTransition(.opacity)
                }
            }
            .frame(maxWidth: .infinity, minHeight: stacked ? 0 : titleBlockHeight, alignment: .topLeading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(headerAccessibility)
        .accessibilityAddTraits(.isButton)
    }

    @ViewBuilder
    private var tileViews: some View {
        ForEach(Array(visible.enumerated()), id: \.element.id) { index, member in
            let grows = member.typing && index < 2
            let side: CGFloat = grows ? 60 : 44
            ChatElementTile(
                symbol: member.symbol, side: side, count: member.count,
                here: member.here && !grows, typing: grows,
                label: member.label(typing: grows)
            )
            .scaleEffect(grows ? bump : 1, anchor: .topTrailing)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.22), value: side)
        }
        if overflow > 0 {
            Text("+\(overflow)")
                .font(.system(.footnote, design: .monospaced))
                .foregroundStyle(Color.chatMuted)
                .accessibilityHidden(true)
        }
    }

    @ViewBuilder
    private var tilesRow: some View {
        if stacked {
            HStack(alignment: .top, spacing: 4) {
                tileViews
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .frame(height: 60, alignment: .top)
        } else {
            HStack(alignment: .top, spacing: 4) {
                tileViews
            }
            .frame(height: 60, alignment: .topTrailing)
        }
    }

    private var headerAccessibility: String {
        let typing = accessibilityTyping
        if typing.isEmpty { return "\(listName), shared, \(toGet) to get, show members" }
        return "\(listName), shared, \(toGet) to get, \(typing)"
    }
}

private extension ChatHeaderMember {
    func label(typing: Bool) -> String {
        var parts = [name.isEmpty ? symbol : name]
        if count > 0 {
            parts.append(count == 1 ? "1 thing to get" : "\(count) things to get")
        }
        if typing { parts.append("typing") }
        return parts.joined(separator: ", ")
    }
}

/// The message box: 48 high, round, dark, no ">" and no mic. The send arrow is only there when there is text.
struct ChatMessageBox: View {
    @Binding var text: String
    var replyingTo: String? = nil
    var replyAuthor: String? = nil
    var editing = false
    var onSend: () -> Void = {}
    var onCancelReply: (() -> Void)? = nil
    var onCancelEdit: (() -> Void)? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @FocusState private var focused: Bool

    private var canSend: Bool {
        !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private var bannerLines: Int {
        dynamicTypeSize.isAccessibilitySize ? 2 : 1
    }

    private var bannerTitle: String? {
        if editing { return "editing message" }
        if replyingTo != nil { return "replying to \(replyAuthor?.isEmpty == false ? replyAuthor! : "member")" }
        return nil
    }

    var body: some View {
        VStack(spacing: 0) {
            if let bannerTitle {
                HStack(spacing: 8) {
                    RoundedRectangle(cornerRadius: 2)
                        .fill(Color.chatBright)
                        .frame(width: 3, height: 24)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(bannerTitle)
                            .font(.system(.caption, design: .monospaced))
                            .foregroundStyle(Color.chatBright)
                            .lineLimit(bannerLines)
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                        if let replyingTo, !editing {
                            Text(replyingTo.replacingOccurrences(of: "\n", with: " "))
                                .font(.system(.footnote, design: .monospaced))
                                .foregroundStyle(Color.chatMuted)
                                .lineLimit(bannerLines)
                                .multilineTextAlignment(.leading)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    if editing, let onCancelEdit {
                        cancelButton(label: "cancel edit", action: onCancelEdit)
                    } else if replyingTo != nil, let onCancelReply {
                        cancelButton(label: "cancel reply", action: onCancelReply)
                    }
                }
                .padding(.leading, 10)
                .padding(.trailing, 4)
                .padding(.top, 8)
                .padding(.bottom, 4)
                .background(Color.black.opacity(0.28), in: RoundedRectangle(cornerRadius: 10))
                .padding(.horizontal, 8)
                .padding(.top, 8)
            }

            HStack(alignment: .bottom, spacing: 0) {
                ZStack(alignment: .leading) {
                    if text.isEmpty {
                        Text(editing ? "edit message" : "message")
                            .font(.system(.body, design: .monospaced))
                            .foregroundStyle(Color.chatMuted)
                            .lineLimit(1)
                            .accessibilityHidden(true)
                    }
                    TextField("", text: $text, axis: .vertical)
                        .focused($focused)
                        .lineLimit(1...5)
                        .font(.system(.body, design: .monospaced))
                        .foregroundStyle(Color.white)
                        .tint(Color.notice)
                        .textInputAutocapitalization(.sentences)
                        .padding(.vertical, 12)
                        .accessibilityLabel(editing ? "Edit message" : "Message")
                }
                .frame(minHeight: 48)
                .padding(.leading, 16)

                if canSend {
                    Button(action: onSend) {
                        ZStack {
                            Circle()
                                .fill(Color.notice)
                                .frame(width: 36, height: 36)
                            if editing {
                                ChatIcon(.saveTick, size: 20, color: .black)
                            } else {
                                ChatIcon(.send, size: 20, color: .black)
                            }
                        }
                        .frame(width: 48, height: 48)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(editing ? "save edit" : "send")
                    .transition(.scale(scale: 0.8).combined(with: .opacity))
                }
            }
            .padding(.trailing, 4)
        }
        .background(Color.chatBubbleOther, in: RoundedRectangle(cornerRadius: 24))
        .animation(reduceMotion ? nil : .easeOut(duration: canSend ? 0.22 : 0.08), value: canSend)
    }

    private func cancelButton(label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            ChatIcon(.close, size: 18, color: .chatBright)
                .frame(width: 48, height: 48)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

/// The undo bar for every conversation undo. 48 high, round, dark; place it 12 above the message box.
struct ChatUndoBar: View {
    let message: String
    let onUndo: () -> Void

    var body: some View {
        HStack(spacing: 8) {
            Text(message)
                .font(.system(.callout, design: .monospaced))
                .foregroundStyle(Color.white)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityAddTraits(.updatesFrequently)
            Button(action: onUndo) {
                HStack(spacing: 6) {
                    ChatIcon(.undo, size: 18, color: .notice)
                    Text("undo")
                        .font(.system(.callout, design: .monospaced))
                        .foregroundStyle(Color.notice)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: true)
                }
                .padding(.horizontal, 12)
                .frame(minHeight: 48)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .fixedSize(horizontal: true, vertical: true)
            .layoutPriority(1)
            .accessibilityLabel("undo")
        }
        .padding(.leading, 16)
        .padding(.trailing, 6)
        .frame(minHeight: 48)
        .background(Color.chatBubbleOther, in: RoundedRectangle(cornerRadius: 24))
    }
}

/// 44 circle, 48 target, with a coral count badge at the top right.
struct ChatJumpButton: View {
    var unread: Int = 0
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            ZStack(alignment: .topTrailing) {
                Circle()
                    .fill(Color.chatSurface)
                    .frame(width: 44, height: 44)
                    .overlay {
                        ChatIcon(.down, size: 22, color: .chatBright)
                    }
                if unread > 0 {
                    Text("\(unread)")
                        .font(.system(size: 11, weight: .semibold, design: .monospaced))
                        .foregroundStyle(Color.black)
                        .frame(minWidth: 20, minHeight: 20)
                        .background(Color.notice, in: Capsule())
                }
            }
            .frame(width: 48, height: 48)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(unread > 0 ? "jump to newest, \(unread) unread" : "jump to newest")
    }
}

struct ChatDayLine: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.system(.caption, design: .monospaced))
            .foregroundStyle(Color.chatMuted)
            .frame(maxWidth: .infinity)
            .padding(.top, 16)
            .padding(.bottom, 8)
            .accessibilityAddTraits(.isHeader)
    }
}

struct ChatNewMessagesLine: View {
    let count: Int

    private var label: String {
        count <= 1 ? "new message" : "\(count) new messages"
    }

    var body: some View {
        Text(label)
            .font(.system(.caption, design: .monospaced))
            .foregroundStyle(Color.notice)
            .frame(maxWidth: .infinity)
            .padding(.top, 12)
            .padding(.bottom, 8)
            .accessibilityAddTraits(.isHeader)
    }
}
