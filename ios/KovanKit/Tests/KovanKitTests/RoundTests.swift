@testable import KovanKit
import XCTest

final class RoundTests: XCTestCase {
    private func id(_ name: String) -> AgentID { AgentID(pin: name, process: "1.1") }
    private func pane(_ name: String, _ state: PaneState, detail: String? = nil, doneMS: Int64? = nil, process: String? = "1.1") -> Pane {
        Pane(id: "%" + name, name: name, agent: "claude", state: state, detail: detail, reach: AgentReach(agent: AgentID(pin: name, process: process), talk: true, doneMS: doneMS))
    }
    private func asks(_ name: String) -> Pane { pane(name, .blocked) }
    private func failed(_ name: String) -> Pane { pane(name, .unknown, detail: "last_turn_failed") }
    private func done(_ name: String, _ at: Int64 = 1) -> Pane { pane(name, .done, doneMS: at) }
    private func works(_ name: String) -> Pane { pane(name, .working) }
    private func inbox(_ ages: [String: Int], more: String = "", complete: Bool = true) -> InboxReport {
        let items = ages.map { #"{"kind":"pane","session":"work","id":"%\#($0)","state":"blocked","age_ms":\#($1)}"# }.joined(separator: ",") + more
        return try! JSONDecoder().decode(InboxReport.self, from: Data(#"{"captured_ms":100,"complete":\#(complete),"items":[\#(items)]}"#.utf8))
    }
    private func reading(_ panes: Pane..., ages: [String: Int] = [:], seen: SeenEnds = SeenEnds(), isLive: Bool = true, age: TimeInterval = 1,
                         inbox told: InboxReport? = nil) -> Round.Reading {
        Round.Reading(sessions: [SessionGroup(session: "work", panes: panes)], inbox: told ?? inbox(ages), seen: seen, isLive: isLive, asked: Date(timeIntervalSince1970: 1000 - age),
                      now: Date(timeIntervalSince1970: 1000))
    }
    private func names(_ round: Round, _ reading: Round.Reading) -> [String] { round.coming(in: reading).map(\.agent.pin) }

    func testWhoeverAsksComesFirstAndTheLongestWaitBeforeTheOthers() {
        let now = reading(done("d"), failed("f"), asks("young"), asks("old"), works("w"), ages: ["young": 5, "old": 50])
        XCTAssertEqual(Round.waiting(in: now).map(\.agent.pin), ["old", "young", "f", "d"])
        XCTAssertEqual(Round.waiting(in: now).map(\.need), [.asks, .asks, .failed, .done])
        XCTAssertNil(Round(reading(works("w"))))
        XCTAssertNil(Round(reading(asks("a"), isLive: false)), "an old reading says nothing about who waits")
    }

    func testWhoeverCannotBeOpenedAndWhatWasSeenIsNotCounted() {
        var seen = SeenEnds()
        _ = seen.mark([done("d", 7)], among: [SessionGroup(session: "work", panes: [done("d", 7)])])
        XCTAssertEqual(Round.waiting(in: reading(pane("x", .blocked, process: nil), done("d", 7), done("e", 7), seen: seen)).map(\.agent.pin), ["e"])
    }

    func testOneAfterTheOtherUntilNobodyIsLeft() throws {
        let all = reading(asks("a"), failed("b"), done("c"))
        var round = try XCTUnwrap(Round(all))
        XCTAssertEqual(round.here.agent, id("a"))
        XCTAssertEqual(names(round, all), ["b", "c"])
        let answered = reading(works("a"), failed("b"), done("c"))
        round.hear(answered)
        XCTAssertNil(round.here.need)
        XCTAssertEqual(round.here.agent, id("a"), "it never goes on by itself, not even behind an answer")
        XCTAssertTrue(round.goOn(to: id("b"), in: answered))
        XCTAssertTrue(round.goOn(to: id("c"), in: answered))
        XCTAssertEqual(names(round, answered), [])
        XCTAssertTrue(round.isLast(in: answered))
        round.hear(answered)
        XCTAssertEqual(names(round, answered), [], "an error that was looked at does not come again")
    }

    func testWhoeverIsPutOffComesOnceMoreBehindTheOthers() throws {
        let all = reading(asks("a"), asks("b"), done("c"))
        var round = try XCTUnwrap(Round(all))
        XCTAssertTrue(round.goOn(to: id("b"), in: all))
        XCTAssertEqual(names(round, all), ["c", "a"])
        XCTAssertFalse(round.isLast(in: all))
    }

    /// The computer has taken the answer, and the next reading has not come yet.
    func testWhoeverWasJustAnsweredIsNotTheNextOne() throws {
        let all = reading(asks("a"), asks("b"))
        var round = try XCTUnwrap(Round(all))
        XCTAssertTrue(round.goOn(to: id("b"), in: all, isAnswered: true))
        XCTAssertEqual(names(round, all), [])
        round.hear(all)
        XCTAssertEqual(names(round, all), ["a"], "she asks still, so it was not the end of it")
    }

    /// Right behind an answer the reading is still the one from before it: she may ask her next question already.
    func testBehindAnAnswerNobodySaysThatAllWereSeen() throws {
        let all = reading(asks("a"), done("b"))
        var round = try XCTUnwrap(Round(all))
        XCTAssertTrue(round.goOn(to: id("b"), in: all, isAnswered: true))
        XCTAssertEqual(names(round, all), [])
        XCTAssertFalse(round.isLast(in: all))
        XCTAssertTrue(round.isLast(in: reading(works("a"), done("b"))))
    }

    func testAnOldReadingDoesNotSayThatAllWereSeen() throws {
        let round = try XCTUnwrap(Round(reading(done("a"))))
        XCTAssertTrue(round.isLast(in: reading(done("a"), age: 14)))
        XCTAssertFalse(round.isLast(in: reading(done("a"), age: 16)), "out of the pocket")
        XCTAssertFalse(round.isLast(in: reading(done("a"), age: -60)), "the clock was set back")
        XCTAssertEqual(Round.unopened(in: reading(done("a"), pane("x", .blocked, process: nil), age: 16)), 0)
    }

    func testWhatWaitsWithoutAPageIsNoEndOfTheRound() throws {
        let round = try XCTUnwrap(Round(reading(done("a"))))
        let handoff = #"{"kind":"handoff","session":"work","id":"h1","state":"ready"}"#
        XCTAssertFalse(round.isLast(in: reading(done("a"), inbox: inbox([:], more: handoff))))
        XCTAssertFalse(round.isLast(in: reading(done("a"), inbox: inbox([:], complete: false))), "a list with a hole")
        XCTAssertFalse(round.isLast(in: reading(done("a"), works("b"), inbox: inbox(["b": 1]))), "the Inbox says that she waits")
        XCTAssertTrue(round.isLast(in: reading(done("a"), inbox: inbox(["a": 1]))), "that is the one who is here")
    }

    /// Her turn fails again before any reading has seen her at work.
    func testTheSameErrorBehindAMessageComesAgain() throws {
        let all = reading(failed("a"), done("b"))
        var round = try XCTUnwrap(Round(all))
        XCTAssertTrue(round.goOn(to: id("b"), in: all, hasWritten: true))
        XCTAssertFalse(round.isLast(in: all))
        round.hear(all)
        XCTAssertEqual(names(round, all), ["a"])
        XCTAssertTrue(round.goOn(to: id("a"), in: all))
        XCTAssertTrue(round.goOn(to: id("b"), in: all) == false, "and only once more")

        // The same in her terminal, and only for her and for this visit.
        var other = try XCTUnwrap(Round(all))
        other.wrote(to: id("b"))
        XCTAssertTrue(other.goOn(to: id("b"), in: all))
        other.hear(all)
        XCTAssertEqual(names(other, all), [], "not she got the words")
        var third = try XCTUnwrap(Round(all))
        third.wrote(to: id("a"))
        XCTAssertTrue(third.goOn(to: id("b"), in: all))
        third.hear(all)
        XCTAssertEqual(names(third, all), ["a"])
        XCTAssertTrue(third.goOn(to: id("a"), in: all))
        third.hear(all)
        XCTAssertEqual(names(third, all), [], "b was looked at, nothing was written to her")
    }

    func testATapLeadsOnlyToTheNameThatStoodThere() throws {
        let all = reading(asks("a"), asks("b"), asks("c"))
        var round = try XCTUnwrap(Round(all))
        let before = round
        XCTAssertFalse(round.goOn(to: id("c"), in: all))
        XCTAssertEqual(round, before)
        let without = reading(asks("a"), works("b"), asks("c"))
        round.hear(without)
        XCTAssertFalse(round.goOn(to: id("b"), in: without), "she needs nothing any more, and another name stands there now")
        XCTAssertTrue(round.goOn(to: id("c"), in: without))
    }

    func testWhoeverComesLaterStandsBehind() throws {
        let all = reading(done("a"), done("b"))
        var round = try XCTUnwrap(Round(all))
        let more = reading(asks("new"), done("a"), done("b"))
        round.hear(more)
        XCTAssertEqual(names(round, more), ["b", "new"], "the order is that of the beginning")
    }

    func testTheNextEndOfHersIsNews() throws {
        let all = reading(done("a", 1), done("b", 1))
        var round = try XCTUnwrap(Round(all))
        XCTAssertTrue(round.goOn(to: id("b"), in: all))
        round.hear(all)
        XCTAssertEqual(names(round, all), [])
        let again = reading(done("a", 2), done("b", 1))
        round.hear(again)
        XCTAssertEqual(names(round, again), ["a"])
    }

    func testADoubtComesOnceMore() throws {
        let all = reading(done("a"), done("b"))
        var round = try XCTUnwrap(Round(all))
        XCTAssertTrue(round.goOn(to: id("b"), in: all, isInDoubt: true))
        let calm = reading(works("a"), done("b"))
        round.hear(calm)
        XCTAssertEqual(names(round, calm), ["a"], "she needs nothing, but nobody knows whether she has the message")
        round.hear(reading(done("b")))
        XCTAssertEqual(names(round, reading(done("b"))), [], "she has ended, and there is nothing to look at")
    }

    func testAnotherProgramInHerPaneIsSomebodyElse() throws {
        var round = try XCTUnwrap(Round(reading(asks("a"), asks("b"))))
        let other = reading(asks("a"), pane("b", .blocked, process: "2.2"))
        XCTAssertFalse(round.goOn(to: id("b"), in: other))
        round.hear(other)
        XCTAssertEqual(round.coming(in: other).map(\.agent.process), ["2.2"])
    }

    func testWhatCannotBeReadSaysNothing() throws {
        let all = reading(asks("a"), asks("b"))
        var round = try XCTUnwrap(Round(all))
        round.hear(reading(isLive: false))
        XCTAssertEqual(names(round, all), ["b"])
        round.hear(reading(asks("a"), pane("b", .unknown, process: nil)))
        XCTAssertEqual(names(round, all), ["b"], "nobody knows who is there now, so she is not through")
    }

    /// "You have seen them all" is a promise: not while somebody waits who cannot be opened, or a session cannot be read.
    func testAWaitingOneWhoCannotBeOpenedIsNoEndOfTheRound() throws {
        let round = try XCTUnwrap(Round(reading(done("a"))))
        XCTAssertTrue(round.isLast(in: reading(done("a"), works("w"))))
        XCTAssertFalse(round.isLast(in: reading(done("a"), pane("x", .blocked, process: nil))))
        XCTAssertEqual(Round.unopened(in: reading(done("a"), pane("x", .blocked, process: nil), pane("y", .working, process: nil), asks("b"))), 1)
        XCTAssertEqual(Round.unopened(in: reading(pane("x", .blocked, process: nil), isLive: false)), 0)
        XCTAssertFalse(round.isLast(in: reading(done("a"), isLive: false)))
        let closed = try JSONDecoder().decode(SessionGroup.self, from: Data(#"{"session":"garden","panes":[],"unavailable":true}"#.utf8))
        XCTAssertFalse(round.isLast(in: .init(sessions: [SessionGroup(session: "work", panes: [done("a")]), closed], inbox: inbox([:]), seen: SeenEnds(), isLive: true, asked: Date())))
    }
}
