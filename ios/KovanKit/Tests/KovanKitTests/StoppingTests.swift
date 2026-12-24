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
