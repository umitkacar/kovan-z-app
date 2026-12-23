import XCTest
@testable import KovanKit

final class SampleScriptTests: XCTestCase {
    private func script() throws -> SampleScript { try .bundled() }
    private func agent(_ name: String) throws -> SampleScript.Agent {
        try XCTUnwrap(script().agents.first { $0.name == name })
    }

    func testTheSampleHiveHasOneQuestionAndEveryState() throws {
        let agents = try script().agents
        XCTAssertEqual(Set(agents.map(\.name)).count, 7)
        XCTAssertEqual(Dictionary(grouping: agents, by: \.state).mapValues(\.count), [.blocked: 1, .working: 3, .done: 2, .idle: 1])
        for agent in agents {
            XCTAssertEqual(agent.question != nil, agent.state == .blocked, agent.name)
            XCTAssertEqual(agent.finishes?.afterS != nil, agent.state == .working, "\(agent.name): work ends, so a message can go")
            XCTAssertEqual(agent.recap.bar.last?.state, agent.state, agent.name)
            XCTAssertEqual(agent.talk.map(\.agoS), agent.talk.map(\.agoS).sorted(by: >), agent.name)
            for line in agent.talk { XCTAssertTrue((line.text == nil) != (line.work == nil), agent.name) }
        }
    }

    func testEveryAnswerHasAnOutcomeAndNoOtherNumberHasOne() throws {
        let question = try XCTUnwrap(agent("release-notes").question)
        XCTAssertEqual(question.choices.map(\.n), [1, 2, 3])
        XCTAssertEqual(question.outcome(of: 1)?.state, .done)
        XCTAssertEqual(question.outcome(of: 2), question.outcome(of: 1), "always allow ends like allow")
        XCTAssertEqual(question.outcome(of: 3)?.state, .idle)
        XCTAssertNil(question.outcome(of: 4))
    }

    func testAnswersThatPointAtEachOtherEnd() throws {
        let json = """
        {"title": {"en": "a", "tr": "b"}, "command": "c", "choices": [
          {"n": 1, "role": "allow", "label": {"en": "a", "tr": "b"}, "then": {"same_as": 2}},
          {"n": 2, "role": "deny", "label": {"en": "a", "tr": "b"}, "then": {"same_as": 1}}]}
        """
        XCTAssertNil(try JSONDecoder().decode(SampleScript.Question.self, from: Data(json.utf8)).outcome(of: 1))
    }

