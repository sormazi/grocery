import SwiftUI
import Foundation

struct ChatReaction: Identifiable, Equatable {
    let emoji: String
    let count: Int
    let isMine: Bool
    var id: String { emoji }
}

/// A 3-point bar, the author's name in bright ink, and quoted words.
struct ChatQuoteView: View {
    let author: String?
    let text: String
    var missing = false
    var onTap: (() -> Void)? = nil

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var quoteLines: Int {
        dynamicTypeSize.isAccessibilitySize ? 2 : 1
    }

    private var content: some View {
        HStack(spacing: 8) {
            RoundedRectangle(cornerRadius: 2)
                .fill(missing ? Color.chatMuted : Color.chatBright)
                .frame(width: 3, height: 24)
            VStack(alignment: .leading, spacing: 0) {
                if let author, !author.isEmpty {
                    Text(author)
                        .font(.system(.caption, design: .monospaced, weight: .medium))
                        .foregroundStyle(Color.chatBright)
                        .lineLimit(1)
                }
                if missing {
                    Text(text.replacingOccurrences(of: "\n", with: " "))
                        .font(.system(.footnote, design: .monospaced))
                        .italic()
                        .foregroundStyle(Color.chatMuted)
                        .lineLimit(quoteLines)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                } else {
                    Text(text.replacingOccurrences(of: "\n", with: " "))
                        .font(.system(.footnote, design: .monospaced))
                        .foregroundStyle(Color.chatMuted)
                        .lineLimit(quoteLines)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 5)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.black.opacity(0.28), in: RoundedRectangle(cornerRadius: 10))
    }

    var body: some View {
        if let onTap {
            Button(action: onTap) { content }
                .buttonStyle(.plain)
                .frame(minHeight: 48)
                .accessibilityLabel(missing ? "jump to deleted message" : "jump to \(author ?? "member"): \(text)")
        } else {
            content
        }
    }
}

/// The small time, optional edited word, and the state of a message from this phone.
struct ChatBubbleMeta: View {
    let edited: Bool
    let time: String?
    let state: ChatDeliveryState?
    let mine: Bool
    var onRetry: (() -> Void)? = nil

    @ScaledMetric(relativeTo: .caption2) private var tickHeight: CGFloat = 12

    private var words: String {
        [edited ? "edited" : nil, time].compactMap { $0 }.joined(separator: " ")
    }

