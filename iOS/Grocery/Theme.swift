import SwiftUI
import UIKit

extension Color {
    /// Coral: the one main action, and what the app noticed.
    static let notice = Color(red: 1.0, green: 0.541, blue: 0.4)
}

extension Font {
    /// Titles use Courier Prime Bold. Everything else is the system monospace.
    static func title(_ size: CGFloat) -> Font {
        .custom("CourierPrime-Bold", size: size, relativeTo: .body)
    }
}

/// The main action on a screen: coral with black text, at least 48pt high.
struct NoticeButtonStyle: ButtonStyle {
    var enabled = true

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(.body, design: .monospaced))
            .foregroundStyle(enabled ? Color.black : Color.secondary)
            .frame(maxWidth: .infinity, minHeight: 48)
            .padding(.horizontal, 10)
            .background(enabled ? Color.notice.opacity(configuration.isPressed ? 0.75 : 1.0) : Color.primary.opacity(0.08),
                        in: RoundedRectangle(cornerRadius: 8))
    }
}

/// A quieter action: primary ink, outline, at least 48pt high.
struct OutlineButtonStyle: ButtonStyle {
    var enabled = true

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(.body, design: .monospaced))
            .foregroundStyle(enabled ? Color.primary : Color.secondary)
            .frame(maxWidth: .infinity, minHeight: 48)
            .padding(.horizontal, 10)
            .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.primary.opacity(enabled ? 0.6 : 0.25)))
            .opacity(configuration.isPressed ? 0.6 : 1)
    }
}

extension View {
    func terminalField() -> some View {
        self.padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(Color.primary.opacity(0.07), in: RoundedRectangle(cornerRadius: 8))
    }

    func tapTarget() -> some View {
        self.frame(minHeight: 44)
    }
}

/// A setting that is on or off, said in words.
struct ToggleRow: View {
    let text: String
    let on: Bool
    var enabled = true
    let change: () -> Void

    var body: some View {
        Button(action: change) {
            HStack {
                Text(text)
                    .foregroundStyle(enabled ? Color.primary : Color.secondary)
                Spacer()
                Text(on ? "[on]" : "[off]")
                    .foregroundStyle(enabled ? Color.primary : Color.secondary)
            }
            .frame(minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityValue(on ? "on" : "off")
    }
}

/// > title when closed, v title when open.
struct FoldRow: View {
    let text: String
    let open: Bool
    let tap: () -> Void

    var body: some View {
        Button(action: tap) {
            Text("\(open ? "v" : ">") \(text)")
                .frame(minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
