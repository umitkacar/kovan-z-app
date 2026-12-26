@testable import KovanKit
import XCTest

final class LockScreenAnswerTests: XCTestCase {
    private actor Desk: AgentSource {
        private var answers: [AnswerResult], isGone: Bool
        private var hangs = (read: false, answer: false)
        func hang(read: Bool = false, answer: Bool = false) { hangs = (read, answer) }
        private(set) var goesFirst: [Bool?] = []
        private(set) var calls: [(n: Int, hash: String, agent: AgentID, id: UUID)] = []
        init(_ answers: [AnswerResult], isGone: Bool = false) { (self.answers, self.isGone) = (answers, isGone) }
        func read() async throws -> AgentReading {
            if isGone { throw KovanError.unreachable("gone") }
            // As a line that does not listen when it is told to end.
            if hangs.read { await Task { try? await Task.sleep(for: .milliseconds(400)) }.value }
            return AgentReading(sessions: [], inbox: nil)
        }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
        func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult {
            calls.append((n, hash, agent, id))
            goesFirst.append(TapTime.current?.goesFirst)
            if hangs.answer { await Task { try? await Task.sleep(for: .milliseconds(400)) }.value }
            return answers.isEmpty ? .noAnswer : answers.removeFirst()
        }
    }

    private func alert(_ change: (inout [String: Any]) -> Void = { _ in }) throws -> HiveAlert {
        var text = try XCTUnwrap(try ContractTwoVectorTests.vector("alert")["text"] as? [String: Any])
        change(&text)
        return try XCTUnwrap(try HiveAlertTests.opened(text))
    }

    private func give(_ tap: LockScreenAnswer.Tap, _ alert: HiveAlert?, _ answers: AnswerResult..., isGone: Bool = false) async -> (LockScreenAnswer.Outcome, Desk) {
        let desk = Desk(answers, isGone: isGone)
        return (await LockScreenAnswer.give(tap, to: alert, by: desk, pause: .zero), desk)
    }

    func testEachButtonGivesItsOwnChoiceToThisQuestion() async throws {
        for (tap, n) in [(LockScreenAnswer.Tap.allow, 1), (.deny, 2)] {
            let (outcome, desk) = await give(tap, try alert(), .sent), calls = await desk.calls
            XCTAssertEqual(outcome, .sent)
            XCTAssertEqual([calls.count, calls[0].n], [1, n])
            let first = await desk.goesFirst
            XCTAssertEqual(first, [tap == .deny], "a no is better late than never, and a yes has its half minute")
            XCTAssertEqual([calls[0].hash, calls[0].agent.pin], ["7d793037a0760186", "4242.1797800000.0.0.0.4250"])
        }
    }

    /// The button is no proof: iOS shows what the alert said, and here it is looked at again.
    func testATapThatTheAlertDoesNotAllowSendsNothing() async throws {
        let long = try alert { text in
            var question = text["question"] as! [String: Any]
            question["command"] = String(repeating: "a", count: 500)
            text["question"] = question
        }
        for (tap, one) in [(LockScreenAnswer.Tap.allow, long), (.allow, nil), (.deny, try alert { $0["kind"] = "waiting" })] as [(LockScreenAnswer.Tap, HiveAlert?)] {
            let (outcome, desk) = await give(tap, one, .sent), calls = await desk.calls
            XCTAssertEqual(outcome, .notPossible)
            XCTAssertTrue(calls.isEmpty)
        }
        let (no, _) = await give(.deny, long, .sent)
        XCTAssertEqual(no, .sent, "a no may always go")
    }

    func testItSaysThatNothingWasSentOnlyWhenThatIsCertain() async throws {
        let (away, desk) = await give(.allow, try alert(), .sent, isGone: true)
        XCTAssertEqual(away, .unreachable)
        var calls = await desk.calls
        XCTAssertTrue(calls.isEmpty)
        let (lost, line) = await give(.allow, try alert())
        XCTAssertEqual(lost, .unsure, "each try has left, and no word came back")
        calls = await line.calls
        XCTAssertEqual([calls.count, Set(calls.map(\.id)).count], [3, 1], "one answer, asked for three times")
        for refusal in [AnswerResult.questionChanged, .answeredThere, .agentEnded, .changed, .notPossible, .clock, .unsigned] {
            let (first, _) = await give(.allow, try alert(), refusal), (after, _) = await give(.allow, try alert(), .noAnswer, refusal)
            XCTAssertEqual(first, [.notPossible, .clock, .unsigned].contains(refusal) ? .notPossible : .changed, "\(refusal)")
            XCTAssertEqual(after, .unsure, "the first try may have counted: \(refusal)")
        }
        let (doubt, _) = await give(.allow, try alert(), .uncertain)
        XCTAssertEqual(doubt, .unsure)
    }

    func testATapThatCameTooLateIsSignedAnew() async throws {
        let (second, desk) = await give(.allow, try alert(), .late, .sent), calls = await desk.calls
        XCTAssertEqual(second, .sent)
        XCTAssertEqual(Set(calls.map(\.id)).count, 1)
        let (never, _) = await give(.allow, try alert(), .late, .late, .late)
        XCTAssertEqual(never, .late)
        let (mixed, _) = await give(.allow, try alert(), .noAnswer, .late, .late)
        XCTAssertEqual(mixed, .unsure)
    }

    /// iOS ends the app after some thirty seconds, without a word to anybody.
    func testItEndsInTimeWithAWordThatIsTrue() async throws {
        let one = try alert(), clock = ContinuousClock()
        var desk = Desk([.sent])
        await desk.hang(read: true)
        var start = clock.now
        var outcome = await LockScreenAnswer.give(.allow, to: one, by: desk, limit: .milliseconds(100))
        XCTAssertLessThan(start.duration(to: clock.now), .milliseconds(350))
        XCTAssertEqual(outcome, .unreachable)
        try await Task.sleep(for: .milliseconds(600))
        var calls = await desk.calls
        XCTAssertTrue(calls.isEmpty, "said that nothing was sent, so nothing leaves later either")
        desk = Desk([.sent])
        await desk.hang(answer: true)
        start = clock.now
        outcome = await LockScreenAnswer.give(.allow, to: one, by: desk, limit: .milliseconds(100))
        XCTAssertLessThan(start.duration(to: clock.now), .milliseconds(350))
        XCTAssertEqual(outcome, .unsure)
        calls = await desk.calls
        XCTAssertEqual(calls.count, 1)
        XCTAssertLessThanOrEqual(LockScreenAnswer.limit, .seconds(20))
    }

    func testNobodyAllowsWhatThePhoneShowsToNobody() async throws {
        let desk = Desk([.sent, .sent])
        let yes = await LockScreenAnswer.give(.allow, to: try alert(), wasSeen: false, by: desk), no = await LockScreenAnswer.give(.deny, to: try alert(), wasSeen: false, by: desk)
        let calls = await desk.calls
        XCTAssertEqual([yes, no], [.notPossible, .sent])
        XCTAssertEqual(calls.map(\.n), [2])
    }

    func testIOSIsToldTheButtonsByTheSameRule() throws {
        XCTAssertEqual(try alert().category, HiveAlert.Category.both.rawValue)
        XCTAssertEqual(try alert { $0["kind"] = "over" }.category, HiveAlert.Category.none.rawValue)
        XCTAssertEqual(try alert { text in
            var question = text["question"] as! [String: Any]
            question["command_cut"] = true
            text["question"] = question
        }.category, HiveAlert.Category.deny.rawValue)
    }
}
