import Foundation

/// What a computer says when it is asked to bring this phone to another one.
public enum IntroduceResult: Equatable, Sendable {
    /// What the QR code of the other computer would have shown.
    case introduced(PairingOffer)
    case not(Why)
    /// Another introduction is under way there.
    case busy
    case notAllowed
    case noAnswer

    public enum Why: String, Sendable, CaseIterable {
        /// It is not in the owner's file (any more).
        case noName = "no_name"
        /// SSH did not come through without a question, or not in time.
        case noWay = "no_way"
        /// No KOVAN app server runs there, or an older one.
        case noHost = "no_host"
        case off
        case itself
    }
}

extension PairingOffer {
    /// The same five fields as in a QR code, read as strictly. An address outside the home and the tailnet is none: nobody has
    /// seen it on a screen.
    init?(introduced host: String, port: Int, fingerprint: String, code: String, name: String?) {
        guard Address(host: host, port: port).canBeLearned, (1...65535).contains(port), Fingerprint.isValid(fingerprint), Self.validCode(code) else { return nil }
        self.init(host: host, port: port, fp: fingerprint, code: code, name: name.flatMap { $0.isEmpty ? nil : String($0.prefix(64)) })
    }
}

/// One computer brings the phone to another one, by one wish of the person and never two at a time.
///
/// The code is confirmed from the start, so from the answer on it counts for whoever has it. That is why the owner is asked
/// before the call and not after it, and why nothing of it is kept or shown.
@MainActor
public final class IntroductionRoom: ObservableObject {
    public enum Failure: Equatable, Sendable {
        /// The phone did not see its owner.
        case notYou
        /// It has nobody to ask. The face stands here in the place of the person at the other computer, so without it nobody is brought.
        case noPasscode
        case not(IntroduceResult.Why)
        case busy, notAllowed, noAnswer
        /// This phone has it already, by its certificate. No key was made and no code was used.
        case known
        case noRoom
        /// The other computer does not answer this phone: it may stand in another house. `mayBeListed`: the line broke after the
        /// call had left, so this phone may stand on its list with a key that nobody has any more.
        case outOfReach(mayBeListed: Bool)
        /// It said no: the code is older than ninety seconds.
        case refused
        case notSaved
    }

    public enum Phase: Equatable, Sendable {
        case idle
        case asksOwner, calls, pairs
        /// A computer of this name is here already with another certificate. The person decides.
        case sameName(PairingOffer)
        case done(Pairing)
        case failed(Failure)

        public var isBusy: Bool { [.asksOwner, .calls, .pairs].contains(self) }
    }

    @Published public private(set) var phase = Phase.idle

    public enum Owner: Sendable { case isThere, isNot, hasNoPasscode }

    /// What the app does for it: the phone's face, its list of computers and the line to the other one.
    public struct Hands: Sendable {
        let owner: @MainActor @Sendable () async -> Owner
        let arrival: @MainActor @Sendable (PairingOffer) -> Computers.Arrival
        let pair: @MainActor @Sendable (PairingOffer) async throws -> Pairing
        let save: @MainActor @Sendable (Pairing) -> Bool
        public init(owner: @escaping @MainActor @Sendable () async -> Owner, arrival: @escaping @MainActor @Sendable (PairingOffer) -> Computers.Arrival,
                    pair: @escaping @MainActor @Sendable (PairingOffer) async throws -> Pairing, save: @escaping @MainActor @Sendable (Pairing) -> Bool) {
            (self.owner, self.arrival, self.pair, self.save) = (owner, arrival, pair, save)
        }
    }

    static let tries = 3
    private let source: any AgentSource
    private let hands: Hands
    private let pause: Duration
    /// Whoever closes the page takes the wish back, as long as no code has been used.
    private var wish: UUID?

    public convenience init(_ source: any AgentSource, hands: Hands) { self.init(source, hands: hands, pause: .seconds(1)) }
    init(_ source: any AgentSource, hands: Hands, pause: Duration) { (self.source, self.hands, self.pause) = (source, hands, pause) }

    public func begin(_ name: String) async {
        guard !phase.isBusy else { return }
        let id = UUID()
        (wish, phase) = (id, .asksOwner)
        let owner = await hands.owner()
        guard wish == id else { return }
        guard owner == .isThere else { return phase = .failed(owner == .hasNoPasscode ? .noPasscode : .notYou) }
        phase = .calls
        let answer = await ask(name, id: id)
        guard wish == id else { return }
        switch answer {
        case .introduced(let offer): await meet(offer)
        case .not(let why): phase = .failed(.not(why))
        case .busy: phase = .failed(.busy)
        case .notAllowed: phase = .failed(.notAllowed)
        case .noAnswer: phase = .failed(.noAnswer)
        }
    }

    /// The name is borrowed or the computer was set up again: the person has read it and goes on.
    public func goOn() async {
        guard case .sameName(let offer) = phase else { return }
        await pair(offer)
    }

    /// The page is gone. A code that is being used is used to its end: the person has said yes, and the other computer may have
    /// this phone on its list already.
    public func close() {
        guard phase != .pairs else { return }
        (wish, phase) = (nil, .idle)
    }

    /// The same id for the same wish: an answer that was lost comes again, and never a second code.
    private func ask(_ name: String, id: UUID) async -> IntroduceResult {
        // After a minute the computer has forgotten the id, and the same one would make a second code.
        let end = ContinuousClock.now + .seconds(40)
        var answer = IntroduceResult.noAnswer
        for attempt in 1...Self.tries {
            answer = await source.introduce(name, id: id)
            guard answer == .busy || answer == .noAnswer, attempt < Self.tries, wish == id, .now < end else { break }
            try? await Task.sleep(for: pause)
        }
        return answer
    }

    private func meet(_ offer: PairingOffer) async {
        if Fingerprint.equal(offer.fp, source.computer) { return phase = .failed(.not(.itself)) }
        switch hands.arrival(offer) {
        case .known: phase = .failed(.known)
        case .noRoom: phase = .failed(.noRoom)
        case .newOfKnownName: phase = .sameName(offer)
        case .first, .new: await pair(offer)
        }
    }

    private func pair(_ offer: PairingOffer) async {
        phase = .pairs
        do {
            let pairing = try await hands.pair(offer)
            phase = hands.save(pairing) ? .done(pairing) : .failed(.notSaved)
        } catch KovanError.networkRefused {
            phase = .failed(.outOfReach(mayBeListed: false))
        } catch KovanError.unreachable {
            phase = .failed(.outOfReach(mayBeListed: true))
        } catch {
            phase = .failed(.refused)
        }
    }
}
