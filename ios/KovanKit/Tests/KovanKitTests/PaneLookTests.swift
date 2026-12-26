import KovanKit
import XCTest

final class PaneLookTests: XCTestCase {
    /// Whoever comes for a question lands at its card, if there is one that can be answered.
    func testAQuestionHasACardOnlyWhenItCanBeAnsweredThere() {
        func pane(_ question: Question?, asks: Bool = true) -> Pane {
            Pane(id: "%1", name: "ada", agent: "claude", state: .blocked, reach: AgentReach(agent: AgentID(pin: "p", process: "1.1"), talk: true, asks: asks, question: question))
        }
        let yes = Question.Choice(n: 1, label: "Yes", role: .allow), no = Question.Choice(n: 2, label: "No", role: .deny)
        XCTAssertTrue(pane(Question(hash: "h", title: "Run it?", command: "ls", choices: [yes, no])).asksOnCard)
        XCTAssertTrue(pane(Question(hash: "h", title: "Run it?", command: "ls", isCut: true, choices: [yes, no])).asksOnCard, "there is still a No")
        XCTAssertFalse(pane(Question(hash: "h", title: "Run it?", isAnswerable: false, choices: [yes, no])).asksOnCard)
        XCTAssertFalse(pane(nil).asksOnCard, "nobody could name it")
        let plain = HiveTarget(computer: "c", session: "s", pane: "%1", title: "ada"), card = HiveTarget(computer: "c", session: "s", pane: "%1", title: "ada", atQuestion: true)
        XCTAssertNotEqual(plain, card, "an open page of hers begins anew at the card")
        XCTAssertTrue(plain.leads(to: card))
        XCTAssertFalse(plain.leads(to: HiveTarget(computer: "d", session: "s", pane: "%1", title: "ada")))
    }

    /// "The agent has ended" is said of nobody who may be at work.
    func testSheHasEndedOnlyWhenAWholeReadingIsWithoutHer() throws {
        let ada = AgentID(pin: "p", process: "1.1")
        func group(_ agents: AgentID?...) -> SessionGroup {
            SessionGroup(session: "work", panes: agents.enumerated().map { n, agent in
                Pane(id: "%\(n)", name: "a\(n)", agent: "claude", state: .idle, reach: agent.map { AgentReach(agent: $0, talk: true) })
            })
        }
        XCTAssertFalse(ada.hasEnded(in: nil), "the computer has not answered yet")
        XCTAssertTrue(ada.hasEnded(in: []), "nobody is there any more")
        XCTAssertFalse(ada.hasEnded(in: [group(ada)]))
        XCTAssertTrue(ada.hasEnded(in: [group(AgentID(pin: "p", process: "2.2"))]), "another one is in her place")
        XCTAssertFalse(ada.hasEnded(in: [group(AgentID(pin: "p", process: nil))]), "nobody knows who that is")
        XCTAssertFalse(ada.hasEnded(in: [group(nil)]))
        let closed = try JSONDecoder().decode(SessionGroup.self, from: Data(#"{"session":"garden","panes":[],"unavailable":true}"#.utf8))
        XCTAssertFalse(ada.hasEnded(in: [group(AgentID(pin: "q", process: "3.3")), closed]), "she may be in the one that cannot be read")
    }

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

    func testOneWhoHasStoppedAtAnErrorNeedsAPerson() {
        func pane(_ state: PaneState, _ detail: String?) -> Pane { Pane(id: "%1", name: "a", agent: "claude", state: state, detail: detail, attention: true) }
        let she = pane(.unknown, "last_turn_failed")
        XCTAssertEqual([she.look.word, "\(she.look.tone)", "\(she.look.bee)"], ["turn failed", "coral", "calling"])
        XCTAssertEqual([she.hasFailed, she.needsPerson, she.look.needsPerson, she.look.unseen, she.look.dimmed], [true, true, true, false, false])
        for other in [pane(.unknown, nil), pane(.unknown, "composer_has_text"), pane(.idle, "last_turn_failed"), pane(.working, nil)] {
            XCTAssertFalse(other.hasFailed || other.needsPerson, "\(other.state) \(other.detail ?? "-")")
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

    /// The owner of the app names folders in Turkish: over the first agent that he began from the phone stood "kovan-Bah-e-I-klar".
    func testTheHeadingHasTheLettersOfTheFolder() {
        // The computer says a window with its place before the name: "0 Bahçe Işıkları".
        func heading(_ session: String, _ windows: String...) -> String {
            SessionGroup(session: session, panes: windows.enumerated().map { Pane(id: "%\($0.offset)", name: $0.element, window: "0 " + $0.element, agent: "claude", state: .idle) }).heading
        }
        XCTAssertEqual(heading("kovan-Bah-e-I-klar", "Bahçe Işıkları"), "Bahçe Işıkları")
        XCTAssertEqual(heading("kovan-Bah-e-I-klar-2", "Bahçe Işıkları-2"), "Bahçe Işıkları-2")
        XCTAssertEqual(heading("kovan-garden", "garden"), "garden")
        XCTAssertEqual(heading("kovan-task", "çöğüş"), "çöğüş", "no plain letter is left of it")
        XCTAssertEqual(heading("kovan-task-3", "çöğüş-3"), "çöğüş-3")
        XCTAssertEqual(heading("kovan-build-2", "build-2"), "build-2", "a folder that ends with a number")
        XCTAssertEqual(heading("kovan-m-teri-paneli-i-in-uzun-bir-kl", "müşteri paneli için uzun bir k"), "müşteri paneli için uzun bir k")
        XCTAssertEqual(heading("kovan-m-teri-paneli-i-in-uzun-bir-kl-2", "müşteri paneli için uzun bir k-2"), "müşteri paneli için uzun bir k-2")
        XCTAssertEqual(heading("kovan-2024", "2024"), "2024")
        XCTAssertEqual(heading("kovan-task-2", "-2"), "kovan-task-2", "a window without a name of its own")
        // Not begun from a phone, renamed, or shared by several: the session keeps its own name.
        XCTAssertEqual(heading("work", "Bahçe"), "work")
        XCTAssertEqual(heading("kovan-garden", "bank"), "kovan-garden")
        XCTAssertEqual(heading("kovan-garden", "çöğüş"), "kovan-garden")
        XCTAssertEqual(heading("kovan-garden-2", "garden-3"), "kovan-garden-2")
        XCTAssertEqual(heading("kovan-garden", "garden", "garden"), "kovan-garden")
        XCTAssertEqual(heading("kovan-garden", ""), "kovan-garden")
        XCTAssertEqual(heading("kovan-garden"), "kovan-garden")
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
