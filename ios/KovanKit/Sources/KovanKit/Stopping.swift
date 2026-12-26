import Combine
import Foundation

/// What became of the wish to stop her.
public enum StopResult: Equatable, Sendable {
    /// The turn is over.
    case stopped
    /// The same, and so many messages waited in her own terminal: she goes on with them at once.
    case goesOn(with: Int)
    /// It was over before. Nothing was pressed.
    case over
    /// A question stands there now, and the key would say no to it. Nothing was pressed.
    case question
    /// Nothing was pressed: the tap was more than two seconds old when it arrived.
    case late
    /// Nothing was pressed: the clocks of the phone and the computer are too far apart.
    case clock
    /// Nothing has left the phone: its own key did not sign. It does so again when the phone has been unlocked.
    case unsigned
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
        /// The computer said that she had stopped, and a later reading shows her at the same work.
        case goesOn
    }

    /// The button comes by itself, where something else stood a moment ago. A finger on its way does not count.
    public static let settling: TimeInterval = 0.6
    static let tries = 3

    /// Nil while she does not work, and with a computer that cannot stop her.
    @Published public private(set) var turn: String?
    @Published public private(set) var phase = Phase.ready

    /// She was stopped, and works again already, with so many messages that waited in her own terminal. Said as long as that turn lasts.
    @Published public private(set) var wentOnWith: Int?
    /// That turn. Nil: no reading has shown it yet.
    private var next: String?
    /// The first turn that a reading has shown while the word was still on its way: that one took up what waited.
    private var early: String?
    private var isUnderway = false
    /// The last wish. Another turn is another button, so a second one can go out while the word about the first is still on its way.
    private var last: UUID?
    /// The turn that the last stop was for. She cannot take it up again, so when it is seen the word was not so.
    private var stoppedTurn: String?
    /// She begins it within a second. A turn that comes later is about something else.
    static let soon: TimeInterval = 15

    private var since: ContinuousClock.Instant?
    /// When the word of the computer came.
    private var answered = Date.distantFuture
    private let now: @Sendable () -> Date
    /// The clock of a phone can be set back. This one only goes forward, so no button stays without an answer for it.
    private let steady: @Sendable () -> ContinuousClock.Instant
    private let pause: Duration

    public init() { (now, steady, pause) = ({ Date() }, { .now }, .seconds(1)) }
    init(now: @escaping @Sendable () -> Date, steady: (@Sendable () -> ContinuousClock.Instant)? = nil, pause: Duration) {
        (self.now, self.steady, self.pause) = (now, steady ?? Answering.following(now), pause)
    }

    /// The turn of the last reading. Another turn is another button; the same one keeps what was done, but for one case: no
    /// word counts more than what she does. When she is at the same work in a reading that was asked for after the word,
    /// she has not stopped. One that was under way before may still show the old turn.
    public func show(_ turn: String?, asked: Date = .distantPast) {
        // While the wish is on its way a reading without a turn may well be its effect. The word itself comes soon.
        if turn == nil, phase == .sending { return }
        if turn != nil, turn == self.turn, [.stopped, .failed(.over)].contains(phase), asked > answered {
            (wentOnWith, next) = (nil, nil) // she is at the same work, so she has not gone on to anything
            return again(.goesOn)
        }
        // Somebody has answered the question that stood there, and she goes on with the same turn. While it stands, the computer says so again.
        if turn != nil, turn == self.turn, phase == .failed(.question), asked > answered { return again(.ready) }
        guard turn != self.turn else { return }
        if isUnderway, let turn { early = early ?? turn }
        if wentOnWith != nil, let turn, next == nil, turn != stoppedTurn, now().timeIntervalSince(answered) < Self.soon { next = turn } else if turn != nil || next != nil { (wentOnWith, next) = (nil, nil) }
        self.turn = turn
        // She stopped, and rests now: that stays true until she works again.
        if turn == nil, phase == .stopped { return }
        again(.ready)
    }

    private func again(_ phase: Phase) { (self.phase, since) = (phase, steady()) }

    /// There is something to stop, and it is certain that nothing was pressed, or that it did not help.
    public var isPossible: Bool { turn != nil && [.ready, .failed(.clock), .failed(.late), .failed(.unsigned), .goesOn].contains(phase) }

    /// False: nothing was done.
    @discardableResult
    public func stop(_ agent: AgentID, from source: any AgentSource) async -> Bool {
        guard let turn, isPossible, since.map({ steady() - $0 >= .seconds(Self.settling) }) ?? true else { return false }
        phase = .sending
        (wentOnWith, next, early, isUnderway, stoppedTurn) = (nil, nil, nil, true, turn)
        let id = UUID()
        last = id
        var result = StopResult.noAnswer
        for attempt in 1...Self.tries {
            result = await TapTime.hold(.withoutEnd) { await source.stop(turn, of: agent, id: id) }
            // These are about this try alone. About a try whose answer was lost they say nothing.
            if attempt > 1, [.clock, .late, .notPossible, .unsigned].contains(result) { result = .noAnswer }
            guard result == .noAnswer, attempt < Self.tries else { break }
            try? await Task.sleep(for: pause)
        }
        // Only the word about the last wish says anything of what is on the glass.
        guard last == id else { return true }
        isUnderway = false
        answered = now()
        if case .goesOn(let count) = result {
            result = .stopped
            // A reading can have shown her next turn before the word was here. When that one is over as well, there is nothing left to say, and the
            // turn behind it is about something else.
            if early == nil || early == self.turn { (wentOnWith, next) = (count, early) }
        }
        // She may be in another turn by now. This word is not about that one.
        guard self.turn == turn, phase == .sending else { return true }
        switch result {
        case .stopped: phase = .stopped
        // Not by this tap, and a computer of before says it of a tap that was only too late: no sign of success before it is seen.
        case .noAnswer, .uncertain: phase = .unsure
        default: phase = .failed(result)
        }
        return true
    }
}
