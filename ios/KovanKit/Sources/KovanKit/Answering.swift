import Combine
import Foundation

/// What became of an answer to a question.
public enum AnswerResult: Equatable, Sendable {
    case sent
    /// Another question stands there now, or none: somebody at the computer was faster. Nothing was sent.
    case questionChanged
    /// The same, and it is certain that somebody at the computer answered it.
    case answeredThere
    /// Nothing was sent.
    case agentEnded, changed, clock
    /// Nothing was sent: the tap was more than two seconds old when it arrived.
    case late
    /// Nothing was sent: this question cannot be answered from here.
    case notPossible
    /// Nothing has left the phone: its own key did not sign. It does so again when the phone has been unlocked.
    case unsigned
    /// The line broke before the word came. The same id may be asked again: it counts only once.
    case noAnswer
    /// The computer itself does not know. The person looks at the terminal.
    case uncertain
}

/// One question on the glass and the one answer to it. It draws nothing and knows no words of a language.
@MainActor
public final class Answering: ObservableObject {
    public enum Phase: Equatable, Sendable {
        case ready
        case sending(Int)
        case sent(Int)
        /// Nothing was sent, and why.
        case failed(AnswerResult)
        /// Nobody knows whether it arrived: the person looks at the terminal.
        case unsure
    }

    /// A thumb that was on its way to the question before must not meet the new one.
    public static let settling: TimeInterval = 0.6
    static let tries = 3

    @Published public private(set) var question: Question?
    @Published public private(set) var agent: AgentID?
    @Published public private(set) var phase = Phase.ready

    private var since: ContinuousClock.Instant?
    /// When the word of the computer came.
    private var answered = Date.distantFuture
    private let now: @Sendable () -> Date
    /// The clock of a phone can be set back. This one only goes forward, so no button stays without an answer for it.
    private let steady: @Sendable () -> ContinuousClock.Instant
    private let pause: Duration, counts: Duration

    public init() { (now, steady, pause, counts) = ({ Date() }, { .now }, .seconds(1), TapTime.counts) }
    init(now: @escaping @Sendable () -> Date, steady: (@Sendable () -> ContinuousClock.Instant)? = nil, pause: Duration, counts: Duration = TapTime.counts) {
        (self.now, self.steady, self.pause, self.counts) = (now, steady ?? Self.following(now), pause, counts)
    }
    /// The same time by a clock that only goes forward, for the played clock of a test.
    static func following(_ now: @escaping @Sendable () -> Date) -> @Sendable () -> ContinuousClock.Instant {
        let start = ContinuousClock.now, from = now()
        return { start + .seconds(now().timeIntervalSince(from)) }
    }

    /// The question of the last reading. The same one changes nothing. A new one waits a moment before it can be
    /// answered, also when it is the first: something else was at that place on the glass.
    ///
    /// `isCertain` is false when the line is broken and nobody knows what stands there now. Then an answer that is on
    /// its way keeps its question, or the person would never read that nobody knows whether it arrived.
    ///
    /// `asked`: when this reading left the phone. A computer that says "another question" while the same one stands there in
    /// a later reading has only taken the tap for too old: the buttons come back.
    public func show(_ question: Question?, of agent: AgentID?, isCertain: Bool = true, asked: Date = .distantPast) {
        if isCertain, let question, question.hash == self.question?.hash, agent == self.agent, phase == .failed(.questionChanged), asked > answered {
            (phase, since) = (.failed(.late), steady())
        }
        guard question != self.question || agent != self.agent else { return }
        if !isCertain, underway != nil { return }
        let isAnother = question?.hash != self.question?.hash || agent != self.agent
        (self.question, self.agent) = (question, agent)
        guard isAnother else { return }
        phase = .ready
        since = steady()
    }

    /// The question whose answer has left the phone. Its card has no buttons, so it may stay when the line breaks.
    public var underway: Question? {
        switch phase {
        case .sending, .sent, .unsure: return question
        case .ready, .failed: return nil
        }
    }

    /// The choice belongs to `hash`, the question that the person read. False: nothing was done.
    @discardableResult
    public func answer(_ n: Int, to hash: String, from source: any AgentSource) async -> Bool {
        guard let question, let agent, question.hash == hash, question.open.contains(where: { $0.n == n }),
              phase == .ready || isFree, since.map({ steady() - $0 >= .seconds(Self.settling) }) ?? true else { return false }
        phase = .sending(n)
        let id = UUID(), tap = question.choices.first { $0.n == n }?.role == .deny ? .withoutEnd : TapTime(counts: counts)
        var result = AnswerResult.noAnswer
        for attempt in 1...Self.tries {
            result = await TapTime.hold(tap) { await source.answer(n, to: hash, of: agent, id: id) }
            // These are about this try alone. About a try whose answer was lost they say nothing.
            if attempt > 1, [.clock, .late, .notPossible, .unsigned].contains(result) { result = .noAnswer }
            guard result == .noAnswer, attempt < Self.tries else { break }
            try? await Task.sleep(for: pause)
        }
        answered = now()
        // Meanwhile a reading may have brought another question. This word is not about that one.
        guard self.question?.hash == hash, self.agent == agent, phase == .sending(n) else { return true }
        switch result {
        case .sent: phase = .sent(n)
        case .noAnswer, .uncertain: phase = .unsure
        default: phase = .failed(result)
        }
        return true
    }

    /// After a "no" that sent nothing, to a question that still stands there, the person may try again.
    public var isFree: Bool { [.failed(.clock), .failed(.late), .failed(.unsigned)].contains(phase) }
}
