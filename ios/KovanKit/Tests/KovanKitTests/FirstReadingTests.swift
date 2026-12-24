import KovanKit
import XCTest

@MainActor
final class FirstReadingTests: XCTestCase {
    private func asked(refusals: Int) async -> (times: Int, late: Int) {
        var times = 0, late = 0
        await FirstReading.wait(pause: .milliseconds(1), read: { times += 1; return times > refusals }, isLate: { late += 1 })
        return (times, late)
    }

    func testItAsksUntilThereIsAnAnswerAndNotOnceMore() async {
        for refusals in [0, 1, 2, 9] {
            let times = await asked(refusals: refusals).times
            XCTAssertEqual(times, refusals + 1)
        }
    }

    func testThePersonHearsItOnceAndNotForAMoment() async {
        for (refusals, late) in [(2, 0), (FirstReading.patience - 1, 0), (FirstReading.patience, 1), (20, 1)] {
            let said = await asked(refusals: refusals).late
            XCTAssertEqual(said, late, "\(refusals) refusals")
        }
    }

    func testItEndsWhenTheAppLeavesTheFront() async {
        var times = 0
        let waits = Task { await FirstReading.wait(pause: .milliseconds(1), read: { times += 1; return false }, isLate: {}) }
        while times < 3 { await Task.yield() }
        waits.cancel()
        await waits.value
        let then = times
        try? await Task.sleep(for: .milliseconds(20))
        XCTAssertEqual(times, then)
    }
}