    var body: some View {
        if mine, state == .failed {
            ChatFlowLayout(spacing: 4, rowSpacing: 0) {
                Text("not sent")
                    .font(.system(.caption2, design: .monospaced))
                    .foregroundStyle(Color.notice)
                    .fixedSize(horizontal: true, vertical: true)
                if let onRetry {
                    Button(action: onRetry) {
                        Text("retry")
                            .underline()
                            .font(.system(.caption2, design: .monospaced))
                            .foregroundStyle(Color.notice)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: true)
                            .frame(minWidth: 44, minHeight: 44, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("retry")
                    .accessibilityHint("sends the message again")
                }
            }
        } else {
            HStack(alignment: .center, spacing: 4) {
                if !words.isEmpty {
                    Text(words)
                        .font(.system(.caption2, design: .monospaced))
                        .foregroundStyle(Color.chatMuted)
                        .multilineTextAlignment(.trailing)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if mine, let state {
                    switch state {
                    case .waiting:
                        ChatIcon(.waiting, size: tickHeight, color: .chatMuted)
                    case .sent:
                        ChatIcon(.tickSent, size: tickHeight, color: .chatMuted)
                    case .seen:
                        ChatIcon(.tickSeen, size: tickHeight, color: .chatBright)
                    case .failed:
                        EmptyView()
                    }
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(accessibilityWords)
        }
    }

    private var accessibilityWords: String {
        var parts: [String] = []
        if edited { parts.append("edited") }
        if let time, !time.isEmpty { parts.append(time) }
        if mine, let state {
            if state != .failed { parts.append(state.spoken) }
        }
        return parts.joined(separator: ", ")
    }
}

/// Marked-up words. A word on the list is coral, underlined, and followed by the small paper icon.
struct ChatMarkedText: View {
    let text: String
    var listedWords: [String] = []
    var deleted = false

    @ScaledMetric(relativeTo: .callout) private var paperIconSize: CGFloat = 14

    var body: some View {
        if deleted {
            Text(text)
                .font(.system(.callout, design: .monospaced))
                .italic()
                .foregroundStyle(Color.chatMuted)
        } else {
            marked
                .font(.system(.callout, design: .monospaced))
                .foregroundStyle(Color.white)
        }
    }

    private var marked: Text {
        let listed = Set(listedWords.map { chatWordKey($0) })
        guard !listed.isEmpty else { return Text(text) }
        let pattern = try? NSRegularExpression(pattern: "[\\p{L}\\p{N}'’%-]+")
        let source = text as NSString
        guard let pattern else { return Text(text) }
        let matches = pattern.matches(in: text, range: NSRange(location: 0, length: source.length))
        if matches.isEmpty { return Text(text) }
        var result = Text("")
        var cursor = 0
        let paper = ChatInlinePaperIcon.image(size: paperIconSize)
        for match in matches {
            if match.range.location > cursor {
                result = result + Text(source.substring(with: NSRange(location: cursor,
                                                                     length: match.range.location - cursor)))
            }
            let word = source.substring(with: match.range)
            if listed.contains(chatWordKey(word)) {
                result = result + Text(word).foregroundColor(.notice).underline()
                if let paper {
                    result = result + Text(" ") + Text(paper)
                }
            } else {
                result = result + Text(word)
            }
            cursor = match.range.location + match.range.length
        }
        if cursor < source.length {
            result = result + Text(source.substring(from: cursor))
        }
        return result
    }
}

private func chatWordKey(_ value: String) -> String {
    value.trimmingCharacters(in: .whitespacesAndNewlines)
        .trimmingCharacters(in: CharacterSet(charactersIn: ".,!?;:\"'"))
        .lowercased()
}

/// One reaction pill. The 48-point touch target reaches over the bubble and reserves no extra layout space.
struct ChatReactionPill: View {
    let reaction: ChatReaction
    let onTap: () -> Void

    @ScaledMetric(relativeTo: .footnote) private var pillHeight: CGFloat = 26

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 4) {
                Text(reaction.emoji)
                    .font(.system(.footnote))
                if reaction.count >= 2 {
                    Text("\(reaction.count)")
                        .font(.system(.caption, design: .monospaced, weight: .semibold))
                        .foregroundStyle(reaction.isMine ? Color.chatBright : Color.chatMuted)
                }
            }
            .padding(.horizontal, 8)
            .frame(minWidth: 36, minHeight: max(26, pillHeight))
            .background(reaction.isMine ? Color.chatOwnReaction : Color.chatSurface, in: Capsule())
            .overlay {
                if reaction.isMine {
                    Capsule().stroke(Color.chatReactionEdge, lineWidth: 1)
                }
            }
            .padding(2)
            .background(Color.black, in: Capsule())
        }
        .buttonStyle(.plain)
        .frame(minWidth: 44, minHeight: 48, alignment: .bottom)
        .contentShape(Rectangle())
        .accessibilityLabel(accessibilityText)
        .accessibilityAddTraits(reaction.isMine ? AccessibilityTraits.isSelected : [])
    }

    private var accessibilityText: String {
        var parts = [reaction.emoji]
        if reaction.count >= 2 { parts.append("\(reaction.count)") }
        if reaction.isMine { parts.append("your reaction, tap to remove") } else { parts.append("tap to react") }
        return parts.joined(separator: " ")
    }
}

struct ChatReactionsRow: View {
    let reactions: [ChatReaction]
    let onTap: (ChatReaction) -> Void

