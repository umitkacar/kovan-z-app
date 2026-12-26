import XCTest
@testable import KovanKit

final class HiveStoryTests: XCTestCase {
    private let t0 = Date(timeIntervalSince1970: 1_000_000)

    /// Readings go through the same decoder as the Mac's replies. "-" is a window without an agent, with a state that
    /// would give an agent a bee.
    private func reading(_ panes: [(String, String)], session: String = "main", unavailable: Bool = false, name: String = "a") throws -> SessionGroup {
        let list = panes.map { id, state in
            state == "-"
                ? #"{"id":"\#(id)","name":"zsh","window":"0 w","agent":null,"state":"idle"}"#
                : #"{"id":"\#(id)","name":"\#(name)","window":"0 w","agent":"claude","state":"\#(state)","attention":true}"#
        }.joined(separator: ",")
        let json = #"{"session":"\#(session)","id":"$\#(session)","panes":[\#(list)],"unavailable":\#(unavailable)}"#
        return try JSONDecoder().decode(SessionGroup.self, from: Data(json.utf8))
    }

    private func story(_ states: String...) throws -> HiveStory {
        var story = HiveStory()
        for (n, state) in states.enumerated() {
            story.read([try reading([("%1", state)])], at: t0 + Double(n) * 3)
        }
        return story
    }

