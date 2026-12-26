import Foundation

/// When the person tapped. A yes, a start and an end count for half a minute: a phone that falls asleep with one of them on its way does not
/// sign it anew when it wakes. Asked before every signature, whoever wants it: another try, a repaired clock, another address. The clock goes
/// on in sleep, and nobody can set it.
///
/// A no and a stop have no such end. They are bound to the question and the turn that the person saw, and late is better than never there.
/// They go before all that waits for a line: she works on until they come.
struct TapTime: Sendable {
    static let counts = Duration.seconds(30)
    /// Nil: this call is no tap, or one that may wait, as a message.
    @TaskLocal static var current: TapTime?

    static let withoutEnd = TapTime(end: nil)

    private let end: ContinuousClock.Instant?

    init(counts: Duration = counts) { end = .now + counts }
    private init(end: ContinuousClock.Instant?) { self.end = end }

    var isOver: Bool { end.map { .now >= $0 } ?? false }
    var goesFirst: Bool { end == nil }

    /// Whatever is signed in here belongs to this tap.
    static func hold<T: Sendable>(_ tap: TapTime?, _ send: @Sendable () async -> T) async -> T { await $current.withValue(tap) { await send() } }
}
