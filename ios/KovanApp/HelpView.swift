import SwiftUI

/// What to do when something does not work. It is part of the app, because the moment a person needs it is the
/// moment nothing can be reached. The same answers, longer, are in docs/troubleshooting.md.
struct HelpView: View {
    enum Topic: String, CaseIterable, Identifiable {
        case unreachable, ways, pairing, empty, typing, letters, lost
        var id: Self { self }
    }

    @State private var open: Topic?

    init(open: Topic? = nil) { _open = State(initialValue: open) }

    var body: some View {
        List {
            ForEach(Topic.allCases) { topic in
                Section {
                    DisclosureGroup(isExpanded: Binding { open == topic } set: { open = $0 ? topic : nil }) {
                        ForEach(Array(steps(topic).enumerated()), id: \.offset) { index, step in
                            HStack(alignment: .firstTextBaseline, spacing: 12) {
                                Text(verbatim: "\(index + 1)")
                                    .font(.system(.subheadline, design: .rounded).weight(.heavy))
                                    .foregroundStyle(Theme.color(.honey))
                                step.fixedSize(horizontal: false, vertical: true)
                            }
                            .font(.callout)
                            .foregroundStyle(Theme.textPrimary)
                            .accessibilityElement(children: .combine)
                        }
                        if topic == .pairing { LocalNetworkButton() }
                    } label: {
                        Label { title(topic).font(.headline) } icon: { Image(systemName: symbol(topic)).foregroundStyle(Theme.color(.honey)) }
                            .modifier(RoomForWords())
                            .foregroundStyle(Theme.textPrimary)
                            .padding(.vertical, 6)
                    }
                }
                .waxRows()
            }
            Section {
                Link("More help on the web", destination: Self.page(.troubleshooting))
            }
            .waxRows()
        }
        .hiveGround()
        .navigationTitle(String(localized: "Help"))
        .navigationBarTitleDisplayMode(.inline)
    }

    enum Page: String { case start, troubleshooting }

    /// A page for people, in the language on the screen.
    static func page(_ page: Page) -> URL {
        URL(string: "https://github.com/umitkacar/kovan-z-app/blob/main/docs/\(AppLanguage.now.code == "tr" ? "tr/" : "")\(page.rawValue).md")!
    }

    private func title(_ topic: Topic) -> Text {
        switch topic {
        case .unreachable: Text("The computer does not answer")
        case .ways: Text("At home and outside")
        case .pairing: Text("Pairing does not work")
        case .empty: Text("I see no agents")
        case .typing: Text("I cannot type")
        case .letters: Text("The letters are too small or cut off")
        case .lost: Text("My phone is lost")
        }
    }

    private func symbol(_ topic: Topic) -> String {
        switch topic {
        case .unreachable: "wifi.exclamationmark"
        case .ways: "house"
        case .pairing: "qrcode"
        case .empty: "hexagon"
        case .typing: "keyboard"
        case .letters: "textformat.size"
        case .lost: "iphone.slash"
        }
    }

    private func steps(_ topic: Topic) -> [Text] {
        switch topic {
        case .ways: [
            Text("At home the phone talks to your computer directly, over your Wi-Fi."),
            Text("Outside it goes through Tailscale, your own private network. Keep it on, here and on the computer."),
            Text("Hive-Z changes from one to the other by itself. You pair only once."),
            Text("You need no SSH, and there is no server of ours in between."),
        ]
        case .unreachable: [
            Text("Is the computer awake, and is the window with `kovan-app serve` still open?"),
            Text("Are both on the same network? Away from home, Tailscale must be on, here and on the computer."),
            Text("Then pull the hive down. The app also tries again by itself every few seconds."),
        ]
        case .pairing: [
            Text("Keep the window with `kovan-app serve` open, and run `kovan-app pair` in a second one."),
            Text("Each code works once, for 5 minutes. If in doubt, make a new one."),
            Text("Did iOS ask about the local network? Hive-Z needs that permission to find your computer."),
        ]
        case .empty: [
            Text("Is an agent running inside KOVAN on the computer?"),
            Text("Start the server with the name your sessions use, usually `kovan-app serve -L kovan`."),
        ]
        case .typing: [
            Text("A phone that was paired with an older version can only watch. Pair it once more."),
            Text("A window with more than one pane can only be watched, so that no key reaches the wrong agent."),
            Text("While an agent asks something, answer in the terminal. The text field waits."),
            Text("Allow and Deny need one setting for Claude Code on the computer. `kovan-app hook --print claude` shows it."),
        ]
        case .letters: [
            Text("In the terminal, spread two fingers to make the letters larger, and drag to see the rest of a line."),
            Text("Everywhere else the letters are as large as the settings of the phone say."),
            Text("Turn the phone on its side: a wide window then fits."),
        ]
        case .lost: [
            Text("On the computer, `kovan-app devices` lists your phones, and `kovan-app revoke` with the ID cuts one off."),
            Text("Your agents keep running. What they write is not stored on the phone."),
        ]
        }
    }
}

/// iOS asks only once. After a no, only its own settings can say yes.
private struct LocalNetworkButton: View {
    @Environment(\.openURL) private var openURL

    var body: some View {
        Button {
            if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
        } label: { Text("Open the settings of the phone").fingertip() }
        .font(.callout.weight(.semibold))
    }
}

/// Help where the trouble is. Each opens the page at the right question.
struct HelpButton: View {
    let topic: HelpView.Topic
    @State private var shown = false

    var body: some View {
        Button { shown = true } label: {
            Text("What can I do?")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.color(.honey))
                .frame(minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .sheet(isPresented: $shown) {
            NavigationStack {
                HelpView(open: topic)
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) { Button("Done") { shown = false } }
                    }
            }
        }
    }
}
