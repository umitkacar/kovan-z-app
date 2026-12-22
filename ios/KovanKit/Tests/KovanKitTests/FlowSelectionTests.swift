import KovanKit
import XCTest

final class FlowSelectionTests: XCTestCase {
    private func report(_ name: String) throws -> FlowReport {
        try JSONDecoder().decode(FlowReport.self, from: JSONEncoder().encode(["project": name]))
    }

    func testChangingProjectsBeforeAnOfflineReadClearsTheOldReport() throws {
        var view = FlowSelection()
        let first = view.begin("one")
        XCTAssertTrue(view.receive(try report("one"), id: first, selected: "one"))
        _ = view.begin("two")
        XCTAssertNil(view.report)
        XCTAssertFalse(view.isCurrent(first, selected: "two"))
    }

    func testLateCompletionCannotReplaceOrClearNewProject() throws {
        var view = FlowSelection()
        let first = view.begin("one")
        let second = view.begin("two")
        XCTAssertTrue(view.receive(try report("two"), id: second, selected: "two"))
        XCTAssertFalse(view.receive(try report("one"), id: first, selected: "two"))
        XCTAssertFalse(view.receive(nil, id: first, selected: "two"))
        XCTAssertEqual(view.report?.project, "two")
    }

    func testSameProjectKeepsLastGoodReadingButOnlyLatestRequestCanSettle() throws {
        var view = FlowSelection()
        let first = view.begin("one")
        view.receive(try report("one"), id: first, selected: "one")
        let poll = view.begin("one")
        let pull = view.begin("one")
        XCTAssertEqual(view.report?.project, "one")
        XCTAssertFalse(view.isCurrent(poll, selected: "one"))
        XCTAssertTrue(view.receive(nil, id: pull, selected: "one"))
        XCTAssertNil(view.report)
    }

    func testLateNotFoundBeforeNewSelectionStartsItsRead() throws {
        var view = FlowSelection()
        let initial = view.begin("one")
        XCTAssertTrue(view.receive(try report("one"), id: initial, selected: "one"))
        let poll = view.begin("one")
        XCTAssertFalse(view.receive(nil, id: poll, selected: "two"))
        XCTAssertEqual(view.report?.project, "one")
    }

    func testRejectWrongProjectAndSelectionChangeBeforeTaskRestarts() throws {
        var view = FlowSelection()
        let id = view.begin("one")
        XCTAssertFalse(view.receive(try report("two"), id: id, selected: "one"))
        XCTAssertFalse(view.receive(try report("one"), id: id, selected: "two"))
        XCTAssertNil(view.report)
    }
}
