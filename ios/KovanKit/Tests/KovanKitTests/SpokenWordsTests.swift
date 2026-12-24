import XCTest
@testable import KovanKit

final class SpokenWordsTests: XCTestCase {
    func testWhatStoodThereStays() {
        var words = SpokenWords(after: "Look at the log")
        XCTAssertEqual(words.draft, "Look at the log")
        words.hear("and")
        words.hear("and tell me")
        XCTAssertEqual(words.draft, "Look at the log and tell me")
        var line = SpokenWords(after: "First:\n")
        line.hear("the tests")
        XCTAssertEqual(line.draft, "First:\nthe tests")
    }

    func testAfterAPauseItMayBeginAnew() {
        var words = SpokenWords(after: "")
        words.hear("run the tests", pause: true)
        words.hear("then")
        words.hear("then stop")
        XCTAssertEqual(words.draft, "run the tests then stop")
    }

    func testAfterAPauseItMayGoOnWithTheWhole() {
        var words = SpokenWords(after: "")
        words.hear("run the tests", pause: true)
        words.hear("run the tests then stop", pause: true)
        words.hear("run the tests then stop now")
        XCTAssertEqual(words.draft, "run the tests then stop now")
        // A word that only begins like the last one is a new one.
        var other = SpokenWords(after: "")
        other.hear("test", pause: true)
        other.hear("tests are red")
        XCTAssertEqual(other.draft, "test tests are red")
    }

    func testNothingHeardChangesNothing() {
        var words = SpokenWords(after: "Hello ")
        words.hear("  ", pause: true)
        XCTAssertFalse(words.hasWords)
        XCTAssertEqual(words.draft, "Hello ")
        words.hear("günaydın")
        words.hear("")
        XCTAssertEqual(words.draft, "Hello günaydın")
    }
}
