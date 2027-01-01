import SwiftUI
import Foundation

struct ChatPaperItem: Identifiable, Equatable {
    let id: String
    let name: String
    var checked: Bool
    var getterSymbol: String? = nil
}

/// A sheet with round top corners and a torn serrated bottom edge. The small paper uses this.
private struct ChatTornPaperShape: Shape {
    var corner: CGFloat = 12
    var toothHeight: CGFloat = 8
    var toothWidth: CGFloat = 15

    func path(in rect: CGRect) -> Path {
        var p = Path()
        let r = min(corner, min(rect.width, rect.height) / 2)
        let th = min(toothHeight, rect.height / 3)
        let tw = max(toothWidth, 1)
        let base = max(rect.height - th, r)
        let count = max(1, Int(rect.width / tw))
        let step = rect.width / CGFloat(count)
        p.move(to: CGPoint(x: rect.minX, y: rect.minY + r))
        p.addQuadCurve(to: CGPoint(x: rect.minX + r, y: rect.minY),
                       control: CGPoint(x: rect.minX, y: rect.minY))
        p.addLine(to: CGPoint(x: rect.maxX - r, y: rect.minY))
        p.addQuadCurve(to: CGPoint(x: rect.maxX, y: rect.minY + r),
                       control: CGPoint(x: rect.maxX, y: rect.minY))
        p.addLine(to: CGPoint(x: rect.maxX, y: rect.minY + base))
        for index in stride(from: count - 1, through: 0, by: -1) {
            let xMid = rect.minX + (CGFloat(index) + 0.5) * step
            let xStart = rect.minX + CGFloat(index) * step
            p.addLine(to: CGPoint(x: xMid, y: rect.minY + rect.height))
            p.addLine(to: CGPoint(x: xStart, y: rect.minY + base))
        }
        p.closeSubpath()
        return p
    }
}

/// A sheet with round corners and the bottom right corner folded over. The open paper uses this.
private struct ChatFoldedPaperShape: Shape {
    var corner: CGFloat = 20
    var curl: CGFloat = 30

    func path(in rect: CGRect) -> Path {
        var p = Path()
        let r = min(corner, min(rect.width, rect.height) / 2)
        let fold = min(curl, min(rect.width, rect.height) / 3)
        p.move(to: CGPoint(x: rect.minX + r, y: rect.minY))
        p.addLine(to: CGPoint(x: rect.maxX - r, y: rect.minY))
        p.addQuadCurve(to: CGPoint(x: rect.maxX, y: rect.minY + r),
                       control: CGPoint(x: rect.maxX, y: rect.minY))
        p.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY - fold))
        p.addLine(to: CGPoint(x: rect.maxX - fold, y: rect.maxY))
        p.addLine(to: CGPoint(x: rect.minX + r, y: rect.maxY))
        p.addQuadCurve(to: CGPoint(x: rect.minX, y: rect.maxY - r),
                       control: CGPoint(x: rect.minX, y: rect.maxY))
        p.addLine(to: CGPoint(x: rect.minX, y: rect.minY + r))
        p.addQuadCurve(to: CGPoint(x: rect.minX + r, y: rect.minY),
                       control: CGPoint(x: rect.minX, y: rect.minY))
        p.closeSubpath()
        return p
    }
}

private struct ChatPaperShape: Shape {
    let torn: Bool
    var corner: CGFloat
    var curl: CGFloat

    func path(in rect: CGRect) -> Path {
        if torn {
            return ChatTornPaperShape(corner: corner).path(in: rect)
        }
        return ChatFoldedPaperShape(corner: corner, curl: curl).path(in: rect)
    }
}

/// Warm paper with dark ink. Nothing else looks like paper.
private struct ChatPaperSurface<Content: View>: View {
    let torn: Bool
    let corner: CGFloat
    let curl: CGFloat
    let content: () -> Content

    init(torn: Bool = false, corner: CGFloat = 12, curl: CGFloat = 18,
         @ViewBuilder content: @escaping () -> Content) {
        self.torn = torn
        self.corner = corner
        self.curl = curl
        self.content = content
    }

