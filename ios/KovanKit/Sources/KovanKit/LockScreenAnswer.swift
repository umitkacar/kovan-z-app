import Foundation

/// An answer that is given on the lock screen, with nothing known but the alert itself.
public enum LockScreenAnswer {
    public enum Tap: String, Sendable { case allow = "kovan.allow", deny = "kovan.deny" }

    public enum Outcome: Equatable, Sendable {
        case sent
        /// Another question stands there now, or none. Nothing was sent.
        case changed
        /// The computer was not reached before anything left the phone. Nothing was sent.
        case unreachable
        /// Each try arrived more than two seconds old. Nothing was sent.
        case late
        /// Nothing was sent: the alert does not open, or this tap may not answer it.
        case notPossible
        /// The line broke after the answer had left. Only the app can show what became of it.
        case unsure
    }

    static let tries = 3
    /// iOS lets an app live for about thirty seconds after a tap on an alert, and then ends it without a word.
    public static let limit = Duration.seconds(20)

    /// Which button may stand there is decided again here: an old alert, or one with a changed frame, permits nothing.
    /// `wasSeen`: false when the phone shows the words of alerts to nobody. Then nobody can have allowed them.
    /// It returns within the limit, whatever the computer does, with the word that is true at that moment.
    public static func give(_ tap: Tap, to alert: HiveAlert?, wasSeen: Bool = true, by source: any AgentSource,
                            pause: Duration = .seconds(1), limit: Duration = limit) async -> Outcome {
        guard tap == .deny || wasSeen else { return .notPossible }
        let door = Door(), time = tap == .deny ? .withoutEnd : TapTime()
        let work = Task { await door.close(with: await TapTime.hold(time) { await answer(tap, to: alert, by: source, pause: pause, through: door) }) }
        let clock = Task {
            try? await Task.sleep(for: limit)
            if !Task.isCancelled { await door.close(with: nil) }
        }
        let outcome = await door.outcome()
        work.cancel()
        clock.cancel()
        return outcome
    }

    /// Nothing leaves after the end was said, so that "nothing was sent" stays true.
    private actor Door {
        private var hasLeft = false, end: Outcome?
        private var waits: CheckedContinuation<Outcome, Never>?

        func leave() -> Bool {
            guard end == nil else { return false }
            hasLeft = true
            return true
        }
        /// Nil: time is up.
        func close(with word: Outcome?) {
            guard end == nil else { return }
            let word = word ?? (hasLeft ? .unsure : .unreachable)
            end = word
            waits?.resume(returning: word)
            waits = nil
        }
        func outcome() async -> Outcome {
            if let end { return end }
            return await withCheckedContinuation { waits = $0 }
        }
    }

    private static func answer(_ tap: Tap, to alert: HiveAlert?, by source: any AgentSource, pause: Duration, through door: Door) async -> Outcome {
        guard let alert, case .question(let question) = alert.kind, let agent = alert.agent,
              let n = tap == .allow ? alert.buttons.allow : alert.buttons.deny else { return .notPossible }
        // First a word that changes nothing: when it does not come back, it is certain that no answer has left.
        guard (try? await source.read()) != nil else { return .unreachable }
        let id = UUID()
        var isDoubtful = false
        for attempt in 1...tries {
            guard await door.leave() else { return isDoubtful ? .unsure : .unreachable }
            switch await source.answer(n, to: question.hash, of: agent, id: id) {
            case .sent: return .sent
            case .uncertain: return .unsure
            case .noAnswer: isDoubtful = true
            // After a lost answer a refusal says nothing about the first try.
            case .questionChanged, .answeredThere, .agentEnded, .changed: return isDoubtful ? .unsure : .changed
            case .notPossible, .clock, .unsigned: return isDoubtful ? .unsure : .notPossible
            case .late: break // the same id once more, signed anew
            }
            if attempt < tries { try? await Task.sleep(for: pause) }
        }
        return isDoubtful ? .unsure : .late
    }
}
