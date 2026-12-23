import Foundation

/// The place each worker keeps in the header while others come and go: her part of the air and her spot at the
/// queen. Without it, one pane that closes would move every bee behind it.
public struct HivePlaces: Equatable, Sendable {
    public struct Seat: Equatable, Sendable {
        /// Her part of the air.
        public fileprivate(set) var air: Int
        /// Her spot at the queen, also kept for the flight away from it.
        public fileprivate(set) var turn = 0
        public fileprivate(set) var waits = false
        /// When the trips of her last time in the air began, if that is known: a change starts where she was.
        public fileprivate(set) var trip: Date?

        public init(air: Int) { self.air = air }
    }

    private var seats: [String: Seat] = [:]

    public init() {}

    var remembered: Int { seats.count }

    public subscript(_ id: String) -> Seat { seats[id] ?? Seat(air: 0) }

    /// The places after a reading. The same workers again change nothing.
    public func updated(for workers: [HiveStory.Worker]) -> HivePlaces {
        var next = self
        let present = Set(workers.map(\.id))
        // One who is away for a reading finds her place again. The list of those does not grow for ever.
        if next.seats.count > present.count + 64 { next.seats = next.seats.filter { present.contains($0.key) } }

        var held = Set(next.seats.values.map(\.air))
        if held.count >= HiveFlight.airPlaces { held = Set(next.seats.filter { present.contains($0.key) }.values.map(\.air)) }
        for id in workers.map(\.id) where next.seats[id] == nil {
            let air = Self.lowest(notIn: held)
            held.insert(air)
            next.seats[id] = Seat(air: air)
        }

        for (id, seat) in next.seats where seat.waits && !present.contains(id) { next.seats[id]?.waits = false }
        for worker in workers where worker.place != .atQueen { next.seats[worker.id]?.waits = false }
        for worker in workers {
            guard var seat = next.seats[worker.id] else { continue }
            if worker.place == .atQueen, !seat.waits {
                seat.turn = Self.lowest(notIn: Set(next.seats.values.filter(\.waits).map(\.turn)))
                seat.waits = true
            }
            if worker.place == .out { seat.trip = HiveFlight.tripStart(worker) }
            next.seats[worker.id] = seat
        }
        return next
    }

    private static func lowest(notIn taken: Set<Int>) -> Int {
        var n = 0
        while taken.contains(n) { n += 1 }
        return n
    }
}
