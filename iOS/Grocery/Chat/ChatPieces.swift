import SwiftUI
import CoreGraphics

// Plain chat pieces with made-up content. These views take simple values and hand back taps.
// They do not read messages, save, or send.

extension Color {
    static let chatSurface = Color(red: 42 / 255, green: 42 / 255, blue: 42 / 255)          // #2A2A2A
    static let chatOwnReaction = Color(red: 74 / 255, green: 74 / 255, blue: 74 / 255)       // #4A4A4A
    static let chatReactionEdge = Color(red: 207 / 255, green: 202 / 255, blue: 210 / 255)   // #CFCAD2
    static let chatBright = Color(red: 232 / 255, green: 228 / 255, blue: 234 / 255)         // #E8E4EA
    static let chatMuted = Color(red: 176 / 255, green: 176 / 255, blue: 176 / 255)          // #B0B0B0
    static let chatBubbleOwn = Color(red: 51 / 255, green: 51 / 255, blue: 51 / 255)         // #333333
    static let chatBubbleOther = Color(red: 28 / 255, green: 28 / 255, blue: 28 / 255)       // #1C1C1C
    static let chatTileEdge = Color(red: 138 / 255, green: 138 / 255, blue: 138 / 255)       // #8A8A8A
    static let chatTileFill = Color(red: 28 / 255, green: 28 / 255, blue: 28 / 255)          // #1C1C1C
    static let chatPaperInk = Color(red: 43 / 255, green: 39 / 255, blue: 35 / 255)          // #2B2723
    static let chatPaperMuted = Color(red: 106 / 255, green: 96 / 255, blue: 85 / 255)       // #6A6055
    static let chatPaper = Color(red: 1.0, green: 251 / 255, blue: 241 / 255)                // #FFFBF1
    static let chatStamp = Color(red: 178 / 255, green: 58 / 255, blue: 23 / 255)            // #B23A17
}

/// How a message of this phone is doing. Made-up content only; the real message state comes later.
enum ChatDeliveryState: Equatable {
    case waiting
    case sent
    case seen
    case failed

    var spoken: String {
        switch self {
        case .waiting: return "waiting to send"
        case .sent: return "sent"
        case .seen: return "seen"
        case .failed: return "not sent"
        }
    }
}

enum ChatIconKind {
    case reply, copy, edit, delete, paper, undo, close, down, send
    case tickSent, tickSeen, waiting, saveTick
}

/// Icons on the 24 grid, and the small ticks on their own grids. Strokes have round caps and joins.
struct ChatIcon: View {
    let kind: ChatIconKind
    var width: CGFloat
    var height: CGFloat
    var color: Color

    init(_ kind: ChatIconKind, size: CGFloat = 20, color: Color = .chatBright) {
        self.kind = kind
        let ratio = kind.widthOverHeight
        self.width = ratio == 1 ? size : size * ratio
        self.height = size
        self.color = color
    }

    var body: some View {
        Canvas { context, canvasSize in
            let grid = kind.grid
            let scale = min(canvasSize.width / grid.width, canvasSize.height / grid.height)
            context.scaleBy(x: scale, y: scale)
            context.stroke(kind.path, with: .color(color),
                           style: StrokeStyle(lineWidth: kind.strokeWidth, lineCap: .round, lineJoin: .round))
        }
        .frame(width: width, height: height)
        .accessibilityHidden(true)
    }
}

extension ChatIconKind {
    fileprivate var grid: CGSize {
        switch self {
        case .tickSent, .waiting, .saveTick: return CGSize(width: 12, height: 12)
        case .tickSeen: return CGSize(width: 17, height: 12)
        default: return CGSize(width: 24, height: 24)
        }
    }

    fileprivate var widthOverHeight: CGFloat {
        switch self {
        case .tickSeen: return 17.0 / 12.0
        case .tickSent, .waiting, .saveTick: return 1
        default: return 1
        }
    }

    fileprivate var strokeWidth: CGFloat {
        switch self {
        case .tickSent, .tickSeen, .saveTick: return 1.5
        case .waiting: return 1.25
        default: return 2
        }
    }

