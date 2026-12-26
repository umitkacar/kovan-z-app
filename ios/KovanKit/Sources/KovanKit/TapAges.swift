import Foundation

/// When each message was given by a tap, by a clock that goes on in sleep and that nobody can set. It lives as long as the app, so whoever
/// leaves her talk and comes back finds it. Behind a new start there is only the clock on the wall.
@MainActor
final class TapAges {
    static let shared = TapAges()
    private var taps: [UUID: ContinuousClock.Instant] = [:]
    var now: () -> ContinuousClock.Instant = { .now }

    func given(_ id: UUID) {
        let time = now()
        taps = taps.filter { time - $0.value < .seconds(24 * 3_600) } // that a message is too old has to be known longer than it is good
        taps[id] = time
    }

    /// In seconds. Nil: it was given before this start of the app.
    func age(of id: UUID) -> Double? { taps[id].map { (now() - $0) / .seconds(1) } }

    /// Also when somebody has set the clock on the wall back. False: it is not, or nobody knows.
    func isTooOld(_ id: UUID) -> Bool { age(of: id).map { $0 > Keep.good } == true }
}