    var body: some View {
        ChatFlowLayout(spacing: 8, rowSpacing: 4) {
            ForEach(reactions) { reaction in
                ChatReactionPill(reaction: reaction) { onTap(reaction) }
            }
        }
        .frame(maxWidth: 280, alignment: .leading)
    }
}

/// The whole row takes the swipe right to reply.
struct ChatSwipeToReply<Content: View>: View {
    let onReply: () -> Void
    let content: () -> Content

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var drag: CGFloat = 0

    private let threshold: CGFloat = 44
    private let maxDrag: CGFloat = 64

    init(onReply: @escaping () -> Void, @ViewBuilder content: @escaping () -> Content) {
        self.onReply = onReply
        self.content = content
    }

    var body: some View {
        ZStack(alignment: .leading) {
            Circle()
                .fill(drag >= threshold ? Color.chatBright : Color.chatSurface)
                .frame(width: 32, height: 32)
                .overlay {
                    ChatIcon(.reply, size: 18, color: drag >= threshold ? Color.black : Color.chatBright)
                }
                .scaleEffect(0.6 + 0.4 * min(max(drag / threshold, 0), 1))
                .opacity(min(max(drag / threshold, 0), 1))
                .padding(.leading, 6)
                .accessibilityHidden(true)
            content()
                .offset(x: drag)
        }
        .contentShape(Rectangle())
        .simultaneousGesture(
            DragGesture(minimumDistance: 12)
                .onChanged { value in
                    guard value.translation.width > 0,
                          value.translation.width > abs(value.translation.height) else { return }
                    drag = min(max(0, value.translation.width), maxDrag)
                }
                .onEnded { _ in
                    let fire = drag >= threshold
                    if fire { onReply() }
                    withAnimation(reduceMotion ? nil : .easeOut(duration: 0.22)) { drag = 0 }
                }
        )
    }
}

/// A bubble with its words, quote, time, ticks, and reactions. Callbacks hand taps back to the caller.
struct ChatBubbleView: View {
    let text: String
    let mine: Bool
    var edited = false
    var time: String? = nil
    var state: ChatDeliveryState? = nil
    var showMeta = true
    var isLastInRun = true
    var onlyEmoji = false
    var deleted = false
    var quotedAuthor: String? = nil
    var quotedText: String? = nil
    var quotedMissing = false
    var listedWords: [String] = []
    var reactions: [ChatReaction] = []
    var authorName: String = "member"

    var canEdit = false
    var canDelete = false
    var putOnListLabel: String? = nil

    var onTap: () -> Void = {}
    var onLongPress: () -> Void = {}
    var onRetry: (() -> Void)? = nil
    var onQuoteTap: (() -> Void)? = nil
    var onReaction: (ChatReaction) -> Void = { _ in }
    var onReply: (() -> Void)? = nil
    var onCopy: (() -> Void)? = nil
    var onEdit: (() -> Void)? = nil
    var onDelete: (() -> Void)? = nil
    var onPutOnList: (() -> Void)? = nil

    @ScaledMetric(relativeTo: .largeTitle) private var emojiSize: CGFloat = 42
    @ScaledMetric(relativeTo: .footnote) private var reactionPillHeight: CGFloat = 26
    @State private var reactionRowHeight: CGFloat = 0

    private var shape: UnevenRoundedRectangle {
        let point: CGFloat = isLastInRun ? 4 : 18
        return UnevenRoundedRectangle(
            topLeadingRadius: 18,
            bottomLeadingRadius: mine ? 18 : point,
            bottomTrailingRadius: mine ? point : 18,
            topTrailingRadius: 18
        )
    }

    var body: some View {
        Group {
            if onlyEmoji {
                emojiBody
            } else {
                bubbleBody
            }
        }
        .onPreferenceChange(ChatReactionHeightKey.self) { reactionRowHeight = $0 }
    }

    /// Height of the visible pill with its 2-point cut-out ring, at the current text size.
    private var visibleReactionHeight: CGFloat {
        max(26, reactionPillHeight) + 4
    }

    private var reactionRows: Int {
        guard reactionRowHeight > 0 else { return 1 }
        let row = max(48, visibleReactionHeight)
        return max(1, Int(((reactionRowHeight + 4) / (row + 4)).rounded()))
    }

