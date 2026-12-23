import XCTest
@testable import KovanKit

final class HiveFlightTests: XCTestCase {
    private let t0 = Date(timeIntervalSinceReferenceDate: 800_000_000)
    private let flight = HiveFlight(gate: CGPoint(x: 0.8, y: 0.8), queen: CGPoint(x: 0.17, y: 0.6), crowd: 3)

    private func story(_ readings: [(Double, [String])]) throws -> HiveStory {
        var story = HiveStory()
        for (time, states) in readings {
            let panes = states.enumerated().map { #"{"id":"%\#($0)","name":"a","window":"0 w","agent":"x","state":"\#($1)"}"# }
            let json = #"{"session":"main","id":"$1","panes":[\#(panes.joined(separator: ","))]}"#
            story.read([try JSONDecoder().decode(SessionGroup.self, from: Data(json.utf8))], at: t0 + time)
        }
        return story
    }

    private func spot(_ worker: HiveStory.Worker, at time: Double, trip: Date? = nil, still: Bool = false, turn: Int = 0) -> HiveFlight.Spot? {
        // The same seat the app would give her, moved to the turn and trip a test asks for.
        var others = HivePlaces()
        var seat = others.updated(for: [worker])[worker.id]
        if turn > 0, let crowd = try? story([(0, Array(repeating: "blocked", count: turn + 1))]) {
            others = others.updated(for: crowd.workers)
            seat = others[crowd.workers[turn].id]
        }
        if let trip, let out = try? story([(trip.timeIntervalSince(t0) - 1, ["idle"]), (trip.timeIntervalSince(t0), ["working"])]) {
            seat = HivePlaces().updated(for: out.workers).updated(for: [worker])[worker.id]
        }
        return flight.spot(worker, seat: seat, now: t0 + time, still: still)
    }

    private func distance(_ a: HiveFlight.Spot, _ b: HiveFlight.Spot) -> Double { hypot(a.x - b.x, a.y - b.y) }

    func testEachWorkerHasHerOwnRhythmOf14To20Seconds() {
        let periods = (0..<40).map { HiveFlight.period("main %\($0)") }
        XCTAssertTrue(periods.allSatisfy { (14...20).contains($0) })
        XCTAssertGreaterThan(Set(periods.map { Int($0 * 10) }).count, 20)
        XCTAssertEqual(HiveFlight.period("main %1"), HiveFlight.period("main %1"))
    }

    func testAWorkingAgentGoesOutComesHomeAndRestsAgainAndAgain() throws {
        let worker = try story([(0, ["working"])]).workers[0]
        let period = HiveFlight.period(worker.id)
        var inside = 0, open = 0, trips = 0, before: HiveFlight.Spot?
        for step in 0..<Int(period * 3 * 30) {
            let now = spot(worker, at: Double(step) / 30)
            if let now, now.size == 1 { open += 1 }
            if now == nil { inside += 1 }
            if step > 0, before == nil, now != nil { trips += 1 }
            if let now, let before { XCTAssertLessThan(distance(now, before), 0.03, "a jump at \(step)") }
            // She is only ever lost from sight, and found again, in the doorway.
            if (now == nil) != (before == nil), step > 0, let seen = now ?? before {
                XCTAssertLessThan(hypot(seen.x - 0.8, seen.y - 0.8), 0.02)
                XCTAssertTrue(seen.inGate)
            }
            before = now
        }
        XCTAssertEqual(trips, 3)
        XCTAssertGreaterThan(open, inside * 4)
        XCTAssertGreaterThan(inside, 60)
    }

    func testNobodyElseFlies() throws {
        let story = try story([(0, ["idle", "done", "blocked", "down", "unknown"])])
        XCTAssertEqual(story.workers.count, 3)
        for step in 0..<600 {
            let time = Double(step) / 10
            XCTAssertNil(spot(story.workers[0], at: time))
            XCTAssertNil(spot(story.workers[1], at: time))
            let waiting = try XCTUnwrap(spot(story.workers[2], at: time))
            XCTAssertEqual(waiting.x, flight.queen.x + 0.20, accuracy: 0.001)
        }
    }

    func testStartingWorkLeavesThroughTheGate() throws {
        let worker = try story([(0, ["idle"]), (3, ["working"])]).workers[0]
        XCTAssertNil(spot(worker, at: 3))
        XCTAssertEqual(spot(worker, at: 3.2)?.inGate, true)
        XCTAssertEqual(try XCTUnwrap(spot(worker, at: 6)).size, 1)
    }

    /// Whenever the good news comes, also when she is inside at that moment, it is seen, and she ends at home.
    func testFinishedWorkIsAlwaysSeenComingHomeWithHoney() throws {
        for tenth in stride(from: 0, to: 200, by: 7) {
            let at = Double(tenth) / 10
            let before = try story([(at - 1, ["working"])]).workers[0]
            let after = try story([(at - 1, ["working"]), (at, ["done"])]).workers[0]
            XCTAssertTrue(after.honey)
            let flying = stride(from: at, to: at + HiveFlight.passage, by: 0.05).compactMap { spot(after, at: $0) }
            XCTAssertTrue(flying.contains { $0.size > 0.6 }, "not seen at \(at)")
            XCTAssertNil(spot(after, at: at + HiveFlight.passage + 0.01))
            // She starts where she was.
            if let old = spot(before, at: at), old.size == 1, let new = spot(after, at: at + 0.02) {
                XCTAssertLessThan(distance(old, new), 0.03)
            }
        }
    }

    func testAChangeAfterAKnownDepartureStartsWhereSheWas() throws {
        let out = try story([(0, ["idle"]), (3, ["working"])]).workers[0]
        let home = try story([(0, ["idle"]), (3, ["working"]), (9, ["done"])]).workers[0]
        let old = try XCTUnwrap(spot(out, at: 9))
        XCTAssertLessThan(distance(old, try XCTUnwrap(spot(home, at: 9.05, trip: HiveFlight.tripStart(out)))), 0.03)
    }

    func testABlockedAgentEndsAtTheQueenAndGoesBackToTheAir() throws {
        let calls = try story([(0, ["working"]), (3, ["blocked"])]).workers[0]
        XCTAssertEqual(try XCTUnwrap(spot(calls, at: 6)).x, 0.37, accuracy: 0.001)
        let back = try story([(0, ["blocked"]), (3, ["working"])]).workers[0]
        for step in 0..<90 {
            let now = try XCTUnwrap(spot(back, at: 3 + Double(step) / 30), "she is never gone on the way back")
            XCTAssertFalse(now.inGate)
            XCTAssertGreaterThan(now.size, 0.99)
        }
    }

    func testThoseWhoWaitDoNotCoverEachOther() {
        let calls = try? story([(0, ["blocked"])]).workers[0]
        let spots = (0..<8).compactMap { turn in calls.flatMap { spot($0, at: 0, still: true, turn: turn) } }
        XCTAssertEqual(spots.count, 8)
        for (i, a) in spots.enumerated() { for b in spots[(i + 1)...] { XCTAssertGreaterThan(distance(a, b), 0.08) } }
    }

    func testACrowdIsSmallerAndSpreadOut() throws {
        let many = HiveFlight(gate: flight.gate, queen: flight.queen, crowd: 16)
        XCTAssertLessThan(many.length, flight.length / 1.8)
        XCTAssertEqual(HiveFlight(gate: flight.gate, queen: flight.queen, crowd: 60).length, many.length)
        let story = try story([(0, Array(repeating: "working", count: 16))])
        let places = HivePlaces().updated(for: story.workers)
        var near = 0, pairs = 0
        for second in stride(from: 0, to: 60, by: 0.5) {
            let open = story.workers
                .compactMap { many.spot($0, seat: places[$0.id], now: t0 + second, still: false) }.filter { $0.size == 1 }
            for (i, a) in open.enumerated() { for b in open[(i + 1)...] { pairs += 1; if distance(a, b) < 0.05 { near += 1 } } }
        }
        XCTAssertLessThan(Double(near) / Double(pairs), 0.01, "they may cross, not travel together")
    }

    func testTheStillPictureShowsEveryPlaceAtOnce() throws {
        let story = try story([(0, ["idle", "idle", "idle"]), (3, ["working", "blocked", "done"])])
        for time in [3.0, 3.4, 50] {
            XCTAssertEqual(try XCTUnwrap(spot(story.workers[0], at: time, still: true)).size, 1)
            XCTAssertEqual(spot(story.workers[1], at: time, still: true), spot(story.workers[1], at: 3, still: true))
            XCTAssertNil(spot(story.workers[2], at: time, still: true))
        }
    }

    /// One reading after another, with the places kept as the app keeps them: how far each worker moves in the
    /// 1/30 s around the last reading, for all who are seen before and after it.
    private func jumps(_ readings: [[String: String]], every: Double = 3) throws -> [String: Double] {
        var story = HiveStory(), places = HivePlaces(), before: [String: HiveFlight.Spot] = [:]
        let last = Double(readings.count - 1) * every
        func spots(at time: Double) -> [String: HiveFlight.Spot] {
            Dictionary(uniqueKeysWithValues: story.workers.compactMap { worker in
                flight.spot(worker, seat: places[worker.id], now: t0 + time, still: false).map { (worker.pane, $0) }
            })
        }
        for (n, reading) in readings.enumerated() {
            if n == readings.count - 1 { before = spots(at: last) }
            let panes = reading.sorted { $0.key < $1.key }
                .map { #"{"id":"\#($0.key)","name":"a","window":"0 w","agent":"x","state":"\#($0.value)"}"# }.joined(separator: ",")
            story.read([try JSONDecoder().decode(SessionGroup.self, from: Data(#"{"session":"m","id":"$1","panes":[\#(panes)]}"#.utf8))],
                       at: t0 + Double(n) * every)
            places = places.updated(for: story.workers)
        }
        let after = spots(at: last + 1.0 / 30)
        return before.reduce(into: [:]) { result, item in
            if let now = after[item.key] { result[item.key] = distance(item.value, now) }
        }
    }

    func testOthersStayWhereTheyAreWhenOneCloses() throws {
        let four = ["%1": "working", "%2": "working", "%3": "working", "%4": "working"]
        for seconds in [2.0, 3, 5, 8] {
            for gone in ["%1", "%2"] {
                for last in [four.filter { $0.key != gone }, four.merging([gone: "unknown"]) { $1 }, four.merging([gone: "done"]) { $1 }] {
                    let moved = try jumps([four, last], every: seconds)
                    XCTAssertGreaterThan(moved.count, 0)
                    for (pane, far) in moved { XCTAssertLessThan(far, 0.03, "\(pane) jumps after \(gone)") }
                }
            }
        }
    }

    func testOthersKeepWaitingWhereTheyAreWhenOneIsAnswered() throws {
        let three = ["%1": "blocked", "%2": "blocked", "%3": "blocked"]
        for answered in ["%1", "%2", "%3"] {
            for state in ["working", "idle", "done"] {
                let moved = try jumps([three, three.merging([answered: state]) { $1 }])
                XCTAssertEqual(moved.count, 3)
                for (pane, far) in moved { XCTAssertLessThan(far, 0.03, "\(pane) jumps when \(answered) is \(state)") }
            }
        }
    }

    func testAPlaceIsFreeAgainAndNobodySharesOne() throws {
        var places = HivePlaces()
        for round in 0..<200 {
            let states = (0..<12).map { ($0 + round) % 5 == 0 ? "down" : ($0 * round) % 3 == 0 ? "blocked" : "working" }
            let workers = try story([(Double(round), states)]).workers
            places = places.updated(for: workers)
            XCTAssertEqual(places.updated(for: workers), places)
            XCTAssertEqual(Set(workers.map { places[$0.id].air }).count, workers.count)
            let turns = workers.filter { $0.place == .atQueen }.map { places[$0.id].turn }
            XCTAssertEqual(Set(turns).count, turns.count)
            XCTAssertLessThan(turns.max() ?? 0, 12)
            XCTAssertLessThan(workers.map { places[$0.id].air }.max() ?? 0, 16)
        }
    }

    /// Agents come and go for days: a new one still gets a place near the front, and the list stays short.
    func testManyAgentsOverTime() throws {
        var places = HivePlaces()
        for n in 0..<1000 {
            var story = HiveStory()
            let json = #"{"session":"m","id":"$1","panes":[{"id":"%\#(n)","name":"a","window":"0 w","agent":"x","state":"working"}]}"#
            story.read([try JSONDecoder().decode(SessionGroup.self, from: Data(json.utf8))], at: t0)
            places = places.updated(for: story.workers)
            XCTAssertLessThan(places[story.workers[0].id].air, HiveFlight.airPlaces)
        }
    }

    /// The first spot at the queen is taken again as soon as it is free, whether she was answered or her pane closed.
    func testAFreedSpotAtTheQueenIsTakenAgain() throws {
        for left in ["working", "down"] {
            var places = HivePlaces().updated(for: try story([(0, ["blocked", "blocked", "working"])]).workers)
            let next = try story([(0, [left, "blocked", "blocked"])]).workers
            places = places.updated(for: next)
            let waiting = next.filter { $0.place == .atQueen }
            XCTAssertEqual(waiting.map { places[$0.id].turn }, [1, 0], "after \(left)")
        }
    }

    /// One who is away for a while finds her place again; after many others have come and gone it is given up.
    func testAPlaceIsRememberedForAWhile() throws {
        let one = try story([(0, ["down", "working"])]).workers
        var places = HivePlaces().updated(for: try story([(0, ["working", "working"])]).workers)
        let air = places[one[0].id].air
        XCTAssertEqual(air, 1)
        places = places.updated(for: []).updated(for: one)
        XCTAssertEqual(places[one[0].id].air, air)
        XCTAssertLessThanOrEqual(places.remembered, 2)
        for n in 0..<300 {
            var other = HiveStory()
            let json = #"{"session":"m","id":"$\#(n)","panes":[{"id":"%1","name":"a","window":"0 w","agent":"x","state":"working"}]}"#
            other.read([try JSONDecoder().decode(SessionGroup.self, from: Data(json.utf8))], at: t0)
            places = places.updated(for: other.workers)
            XCTAssertLessThanOrEqual(places.remembered, 66)
        }
    }

    /// Her picture is 1.4 body lengths wide and high, with the middle of her body at 0.62 of its height. The scene is
    /// about twice as wide as high. All of her stays inside: on her loops, on the way out and home, and in a crowd.
    func testNobodyIsCutByTheEdges() throws {
        let worker = try story([(0, ["working"])]).workers[0]
        for crowd in [1, 4, 6, 9, 14, 30] {
            let flight = HiveFlight(gate: flight.gate, queen: flight.queen, crowd: crowd)
            for index in 0..<32 {
                for step in 0..<Int(HiveFlight.period(worker.id) * 10) {
                    let spot = flight.flying(worker.id, air: index, began: t0, now: t0 + Double(step) / 10)
                    let place = "crowd \(crowd), place \(index), \(Double(step) / 10) s"
                    XCTAssertGreaterThanOrEqual(spot.y - 0.62 * 1.4 * flight.length * spot.size, 0, place)
                    XCTAssertLessThanOrEqual(spot.x + 0.7 * flight.length * spot.size / 2, 1, place)
                }
            }
        }
    }
}
