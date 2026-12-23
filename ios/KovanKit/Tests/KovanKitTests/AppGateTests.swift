@testable import KovanKit
import XCTest

final class AppGateTests: XCTestCase {
    func testAPhoneThatOnlyWatchesHasNoDoor() {
        var gate = AppGate(isNeeded: false)
        XCTAssertTrue(gate.isOpen)
        XCTAssertNil(gate.ask(byItself: true))
        gate.leave(isNeeded: false)
        XCTAssertTrue(gate.isOpen)
    }

    func testItOpensForTheOwnerAndClosesBehindTheApp() throws {
        var gate = AppGate(isNeeded: true)
        XCTAssertFalse(gate.isOpen)
        let id = try XCTUnwrap(gate.ask(byItself: true))
        XCTAssertTrue(gate.isAsking)
        XCTAssertTrue(gate.answer(id, isOwner: true))
        XCTAssertTrue(gate.isOpen)
        XCTAssertFalse(gate.isAsking)
        gate.leave(isNeeded: true)
        XCTAssertFalse(gate.isOpen)
        XCTAssertNotNil(gate.ask(byItself: true), "and asks again by itself")
    }

    func testAfterANoOnlyThePersonAsksAgain() throws {
        var gate = AppGate(isNeeded: true)
        XCTAssertFalse(gate.answer(try XCTUnwrap(gate.ask(byItself: true)), isOwner: false))
        XCTAssertFalse(gate.isOpen)
        XCTAssertNil(gate.ask(byItself: true), "the question does not come back for ever")
        XCTAssertTrue(gate.answer(try XCTUnwrap(gate.ask(byItself: false)), isOwner: true))
    }

    func testALateYesOpensNothing() throws {
        var gate = AppGate(isNeeded: true)
        let old = try XCTUnwrap(gate.ask(byItself: true))
        gate.leave(isNeeded: true)
        XCTAssertFalse(gate.answer(old, isOwner: true))
        XCTAssertFalse(gate.isOpen)
        let new = try XCTUnwrap(gate.ask(byItself: true))
        XCTAssertFalse(gate.answer(old, isOwner: true), "also not while another question stands")
        XCTAssertTrue(gate.answer(new, isOwner: true))
        XCTAssertFalse(gate.answer(new, isOwner: false), "an answer counts once")
        XCTAssertTrue(gate.isOpen)
    }

    func testOneQuestionAtATime() {
        var gate = AppGate(isNeeded: true)
        XCTAssertNotNil(gate.ask(byItself: true))
        XCTAssertNil(gate.ask(byItself: false))
    }

    func testTheDoorCanBeTakenAway() throws {
        var gate = AppGate(isNeeded: true)
        let id = try XCTUnwrap(gate.ask(byItself: true))
        gate.remove()
        XCTAssertTrue(gate.isOpen)
        XCTAssertFalse(gate.answer(id, isOwner: false))
        XCTAssertTrue(gate.isOpen, "an answer to the old question closes nothing")
    }
}
