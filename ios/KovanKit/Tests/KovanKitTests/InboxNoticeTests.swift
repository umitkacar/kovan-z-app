@testable import KovanKit
import XCTest

final class InboxNoticeTests: XCTestCase {
    private func inbox(_ json: String) throws -> InboxReport {
        try JSONDecoder().decode(InboxReport.self, from: Data(json.utf8))
    }

    func testCompleteEmptyInboxCanSayNothingNeedsAttention() throws {
        XCTAssertEqual(try inbox(#"{"complete":true,"items":[],"errors":[]}"#).notice, .empty)
    }

    func testIncompleteEmptyInboxCannotGiveAnAllClear() throws {
        for document in [
            #"{"complete":false,"items":[],"errors":["Pending handoffs unavailable."]}"#,
            #"{"complete":false,"items":[],"errors":[]}"#,
            #"{"items":[]}"#,
            #"{"complete":true,"items":[],"errors":["Read failed"]}"#,
        ] {
            XCTAssertEqual(try inbox(document).notice, .incomplete)
        }
    }

    func testPartialResultsKeepAvailablePanes() throws {
        let report = try inbox(#"{"complete":false,"items":[{"id":"%1","state":"blocked"}]}"#)
        XCTAssertEqual(report.notice, .incomplete)
        XCTAssertEqual(report.items.map(\.id), ["%1"])
    }

    func testTheNumberOnTheTabCountsOnlyWhatWaitsForThePerson() throws {
        let report = try inbox(#"""
        {"complete":true,"items":[{"id":"%1","kind":"pane","state":"blocked"},{"id":"%2","kind":"pane","state":"done"},
         {"id":"%3","kind":"pane","state":"done"},{"id":"%4","kind":"pane","state":"done","needs_review":true},
         {"id":"h1","kind":"handoff","state":"pending"}]}
        """#)
        XCTAssertEqual(report.items.count, 5)
        XCTAssertEqual(report.waiting, 3)
        XCTAssertEqual(try inbox(#"{"complete":true,"items":[{"id":"%2","kind":"pane","state":"done"}]}"#).waiting, 0)
    }

    /// Every state of KOVAN's table (docs/json-api.md, "inbox --json"), and one that no table has yet.
    func testEveryStateOfTheContractHasItsPlaceAndItsBee() throws {
        let report = try inbox(#"""
        {"complete":true,"items":[{"id":"%1","kind":"pane","state":"blocked"},{"id":"%2","kind":"pane","state":"down"},
         {"id":"h1","kind":"handoff","state":"pending"},{"id":"h2","kind":"handoff","state":"assigning","needs_review":true},
         {"id":"h3","kind":"handoff","state":"expired","needs_review":true},{"id":"h4","kind":"handoff","state":"orphaned","needs_review":true},
         {"id":"%3","kind":"pane","state":"done"},{"id":"%4","kind":"pane","state":"turn failed"},
         {"id":"%5","kind":"pane","state":"unsent input"},{"id":"%6","kind":"pane","state":"a word of tomorrow"}]}
        """#)
        XCTAssertEqual(report.items.filter(\.isWaiting).map(\.id), ["%1", "h1", "h2", "h3", "h4", "%4"])
        XCTAssertEqual(report.waiting, 6)
        let bees = Dictionary(uniqueKeysWithValues: report.items.filter { $0.kind == "pane" }.map { ($0.id, $0.look.bee) })
        XCTAssertEqual(bees, ["%1": .calling, "%2": .none, "%3": .landed, "%4": .calling, "%5": .resting, "%6": .none])
    }

    func testCompleteNonemptyReportNeedsNoNotice() throws {
        XCTAssertNil(try inbox(#"{"complete":true,"items":[{"id":"%2"}]}"#).notice)
    }

    func testWhatWaitsHasWaitedLongerWhenNothingIsNew() throws {
        let report = try inbox(#"""
        {"complete":true,"captured_ms":5000,"items":[{"id":"h1","kind":"handoff","session":"work","state":"pending","age_ms":60000,"from":"ada","needs_review":true},
         {"id":"%2","kind":"pane","session":"work","state":"done"}]}
        """#)
        let later = report.still(at: 65_000)
        XCTAssertEqual(later.items.map(\.ageMS), [120_000, nil])
        XCTAssertEqual([later.items[0].from, later.items[0].state], ["ada", "pending"])
        XCTAssertEqual([later.items[0].needsReview, later.complete], [true, true])
        XCTAssertEqual(later.capturedMS, 65_000)
        XCTAssertEqual(later.still(at: 70_000).items.first?.ageMS, 125_000)
        XCTAssertEqual(report.still(at: 4_000).capturedMS, 5000, "a clock that has gone back makes nobody younger")
    }

    /// Nobody stands there twice, and nobody who asks is missing.
    func testWhoeverHasAQuestionIsInTheInboxOnce() throws {
        func pane(_ id: String, _ state: PaneState, asks: Bool, typed: Bool = true) -> Pane {
            Pane(id: id, name: "n" + id, agent: "claude", state: state, task: "t" + id,
                 reach: typed ? AgentReach(agent: AgentID(pin: "p" + id, process: "1.1"), talk: true, asks: asks) : nil)
        }
        let report = try inbox(#"""
        {"complete":true,"captured_ms":5,"working":3,"items":[{"id":"%1","kind":"pane","session":"work","state":"blocked","age_ms":9000},
         {"id":"%2","kind":"pane","session":"work","state":"done"},{"id":"%2","kind":"pane","session":"other","state":"done"},{"id":"h1","kind":"handoff","session":"work","state":"pending"}]}
        """#)
        let hive = [SessionGroup(session: "work", panes: [pane("%1", .blocked, asks: true), pane("%2", .done, asks: true), pane("%3", .working, asks: true), pane("%4", .working, asks: false)]),
                    SessionGroup(session: "other", panes: [pane("%2", .done, asks: false)])]
        let now = report.calling(in: hive)
        XCTAssertEqual(now.items.map { "\($0.session) \($0.id) \($0.state)" }, ["work %1 blocked", "other %2 done", "work h1 pending", "work %2 blocked", "work %3 blocked"])
        XCTAssertEqual(now.waiting, 4)
        XCTAssertEqual(now.items.first?.ageMS, 9000, "KOVAN's own row stays as it is")
        XCTAssertEqual(now.news(in: hive, seen: SeenEnds()).map(\.session), ["other"])
        XCTAssertEqual([now.capturedMS, Int64(now.working)], [5, 3])
        let empty = try inbox(#"{"complete":true,"items":[]}"#)
        XCTAssertEqual(empty.notice, .empty)
        XCTAssertNil(empty.calling(in: hive).notice, "no all-clear while somebody asks")
        XCTAssertEqual(empty.calling(in: [SessionGroup(session: "work", panes: [pane("%4", .working, asks: false), pane("%5", .working, asks: true, typed: false)])]).notice, .empty,
                       "a computer that only shows brings no question")
        XCTAssertEqual(try inbox(#"{"complete":false,"items":[]}"#).calling(in: hive).notice, .incomplete)
        let fell = [SessionGroup(session: "work", panes: [Pane(id: "%1", name: "a", agent: "claude", state: .unknown, detail: "last_turn_failed")])]
        XCTAssertEqual(empty.calling(in: fell).items.map(\.state), ["turn failed"])
        let told = try inbox(#"{"complete":true,"items":[{"id":"%1","kind":"pane","session":"work","state":"turn failed","age_ms":7}]}"#)
        XCTAssertEqual(told.calling(in: fell).items.map(\.ageMS), [7], "KOVAN has her already")
        let both = [SessionGroup(session: "work", panes: [Pane(id: "%1", name: "a", agent: "claude", state: .unknown, detail: "last_turn_failed",
                                                               reach: AgentReach(agent: AgentID(pin: "p", process: "1.1"), talk: true, asks: true))])]
        XCTAssertEqual(told.calling(in: both).items.map(\.state), ["blocked"], "her question comes first, and she stands there once")
    }

    /// The computer closes nobody over words that somebody has begun, so the phone says it before the tap.
    func testWordsThatNobodyHasSentAreFoundInHerPaneAlone() throws {
        let report = try JSONDecoder().decode(InboxReport.self, from: Data(#"""
        {"complete":true,"errors":[],"items":[{"id":"%1","kind":"pane","session":"a","state":"unsent input"},{"id":"%2","kind":"pane","session":"a","state":"idle"},
         {"id":"%3","kind":"message","session":"a","state":"unsent input"}]}
        """#.utf8))
        XCTAssertTrue(report.hasUnsentWords(in: "%1", of: "a"))
        for (pane, session) in [("%1", "b"), ("%2", "a"), ("%3", "a"), ("%4", "a")] { XCTAssertFalse(report.hasUnsentWords(in: pane, of: session), pane) }
    }
}
