import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

extension Theme {
    /// A caution that does not wait for the person (coral is kept for "needs you").
    static let warning = color(.honey)
    /// A failure. Rose, apart from coral; at least 4.5:1 on cellFill and background, light and dark.
    static let danger: Color = {
        #if canImport(UIKit)
        return Color(uiColor: UIColor { UIColor($0.userInterfaceStyle == .dark ? roseDark : roseLight) })
        #else
        // The app is iOS; this branch only lets the design stills render on macOS.
        return Color(nsColor: NSColor(name: nil) {
            NSColor($0.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua ? roseDark : roseLight)
        })
        #endif
    }()
    /// Under white words, in both looks: 8:1.
    static let dangerFill = roseLight
    private static let roseLight = Color(red: 0.612, green: 0.122, blue: 0.290)
    private static let roseDark = Color(red: 0.957, green: 0.561, blue: 0.694)

    /// The one spring for everything that arrives.
    static let arrive = Animation.spring(response: 0.45, dampingFraction: 0.78)
}

/// The one main action of a screen: dark words on honey (white on honey is not readable).
struct HoneyButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            // What cannot be pressed now can still be read: its words do not fade with it.
            .foregroundStyle(enabled ? Color(red: 0.16, green: 0.10, blue: 0.03) : Theme.textSecondary)
            .frame(maxWidth: .infinity, minHeight: 30)
            .padding(.vertical, 12)
            .padding(.horizontal, 18)
            .background(enabled ? AnyShapeStyle(Theme.accent.gradient) : AnyShapeStyle(Theme.cellFill), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(Theme.cellStroke, lineWidth: enabled ? 0 : 1))
            .shadow(color: Theme.accent.opacity(enabled ? 0.35 : 0), radius: configuration.isPressed ? 4 : 14, y: 4)
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.97 : 1)
            .animation(reduceMotion ? nil : .spring(duration: 0.25), value: configuration.isPressed)
            .onChange(of: configuration.isPressed) { _, isDown in if isDown { Sounds.shared.touch() } }
    }
}

extension View {
    /// A wax card, for content outside a list.
    func waxCard() -> some View {
        padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.cellFill, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.6))
            }
    }

    /// The hive's ground behind a list or a form. Rows take `waxRows()`.
    func hiveGround() -> some View {
        readable().scrollContentBackground(.hidden).background(Theme.background.ignoresSafeArea())
    }

    func waxRows() -> some View {
        listRowBackground(Theme.cellFill).listRowSeparatorTint(Theme.cellStroke.opacity(0.6))
    }
}

/// What a new person reads first: the living hive, one promise, three steps.
struct WelcomeHeader: View {
    var paused = false

