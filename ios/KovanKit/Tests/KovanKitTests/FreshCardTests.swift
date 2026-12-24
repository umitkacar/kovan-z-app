import KovanKit
import XCTest

final class FreshCardTests: XCTestCase {
    func testATapAtOnceDoesNothingAndOneAfterASecondDoes() {
        var card = FreshCard()
        let start = ContinuousClock.now
        XCTAssertFalse(card.takes(now: start + .seconds(60)), "it was never shown")
        card.comes(now: start)
        for (after, takes) in [(0, false), (300, false), (999, false), (1000, true), (60_000, true)] {
            XCTAssertEqual(card.takes(now: start + .milliseconds(after)), takes, "\(after) ms")
        }
        card.comes(now: start + .seconds(5))
        XCTAssertFalse(card.takes(now: start + .milliseconds(5_900)), "another card at the same place begins anew")
        XCTAssertTrue(card.takes(now: start + .seconds(6)))
    }
}