    func testTheFirstReadingMovesNobody() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "working"), ("%2", "idle"), ("%3", "blocked"), ("%4", "done")])], at: t0)
        XCTAssertEqual(story.workers.map(\.place), [.out, .home, .atQueen, .home])
        XCTAssertTrue(story.workers.allSatisfy { $0.from == nil && $0.since == nil && $0.passage == nil })
        XCTAssertEqual(story.workers.map(\.honey), [false, false, false, true])
        XCTAssertNil(story.beat)
        XCTAssertEqual(story.mood, .calling)
    }

    func testEveryChangeOfPlace() throws {
        let cases: [(String, String, HiveStory.Place?, HiveStory.Passage?)] = [
            ("idle", "working", .home, .leaves), ("done", "working", .home, .leaves), ("idle", "blocked", .home, .leaves),
            ("working", "idle", .out, .comesHome), ("working", "done", .out, .comesHome), ("blocked", "idle", .atQueen, .comesHome),
            ("working", "blocked", .out, nil), ("blocked", "working", .atQueen, nil),
            ("idle", "done", nil, nil), ("done", "idle", nil, nil), ("working", "working", nil, nil), ("blocked", "blocked", nil, nil),
        ]
        for (before, after, from, passage) in cases {
            let worker = try XCTUnwrap(try story(before, after).workers.first)
            XCTAssertEqual(worker.from, from, "\(before) -> \(after)")
            XCTAssertEqual(worker.since, from == nil ? nil : t0 + 3, "\(before) -> \(after)")
            XCTAssertEqual(worker.passage, passage, "\(before) -> \(after)")
        }
    }

    func testAFlightKeepsItsStartWhileTheStateStays() throws {
        let worker = try XCTUnwrap(try story("idle", "working", "working", "working").workers.first)
        XCTAssertEqual(worker.from, .home)
        XCTAssertEqual(worker.since, t0 + 3)
    }

    func testOnlyDoneBringsHoney() throws {
        XCTAssertTrue(try story("working", "done").workers[0].honey)
        XCTAssertFalse(try story("working", "idle").workers[0].honey)
        XCTAssertFalse(try story("done", "working").workers[0].honey)
    }

    func testAPauseStartsAfresh() throws {
        for (gap, moves) in [(HiveStory.pause, true), (HiveStory.pause + 1, false), (3600, false), (-5, false)] {
            var story = HiveStory()
            story.read([try reading([("%1", "idle")])], at: t0)
            story.read([try reading([("%1", "blocked")])], at: t0 + gap)
            XCTAssertEqual(story.workers[0].place, .atQueen)
            XCTAssertEqual(story.workers[0].from != nil, moves, "gap \(gap)")
            XCTAssertEqual(story.beat != nil, moves, "gap \(gap)")
        }
    }

    func testUnknownIsNotAChangeAndHidesHerFromTheSecondReadingOn() throws {
        let once = try story("idle", "working", "unknown")
        XCTAssertEqual(once.workers, try story("idle", "working").workers, "one reading: she stays, also in mid-flight")
        XCTAssertEqual(once.tally.working, 1)
        XCTAssertTrue(try story("working", "unknown", "unknown").workers.isEmpty)
        XCTAssertTrue(try story("working", "unknown", "unknown", "unknown").workers.isEmpty)
        XCTAssertTrue(try story("unknown").workers.isEmpty, "never seen in a known state")
        for doubt in [["unknown"], ["unknown", "unknown"]] {
            func run(_ last: String) throws -> HiveStory {
                var story = HiveStory()
                for (n, state) in (["working"] + doubt + [last]).enumerated() {
                    story.read([try reading([("%1", state)])], at: t0 + Double(n) * 3)
                }
                return story
            }
            XCTAssertNil(try run("working").workers[0].from)
            XCTAssertEqual(try run("done").workers[0].from, .out)
            XCTAssertEqual(try run("done").beat?.kind, .honey)
        }
    }

    /// One who has stopped at an error stands at the queen too. The computer calls her unknown, with this one reason.
    func testATurnThatFailedCallsOnceAndIsNoDoubt() throws {
        func run(_ states: String...) throws -> HiveStory {
            var story = HiveStory()
            for (n, state) in states.enumerated() {
                let row = state == "failed" ? #""unknown","detail":"last_turn_failed""# : "\"\(state)\""
                let json = #"{"session":"main","id":"$main","panes":[{"id":"%1","name":"a","window":"0 w","agent":"claude","state":\#(row)}]}"#
                story.read([try JSONDecoder().decode(SessionGroup.self, from: Data(json.utf8))], at: t0 + Double(n) * 3)
            }
            return story
        }
        let fell = try run("working", "failed")
        XCTAssertEqual([fell.workers.first?.place], [.atQueen])
        XCTAssertEqual([fell.beat?.kind], [.needsYou])
        XCTAssertEqual([fell.tally.waiting, fell.tally.unclear], [1, 0])
        XCTAssertEqual(fell.mood, .calling)
        XCTAssertEqual(try run("working", "failed", "failed", "failed").beat?.count, 1, "she stays, and is not called again")
        XCTAssertEqual(try run("working", "blocked", "failed").beat?.count, 1, "from a question to an error is one call")
        XCTAssertEqual(try run("working", "failed", "working", "done").beat?.kind, .honey)
        XCTAssertNil(try run("failed", "failed").beat, "whoever stood so before the app came is no news")
    }

    func testAnAgentThatStillWaitsAfterUnknownIsNotFeltAgain() throws {
        XCTAssertEqual(try story("working", "blocked", "unknown", "blocked").beat?.count, 1)
        XCTAssertEqual(try story("working", "blocked", "unknown", "unknown", "blocked").beat?.count, 1)
    }

    func testAnUnreadableSessionKeepsNamesAndMemory() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "working")], name: "planner")], at: t0)
        story.read([try reading([], unavailable: true)], at: t0 + 3)
        XCTAssertEqual(story.workers.map(\.name), ["planner"])
        // Out of sight, then the session cannot be read, then she is done: still one real change.
        story.read([try reading([("%1", "unknown")])], at: t0 + 6)
        story.read([try reading([("%1", "unknown")])], at: t0 + 9)
        XCTAssertTrue(story.workers.isEmpty)
        story.read([try reading([], unavailable: true)], at: t0 + 12)
        XCTAssertTrue(story.workers.isEmpty, "she does not come back because the session went away")
        story.read([try reading([("%1", "unknown")])], at: t0 + 15)
        XCTAssertTrue(story.workers.isEmpty, "nor for one reading after that")
        story.read([try reading([("%1", "done")], name: "planner")], at: t0 + 18)
        XCTAssertEqual(story.workers[0].from, .out)
    }

    func testANewNameIsTakenAtOnceAndMovesNobody() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "working")], name: "planner")], at: t0)
        story.read([try reading([("%1", "working")], name: "builder")], at: t0 + 3)
        XCTAssertEqual(story.workers[0].name, "builder")
        XCTAssertNil(story.workers[0].from)
        // An automatic name gives way to the window's, as on every other screen.
        story.read([try reading([("%1", "working")], name: "claude %1")], at: t0 + 6)
        XCTAssertEqual(story.workers[0].name, "w")
    }

    func testTheSamePaneTwiceInOneReadingIsOneWorker() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "idle"), ("%1", "idle")])], at: t0)
        XCTAssertEqual(story.workers.count, 1)
        XCTAssertEqual(story.tally.resting, 1)
    }

    func testDownIsGoneAndComesBackWithoutAFlight() throws {
        XCTAssertTrue(try story("working", "down").workers.isEmpty)
        XCTAssertNil(try story("working", "down", "idle").workers[0].from)
    }

    func testWindowsWithoutAnAgentAreNoWorkers() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "-"), ("%2", "idle")])], at: t0)
        XCTAssertEqual(story.workers.map(\.pane), ["%2"])
    }

    func testANewAgentAppearsInPlace() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "idle")])], at: t0)
        story.read([try reading([("%1", "idle"), ("%2", "done")])], at: t0 + 3)
        XCTAssertNil(story.workers[1].from)
        XCTAssertNil(story.beat, "a new agent that is already done did not bring anything")
        story.read([try reading([("%1", "idle"), ("%2", "done"), ("%3", "blocked")])], at: t0 + 6)
        XCTAssertNil(story.workers[2].from)
        XCTAssertEqual(story.beat?.kind, .needsYou, "a new agent that waits still needs the person")
    }

    func testASessionThatCannotBeReadKeepsItsWorkers() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "blocked")]), try reading([("%2", "idle")], session: "other")], at: t0)
        story.read([try reading([], unavailable: true), try reading([("%2", "working")], session: "other")], at: t0 + 3)
        XCTAssertEqual(story.workers.map(\.place), [.atQueen, .out])
        XCTAssertEqual(story.mood, .calling)
        story.read([try reading([("%1", "working")]), try reading([("%2", "working")], session: "other")], at: t0 + 6)
        XCTAssertEqual(story.workers[0].from, .atQueen)
    }

    func testAClosedPaneAndAClosedSessionLeaveNobodyBehind() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "blocked"), ("%2", "idle")])], at: t0)
        story.read([try reading([("%2", "idle")])], at: t0 + 3)
        XCTAssertEqual(story.workers.map(\.pane), ["%2"])
        XCTAssertEqual(story.mood, .calm)
        story.read([], at: t0 + 6)
        XCTAssertTrue(story.workers.isEmpty)
        XCTAssertEqual(story.tally, HiveStory.Tally())
    }

    /// Seen on a phone: "The hive is empty", and her cell stood right under it.
    /// Found by a reader: with the computer silent, the one agent who waits for the person was 'no agents'.
    func testWhoeverWaitsIsSaidFirstWhenTheComputerIsSilent() throws {
        func tally(_ states: String...) throws -> HiveStory.Tally {
            var story = HiveStory()
            story.read([try reading(states.enumerated().map { ("%\($0.offset)", $0.element) })], at: t0)
            return story.tally
        }
        XCTAssertEqual(try tally("blocked").parts(outOfReach: true), [.waiting(1)])
        XCTAssertEqual(try tally("working", "blocked", "working").parts(outOfReach: true), [.waiting(1), .working(2)])
        XCTAssertEqual(try tally("working", "blocked", "working").parts(outOfReach: false), [.working(2)], "the headline says who waits")
        XCTAssertEqual(try tally("blocked").parts(outOfReach: false), [])
        XCTAssertEqual(try tally("down", "unknown").parts(outOfReach: true), [.unclear(1), .down(1)])
        XCTAssertEqual(try tally("idle", "done", "down").parts(outOfReach: true), [.resting(1), .done(1)])
        XCTAssertEqual(HiveStory.Tally().parts(outOfReach: true), [])
    }

    func testAnEmptyReadingIsAReading() throws {
        var story = HiveStory()
        XCTAssertFalse(story.hasReading)
        story.read([], at: t0)
        XCTAssertTrue(story.hasReading)
        story.lostTheMac()
        XCTAssertTrue(story.hasReading, "what was read is old then, and not unknown")
        XCTAssertEqual(story.mood, .asleep)
    }

    func testAnAgentWhoseStateNobodyKnowsIsNotNobody() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "unknown"), ("%2", "down"), ("%3", "-")]), try reading([("%4", "idle")], session: "other")], at: t0)
        XCTAssertEqual([story.tally.unclear, story.tally.down, story.tally.resting, story.tally.unread], [1, 1, 1, 0], "down is a known state, and a window without an agent is not counted")
        story.read([try reading([], unavailable: true), try reading([("%4", "unknown")], session: "other")], at: t0 + 3)
        XCTAssertEqual([story.tally.unclear, story.tally.down, story.tally.resting, story.tally.unread], [1, 1, 1, 1], "a session that cannot be read keeps hers; one who was known has her bee")
        story.read([try reading([("%1", "working")])], at: t0 + 6)
        XCTAssertEqual([story.tally.unclear, story.tally.down, story.tally.working], [0, 0, 1])
        story.read([], at: t0 + 9)
        XCTAssertEqual(story.tally, HiveStory.Tally())
        var fresh = HiveStory()
        fresh.read([try reading([], unavailable: true)], at: t0)
        XCTAssertNotEqual(fresh.tally, HiveStory.Tally(), "nobody knows whether that one is empty")
    }

    func testTheSamePaneIdInTwoSessionsIsTwoWorkers() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "idle")]), try reading([("%1", "working")], session: "other")], at: t0)
        XCTAssertEqual(Set(story.workers.map(\.id)).count, 2)
    }

    func testTheQueenSleepsWhileTheMacIsAway() throws {
        var story = try story("idle", "working")
        story.lostTheMac()
        XCTAssertEqual(story.mood, .asleep)
        XCTAssertEqual(story.workers[0].place, .out)
        XCTAssertNil(story.workers[0].from, "nobody is still on her way")
        story.read([try reading([("%1", "working")])], at: t0 + 9)
        XCTAssertEqual(story.mood, .calm)
        XCTAssertNil(story.workers[0].from)
    }

    func testOneBeatPerReadingAndNeedsYouWins() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "working"), ("%2", "working"), ("%3", "working")])], at: t0)
        story.read([try reading([("%1", "done"), ("%2", "blocked"), ("%3", "idle")])], at: t0 + 3)
        XCTAssertEqual(story.beat, HiveStory.Beat(kind: .needsYou, count: 1, pane: "%2"))
        story.read([try reading([("%1", "done"), ("%2", "blocked"), ("%3", "idle")])], at: t0 + 6)
        XCTAssertEqual(story.beat?.count, 1, "nothing new, nothing to feel")
        story.read([try reading([("%1", "done"), ("%2", "blocked"), ("%3", "blocked")])], at: t0 + 9)
        XCTAssertEqual(story.beat, HiveStory.Beat(kind: .needsYou, count: 2, pane: "%3"))
        XCTAssertNil(try self.story("idle", "working", "idle").beat, "coming and going without news is not felt")
    }

    func testTheBeatKnowsWhoHasFinished() throws {
        var story = HiveStory()
        func read(_ ada: String, _ lodos: String, _ at: Double) throws {
            story.read([try reading([("%1", ada)], session: "one", name: "ada"), try reading([("%1", lodos)], session: "two", name: "lodos")], at: t0 + at)
        }
        try read("working", "working", 0)
        try read("done", "done", 3)
        XCTAssertEqual(story.beat, HiveStory.Beat(kind: .honey, count: 1, who: ["ada", "lodos"], pane: "%1"))
        try read("done", "working", 6)
        try read("done", "done", 9)
        XCTAssertEqual(story.beat?.who, ["lodos"], "who was done before has not finished again")
        try read("working", "done", 12)
        try read("done", "blocked", 15)
        XCTAssertEqual(story.beat, HiveStory.Beat(kind: .needsYou, count: 3, pane: "%1"), "a call names nobody here")
    }

    func testTheTallyCountsStates() throws {
        var story = HiveStory()
        story.read([try reading([("%1", "working"), ("%2", "working"), ("%3", "idle"), ("%4", "done"), ("%5", "blocked"), ("%6", "down"), ("%7", "-")])], at: t0)
        XCTAssertEqual([story.tally.working, story.tally.resting, story.tally.done, story.tally.waiting], [2, 1, 1, 1])
    }
}
