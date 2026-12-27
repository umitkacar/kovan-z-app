import KovanKit
import SwiftUI

struct SettingsView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject private var language: LanguageChoice
    @AppStorage(Owner.asks) private var asks = false
    @AppStorage(Sounds.haveSong) private var hasMusic = true
    @AppStorage(Song.key) private var song = Song.first
    @AppStorage(Dance.isOn) private var dances = true
    @AppStorage(Appearance.key) private var appearance = Appearance.phone
    private static let privacyPolicy = URL(string: "https://github.com/umitkacar/kovan-z-app/blob/main/docs/privacy.md")!

    var body: some View {
        Form {
            if let p = model.pairing {
                Section {
                    ComputerCard(pairing: p)
                    NavigationLink { ConnectionDetails().heardOpening() } label: { Text("Connection details") }
                    NavigationLink { ComputersPage(others: model.others).heardOpening() } label: { LabeledContent("Computers") { Quiet { Text(verbatim: "\(model.paired.count)") } } }
                }
                .waxRows()
            }
            if model.mayType {
                Section {
                    Toggle("Ask who it is when Hive-Z opens", isOn: Binding(get: { asks }, set: { wanted in
                        guard !wanted else { return asks = true }
                        // Only the owner takes the door away.
                        Task { if await Owner.isThere() { asks = false } }
                    }))
                } footer: { Quiet {
                    Text("Face ID, Touch ID or the passcode of this phone. So a phone that somebody else picks up writes nothing on your computer.")
                } }
                .waxRows()
            }
            if let alerts = model.alerts { AlertsSection(alerts: alerts) }
            Section {
                NavigationLink { SoundPage().heardOpening() } label: {
                    LabeledContent("Music and sounds") { Quiet { Text(verbatim: hasMusic ? song.title : String(localized: "No music", comment: "Settings, beside Music and sounds")) } }
                }
            }
            .waxRows()
            Section {
                Toggle("Dance for finished work", isOn: $dances)
                    .onChange(of: dances) { _, on in if on { Dance.shared.rehearse() } }
            } footer: { Quiet {
                Text("When an agent has finished, the bees dance under fireworks. Not with Reduce Motion or in Low Power Mode.")
            } }
            .waxRows()
            Section {
                // Each language by its own name, so that a person finds it in any other.
                RoomyPicker(title: Text("Language"), selection: $language.language, choices: [
                    (.phone, Text("As the phone")), (.english, Text(verbatim: "English")), (.turkish, Text(verbatim: "Türkçe"))])
                RoomyPicker(title: Text("Appearance"), selection: $appearance, choices: [
                    (.phone, Text("Automatic")), (.day, Text("Day")), (.night, Text("Night"))])
            }
            .onChange(of: language.language) { Sounds.shared.touch() }
            .onChange(of: appearance) { Sounds.shared.touch() }
            .waxRows()
            Section {
                NavigationLink { HelpView().heardOpening() } label: { Text("Help") }
                Link("Privacy policy", destination: Self.privacyPolicy)
                NavigationLink { LicencesPage().heardOpening() } label: { Text("Open source licences") }
            } footer: {
                // Whoever asks for help is asked for it first.
                if let version = Self.version { Quiet { Text("Version \(version.name) (\(version.build))") } }
            }
            .waxRows()
        }
        .hiveGround()
        .navigationTitle(String(localized: "Settings"))
        .task(id: model.pairing?.computer) { await model.alerts?.offer() }
    }

    private static var version: (name: String, build: String)? {
        guard let info = Bundle.main.infoDictionary, let name = info["CFBundleShortVersionString"] as? String, let build = info["CFBundleVersion"] as? String else { return nil }
        return (name, build)
    }
}

/// Only where the computer can send some.
private struct AlertsSection: View {
    @ObservedObject var alerts: AlertSwitch

    var body: some View {
        if alerts.isOffered {
            Section {
                NavigationLink { AlertsPage(alerts: alerts).heardOpening() } label: {
                    LabeledContent("Alerts") { Quiet { Text(verbatim: alerts.isWanted ? String(localized: "On", comment: "Settings, beside Alerts") : String(localized: "Off", comment: "Settings, beside Alerts")) } }
                }
            }
            .waxRows()
        }
    }
}

