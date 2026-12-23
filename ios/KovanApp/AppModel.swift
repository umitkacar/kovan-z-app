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
    @Published private(set) var link: Link = .starting {
        didSet { if case .unreachable = link { story.lostTheMac() } }
    }
    /// Who is out, at home or at the queen, and what just changed. Fed only by applied readings.
    @Published private(set) var story = HiveStory()
    /// Who asks for the person, as the queen brings it.
    @Published private(set) var call: HiveCall?
    /// The question on the hive, and the one answer to it.
    let answering = Answering()
    /// The way that is used now: Wi-Fi at home, Tailscale outside. Nil with a pairing that knows one address only.
    @Published private(set) var way: Address?
    @Published private(set) var lastGood: Date?
    @Published var notice: String?
    /// Set after the phone claimed a code: the 6-digit number the Mac also prints before it asks its owner.
    @Published private(set) var confirmCode: String?
    /// True while the first pairing request waits for iOS local network access (bounded, cancellable).
    @Published private(set) var waitingForNetwork = false

    static let interval: Duration = .seconds(3)
    /// Only for a phone paired by version 1: its last lines and its Flow.
    private(set) var client: KovanClient?
    /// Where the agents, their talks and their terminals come from.
    private(set) var source: (any AgentSource)?
    /// A person without a computer looks at the sample hive. A pairing ends it.
    @Published private(set) var isSample = false
    /// Counts the connections. A reading of an earlier one is never shown: another pairing can have the same address.
    private var connection = 0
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
        TalkMemory.standard().prune()
        connect()
    }

    /// The phone with a key speaks contract 2 and may type; the one with a token watches as before.
    private func connect() {
        connection += 1
        way = nil
        if source?.isSample == true { source?.memory.clear() }
        isSample = false
        answering.show(nil, of: nil)
        client = pairing.flatMap { $0.canType ? nil : KovanClient(pairing: $0) }
        source = client.map(ReadOnlySource.init) ?? pairing.flatMap(ComputerSource.init)
        if pairing != nil, source == nil {
            link = .failing(String(localized: "The key of this phone cannot be used. Pair it once more."))
        }
    }

    // MARK: the sample hive

    /// Opens it, or opens it anew: in another language, and with everybody back at the beginning.
    func startSample() {
        guard pairing == nil, !pairingInProgress, let script = try? SampleScript.bundled() else { return }
        leaveReadings()
        connect()
        isSample = true
        source = SampleSource(script, language: AppLanguage.now.code == "tr" ? .tr : .en)
        start()
    }

    func leaveSample() {
        guard isSample else { return }
        leaveReadings()
        connect()
    }

    /// Nothing of one hive may stand in another one.
    private func leaveReadings() {
        stop()
        sessions = []
        story = HiveStory()
        call = nil
        inbox = nil
        lastGood = nil
        link = .starting
        notice = nil
    }

    // MARK: pairing

    /// A pairing code: scanned, pasted, or a `kovan://pair?...` link that another app opened. Shown to the person first; never paired silently.
    @Published var pendingLink: String?

    /// The last attempt came as far as the six digits. From there on the person at the computer may have said yes, and a
    /// failure here does not say that the computer has not kept this phone: it says yes once, and that answer can be lost.
    private(set) var codeWasShown = false

    /// Starts a pairing attempt and makes any older one powerless. `done` gets the error, or nil on success
    /// (and on cancel, when nothing is shown).
    func startPairing(_ text: String, done: @escaping @MainActor (Error?) -> Void) {
        pairTask?.cancel()
        let id = attempts.begin()
        mirrorShown()   // attempt A's code or network wait disappears at once
        pairingInProgress = true
        codeWasShown = false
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
            // A new key for each pairing. Without a Secure Enclave the phone is paired to watch.
            key: try? PhoneKey.inSecureEnclave(),
            onNetworkWait: { [weak self] in
                await MainActor.run {
                    guard let self, self.attempts.waitForNetwork(for: attempt) else { return }
                    self.mirrorShown()
                }
            },
            waiting: { [weak self] claim in
                await MainActor.run {
                    guard let self, self.attempts.show(code: claim.displayCode, for: attempt) else { return }
                    self.codeWasShown = true
                    self.mirrorShown()
                }
            }
        )
        var saved = false
        let current = attempts.commit(attempt) { saved = PairingStore.save(pairing) }
        guard current else { throw CancellationError() }
        guard saved else {
            throw KovanError.badReply(String(localized: "could not save the pairing in the Keychain; the previous pairing is kept", comment: "Follows: Pairing failed:"))
        }
        pendingLink = nil
        leaveReadings()
        self.pairing = pairing
        connect()
        start()
    }

    /// Forget the pairing on this phone. Revoking the token on the Mac is `kovan-app revoke`.
    func unpair(reason: String? = nil) {
        stop()
        let removed = PairingStore.clear()
        let forgotten = TalkMemory.standard().clear()
        pairing = nil
        connect()
        sessions = []
        story = HiveStory()
        call = nil
        inbox = nil
        lastGood = nil
        link = .starting
        notice = removed ? reason : [reason, String(localized: "The pairing could not be removed from this phone's Keychain; it may come back after a restart. Try Unpair again.")].compactMap { $0 }.joined(separator: " ")
        if !forgotten {
            notice = [notice, String(localized: "Your unsent messages could not be removed from this phone. Delete the app to remove them.")].compactMap { $0 }.joined(separator: " ")
        }
    }

    // MARK: polling

    func start() {
        guard loop == nil, source != nil else { return }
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
        guard let source else { return }
        let asked = connection
        let sTicket = sessionsOrder.ticket()
        let iTicket = inboxOrder.ticket()
        let (s, i) = await source.readParts()
        guard asked == connection, !Task.isCancelled else { return }
        if let computer = source as? ComputerSource { await keep(the: computer, asked: asked) }
        guard asked == connection, !Task.isCancelled else { return }
        // Only results that were really applied may change the link and the time of the last reading.
        let applied = [
            sessionsOrder.applied(sTicket, s) {
                sessions = $0
                story.read($0, at: Date())
                call = HiveCall.next(after: call, in: $0)
                answering.show(call?.question, of: call?.agent)
            },
            inboxOrder.applied(iTicket, i) { inbox = $0 },
        ].compactMap { $0 }
        switch RefreshVerdict.from(applied: applied) {
        case .unchanged:
            break
        case .live:
            lastGood = Date()
            link = .live
        case .partial(let failure) where failure != .unauthorized:
            lastGood = Date()
            link = .failing(String(localized: "Part of the data could not be read (\(Self.describe(failure))). The rest is live."))
        case .partial(let failure), .failed(let failure):
            handle(failure)
        }
    }

    /// The computer has said where else it can be reached: that goes into the pairing, so the person never pairs again
    /// for another network.
    private func keep(the computer: ComputerSource, asked: Int) async {
        let (now, all) = (await computer.address, await computer.addresses)
        guard asked == connection, let pairing else { return }
        if way != now { way = now }
        let knowing = pairing.knowing(all)
        // The first reading of a pairing before addresses were learned names none: then nothing is written.
        guard knowing != pairing, knowing.learned?.isEmpty == false || pairing.learned != nil, PairingStore.save(knowing) else { return }
        self.pairing = knowing
    }

    private static func reason(_ code: Int, _ text: String) -> String { text.isEmpty ? "\(code)" : "\(code): \(text)" }

    static func describe(_ error: KovanError) -> String {
        switch error {
        case .unreachable(let why), .networkRefused(let why): return why
        case .server(let code, let text): return String(localized: "server error \(Self.reason(code, text))", comment: "Inside a sentence. The argument is a number, sometimes with a reason")
        case .badReply(let what): return String(localized: "unexpected reply: \(what)", comment: "Inside a sentence")
        case .notFound: return String(localized: "not offered by this server", comment: "Inside a sentence")
        case .unauthorized: return String(localized: "not paired", comment: "Inside a sentence")
        case .pairingRefused: return String(localized: "pairing refused", comment: "Inside a sentence")
        }
    }

    func handle(_ error: KovanError) {
        switch error {
        case .unauthorized:
            unpair(reason: String(localized: "This phone is no longer paired with the computer. Scan a new code."))
        case .unreachable(let why), .networkRefused(let why):
            link = .unreachable(why)
        case .notFound:
            link = .failing(String(localized: "The computer's server does not offer this."))
        case .pairingRefused:
            link = .failing(String(localized: "Pairing refused."))
        case .server(let code, let text):
            link = .failing(String(localized: "Server error \(Self.reason(code, text))", comment: "The argument is a number, sometimes with a reason"))
        case .badReply(let what):
            link = .failing(String(localized: "Unexpected reply (\(what))."))
        }
    }

    /// Panes that need the person, from the sessions list (attention or blocked/down).
    var attentionCount: Int {
        sessions.flatMap(\.panes).filter { $0.attention || $0.state == .blocked || $0.state == .down }.count
    }
}
