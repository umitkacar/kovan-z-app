import KovanKit
import SwiftUI

struct StateBadge: View {
    let state: String

    init(text: String) { state = text }

    var body: some View {
        Text(verbatim: Words.capitals(Words.state(state)))
            .font(.caption2.weight(.semibold).monospaced())
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .foregroundStyle(color)
            // On the plain ground, not on a tint of itself: light tones stay above 4.5:1.
            .background(Theme.background, in: RoundedRectangle(cornerRadius: 5))
            .overlay { RoundedRectangle(cornerRadius: 5).strokeBorder(color.opacity(0.45)) }
            .accessibilityLabel(Text("State: \(Words.state(state))", comment: "VoiceOver. The argument is a state, for example working"))
    }

    var color: Color { Self.color(of: state) }

    static func color(of state: String) -> Color {
        switch state {
        case "working", "running", "accepted", "verified", "result": return Theme.color(.honey)
        case "blocked", "needs you", "needs_input": return Theme.color(.coral)
        case "partial", "unsent input": return Theme.warning
        case "failed", "turn failed", "expired", "orphaned", "offline": return Theme.danger
        case "done", "ok": return Theme.color(.leaf)
        case "standby", "idle", "waiting", "pending": return Theme.color(.wax)
        default: return Theme.color(.gray) // also "down": the hive's dim tone is too faint for a word
        }
    }
}

/// Shown above every list: says plainly whether the data is live or the last good reading.
struct LinkBanner: View {
    @EnvironmentObject var model: AppModel
    @State private var confirms = false

    var body: some View {
        switch model.link {
        case .live, .starting:
            EmptyView()
        case .unreachable:
            banner(String(localized: "Computer unreachable"), detail: since, systemImage: "wifi.exclamationmark", color: Theme.danger, help: .unreachable)
        case .failing(let text):
            banner(text, detail: since, systemImage: "exclamationmark.triangle", color: Theme.warning)
        case .off:
            VStack(alignment: .leading, spacing: 4) {
                banner(String(localized: "The computer has taken this phone off its list."),
                       detail: String(localized: "What you have written here is kept. Scan a new code with the camera of this phone, or unpair it."),
                       systemImage: "iphone.slash", color: Theme.danger, help: .pairing)
                Button(role: .destructive) { confirms = true } label: { Text("Unpair this phone").fingertip() }.foregroundStyle(Theme.danger)
            }
            .confirmsUnpairing($confirms) { model.unpair() }
        }
    }

    var since: String {
        guard let t = model.lastGood else { return String(localized: "No data yet.") }
        return String(localized: "Showing the last reading from \(t.momentText(.standard)).", comment: "The argument is a time")
    }

    func banner(_ title: String, detail: String, systemImage: String, color: Color, help: HelpView.Topic? = nil) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: systemImage).foregroundStyle(color)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: title).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.textPrimary)
                Text(verbatim: detail).font(.caption).foregroundStyle(Theme.textSecondary)
                if let help { HelpButton(topic: help) }
            }
            Spacer()
        }
        .padding(10)
        .background(Theme.cellFill, in: RoundedRectangle(cornerRadius: 12))
        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(color.opacity(0.6)) }
        .accessibilityElement(children: .contain)
    }
}

/// Over every page of the sample hive: nobody may take a prepared agent for a real one.
struct SampleBar: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
            Text("This is a sample: nobody here is real, and no tap reaches a computer.")
                .font(.footnote)
                .foregroundStyle(Theme.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button { model.leaveSample() } label: {
                Text("Pair").font(.footnote.weight(.semibold)).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
            }
            .foregroundStyle(Theme.color(.honey))
            .accessibilityHint("Pair with your computer")
        }
        .padding(.horizontal, 16)
        .background(Theme.accent.opacity(0.14))
        .accessibilityElement(children: .contain)
    }
}

