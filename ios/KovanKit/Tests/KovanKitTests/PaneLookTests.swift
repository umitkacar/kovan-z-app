import KovanKit
import XCTest

final class PaneLookTests: XCTestCase {
    func testEveryStateWithAndWithoutAttention() {
        let expected: [(PaneState, String, PaneLook.Tone, PaneLook.Bee, unseenWithAttention: Bool)] = [
            (.working, "working", .honey, .busy, true),
            (.blocked, "needs you", .coral, .calling, false),
            (.idle, "standby", .wax, .resting, true),
            (.done, "done", .leaf, .landed, true),
            (.down, "down", .dim, .none, false),
            (.unknown, "unknown", .gray, .none, true),
        ]
        XCTAssertEqual(Set(expected.map(\.0)), Set(PaneState.allCases), "a new state needs a row here")
        for (state, word, tone, bee, unseen) in expected {
            for attention in [false, true] {
                let look = PaneLook(state: state, attention: attention)
                let at = "\(state) attention=\(attention)"
                XCTAssertEqual(look.word, word, at)
                XCTAssertEqual(look.tone, tone, at)
                XCTAssertEqual(look.bee, bee, at)
                XCTAssertEqual(look.unseen, attention && unseen, at)
                XCTAssertEqual(look.needsPerson, state == .blocked, at)
                XCTAssertEqual(look.dimmed, state == .down || state == .unknown, at)
            }
        }
    }

    /// Her turn has ended and a program that she started runs on. She rests, takes a text, and says what runs.
    func testAProgramBehindHerIsNoWork() throws {
        func pane(_ state: String, _ mode: String?) throws -> Pane {
            let row = ["id": "%1", "state": state, "agent": "claude"].merging(mode.map { ["work_mode": $0] } ?? [:]) { $1 }
            return try JSONDecoder().decode(Pane.self, from: JSONSerialization.data(withJSONObject: row))
        }
        let behind = try pane("working", "background")
        XCTAssertEqual([behind.state], [.idle])
        XCTAssertEqual([behind.look.word], ["background"])
        XCTAssertEqual(behind.look.bee, .resting)
        // Her own note says nothing of it here: whoever closes her is told all the same that the program ends with her.
        XCTAssertNil(behind.reach)
        XCTAssertEqual([behind.leavesAProgram, try pane("idle", nil).leavesAProgram, try pane("working", nil).leavesAProgram], [true, false, false])
        // Helpers of her own work for her: that is her work. And no other state is changed by the word.
        for (state, mode) in [("working", nil), ("working", "waiting"), ("working", "of a later KOVAN"), ("blocked", "background"), ("done", "background")] {
            let other = try pane(state, mode)
            XCTAssertEqual(other.state.rawValue, state)
            XCTAssertNotEqual(other.look.word, "background", state)
        }
    }

    private func labels(_ panes: [(id: String, name: String, window: String)]) throws -> [String: String] {
        let rows = panes.map { ["id": $0.id, "name": $0.name, "window": $0.window] }
        let data = try JSONSerialization.data(withJSONObject: ["session": "work", "panes": rows])
        return try JSONDecoder().decode(SessionGroup.self, from: data).paneLabels
    }

    func testAnAutomaticNameGivesWayToTheWindowName() throws {
        XCTAssertEqual(try labels([
            ("%1", "codex %1", "10 docs-writer"),
            ("%2", "claude %2", "3 release notes"),
            ("%3", "my reviewer", "4 review"),
            ("%4", "claude %4", "5 "),
            ("%5", "claude %5", ""),
            ("%6", "%6", "6 tests"),
            ("%7", "claude %17", "7 other"),
            ("%8", "build%8", "8 builds"),
            ("%9", "claude %9", "my docs"),
        ]), ["%1": "docs-writer", "%2": "release notes", "%3": "my reviewer", "%4": "claude %4",
             "%5": "claude %5", "%6": "tests", "%7": "claude %17", "%8": "build%8",
             "%9": "my docs"])
    }

    func testNamesThatLookTheSameAreToldApart() throws {
        XCTAssertEqual(try labels([("%1", "ada", "0 a"), ("%2", "ada\u{200B}", "1 b"), ("%3", " ada ", "2 c"), ("%4", "a\u{200D}da", "3 d")]),
                       ["%1": "ada %1", "%2": "ada %2", "%3": "ada %3", "%4": "a da"], "a sign in the middle is seen as a space")
        XCTAssertEqual(try labels([("%1", "docs  writer", "0 a"), ("%2", "docs writer", "1 b")]), ["%1": "docs writer %1", "%2": "docs writer %2"])
        XCTAssertEqual(try labels([("%1", "\u{200B}\u{2060}", "0 a")]), ["%1": "%1"], "a name that nobody can see")
    }

