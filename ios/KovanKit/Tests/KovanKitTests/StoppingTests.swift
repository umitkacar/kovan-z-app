@testable import KovanKit
import XCTest

@MainActor
final class StoppingTests: XCTestCase {
    private final class Watch: @unchecked Sendable {
        private let lock = NSLock()
        private var date = Date(timeIntervalSince1970: 1_800_000_000)
        var now: Date { lock.withLock { date } }
        func pass(_ seconds: TimeInterval) { lock.withLock { date += seconds } }
    }

    /// A computer whose words are written down before. It remembers what it was asked.
    private actor Computer: AgentSource {
        struct Asked: Equatable { let turn: String, id: UUID }
        var results: [StopResult]
        var asked: [Asked] = []
        var meanwhile: (@MainActor @Sendable () -> Void)?
        init(_ results: [StopResult]) { self.results = results }
        func before(_ act: @escaping @MainActor @Sendable () -> Void) { meanwhile = act }
        func stop(_ turn: String, of agent: AgentID, id: UUID) async -> StopResult {
            asked.append(Asked(turn: turn, id: id))
            await meanwhile?()
            return results.isEmpty ? .noAnswer : results.removeFirst()
        }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .notReady(.unknown) }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw KovanError.notFound }
    }

    private let watch = Watch()
    private let her = AgentID(pin: "1.2.3", process: "70.99")
    private func stopping(_ turn: String? = "t1") -> Stopping {
        let stopping = Stopping(now: { [watch] in watch.now }, pause: .milliseconds(1))
        stopping.show(turn)
        watch.pass(Stopping.settling)
        return stopping
    }

    /// Somebody sets the clock of the phone back while the buttons stand there.
    func testAClockThatIsSetBackKeepsNoButtonFromAnswering() async {
        final class Tick: @unchecked Sendable { var now = ContinuousClock.now }
        let tick = Tick()
        let one = Stopping(now: { [watch] in watch.now }, steady: { [tick] in tick.now }, pause: .milliseconds(1))
        one.show("t1")
        watch.pass(-3600)
        let early = await one.stop(her, from: Computer([.stopped]))
        XCTAssertFalse(early, "the moment of rest holds all the same")
        tick.now += .seconds(1)
        let went = await one.stop(her, from: Computer([.stopped]))
        XCTAssertTrue(went)
    }

    /// A question came between, somebody answered it at the computer, and she goes on with the same turn: she can be stopped again.
    func testTheButtonComesBackWhenTheQuestionHasGone() async {
        let computer = Computer([.question, .stopped]), stopping = stopping()
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .failed(.question))
        let answered = watch.now
        stopping.show("t1", asked: answered.addingTimeInterval(-1))
        XCTAssertFalse(stopping.isPossible, "this reading had left before the word came")
        watch.pass(3)
        stopping.show("t1", asked: answered.addingTimeInterval(2))
        XCTAssertTrue(stopping.isPossible)
        let early = await stopping.stop(her, from: computer)
        XCTAssertFalse(early, "it rests for a moment like every new button")
        watch.pass(Stopping.settling)
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .stopped)
    }

    func testOneTapStopsTheTurnThatStandsThere() async {
        let computer = Computer([.stopped]), stopping = stopping()
        let took = await stopping.stop(her, from: computer)
        XCTAssertTrue(took)
        XCTAssertEqual(stopping.phase, .stopped)
        let again = await stopping.stop(her, from: computer)
        XCTAssertFalse(again, "a second key could mean something else to her")
        let asked = await computer.asked
        XCTAssertEqual(asked.map(\.turn), ["t1"])
        stopping.show(nil)
        XCTAssertEqual(stopping.phase, .stopped, "she rests")
        XCTAssertFalse(stopping.isPossible)
        stopping.show("t2")
        XCTAssertTrue(stopping.isPossible, "another turn is another button")
    }

    /// She was stopped, and has taken up what somebody had typed at the computer. The button is ready for that turn, and the reason stands there.
    func testWhoGoesOnWithWhatWaitedSaysSo() async {
        let computer = Computer([.goesOn(with: 2), .stopped]), stopping = stopping()
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .stopped)
        XCTAssertEqual(stopping.wentOnWith, 2)
        stopping.show(nil)
        XCTAssertEqual(stopping.wentOnWith, 2, "a reading between the two turns")
        stopping.show("t2")
        XCTAssertEqual(stopping.wentOnWith, 2)
        watch.pass(60)
        stopping.show("t2")
        XCTAssertEqual(stopping.wentOnWith, 2, "as long as that turn lasts")
        XCTAssertTrue(stopping.isPossible)
        await stopping.stop(her, from: computer)
        XCTAssertNil(stopping.wentOnWith, "a new stop has a word of its own")
    }

    func testTheReasonGoesWithItsTurn() async {
        for turns in [["t2", nil], ["t2", "t3"]] as [[String?]] {
            let stopping = stopping()
            await stopping.stop(her, from: Computer([.goesOn(with: 1)]))
            for turn in turns { stopping.show(turn) }
            XCTAssertNil(stopping.wentOnWith, "\(turns)")
        }
        // Nothing has begun: the next turn, a minute later, is about something else.
        let stopping = stopping()
        await stopping.stop(her, from: Computer([.goesOn(with: 1)]))
        stopping.show(nil)
        watch.pass(60)
        stopping.show("t9")
        XCTAssertNil(stopping.wentOnWith)
    }

    /// "She works on, so nothing was stopped" and "Stopped. She goes on with ..." cannot both be so.
    func testTheSameTurnTakesTheReasonBack() async {
        let stopping = stopping()
        await stopping.stop(her, from: Computer([.goesOn(with: 2)]))
        XCTAssertEqual(stopping.wentOnWith, 2)
        watch.pass(3)
        stopping.show("t1", asked: watch.now)
        XCTAssertEqual(stopping.phase, .goesOn)
        XCTAssertNil(stopping.wentOnWith)
    }

    /// One reading could not say her turn, and then the stopped one stands there again.
    func testTheStoppedTurnIsNoNextOne() async {
        let stopping = stopping()
        await stopping.stop(her, from: Computer([.goesOn(with: 2)]))
        stopping.show(nil)
        stopping.show("t1")
        XCTAssertNil(stopping.wentOnWith)
    }

    /// It gives its word when the test wants it.
    private actor Slow: AgentSource {
        private var waiting: [String: CheckedContinuation<StopResult, Never>] = [:]
        func stop(_ turn: String, of agent: AgentID, id: UUID) async -> StopResult { await withCheckedContinuation { waiting[turn] = $0 } }
        func has(_ turn: String) -> Bool { waiting[turn] != nil }
        func says(_ result: StopResult, about turn: String) { waiting.removeValue(forKey: turn)?.resume(returning: result) }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .notReady(.unknown) }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw KovanError.notFound }
    }

    /// Two turns were stopped one behind the other, and the word about the first comes last or in between.
    func testOnlyTheWordAboutTheLastStopCounts() async {
        for lateFirst in [false, true] {
            let stopping = stopping(), slow = Slow()
            func press(_ turn: String) async -> Task<Bool, Never> {
                watch.pass(5)
                let task = Task { await stopping.stop(her, from: slow) }
                while await !slow.has(turn) { await Task.yield() }
                return task
            }
            let first = await press("t1")
            stopping.show("t2")
            let second = await press("t2")
            stopping.show("t3")
            if !lateFirst {
                await slow.says(.goesOn(with: 1), about: "t1")
                _ = await first.value
                XCTAssertNil(stopping.wentOnWith, "that was about the turn before")
            }
            await slow.says(.goesOn(with: 2), about: "t2")
            _ = await second.value
            XCTAssertEqual(stopping.wentOnWith, 2)
            if lateFirst {
                await slow.says(.goesOn(with: 1), about: "t1")
                _ = await first.value
                XCTAssertEqual(stopping.wentOnWith, 2)
            }
        }
    }

    /// The reading was quicker than the word.
    func testTheNextTurnCanBeThereBeforeTheWord() async {
        let computer = Computer([.goesOn(with: 1)]), stopping = stopping()
        await computer.before { stopping.show("t2") }
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.wentOnWith, 1)
        XCTAssertEqual(stopping.phase, .ready)
        stopping.show("t3")
        XCTAssertNil(stopping.wentOnWith)
    }

    /// She has begun and ended it before the word came. What she begins then has nothing to do with it.
    func testATurnThatIsOverAlreadyLeavesNothingToSay() async {
        for turns in [["t2", nil], ["t2", "t3", nil], ["t2", "t3"], ["t2", nil, "t3"]] as [[String?]] {
            let computer = Computer([.goesOn(with: 1)]), stopping = stopping()
            await computer.before { for turn in turns { stopping.show(turn) } }
            await stopping.stop(her, from: computer)
            XCTAssertNil(stopping.wentOnWith, "\(turns)")
            stopping.show("t9")
            XCTAssertNil(stopping.wentOnWith, "\(turns)")
        }
    }

    func testTheNumberIsReadWhereTheComputerSaysIt() {
        func said(_ body: String) -> StopResult { ComputerSource.stopped(.init(status: 200, body: Data(body.utf8))) }
        XCTAssertEqual(said(#"{"version":2,"result":"stopped","queued":2}"#), .goesOn(with: 2))
        for quiet in [#""queued":0"#, #""queued":null"#, #""queued":"2""#, #""queued":-1"#, #""x":1"#] {
            XCTAssertEqual(said("{\"version\":2,\"result\":\"stopped\",\(quiet)}"), .stopped, quiet)
        }
        XCTAssertEqual(said(#"{"version":2,"result":"unknown","queued":2}"#), .uncertain)
    }

    func testWhoDoesNotWorkCannotBeStopped() async {
        let computer = Computer([.stopped]), stopping = stopping(nil)
        let took = await stopping.stop(her, from: computer)
        XCTAssertFalse(took)
        let asked = await computer.asked
        XCTAssertTrue(asked.isEmpty)
    }

    func testAFingerOnItsWayDoesNotMeetTheButton() async {
        let computer = Computer([.stopped]), stopping = stopping()
        stopping.show("t2")
        watch.pass(Stopping.settling - 0.01)
        let early = await stopping.stop(her, from: computer)
        XCTAssertFalse(early)
        watch.pass(0.01)
        let took = await stopping.stop(her, from: computer)
        XCTAssertTrue(took)
        let asked = await computer.asked
        XCTAssertEqual(asked.map(\.turn), ["t2"])
    }

    func testALostWordIsAskedForAgainWithTheSameID() async {
        let computer = Computer([.noAnswer, .noAnswer, .stopped]), stopping = stopping()
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .stopped)
        let asked = await computer.asked
        XCTAssertEqual(asked.count, 3)
        XCTAssertEqual(Set(asked.map(\.id)).count, 1)
    }

    func testWhatNobodyKnowsIsNeverTriedAgain() async {
        for results in [[StopResult.uncertain], []] {
            let computer = Computer(results), stopping = stopping()
            await stopping.stop(her, from: computer)
            XCTAssertEqual(stopping.phase, .unsure)
            stopping.show("t1") // the next readings say the same
            let before = await computer.asked.count
            let again = await stopping.stop(her, from: computer)
            XCTAssertFalse(again || stopping.isPossible)
            let after = await computer.asked.count
            XCTAssertEqual(after, before)
        }
    }

    func testAClockAfterALostWordIsStillADoubt() async {
        for refusal in [StopResult.clock, .notPossible, .unsigned] {
            let computer = Computer([.noAnswer, refusal, refusal]), stopping = stopping()
            await stopping.stop(her, from: computer)
            XCTAssertEqual(stopping.phase, .unsure, "the first key may have been pressed")
            XCTAssertFalse(stopping.isPossible)
        }
    }

    func testOnlyTheClockMayBeTriedAgain() async {
        for why in [StopResult.question, .notPossible] {
            let computer = Computer([why, .stopped]), stopping = stopping()
            await stopping.stop(her, from: computer)
            XCTAssertEqual(stopping.phase, .failed(why))
            let again = await stopping.stop(her, from: computer)
            XCTAssertFalse(again)
        }
        let computer = Computer([.clock, .stopped]), stopping = stopping()
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .failed(.clock))
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .stopped)
    }

    func testAWordAboutTheTurnBeforeSaysNothingAboutThisOne() async {
        let computer = Computer([.uncertain]), stopping = stopping()
        await computer.before { stopping.show("t2") }
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.turn, "t2")
        XCTAssertEqual(stopping.phase, .ready)
    }

    func testAReadingThatComesBeforeTheWordDoesNotSwallowIt() async {
        let computer = Computer([.stopped]), stopping = stopping()
        await computer.before { stopping.show(nil) }
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .stopped)
    }

    func testSheWasDoneBefore() async {
        let computer = Computer([.over]), stopping = stopping()
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .failed(.over), "no button and no sign of success: this tap has stopped nobody")
        stopping.show(nil, asked: watch.now + 1)
        XCTAssertFalse(stopping.isPossible)
    }

    /// Found in an evening of use: a tap that came too late was answered "over", the page said "stopped", and she worked on.
    func testNoWordCountsMoreThanWhatSheDoes() async {
        for (word, said) in [(StopResult.over, Stopping.Phase.failed(.over)), (.stopped, .stopped)] {
            let computer = Computer([word, .stopped]), stopping = stopping()
            let before = watch.now
            watch.pass(1)
            await stopping.stop(her, from: computer)
            XCTAssertEqual(stopping.phase, said)
            XCTAssertFalse(stopping.isPossible)
            stopping.show("t1", asked: before)
            stopping.show("t1", asked: watch.now)
            XCTAssertEqual(stopping.phase, said, "that reading was under way before the word came")
            watch.pass(2)
            stopping.show("t1", asked: watch.now)
            XCTAssertEqual(stopping.phase, .goesOn)
            XCTAssertTrue(stopping.isPossible, "the button is back")
            let early = await stopping.stop(her, from: computer)
            XCTAssertFalse(early, "it came under a finger")
            let count = await computer.asked.count
            XCTAssertEqual(count, 1, "and nobody tries again by themselves")
            watch.pass(Stopping.settling)
            await stopping.stop(her, from: computer)
            stopping.show(nil, asked: watch.now + 1)
            XCTAssertEqual(stopping.phase, .stopped, "now it is true")
            stopping.show(nil, asked: watch.now + 3)
            XCTAssertEqual(stopping.phase, .stopped)
            let ids = await Set(computer.asked.map(\.id))
            XCTAssertEqual(ids.count, 2, "another wish has another id")
        }
    }

    func testTooLateMeansThatNothingWasPressed() async {
        let computer = Computer([.late, .stopped]), stopping = stopping()
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .failed(.late))
        XCTAssertTrue(stopping.isPossible)
        await stopping.stop(her, from: computer)
        XCTAssertEqual(stopping.phase, .stopped)
        let doubt = Computer([.noAnswer, .late, .late]), other = self.stopping()
        await other.stop(her, from: doubt)
        XCTAssertEqual(other.phase, .unsure, "it is said about the second try, and the first may have been pressed")
        XCTAssertFalse(other.isPossible)
    }

    // MARK: the shared examples

    private func vector(_ name: String) throws -> [String: Any] {
        var folder = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { folder.deleteLastPathComponent() }
        return try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: folder.appendingPathComponent("tests/contract/v2/\(name).json"))) as? [String: Any])
    }

    func testTheCallIsTheOneOfTheExample() throws {
        let request = try XCTUnwrap(vector("stop")["request"] as? [String: Any])
        XCTAssertEqual(request["path"] as? String, "/v2/stop")
        let body = try XCTUnwrap(request["body"] as? [String: String])
        let mine = ComputerSource.Stop(id: try XCTUnwrap(body["id"]), pin: try XCTUnwrap(body["pin"]), process: try XCTUnwrap(body["process"]), turn: try XCTUnwrap(body["turn"]))
        XCTAssertEqual(try JSONSerialization.jsonObject(with: JSONEncoder().encode(mine)) as? [String: String], body)
    }

    func testTheTurnIsReadOnlyWhileSheWorks() throws {
        let data = try XCTUnwrap(((vector("agents")["reply"] as? [String: Any])?["body"] as? [String: Any])?["data"] as? [String: Any])
        let groups = try JSONDecoder().decode([SessionGroup].self, from: JSONSerialization.data(withJSONObject: data["sessions"]!))
        XCTAssertEqual(groups.first?.panes.map { $0.reach?.turn }, ["1797801012345", nil, nil])
    }

    func testOnTheSampleHive() async throws {
        let source = try SampleSource(.bundled(), language: .en, now: { [watch] in watch.now })
        func reach(_ name: String) async throws -> (AgentReach?, PaneState?) {
            let pane = try await source.read().sessions.flatMap(\.panes).first { $0.name == name }
            return (pane?.reach, pane?.state)
        }
        let (works, _) = try await reach("ios-builder")
        let agent = try XCTUnwrap(works?.agent), turn = try XCTUnwrap(works?.turn)
        let other = await source.stop("another", of: agent, id: UUID())
        XCTAssertEqual(other, .over)
        let result = await source.stop(turn, of: agent, id: UUID())
        XCTAssertEqual(result, .stopped)
        let (rests, state) = try await reach("ios-builder")
        XCTAssertNil(rests?.turn)
        XCTAssertEqual(state, .idle)
        watch.pass(100)
        let (_, later) = try await reach("ios-builder")
        XCTAssertEqual(later, .idle, "stopped work does not finish by itself")
        let talk = try await source.talk(with: agent, .latest)
        XCTAssertNil(talk.doing)
        // After it she listens again.
        let said = await source.say("go on", to: agent, id: UUID())
        XCTAssertEqual(said, .sent)
        let (again, _) = try await reach("ios-builder")
        XCTAssertNotNil(again?.turn)
        XCTAssertNotEqual(again?.turn, turn)
    }
}
