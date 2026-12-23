import KovanKit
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
}
