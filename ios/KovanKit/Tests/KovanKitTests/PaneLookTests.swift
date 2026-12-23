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