    var body: some View {
        let shape = ChatPaperShape(torn: torn, corner: corner, curl: curl)
        content()
            .background {
                ZStack {
                    LinearGradient(
                        colors: [Color.chatPaper, Color(red: 246 / 255, green: 238 / 255, blue: 223 / 255)],
                        startPoint: .top, endPoint: .bottom
                    )
                    GeometryReader { geo in
                        let y = geo.size.height / 2
                        Rectangle().fill(Color.black.opacity(0.05)).frame(height: 2).offset(y: y - 2)
                        Rectangle().fill(Color.white.opacity(0.35)).frame(height: 2).offset(y: y)
                    }
                }
            }
            .clipShape(shape)
            .shadow(color: Color.black.opacity(0.35), radius: 8, x: 0, y: 4)
    }
}

private struct ChatPerforatedLine: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX, y: rect.midY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.midY))
        return path
    }
}

private struct ChatPerforatedDivider: View {
    var body: some View {
        ChatPerforatedLine()
            .stroke(Color.chatPaperMuted.opacity(0.5),
                    style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
            .frame(height: 1)
            .accessibilityHidden(true)
    }
}

/// One loose pen line across the word, drawn left to right in 300 ms and erased in 80 ms.
private struct ChatScribbleLine: Shape {
    var loops: CGFloat

    func path(in rect: CGRect) -> Path {
        var p = Path()
        let steps = 64
        let turns = max(1, loops)
        for index in 0...steps {
            let t = CGFloat(index) / CGFloat(steps)
            let x = rect.minX + rect.width * t
            let y = rect.midY + CGFloat(sin(Double(t) * Double.pi * 2 * Double(turns))) * rect.height * 0.22
            if index == 0 {
                p.move(to: CGPoint(x: x, y: y))
            } else {
                p.addLine(to: CGPoint(x: x, y: y))
            }
        }
        return p
    }
}

private struct ChatPencilMark: View {
    var body: some View {
        Canvas { context, size in
            var p = Path()
            p.move(to: CGPoint(x: size.width * 0.1, y: size.height * 0.9))
            p.addLine(to: CGPoint(x: size.width * 0.82, y: size.height * 0.18))
            p.addLine(to: CGPoint(x: size.width * 0.92, y: size.height * 0.28))
            p.addLine(to: CGPoint(x: size.width * 0.22, y: size.height))
            p.closeSubpath()
            context.fill(p, with: .color(.notice))
        }
        .frame(width: 16, height: 16)
        .rotationEffect(.degrees(-35))
        .accessibilityHidden(true)
    }
}

/// A word on the paper. When checked, a loose pen line crosses it and a small pencil follows the line.
struct ChatScribbledWord: View {
    let text: String
    let checked: Bool
    var style: Font.TextStyle = .footnote
    var weight: Font.Weight = .regular
    var lineLimit: Int = 1

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var progress: CGFloat = 0
    @State private var shake: CGFloat = 0

    private var loops: CGFloat {
        CGFloat(max(1, text.count / 2))
    }

    var body: some View {
        Text(text)
            .font(.system(style, design: .monospaced, weight: weight))
            .foregroundStyle(checked ? Color.chatPaperMuted : Color.chatPaperInk)
            .lineLimit(lineLimit)
            .offset(x: shake)
            .overlay {
                ChatScribbleLine(loops: loops)
                    .trim(from: 0, to: progress)
                    .stroke(Color.chatPaperInk.opacity(0.85),
                            style: StrokeStyle(lineWidth: 1.4, lineCap: .round, lineJoin: .round))
                    .padding(.horizontal, -2)
                    .accessibilityHidden(true)
            }
            .overlay(alignment: .trailing) {
                GeometryReader { geo in
                    if progress > 0 && progress < 1 {
                        ChatPencilMark()
                            .position(x: geo.size.width * progress, y: geo.size.height * 0.35)
                    }
                }
                .allowsHitTesting(false)
            }
            .onAppear {
                progress = checked ? 1 : 0
            }
            .onChange(of: checked) { _, value in
                if reduceMotion {
                    progress = value ? 1 : 0
                } else {
                    withAnimation(.easeOut(duration: value ? 0.3 : 0.08)) {
                        progress = value ? 1 : 0
                    }
                    if value { shakeWord() }
                }
            }
    }

