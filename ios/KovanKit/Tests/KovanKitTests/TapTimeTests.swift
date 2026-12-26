@testable import KovanKit
import XCTest

/// Every loop that asks again gives all its tries the time of the one tap, where that has one.
@MainActor
final class TapTimeTests: XCTestCase {
    /// It never says a word, and each first call outlasts the tap. It writes down whether the tap was over when it was asked.
    private actor Silent: AgentSource {
        private(set) var over: [Bool?] = [], first: [Bool?] = []
        private func ask() async {
            over.append(TapTime.current?.isOver)
            first.append(TapTime.current?.goesFirst)
            if over.count == 1 { try? await Task.sleep(for: .milliseconds(1200)) }
        }
        func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult { await ask(); return .noAnswer }
        func stop(_ turn: String, of agent: AgentID, id: UUID) async -> StopResult { await ask(); return .noAnswer }
        func close(_ agent: AgentID, seen: String, id: UUID) async -> CloseResult { await ask(); return .noAnswer }
        func begin(in project: String, id: UUID) async -> BeginResult { await ask(); return .noAnswer }
        func projects() async throws -> [Project] { try JSONDecoder().decode([Project].self, from: Data(#"[{"id":"p","name":"p","asks":true}]"#.utf8)) }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { await ask(); return .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw KovanError.notFound }
    }
    private let her = AgentID(pin: "1.2.3", process: "70.99")
    private let counts = Duration.seconds(1), pause = Duration.milliseconds(1)

    func testAnAnswer() async {
        let source = Silent(), answering = Answering(now: { Date() }, pause: pause, counts: counts)
        answering.show(Question(hash: "a", title: "May I?", choices: [.init(n: 1, label: "Yes", role: .allow)]), of: her)
        try? await Task.sleep(for: .seconds(Answering.settling + 0.05))
        let took = await answering.answer(1, to: "a", from: source), over = await source.over
        XCTAssertTrue(took)
        XCTAssertEqual(over, [false, true, true])
        XCTAssertEqual(answering.phase, .unsure)

        let other = Silent(), no = Answering(now: { Date() }, pause: pause, counts: counts)
        no.show(Question(hash: "a", title: "May I?", choices: [.init(n: 1, label: "Yes", role: .allow), .init(n: 2, label: "No", role: .deny)]), of: her)
        try? await Task.sleep(for: .seconds(Answering.settling + 0.05))
        await no.answer(2, to: "a", from: other)
        let never = await other.over, first = await other.first
        XCTAssertEqual(never, [false, false, false], "a no is better late than never")
        XCTAssertEqual(first, [true, true, true])
    }

    func testAStop() async {
        let source = Silent(), stopping = Stopping(now: { Date() }, pause: pause)
        stopping.show("t")
        try? await Task.sleep(for: .seconds(Stopping.settling + 0.05))
        await stopping.stop(her, from: source)
        let over = await source.over, first = await source.first
        XCTAssertEqual(over, [false, false, false], "a stop is better late than never")
        XCTAssertEqual(first, [true, true, true])
        XCTAssertEqual(stopping.phase, .unsure)
    }

    func testAnEnd() async {
        let source = Silent(), ending = Ending(now: { Date() }, pause: pause, counts: counts)
        ending.ask("w")
        try? await Task.sleep(for: .seconds(Ending.settling + 0.05))
        await ending.end(her, from: source)
        let over = await source.over
        XCTAssertEqual(over, [false, true, true])
    }

    func testAStart() async {
        let source = Silent(), beginning = Beginning(source, pause: pause, counts: counts)
        await beginning.look(last: nil)
        await beginning.start()
        let over = await source.over
        XCTAssertEqual(over, [false, true, true])
        XCTAssertEqual(beginning.phase, .unsure)
    }

    /// What may wait bears no time: a message is hers whenever she can read it.
    func testAMessageHasNoSuchTime() async {
        let source = Silent()
        _ = await source.say("x", to: her, id: UUID())
        let over = await source.over
        XCTAssertEqual(over, [nil])
        XCTAssertEqual(TapTime.counts, .seconds(30), "docs/contract-v2.md")
    }
}