    func testATextInOneLanguageIsRefused() {
        XCTAssertThrowsError(try JSONDecoder().decode(SampleScript.Text.self, from: Data(#"{"en": "Allow"}"#.utf8)))
    }

    func testAnUnknownBeatIsRefused() {
        for beat in [#"["jump", 3]"#, #"["spin", 0]"#, #"["count", -1]"#] {
            XCTAssertThrowsError(try JSONDecoder().decode(SampleScript.Beat.self, from: Data(beat.utf8)), beat)
        }
    }

    func testTheTerminalSpeaksTheLanguageOfTheApp() throws {
        let script = try script(), agent = try agent("release-notes")
        let en = SampleTerminal(agent, in: script, language: .en).frame(at: 60).printed
        let tr = SampleTerminal(agent, in: script, language: .tr).frame(at: 60).printed
        XCTAssertTrue(en.contains("May I run this?") && !en.contains("İzin"))
        XCTAssertTrue(tr.contains("İzin veriyor musunuz?") && !tr.contains("May I"))
    }

    func testNothingIsPrintedBeforeItsMoment() throws {
        let terminal = SampleTerminal(try agent("release-notes"), in: try script(), language: .en)
        XCTAssertFalse(terminal.frame(at: 0.899).printed.contains("swift test"))
        XCTAssertTrue(terminal.frame(at: 0.9).printed.contains("swift test"))
        XCTAssertFalse(terminal.frame(at: 2.299).printed.contains("110 tests"))
        XCTAssertTrue(terminal.frame(at: 2.3).printed.contains("110 tests"))
    }

    func testTheCountEndsAndTheNextLineFollows() throws {
        let terminal = SampleTerminal(try agent("ios-builder"), in: try script(), language: .en)
        XCTAssertTrue(terminal.frame(at: 1).moving.hasSuffix("25/110 tests passed"))
        XCTAssertEqual(terminal.frame(at: 4.4).moving, "")
        XCTAssertTrue(terminal.frame(at: 4.4).printed.hasSuffix("110/110 tests passed\r\n"))
        XCTAssertFalse(terminal.frame(at: 4.699).printed.contains("SUCCEEDED"))
        XCTAssertTrue(terminal.frame(at: 4.7).printed.contains("SUCCEEDED"))
    }

    /// Sent step by step, the terminal shows the same as when it is opened late.
    func testStepsAndOneJumpShowTheSame() throws {
        let script = try script()
        for agent in script.agents {
            let terminal = SampleTerminal(agent, in: script, language: .tr)
            var shown = SampleTerminal.Frame(), sent: [UInt8] = []
            for step in 0...80 {
                let next = terminal.frame(at: Double(step) * 0.0997)
                sent += next.bytes(after: shown)
                shown = next
            }
            let late = terminal.frame(at: 80 * 0.0997).bytes(after: .init())
            XCTAssertEqual(screen(sent), screen(late), agent.name)
        }
    }

    func testTheMovingLineIsSentOncePerChange() throws {
        let terminal = SampleTerminal(try agent("team-planner"), in: try script(), language: .en)
        let now = terminal.frame(at: 1), next = terminal.frame(at: 1.1)
        XCTAssertTrue(String(decoding: now.bytes(after: .init()), as: UTF8.self).hasSuffix("Thinking\u{1B}[0m 2 s"))
        XCTAssertEqual(next.bytes(after: now), Array(next.moving.utf8), "only the line that moves")
        XCTAssertEqual(terminal.frame(at: 1.05).bytes(after: now), [], "the same picture is not sent twice")
    }

    func testTheExtrasCoverWhatAVisitorNeverSees() throws {
        let extras = try script().extras
        XCTAssertEqual(extras.map(\.refusal), ["agent_ended", "not_ready", nil])
        XCTAssertEqual(extras.map(\.hasTalk), [true, false, true])
        XCTAssertEqual(extras.last?.talk.last?.isCut, true)
        let visible = try script().agents
        XCTAssertTrue(visible.allSatisfy { $0.refusal == nil && $0.hasTalk && !$0.talk.contains(where: \.isCut) })
        XCTAssertTrue(Set(visible.map(\.name)).isDisjoint(with: extras.map(\.name)))
    }

    func testAnAgentAnswersOrRefuses() {
        let both = #"{"name":"a","program":"b","state":"idle","task":{"en":"a","tr":"b"},"talk":[],"recap":{"line":{"en":"a","tr":"b"},"bar":[]},"terminal":[]"#
        XCTAssertThrowsError(try JSONDecoder().decode(SampleScript.Agent.self, from: Data((both + "}").utf8)))
        XCTAssertThrowsError(try JSONDecoder().decode(SampleScript.Agent.self, from: Data((both + #","sends":"not_ready","reply":{"en":"a","tr":"b"}}"#).utf8)))
        XCTAssertNoThrow(try JSONDecoder().decode(SampleScript.Agent.self, from: Data((both + #","sends":"not_ready"}"#).utf8)))
    }

    func testAStillTerminalSendsNothing() throws {
        let terminal = SampleTerminal(try agent("help-desk"), in: try script(), language: .en)
        XCTAssertEqual(terminal.frame(at: 9).bytes(after: terminal.frame(at: 1)), [])
    }

    func testAnyMomentIsSafe() throws {
        let script = try script()
        for agent in script.agents {
            let terminal = SampleTerminal(agent, in: script, language: .en)
            for moment in [-1, .nan, .infinity, 1e18] { _ = terminal.frame(at: moment) }
            XCTAssertEqual(terminal.frame(at: -5), terminal.frame(at: 0))
        }
    }

    /// The lines a person sees: carriage return with "clear line" starts the line again.
    private func screen(_ bytes: [UInt8]) -> [String] {
        String(decoding: bytes, as: UTF8.self).replacingOccurrences(of: "\r\n", with: "\n")
            .split(separator: "\n", omittingEmptySubsequences: false)
            .map { String($0).components(separatedBy: "\r\u{1B}[2K").last ?? "" }
    }
}