    private func shakeWord() {
        Task { @MainActor in
            for step in 0..<6 {
                shake = step % 2 == 0 ? 2 : -2
                try? await Task.sleep(for: .milliseconds(48))
            }
            shake = 0
        }
    }
}

/// One new row printing on the paper. The paper grows the row in 220 ms, then the word types on.
struct ChatPrintedRow: View {
    let text: String
    var getterSymbol: String? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var visible = 0

    private var shown: String {
        String(text.prefix(visible))
    }

    private var spoken: String {
        if let getterSymbol { return "\(text), to get, \(getterSymbol) is getting it" }
        return "\(text), to get"
    }

    var body: some View {
        HStack(spacing: 0) {
            Text("[ ] ")
                .font(.system(.callout, design: .monospaced))
                .foregroundStyle(Color.chatPaperInk)
                .accessibilityHidden(true)
            Text(shown.isEmpty ? " " : shown)
                .font(.system(.callout, design: .monospaced))
                .foregroundStyle(Color.chatPaperInk)
            if let getterSymbol {
                ChatElementTile(symbol: getterSymbol, side: 28, edge: .chatPaperMuted,
                                fill: .clear, textColor: .chatPaperInk)
                    .padding(.leading, 8)
            }
            Spacer(minLength: 0)
        }
        .frame(minHeight: 48, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken)
        .onAppear {
            guard visible == 0 else { return }
            if reduceMotion {
                visible = text.count
                return
            }
            let steps = max(1, text.count)
            let stepMs = max(1, 300 / steps)
            Task { @MainActor in
                for index in 1...steps {
                    try? await Task.sleep(for: .milliseconds(stepMs))
                    visible = index
                }
            }
        }
    }
}

/// The paper printing a new row: it grows the row, then types the word on, letter by letter.
struct ChatPrintingPaperView: View {
    let title: String
    let text: String
    var getterSymbol: String? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var grown = false

    var body: some View {
        ChatPaperSurface(torn: true, corner: 12) {
            VStack(alignment: .leading, spacing: 0) {
                Text(title)
                    .font(.system(.footnote, design: .monospaced, weight: .bold))
                    .foregroundStyle(Color.chatPaperInk)
                    .padding(.bottom, 6)
                    .overlay(alignment: .bottom) { ChatPerforatedDivider() }
                if grown {
                    ChatPrintedRow(text: text, getterSymbol: getterSymbol)
                        .transition(.opacity)
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 12)
            .padding(.bottom, 18)
            .frame(width: 280, alignment: .leading)
        }
        .onAppear {
            guard !grown else { return }
            if reduceMotion {
                grown = true
            } else {
                withAnimation(.easeOut(duration: 0.22)) { grown = true }
            }
        }
        .accessibilityElement(children: .contain)
    }
}

/// The "got it all" stamp. Courier Prime Bold, red, a 2-point border, turned -12 degrees.
struct ChatGotItAllStamp: View {
    var compact = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var scale: CGFloat = 1

    var body: some View {
        Text("got it all")
            .font(.title(compact ? 14 : 18))
            .foregroundStyle(Color.chatStamp)
            .lineLimit(1)
            .padding(.horizontal, compact ? 6 : 8)
            .padding(.vertical, 3)
            .background(Color(red: 253 / 255, green: 247 / 255, blue: 235 / 255).opacity(0.87),
                        in: RoundedRectangle(cornerRadius: 8))
            .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.chatStamp, lineWidth: 2))
            .rotationEffect(.degrees(-12))
            .scaleEffect(scale)
            .accessibilityLabel("everything is checked off")
            .onAppear {
                guard !reduceMotion else {
                    scale = 1
                    return
                }
                scale = 1.7
                withAnimation(.easeOut(duration: 0.2)) { scale = 1 }
            }
    }
}

/// Swing rules for the small paper: 4+ messages from 2+ people in 20 s, at most once in 10 minutes.
struct ChatSwingGate {
    static let windowMs: Int64 = 20_000
    static let cooldownMs: Int64 = 600_000
    private var lastSwing: Int64?