/// With the largest letters a sign beside the words takes a fifth of each line, and long words break in two. Then it stands above them.
struct RoomyLabelStyle: LabelStyle {
    @Environment(\.dynamicTypeSize) private var textSize

    func makeBody(configuration: Configuration) -> some View {
        if textSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 6) { configuration.icon; configuration.title }
        } else {
            Label(configuration)
        }
    }
}

/// Words beside the matter: the head and the foot of a list, what stands behind a name. The grey of iOS is made for white; on our cream
/// it has 3:1, and small letters need 4.5:1.
struct Quiet<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View { content.foregroundStyle(Theme.textSecondary) }
}

/// The same for a name and what is said about it: two narrow columns are no reading.
struct RoomyContentStyle: LabeledContentStyle {
    @Environment(\.dynamicTypeSize) private var textSize

    func makeBody(configuration: Configuration) -> some View {
        if textSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) { configuration.label; configuration.content }.accessibilityElement(children: .combine)
        } else {
            LabeledContent(configuration)
        }
    }
}

/// A choice in a list. iOS keeps what is chosen on one line, and with the largest letters it cuts its middle out. Then name and choice
/// stand one above the other, and both may break.
struct RoomyPicker<Value: Hashable>: View {
    let title: Text
    @Binding var selection: Value
    let choices: [(value: Value, name: Text)]
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        if textSize.isAccessibilitySize {
            Menu { picker.pickerStyle(.inline) } label: {
                VStack(alignment: .leading, spacing: 4) {
                    title.foregroundStyle(Theme.textPrimary)
                    HStack(alignment: .firstTextBaseline) {
                        choices.first { $0.value == selection }?.name
                        Image(systemName: "chevron.up.chevron.down").imageScale(.small).accessibilityHidden(true)
                    }
                    .foregroundStyle(Theme.color(.honey))
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
                .accessibilityElement(children: .combine)
            }
        } else {
            picker
        }
    }

    private var picker: some View {
        Picker(selection: $selection) { ForEach(choices, id: \.value) { $0.name.tag($0.value) } } label: { title }
    }
}

/// Back to the newest words. With the largest letters only its sign, in the corner: across the page it would lie over Allow and Deny.
struct LatestButton: View {
    let go: () -> Void
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        let isLarge = textSize.isAccessibilitySize
        Button(action: go) {
            Group {
                if isLarge { Image(systemName: "arrow.down").accessibilityLabel(Text("Latest")) } else { Label("Latest", systemImage: "arrow.down") }
            }
            .font(.subheadline.weight(.semibold))
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            .foregroundStyle(Theme.background)
            .padding(.horizontal, isLarge ? 10 : 16)
            .frame(minWidth: 44, minHeight: 44)
            .background(Theme.textPrimary, in: Capsule())
            .shadow(color: .black.opacity(0.25), radius: 10, y: 4)
        }
        .buttonStyle(.plain)
        .frame(maxWidth: .infinity, alignment: isLarge ? .trailing : .center)
        .padding(.horizontal, 12)
        .padding(.bottom, 12)
    }
}

func clean(_ text: String?) -> String { Display.clean(text ?? "") }

extension View {
    /// Room for a finger. It belongs to the label of a button: a frame around the button leaves only its letters to be hit.
    func fingertip() -> some View { frame(minWidth: 44, minHeight: 44).contentShape(.rect) }

    /// The one question before a pairing goes, wherever it is asked.
    func confirmsUnpairing(_ asks: Binding<Bool>, unpair: @escaping () -> Void) -> some View {
        confirmationDialog("Forget the pairing on this phone?", isPresented: asks, titleVisibility: .visible) {
            Button("Unpair", role: .destructive, action: unpair)
        } message: { Text("Your unsent messages to its agents are deleted as well.") + Text(verbatim: "\n") + Text("Messages that your computer already has can still reach your agents, for two hours at most after you sent them. 'kovan-app revoke' on the computer stops them.") }
        .whenLeft { asks.wrappedValue = false }
    }
}