    /// Room under the words so the reactions never cover the time, the ticks, or a listed-word icon.
    private func contentBottomPadding(base: CGFloat) -> CGFloat {
        guard !reactions.isEmpty else { return base }
        let rows = reactionRows
        let lift = CGFloat(rows) * visibleReactionHeight + CGFloat(rows - 1) * 4 - 20 + 6
        return max(base, lift)
    }

    /// The failed row shows its own text and retry button to VoiceOver, outside the bubble label.
    private var failedRetry: Bool {
        showMeta && mine && state == .failed && onRetry != nil
    }

    private var bubbleActions: ChatBubbleActions {
        ChatBubbleActions(
            canEdit: canEdit, canDelete: canDelete, putOnListLabel: putOnListLabel,
            onRetry: onRetry, onQuoteTap: onQuoteTap,
            onReply: onReply, onCopy: onCopy, onEdit: onEdit, onDelete: onDelete,
            onPutOnList: onPutOnList, onOpen: onTap
        )
    }

    private var reactionHeightReader: some View {
        GeometryReader { geo in
            Color.clear.preference(key: ChatReactionHeightKey.self, value: geo.size.height)
        }
    }

    private var emojiBody: some View {
        bubbleAccessibility(emojiSurface)
    }

    private var emojiSurface: some View {
        VStack(alignment: mine ? .trailing : .leading, spacing: 2) {
            Text(text)
                .font(.system(size: emojiSize))
                .accessibilityHidden(!failedRetry)
                .accessibilityLabel(accessibilityWords)
                .accessibilityAddTraits(.isButton)
                .accessibilityHint("open message")
                .accessibilityAction { onTap() }
                .modifier(bubbleActions)
            if showMeta {
                ChatBubbleMeta(edited: edited, time: time, state: mine ? state : nil, mine: mine, onRetry: onRetry)
            }
        }
        .padding(.horizontal, 4)
        .padding(.top, 2)
        .padding(.bottom, contentBottomPadding(base: 2))
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .onLongPressGesture(minimumDuration: 0.4, perform: onLongPress)
        .overlay(alignment: .bottomLeading) {
            if !reactions.isEmpty {
                ChatReactionsRow(reactions: reactions) { onReaction($0) }
                    .background(reactionHeightReader)
                    .offset(x: 10, y: 20)
            }
        }
        .padding(.bottom, reactions.isEmpty ? 0 : 26)
    }

    private var bubbleBody: some View {
        bubbleAccessibility(bubbleSurface)
    }

    private var bubbleSurface: some View {
        bubbleContent
            .padding(.horizontal, 12)
            .padding(.top, 9)
            .padding(.bottom, contentBottomPadding(base: 9))
            .frame(minHeight: 44, alignment: .leading)
            .background(mine ? Color.chatBubbleOwn : Color.chatBubbleOther, in: shape)
            .contentShape(shape)
            .onTapGesture(perform: onTap)
            .onLongPressGesture(minimumDuration: 0.4, perform: onLongPress)
            .overlay(alignment: .bottomLeading) {
                if !reactions.isEmpty {
                    ChatReactionsRow(reactions: reactions) { onReaction($0) }
                        .background(reactionHeightReader)
                        .offset(x: 10, y: 20)
                }
            }
            .padding(.bottom, reactions.isEmpty ? 0 : 26)
    }

    @ViewBuilder
    private func bubbleAccessibility<Content: View>(_ content: Content) -> some View {
        if failedRetry {
            content.accessibilityElement(children: .contain)
        } else {
            content
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(accessibilityWords)
                .accessibilityAddTraits(.isButton)
                .accessibilityHint("open message")
                .modifier(bubbleActions)
        }
    }