    mutating func shouldSwing(times: [(time: Int64, person: String)], now: Int64,
                              touching: Bool, paperOpen: Bool, animationsOn: Bool) -> Bool {
        guard animationsOn, !touching, !paperOpen else { return false }
        if let lastSwing, now - lastSwing < ChatSwingGate.cooldownMs { return false }
        let recent = times.filter { $0.time <= now && now - $0.time <= ChatSwingGate.windowMs }
        guard recent.count >= 4, Set(recent.map(\.person)).count >= 2 else { return false }
        lastSwing = now
        return true
    }
}

/// The small floating paper: 152 wide, turned 3 degrees, with a torn bottom edge.
struct ChatPaperMiniView: View {
    let title: String
    let lines: [ChatPaperItem]
    var onTap: () -> Void = {}
    var swingTrigger: Int = 0

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var angle: Double = 3
    @State private var offset: CGSize = .zero
    @State private var baseOffset: CGSize = .zero

    private var openCount: Int {
        lines.filter { !$0.checked }.count
    }

    private var leftLabel: String {
        if openCount == 0 && !lines.isEmpty { return "all \(lines.count)" }
        return "\(openCount) to get"
    }

    private var slip: Bool {
        dynamicTypeSize >= .xxxLarge
    }

    private var ordered: [ChatPaperItem] {
        lines.sorted { ($0.checked ? 1 : 0) < ($1.checked ? 1 : 0) }
    }

    private var shown: [ChatPaperItem] {
        let all = ordered
        if all.count > 6 { return Array(all.prefix(5)) }
        return all
    }

    var body: some View {
        Button(action: onTap) {
            content
        }
        .buttonStyle(.plain)
        .rotationEffect(.degrees(angle), anchor: UnitPoint(x: 0.88, y: 0.06))
        .offset(offset)
        .simultaneousGesture(
            DragGesture()
                .onChanged { value in
                    offset = CGSize(width: baseOffset.width + value.translation.width,
                                    height: baseOffset.height + value.translation.height)
                }
                .onEnded { _ in
                    baseOffset = offset
                }
        )
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("shopping list, \(leftLabel), tap to open")
        .accessibilityAddTraits(.isButton)
        .onChange(of: swingTrigger) { _, _ in
            guard !reduceMotion else { return }
            Task { @MainActor in
                let steps: [(Double, Double)] = [(-2, 0.30), (6.5, 0.38), (1, 0.37), (4, 0.33), (3, 0.32)]
                for step in steps {
                    withAnimation(.easeInOut(duration: step.1)) { angle = step.0 }
                    try? await Task.sleep(for: .milliseconds(Int(step.1 * 1000)))
                }
            }
        }
    }

