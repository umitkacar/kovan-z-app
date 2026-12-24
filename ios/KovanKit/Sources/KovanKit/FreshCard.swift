import Foundation

/// A card that asks for something of weight and has just come. A finger that was on its way to what stood there before must not
/// meet its button: for the first moment a tap does nothing. The button looks and sounds as always, so nobody has to wait for it.
public struct FreshCard: Sendable {
    public static let settling = Duration.seconds(1)

    private var came: ContinuousClock.Instant?

    public init() {}

    /// The card is on the glass now, or it has become another one.
    public mutating func comes(now: ContinuousClock.Instant = .now) { came = now }

    public func takes(now: ContinuousClock.Instant = .now) -> Bool { came.map { now - $0 >= Self.settling } ?? false }
}
