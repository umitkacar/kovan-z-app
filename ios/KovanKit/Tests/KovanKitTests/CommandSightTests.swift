@testable import KovanKit
import XCTest

final class CommandSightTests: XCTestCase {
    private let start = ContinuousClock.now
    private func at(_ ms: Int) -> ContinuousClock.Instant { start + .milliseconds(ms) }
    private let goesOn: [Question.Choice.Role] = [.allow, .always, .other]

    /// The card comes with its end: the buttons stand on the glass, and the beginning of the command above it.
    func testACommandHigherThanTheGlassWantsItsBeginningSeen() {
        var sight = CommandSight()
        for role in goesOn { XCTAssertFalse(sight.takes(role, of: "a"), "nothing is known yet") }
        sight.shows(false, of: "a", now: at(0))
        for role in goesOn { XCTAssertFalse(sight.takes(role, of: "a")) }
        XCTAssertTrue(sight.takes(.deny, of: "a"), "a no is never held back")
        // The person goes up, reads, and comes down again.
        sight.shows(true, of: "a", now: at(3_000))
        sight.shows(false, of: "a", now: at(9_000))
        for role in goesOn { XCTAssertTrue(sight.takes(role, of: "a")) }
    }

    /// The buttons of the next one stand where the finger is.
    func testTheNextQuestionBeginsUnseen() {
        var sight = CommandSight()
        sight.shows(true, of: "a", now: at(0))
        sight.shows(false, of: "a", now: at(5_000))
        XCTAssertTrue(sight.takes(.allow, of: "a"))
        XCTAssertFalse(sight.takes(.allow, of: "b"), "before anything was heard of it")
        XCTAssertTrue(sight.takes(.deny, of: "b"))
        sight.shows(false, of: "b", now: at(5_100))
        XCTAssertFalse(sight.takes(.allow, of: "b"))
        XCTAssertFalse(sight.takes(.allow, of: "a"), "and the old one is over")
    }

    func testALineThatStandsThereAlsoWhenTheQuestionChangesCountsForTheNewOneAlone() {
        var sight = CommandSight()
        sight.shows(true, of: "a", now: at(0))
        sight.shows(true, of: "b", now: at(5_000))
        sight.shows(false, of: "b", now: at(5_100))
        XCTAssertFalse(sight.takes(.allow, of: "b"), "the five seconds were those of the other one")
    }

    /// Whoever sees the whole card waits no longer than the buttons rest.
    func testAShortCommandChangesNothing() {
        var sight = CommandSight()
        sight.shows(true, of: "a", now: at(0))
        for role in goesOn { XCTAssertTrue(sight.takes(role, of: "a", now: at(600))) }
    }

    /// The card has long been there, and its beginning comes onto the glass under a finger that is on its way.
    func testABeginningThatCameThisMomentIsNotSeenYet() {
        var sight = CommandSight()
        sight.shows(false, of: "a", now: at(0))
        sight.shows(true, of: "a", now: at(20_000))
        for role in goesOn { XCTAssertFalse(sight.takes(role, of: "a", now: at(20_050))) }
        XCTAssertTrue(sight.takes(.deny, of: "a", now: at(20_050)))
        XCTAssertTrue(sight.takes(.allow, of: "a", now: at(20_600)))
    }

    /// The page goes to the end of the new card, and its beginning runs over the glass.
    func testALineThatOnlyPassesByWasNotSeen() {
        var sight = CommandSight()
        sight.shows(true, of: "a", now: at(0))
        sight.shows(true, of: "a", now: at(300))
        sight.shows(false, of: "a", now: at(599))
        XCTAssertFalse(sight.takes(.allow, of: "a"))
        sight.shows(true, of: "a", now: at(1_000))
        sight.shows(false, of: "a", now: at(1_600))
        XCTAssertTrue(sight.takes(.allow, of: "a"))
        sight.shows(true, of: "a", now: at(2_000))
        sight.shows(false, of: "a", now: at(2_100))
        XCTAssertTrue(sight.takes(.allow, of: "a"), "seen stays seen")
    }

    func testABeginningIsTheFirstThingThatCanBeRead() {
        XCTAssertEqual(CommandSight.beginning(of: "git push origin main"), "git")
        XCTAssertEqual(CommandSight.beginning(of: "\n\n \t\n  rm -r build"), "\n\n \t\n  rm")
        XCTAssertEqual(CommandSight.beginning(of: "\u{2800}\n\u{3164}\u{200B}\ncurl x"), "\u{2800}\n\u{3164}\u{200B}\ncurl", "letters that are drawn as nothing")
        XCTAssertEqual(CommandSight.beginning(of: String(repeating: "a", count: 400)).count, 12, "a long word is not the whole command")
        XCTAssertEqual(CommandSight.beginning(of: "  \n"), "  \n")
        XCTAssertEqual(CommandSight.beginning(of: ""), "")
        XCTAssertEqual(CommandSight.firstSign(of: "\n \u{200B}\ngit push"), "\n \u{200B}\ng")
        XCTAssertEqual(CommandSight.firstSign(of: "  \n"), "  \n")
        XCTAssertEqual(CommandSight.firstSign(of: ""), "")
        for (text, isEmpty) in [("git", false), ("", false), (" git", true), ("\ngit", true), ("\u{2800}git", true), ("\u{3164}git", true)] {
            XCTAssertEqual(CommandSight.beginsEmpty(text), isEmpty, text)
        }
    }

    /// The page leads to the beginning, and the reader's frame has stayed on "Allow": nobody has heard the command.
    func testTheGlassSaysNothingToWhoeverHearsTheScreen() {
        var sight = CommandSight()
        sight.shows(true, of: "a", now: at(0))
        sight.shows(false, of: "a", now: at(5_000))
        sight.shows(true, of: "a", now: at(6_000))
        for role in goesOn { XCTAssertFalse(sight.takes(role, of: "a", byEar: true)) }
        XCTAssertTrue(sight.takes(.deny, of: "a", byEar: true), "a no is never held back")
        XCTAssertTrue(sight.takes(.allow, of: "a"), "for whoever sees nothing has changed")
    }

    func testWhoeverHasHeardItCanSayYes() {
        var sight = CommandSight()
        sight.shows(false, of: "a", now: at(0))
        sight.hears(true, of: "a", now: at(1_000))
        XCTAssertFalse(sight.takes(.allow, of: "a", byEar: true), "it has only begun")
        sight.hears(false, of: "a", now: at(1_300))
        XCTAssertFalse(sight.takes(.allow, of: "a", byEar: true), "swiped over")
        sight.hears(true, of: "a", now: at(2_000))
        sight.hears(true, of: "a", now: at(2_500))
        sight.hears(false, of: "a", now: at(2_600))
        for role in goesOn { XCTAssertTrue(sight.takes(role, of: "a", byEar: true)) }
        XCTAssertTrue(sight.takes(.allow, of: "a"), "and it holds when the reader is switched off")
        sight.hears(true, of: "a", now: at(3_000))
        sight.hears(false, of: "a", now: at(3_100))
        XCTAssertTrue(sight.takes(.allow, of: "a", byEar: true), "heard stays heard")
        XCTAssertFalse(sight.takes(.allow, of: "b", byEar: true))
        sight.hears(false, of: "b", now: at(9_000))
        XCTAssertFalse(sight.takes(.allow, of: "b", byEar: true), "the next one begins unheard")
    }
}