    func testWhateverHidesInANameIsFound() throws {
        for sign in ["\u{2800}", "\u{206A}", "\u{FFF9}", "\u{17B4}", "\u{1D173}", "\u{E000}", "\u{00AD}", "\u{FE0F}", "\u{E0041}", "\u{3164}", "\u{FFFC}", "\u{2028}", "\u{0007}"] {
            let code = String(sign.unicodeScalars.first!.value, radix: 16)
            XCTAssertEqual(try labels([("%1", "ada", "0 a"), ("%2", "ada" + sign, "1 b")]), ["%1": "ada %1", "%2": "ada %2"], code)
        }
        XCTAssertEqual(Display.seen("Ağaç, çöğür · 東京 é %2"), "Ağaç, çöğür · 東京 é %2", "what can be seen stays")
    }

    func testAChosenNameCannotPassForAnother() throws {
        let three = try labels([("%1", "ada", "0 a"), ("%2", "ada", "1 b"), ("%3", "ada %2", "2 c")])
        XCTAssertEqual(three, ["%1": "ada %1", "%2": "ada %2 %2", "%3": "ada %2 %3"])
        let four = try labels([("%1", "ada", "0 a"), ("%2", "ada", "1 b"), ("%3", "ada %2", "2 c"), ("%4", "ada %2 %2", "3 d")])
        XCTAssertEqual(Set(four.values).count, 4, "\(four)")
    }

    func testOnlyPanesWithAnAgentAreInTheHive() throws {
        let group = try JSONDecoder().decode(SessionGroup.self, from: Data(#"""
        {"session":"work","panes":[
         {"id":"%1","name":"claude %1","window":"0 a","agent":"claude","state":"idle"},
         {"id":"%2","name":"bash %2","window":"1 b","agent":null,"state":"unknown"},
         {"id":"%3","name":"bash %3","window":"2 c","state":"unknown"},
         {"id":"%4","name":"bash %4","window":"3 d","agent":"","state":"unknown"},
         {"id":"%5","name":"codex %5","window":"4 e","agent":"codex","state":"down"}]}
        """#.utf8))
        XCTAssertEqual(group.agentPanes.map(\.id), ["%1", "%5"])
        XCTAssertEqual(group.otherPaneCount, 3)
    }

    func testAWorkerKeepsHerBeeWhenAnotherPaneGetsTheSameName() throws {
        func group(_ json: String) throws -> SessionGroup {
            try JSONDecoder().decode(SessionGroup.self, from: Data(#"{"session":"work","panes":[\#(json)]}"#.utf8))
        }
        let given = #"{"id":"%1","name":"docs","window":"0 a"}"#, automatic = #"{"id":"%3","name":"claude %3","window":"2 docs"}"#
        let alone = try group(given), together = try group(given + "," + #"{"id":"%2","name":"docs","window":"1 b"},"# + automatic)
        XCTAssertEqual(alone.paneLabels["%1"], "docs")
        XCTAssertEqual(together.paneLabels["%1"], "docs %1", "the label may change")
        for pane in alone.panes + together.panes {
            XCTAssertEqual(pane.ownName, "docs", pane.id)
            XCTAssertEqual(pane.workerKind, WorkerKind(for: "docs"), pane.id)
        }
        // The case only proves something if the label would have given another bee.
        XCTAssertNotEqual(WorkerKind(for: "docs %1"), WorkerKind(for: "docs"))
    }

    func testPanesThatWouldReadTheSameKeepTheirID() throws {
        XCTAssertEqual(try labels([
            ("%1", "claude %1", "0 work"),
            ("%2", "codex %2", "0 work"),
            ("%3", "claude %3", "1 docs"),
            ("%4", "docs", "2 misc"),
        ]), ["%1": "work %1", "%2": "work %2", "%3": "docs %3", "%4": "docs"])
        // A person may give one name twice; an automatic name that falls back to itself is not such a case.
        XCTAssertEqual(try labels([
            ("%1", "docs", "0 a"),
            ("%2", "docs", "1 b"),
            ("%3", "build", "2 c"),
        ]), ["%1": "docs %1", "%2": "docs %2", "%3": "build"])
    }
}
