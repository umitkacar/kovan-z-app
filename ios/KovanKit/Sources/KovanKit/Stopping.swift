import Combine
import Foundation

/// What became of the wish to stop her.
public enum StopResult: Equatable, Sendable {
    /// The turn is over.
    case stopped
    /// It was over before. Nothing was pressed.
    case over
    /// A question stands there now, and the key would say no to it. Nothing was pressed.
    case question
    /// Nothing was pressed: the clocks of the phone and the computer are too far apart.
    case clock
    /// Nothing was pressed: it does not go from here now.
    case notPossible
    /// The line broke before the word came. The same id may be sent again: it counts only once.
    case noAnswer
    /// The key went out and nobody saw the end. A second one could mean something else to her, so nobody presses again.
    case uncertain
}

/// The turn she is in and the one wish to stop it. It draws nothing and knows no words of a language.
@MainActor
public final class Stopping: ObservableObject {
    public enum Phase: Equatable, Sendable {
        case ready, sending, stopped
        /// Nothing was pressed, and why.
        case failed(StopResult)
        /// Nobody knows whether she stopped: the person looks at the terminal.
        case unsure
    }

    /// The button comes by itself, where something else stood a moment ago. A finger on its way does not count.
    public static let settling: TimeInterval = 0.6
    static let tries = 3

    /// Nil while she does not work, and with a computer that cannot stop her.
    @Published public private(set) var turn: String?
    @Published public private(set) var phase = Phase.ready

    private var since = Date.distantPast
    private let now: @Sendable () -> Date
    private let pause: Duration

    public init() { (now, pause) = ({ Date() }, .seconds(1)) }
    init(now: @escaping @Sendable () -> Date, pause: Duration) { (self.now, self.pause) = (now, pause) }

    /// The turn of the last reading. Another turn is another button; the same one keeps what was done.
    public func show(_ turn: String?) {
        // While the wish is on its way a reading without a turn may well be its effect. The word itself comes soon.
        if turn == nil, phase == .sending { return }
        guard turn != self.turn else { return }
        self.turn = turn
        // She stopped, and rests now: that stays true until she works again.
        if turn == nil, phase == .stopped { return }
        phase = .ready
        since = now()
    }

    /// There is something to stop, and nobody has tried yet, or it failed only for the clocks.
    public var isPossible: Bool { turn != nil && (phase == .ready || phase == .failed(.clock)) }

    /// False: nothing was done.
    @discardableResult
    public func stop(_ agent: AgentID, from source: any AgentSource) async -> Bool {
        guard let turn, isPossible, now().timeIntervalSince(since) >= Self.settling else { return false }
        phase = .sending
        let id = UUID()
        var result = StopResult.noAnswer
        for attempt in 1...Self.tries {
            result = await source.stop(turn, of: agent, id: id)
            // Both are said before the computer looks the wish up. About a try whose answer was lost they say nothing.
            if attempt > 1, result == .clock || result == .notPossible { result = .noAnswer }
            guard result == .noAnswer, attempt < Self.tries else { break }
            try? await Task.sleep(for: pause)
        }
        // She may be in another turn by now. This word is not about that one.
        guard self.turn == turn, phase == .sending else { return true }
        switch result {
        case .stopped, .over: phase = .stopped
        case .noAnswer, .uncertain: phase = .unsure
        default: phase = .failed(result)
        }
        return true
    }
}
