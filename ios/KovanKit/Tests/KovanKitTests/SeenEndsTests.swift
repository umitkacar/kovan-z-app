@testable import KovanKit
import XCTest

final class SeenEndsTests: XCTestCase {
    private func pane(_ id: String, _ state: PaneState = .done, at: Int64? = 100, process: String? = "1.1") -> Pane {
        Pane(id: id, name: id, agent: "codex", state: state, reach: AgentReach(agent: AgentID(pin: "p" + id, process: process), talk: false, doneMS: at))
    }
    private func hive(_ panes: Pane...) -> [SessionGroup] { [SessionGroup(session: "work", panes: panes)] }
    private func inbox(_ items: String) throws -> InboxReport {
        try JSONDecoder().decode(InboxReport.self, from: Data(#"{"complete":true,"captured_ms":5100,"errors":[],"items":[\#(items)]}"#.utf8))
    }
    private func item(_ id: String, _ state: String = "done", _ more: String = "") -> String {
        #"{"id":"\#(id)","session":"work","kind":"pane","state":"\#(state)"\#(more)}"#
    }

    func testAnEndThatWasSeenIsNoNewsAndTheNextOneIs() throws {
        let report = try inbox([item("%1"), item("%2")].joined(separator: ","))
        var seen = SeenEnds()
        let before = hive(pane("%1"), pane("%2"))
        XCTAssertEqual(report.news(in: before, seen: seen).map(\.id), ["%1", "%2"])
        XCTAssertTrue(seen.mark([pane("%1")], among: before))
        XCTAssertFalse(seen.mark([pane("%1")], among: before), "nothing new to keep")
        XCTAssertEqual(report.news(in: before, seen: seen).map(\.id), ["%2"])
        // The phone was away while she worked and finished again: only the time tells it.
        XCTAssertEqual(report.news(in: hive(pane("%1", at: 200), pane("%2")), seen: seen).map(\.id), ["%1", "%2"])
        // Another program in the same pane.
        XCTAssertEqual(report.news(in: hive(pane("%1", process: "2.2"), pane("%2")), seen: seen).map(\.id), ["%1", "%2"])
    }

    func testTheDotGoesWithTheEndThatWasSeen() {
        func done(_ at: Int64) -> Pane {
            Pane(id: "%1", name: "%1", agent: "codex", state: .done, attention: true, reach: AgentReach(agent: AgentID(pin: "p", process: "1.1"), talk: false, doneMS: at))
        }
        var seen = SeenEnds()
        XCTAssertTrue(seen.look(done(100)).unseen)
        _ = seen.mark([done(100)], among: hive(done(100)))
        XCTAssertFalse(seen.look(done(100)).unseen, "seen in the Inbox is seen in the hive")
        XCTAssertEqual(seen.look(done(100)).word, "done")
        XCTAssertTrue(seen.look(done(200)).unseen, "the next end is another one")
    }

    func testWhoeverWaitsIsNeverHidden() throws {
        let report = try inbox([item("%1", "blocked"), item("%2", "done", #","needs_review":true"#), item("%3", "turn failed")].joined(separator: ","))
        var seen = SeenEnds()
        let hive = hive(pane("%1"), pane("%2"), pane("%3"))
        for id in ["%1", "%2", "%3"] { _ = seen.mark([pane(id)], among: hive) }
        XCTAssertEqual(report.waiting, 3)
        XCTAssertEqual(report.news(in: hive, seen: seen).count, 0, "they stand above the news")
        XCTAssertEqual(report.items.filter(\.isWaiting).count, 3)
    }

    func testAllOfTheListAtOnce() throws {
        let there = hive(pane("%1"), pane("%2"), pane("%3", at: nil), pane("%4", .working))
        var seen = SeenEnds()
        XCTAssertTrue(seen.mark(there[0].panes, among: there))
        XCTAssertEqual(there[0].panes.map(seen.holds), [true, true, false, false])
        XCTAssertFalse(seen.mark(there[0].panes, among: there))
        XCTAssertFalse(seen.mark([], among: there))
        XCTAssertTrue(seen.mark([pane("%1", at: 300), pane("%2")], among: there), "one of them has ended anew")
    }

    func testATapTooManyIsTakenBackAndNothingElse() throws {
        let report = try inbox([item("%1"), item("%2"), item("%3")].joined(separator: ","))
        let there = hive(pane("%1"), pane("%2"), pane("%3"))
        var seen = SeenEnds()
        _ = seen.mark([pane("%3")], among: there)
        _ = seen.mark([pane("%1"), pane("%2")], among: there)
        // One of them has ended once more meanwhile, and that end was seen as well.
        _ = seen.mark([pane("%2", at: 200)], among: there)
        XCTAssertTrue(seen.unmark([pane("%1"), pane("%2")]))
        XCTAssertEqual(report.news(in: hive(pane("%1"), pane("%2", at: 200), pane("%3")), seen: seen).map(\.id), ["%1"])
        XCTAssertFalse(seen.unmark([pane("%1")]), "it is news already")
    }

    /// An older host, a program without a record, an agent whose process is not certain, one that works.
    func testWithoutATimeNothingIsMarkedAndTheRowStays() throws {
        let report = try inbox(item("%1"))
        for other in [pane("%1", at: nil), pane("%1", process: nil), pane("%1", .working)] {
            var seen = SeenEnds()
            XCTAssertFalse(SeenEnds.canMark(other))
            XCTAssertFalse(seen.mark([other], among: hive(other)))
            XCTAssertEqual(report.news(in: hive(other), seen: seen).map(\.id), ["%1"])
        }
        XCTAssertEqual(report.news(in: [], seen: SeenEnds()).map(\.id), ["%1"], "the list of the agents did not come")
    }

    func testOnlyAnEndLeavesTheNews() throws {
        let report = try inbox([item("%1", "down"), item("%2", "unsent input"), item("%3", "a word of tomorrow")].joined(separator: ","))
        var seen = SeenEnds()
        let there = hive(pane("%1", .down), pane("%2", .idle), pane("%3", .unknown))
        for one in there[0].panes { _ = seen.mark([one], among: there) }
        XCTAssertEqual(report.news(in: there, seen: seen).map(\.id), ["%1", "%2", "%3"])
    }

    func testItIsKeptForEachComputerAndGoesWithIt() throws {
        let name = "seen-ends-\(UUID().uuidString)", defaults = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        var seen = SeenEnds()
        XCTAssertTrue(seen.mark([pane("%1")], among: hive(pane("%1"))))
        seen.save(for: "aa", in: defaults)
        XCTAssertTrue(SeenEnds.load(of: "aa", from: defaults).holds(pane("%1")))
        XCTAssertFalse(SeenEnds.load(of: "bb", from: defaults).holds(pane("%1")))
        // Who is gone leaves the book with the next mark.
        XCTAssertTrue(seen.mark([pane("%2")], among: hive(pane("%2"))))
        XCTAssertFalse(seen.holds(pane("%1")))
        XCTAssertTrue(seen.holds(pane("%2")))
    }

    func testHowLongAgoIsByTheComputersOwnClock() throws {
        let report = try inbox([item("%1"), item("%2", "idle")].joined(separator: ","))
        let there = hive(pane("%1"), pane("%2", .idle))
        XCTAssertEqual(report.items.map { report.sinceDone($0, in: there) }, [5000, nil])
        XCTAssertNil(report.sinceDone(report.items[0], in: hive(pane("%1", at: 9000))), "never a time to come")
    }

    func testTheComputerSaysIt() throws {
        func read(_ more: String) throws -> Int64? {
            try JSONDecoder().decode(AgentReach.self, from: Data(#"{"pin":"1","process":"2.3","talk":false\#(more)}"#.utf8)).doneMS
        }
        XCTAssertEqual(try read(#","done_ms":1797800362651"#), 1_797_800_362_651)
        for other in ["", #","done_ms":null"#, #","done_ms":"soon""#] { XCTAssertNil(try read(other)) }
    }
}
