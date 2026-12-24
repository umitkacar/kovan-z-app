@testable import KovanKit
import XCTest

final class AppGateTests: XCTestCase {
    /// The app was started on a locked phone: it does not know yet that it may type, so it must not look like a phone without a door.
    func testWhatIsNotReadYetIsClosed() {
        XCTAssertTrue(AppGate.isClosed(nil, isRead: false, isNeeded: false))
        XCTAssertTrue(AppGate.isClosed(nil, isRead: true, isNeeded: true), "read now, and the door does not hang yet")
        XCTAssertFalse(AppGate.isClosed(nil, isRead: true, isNeeded: false))
        var gate = AppGate(isNeeded: true)
        XCTAssertTrue(AppGate.isClosed(gate, isRead: true, isNeeded: true))
        gate.answer(gate.ask(byItself: true)!, isOwner: true)
        XCTAssertFalse(AppGate.isClosed(gate, isRead: true, isNeeded: true))
    }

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

    func testWhatStandsOverTheApp() {
        func now(closed: Bool = false, front: Bool = true, film: Bool = false) -> AppCover { .now(isClosed: closed, isFront: front, isFilm: film) }
        XCTAssertEqual([now(), now(front: false)], [.none, .cover], "nobody reads the app in the app switcher, with a door or without one")
        XCTAssertEqual([now(closed: true), now(closed: true, front: false)], [.door, .door], "the question for the owner takes the front for a moment")
        XCTAssertEqual([now(closed: true, film: true), now(front: false, film: true)], [.none, .none], "the film shows nothing of anybody")
    }
}
