import XCTest
@testable import KovanKit

final class BeeMomentTests: XCTestCase {
    private let t0 = Date(timeIntervalSince1970: 1_000_000)

    private func story(_ states: String...) throws -> HiveStory {
        var story = HiveStory()
        for (n, state) in states.enumerated() {
            let json = #"{"session":"main","id":"$1","panes":[{"id":"%1","name":"a","window":"0 w","agent":"claude","state":"\#(state)"}],"unavailable":false}"#
            story.read([try JSONDecoder().decode(SessionGroup.self, from: Data(json.utf8))], at: t0 + Double(n) * 3)
        }
        return story
    }

    func testEachStateHasItsOwnMoment() throws {
        func kind(_ states: HiveStory) -> BeeMoment.Kind? { BeeMoment(of: states.workers[0], now: t0 + 3.5)?.kind }
        XCTAssertEqual(kind(try story("idle", "working")), .takesOff)
        XCTAssertEqual(kind(try story("working", "idle")), .settles)
        XCTAssertEqual(kind(try story("working", "done")), .celebrates)
        XCTAssertNil(kind(try story("working", "blocked")), "the call has a movement of its own")
        XCTAssertNil(kind(try story("working", "working")))
        XCTAssertNil(BeeMoment(of: try story("done").workers[0], now: t0 + 0.5), "nobody celebrates what was done before the app looked")
    }

    func testItEndsAndNobodyJumps() throws {
        for states in [try story("idle", "working"), try story("working", "idle"), try story("working", "done")] {
            let worker = states.workers[0]
            let first = try XCTUnwrap(BeeMoment(of: worker, now: t0 + 3)), length = BeeMoment.length(first.kind)
            var before = first.offset
            XCTAssertEqual(hypot(before.x, before.y), 0, accuracy: 0.001)
            for step in 1..<Int(length * 60) {
                let now = try XCTUnwrap(BeeMoment(of: worker, now: t0 + 3 + Double(step) / 60))
                XCTAssertLessThan(hypot(now.offset.x - before.x, now.offset.y - before.y), 0.04, "\(first.kind) at \(step)")
                XCTAssertTrue(now.sparks.allSatisfy { $0.size >= 0 && (0...1).contains($0.light) && (0..<3).contains($0.tone) })
                before = now.offset
            }
            XCTAssertLessThan(hypot(before.x, before.y), 0.04, "back in her place")
            XCTAssertNil(BeeMoment(of: worker, now: t0 + 3.01 + length))
        }
    }

    func testOnlyFinishedWorkHasAFirework() throws {
        func most(_ states: HiveStory) -> Int { (0..<24).compactMap { BeeMoment(of: states.workers[0], now: t0 + 3 + Double($0) / 10)?.sparks.count }.max() ?? 0 }
        XCTAssertGreaterThanOrEqual(most(try story("working", "done")), 16)
        XCTAssertLessThanOrEqual(most(try story("idle", "working")), 6)
        XCTAssertEqual(most(try story("working", "idle")), 0)
    }

    func testATurnIsHeardOnceAndNeverOverNews() throws {
        XCTAssertEqual(try story("idle", "working").turn, .init(state: .working, pane: "%1", count: 1))
        XCTAssertEqual(try story("working", "idle").turn, .init(state: .idle, pane: "%1", count: 1))
        XCTAssertEqual(try story("working", "down").turn, .init(state: .down, pane: "%1", count: 1))
        XCTAssertEqual(try story("working", "down", "down").turn?.count, 1)
        XCTAssertEqual(try story("blocked", "working").turn?.state, .working, "she got her answer")
        XCTAssertNil(try story("working", "done").turn, "that is a beat")
        XCTAssertNil(try story("working", "blocked").turn)
        XCTAssertNil(try story("working", "unknown").turn, "a doubt is no change")
        XCTAssertNil(try story("working", "working").turn)
        XCTAssertNil(try story("down").turn, "the first reading moves nobody")
        XCTAssertEqual(try story("working", "blocked").beat?.pane, "%1")
    }
}
