import Foundation

/// Where the bees of the hive header are at a moment. Pure functions of the story and the time, in shares of the
/// scene: (0, 0) is its upper left corner, (1, 1) its lower right one.
///
/// A working agent's bee makes slow round trips: out of the gate, a loop in her own part of the air, home, a short
/// pause, out again. Nobody else flies, except once after a real change: home with honey, or to the queen.
public struct HiveFlight: Sendable {
    public struct Spot: Equatable, Sendable {
        public var x: Double
        public var y: Double
        /// 0 inside the hive, 1 in the open.
        public var size: Double
        /// Still in the doorway, so the frame of the gate is in front of her.
        public var inGate = false
    }

    public let gate: CGPoint
    public let queen: CGPoint
    /// How many are out: a crowd flies smaller, and in smaller loops.
    public let crowd: Int

    public init(gate: CGPoint, queen: CGPoint, crowd: Int) {
        self.gate = gate
        self.queen = queen
        self.crowd = crowd
    }

    /// Seconds for the way out or home, for the pause inside, and for a flight after a real change.
    static let way = 2.2, rest = 1.6, passage = 1.9

    /// 0 for up to four bees, 1 for fourteen and more.
    var crowding: Double { min(1, max(0, Double(crowd - 4) / 10)) }

    /// The body length of a bee, as a share of the scene's height.
    public var length: Double { 0.21 - 0.11 * crowding }

    /// 14 to 20 seconds, the same for a worker every time.
    static func period(_ id: String) -> Double { 14 + 6 * Double(hash(id) % 1000) / 999 }

    /// When the trips of a worker began, if a change started them. From the queen she goes straight back to the
    /// air, not through the gate, so that trip counts as already under way.
    public static func tripStart(_ worker: HiveStory.Worker) -> Date? {
        guard worker.place == .out, let from = worker.from, let since = worker.since else { return nil }
        return from == .atQueen ? since - way : since
    }

    /// Nil while she is inside. `seat` is her own place in the air and at the queen (HivePlaces).
    public func spot(_ worker: HiveStory.Worker, seat: HivePlaces.Seat, now: Date, still: Bool) -> Spot? {
        if still {
            switch worker.place {
            case .home: return nil
            case .out: return Spot(x: air(seat.air).x, y: air(seat.air).y, size: 1)
            case .atQueen: return waiting(seat.turn, hop: 0)
            }
        }
        let place = resting(worker, seat: seat, now: now)
        guard let from = worker.from, let since = worker.since, from != worker.place else { return shown(place) }
        // The first trip after leaving the hive is the change itself.
        if from == .home, worker.place == .out { return shown(place) }
        let gone = now.timeIntervalSince(since) / Self.passage
        if gone >= 1 { return shown(place) }

        let begin: Spot
        switch from {
        case .home: begin = doorway
        case .out: begin = flying(worker.id, air: seat.air, began: seat.trip, now: since)
        case .atQueen: begin = waiting(seat.turn, hop: hop(seat.turn, at: since))
        }
        let s = Self.ease(max(0, gone))
        var spot = arc(from: begin, to: place, s)
        spot.size = begin.size + (place.size - begin.size) * s
        if place.size == 0 {
            // Seen until the very end. One who was inside comes out for a moment, so good news is never missed.
            spot.size = min(1, begin.size + gone * 4, (1 - gone) * 5)
        } else if begin.size == 0 {
            spot.size = min(1, gone * 4)
        }
        return shown(spot)
    }

    private func shown(_ spot: Spot) -> Spot? { spot.size < 0.02 ? nil : spot }

    private var doorway: Spot { Spot(x: gate.x, y: gate.y, size: 0, inGate: true) }

    private func resting(_ worker: HiveStory.Worker, seat: HivePlaces.Seat, now: Date) -> Spot {
        switch worker.place {
        case .home: return doorway
        case .out: return flying(worker.id, air: seat.air, began: Self.tripStart(worker), now: now)
        case .atQueen: return waiting(seat.turn, hop: hop(seat.turn, at: now))
        }
    }