    @ViewBuilder
    private var bubbleContent: some View {
        VStack(alignment: .leading, spacing: 0) {
            if failedRetry {
                bubbleWords
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(accessibilityWords)
                    .accessibilityAddTraits(.isButton)
                    .accessibilityHint("open message")
                    .accessibilityAction { onTap() }
                    .modifier(bubbleActions)
            } else {
                bubbleWords
            }
            if showMeta {
                Spacer().frame(height: 2)
                HStack(alignment: .top) {
                    Spacer(minLength: 0)
                    ChatBubbleMeta(edited: edited, time: time, state: mine ? state : nil, mine: mine, onRetry: onRetry)
                }
            }
        }
        .frame(maxWidth: 276, alignment: .leading)
    }

    @ViewBuilder
    private var bubbleWords: some View {
        if let quotedText {
            ChatQuoteView(author: quotedAuthor, text: quotedText, missing: quotedMissing, onTap: onQuoteTap)
                .padding(.bottom, 6)
        }
        ChatMarkedText(text: text, listedWords: listedWords, deleted: deleted)
    }

    private var accessibilityWords: String {
        if deleted { return "message deleted" }
        var parts: [String] = []
        if onlyEmoji { parts.append(text) } else { parts.append("\(mine ? "you" : authorName): \(text)") }
        if let quotedText {
            if quotedMissing || quotedAuthor == nil {
                parts.append("replying to \(quotedText)")
            } else {
                parts.append("replying to \(quotedAuthor ?? "member"): \(quotedText)")
            }
        }
        if edited { parts.append("edited") }
        if let time, !time.isEmpty { parts.append(time) }
        if mine, let state {
            if state == .failed {
                if !failedRetry { parts.append("not sent") }
            } else {
                parts.append(state.spoken)
            }
        }
        if !reactions.isEmpty {
            let list = reactions.map { reaction in
                var value = reaction.emoji
                if reaction.count >= 2 { value += " \(reaction.count)" }
                if reaction.isMine { value += " your reaction" }
                return value
            }.joined(separator: ", ")
            parts.append("reactions: \(list)")
        }
        return parts.joined(separator: ", ")
    }
}

/// The hold menu's actions are also spoken actions on the message.
private struct ChatBubbleActions: ViewModifier {
    let canEdit: Bool
    let canDelete: Bool
    let putOnListLabel: String?
    let onRetry: (() -> Void)?
    let onQuoteTap: (() -> Void)?
    let onReply: (() -> Void)?
    let onCopy: (() -> Void)?
    let onEdit: (() -> Void)?
    let onDelete: (() -> Void)?
    let onPutOnList: (() -> Void)?
    let onOpen: () -> Void

    func body(content: Content) -> some View {
        content
            .modifier(OptionalAccessibilityAction(name: "Open message", action: onOpen))
            .modifier(OptionalAccessibilityAction(name: "retry sending", action: onRetry))
            .modifier(OptionalAccessibilityAction(name: "jump to quoted message", action: onQuoteTap))
            .modifier(OptionalAccessibilityAction(name: "reply", action: onReply))
            .modifier(OptionalAccessibilityAction(name: "copy", action: onCopy))
            .modifier(OptionalAccessibilityAction(name: putOnListLabel ?? "put on list", action: onPutOnList))
            .modifier(OptionalAccessibilityAction(name: "edit", action: canEdit ? onEdit : nil))
            .modifier(OptionalAccessibilityAction(name: "delete", action: canDelete ? onDelete : nil))
    }
}

private struct OptionalAccessibilityAction: ViewModifier {
    let name: String
    let action: (() -> Void)?

    @ViewBuilder
    func body(content: Content) -> some View {
        if let action {
            content.accessibilityAction(named: Text(name), action)
        } else {
            content
        }
    }
}

/// A row for one message: sender tile on the first of a run, swipe to reply, and the bubble.
struct ChatMessageRow: View {
    let text: String
    let mine: Bool
    var senderName: String = "maya"
    var senderSymbol: String = "Ma"
    var startsRun = true
    var isLastInRun = true
    var edited = false
    var time: String? = nil
    var state: ChatDeliveryState? = nil
    var showMeta = true
    var onlyEmoji = false
    var deleted = false
    var quotedAuthor: String? = nil
    var quotedText: String? = nil
    var quotedMissing = false
    var listedWords: [String] = []
    var reactions: [ChatReaction] = []
    var canEdit = false
    var canDelete = false
    var putOnListLabel: String? = nil