    fileprivate var path: Path {
        var p = Path()
        switch self {
        case .tickSent, .saveTick:
            p.move(to: CGPoint(x: 1.25, y: 6.5))
            p.addLine(to: CGPoint(x: 4.5, y: 9.75))
            p.addLine(to: CGPoint(x: 10.75, y: 2.5))
        case .tickSeen:
            p.move(to: CGPoint(x: 1.25, y: 6.5))
            p.addLine(to: CGPoint(x: 4.5, y: 9.75))
            p.addLine(to: CGPoint(x: 10.75, y: 2.5))
            p.move(to: CGPoint(x: 6.25, y: 6.5))
            p.addLine(to: CGPoint(x: 9.5, y: 9.75))
            p.addLine(to: CGPoint(x: 15.75, y: 2.5))
        case .waiting:
            p.addEllipse(in: CGRect(x: 1.25, y: 1.25, width: 9.5, height: 9.5))
            p.move(to: CGPoint(x: 6, y: 3.5))
            p.addLine(to: CGPoint(x: 6, y: 6.25))
            p.addLine(to: CGPoint(x: 7.75, y: 7.25))
        case .reply:
            p.move(to: CGPoint(x: 9.5, y: 7))
            p.addLine(to: CGPoint(x: 4.5, y: 12))
            p.addLine(to: CGPoint(x: 9.5, y: 17))
            p.move(to: CGPoint(x: 4.5, y: 12))
            p.addLine(to: CGPoint(x: 14, y: 12))
            p.addCurve(to: CGPoint(x: 19.5, y: 17.5), control1: CGPoint(x: 17, y: 12), control2: CGPoint(x: 19.5, y: 14.5))
            p.addLine(to: CGPoint(x: 19.5, y: 19))
        case .copy:
            p.addRoundedRect(in: CGRect(x: 8, y: 9, width: 11.5, height: 11.5),
                             cornerSize: CGSize(width: 1, height: 1))
            p.move(to: CGPoint(x: 16, y: 5.5))
            p.addLine(to: CGPoint(x: 16, y: 4.5))
            p.addQuadCurve(to: CGPoint(x: 15, y: 3.5), control: CGPoint(x: 16, y: 3.5))
            p.addLine(to: CGPoint(x: 4.5, y: 3.5))
            p.addQuadCurve(to: CGPoint(x: 3.5, y: 4.5), control: CGPoint(x: 3.5, y: 3.5))
            p.addLine(to: CGPoint(x: 3.5, y: 15))
            p.addQuadCurve(to: CGPoint(x: 4.5, y: 16), control: CGPoint(x: 3.5, y: 16))
            p.addLine(to: CGPoint(x: 5, y: 16))
        case .edit:
            p.move(to: CGPoint(x: 4.5, y: 19.5))
            p.addLine(to: CGPoint(x: 5.3, y: 15.6))
            p.addLine(to: CGPoint(x: 16.2, y: 4.7))
            p.addLine(to: CGPoint(x: 18.5, y: 7))
            p.addLine(to: CGPoint(x: 8.4, y: 18.7))
            p.closeSubpath()
            p.move(to: CGPoint(x: 14, y: 7))
            p.addLine(to: CGPoint(x: 17, y: 10))
        case .delete:
            p.move(to: CGPoint(x: 4.5, y: 6.5))
            p.addLine(to: CGPoint(x: 19.5, y: 6.5))
            p.move(to: CGPoint(x: 9.5, y: 6.5))
            p.addLine(to: CGPoint(x: 9.5, y: 4.5))
            p.addLine(to: CGPoint(x: 14.5, y: 4.5))
            p.addLine(to: CGPoint(x: 14.5, y: 6.5))
            p.move(to: CGPoint(x: 6.5, y: 6.5))
            p.addLine(to: CGPoint(x: 7.3, y: 19.5))
            p.addLine(to: CGPoint(x: 16.7, y: 19.5))
            p.addLine(to: CGPoint(x: 17.5, y: 6.5))
        case .paper:
            p.move(to: CGPoint(x: 6, y: 3.5))
            p.addLine(to: CGPoint(x: 18, y: 3.5))
            p.addQuadCurve(to: CGPoint(x: 19, y: 4.5), control: CGPoint(x: 19, y: 3.5))
            p.addLine(to: CGPoint(x: 19, y: 15))
            p.addLine(to: CGPoint(x: 13.5, y: 20.5))
            p.addLine(to: CGPoint(x: 6, y: 20.5))
            p.addQuadCurve(to: CGPoint(x: 5, y: 19.5), control: CGPoint(x: 5, y: 20.5))
            p.addLine(to: CGPoint(x: 5, y: 4.5))
            p.addQuadCurve(to: CGPoint(x: 6, y: 3.5), control: CGPoint(x: 5, y: 3.5))
            p.closeSubpath()
            p.move(to: CGPoint(x: 13.5, y: 20.5))
            p.addLine(to: CGPoint(x: 13.5, y: 15))
            p.addLine(to: CGPoint(x: 19, y: 15))
            p.move(to: CGPoint(x: 8.5, y: 8))
            p.addLine(to: CGPoint(x: 15.5, y: 8))
            p.move(to: CGPoint(x: 8.5, y: 11.5))
            p.addLine(to: CGPoint(x: 12.5, y: 11.5))
        case .undo:
            p.move(to: CGPoint(x: 8.5, y: 5))
            p.addLine(to: CGPoint(x: 4.5, y: 9))
            p.addLine(to: CGPoint(x: 8.5, y: 13))
            p.move(to: CGPoint(x: 4.5, y: 9))
            p.addLine(to: CGPoint(x: 14, y: 9))
            p.addCurve(to: CGPoint(x: 14, y: 19), control1: CGPoint(x: 17.8, y: 9), control2: CGPoint(x: 19, y: 11.2))
            p.addLine(to: CGPoint(x: 10, y: 19))
        case .close:
            p.move(to: CGPoint(x: 6.5, y: 6.5))
            p.addLine(to: CGPoint(x: 17.5, y: 17.5))
            p.move(to: CGPoint(x: 17.5, y: 6.5))
            p.addLine(to: CGPoint(x: 6.5, y: 17.5))
        case .down:
            p.move(to: CGPoint(x: 6.5, y: 9.5))
            p.addLine(to: CGPoint(x: 12, y: 15))
            p.addLine(to: CGPoint(x: 17.5, y: 9.5))
        case .send:
            p.move(to: CGPoint(x: 12, y: 19))
            p.addLine(to: CGPoint(x: 12, y: 5.5))
            p.move(to: CGPoint(x: 6, y: 11.5))
            p.addLine(to: CGPoint(x: 12, y: 5.5))
            p.addLine(to: CGPoint(x: 18, y: 11.5))
        }
        return p
    }
}

/// Renders a chat icon as an image so it can sit inline in a Text, which holds Images and not Views.
@MainActor
enum ChatInlinePaperIcon {
    private static var cache: [Int: Image] = [:]

    static func image(size: CGFloat) -> Image? {
        let key = Int((size * 100).rounded())
        if let cached = cache[key] { return cached }
        let renderer = ImageRenderer(content: ChatIcon(.paper, size: size, color: .notice))
        renderer.scale = 3
        guard let cgImage = renderer.cgImage else { return nil }
        let image = Image(decorative: cgImage, scale: 3)
        cache[key] = image
        return image
    }
}

/// Wraps rows when the pills or pills plus labels are wider than the screen.
struct ChatFlowLayout: Layout {
    var spacing: CGFloat = 8
    var rowSpacing: CGFloat = 4

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowHeight: CGFloat = 0
        var widest: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > maxWidth {
                x = 0
                y += rowHeight + rowSpacing
                rowHeight = 0
            }
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
            widest = max(widest, x - spacing)
        }
        return CGSize(width: widest, height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        var y = bounds.minY
        var rowHeight: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > bounds.minX && x + size.width > bounds.maxX {
                x = bounds.minX
                y += rowHeight + rowSpacing
                rowHeight = 0
            }
            view.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}
