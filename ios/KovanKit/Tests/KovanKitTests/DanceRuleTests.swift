import XCTest
@testable import KovanKit

final class DanceRuleTests: XCTestCase {
    private let t0 = Date(timeIntervalSince1970: 1_000_000)
    private let done = HiveStory.Beat(kind: .honey, count: 1, who: ["a"])

    func testAFinishedAgentIsDancedForAndACallIsNot() {
        var rule = DanceRule()
        XCTAssertFalse(rule.starts(HiveStory.Beat(kind: .needsYou, count: 1), waiting: 1, busy: false, at: t0))
        XCTAssertTrue(rule.starts(done, waiting: 0, busy: false, at: t0))
    }

    func testNobodyDancesOverAQuestionOrOverThePersonsWork() {
        var rule = DanceRule()
        XCTAssertFalse(rule.starts(done, waiting: 1, busy: false, at: t0))
        XCTAssertFalse(rule.starts(done, waiting: 0, busy: true, at: t0))
        XCTAssertTrue(rule.starts(done, waiting: 0, busy: false, at: t0 + 1), "a dance that was not danced does not count")
    }

    func testManyFlightsAreOneBuzz() {
        var rule = BuzzRule()
        XCTAssertEqual([0, 3, 5.9, 6, 9, 12].map { rule.sounds(at: t0 + $0) }, [true, false, false, true, false, true])
    }

    func testAQuestionEndsARunningDance() {
        XCTAssertTrue(DanceRule.isFree(waiting: 0, busy: false))
        XCTAssertFalse(DanceRule.isFree(waiting: 1, busy: false))
        XCTAssertFalse(DanceRule.isFree(waiting: 0, busy: true), "the person begins to type")
    }

    func testOneDanceForAllThatFinishCloseTogether() {
        var rule = DanceRule()
        XCTAssertTrue(rule.starts(done, waiting: 0, busy: false, at: t0))
        XCTAssertFalse(rule.starts(done, waiting: 0, busy: false, at: t0 + 3))
        XCTAssertFalse(rule.starts(done, waiting: 0, busy: false, at: t0 + 19.9))
        XCTAssertTrue(rule.starts(done, waiting: 0, busy: false, at: t0 + 20))
        XCTAssertTrue(rule.starts(done, waiting: 0, busy: false, at: t0 - 500), "the clock of the phone was set back")
    }
}