    /// A moment of her round trips. Without a known start everybody has her own rhythm.
    func flying(_ id: String, air index: Int, began: Date?, now: Date) -> Spot {
        let period = Self.period(id)
        let since = began.map { max(0, now.timeIntervalSince($0)) }
            ?? now.timeIntervalSinceReferenceDate + Double(Self.hash(id) / 1000 % 1000) / 999 * period
        let t = since.truncatingRemainder(dividingBy: period)
        let home = period - Self.rest
        if t >= home { return doorway }
        let away = Self.ease(min(1, min(t, home - t) / Self.way))
        let center = air(index), seed = Double(index) * 2.4
        let loop = Spot(x: center.x + reach.x * sin(1.1 * t + seed), y: center.y + reach.y * sin(1.7 * t + 1.3 * seed), size: 1)
        var spot = arc(from: doorway, to: loop, away)
        spot.size = min(1, away * 7)
        spot.inGate = away < 0.05
        return spot
    }

    /// A curve that rises first, for the way there and the same way back.
    private func arc(from a: Spot, to b: Spot, _ s: Double) -> Spot {
        let r = 1 - s
        let bendX = (a.x + b.x) / 2, bendY = max(ceiling, min(a.y, b.y) - 0.16)
        return Spot(x: r * r * a.x + 2 * r * s * bendX + s * s * b.x, y: r * r * a.y + 2 * r * s * bendY + s * s * b.y, size: 1)
    }

    private func hop(_ turn: Int, at now: Date) -> Double {
        abs(sin(3.2 * now.timeIntervalSinceReferenceDate + Double(turn))) * 0.05
    }

    /// Side by side next to the queen, three in a row, the next row behind.
    private func waiting(_ turn: Int, hop: Double) -> Spot {
        Spot(x: queen.x + 0.20 + 0.13 * Double(turn % 3), y: 0.76 - 0.22 * Double(turn / 3 % 3) - hop, size: 1)
    }

    /// Places in the air, over everything and beside the hive, in the order they are taken: the first ones are far
    /// apart, so a few bees use the whole sky.
    private static let places: [(x: Double, y: Double)] = [
        (0.45, 0.41), (0.66, 0.13), (0.36, 0.13), (0.86, 0.13), (0.57, 0.52), (0.51, 0.13), (0.59, 0.30), (0.76, 0.13),
        (0.36, 0.30), (0.44, 0.24), (0.55, 0.41), (0.94, 0.17), (0.40, 0.54), (0.51, 0.27), (0.35, 0.42), (0.49, 0.54),
    ]

    static var airPlaces: Int { places.count }

    /// How far her loop goes to each side.
    private var reach: (x: Double, y: Double) { (0.055 * (1 - 0.72 * crowding), 0.075 * (1 - 0.72 * crowding)) }

    /// The highest point for the middle of a bee: her wings stay below the upper edge.
    var ceiling: Double { 0.90 * length }

    /// Her own part of the air. Large bees keep further from the edges, so that all of her is always seen.
    func air(_ index: Int) -> CGPoint {
        let place = Self.places[index % Self.places.count]
        // Beyond one bee for each place, the next ones fly between them.
        let shift = index / Self.places.count % 2 == 1 ? 0.05 : 0
        let top = ceiling + reach.y, bottom = 0.56
        return CGPoint(x: min(place.x - shift, 1 - 0.38 * length - reach.x),
                       y: top + (place.y - 0.13) / 0.41 * (bottom - top))
    }

    static func ease(_ t: Double) -> Double { t * t * (3 - 2 * t) }

    /// Stable between launches, unlike Swift's own hash.
    static func hash(_ id: String) -> UInt64 {
        id.utf8.reduce(14_695_981_039_346_656_037) { ($0 ^ UInt64($1)) &* 1_099_511_628_211 }
    }
}
