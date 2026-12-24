import KovanKit
import SwiftUI

/// Whether this phone tells the person when the app is closed and an agent waits. The page says what is so, not what was wished.
struct AlertsPage: View {
    @ObservedObject var alerts: AlertSwitch
    @State private var trial: AlertTrial?

    var body: some View {
        Form {
            Section {
                Toggle("Alerts", isOn: Binding(get: { alerts.isWanted }, set: { on in
                    trial = nil
                    Task { if on { await alerts.turnOn() } else { await alerts.turnOff() } }
                }))
                .disabled(alerts.isBusy)
                if let words = Self.words(alerts.phase) {
                    Text(verbatim: words).font(.subheadline).foregroundStyle(Theme.textSecondary)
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
            if alerts.phase == .on {
                Section {
                    Button("Send a trial") { Task { trial = await alerts.trial() } }.disabled(alerts.isBusy)
                    if let words = trial.flatMap(Self.words) {
                        Text(verbatim: words).font(.subheadline).foregroundStyle(Theme.textSecondary)
                    }
                }
                .waxRows()
            }
        }
        .hiveGround()
        .navigationTitle("Alerts")
        .navigationBarTitleDisplayMode(.inline)
        .task { await alerts.start() }
    }

    static func words(_ phase: AlertSwitch.Phase) -> String? {
        switch phase {
        case .unknown, .off, .on: nil
        case .notAllowedHere: String(localized: "Alerts are not allowed for this app. You can allow them in the settings of the phone.")
        case .unavailable(let why): words(why)
        case .oldHost: String(localized: "The computer needs a newer kovan-app for alerts.")
        case .notAllowedThere: String(localized: "The computer does not allow it from this phone.")
        case .failed: String(localized: "Apple gave this phone no address for alerts. Try again when it is online.")
        case .unsure: String(localized: "The computer did not answer. The app asks it again when you open it.")
        }
    }

    private static func words(_ why: AlertState.Why) -> String {
        switch why {
        case .noKey: String(localized: "This computer is not set up for alerts yet, so it cannot send any.")
        case .otherApp: String(localized: "The computer is set up for alerts of another version of the app.")
        case .refused: String(localized: "Apple does not let the computer send alerts any more. They have to be set up there again.")
        case .address: String(localized: "Apple has a new address for this phone. Close the app and open it again.")
        case .noWay: String(localized: "The computer did not reach Apple the last time.")
        case .other: String(localized: "The computer cannot send alerts now. This phone does not know the reason.")
        }
    }

    static func words(_ trial: AlertTrial) -> String? {
        switch trial {
        case .sent: String(localized: "Sent. It comes in a moment.")
        case .busy: String(localized: "The last one is only a moment old. Wait ten seconds.")
        case .unsure, .noAnswer: String(localized: "Nobody knows whether it was sent.")
        case .notReady(.unavailable(let why)): words(why)
        case .notReady: String(localized: "The computer did not send it. Switch alerts off and on again.")
        }
    }
}
