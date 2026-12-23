import Foundation

/// When the bees dance: an agent has finished. A dance covers the screen for three seconds, so it is rare: never while an
/// agent waits for the person, never while the person types or listens, and once for all that finish close together.
public struct DanceRule: Equatable, Sendable {
    /// After a dance began, whoever finishes within this time gets the short sound only.
    public static let rest: TimeInterval = 20

    private var last: Date?

    public init() {}

    /// Also while the film runs. A question that comes must be seen at once: nothing may lie over it, and no tap that
    /// was meant for the film may reach its buttons.
    public static func isFree(waiting: Int, busy: Bool) -> Bool { waiting == 0 && !busy }

    /// - Parameters:
    ///   - waiting: how many agents wait for the person now.
    ///   - busy: the person types, or an answer is read aloud.
    public mutating func starts(_ beat: HiveStory.Beat, waiting: Int, busy: Bool, at now: Date) -> Bool {
        guard beat.kind == .honey, Self.isFree(waiting: waiting, busy: busy) else { return false }
        if let last, (0..<Self.rest).contains(now.timeIntervalSince(last)) { return false }
        last = now
        return true
    }
}

/// When a flight is heard: a hive with many agents always moves, and a buzz for each would be noise.
public struct BuzzRule: Equatable, Sendable {
    public static let rest: TimeInterval = 6

    private var last: Date?

    public init() {}

    public mutating func sounds(at now: Date) -> Bool {
        if let last, (0..<Self.rest).contains(now.timeIntervalSince(last)) { return false }
        last = now
        return true
    }
}
