import XCTest
@testable import KovanKit

final class HiveCallTests: XCTestCase {
    private func pane(_ id: String, _ state: PaneState, asks: String? = nil, screen: [String] = []) -> Pane {
        let question = asks.map { Question(hash: "h" + id, title: $0, choices: []) }
        return Pane(id: id, name: "agent" + id.dropFirst(), agent: "claude", state: state,
                    reach: AgentReach(agent: AgentID(pin: "p" + id, process: "1.1"), talk: true, question: question, screen: screen))
    }

    func testNobodyWaitsNobodyCalls() {
        XCTAssertNil(HiveCall.next(after: nil, in: []))
        XCTAssertNil(HiveCall.next(after: nil, in: [SessionGroup(session: "work", panes: [pane("%1", .working), pane("%2", .down)])]))
    }

    func testTheFirstOneWhoWaitsCallsWithHerOwnQuestion() {
        let call = HiveCall.next(after: nil, in: [SessionGroup(session: "work", panes: [
            pane("%1", .working), pane("%2", .blocked, asks: "Open the pull request?"), pane("%3", .blocked, asks: "Delete it?")])])
        XCTAssertEqual(call?.pane, "%2")
        XCTAssertEqual(call?.name, "agent2")
        XCTAssertEqual(call?.asks, "Open the pull request?")
        XCTAssertEqual(call?.others, 1)
    }

    /// The question on the screen must not change under the thumb.
    func testTheOneShownStaysWhileSheWaits() {
        let both = [SessionGroup(session: "work", panes: [pane("%2", .blocked, asks: "A?"), pane("%3", .blocked, asks: "B?")])]
        let shown = HiveCall.next(after: nil, in: [SessionGroup(session: "work", panes: [pane("%2", .idle), pane("%3", .blocked, asks: "B?")])])
        XCTAssertEqual(shown?.pane, "%3")
        XCTAssertEqual(HiveCall.next(after: shown, in: both)?.pane, "%3")
        let answered = [SessionGroup(session: "work", panes: [pane("%2", .blocked, asks: "A?"), pane("%3", .working)])]
        XCTAssertEqual(HiveCall.next(after: shown, in: answered)?.pane, "%2")
    }

    /// An agent who asks out of a command of hers is at work for KOVAN as long as her question stands.
    func testWhoeverHasAQuestionCallsWhateverHerStateIs() {
        func next(_ shown: HiveCall?, _ panes: Pane...) -> HiveCall? { HiveCall.next(after: shown, in: [SessionGroup(session: "work", panes: panes)]) }
        let she = next(nil, pane("%1", .working), pane("%2", .working, asks: "Shall it go out?"))
        XCTAssertEqual([she?.pane, she?.asks], ["%2", "Shall it go out?"])
        XCTAssertEqual(next(nil, pane("%2", .done, asks: "A?"), pane("%3", .blocked, asks: "B?"))?.others, 1)
        XCTAssertNil(next(she, pane("%1", .working), pane("%2", .working)), "the question has gone, and so has the call")
        let looks = [pane("%2", .working, asks: "A?"), pane("%2", .working), pane("%2", .done, asks: "A?")].map(\.look)
        XCTAssertEqual(looks.map(\.word), ["needs you", "working", "needs you"])
        XCTAssertEqual(looks.map(\.needsPerson), [true, false, true])
        var story = HiveStory()
        for (n, one) in [pane("%2", .working), pane("%2", .working, asks: "A?"), pane("%2", .blocked, asks: "A?"), pane("%2", .working)].enumerated() {
            story.read([SessionGroup(session: "work", panes: [one])], at: Date(timeIntervalSince1970: Double(n) * 3))
            XCTAssertEqual(story.workers.map(\.place), [[.out], [.atQueen], [.atQueen], [.out]][n])
            XCTAssertEqual(story.tally.waiting, [0, 1, 1, 0][n])
            XCTAssertEqual(story.beat?.count ?? 0, [0, 1, 1, 1][n], "once for one question, also when KOVAN sees it later")
        }
    }

    private func failed(_ id: String, screen: [String] = []) -> Pane {
        Pane(id: id, name: "agent" + id.dropFirst(), agent: "claude", state: .unknown, detail: "last_turn_failed",
             reach: AgentReach(agent: AgentID(pin: "p" + id, process: "1.1"), talk: true, screen: screen))
    }

    /// As both phones say it: one number, whoever asks first, and no question is guessed for one who asks nothing.
    func testWhoeverHasStoppedAtAnErrorCallsBehindWhoeverAsks() {
        func next(_ shown: HiveCall?, _ panes: Pane...) -> HiveCall? { HiveCall.next(after: shown, in: [SessionGroup(session: "work", panes: panes)]) }
        let alone = next(nil, pane("%1", .working), failed("%2", screen: ["Try again?"]))
        XCTAssertEqual([alone?.pane, alone?.asks, alone?.agent?.pin], ["%2", nil, "p%2"])
        XCTAssertEqual([alone?.hasFailed, alone?.question == nil], [true, true])
        let both = next(alone, failed("%2"), pane("%3", .blocked, asks: "Delete it?"))
        XCTAssertEqual([both?.pane, both?.asks], ["%3", "Delete it?"], "there is something to answer")
        XCTAssertEqual([both?.others, both?.hasFailed == false ? 0 : 1], [1, 0])
        XCTAssertEqual(next(both, failed("%2"), pane("%3", .blocked, asks: "Delete it?"), failed("%4"))?.pane, "%3")
        XCTAssertEqual(next(both, failed("%2"), failed("%4"), pane("%3", .working))?.pane, "%2")
        let two = next(nil, failed("%2"), failed("%4"))
        XCTAssertEqual(next(two, failed("%1"), failed("%2"), failed("%4"))?.pane, "%2", "the one shown stays among her like")
        XCTAssertNil(next(nil, Pane(id: "%5", name: "e", agent: "claude", state: .unknown, detail: "screen_unread")), "any other unknown calls nobody")
    }

    /// `%N` alone is not a place: the same number in another session is somebody else.
    func testTheSameNumberInAnotherSessionIsSomebodyElse() {
        let shown = HiveCall.next(after: nil, in: [SessionGroup(session: "one", panes: [pane("%2", .blocked, asks: "A?")])])
        let now = [SessionGroup(session: "zero", panes: [pane("%5", .blocked, asks: "C?")]), SessionGroup(session: "two", panes: [pane("%2", .blocked, asks: "B?")])]
        XCTAssertEqual(HiveCall.next(after: shown, in: now)?.asks, "C?")
    }

    func testWithoutANamedQuestionTheLastAskingLineOfHerScreenSpeaks() {
        func asks(_ screen: [String]) -> String? {
            HiveCall.next(after: nil, in: [SessionGroup(session: "work", panes: [pane("%1", .blocked, screen: screen)])])?.asks
        }
        XCTAssertEqual(asks(["Bash(make)", "│ Do you want to proceed?   │", "│ ❯ 1. Yes │", "╰──────╯", ""]), "Do you want to proceed?")
        XCTAssertEqual(asks(["? Run the tests now?"]), "? Run the tests now?")
        XCTAssertNil(asks(["Press any key", "?"]))
        XCTAssertNil(asks([]))
    }

    func testASessionThatCannotBeReadCallsNobody() throws {
        let json = #"[{"session":"work","unavailable":true,"panes":[{"id":"%1","agent":"claude","state":"blocked"}]}]"#
        let groups = try JSONDecoder().decode([SessionGroup].self, from: Data(json.utf8))
        XCTAssertNil(HiveCall.next(after: nil, in: groups))
    }
}