/// The computer this phone belongs to: awake or asleep, seen when, and what the phone may do there.
private struct ComputerCard: View {
    @EnvironmentObject var model: AppModel
    let pairing: Pairing
    @Environment(\.dynamicTypeSize) private var textSize

    private var isLive: Bool { model.link == .live }

    var body: some View {
        // Beside the queen the largest letters broke a word in the middle.
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(spacing: 14))
        layout {
            BeeCharacterView(character: isLive ? .queen : .queenAsleep, kind: .scout, still: true)
                .frame(width: 84, height: 84)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: model.names[pairing.computer] ?? clean(pairing.name))
                    .font(.system(.title3, design: .rounded).weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                    // Whole: two computers of one name differ in their last signs, and here somebody looks which one it is.
                    .fixedSize(horizontal: false, vertical: true)
                HStack(spacing: 6) {
                    Circle().fill(Theme.color(isLive ? .leaf : .coral)).frame(width: 8, height: 8).accessibilityHidden(true)
                    Text(verbatim: [model.linkText, model.lastGood?.momentText(.shortened)].compactMap { $0 }.joined(separator: " · "))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.color(isLive ? .leaf : .coral))
                }
                typing.font(.footnote).foregroundStyle(Theme.textSecondary)
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }

    /// What this phone may do is decided at the pairing: only a phone with a key can type.
    private var typing: Text {
        if pairing.key == nil { return Text("This phone only watches. To type, it needs a newer server on the computer and a new pairing.") }
        // The pairing allows it, and the owner of the computer does not.
        let reaches = model.sessions.flatMap(\.panes).compactMap(\.reach)
        if !reaches.isEmpty, reaches.allSatisfy({ $0.refusal == .managed }) { return Text("This computer only lets you look. Its owner decides that.") }
        return Text("This phone reads and types. What you type goes to the agent on your computer.")
    }
}

/// Numbers for the day something is wrong, and the way out.
struct ConnectionDetails: View {
    @EnvironmentObject var model: AppModel
    @State private var confirm = false

    var body: some View {
        Form {
            if let p = model.pairing {
                Group {
                    Section {
                        LabeledContent("Address") { Quiet { Text(verbatim: model.way?.text ?? p.address) } }
                        if let way = model.way {
                            LabeledContent("Way") { way.kind.words.foregroundStyle(Theme.textSecondary) }
                        }
                        LabeledContent("Certificate") {
                            Quiet { Text(verbatim: Fingerprint.beginning(p.fp) + " …").font(.caption.monospaced()) }
                        }
                        LabeledContent("Device ID") { Quiet { Text(verbatim: clean(p.deviceID)) } }
                        LabeledContent("Connection") { Quiet { Text(verbatim: model.linkText) } }
                        if let t = model.lastGood {
                            LabeledContent("Last reading") { Quiet { Text(verbatim: t.momentText(.standard)) } }
                        }
                    }
                    Section {
                        NavigationLink { ConnectionCheckPage().heardOpening() } label: { Text("Connection check") }
                    } footer: { Quiet {
                        Text("Something does not work? It looks at each way and at the computer.")
                    } }
                    Section {
                        Button(role: .destructive) { confirm = true } label: { Text("Unpair this phone").foregroundStyle(Theme.danger) }
                    } footer: { Quiet {
                        Text("To cut this phone off on the computer as well, run `kovan-app devices` there, then `kovan-app revoke` with the ID of this phone.")
                    } }
                }
                .waxRows()
            }
        }
        .hiveGround()
        .navigationTitle(String(localized: "Connection details"))
        .navigationBarTitleDisplayMode(.inline)
        .confirmsUnpairing($confirm) { model.unpair() }
    }
}

extension Address.Kind {
    var words: Text {
        switch self {
        case .wifi: Text("Wi-Fi")
        case .tailscale: Text(verbatim: "Tailscale")
        case .other: Text("Direct", comment: "The way to the computer: neither Wi-Fi nor Tailscale")
        }
    }
}

private extension AppModel {
    var linkText: String {
        switch link {
        case .starting: return String(localized: "Connecting")
        case .live: return String(localized: "Live", comment: "The connection to the Mac works now")
        case .unreachable: return String(localized: "Computer unreachable")
        case .failing(let t): return t
        case .off: return String(localized: "off its list", comment: "State of the connection: the computer has taken this phone off its list")
        }
    }
}
