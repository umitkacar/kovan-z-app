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
    /// True while the first pairing request waits for iOS local network access (bounded, cancellable).
    @Published private(set) var waitingForNetwork = false

    static let interval: Duration = .seconds(3)
    private(set) var client: KovanClient?
    private var loop: Task<Void, Never>?
    /// One pairing attempt at a time; Cancel or a newer link makes older attempts powerless (I1).
    private let attempts = PairingAttempts()
    private var pairTask: Task<Void, Never>?
    @Published private(set) var pairingInProgress = false
    /// Reads of the same screen can overlap (timer and pull); an older reply never overwrites a newer one (I5).
    private let sessionsOrder = ReadOrder()
    private let inboxOrder = ReadOrder()

    init() {
        pairing = PairingStore.load()
        if let pairing { client = KovanClient(pairing: pairing) }
    }

    // MARK: pairing

    /// A `kovan://pair?...` link opened by the camera or another app. Shown to the person first; never paired silently.
    @Published var pendingLink: String?

    /// Starts a pairing attempt and makes any older one powerless. `done` gets the error, or nil on success
    /// (and on cancel, when nothing is shown).
    func startPairing(_ text: String, done: @escaping @MainActor (Error?) -> Void) {
        pairTask?.cancel()
        let id = attempts.begin()
        mirrorShown()   // attempt A's code or network wait disappears at once
        pairingInProgress = true
        pairTask = Task { [weak self] in
            guard let self else { return }
            do {
                try await self.pair(with: text, attempt: id)
                done(nil)
            } catch is CancellationError {
                done(nil)
            } catch {
                // Decided apart from commit-once: a failed save after the commit is still this attempt's error.
                done(self.attempts.mayReport(id) ? error : nil)
            }
            self.attempts.finish(id)
            if !self.attempts.inProgress { self.pairingInProgress = false }
        }
    }

    /// Cancel: the running attempt stops and a late approval from the Mac saves nothing.
    func cancelPairing() {
        attempts.cancel()
        pairTask?.cancel()
        pairTask = nil
        pairingInProgress = false
        mirrorShown()
    }

    /// The pairing screen shows only what the running attempt owns (PairingAttempts).
    private func mirrorShown() {
        confirmCode = attempts.shownCode
        waitingForNetwork = attempts.waitingForNetwork
    }

    private func pair(with text: String, attempt: UUID) async throws {
        let offer = try PairingOffer.parse(text)
        let name = UIDevice.current.name
        defer {
            attempts.clearShown(for: attempt)
            mirrorShown()
        }
        let pairing = try await KovanClient.pair(
            offer: offer,
            deviceName: name,
            onNetworkWait: { [weak self] in
                await MainActor.run {
                    guard let self, self.attempts.waitForNetwork(for: attempt) else { return }
                    self.mirrorShown()
                }
            },
            waiting: { [weak self] claim in
                await MainActor.run {
                    guard let self, self.attempts.show(code: claim.displayCode, for: attempt) else { return }
                    self.mirrorShown()
                }
            }
        )
        var saved = false
        let current = attempts.commit(attempt) { saved = PairingStore.save(pairing) }
        guard current else { throw CancellationError() }
        guard saved else {
            throw KovanError.badReply("could not save the pairing in the Keychain; the previous pairing is kept")
        }
        pendingLink = nil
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
        let removed = PairingStore.clear()
        pairing = nil
        client = nil
        sessions = []
        inbox = nil
        lastGood = nil
        link = .starting
        notice = removed ? reason : [reason, "The pairing could not be removed from this phone's Keychain; it may come back after a restart. Try Unpair again."].compactMap { $0 }.joined(separator: " ")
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

    /// Sessions and Inbox are published each on its own (I3), in request order (I5), and only for the
    /// pairing that asked (identity).
    func refresh() async {
        guard let client else { return }
        let sTicket = sessionsOrder.ticket()
        let iTicket = inboxOrder.ticket()
        let (s, i) = await client.readSessionsAndInbox()
        client.applyRead(ifCurrent: self.client) {
            // Only results that were really applied may change the link and the time of the last reading.
            let applied = [
                sessionsOrder.applied(sTicket, s) { sessions = $0.data },
                inboxOrder.applied(iTicket, i) { inbox = $0.data },
            ].compactMap { $0 }
            switch RefreshVerdict.from(applied: applied) {
            case .unchanged:
                break
            case .live:
                lastGood = Date()
                link = .live
            case .partial(let failure) where failure != .unauthorized:
                lastGood = Date()
                link = .failing("Part of the data could not be read (\(Self.describe(failure))). The rest is live.")
            case .partial(let failure), .failed(let failure):
                handle(failure)
            }
        }
    }

    static func describe(_ error: KovanError) -> String {
        switch error {
        case .unreachable(let why), .networkRefused(let why): return why
        case .server(let code, let text): return "server error \(code)\(text.isEmpty ? "" : ": \(text)")"
        case .badReply(let what): return "unexpected reply: \(what)"
        case .notFound: return "not offered by this server"
        case .unauthorized: return "not paired"
        case .pairingRefused: return "pairing refused"
        }
    }

    func handle(_ error: KovanError) {
        switch error {
        case .unauthorized:
            unpair(reason: "This phone is no longer paired with the Mac. Scan a new code.")
        case .unreachable(let why), .networkRefused(let why):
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
