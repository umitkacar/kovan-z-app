import Foundation

/// What a bee does in her cell when her agent's state has just changed: she takes off to work, she settles at home, or
/// she hops for finished work under a small firework of her own. Pure functions of the time since the change, in shares
/// of the cell's width, so a frame never depends on the one before it.
public struct BeeMoment: Equatable, Sendable {
    public enum Kind: Sendable { case takesOff, settles, celebrates }

    public struct Spark: Equatable, Sendable {
        /// From her usual place. Positive y is down.
        public let x: Double, y: Double
        public let size: Double
        public let light: Double
        /// Which of the three colours of the firework.
        public let tone: Int
    }

    public let kind: Kind
    /// Seconds since the change, 0 up to `length`.
    let age: Double

    static func length(_ kind: Kind) -> Double { kind == .celebrates ? 2.4 : 1.3 }

    /// Nil when nothing has changed lately, or when she went to the queen: that one has a movement of its own.
    public init?(of worker: HiveStory.Worker, now: Date) {
        guard let from = worker.from, from != worker.place, let since = worker.since else { return nil }
        switch worker.place {
        case .out: kind = .takesOff
        case .home: kind = worker.honey ? .celebrates : .settles
        case .atQueen: return nil
        }
        age = now.timeIntervalSince(since)
        guard age >= 0, age < Self.length(kind) else { return nil }
    }

    private var share: Double { age / Self.length(kind) }

    /// Where she is now, beside her usual place. It begins and ends at zero, so she never jumps.
    public var offset: (x: Double, y: Double) {
        let s = share
        switch kind {
        case .takesOff: return (0.09 * sin(4 * .pi * s) * (1 - s), -0.20 * sin(.pi * s))
        case .settles: return (0.05 * sin(3 * .pi * s) * (1 - s), -0.26 * sin(.pi * s) * (1 - s))
        case .celebrates: return (0.06 * sin(4 * .pi * s), -0.15 * abs(sin(4 * .pi * s)) * (1 - 0.4 * s))
        }
    }

    /// She grows a little while she is up.
    public var scale: Double { 1 + (kind == .settles ? 0.05 : 0.14) * sin(.pi * share) }

    /// She looks to the other side with each hop.
    public var looksBack: Bool { kind == .celebrates && Int(share * 4) % 2 == 1 }

    /// Two small bursts for finished work, a little pollen behind her when she takes off.
    public var sparks: [Spark] {
        switch kind {
        case .settles: return []
        case .takesOff:
            return (0..<6).compactMap { i in
                let t = age - 0.10 * Double(i)
                guard t > 0, t < 0.7 else { return nil }
                return Spark(x: 0.05 * sin(Double(i) * 2.4), y: 0.10 + 0.22 * t, size: 0.016 * (1 - t / 0.7), light: 1 - t / 0.7, tone: 0)
            }
        case .celebrates:
            return [(0.10, -0.16, 0.0), (0.85, 0.17, 0.26)].enumerated().flatMap { n, burst in
                let t = age - burst.0, life = 1.2
                guard t > 0, t < life else { return [Spark]() }
                let far = 0.44 * (1 - exp(-4.5 * t)), left = 1 - t / life
                return (0..<24).map { i in
                    let way = 2 * .pi * Double(i) / 24 + burst.2, reach = far * [1, 0.62, 0.84][i % 3]
                    return Spark(x: burst.1 + reach * cos(way), y: -0.22 + reach * sin(way) + 0.10 * t * t,
                                 size: 0.026 * min(1, 1.6 * left), light: min(1, 2 * left), tone: (i + n) % 3)
                }
            }
        }
    }
}
