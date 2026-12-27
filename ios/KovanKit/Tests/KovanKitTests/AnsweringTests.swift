@testable import KovanKit
import XCTest

@MainActor
final class AnsweringTests: XCTestCase {
    private final class Watch: @unchecked Sendable {
        private let lock = NSLock()
        private var date = Date(timeIntervalSince1970: 1_800_000_000)
        var now: Date { lock.withLock { date } }
        func pass(_ seconds: TimeInterval) { lock.withLock { date += seconds } }
    }

    /// A computer whose answers are written down before. It remembers what it was asked.
    private actor Computer: AgentSource {
        struct Asked: Equatable { let n: Int, hash: String, id: UUID }
        var results: [AnswerResult]
        var asked: [Asked] = []
        var meanwhile: (@MainActor @Sendable () -> Void)?
        init(_ results: [AnswerResult]) { self.results = results }
        func before(_ act: @escaping @MainActor @Sendable () -> Void) { meanwhile = act }
        func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult {
            asked.append(Asked(n: n, hash: hash, id: id))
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
    private func question(_ hash: String) -> Question {
        Question(hash: hash, title: "May I run this?", command: "swift test",
                 choices: [.init(n: 1, label: "Yes", role: .allow), .init(n: 2, label: "No", role: .deny)])
    }
    private func answering(_ hash: String = "a") -> Answering {
        let answering = Answering(now: { [watch] in watch.now }, pause: .milliseconds(1))
        answering.show(question(hash), of: her)
        watch.pass(Answering.settling)
        return answering
    }

    /// Somebody sets the clock of the phone back while the buttons stand there.
    func testAClockThatIsSetBackKeepsNoButtonFromAnswering() async {
        final class Tick: @unchecked Sendable { var now = ContinuousClock.now }
        let tick = Tick()
        let one = Answering(now: { [watch] in watch.now }, steady: { [tick] in tick.now }, pause: .milliseconds(1))
        one.show(question("a"), of: her)
        watch.pass(-3600)
        let early = await one.answer(1, to: "a", from: Computer([.sent]))
        XCTAssertFalse(early, "the moment of rest holds all the same")
        tick.now += .seconds(1)
        let went = await one.answer(1, to: "a", from: Computer([.sent]))
        XCTAssertTrue(went)
    }

    /// "$" stands before whatever a yes lets run, and not before her own question.
    func testWhatAYesLetsRunLooksLikeACommand() throws {
        func runs(_ kind: String?, answerable: Bool = true, roles: [String] = ["allow", "deny"], command: String = "x") throws -> Bool {
            var one: [String: Any] = ["hash": "h", "title": "May I?", "command": command, "command_cut": false, "command_altered": false, "answerable": answerable,
                                      "choices": roles.enumerated().map { ["n": $0.offset + 1, "label": "words", "role": $0.element] }]
            one["kind"] = kind
            return try JSONDecoder().decode(Question.self, from: JSONSerialization.data(withJSONObject: one)).runs
        }
        for answerable in [true, false] {
            XCTAssertTrue(try runs("permission", answerable: answerable))
            XCTAssertTrue(try runs(nil, answerable: answerable), "an older computer knew permissions alone")
            XCTAssertFalse(try runs("choice", answerable: answerable))
            XCTAssertFalse(try runs("plan", answerable: answerable))
        }
        XCTAssertTrue(try runs("something new"), "nobody knows it, and a yes lets it go on")
        XCTAssertTrue(try runs("something new", roles: ["other", "deny"]))
        XCTAssertFalse(try runs("something new", answerable: false))
        XCTAssertFalse(try runs("something new", roles: ["deny"]))
        XCTAssertFalse(try runs("something new", command: "a\u{202E}b"), "it cannot be allowed")
    }

    func testTwoWordsSayItOnlyWhenNothingIsLeftOut() {
        func isPlain(_ roles: Question.Choice.Role...) -> Bool {
            Question(hash: "h", title: "May I?", choices: roles.enumerated().map { .init(n: $0.offset + 1, label: "words \($0.offset)", role: $0.element) }).isPlainPermission
        }
        XCTAssertTrue(isPlain(.allow, .deny))
        XCTAssertTrue(isPlain(.allow, .always, .deny))
        XCTAssertFalse(isPlain(.allow, .allow, .deny), "a second yes would not be shown")
        XCTAssertFalse(isPlain(.allow, .deny, .deny))
        XCTAssertFalse(isPlain(.allow, .always, .always, .deny))
        XCTAssertFalse(isPlain(.allow, .deny, .other))
        XCTAssertFalse(isPlain(.allow, .always))
    }

    func testOneTapIsOneAnswer() async {
        let computer = Computer([.sent]), answering = answering()
        let took = await answering.answer(1, to: "a", from: computer)
        XCTAssertTrue(took)
        XCTAssertEqual(answering.phase, .sent(1))
        let again = await answering.answer(2, to: "a", from: computer)
        XCTAssertFalse(again, "the word has been given")
        let asked = await computer.asked
        XCTAssertEqual(asked.map(\.n), [1])
    }

    /// A computer of before calls a tap that came too late "another question". The same one stands there still.
    func testTheSameQuestionThatStandsThereCanBeAnswered() async {
        for word in [AnswerResult.questionChanged, .late] {
            let computer = Computer([word, .sent]), answering = answering(), before = watch.now
            watch.pass(1)
            await answering.answer(1, to: "a", from: computer)
            XCTAssertEqual(answering.phase, .failed(word))
            answering.show(question("a"), of: her, asked: before)
            XCTAssertEqual(answering.phase, .failed(word), "that reading was under way before the word came")
            watch.pass(2)
            answering.show(question("a"), of: her, isCertain: false, asked: watch.now)
            XCTAssertEqual(answering.phase, .failed(word), "nobody knows what stands there now")
            answering.show(question("a"), of: her, asked: watch.now)
            XCTAssertEqual(answering.phase, .failed(.late))
            XCTAssertTrue(answering.isFree)
            watch.pass(Answering.settling)
            await answering.answer(1, to: "a", from: computer)
            XCTAssertEqual(answering.phase, .sent(1))
            watch.pass(2)
            answering.show(question("a"), of: her, asked: watch.now)
            XCTAssertEqual(answering.phase, .sent(1), "her screen may lag behind her answer, and a second yes is never offered")
        }
        let doubt = Computer([.noAnswer, .late, .late]), answering = answering()
        await answering.answer(1, to: "a", from: doubt)
        XCTAssertEqual(answering.phase, .unsure, "it is said about the second try, and the first may have been given")
    }

    private func call(_ question: Question?, of agent: AgentID?, hasFailed: Bool = false) -> HiveCall {
        HiveCall(session: "work", pane: "%1", name: "her", asks: question?.title, question: question, agent: agent, others: 0, hasFailed: hasFailed)
    }

    /// A session got another name, and what stood against the yes is gone. It is the same question under the same hash.
    func testAYesThatComesLaterWaitsAMomentToo() async {
        func question(_ isAltered: Bool) -> Question {
            Question(hash: "a", title: "May I run this?", command: "swift test", isAltered: isAltered,
                     choices: [.init(n: 1, label: "Yes", role: .allow), .init(n: 2, label: "No", role: .deny)])
        }
        let answering = Answering(now: { [watch] in watch.now }, pause: .milliseconds(1)), computer = Computer([.sent, .sent])
        answering.show(question(true), of: her)
        watch.pass(60)
        answering.show(question(false), of: her)
        var went = await answering.answer(1, to: "a", from: computer)
        XCTAssertFalse(went, "the finger was on its way to the no")
        answering.show(question(false), of: her)
        watch.pass(Answering.settling)
        went = await answering.answer(1, to: "a", from: computer)
        XCTAssertTrue(went)
    }

    func testAnAnswerBelongsToTheAgentOfItsCard() async {
        let answering = answering(), computer = Computer([.sent, .sent])
        var went = await answering.answer(1, to: "a", of: AgentID(pin: "4.5.6", process: "1.1"), from: computer)
        XCTAssertFalse(went)
        went = await answering.answer(1, to: "a", of: her, from: computer)
        XCTAssertTrue(went)
        let asked = await computer.asked
        XCTAssertEqual(asked.count, 1)
    }

    /// Her screen still shows what was answered a moment ago, and the computer names no question any more.
    func testAnAnswerGivesNoSecondCard() async {
        let answering = answering(), wordless = call(nil, of: her)
        XCTAssertFalse(answering.isSettling(wordless), "nothing was answered")
        _ = await answering.answer(1, to: "a", from: Computer([.sent]))
        XCTAssertTrue(answering.isSettling(wordless))
        XCTAssertFalse(answering.isSettling(nil), "she waits no longer")
        XCTAssertFalse(answering.isSettling(call(question("b"), of: her)), "a question that can be read is a new one")
        XCTAssertFalse(answering.isSettling(call(nil, of: AgentID(pin: "4.5.6", process: "1.1"))), "somebody else")
        XCTAssertFalse(answering.isSettling(call(nil, of: her, hasFailed: true)), "an error has ended her turn")
        watch.pass(Answering.lets - 0.1)
        XCTAssertTrue(answering.isSettling(wordless))
        watch.pass(0.2)
        XCTAssertFalse(answering.isSettling(wordless), "she does wait for something else")
    }

    func testAReadingThatIsFasterThanTheWordOfTheComputerTakesNothingAway() async {
        let answering = answering(), wordless = call(nil, of: her), computer = Computer([.sent])
        var during = false
        await computer.before { during = answering.isSettling(wordless) }
        _ = await answering.answer(1, to: "a", from: computer)
        XCTAssertTrue(during)
        XCTAssertEqual(answering.phase, .sent(1))
    }

    /// The same in her talk, which hears of the question alone and whether her screen waits.
    func testInHerTalkTheAnswerStandsUntilHerScreenHasMovedOn() async {
        func answered() async -> Answering {
            let answering = answering()
            _ = await answering.answer(1, to: "a", from: Computer([.sent]))
            return answering
        }
        var one = await answered()
        one.show(nil, of: her, stillWaits: true)
        XCTAssertEqual(one.phase, .sent(1))
        XCTAssertEqual(one.underway?.hash, "a")
        watch.pass(Answering.lets + 0.1)
        one.show(nil, of: her, stillWaits: true)
        XCTAssertNil(one.underway, "she does wait for something else")
        one = await answered()
        one.show(nil, of: her)
        XCTAssertNil(one.underway, "she works again")
        one = await answered()
        one.show(question("b"), of: her, stillWaits: true)
        XCTAssertEqual(one.phase, .ready, "a new question comes at once")
        one = await answered()
        one.show(nil, of: AgentID(pin: "4.5.6", process: "1.1"), stillWaits: true)
        XCTAssertNil(one.underway, "somebody else")
    }

    func testAnAnswerThatDidNotGoHidesNothing() async {
        for result in [AnswerResult.uncertain, .late, .notPossible, .questionChanged] {
            let answering = answering()
            _ = await answering.answer(1, to: "a", from: Computer([result]))
            XCTAssertFalse(answering.isSettling(call(nil, of: her)), "\(result)")
        }
    }

    func testAThumbOnItsWayDoesNotMeetTheNextQuestion() async {
        let computer = Computer([.sent]), answering = answering()
        answering.show(question("b"), of: her)
        let old = await answering.answer(1, to: "a", from: computer)
        watch.pass(Answering.settling - 0.01)
        let tooSoon = await answering.answer(1, to: "b", from: computer)
        XCTAssertFalse(old || tooSoon)
        watch.pass(0.01)
        let late = await answering.answer(1, to: "a", from: computer)
        XCTAssertFalse(late, "a yes to the question before is no yes to this one")
        let now = await answering.answer(1, to: "b", from: computer)
        XCTAssertTrue(now)
        let asked = await computer.asked
        XCTAssertEqual(asked.map(\.hash), ["b"])
    }

    func testTheSameQuestionAgainKeepsWhatWasDone() async {
        let computer = Computer([.sent]), answering = answering()
        await answering.answer(1, to: "a", from: computer)
        answering.show(question("a"), of: her)
        XCTAssertEqual(answering.phase, .sent(1), "a reading that is a moment old still has it")
        answering.show(nil, of: her)
        XCTAssertEqual(answering.phase, .ready)
        XCTAssertNil(answering.question)
    }

    func testTheSameWordsOfAnotherAgentAreAnotherQuestion() async {
        let answering = answering()
        answering.show(question("a"), of: AgentID(pin: "other", process: "1.1"))
        let took = await answering.answer(1, to: "a", from: Computer([.sent]))
        XCTAssertFalse(took)
    }

    func testALostWordIsAskedForAgainWithTheSameID() async {
        let computer = Computer([.noAnswer, .noAnswer, .sent]), answering = answering()
        await answering.answer(1, to: "a", from: computer)
        XCTAssertEqual(answering.phase, .sent(1))
        let asked = await computer.asked
        XCTAssertEqual(asked.count, 3)
        XCTAssertEqual(Set(asked.map(\.id)).count, 1)
    }

    func testAClockAfterALostWordIsStillADoubt() async {
        let computer = Computer([.noAnswer, .clock, .unsigned]), answering = answering()
        await answering.answer(1, to: "a", from: computer)
        XCTAssertEqual(answering.phase, .unsure, "the first word may have arrived")
    }

    func testWhatNobodyKnowsIsNotCalledSent() async {
        for (results, calls) in [([AnswerResult.uncertain], 1), ([], Answering.tries)] {
            let computer = Computer(results), answering = answering()
            await answering.answer(1, to: "a", from: computer)
            XCTAssertEqual(answering.phase, .unsure)
            let again = await answering.answer(1, to: "a", from: computer)
            XCTAssertFalse(again, "never a second try by itself or by the thumb")
            let asked = await computer.asked
            XCTAssertEqual(asked.count, calls)
        }
    }

    func testABrokenLineDoesNotForgetAnAnswerOnItsWay() async {
        let computer = Computer([]), answering = answering()
        await computer.before { [her] in answering.show(nil, of: her, isCertain: false) }
        await answering.answer(1, to: "a", from: computer)
        XCTAssertEqual(answering.phase, .unsure, "the person reads that nobody knows")
        XCTAssertEqual(answering.underway?.hash, "a")
        answering.show(question("a"), of: her) // the line is back, and the question still stands
        XCTAssertEqual(answering.phase, .unsure)
        answering.show(nil, of: her) // a good reading: it is gone
        XCTAssertEqual(answering.phase, .ready)
        XCTAssertNil(answering.underway)
    }

    func testABrokenLineTakesTheButtonsAway() async {
        let computer = Computer([.clock]), answering = answering()
        XCTAssertNil(answering.underway, "nothing has left the phone")
        await answering.answer(1, to: "a", from: computer)
        XCTAssertEqual(answering.phase, .failed(.clock)) // here the person may try again, so buttons stand there
        XCTAssertNil(answering.underway)
        answering.show(nil, of: her, isCertain: false)
        let took = await answering.answer(1, to: "a", from: computer)
        XCTAssertFalse(took)
    }

    func testANoSaysWhyAndOnlyTheClockMayBeTriedAgain() async {
        for why in [AnswerResult.questionChanged, .agentEnded, .changed, .notPossible] {
            let computer = Computer([why, .sent]), answering = answering()
            await answering.answer(1, to: "a", from: computer)
            XCTAssertEqual(answering.phase, .failed(why))
            let again = await answering.answer(1, to: "a", from: computer)
            XCTAssertFalse(again)
        }
        let computer = Computer([.clock, .sent]), answering = answering()
        await answering.answer(1, to: "a", from: computer)
        await answering.answer(1, to: "a", from: computer)
        XCTAssertEqual(answering.phase, .sent(1))
    }

    func testAResultForTheQuestionBeforeSaysNothingAboutThisOne() async {
        let computer = Computer([.sent]), answering = answering(), next = question("b"), her = her
        await computer.before { answering.show(next, of: her) }
        await answering.answer(1, to: "a", from: computer)
        XCTAssertEqual(answering.question?.hash, "b")
        XCTAssertEqual(answering.phase, .ready)
    }

    func testAChoiceThatTheQuestionDoesNotHave() async {
        let took = await answering().answer(3, to: "a", from: Computer([.sent]))
        XCTAssertFalse(took)
    }

    func testToWhatCannotBeReadThereIsOnlyANo() async {
        let choices: [Question.Choice] = [.init(n: 1, label: "Yes", role: .allow), .init(n: 2, label: "Always", role: .always),
                                          .init(n: 3, label: "Something new", role: .other), .init(n: 4, label: "No", role: .deny)]
        for bad in [Question(hash: "a", title: "?", command: "ls", isCut: true, choices: choices),
                    Question(hash: "a", title: "?", command: "ls", isAltered: true, choices: choices),
                    Question(hash: "a", title: "?\u{202E}", command: "ls", choices: choices),
                    Question(hash: "a", title: "?", detail: "a\u{200B}b", choices: choices)] {
            for n in 1...4 {
                let answering = Answering(now: { [watch] in watch.now }, pause: .milliseconds(1)), computer = Computer([.sent])
                answering.show(bad, of: her)
                watch.pass(1)
                let went = await answering.answer(n, to: "a", from: computer)
                XCTAssertEqual(went, n == 4, "\(n)")
                let asked = await computer.asked
                XCTAssertEqual(asked.count, n == 4 ? 1 : 0)
            }
        }
        XCTAssertEqual(Question(hash: "a", title: "?", isAnswerable: false, choices: choices).open, [], "and no word at all to a computer that takes none")
        XCTAssertFalse(Question(hash: "a", title: "?", choices: [.init(n: 1, label: "Yes\u{200B}", role: .allow)]).canBeAllowed)
        XCTAssertEqual(Question(hash: "a", title: "?", command: "ls", choices: choices).open, choices)
    }

    func testACommandWithHiddenSignsCannotBeAllowed() {
        func ask(_ command: String?) -> Bool { Question(hash: "a", title: "?", command: command, choices: []).canBeAllowed }
        for fine in [nil, "swift test", "for f in *; do\n\techo $f\ndone", "echo 'İzmir 👩‍💻'"] { XCTAssertTrue(ask(fine), fine ?? "nil") }
        XCTAssertFalse(Question(hash: "a", title: "?", command: "ls", isCut: true, choices: []).canBeAllowed, "the end of it is not on the glass")
        for hidden in ["ls\u{202E}gpj.exe", "ls\u{200B}x", "ls\rrm x", "ls\u{1B}[8m; rm x", "ls\u{E0041}"] { XCTAssertFalse(ask(hidden), hidden) }
    }

    func testWhatTheComputerDoesNotSayIsNotAssumed() throws {
        func read(_ more: String) throws -> Question {
            try JSONDecoder().decode(Question.self, from: Data(#"{"hash":"a","title":"?","choices":[]\#(more)}"#.utf8))
        }
        XCTAssertFalse(try read("").isAnswerable, "a computer from before answers")
        XCTAssertTrue(try read(#","answerable":true"#).isAnswerable)
        XCTAssertTrue(try read("").canBeAllowed, "no command, nothing to mark")
        let marks = [#","command_cut":false,"command_altered":false"#: true, #","command_cut":false"#: false, #","command_altered":false"#: false,
                     "": false, #","command_cut":true,"command_altered":false"#: false, #","command_cut":false,"command_altered":true"#: false,
                     #","command_cut":0,"command_altered":false"#: false, #","command_cut":false,"command_altered":null"#: false]
        for (more, can) in marks { XCTAssertEqual(try read(#","command":"ls""# + more).canBeAllowed, can, more) }
        XCTAssertFalse(try read(#","answerable":"yes""#).isAnswerable)
    }

    func testOnTheSampleHive() async throws {
        let source = try SampleSource(.bundled(), language: .en, now: { [watch] in watch.now })
        func pane() async throws -> Pane? { try await source.read().sessions[0].panes.first { $0.name == "release-notes" } }
        let reach = try await pane()?.reach, answering = Answering(now: { [watch] in watch.now }, pause: .milliseconds(1))
        answering.show(reach?.question, of: reach?.agent)
        watch.pass(1)
        await answering.answer(1, to: try XCTUnwrap(reach?.question?.hash), from: source)
        XCTAssertEqual(answering.phase, .sent(1))
        let id = UUID(), agent = try XCTUnwrap(reach?.agent)
        let late = await source.answer(2, to: "sample.release-notes.question", of: agent, id: id)
        XCTAssertEqual(late, .questionChanged)
        watch.pass(SampleSource.thinking)
        let after = try await pane()?.state
        XCTAssertEqual(after, .done)
    }
}
