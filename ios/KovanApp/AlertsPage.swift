import KovanKit
import SwiftUI

/// Whether this phone tells the person when the app is closed and an agent waits. The page says what is so, not what was wished.
struct AlertsPage: View {
    @ObservedObject var alerts: AlertSwitch
    @State private var trial: AlertTrial?
    /// Whose way is to end: asked once, as with everything here that takes something away.
    @State private var ending: PassedOn?

    var body: some View {
        Form {
            Section {
                Toggle("Alerts", isOn: Binding(get: { alerts.isWanted }, set: { on in
                    trial = nil
                    Task { if on { await alerts.turnOn() } else { await alerts.turnOff() } }
                }))
                .disabled(alerts.isBusy || isHopeless)
                if let words = Self.words(alerts.phase, by: alerts.helper) {
                    Text(verbatim: words).font(.subheadline).foregroundStyle(Theme.textSecondary)
                }
                // Before the tap: who takes part, what they see of it, and what keeps it alive.
                if !alerts.isWanted, let name = alerts.helper {
                    Text("\(name) sends them on, since this computer has no key of its own. \(name) sees that somebody waits here, not what they ask. Open the app once in two weeks where it can reach \(name).")
                        .font(.subheadline).foregroundStyle(Theme.textSecondary)
                } else if isHopeless, let name = alerts.silent {
                    Text("\(name) does not answer, so nothing can come now.").font(.subheadline).foregroundStyle(Theme.textSecondary)
                } else if isHopeless {
                    Text("This computer has no key of its own, and none of your other computers can send its alerts on.")
                        .font(.subheadline).foregroundStyle(Theme.textSecondary)
                }
                if alerts.phase == .notAllowedHere {
                    Button("Open the settings") {
                        if let place = URL(string: UIApplication.openNotificationSettingsURLString) { UIApplication.shared.open(place) }
                    }
                }
            } footer: { Quiet {
                VStack(alignment: .leading, spacing: 8) {
                    Text("When the app is closed and an agent waits, this phone tells you.")
                    Text("Your own computer sends them through Apple. Apple sees that an agent waits, not what it asks.")
                }
            } }
            .waxRows()
            if !alerts.passesFor.isEmpty {
                Section {
                    ForEach(alerts.passesFor) { one in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: one.name).foregroundStyle(Theme.textPrimary)
                                if let sign = one.sign(among: alerts.passesFor) { Text(verbatim: sign).font(.caption.monospaced()).foregroundStyle(Theme.textSecondary) }
                                if !one.isMine { Text("For another phone: \(one.phone)").font(.caption).foregroundStyle(Theme.textSecondary) }
                            }
                            Spacer()
                            // Its own colour: the red that iOS gives such a button is pale on wax by day.
                            Button(role: .destructive) { ending = one } label: { Text("End").foregroundStyle(Theme.danger) }
                                .buttonStyle(.borderless).disabled(alerts.isBusy)
                                .accessibilityLabel(Text("Stop passing on the alerts of \(one.called(among: alerts.passesFor))"))
                        }
                    }
                } header: {
                    Text("Passes on alerts for").foregroundStyle(Theme.textSecondary)
                } footer: {
                    Text("These computers have no key of their own. This one brings their sealed alerts to Apple and cannot read them.")
                        .foregroundStyle(Theme.textSecondary)
                }
                .waxRows()
            }
            if alerts.phase == .on {
                Section {
                    Button("Send a test alert") { Task { trial = await alerts.trial() } }.disabled(alerts.isBusy)
                    if let words = trial.flatMap({ Self.words($0, by: alerts.helper) }) {
                        Text(verbatim: words).font(.subheadline).foregroundStyle(Theme.textSecondary)
                    }
                }
                .waxRows()
            }
        }
        .hiveGround()
        .navigationTitle(String(localized: "Alerts"))
        .navigationBarTitleDisplayMode(.inline)
        .confirmationDialog(Text("Stop passing on the alerts of \(ending?.called(among: alerts.passesFor) ?? "")?"), isPresented: .init(get: { ending != nil }, set: { if !$0 { ending = nil } }),
                            titleVisibility: .visible, presenting: ending) { one in
            Button("End", role: .destructive) { Task { await alerts.end(one.id) } }
        } message: { one in
            if !one.isMine { Text("They go to another phone: \(one.phone). That phone shows that they were ended only when its Alerts page is opened.") }
        }
        .whenLeft { ending = nil }
        .task { await alerts.open() }
    }

    /// Asked everywhere, and nobody can: a switch that never works is not offered to a finger.
    private var isHopeless: Bool { alerts.hasAsked && !alerts.isWanted && !alerts.canCome }

    static func words(_ phase: AlertSwitch.Phase, by name: String? = nil) -> String? {
        switch phase {
        case .on: name.map { String(localized: "Alerts come by way of \($0).") }
        case .unknown, .off: nil
        case .notAllowedHere: String(localized: "Alerts are not allowed for this app. You can allow them in the settings of the phone.")
        case .unavailable(let why): words(why, by: name)
        case .oldHost: String(localized: "The computer needs a newer kovan-app for alerts.")
        case .notAllowedThere: String(localized: "The computer does not allow it from this phone.")
        case .failed: String(localized: "Apple gave this phone no address for alerts. Try again when it is online.")
        case .unsure: String(localized: "The computer did not answer. The app asks it again when you open it.")
        }
    }

    private static func words(_ why: AlertState.Why, by name: String?) -> String {
        let other = name ?? String(localized: "The other computer")
        return switch why {
        case .silent: String(localized: "\(other) does not answer, so nothing can come now.")
        case .noSlip: String(localized: "\(other) sends nothing on for this computer any more. Switch alerts off and on again.")
        case .closed: String(localized: "Sending alerts on is switched off at one of the two computers.")
        case .noKey: String(localized: "This computer is not set up for alerts yet, so it cannot send any.")
        case .otherApp: String(localized: "The computer is set up for alerts of another version of the app.")
        case .refused: String(localized: "Apple does not let the computer send alerts any more. They have to be set up there again.")
        case .address: String(localized: "Apple has a new address for this phone. Close the app and open it again.")
        case .noWay: String(localized: "The computer did not reach Apple the last time.")
        case .other: String(localized: "The computer cannot send alerts now. This phone does not know the reason.")
        }
    }

    static func words(_ trial: AlertTrial, by name: String? = nil) -> String? {
        switch trial {
        case .sent: String(localized: "Sent. If it does not come, look at the notifications in the settings of the phone.")
        case .busy: String(localized: "The last one is only a moment old. Wait ten seconds.")
        case .unsure, .noAnswer: String(localized: "Nobody knows whether it was sent.")
        case .notReady(.unavailable(let why)): words(why, by: name)
        case .notReady: String(localized: "The computer did not send it. Switch alerts off and on again.")
        }
    }
}