    var onTap: () -> Void = {}
    var onLongPress: () -> Void = {}
    var onRetry: (() -> Void)? = nil
    var onQuoteTap: (() -> Void)? = nil
    var onReaction: (ChatReaction) -> Void = { _ in }
    var onReply: (() -> Void)? = nil
    var onCopy: (() -> Void)? = nil
    var onEdit: (() -> Void)? = nil
    var onDelete: (() -> Void)? = nil
    var onPutOnList: (() -> Void)? = nil

    var body: some View {
        let row = HStack(alignment: .top, spacing: 8) {
            if !mine {
                Group {
                    if startsRun {
                        ChatElementTile(symbol: senderSymbol, side: 28)
                            .accessibilityHidden(true)
                    } else {
                        Color.clear.frame(width: 28, height: 1)
                    }
                }
                .frame(width: 28)
            }
            ChatBubbleView(
                text: text, mine: mine, edited: edited, time: time, state: state,
                showMeta: showMeta, isLastInRun: isLastInRun, onlyEmoji: onlyEmoji, deleted: deleted,
                quotedAuthor: quotedAuthor, quotedText: quotedText, quotedMissing: quotedMissing,
                listedWords: listedWords, reactions: reactions, authorName: senderName,
                canEdit: canEdit, canDelete: canDelete, putOnListLabel: putOnListLabel,
                onTap: onTap, onLongPress: onLongPress, onRetry: onRetry, onQuoteTap: onQuoteTap,
                onReaction: onReaction, onReply: onReply, onCopy: onCopy, onEdit: onEdit,
                onDelete: onDelete, onPutOnList: onPutOnList
            )
            if mine { Spacer(minLength: 0) }
        }
        .padding(.top, startsRun ? 12 : 3)
        .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)

        if let onReply {
            ChatSwipeToReply(onReply: onReply) { row }
        } else {
            row
        }
    }
}

/// Emoji choices above a held message and the actions below it.
struct ChatHoldMenuContent: View {
    let text: String
    let mine: Bool
    var authorName: String = "member"
    var myReaction: String? = nil
    var canEdit = false
    var canDelete = true
    var putOnListLabel: String? = nil
    var quotedAuthor: String? = nil
    var quotedText: String? = nil
    var edited = false
    var time: String? = nil
    var state: ChatDeliveryState? = nil

    var onReact: (String) -> Void = { _ in }
    var onReply: () -> Void = {}
    var onCopy: () -> Void = {}
    var onPutOnList: (() -> Void)? = nil
    var onEdit: (() -> Void)? = nil
    var onDelete: () -> Void = {}
    var onDismiss: () -> Void = {}

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let quickReactions = ["👍", "❤️", "😂", "😮", "🙏", "👎"]
    private var largeText: Bool { dynamicTypeSize >= .xxLarge }
    private var actionHeight: CGFloat { largeText ? 56 : 48 }
    private var menuWidth: CGFloat { largeText ? 288 : 216 }

    var body: some View {
        VStack(alignment: mine ? .trailing : .leading, spacing: 8) {
            emojiRow
            ChatBubbleView(
                text: text, mine: mine, edited: edited, time: time, state: state,
                showMeta: true, isLastInRun: true,
                quotedAuthor: quotedAuthor, quotedText: quotedText,
                authorName: authorName
            )
            .allowsHitTesting(false)
            actions
        }
        .accessibilityElement(children: .contain)
    }

