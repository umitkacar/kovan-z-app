import KovanKit
import SwiftUI

/// Why does something not work? What the phone reaches just now, and what the computer says about itself. It looks only when
/// the page opens and when the person asks again, and it repairs nothing by itself.
struct ConnectionCheckPage: View {
    @EnvironmentObject var model: AppModel
    @State private var report: ConnectionReport?
    @State private var looks = true
    @State private var round = 0

    var body: some View {
        Form {
            if let report {
                let troubles = report.troubles
                Section {
                    if troubles.isEmpty {
                        CheckRow(isGood: true) { Text("Everything that the phone needs is there.") }
                    } else {
                        ForEach(Array(troubles.enumerated()), id: \.offset) { _, trouble in
                            CheckRow(isGood: false) { trouble.words }
                        }
                    }
                }
                .waxRows()
                Section {
                    ForEach(report.ways, id: \.address) { way in
                        LabeledContent {
                            (way.isUsed ? Text("in use") : way.answers ? Text("answers") : Text("no answer from here"))
                                .foregroundStyle(way.answers ? Theme.color(.leaf) : Theme.textSecondary)
                        } label: {
                            way.address.kind.words
                            Text(verbatim: way.address.text).font(.caption.monospaced()).foregroundStyle(Theme.textSecondary)
                        }
                    }
                } header: { Quiet {
                    Text("Ways to the computer")
                } } footer: { Quiet {
                    Text("At home the Wi-Fi answers, outside only Tailscale.")
                } }
                .waxRows()
                if case .checks(_, let kovan) = report.word {
                    Section {
                        if report.state(of: .kovan) == .ok { CheckRow(isGood: true) { Text("KOVAN answers.") } }
                        if report.state(of: .claude) == .ok {
                            CheckRow(isGood: true) { Text("Claude Code is found. Whether it is signed in, the computer cannot tell.") }
                        }
                        if report.state(of: .questions) == .ok {
                            CheckRow(isGood: true) { Text("Allow and Deny come to the phone. Sessions that began before the setting do not use it.") }
                        }
                        if let kovan { LabeledContent("Version") { Text(verbatim: kovan).foregroundStyle(Theme.textSecondary) } }
                    } header: { Quiet {
                        Text("On the computer")
                    } }
                    .waxRows()
                }
            }
            Section {
                Button { round += 1 } label: {
                    HStack {
                        Text("Check again")
                        if looks { Spacer(); ProgressView() }
                    }
                }
                .disabled(looks)
            }
            .waxRows()
        }
        .labeledContentStyle(RoomyContentStyle())
        .hiveGround()
        .navigationTitle(String(localized: "Connection check"))
        .navigationBarTitleDisplayMode(.inline)
        .task(id: round) {
            looks = true
            // An empty answer means that this pairing or this computer knows no check.
            let new = await model.source?.checkConnection() ?? ConnectionReport(ways: [], word: .oldHost)
            guard !Task.isCancelled else { return }
            (report, looks) = (new, false)
        }
    }
}

private struct CheckRow<Words: View>: View {
    let isGood: Bool
    @ViewBuilder let words: Words
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        (textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 10))) {
            Image(systemName: isGood ? "checkmark.circle.fill" : "exclamationmark.circle.fill")
                .foregroundStyle(Theme.color(isGood ? .leaf : .coral))
                .accessibilityLabel(isGood ? Text("In order") : Text("Look at this"))
            VStack(alignment: .leading, spacing: 6) { words }
        }
        .accessibilityElement(children: .combine)
    }
}

private extension ConnectionReport.Trouble {
    @ViewBuilder var words: some View {
        switch self {
        case .silent:
            Text("The computer does not answer. One of these is the reason:")
            Text("It sleeps or is switched off.")
            Text("The window with `kovan-app serve` is closed.")
            Text("Away from home: Tailscale is off, on the phone or on the computer.")
            Text("The phone is on another network.")
        case .unsigned: Text("The phone could not use its key, so nothing was sent. That happens when it was locked at that moment. Try again. If it stays so, copy what you still need, then unpair in Settings and pair again.")
        case .stuck: Text("The computer is reached, but its answer does not come through. Switch Tailscale or Wi-Fi off and on, or try again.")
        case .cut: Text("Small answers come through, large ones do not. Either the computer is very busy, or the network on this way loses them. Wait a moment, then try another network.")
        case .stranger: Text("The computer does not know this phone at the moment. If it stays so, pair the phone again.")
        case .clock: Text("The clocks of the phone and the computer are too far apart. Let both set the time by themselves.")
        case .oldHost: Text("The computer needs a newer kovan-app for this.")
        case .failed: Text("The computer answers, but not to this question. Try again in a moment.")
        case .kovanOff: Text("KOVAN does not answer. Type on the computer: `kovan doctor`")
        case .kovanOld: Text("KOVAN is too old for a terminal on the phone. Install the new one.")
        case .noClaude: Text("Claude Code is not found, so nothing can be started from here.")
        case .noQuestions: Text("Allow and Deny do not come to the phone. Type on the computer: `kovan-app hook --print claude`")
        case .tailscaleNotHere: Text("Tailscale is open at the computer but does not answer this phone. Outside you need it: is it on in the phone, with the same account?")
        case .gone(.tailscale): Text("Tailscale is off at the computer. Outside, the phone does not find it then.")
        case .gone: Text("The computer has lost its address in the Wi-Fi. Is it on the network?")
        case .notKnown(let subject):
            switch subject {
            case .kovan: Text("How KOVAN is, the computer cannot tell.")
            case .claude: Text("Whether Claude Code is there, the computer cannot tell.")
            case .questions: Text("Whether Allow and Deny come to the phone, the computer cannot tell. It could not read all settings of Claude Code.")
            case .wifi, .tailscale: Text("How its ways are, the computer cannot tell.")
            }
        }
    }
}
