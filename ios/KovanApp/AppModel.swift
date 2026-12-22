import Foundation
import KovanKit
import SwiftUI

/// Holds the pairing and the last data read from the Mac. Polls only while the app is in the foreground.
@MainActor
final class AppModel: ObservableObject {
    enum Link: Equatable {
        case starting
        case live
        /// The Mac did not answer; what is shown is the last good reading.
        case unreachable(String)
        /// The Mac answered with an error that is not about the network.
        case failing(String)
    }

    @Published private(set) var pairing: Pairing?
    @Published private(set) var sessions: [SessionGroup] = []
    @Published private(set) var inbox: InboxReport?
    @Published private(set) var link: Link = .starting
    @Published private(set) var lastGood: Date?
    @Published var notice: String?
    /// Set after the phone claimed a code: the 6-digit number the Mac also prints before it asks its owner.
    @Published private(set) var confirmCode: String?

    static let interval: Duration = .seconds(3)
    private(set) var client: KovanClient?
    private var loop: Task<Void, Never>?

    init() {
        pairing = PairingStore.load()
        if let pairing { client = KovanClient(pairing: pairing) }
    }

    // MARK: pairing

    /// A `kovan://pair?...` link opened by the camera or another app. Shown to the person first; never paired silently.
    @Published var pendingLink: String?

    func pair(with text: String) async throws {
        let offer = try PairingOffer.parse(text)
        let name = UIDevice.current.name
        defer { confirmCode = nil }
        let pairing = try await KovanClient.pair(offer: offer, deviceName: name) { [weak self] claim in
            await MainActor.run { self?.confirmCode = claim.displayCode }
        }
        guard PairingStore.save(pairing) else { throw KovanError.badReply("could not save the pairing in the Keychain") }
        self.pairing = pairing
        client = KovanClient(pairing: pairing)
        sessions = []
        inbox = nil
        link = .starting
        notice = nil
        start()
    }

    /// Forget the pairing on this phone. Revoking the token on the Mac is `kovan-app revoke`.
    func unpair(reason: String? = nil) {
        stop()
        PairingStore.clear()
        pairing = nil
        client = nil
        sessions = []
        inbox = nil
        lastGood = nil
        link = .starting
        notice = reason
    }

    // MARK: polling

    func start() {
        guard loop == nil, client != nil else { return }
        loop = Task { [weak self] in
            while !Task.isCancelled {
                await self?.refresh()
                try? await Task.sleep(for: AppModel.interval)
            }
        }
    }

    func stop() {
        loop?.cancel()
        loop = nil
    }

    func refresh() async {
        guard let client else { return }
        do {
            async let list = client.sessions()
            async let box = client.inbox()
            let (l, b) = try await (list, box)
            client.applyRead(ifCurrent: self.client) {
                sessions = l.data
                inbox = b.data
                lastGood = Date()
                link = .live
            }
        } catch {
            client.applyRead(ifCurrent: self.client) {
                if let failure = error as? KovanError {
                    handle(failure)
                } else {
                    link = .failing(error.localizedDescription)
                }
            }
        }
    }

    func handle(_ error: KovanError) {
        switch error {
        case .unauthorized:
            unpair(reason: "This phone is no longer paired with the Mac. Scan a new code.")
        case .unreachable(let why):
            link = .unreachable(why)
        case .notFound:
            link = .failing("The Mac's server does not offer this.")
        case .pairingRefused:
            link = .failing("Pairing refused.")
        case .server(let code, let text):
            link = .failing("Server error \(code)\(text.isEmpty ? "" : ": \(text)")")
        case .badReply(let what):
            link = .failing("Unexpected reply (\(what)).")
        }
    }

    /// Panes that need the person, from the sessions list (attention or blocked/down).
    var attentionCount: Int {
        sessions.flatMap(\.panes).filter { $0.attention || $0.state == .blocked || $0.state == .down }.count
    }
}