    @ViewBuilder
    private var content: some View {
        if slip {
            ChatPaperSurface(torn: true, corner: 12) {
                Text("\(openCount) to get")
                    .font(.system(.body, design: .monospaced, weight: .bold))
                    .foregroundStyle(Color.chatPaperInk)
                    .padding(.leading, 14)
                    .padding(.trailing, 18)
                    .padding(.top, 12)
                    .padding(.bottom, 18)
                    .frame(width: 152, alignment: .leading)
            }
        } else {
            ChatPaperSurface(torn: true, corner: 12) {
                VStack(alignment: .leading, spacing: 0) {
                    Text(title)
                        .font(.system(.footnote, design: .monospaced, weight: .bold))
                        .foregroundStyle(Color.chatPaperInk)
                        .lineLimit(1)
                        .padding(.bottom, 6)
                        .overlay(alignment: .bottom) { ChatPerforatedDivider() }
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(shown) { line in
                            HStack(spacing: 6) {
                                ChatScribbledWord(text: line.name, checked: line.checked, style: .footnote)
                                if let getter = line.getterSymbol {
                                    ChatElementTile(symbol: getter, side: 18, edge: .chatPaperMuted,
                                                    fill: .clear, textColor: .chatPaperInk)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        if shown.count < ordered.count {
                            Text("+ \(ordered.count - shown.count) more")
                                .font(.system(.footnote, design: .monospaced))
                                .foregroundStyle(Color.chatPaperMuted)
                        }
                    }
                    .padding(.vertical, 5)
                    .overlay(alignment: .bottom) { ChatPerforatedDivider() }
                    Text(leftLabel)
                        .font(.system(.caption, design: .monospaced, weight: .bold))
                        .foregroundStyle(Color.chatPaperInk)
                        .padding(.top, 6)
                        .padding(.trailing, 12)
                }
                .padding(.leading, 12)
                .padding(.trailing, 12)
                .padding(.top, 12)
                .padding(.bottom, 18)
                .frame(width: 152, alignment: .leading)
                .overlay {
                    if openCount == 0 && !lines.isEmpty {
                        ChatGotItAllStamp()
                    }
                }
            }
        }
    }
}

/// The open paper: check off items, see who is getting them, and fold it up again.
struct ChatOpenPaperView: View {
    let title: String
    let items: [ChatPaperItem]
    var onToggle: (String) -> Void = { _ in }
    var onEdit: (String) -> Void = { _ in }
    var onFold: () -> Void = {}

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var dip: CGFloat = 0

    private var allDone: Bool {
        !items.isEmpty && items.allSatisfy(\.checked)
    }

    private var leftLabel: String {
        let left = items.filter { !$0.checked }.count
        if left == 0 && !items.isEmpty { return "all \(items.count)" }
        return "\(left) to get"
    }

    private var largeText: Bool {
        dynamicTypeSize >= .xxLarge
    }

    var body: some View {
        ChatPaperSurface(torn: false, corner: 20, curl: 30) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 8) {
                    Text(title)
                        .font(.title(20))
                        .foregroundStyle(Color.chatPaperInk)
                        .lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityAddTraits(.isHeader)
                    Button(action: onFold) {
                        Text("fold up")
                            .underline()
                            .font(.system(.body, design: .monospaced))
                            .foregroundStyle(Color.chatPaperInk)
                            .frame(minHeight: 44)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.bottom, 4)
                .overlay(alignment: .bottom) { ChatPerforatedDivider() }

                VStack(alignment: .leading, spacing: 0) {
                    ForEach(items) { item in
                        HStack(spacing: 0) {
                            Button {
                                onToggle(item.id)
                            } label: {
                                HStack(spacing: 0) {
                                    Text(item.checked ? "[x] " : "[ ] ")
                                        .font(.system(.callout, design: .monospaced))
                                        .foregroundStyle(Color.chatPaperInk)
                                        .accessibilityHidden(true)
                                    ChatScribbledWord(text: item.name, checked: item.checked,
                                                      style: .callout, lineLimit: 2)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                    if let getter = item.getterSymbol {
                                        ChatElementTile(symbol: getter, side: 28, edge: .chatPaperMuted,
                                                        fill: .clear, textColor: .chatPaperInk,
                                                        label: "\(getter) is getting \(item.name)")
                                            .padding(.leading, 8)
                                    }
                                }
                                .padding(.vertical, 6)
                                .frame(minHeight: 48, alignment: .leading)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("\(item.name), \(item.checked ? "checked" : "to get")")
                            .accessibilityAddTraits(item.checked ? AccessibilityTraits.isSelected : [])

                            Button {
                                onEdit(item.id)
                            } label: {
                                Text("…")
                                    .font(.system(.title3, design: .monospaced))
                                    .foregroundStyle(Color.chatPaperInk)
                                    .frame(width: 48, height: 48)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("change \(item.name)")
                        }
                    }
                }
                .padding(.vertical, 4)

                if largeText && allDone {
                    ChatGotItAllStamp(compact: true)
                        .frame(maxWidth: .infinity)
                        .padding(.top, 8)
                }

                Text(leftLabel)
                    .font(.system(.callout, design: .monospaced, weight: .bold))
                    .foregroundStyle(Color.chatPaperInk)
                    .padding(.top, 8)
            }
            .padding(.leading, 20)
            .padding(.trailing, 12)
            .padding(.top, 12)
            .padding(.bottom, 22)
            .overlay {
                if allDone && !largeText {
                    ChatGotItAllStamp()
                }
            }
        }
        .offset(y: dip)
        .onAppear {
            guard allDone, !reduceMotion else { return }
            withAnimation(.easeOut(duration: 0.1)) { dip = 3 }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
                withAnimation(.easeOut(duration: 0.16)) { dip = 0 }
            }
        }
    }
}
