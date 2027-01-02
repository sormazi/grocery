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

private struct ChatGlyphInfo: Equatable {
    var word: Int
    var breakBefore: Bool
}

private struct ChatGlyphInfoKey: LayoutValueKey {
    static let defaultValue = ChatGlyphInfo(word: 0, breakBefore: false)
}

private struct ChatGlyphFramesKey: PreferenceKey {
    static var defaultValue: [Int: CGRect] = [:]

    static func reduce(value: inout [Int: CGRect], nextValue: () -> [Int: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, new in new })
    }
}

private struct ChatScribbleGlyph {
    let character: Character
    let info: ChatGlyphInfo
}

private struct ChatScribbleRow {
    var minX: CGFloat
    var maxX: CGFloat
    var minY: CGFloat
    var maxY: CGFloat
    var count: Int
}

/// Lays out one glyph per column in a monospaced font. Words stay whole and wrap between words;
/// only a word wider than the line breaks, then it continues over as many lines as it needs.
private struct ChatWordFlowLayout: Layout {
    private struct Run {
        var word: Int
        var indices: [Int]
        var width: CGFloat
        var breakBefore: Bool
    }

    private struct Arrangement {
        var origins: [CGPoint]
        var sizes: [CGSize]
        var size: CGSize
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        return arrange(subviews: subviews, maxWidth: maxWidth).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let result = arrange(subviews: subviews, maxWidth: bounds.width)
        for index in subviews.indices {
            subviews[index].place(at: CGPoint(x: bounds.minX + result.origins[index].x,
                                              y: bounds.minY + result.origins[index].y),
                                  proposal: ProposedViewSize(result.sizes[index]))
        }
    }

    private func arrange(subviews: Subviews, maxWidth: CGFloat) -> Arrangement {
        let count = subviews.count
        guard count > 0 else { return Arrangement(origins: [], sizes: [], size: .zero) }
        let sizes = (0..<count).map { subviews[$0].sizeThatFits(.unspecified) }
        let lineHeight = sizes.map(\.height).max() ?? 0
        let spaceWidth = sizes[0].width
        var runs: [Run] = []
        for index in 0..<count {
            let info = subviews[index][ChatGlyphInfoKey.self]
            if !runs.isEmpty, runs[runs.count - 1].word == info.word {
                runs[runs.count - 1].indices.append(index)
                runs[runs.count - 1].width += sizes[index].width
            } else {
                runs.append(Run(word: info.word, indices: [index], width: sizes[index].width,
                                breakBefore: info.breakBefore))
            }
        }
        let limit = maxWidth.isFinite && maxWidth > 0 ? maxWidth : .greatestFiniteMagnitude
        var origins = [CGPoint](repeating: .zero, count: count)
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowWidth: CGFloat = 0
        var widest: CGFloat = 0
        var hasContent = false
        func newRow() {
            widest = max(widest, rowWidth)
            y += lineHeight
            x = 0
            rowWidth = 0
            hasContent = false
        }
        for run in runs {
            if run.breakBefore && hasContent { newRow() }
            if run.width <= limit {
                if hasContent && x + run.width > limit { newRow() }
                for index in run.indices {
                    origins[index] = CGPoint(x: x, y: y)
                    x += sizes[index].width
                    rowWidth = max(rowWidth, x)
                    hasContent = true
                }
                x += spaceWidth
            } else {
                if hasContent { newRow() }
                for index in run.indices {
                    let width = sizes[index].width
                    if hasContent && x + width > limit { newRow() }
                    origins[index] = CGPoint(x: x, y: y)
                    x += width
                    rowWidth = max(rowWidth, x)
                    hasContent = true
                }
                x += spaceWidth
            }
        }
        widest = max(widest, rowWidth)
        let height = lineHeight > 0 ? y + lineHeight : 0
        return Arrangement(origins: origins, sizes: sizes, size: CGSize(width: widest, height: height))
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

/// One loose pen line for each wrapped line of the word, drawn left to right in 300 ms and erased in 80 ms.
private struct ChatScribbleShape: Shape {
    var rows: [ChatScribbleRow]
    var progress: CGFloat

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var all = Path()
        guard !rows.isEmpty else { return all }
        let count = rows.count
        for (index, row) in rows.enumerated() {
            let start = CGFloat(index) / CGFloat(count)
            let end = CGFloat(index + 1) / CGFloat(count)
            if progress <= start { break }
            let lineProgress = max(0, min(1, (progress - start) / max(0.0001, end - start)))
            guard lineProgress > 0 else { continue }
            let width = max(1, row.maxX - row.minX)
            let height = max(1, row.maxY - row.minY)
            let midY = (row.minY + row.maxY) / 2
            let loops = max(1, row.count / 2)
            let amplitude = min(max(height * 0.22, 2), 6)
            let steps = 48
            for step in 0...steps {
                let t = CGFloat(step) / CGFloat(steps) * lineProgress
                let x = row.minX + width * t
                let y = midY + CGFloat(sin(Double(t) * Double.pi * 2 * Double(loops))) * amplitude
                if step == 0 {
                    all.move(to: CGPoint(x: x, y: y))
                } else {
                    all.addLine(to: CGPoint(x: x, y: y))
                }
            }
        }
        return all
    }
}

private func chatPencilTip(rows: [ChatScribbleRow], progress: CGFloat) -> CGPoint? {
    guard !rows.isEmpty else { return nil }
    let count = rows.count
    for (index, row) in rows.enumerated() {
        let start = CGFloat(index) / CGFloat(count)
        let end = CGFloat(index + 1) / CGFloat(count)
        if progress < end || index == count - 1 {
            let lineProgress = max(0, min(1, (progress - start) / max(0.0001, end - start)))
            let width = max(1, row.maxX - row.minX)
            return CGPoint(x: row.minX + width * lineProgress, y: (row.minY + row.maxY) / 2)
        }
    }
    return nil
}

private struct ChatPencilFollower: AnimatableModifier {
    var progress: CGFloat
    let rows: [ChatScribbleRow]

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func body(content: Content) -> some View {
        let tip = chatPencilTip(rows: rows, progress: progress)
        return content
            .position(x: tip?.x ?? -100, y: tip?.y ?? -100)
            .opacity(progress > 0 && progress < 1 ? 1 : 0)
    }
}

/// A word on the paper. Words wrap between words; only a word wider than the line breaks.
/// When checked, a loose pen line crosses each wrapped line (in 300 ms) and a small pencil follows it.
struct ChatScribbledWord: View {
    let text: String
    let checked: Bool
    var style: Font.TextStyle = .footnote
    var weight: Font.Weight = .regular

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var progress: CGFloat = 0
    @State private var shake: CGFloat = 0
    @State private var frames: [Int: CGRect] = [:]

