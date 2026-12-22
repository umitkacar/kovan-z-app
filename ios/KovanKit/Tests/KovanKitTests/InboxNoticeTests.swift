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

    func testCompleteNonemptyReportNeedsNoNotice() throws {
        XCTAssertNil(try inbox(#"{"complete":true,"items":[{"id":"%2"}]}"#).notice)
    }
}
