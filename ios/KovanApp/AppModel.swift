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
        /// The computer has taken this phone off its list. Nothing of its hive is shown any more, and nothing is thrown away.
        case off
    }

    /// The computer that is open.
    @Published private(set) var pairing: Pairing?
    /// All that this phone is paired with, the open one among them.
    @Published private(set) var paired: [Pairing] = [] { didSet { names = computers.names(of: paired) } }
    /// What each of them is called here. Never two the same.
    @Published private(set) var names: [String: String] = [:]
    /// The person wants to pair one more: the page of the pairing stands over the hive.
    @Published var pairsAnother = false
    let computers = Computers()
    /// The ones that are not open: whether they answer, and how many wait there.
    let others = OtherComputers { AppModel.source(of: $0) }
    private var othersLoop: Task<Void, Never>?
    @Published private(set) var sessions: [SessionGroup] = []
    /// When the reading behind `sessions` left the phone. Only one that was asked for after a word can contradict it.
    @Published private(set) var readingAsked = Date.distantPast
    /// The Inbox as KOVAN has it. The pages take `inbox`.
    @Published private var toldInbox: InboxReport?
    /// And whoever has a question here, also while KOVAN calls her at work.
    var inbox: InboxReport? { toldInbox?.calling(in: sessions) }
    /// The ends that the person has seen on this computer. They are no news any more.
    @Published private(set) var seenEnds = SeenEnds()
    @Published private(set) var link: Link = .starting {
        didSet { if case .unreachable = link { story.lostTheMac() } }
    }
    /// Who is out, at home or at the queen, and what just changed. Fed only by applied readings.
    @Published private(set) var story = HiveStory()
    /// Who asks for the person, as the queen brings it.
    @Published private(set) var call: HiveCall?
    /// The question on the hive, and the one answer to it.
    let answering = Answering()
    /// The new agents of whom nobody knows yet whether they started.
    let beginnings = Beginnings()
    /// The way that is used now: Wi-Fi at home, Tailscale outside. Nil with a pairing that knows one address only.
    @Published private(set) var way: Address?
    @Published private(set) var lastGood: Date?
    @Published var notice: String?
    /// Set after the phone claimed a code: the 6-digit number the Mac also prints before it asks its owner.
    @Published private(set) var confirmCode: String?
    /// True while the first pairing request waits for iOS local network access (bounded, cancellable).
    @Published private(set) var waitingForNetwork = false

    static let interval: Duration = .seconds(3)
    /// Off its list the phone asks seldom; when the person comes back to the app, at once.
    static let intervalWhenOff: Duration = .seconds(30)
    /// Only for a phone paired by version 1: its last lines and its Flow.
    private(set) var client: KovanClient?
    /// Where the agents, their talks and their terminals come from.
    private(set) var source: (any AgentSource)?
    /// The switch of the alerts of the open computer. Nil for a phone that only watches, and in the sample hive.
    @Published private(set) var alerts: AlertSwitch?
    /// Of each computer that has sent this phone alerts, the open one among them.
    private var switches: [String: AlertSwitch] = [:]
    /// Taken off just now, and being told so: no strangers yet.
    private var leaving: Set<String> = []
    /// A person without a computer looks at the sample hive. A pairing ends it.
    @Published private(set) var isSample = false
    /// A reading of an earlier connection is never shown: another computer can have the same address, sessions and panes.
    private var opened = OpenComputer()
    private var acquaintance = Acquaintance()
    private var loop: Task<Void, Never>?
    /// One pairing attempt at a time; Cancel or a newer link makes older attempts powerless (I1).
    private let attempts = PairingAttempts()
    private var pairTask: Task<Void, Never>?
    @Published private(set) var pairingInProgress = false
    /// Reads of the same screen can overlap (timer and pull); an older reply never overwrites a newer one (I5).
    private let sessionsOrder = ReadOrder()
    private let inboxOrder = ReadOrder()

    /// False while the pairings could not be read yet: iOS can start the app on a locked phone, for a tap on an alert or ahead of
    /// time. Until then nobody knows whether there is a hive and a door, so nothing is shown and nothing is offered.
    @Published private(set) var isRead = false
    /// The phone has kept them back for some seconds, with the app in front of the person.
    @Published private(set) var isLate = false
    private var firstReading: Task<Void, Never>?

    init() { readPairings() }

    private func readPairings() {
        guard !isRead, computers.read(isUnlocked: UIApplication.shared.isProtectedDataAvailable) != nil else { return }
        computers.moveOld()
        computers.prune()
        (pairing, paired) = (computers.open, computers.all)
        names = computers.names(of: paired) // a value that is set in init is not observed yet
        connect()
        isRead = true
    }

    /// The phone with a key speaks contract 2 and may type; the one with a token watches as before.
    private func connect() {
        opened.change()
        acquaintance.heard()
        way = nil
        if source?.isSample == true { source?.memory.clear() }
        isSample = false
        answering.show(nil, of: nil)
        client = pairing.flatMap { $0.canType ? nil : KovanClient(pairing: $0) }
        source = pairing.flatMap(Self.source(of:))
        seenEnds = pairing.map { SeenEnds.load(of: $0.computer) } ?? SeenEnds()
        removalIssue = nil
        (cameBackRoom, cameBack) = (pairing?.canType == true ? source.map { CameBack($0) } : nil, [])
        alerts = pairing.flatMap { pairing in source.flatMap { alertSwitch(of: pairing, by: $0) } }
        if let pairing { switches[pairing.computer] = alerts }
        if pairing != nil, source == nil {
            link = .failing(String(localized: "The key of this phone cannot be used. Pair it once more."))
        }
    }

    private static func source(of pairing: Pairing) -> (any AgentSource)? {
        pairing.canType ? ComputerSource(pairing: pairing) : KovanClient(pairing: pairing).map { ReadOnlySource(client: $0, computer: pairing.computer) }
    }

    private func alertSwitch(of pairing: Pairing, by source: any AgentSource) -> AlertSwitch? {
        guard pairing.canType else { return nil }
        let its = AlertSwitch(source, phone: AlertPost.shared, keys: AlertPost.keys, computer: pairing.computer, app: Bundle.main.bundleIdentifier ?? "")
        its.gaveBack = { [weak self] in self?.renewAlerts() }
        its.name = { [weak self] in self?.names[pairing.computer] ?? pairing.name }
        its.others = { [weak self] in self?.paired.filter { $0.computer != pairing.computer }.compactMap { self?.sender($0) } ?? [] }
        return its
    }

    private func sender(_ one: Pairing) -> OtherSender? {
        guard one.canType, let source = Self.source(of: one) else { return nil }
        return OtherSender(computer: one.computer, name: names[one.computer] ?? one.name, addresses: [one.firstAddress] + (one.learned ?? []), source: source)
    }

    private func alertSwitch(of one: Pairing) -> AlertSwitch? {
        if switches[one.computer] == nil { switches[one.computer] = Self.source(of: one).flatMap { alertSwitch(of: one, by: $0) } }
        return switches[one.computer]
    }

    /// The computer is told while the phone still has its key; when it cannot be told, the phone gives its address back. Also for one
    /// that is not open.
    private func endAlerts(of computer: String) {
        guard let one = paired.first(where: { $0.computer == computer }) else { return }
        let its = AlertPost.keys.key(of: computer) != nil ? alertSwitch(of: one) : nil
        // Those whose alerts go by way of it lose that way in the same turn.
        let through = paired.filter { AlertPost.keys.key(of: $0.computer)?.way?.computer == computer }.compactMap(alertSwitch(of:))
        let other = through.isEmpty ? nil : sender(one)
        guard its != nil || other != nil else { return }
        switches[computer] = nil
        leaving.insert(computer)
        Task {
            if let other { for one in through { await one.loses(other) } }
            await its?.turnOff()
            leaving.remove(computer)
        }
    }

    /// Every computer that is to send alerts hears of a new address, not the open one alone: it would send to nobody.
    private func renewAlerts() {
        for one in paired where AlertPost.keys.key(of: one.computer) != nil {
            if let its = alertSwitch(of: one) { Task { await its.start() } }
        }
    }

    /// Her page, while this very program is in the last reading.
    func target(of agent: AgentID, forQuestion: Bool = false) -> HiveTarget? {
        for group in sessions {
            if let pane = group.panes.first(where: { $0.reach?.agent == agent }) {
                return HiveTarget(computer: computer, session: group.session, pane: pane.id, title: clean(group.paneLabels[pane.id] ?? pane.name),
                                  atQuestion: forQuestion && pane.asksOnCard)
            }
        }
        return nil
    }

    func hasNotSeen(_ panes: [Pane]) {
        guard seenEnds.unmark(panes), let pairing, !isSample else { return }
        seenEnds.save(for: pairing.computer)
    }

    /// The person has seen that they are done: by the page of one, or by a word in the list. The sample hive forgets it.
    func hasSeen(_ panes: [Pane]) {
        guard !DoorWindow.shared.isClosed, seenEnds.mark(panes, among: sessions), let pairing, !isSample else { return }
        seenEnds.save(for: pairing.computer)
    }

    /// Whose hive this is. Every page names it, so that none of one computer is filled by another.
    var computer: String { source?.computer ?? "" }

    /// This phone may type to a computer, to the open one or to another: then the app has a door.
    var mayType: Bool { paired.contains(where: \.canType) }

    /// This phone may start an agent: it was paired to do more than look, or it is the sample.
    var canBegin: Bool { isSample || pairing?.canType == true }

    // MARK: one after the other

    /// The person goes through everybody who needs them. It ends when they go anywhere else.
    @Published private(set) var round: Round?
    var reading: Round.Reading { Round.Reading(sessions: sessions, inbox: inbox, seen: seenEnds, isLive: link == .live, asked: readingAsked) }

    func beginRound() {
        round = Round(reading)
        if let round { lead(to: round.here.agent) }
    }

    func goOn(to next: AgentID, isInDoubt: Bool, isAnswered: Bool, hasWritten: Bool) {
        guard var now = round, now.goOn(to: next, in: reading, isInDoubt: isInDoubt, isAnswered: isAnswered, hasWritten: hasWritten) else { return }
        round = now
        lead(to: next)
    }

    /// In her terminal: the talk knows of its own messages by itself.
    func wrote(to agent: AgentID) { round?.wrote(to: agent) }

    /// The person stands on this page now, or on none.
    func stands(at target: HiveTarget?) {
        guard let round else { return }
        if target?.pane(in: sessions, of: computer)?.reach?.agent != round.here.agent { self.round = nil }
    }

    /// Her talk, and in it the card of her question or the first word that is new.
    private func lead(to agent: AgentID) {
        guard let there = target(of: agent) else { return round = nil }
        arrival = HiveTarget(computer: there.computer, session: there.session, pane: there.pane, title: there.title, atQuestion: true)
    }

    // MARK: messages that did not reach her

    /// Whether she has ended. The rows are there before the computer has said a word, and of one who works nobody may say it.
    func hasEnded(_ agent: AgentID) -> Bool { agent.hasEnded(in: hasSessions ? sessions : nil) }
    /// `sessions` is a reading of the computer that is open now.
    @Published private var hasSessions = false

    /// They stand in the Inbox until the person puts them away.
    @Published private(set) var cameBack: [CameBack.Row] = []
    private var cameBackRoom: CameBack?
    @Published var removalIssue: CameBack.Removal?

    func lookAtWhatCameBack(now: Bool = false) async {
        guard let room = cameBackRoom else { return }
        await room.look(now: now)
        if room === cameBackRoom, cameBack != room.rows { cameBack = room.rows }
    }

    /// Capture the room at the tap, before scheduling work. An old outcome stays in its own note.
    func putAway(_ row: CameBack.Row, completion: ((CameBack.Removal?) -> Void)? = nil) {
        guard let room = cameBackRoom else { completion?(nil); return }
        Lasting.run {
            let outcome = await room.putAway(row)
            guard room === self.cameBackRoom else { completion?(nil); return }
            self.cameBack = room.rows
            if let completion { completion(outcome) }
            else if outcome == .notWritten || outcome == .changed { self.removalIssue = outcome }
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
        (sessions, hasSessions, round) = ([], false, nil)
        story = HiveStory()
        call = nil
        toldInbox = nil
        lastGood = nil
        link = .starting
        notice = nil
    }

    // MARK: several computers

    /// Its name, where the person has to know whose agent this is: with two computers or more. Nil with one.
    var nameBesideOthers: String? { paired.count > 1 ? pairing.flatMap { names[$0.computer] } : nil }

    /// Another computer is another hive. All that was open belongs to the one before and goes first.
    func open(_ computer: String) {
        guard computer != pairing?.computer, let next = paired.first(where: { $0.computer == computer }) else { return }
        leaveReadings()
        computers.choose(computer)
        pairing = next
        connect()
        start()
    }

    /// The page that an alert has led to. The hive takes it and forgets it here.
    @Published var arrival: HiveTarget?

    /// To the computer that has sealed the alert, and there to her. True: she is not there any more. A pairing that runs, or a
    /// computer that this phone has taken off, leaves everything as it is.
    func follow(_ visit: AlertVisit) async -> Bool {
        guard !pairingInProgress, paired.contains(where: { $0.computer == visit.computer }) else { return false }
        (pendingLink, pairsAnother) = (nil, false)
        leaveSample()
        open(visit.computer)
        let since = Date(), end = ContinuousClock.now + .seconds(12)
        while !Task.isCancelled, ContinuousClock.now < end, computer == visit.computer {
            await refresh()
            guard !Task.isCancelled else { return false } // a newer alert, or another page, leads by now
            switch visit.place(in: sessions, of: computer, asked: readingAsked, since: since) {
            case .hers(let agent):
                arrival = target(of: agent, forQuestion: true)
                return false
            case .hive: return false
            case .gone: return true
            case .unknown: try? await Task.sleep(for: .milliseconds(500))
            }
        }
        return false // the hive says by itself that the computer does not answer
    }

    func rename(_ computer: String, to name: String) {
        computers.rename(computer, to: name)
        names = computers.names(of: paired)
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
        guard computers.hasRoom(for: offer.fp) else {
            throw KovanError.badReply(String(localized: "this phone knows \(Computers.most) computers already; unpair one of them first", comment: "Follows: Pairing failed:"))
        }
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
        let current = attempts.commit(attempt) { saved = computers.save(pairing) }
        guard current else { throw CancellationError() }
        guard saved else {
            throw KovanError.badReply(String(localized: "could not save the pairing in the Keychain; the previous pairing is kept", comment: "Follows: Pairing failed:"))
        }
        pendingLink = nil
        pairsAnother = false
        leaveReadings()
        computers.choose(pairing.computer)
        unremoved.remove(pairing.computer)
        (self.pairing, paired) = (pairing, known)
        connect()
        start()
    }

    /// The open computer brings this phone to another one. The other one comes beside the rest, and the open hive stays open.
    func introduction() -> IntroductionRoom? {
        guard let source, !isSample else { return nil }
        let name = UIDevice.current.name
        return IntroductionRoom(source, hands: .init(
            owner: { Owner.hasPasscode ? await Owner.isThere(for: String(localized: "To add another computer to this phone.")) ? .isThere : .isNot : .hasNoPasscode },
            arrival: { [computers] in computers.arrival(of: $0) },
            pair: { offer in
                // Never by the old way: a code that is confirmed from the start counts only for a phone with a key.
                let key = try PhoneKey.inSecureEnclave()
                return try await KovanClient.pair(offer: offer, deviceName: name, key: key, limit: .seconds(30), networkWait: .seconds(12), goesBack: false)
            },
            save: { [weak self] pairing in
                guard let self, self.computers.save(pairing) else { return false }
                self.unremoved.remove(pairing.computer)
                self.paired = self.known
                Task { await self.lookAtOthers() }
                return true
            }))
    }

    /// The Keychain did not let go of these. Until the next start they stay away, whatever else is written meanwhile.
    @Published private(set) var unremoved: Set<String> = []
    /// They stand in no list any more, so "Unpair" has no row.
    func removeAgain() {
        for one in unremoved where computers.remove(one).0 { unremoved.remove(one) }
        if unremoved.isEmpty { notice = nil }
    }
    private var known: [Pairing] { computers.all.filter { !unremoved.contains($0.computer) } }

    /// Forgets the computer that is open, and no other; the next one opens. Revoking the phone there is `kovan-app revoke`.
    func unpair() { if let pairing { unpair(pairing.computer) } }

    /// Forgets one computer. The open one stays open, unless it is that one.
    func unpair(_ computer: String) {
        let isOpen = computer == pairing?.computer
        if isOpen { leaveReadings() }
        endAlerts(of: computer)
        let (removed, forgotten) = computers.remove(computer)
        // What could not be removed is not opened again: the person has just said no to it.
        if removed { unremoved.remove(computer) } else { unremoved.insert(computer) }
        paired = known
        if isOpen {
            pairing = paired.first
            connect()
        }
        notice = removed ? nil : String(localized: "The pairing could not be removed from this phone's Keychain; it may come back after a restart. Try Unpair again.")
        if !forgotten {
            notice = [notice, String(localized: "Your unsent messages could not be removed from this phone. Delete the app to remove them.")].compactMap { $0 }.joined(separator: " ")
        }
        // One that was not open is forgotten at once, and its dot with it.
        if isOpen { start() } else { Task { await lookAtOthers() } }
    }

    // MARK: polling

    /// Now and not at the next half minute: the person has opened the list.
    func lookAtOthers() async { await others.look(at: paired.filter { $0.computer != pairing?.computer }) }

    func start() {
        readPairings()
        guard isRead else {
            guard firstReading == nil else { return }
            firstReading = Task { [weak self] in
                await FirstReading.wait(read: { self?.readPairings(); return self?.isRead ?? true }, isLate: { self?.isLate = true })
                guard !Task.isCancelled else { return }
                self?.firstReading = nil
                self?.start()
            }
            return
        }
        // Not at the birth of the app: iOS can start it while the phone is locked. Then no pairing can be read, and every key of an
        // alert would look like that of a stranger.
        if UIApplication.shared.isProtectedDataAvailable {
            let gaveBack = AlertSwitch.forgetStrangers(AlertPost.keys, known: Set(paired.map(\.computer)).union(leaving), phone: AlertPost.shared)
            if gaveBack { renewAlerts() }
        }
        guard loop == nil, source != nil else { return }
        renewAlerts()
        let open = computer, alerts = alerts
        Task { await AlertPost.shared.seen(open) }
        Task { await alerts?.look() }
        othersLoop?.cancel()
        othersLoop = Task { [weak self] in
            while !Task.isCancelled {
                await self?.lookAtOthers()
                try? await Task.sleep(for: OtherComputers.interval)
            }
        }
        loop = Task { [weak self] in
            while !Task.isCancelled {
                await self?.refresh()
                await self?.lookAtWhatCameBack()
                try? await Task.sleep(for: self?.link == .off ? AppModel.intervalWhenOff : AppModel.interval)
            }
        }
    }

    func stop() {
        firstReading?.cancel()
        firstReading = nil
        loop?.cancel()
        loop = nil
        othersLoop?.cancel()
        othersLoop = nil
    }

    /// Sessions and Inbox are published each on its own (I3), in request order (I5), and only for the
    /// pairing that asked (identity).
    func refresh() async {
        guard let source else { return }
        let asked = opened.pass
        let sTicket = sessionsOrder.ticket()
        let iTicket = inboxOrder.ticket()
        let left = Date()
        let (s, i) = await source.readParts()
        guard opened.holds(asked), !Task.isCancelled else { return }
        if let computer = source as? ComputerSource { await keep(the: computer, asked: asked) }
        guard opened.holds(asked), !Task.isCancelled else { return }
        // Only results that were really applied may change the link and the time of the last reading.
        let applied = [
            sessionsOrder.applied(sTicket, s) {
                (sessions, readingAsked) = ($0, left)
                if !hasSessions { hasSessions = true }
                story.read($0, at: Date())
                let next = HiveCall.next(after: call, in: $0)
                if !answering.isSettling(next) { call = next }
                answering.show(call?.question, of: call?.agent, asked: left)
            },
            inboxOrder.applied(iTicket, i) { toldInbox = $0 },
        ].compactMap { $0 }
        defer {
            if var now = round {
                now.hear(reading)
                if now != round { round = now }
            }
        }
        switch RefreshVerdict.from(applied: applied) {
        case .unchanged:
            break
        case .live:
            acquaintance.heard()
            lastGood = Date()
            link = .live
        case .partial(let failure) where failure != .unauthorized:
            lastGood = Date()
            link = .failing(String(localized: "Part of the data could not be read (\(Self.describe(failure))). The rest is live."))
        case .partial(let failure), .failed(let failure):
            if failure == .unauthorized { refused(asked: left) } else { handle(failure) }
        }
    }

    /// The computer has said where else it can be reached: that goes into the pairing, so the person never pairs again
    /// for another network.
    private func keep(the computer: ComputerSource, asked: OpenComputer.Pass) async {
        let (now, all) = (await computer.address, await computer.addresses)
        guard opened.holds(asked), let pairing else { return }
        if way != now { way = now }
        let knowing = pairing.knowing(all)
        // The first reading of a pairing before addresses were learned names none: then nothing is written.
        guard knowing != pairing, knowing.learned?.isEmpty == false || pairing.learned != nil, computers.save(knowing) else { return }
        (self.pairing, paired) = (knowing, known)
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

    private func refused(asked: Date) {
        acquaintance.refused(asked: asked)
        guard acquaintance.state == .off else {
            link = .failing(String(localized: "The computer does not know this phone at the moment. It is asked again."))
            return
        }
        // Whoever is off the list sees nothing more. The phone goes on asking: the list may have been wrong.
        (sessions, hasSessions, story, call, toldInbox) = ([], false, HiveStory(), nil, nil)
        answering.show(nil, of: nil)
        link = .off
    }

    func handle(_ error: KovanError) {
        switch error {
        case .unauthorized: break // the next reading of the hive says so, and it knows when it left the phone
        case .unreachable(let why), .networkRefused(let why):
            link = .unreachable(why)
        case .notFound:
            link = .failing(String(localized: "The computer's server does not offer this."))
        case .pairingRefused:
            link = .failing(String(localized: "Pairing refused."))
        case .server(503, _): // it has said so itself, and is asked again
            link = .failing(String(localized: "The computer is busy at this moment. The app keeps trying."))
        case .server(502, _): // the host is there, and the program behind it says nothing
            link = .failing(String(localized: "KOVAN on the computer does not answer. The connection check in Settings shows what to do."))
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
