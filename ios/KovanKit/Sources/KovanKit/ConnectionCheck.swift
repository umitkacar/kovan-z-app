import Foundation

/// What the computer says about one thing that a phone needs.
public struct ComputerCheck: Equatable, Sendable {
    public enum Subject: String, CaseIterable, Sendable { case kovan, claude, questions, wifi, tailscale }
    /// `unknown` also stands for a word that this app does not know: never taken for good.
    public enum State: String, Sendable { case ok, off, old, unused, unknown }

    public let subject: Subject, state: State
    public init(_ subject: Subject, _ state: State) { (self.subject, self.state) = (subject, state) }
}

/// One look at the connection, from both ends: what the phone reaches, and what the computer says about itself.
public struct ConnectionReport: Equatable, Sendable {
    public struct Way: Equatable, Sendable {
        public let address: Address
        /// Whether the paired computer, known by its certificate, answered there just now.
        public let answers: Bool
        /// The way that the app uses.
        public let isUsed: Bool
        public init(_ address: Address, answers: Bool, isUsed: Bool) { (self.address, self.answers, self.isUsed) = (address, answers, isUsed) }
    }

    public enum Word: Equatable, Sendable {
        /// `kovan`: its own version, for a person who asks for help.
        case checks([ComputerCheck], kovan: String?)
        /// The program on the computer does not know this call yet.
        case oldHost
        case clock
        /// It says that it does not know this phone. A busy computer has said so by mistake: nothing is thrown away here.
        case stranger
        /// It answers, but not to this.
        case failed
        /// The phone's own key did not sign, so no call has left the phone. The computer has no part in it.
        case unsigned
        /// It is there at one address at least, and its answer to a real call does not arrive.
        case stuck
        case silent
    }

    /// What a person can do something about, the first thing first.
    public enum Trouble: Equatable, Sendable {
        case unsigned, silent, stuck, stranger, clock, oldHost, failed
        /// Small answers arrive and large ones do not: somewhere on this way large packets are lost.
        case cut
        case kovanOff, kovanOld, noClaude, noQuestions
        /// Tailscale is open at the computer and does not answer this phone: then it is off in the phone, or signed in elsewhere.
        case tailscaleNotHere
        /// An address that was served and is not there now.
        case gone(ComputerCheck.Subject)
        case notKnown(ComputerCheck.Subject)
    }

    public let ways: [Way]
    public let word: Word
    /// Whether an answer that does not fit into one packet arrived too. Nil: there was none so large.
    public let large: Bool?
    public init(ways: [Way], word: Word, large: Bool? = nil) { (self.ways, self.word, self.large) = (ways, word, large) }

    /// No packet on the way holds more than this.
    static let packet = 1500

    public func state(of subject: ComputerCheck.Subject) -> ComputerCheck.State? {
        guard case .checks(let checks, _) = word else { return nil }
        return checks.first { $0.subject == subject }?.state
    }

    public var troubles: [Trouble] {
        switch word {
        case .unsigned: return [.unsigned]
        case .silent: return [.silent]
        case .stuck: return [.stuck]
        case .stranger: return [.stranger]
        case .clock: return [.clock]
        case .oldHost: return [.oldHost]
        case .failed: return [.failed]
        case .checks: return (large == false ? [.cut] : []) + ComputerCheck.Subject.allCases.compactMap(trouble)
        }
    }

    private func trouble(_ subject: ComputerCheck.Subject) -> Trouble? {
        switch (subject, state(of: subject)) {
        // Also at home, where the Wi-Fi answers: it is said before the person goes out. A silent Wi-Fi outside is no trouble.
        case (.tailscale, .ok?): return ways.contains { $0.address.kind == .tailscale && !$0.answers } ? .tailscaleNotHere : nil
        case (_, .ok?), (_, .unused?): return nil
        case (.kovan, .off?): return .kovanOff
        case (.kovan, .old?): return .kovanOld
        case (.claude, .off?): return .noClaude
        case (.questions, .off?): return .noQuestions
        case (.wifi, .off?), (.tailscale, .off?): return .gone(subject)
        default: return .notKnown(subject)
        }
    }
}

extension Ways {
    /// Every address, each with its own answer. It looks only: the way that is used stays.
    func round() async -> [(Address, Bool)] {
        let (all, answers) = (addresses, answers)
        let heard = await withTaskGroup(of: Address?.self) { group -> Set<Address> in
            for one in all { group.addTask { await answers(one, Self.patience) ? one : nil } }
            return await group.reduce(into: []) { heard, one in if let one { heard.insert(one) } }
        }
        return all.map { ($0, heard.contains($0)) }
    }
}

extension ComputerSource {
    private struct Checks: Decodable {
        struct One: Decodable { let id: String, state: String }
        let checks: [One], kovan_version: String?
    }

    public func checkConnection() async -> ConnectionReport? {
        async let heard = ways.round(), first = try? call("v2/agents")
        let answer = try? await call("v2/check")
        var agents = await first
        // One lost answer proves nothing. Twice, beside a small one that arrived, is said.
        if agents == nil, answer != nil { agents = try? await call("v2/agents") }
        let (round, used) = await (heard, ways.current)
        let ways = round.map { ConnectionReport.Way($0.0, answers: $0.1, isUsed: answer != nil && $0.0 == used) }
        let word: ConnectionReport.Word = answer.map(Self.checked) ?? (!canSign ? .unsigned : round.contains(where: \.1) ? .stuck : .silent)
        return ConnectionReport(ways: ways, word: word, large: answer == nil ? nil : agents.map { $0.body.count > ConnectionReport.packet ? true : nil } ?? false)
    }

    static func checked(_ answer: Answer) -> ConnectionReport.Word {
        switch (answer.status, answer.refusal?.error) {
        case (200, _):
            guard let said = try? JSONDecoder().decode(Envelope<Checks>.self, from: answer.body), said.version == 2 else { return .failed }
            // What the computer leaves out is not known, and what only it knows has no words here.
            let checks = ComputerCheck.Subject.allCases.map { subject in
                ComputerCheck(subject, said.data.checks.first { $0.id == subject.rawValue }.flatMap { ComputerCheck.State(rawValue: $0.state) } ?? .unknown)
            }
            return .checks(checks, kovan: said.data.kovan_version.map { Display.seen(String($0.prefix(120))) })
        case (404, _): return .oldHost
        case (401, "clock"): return .clock
        case (401, "unauthorized"): return .stranger
        default: return .failed
        }
    }
}