    private var glyphs: [ChatScribbleGlyph] {
        var result: [ChatScribbleGlyph] = []
        var word = 0
        var inWord = false
        var breakBefore = false
        for character in text {
            if character.isNewline {
                if inWord {
                    word += 1
                    inWord = false
                }
                breakBefore = true
            } else if character.isWhitespace {
                if inWord {
                    word += 1
                    inWord = false
                }
            } else {
                result.append(ChatScribbleGlyph(character: character,
                                                info: ChatGlyphInfo(word: word, breakBefore: breakBefore && !inWord)))
                breakBefore = false
                inWord = true
            }
        }
        return result
    }

    var body: some View {
        let glyphs = self.glyphs
        ZStack(alignment: .topLeading) {
            ChatWordFlowLayout {
                ForEach(Array(glyphs.enumerated()), id: \.offset) { index, glyph in
                    Text(String(glyph.character))
                        .font(.system(style, design: .monospaced, weight: weight))
                        .foregroundStyle(checked ? Color.chatPaperMuted : Color.chatPaperInk)
                        .fixedSize()
                        .background(
                            GeometryReader { geo in
                                Color.clear.preference(key: ChatGlyphFramesKey.self,
                                                       value: [index: geo.frame(in: .named("chatScribbleSpace"))])
                            }
                        )
                        .accessibilityHidden(true)
                        .layoutValue(key: ChatGlyphInfoKey.self, value: glyph.info)
                }
            }
            .onPreferenceChange(ChatGlyphFramesKey.self) { frames = $0 }

            ChatScribbleShape(rows: rowList(), progress: progress)
                .stroke(Color.chatPaperInk.opacity(0.85),
                        style: StrokeStyle(lineWidth: 1.4, lineCap: .round, lineJoin: .round))
                .allowsHitTesting(false)

            GeometryReader { _ in
                ChatPencilMark()
                    .modifier(ChatPencilFollower(progress: progress, rows: rowList()))
            }
            .allowsHitTesting(false)
        }
        .coordinateSpace(name: "chatScribbleSpace")
        .offset(x: shake)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(text))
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

