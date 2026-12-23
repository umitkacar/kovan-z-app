import XCTest
@testable import KovanKit

final class BeeVoiceTests: XCTestCase {
    func testTheStateDecidesWhatSheSaysAndTheAgentHowHigh() {
        let own = BeeVoice.name(.working, of: "%7").last
        for state in [PaneState.idle, .blocked, .done] {
            XCTAssertEqual(BeeVoice.name(state, of: "%7").last, own, "the same pitch in every state")
            XCTAssertTrue(BeeVoice.name(state, of: "%7").hasPrefix(state.rawValue))
        }
        XCTAssertEqual(Set((0..<10).map { BeeVoice.name(.working, of: "%\($0)") }).count, BeeVoice.pitches)
        XCTAssertEqual(BeeVoice.name(.down, of: "%7"), "down")
        XCTAssertEqual(BeeVoice.name(.unknown, of: "%7"), "unknown")
        XCTAssertEqual(Set(PaneState.allCases.flatMap { s in (0..<BeeVoice.pitches).map { BeeVoice.name(s, pitch: $0) } }).count, 22)
    }
}