    private var emojiRow: some View {
        HStack(spacing: 0) {
            ForEach(quickReactions, id: \.self) { emoji in
                let picked = myReaction == emoji
                Button {
                    onReact(picked ? "" : emoji)
                    onDismiss()
                } label: {
                    Text(emoji)
                        .font(.system(size: 26))
                        .frame(width: 48, height: 48)
                        .background(picked ? Color.chatOwnReaction : Color.clear, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(picked ? "remove reaction \(emoji), your reaction" : "react with \(emoji)")
                .accessibilityAddTraits(picked ? AccessibilityTraits.isSelected : [])
            }
        }
        .frame(width: 288, height: 52)
        .background(Color.chatSurface, in: Capsule())
    }

    private var actions: some View {
        VStack(spacing: 0) {
            action("reply", icon: .reply) {
                onReply()
                onDismiss()
            }
            action("copy", icon: .copy) {
                onCopy()
                onDismiss()
            }
            if let putOnListLabel, let onPutOnList {
                action(putOnListLabel, icon: .paper) {
                    onPutOnList()
                    onDismiss()
                }
            }
            if canEdit, let onEdit {
                action("edit", icon: .edit) {
                    onEdit()
                    onDismiss()
                }
            }
            if canDelete {
                Rectangle()
                    .fill(Color.white.opacity(0.12))
                    .frame(height: 1)
                action("delete", icon: .delete, color: .notice) {
                    onDelete()
                    onDismiss()
                }
            }
        }
        .frame(width: menuWidth)
        .background(Color.chatSurface, in: RoundedRectangle(cornerRadius: 18))
    }

    private func action(_ label: String, icon: ChatIconKind, color: Color = .chatBright,
                        run: @escaping () -> Void) -> some View {
        Button(action: run) {
            HStack(spacing: 12) {
                ChatIcon(icon, size: 20, color: color)
                Text(label)
                    .font(.system(.subheadline, design: .monospaced))
                    .foregroundStyle(color)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .frame(minHeight: actionHeight)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

/// Height of the reactions row, so the bubble can keep its words clear of the pills above the bottom edge.
private struct ChatReactionHeightKey: PreferenceKey {
    static var defaultValue: CGFloat = 0

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = max(value, nextValue())
    }
}

/// Full-screen dim layer and anchored hold menu. Tap outside closes.
struct ChatHoldMenuOverlay: View {
    let text: String
    let mine: Bool
    var authorName: String = "member"
    var myReaction: String? = nil
    var canEdit = false
    var canDelete = true
    var putOnListLabel: String? = nil
    var quotedAuthor: String? = nil
    var quotedText: String? = nil
    var edited = false
    var time: String? = nil
    var state: ChatDeliveryState? = nil

    var onReact: (String) -> Void = { _ in }
    var onReply: () -> Void = {}
    var onCopy: () -> Void = {}
    var onPutOnList: (() -> Void)? = nil
    var onEdit: (() -> Void)? = nil
    var onDelete: () -> Void = {}
    var onDismiss: () -> Void = {}

    var body: some View {
        GeometryReader { geometry in
            ZStack(alignment: mine ? .topTrailing : .topLeading) {
                Color.black.opacity(0.72)
                    .contentShape(Rectangle())
                    .onTapGesture(perform: onDismiss)
                    .accessibilityHidden(true)
                ScrollView(.vertical) {
                    ChatHoldMenuContent(
                        text: text, mine: mine, authorName: authorName, myReaction: myReaction,
                        canEdit: canEdit, canDelete: canDelete, putOnListLabel: putOnListLabel,
                        quotedAuthor: quotedAuthor, quotedText: quotedText, edited: edited,
                        time: time, state: state, onReact: onReact, onReply: onReply, onCopy: onCopy,
                        onPutOnList: onPutOnList, onEdit: onEdit, onDelete: onDelete, onDismiss: onDismiss
                    )
                    .padding(.vertical, 12)
                    .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
                }
                .scrollBounceBehavior(.basedOnSize)
                .padding(.horizontal, 16)
                .frame(width: geometry.size.width, height: geometry.size.height,
                       alignment: mine ? .topTrailing : .topLeading)
            }
        }
        .ignoresSafeArea()
        .accessibilityAction(named: Text("close")) { onDismiss() }
    }
}
