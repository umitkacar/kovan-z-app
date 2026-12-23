import KovanKit
import XCTest

final class OwnVoiceTests: XCTestCase {
    private let plain = SpeakingVoice(id: "com.apple.voice.compact.tr-TR.Yelda", language: "tr-TR", quality: 1)
    private let good = SpeakingVoice(id: "com.apple.voice.enhanced.tr-TR.Cem", language: "tr-TR", quality: 2)
    private let stranger = SpeakingVoice(id: "org.example.speech.tr", language: "tr-TR", quality: 3)

    func testABetterVoiceOfAnotherAppGetsNoAnswer() {
        XCTAssertEqual(SpeakingVoice.best(of: [stranger, plain], for: "tr-TR"), plain)
        XCTAssertNil(SpeakingVoice.best(of: [stranger], for: "tr-TR"), "nobody reads rather than a stranger")
        let almost = SpeakingVoice(id: "com.apple-voices.tr", language: "tr-TR", quality: 3)
        XCTAssertNil(SpeakingVoice.best(of: [almost], for: "tr-TR"))
    }

    func testTheBestOfThePhonesOwnReads() {
        XCTAssertEqual(SpeakingVoice.best(of: [plain, good], for: "tr-TR"), good)
        XCTAssertNil(SpeakingVoice.best(of: [plain, good], for: "en-US"), "a Turkish voice cannot read English")
    }

    func testAnotherCountryIsBetterThanSilence() {
        let british = SpeakingVoice(id: "com.apple.voice.premium.en-GB.Serena", language: "en-GB", quality: 3)
        let american = SpeakingVoice(id: "com.apple.voice.compact.en-US.Samantha", language: "en-US", quality: 1)
        XCTAssertEqual(SpeakingVoice.best(of: [british], for: "en-US"), british)
        XCTAssertEqual(SpeakingVoice.best(of: [british, american], for: "en-US"), american)
    }
}
