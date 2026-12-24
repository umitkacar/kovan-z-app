import Foundation
import UserNotifications

/// Opens what the computer has sealed, before iOS shows the alert. Apple has carried it and could not read it. Whatever does not
/// open stays as it came: "An agent needs you", and no button.
final class AlertService: UNNotificationServiceExtension {
    private var show: ((UNNotificationContent) -> Void)?
    private var words: UNNotificationContent?

    override func didReceive(_ request: UNNotificationRequest, withContentHandler show: @escaping (UNNotificationContent) -> Void) {
        (self.show, words) = (show, request.content)
        let sealed = request.content.userInfo["kovan"] as? [String: Any]
        let keys = AlertKeychain(group: Bundle.main.object(forInfoDictionaryKey: "KovanAlertGroup") as? String)
        guard let id = sealed?["k"] as? String, let key = keys.owner(of: id)?.key, let alert = HiveAlert.open(sealed, with: key),
              let words = request.content.mutableCopy() as? UNMutableNotificationContent else { return finish() }
        alert.write(into: words)
        self.words = words
        finish()
    }

    /// Time is up: what is there is shown.
    override func serviceExtensionTimeWillExpire() { finish() }

    private func finish() {
        if let words { show?(words) }
        show = nil
    }
}

extension HiveAlert {
    func write(into words: UNMutableNotificationContent) {
        words.categoryIdentifier = category
        switch kind {
        case .question(let question):
            words.title = name
            words.body = [question.title, question.command].compactMap { $0 }.map(TalkText.clean).joined(separator: "\n")
        case .waiting:
            words.title = name
            words.body = String(localized: "She waits at the terminal.")
        case .stopped(1):
            words.title = name
            words.body = String(localized: "She has stopped at an error and waits for you.")
        case .stopped(let count): words.body = String(localized: "\(count) agents have stopped at an error.")
        case .over:
            words.title = name
            words.body = String(localized: "Nobody waits any more.")
        case .hello: words.body = String(localized: "Alerts work.")
        }
        // All of one agent stand together.
        if let agent { words.threadIdentifier = agent.pin }
    }
}