    private func rowList() -> [ChatScribbleRow] {
        let sorted = frames.values.sorted { first, second in
            if first.minY != second.minY { return first.minY < second.minY }
            return first.minX < second.minX
        }
        var rows: [ChatScribbleRow] = []
        for frame in sorted {
            if var last = rows.last, abs(last.minY - frame.minY) < 1.5 {
                last.minX = min(last.minX, frame.minX)
                last.maxX = max(last.maxX, frame.maxX)
                last.minY = min(last.minY, frame.minY)
                last.maxY = max(last.maxY, frame.maxY)
                last.count += 1
                rows[rows.count - 1] = last
            } else {
                rows.append(ChatScribbleRow(minX: frame.minX, maxX: frame.maxX,
                                            minY: frame.minY, maxY: frame.maxY, count: 1))
            }
        }
        return rows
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
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var visible = 0

    private var shown: String {
        String(text.prefix(visible))
    }

    private var spoken: String {
        if let getterSymbol { return "\(text), to get, \(getterSymbol) is getting it" }
        return "\(text), to get"
    }

    private var checkBox: some View {
        Text("[ ] ")
            .font(.system(.callout, design: .monospaced))
            .foregroundStyle(Color.chatPaperInk)
            .fixedSize(horizontal: true, vertical: true)
            .accessibilityHidden(true)
    }

    private func getterTile(_ symbol: String) -> some View {
        ChatElementTile(symbol: symbol, side: 28, edge: .chatPaperMuted,
                        fill: .clear, textColor: .chatPaperInk)
    }

    var body: some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 0) {
                        checkBox
                        Spacer(minLength: 8)
                        if let getterSymbol {
                            getterTile(getterSymbol)
                        }
                    }
                    Text(shown.isEmpty ? " " : shown)
                        .font(.system(.callout, design: .monospaced))
                        .foregroundStyle(Color.chatPaperInk)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            } else {
                HStack(spacing: 0) {
                    checkBox
                    Text(shown.isEmpty ? " " : shown)
                        .font(.system(.callout, design: .monospaced))
                        .foregroundStyle(Color.chatPaperInk)
                    if let getterSymbol {
                        getterTile(getterSymbol)
                            .padding(.leading, 8)
                    }
                    Spacer(minLength: 0)
                }
            }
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

    private var stackedHeader: Bool {
        dynamicTypeSize.isAccessibilitySize
    }

    private var titleText: some View {
        Text(title)
            .font(.title(20))
            .foregroundStyle(Color.chatPaperInk)
            .lineLimit(2)
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityAddTraits(.isHeader)
    }

    private var foldButton: some View {
        Button(action: onFold) {
            Text("fold up")
                .underline()
                .font(.system(.body, design: .monospaced))
                .foregroundStyle(Color.chatPaperInk)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: true)
                .frame(minHeight: 44)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("fold up")
    }

    private func paperCheckBox(_ item: ChatPaperItem) -> some View {
        Text(item.checked ? "[x] " : "[ ] ")
            .font(.system(.callout, design: .monospaced))
            .foregroundStyle(Color.chatPaperInk)
            .fixedSize(horizontal: true, vertical: true)
            .accessibilityHidden(true)
    }

    private func paperGetterTile(_ item: ChatPaperItem, _ getter: String) -> some View {
        ChatElementTile(symbol: getter, side: 28, edge: .chatPaperMuted,
                        fill: .clear, textColor: .chatPaperInk,
                        label: "\(getter) is getting \(item.name)")
    }

    /// At accessibility sizes the box and the tile share the first line, and the name gets the full paper width.
    @ViewBuilder
    private func paperItemLabel(_ item: ChatPaperItem) -> some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 0) {
                    paperCheckBox(item)
                    Spacer(minLength: 8)
                    if let getter = item.getterSymbol {
                        paperGetterTile(item, getter)
                    }
                }
                ChatScribbledWord(text: item.name, checked: item.checked, style: .callout)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 6)
            .frame(minHeight: 48, alignment: .leading)
            .contentShape(Rectangle())
        } else {
            HStack(spacing: 0) {
                paperCheckBox(item)
                ChatScribbledWord(text: item.name, checked: item.checked, style: .callout)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if let getter = item.getterSymbol {
                    paperGetterTile(item, getter)
                        .padding(.leading, 8)
                }
            }
            .padding(.vertical, 6)
            .frame(minHeight: 48, alignment: .leading)
            .contentShape(Rectangle())
        }
    }

    var body: some View {
        ChatPaperSurface(torn: false, corner: 20, curl: 30) {
            VStack(alignment: .leading, spacing: 0) {
                Group {
                    if stackedHeader {
                        VStack(alignment: .leading, spacing: 0) {
                            titleText
                            HStack(spacing: 0) {
                                Spacer(minLength: 0)
                                foldButton
                            }
                        }
                    } else {
                        HStack(spacing: 8) {
                            titleText
                            foldButton
                        }
                    }
                }
                .padding(.bottom, 4)
                .overlay(alignment: .bottom) { ChatPerforatedDivider() }

                VStack(alignment: .leading, spacing: 0) {
                    ForEach(items) { item in
                        HStack(spacing: 0) {
                            Button {
                                onToggle(item.id)
                            } label: {
                                paperItemLabel(item)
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