    var body: some View {
        VStack(spacing: 18) {
            WelcomeHive(paused: paused)
                .frame(height: 250)
                .padding(.horizontal, -20) // to the screen edges
            VStack(spacing: 8) {
                Text("Your agents,\none hive")
                    .font(.system(.largeTitle, design: .rounded, weight: .heavy))
                    .foregroundStyle(Theme.textPrimary)
                    .accessibilityAddTraits(.isHeader)
                Text("See who is working, who is done and who needs you.")
                    .font(.body)
                    .foregroundStyle(Theme.textSecondary)
                    .padding(.horizontal, 24)
            }
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// The largest letters need the whole width of a small phone: what stands before the words goes above them, else they break inside.
struct RoomForWords: ViewModifier {
    @Environment(\.dynamicTypeSize) private var textSize
    func body(content: Content) -> some View { content.labelStyle(Style(isLarge: textSize.isAccessibilitySize)) }

    private struct Style: LabelStyle {
        let isLarge: Bool
        func makeBody(configuration: Configuration) -> some View {
            if isLarge {
                VStack(alignment: .leading, spacing: 6) { configuration.icon; configuration.title }
            } else {
                Label(configuration)
            }
        }
    }
}

/// A large title is one line and never two: in the largest letters it was cut, so there the small one in the bar says it whole.
struct WholeTitle: ViewModifier {
    @Environment(\.dynamicTypeSize) private var textSize
    func body(content: Content) -> some View { content.navigationBarTitleDisplayMode(textSize.isAccessibilitySize ? .inline : .automatic) }
}

struct PairSteps: View {
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            step(1, Text("On the computer, start the server, then run:"))
            CopyCommand(text: "kovan-app pair")
            Link(destination: HelpView.page(.start)) {
                Text("First time? Every step is on this page.")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Theme.color(.honey))
                    .multilineTextAlignment(.leading)
                    .frame(minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
            }
            step(2, Text("Scan the code it shows, here or with the iPhone camera."))
            step(3, Text("Check that both screens show the same number."))
            Label("The phone then trusts only that computer's certificate.", systemImage: "lock.shield")
                .font(.footnote)
                .foregroundStyle(Theme.textSecondary)
        }
        .waxCard()
    }

    private func step(_ number: Int, _ text: Text) -> some View {
        (textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))) {
            Text(verbatim: "\(number)")
                .font(.system(.subheadline, design: .rounded, weight: .heavy))
                .dynamicTypeSize(...DynamicTypeSize.xxxLarge) // its cell does not grow
                .foregroundStyle(Theme.textPrimary)
                .frame(width: 30, height: 34)
                .background { Hexagon().fill(Theme.accent.opacity(0.25)) }
                .overlay { Hexagon().stroke(Theme.accent, lineWidth: 1.5) }
            text
                .font(.callout)
                .foregroundStyle(Theme.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }
}

/// A command for the Mac. Copied here it can be pasted there when both devices share a clipboard.
struct CopyCommand: View {
    let text: String
    @State private var copied = false

    var body: some View {
        HStack(alignment: .center, spacing: 10) {
            Text(verbatim: text)
                .font(.footnote.monospaced())
                .foregroundStyle(Theme.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button {
                #if canImport(UIKit)
                UIPasteboard.general.string = text
                #endif
                copied = true
            } label: {
                Image(systemName: copied ? "checkmark" : "doc.on.doc")
                    .foregroundStyle(Theme.textPrimary)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(copied ? Text("Copied") : Text("Copy the command"))
        }
        .padding(.leading, 12)
        .padding(.vertical, 4)
        .background(Theme.background, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .task(id: copied) {
            guard copied else { return }
            try? await Task.sleep(for: .seconds(2))
            copied = false
        }
    }
}

/// The number both screens must show, one wax cell per digit.
struct ConfirmCode: View {
    let code: String
    @Environment(\.dynamicTypeSize) private var textSize
    private var isLarge: Bool { textSize.isAccessibilitySize }
    /// In a row of six the largest digits have no room, so each half has one of its own.
    private var rows: [String] { isLarge ? code.split(separator: " ").map(String.init) : [code] }

    var body: some View {
        VStack(spacing: 14) {
            Text("Confirm on your computer").font(.headline).foregroundStyle(Theme.textPrimary)
            VStack(spacing: 6) {
                ForEach(Array(rows.enumerated()), id: \.offset) { _, row in digits(row) }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text("Confirmation code \(code.filter { $0 != " " }.map { String($0) }.joined(separator: " "))"))
            Text("Answer y on the computer only if it shows this same number.")
                .font(.footnote).foregroundStyle(Theme.textSecondary).multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
    }

    private func digits(_ row: String) -> some View {
        HStack(spacing: 6) {
            ForEach(Array(row.enumerated()), id: \.offset) { _, digit in
                // The blank between the two halves is a gap and no cell: an empty one would look like a digit that is missing.
                if digit == " " {
                    Color.clear.frame(width: 8, height: 1)
                } else {
                    Text(verbatim: String(digit))
                        .font(.system(size: isLarge ? 58 : 30, weight: .bold, design: .rounded).monospacedDigit())
                        .foregroundStyle(Theme.textPrimary)
                        .minimumScaleFactor(0.6)
                        .frame(maxWidth: isLarge ? 96 : 48, minHeight: isLarge ? 100 : 54)
                        .background { Hexagon().fill(Theme.background) }
                        .overlay { Hexagon().stroke(Theme.accent, lineWidth: 2) }
                }
            }
        }
    }
}
