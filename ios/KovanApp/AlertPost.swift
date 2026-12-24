import Combine
import KovanKit
import UIKit
import UserNotifications

/// Between iOS and the alerts: the permission, the address, the buttons, and an answer that is given without opening the app.
@MainActor
final class AlertPost: NSObject, AlertPhone {
    static let shared = AlertPost()
    /// Where the extension finds them too.
    nonisolated static let keys = AlertKeychain(group: Bundle.main.object(forInfoDictionaryKey: "KovanAlertGroup") as? String)
    private var waiting: [UUID: CheckedContinuation<Data?, Never>] = [:]
    private let center = UNUserNotificationCenter.current()
    /// Whom the person wants to see. A tap can be what starts the app: it waits here until there is a hive to show.
    private let visits = PassthroughSubject<Void, Never>()
    private(set) var visit: AlertVisit? { didSet { if visit != nil { visits.send() } } }
    var visited: AnyPublisher<Void, Never> { visits.eraseToAnyPublisher() }
    func takeVisit() -> AlertVisit? { defer { visit = nil }; return visit }

    /// Before the app has started: a tap on a button may be what starts it.
    func open() {
        center.delegate = self
        nameButtons()
    }

    /// Both ask for Face ID or the code first: the key that signs an answer can be read only while the phone is unlocked.
    func nameButtons() {
        let allow = UNNotificationAction(identifier: LockScreenAnswer.Tap.allow.rawValue, title: String(localized: "Allow"), options: .authenticationRequired)
        let deny = UNNotificationAction(identifier: LockScreenAnswer.Tap.deny.rawValue, title: String(localized: "Deny"), options: [.authenticationRequired, .destructive])
        // For whoever hides the words of alerts while the phone is locked.
        let hidden = String(localized: "alert.needs_you", defaultValue: "An agent needs you", comment: "An alert whose words are hidden or cannot be opened")
        center.setNotificationCategories(Set(HiveAlert.Category.allCases.map { its in
            let buttons = switch its {
            case .both: [allow, deny]
            case .deny: [deny]
            case .none: [UNNotificationAction]()
            }
            return UNNotificationCategory(identifier: its.rawValue, actions: buttons, intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: hidden)
        }))
    }

    // MARK: what the switch asks of the phone

    func mayShow(asks: Bool) async -> Bool {
        if asks { return (try? await center.requestAuthorization(options: [.alert, .sound, .badge])) == true }
        return [.authorized, .provisional, .ephemeral].contains(await center.notificationSettings().authorizationStatus)
    }

    /// iOS answers in its own time, and without a network perhaps never.
    func address() async -> Data? {
        let mine = UUID()
        return await withCheckedContinuation { done in
            waiting[mine] = done
            UIApplication.shared.registerForRemoteNotifications()
            Task {
                try? await Task.sleep(for: .seconds(15))
                waiting.removeValue(forKey: mine)?.resume(returning: nil) // this one alone: another may have begun just now
            }
        }
    }

    func came(_ address: Data?) {
        let all = waiting
        waiting = [:]
        all.values.forEach { $0.resume(returning: address) }
    }

    func giveBack() { UIApplication.shared.unregisterForRemoteNotifications() }

    /// The hive of this computer is on the glass and says who waits there, so its alerts say it no more. Those of another computer
    /// stay: it tells each question only once.
    func seen(_ computer: String) async {
        let all = await center.deliveredNotifications().map { ($0.request.identifier, ($0.request.content.userInfo["kovan"] as? [String: Any])?["k"] as? String) }
        let old = all.filter { !Self.keys.isNews($0.1, open: computer) }.map(\.0)
        center.removeDeliveredNotifications(withIdentifiers: old)
        try? await center.setBadgeCount(all.count - old.count)
    }

    // MARK: an answer from the lock screen

    private func give(_ tap: LockScreenAnswer.Tap, to sealed: [String: Any]?) async {
        // The computer that has sealed it, whichever is open.
        let owner = (sealed?["k"] as? String).flatMap(Self.keys.owner(of:)), alert = owner.flatMap { HiveAlert.open(sealed, with: $0.key) }
        // Should iOS end the app before there is a word, this one comes by itself: silence is left only where it is true.
        let doubt = UUID().uuidString
        await say(.unsure, of: alert, as: doubt, after: 25)
        var outcome = LockScreenAnswer.Outcome.notPossible
        if let pairing = Computers().all.first(where: { $0.computer == owner?.computer }), let source = ComputerSource(pairing: pairing) {
            let wasSeen = await center.notificationSettings().showPreviewsSetting != .never
            outcome = await LockScreenAnswer.give(tap, to: alert, wasSeen: wasSeen, by: source)
        }
        center.removePendingNotificationRequests(withIdentifiers: [doubt])
        await say(outcome, of: alert)
    }

    private func say(_ outcome: LockScreenAnswer.Outcome, of alert: HiveAlert?, as id: String = UUID().uuidString, after seconds: TimeInterval? = nil) async {
        // Silence means that it was sent. Everything else is said, since nobody looks at the app now.
        guard let words = Self.words(outcome) else { return }
        let note = UNMutableNotificationContent()
        (note.title, note.body, note.sound) = (alert?.name ?? "", words, .default)
        try? await center.add(UNNotificationRequest(identifier: id, content: note, trigger: seconds.map { UNTimeIntervalNotificationTrigger(timeInterval: $0, repeats: false) }))
    }

    static func words(_ outcome: LockScreenAnswer.Outcome) -> String? {
        switch outcome {
        case .sent: nil
        case .changed: String(localized: "The question has changed. Nothing was sent.")
        case .unreachable: String(localized: "Nothing was sent: the computer cannot be reached.")
        case .late: String(localized: "Too late to be sure, so nothing was sent. Try again.")
        case .notPossible: String(localized: "Nothing was sent. Open the app to answer.")
        case .unsure: String(localized: "Nobody knows whether your answer arrived. Look into the app.")
        }
    }
}

/// Both with the handler, not in their 'async' form: that one gives iOS its word back from a thread of its own, and UIKit ends an app
/// that does so. A tap on an alert that started the app was enough (seen on a phone, 24 December 2026).
extension AlertPost: UNUserNotificationCenterDelegate {
    /// The app is open: the hive shows by itself who waits. Only a trial is shown, since the person looks out for it.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                            withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) {
        let sealed = notification.request.content.userInfo["kovan"] as? [String: Any]
        guard sealed != nil else { return done([.banner, .sound]) }
        let alert = (sealed?["k"] as? String).flatMap(AlertPost.keys.owner(of:)).flatMap { HiveAlert.open(sealed, with: $0.key) }
        done(alert?.kind == .hello ? [.banner, .sound] : [])
    }

    /// iOS keeps the app awake until 'done' is called.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                            withCompletionHandler done: @escaping () -> Void) {
        nonisolated(unsafe) let sealed = response.notification.request.content.userInfo["kovan"] as? [String: Any], done = done
        let action = response.actionIdentifier
        Task { @MainActor in
            defer { done() }
            // On the alert itself and not on a button of it.
            if action == UNNotificationDefaultActionIdentifier {
                if let its = AlertVisit(sealed, keys: AlertPost.keys) { visit = its }
            } else if let tap = LockScreenAnswer.Tap(rawValue: action) {
                await give(tap, to: sealed)
            }
        }
    }
}
