#if DEBUG
import SwiftUI

/// A debug-only page with made-up content that shows all chat pieces.
struct ChatPiecesPicturePage: View {
    @State private var replyDraft = "i'll bring ice"
    @State private var editDraft = "on my way, see you at 8"
    @State private var paperItems: [ChatPaperItem] = [
        ChatPaperItem(id: "p1", name: "ice", checked: false),
        ChatPaperItem(id: "p2", name: "limes", checked: false, getterSymbol: "Jo"),
        ChatPaperItem(id: "p3", name: "popcorn", checked: true, getterSymbol: "Ma"),
        ChatPaperItem(id: "p4", name: "bread", checked: true),
    ]
    @State private var openItems: [ChatPaperItem] = [
        ChatPaperItem(id: "o1", name: "ice", checked: true),
        ChatPaperItem(id: "o2", name: "limes", checked: true, getterSymbol: "Jo"),
        ChatPaperItem(id: "o3", name: "popcorn", checked: true, getterSymbol: "Ma"),
        ChatPaperItem(id: "o4", name: "bread", checked: true),
    ]

    private let maya = ChatHeaderMember(id: "maya", name: "maya", symbol: "Ma", count: 2, here: true)
    private let jo = ChatHeaderMember(id: "jo", name: "jo", symbol: "Jo", count: 1)
    private let alex = ChatHeaderMember(id: "alex", name: "alex", symbol: "Al", count: 0)
    private let sam = ChatHeaderMember(id: "sam", name: "sam", symbol: "Sa", count: 3)

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    normalHeader
                    typingHeader
                    conversation
                    composer
                    holdMenu
                    paper
                }
                .padding(.bottom, 28)
            }
            .background(Color.black.ignoresSafeArea())
            .onAppear {
                let slice = ProcessInfo.processInfo.environment["GROCERY_CHAT_SLICE"] ?? "1"
                let target: String
                switch slice {
                case "2": target = "composer"
                case "3": target = "menu"
                case "4": target = "paper"
                case "5": target = "print"
                default: target = "top"
                }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                    proxy.scrollTo(target, anchor: .top)
                }
            }
        }
        .font(.system(.body, design: .monospaced))
        .foregroundStyle(Color.white)
        .preferredColorScheme(.dark)
    }

    private var normalHeader: some View {
        VStack(alignment: .leading, spacing: 0) {
            ChatHeaderView(listName: "weekend", toGet: 7, members: [maya, jo, alex, sam])
            Divider().overlay(Color.white.opacity(0.12))
        }
        .id("top")
    }

    private var typingHeader: some View {
        VStack(alignment: .leading, spacing: 0) {
            ChatHeaderView(
                listName: "weekend", toGet: 7,
                members: [
                    ChatHeaderMember(id: "maya", name: "maya", symbol: "Ma", count: 2, here: true, typing: true),
                    ChatHeaderMember(id: "jo", name: "jo", symbol: "Jo", count: 1, typing: true),
                    alex, sam,
                ]
            )
            Divider().overlay(Color.white.opacity(0.12))
        }
    }

    private var conversation: some View {
        ZStack(alignment: .bottomTrailing) {
            VStack(alignment: .leading, spacing: 0) {
                sectionTitle("bubbles")
                ChatDayLine(text: "today")
                ChatMessageRow(
                    text: "i'll bring ice and limes", mine: false, senderName: "maya", senderSymbol: "Ma",
                    startsRun: true, isLastInRun: false, time: "9:40", showMeta: false,
                    quotedAuthor: "you", quotedText: "can you bring ice?",
                    listedWords: ["ice", "limes"],
                    reactions: [
                        ChatReaction(emoji: "❤️", count: 2, isMine: false),
                        ChatReaction(emoji: "👍", count: 1, isMine: true),
                    ],
                    onReaction: { _ in }
                )
                ChatMessageRow(
                    text: "thanks!", mine: false, senderName: "maya", senderSymbol: "Ma",
                    startsRun: false, isLastInRun: true, time: "9:40"
                )
                ChatNewMessagesLine(count: 2)
                ChatMessageRow(
                    text: "on my way", mine: true, startsRun: true, isLastInRun: false, showMeta: false
                )
                ChatMessageRow(
                    text: "see you at 8", mine: true, startsRun: false, isLastInRun: true,
                    edited: true, time: "9:42", state: .seen
                )
                ChatMessageRow(
                    text: "bringing bags", mine: true, startsRun: false, isLastInRun: true,
                    time: "9:43", state: .waiting
                )
                ChatMessageRow(
                    text: "did you get bread?", mine: true, startsRun: true, isLastInRun: true,
                    time: "9:44", state: .failed, onRetry: {}
                )
                ChatMessageRow(
                    text: "🎉🎉", mine: false, senderName: "maya", senderSymbol: "Ma",
                    startsRun: true, isLastInRun: true, time: "9:45", onlyEmoji: true
                )
                ChatMessageRow(
                    text: "message deleted", mine: false, senderName: "maya", senderSymbol: "Ma",
                    startsRun: true, isLastInRun: true, time: "9:46", deleted: true
                )
            }
            ChatJumpButton(unread: 2, onTap: {})
                .padding(.trailing, 12)
                .padding(.bottom, 8)
        }
    }

    private var composer: some View {
        VStack(alignment: .leading, spacing: 12) {
            sectionTitle("message box")
            ChatUndoBar(message: "fanta is on the list", onUndo: {})
            ChatMessageBox(
                text: $replyDraft, replyingTo: "can you bring ice?", replyAuthor: "maya",
                onSend: {}, onCancelReply: {}
            )
            ChatMessageBox(text: $editDraft, editing: true, onSend: {}, onCancelEdit: {})
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .id("composer")
    }

    private var holdMenu: some View {
        VStack(alignment: .leading, spacing: 0) {
            sectionTitle("hold a message")
            ZStack {
                Color.black.opacity(0.72)
                ChatHoldMenuContent(
                    text: "on my way, see you at 8", mine: true, authorName: "you", myReaction: "👍",
                    canEdit: true, canDelete: true, putOnListLabel: "take ice off the list",
                    quotedAuthor: "maya", quotedText: "can you bring ice?", edited: true,
                    time: "9:42", state: .seen,
                    onReact: { _ in }, onReply: {}, onCopy: {}, onPutOnList: {},
                    onEdit: {}, onDelete: {}, onDismiss: {}
                )
                .padding(16)
            }
            .frame(maxWidth: .infinity)
        }
        .id("menu")
        .padding(.top, 12)
    }

    private var paper: some View {
        VStack(alignment: .leading, spacing: 16) {
            sectionTitle("paper")
            ChatPaperMiniView(title: "weekend", lines: paperItems, swingTrigger: 0)
                .frame(maxWidth: .infinity)
            ChatOpenPaperView(
                title: "weekend", items: openItems,
                onToggle: { id in
                    if let index = openItems.firstIndex(where: { $0.id == id }) {
                        openItems[index].checked.toggle()
                    }
                },
                onEdit: { _ in },
                onFold: {}
            )
            .frame(maxWidth: 420)
            ChatPrintingPaperView(title: "weekend", text: "ice", getterSymbol: "Jo")
                .frame(maxWidth: .infinity, alignment: .leading)
                .id("print")
        }
        .padding(.horizontal, 20)
        .id("paper")
    }

    private func sectionTitle(_ text: String) -> some View {
        Text(text)
            .font(.title(18))
            .foregroundStyle(Color.white)
            .padding(.horizontal, 16)
            .padding(.top, 18)
            .padding(.bottom, 4)
            .accessibilityAddTraits(.isHeader)
    }
}
#endif
