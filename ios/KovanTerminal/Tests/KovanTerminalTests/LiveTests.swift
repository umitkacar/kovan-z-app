import KovanKit
import XCTest
@testable import KovanTerminal

/// A computer in memory that opens one line after the other, or refuses.
private final class Computer: AgentSource, @unchecked Sendable {
    private let lock = NSLock()
    private var opened: [Line] = [], asked: [TerminalSize] = [], refusals: [Error]
    private let thinks: Duration?

    init(refusals: [Error] = [], thinks: Duration? = nil) {
        self.refusals = refusals
        self.thinks = thinks
    }

    private var asShells: [Bool] = []
    var lines: [Line] { lock.withLock { opened } }
    var sizes: [TerminalSize] { lock.withLock { asked } }
    var shells: [Bool] { lock.withLock { asShells } }

    func read() async throws -> AgentReading { .init(sessions: [], inbox: nil) }
    func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
    func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .notReady(.unknown) }

    func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink {
        if let thinks { try? await Task.sleep(for: thinks) }
        return try lock.withLock {
            asked.append(size)
            asShells.append(asShell)
            if !refusals.isEmpty { throw refusals.removeFirst() }
            let line = Line()
            opened.append(line)
            return line
        }
    }
}

@MainActor
final class LiveTests: XCTestCase {
    private let agent = AgentID(pin: "1.2.3.4.5.6", process: "7.8")
    private let quick: [Duration] = [.milliseconds(10), .milliseconds(10), .milliseconds(10)]
    private let engine = SwiftTermEngine(columns: 40, rows: 6, scrollback: 0)

    private func make(_ computer: Computer) -> LiveTerminal { .init(agent: agent, source: computer, engine: engine, pauses: quick, secondLook: .milliseconds(20)) }

    private func wait(_ what: String, until done: () -> Bool) async {
        for _ in 0..<300 {
            if done() { return }
            try? await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertTrue(done(), what)
    }

    private func live(_ computer: Computer) async -> LiveTerminal {
        let terminal = make(computer)
        terminal.fit(.init(columns: 56, rows: 40))
        await wait("a line") { computer.lines.count == 1 }
        computer.lines[0].computer.yield(.opened)
        computer.lines[0].computer.yield(.bytes(Data("\u{1B}[m".utf8)))
        await wait("live") { computer.lines[0].drawnTotals == [3] }
        return terminal
    }

    func testNothingIsOpenedBeforeTheSizeIsKnownAndThenOnlyOnce() async {
        let computer = Computer(thinks: .milliseconds(30)), terminal = make(computer)
        try? await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(computer.sizes, [])
        terminal.fit(.init(columns: 56, rows: 40))
        terminal.fit(.init(columns: 56, rows: 22))   // the keyboard comes while it opens
        await wait("a line") { computer.lines.count == 1 }
        await wait("the later size") { computer.lines[0].log.contains("56x22") }
        XCTAssertEqual(computer.sizes, [.init(columns: 56, rows: 40)])
    }

    func testTheSizeOfHerPaneArrives() async {
        let computer = Computer(), terminal = await live(computer)
        computer.lines[0].computer.yield(.size(.init(columns: 200, rows: 50)))
        // Bytes for that size follow at once: the first line is full, and the second begins where it should.
        let wide = String(repeating: "x", count: 200)
        computer.lines[0].computer.yield(.bytes(Data("\(wide)\r\nsecond".utf8)))
        await wait("picture") { self.engine.rows.count == 50 && self.engine.rows[1] == "second" }
        XCTAssertEqual(engine.rows[0], wide)
        XCTAssertEqual(terminal.pane, .init(columns: 200, rows: 50))
        terminal.fit(.init(columns: 56, rows: 22))   // the keyboard comes
        XCTAssertEqual(engine.rows.count, 50)
        XCTAssertEqual(computer.lines[0].log, [], "the computer need not know the glass")
    }

    func testABreakIsShownUntilTheNextPicture() async {
        let computer = Computer(), terminal = await live(computer)
        computer.lines[0].computer.yield(.waiting)
        await wait("waiting") { terminal.isWaiting }
        XCTAssertEqual(terminal.phase, .live)
        computer.lines[0].computer.yield(.bytes(Data("x".utf8)))
        await wait("live again") { !terminal.isWaiting }
    }

    func testABrokenLineIsOpenedAgainWithAnEmptyScreen() async {
        let computer = Computer(), terminal = await live(computer)
        computer.lines[0].computer.yield(.bytes(Data("old picture".utf8)))
        await wait("old") { self.engine.rows.first == "old picture" }
        computer.lines[0].computer.finish()
        await wait("again") { computer.lines.count == 2 }
        computer.lines[1].computer.yield(.bytes(Data("new".utf8)))
        await wait("new") { self.engine.rows.first == "new" }
        XCTAssertEqual(terminal.phase, .live)
        engine.type("x")
        await wait("key") { computer.lines[1].log.contains("x") }
        XCTAssertFalse(computer.lines[0].log.contains("x"))
    }

    /// The phone had given up, and then a reading of the same computer arrives: nobody has to tap.
    func testATerminalOpensByItselfWhenTheComputerAnswersAgain() async {
        let broken: Error = URLError(.networkConnectionLost)
        let computer = Computer(refusals: Array(repeating: broken, count: 8)), terminal = make(computer), before = Date()
        terminal.fit(.init(columns: 56, rows: 40))
        await wait("given up") { computer.sizes.count == 4 && terminal.phase == .ended(.lost) && !terminal.isTryingAgain }
        terminal.computerAnswered(asked: before)
        try? await Task.sleep(for: .milliseconds(60))
        XCTAssertEqual(computer.sizes.count, 4, "this reading had left before the line was given up")
        terminal.computerAnswered(asked: .now + 1)
        await wait("one more round") { computer.sizes.count == 8 && terminal.phase == .ended(.lost) && !terminal.isTryingAgain }
        terminal.computerAnswered(asked: .now + 2)
        try? await Task.sleep(for: .milliseconds(60))
        XCTAssertEqual(computer.sizes.count, 8, "without a picture in between the person decides")
        terminal.again()
        await wait("by hand") { computer.lines.count == 1 }
        guard computer.lines.count == 1 else { return }
        computer.lines[0].computer.yield(.opened)
        computer.lines[0].computer.yield(.bytes(Data("x".utf8)))
        await wait("picture") { computer.lines[0].drawnTotals == [1] }
        terminal.computerAnswered(asked: .now + 3)
        XCTAssertEqual(terminal.phase, .live)
        XCTAssertEqual(computer.lines.count, 1, "a line that stands is left alone")
    }

    /// While the computer is being asked the page says so, and shows no button that does nothing.
    func testANewTryIsSaidWhileItLasts() async {
        let broken: Error = URLError(.networkConnectionLost)
        let computer = Computer(refusals: Array(repeating: broken, count: 4), thinks: .milliseconds(60)), terminal = make(computer)
        terminal.fit(.init(columns: 56, rows: 40))
        await wait("given up") { computer.sizes.count == 4 && terminal.phase == .ended(.lost) && !terminal.isTryingAgain }
        terminal.computerAnswered(asked: .now + 1)
        XCTAssertTrue(terminal.isTryingAgain)
        await wait("a line") { computer.lines.count == 1 }
        await wait("the try is over") { !terminal.isTryingAgain }
        terminal.close()
        terminal.again()
        XCTAssertTrue(terminal.isTryingAgain, "the same by hand")
    }

    /// Her page was closed, or the phone lies in a pocket.
    func testNobodyLooksSoNothingOpensByItself() async {
        let broken: Error = URLError(.networkConnectionLost)
        let computer = Computer(refusals: Array(repeating: broken, count: 4)), terminal = make(computer)
        terminal.fit(.init(columns: 56, rows: 40))
        await wait("given up") { computer.sizes.count == 4 && terminal.phase == .ended(.lost) && !terminal.isTryingAgain }
        terminal.close()
        terminal.computerAnswered(asked: .now + 1)
        try? await Task.sleep(for: .milliseconds(60))
        XCTAssertEqual(computer.sizes.count, 4)
    }

    /// A line that opens and breaks before the first picture is no line that has come back.
    func testALineWithoutAPictureCountsAsATry() async {
        let computer = Computer(), terminal = make(computer)
        terminal.fit(.init(columns: 56, rows: 40))
        for count in 1...4 {
            await wait("line \(count)") { computer.lines.count == count }
            guard computer.lines.count == count else { return }
            computer.lines[count - 1].computer.yield(.opened)
            await wait("open") { terminal.phase == .live }
            computer.lines[count - 1].computer.finish()
        }
        try? await Task.sleep(for: .milliseconds(80))
        XCTAssertEqual(computer.lines.count, 4)
        XCTAssertEqual(terminal.phase, .ended(.lost))
        terminal.again()
        await wait("by hand") { computer.lines.count == 5 }
        guard computer.lines.count == 5 else { return }
        computer.lines[4].computer.yield(.opened)
        computer.lines[4].computer.yield(.bytes(Data("x".utf8)))
        await wait("picture") { computer.lines[4].drawnTotals == [1] }
        computer.lines[4].computer.finish()
        await wait("by itself") { computer.lines.count == 6 }
    }

    func testAfterThreeTriesThePersonDecides() async {
        let broken: Error = URLError(.networkConnectionLost)
        let computer = Computer(refusals: Array(repeating: broken, count: 4)), terminal = make(computer)
        terminal.fit(.init(columns: 56, rows: 40))
        await wait("four tries") { computer.sizes.count == 4 }
        try? await Task.sleep(for: .milliseconds(80))
        XCTAssertEqual(computer.sizes.count, 4)
        XCTAssertEqual(terminal.phase, .ended(.lost))
        XCTAssertFalse(terminal.isTryingAgain)
        terminal.again()
        await wait("a line") { computer.lines.count == 1 }
    }

    func testHerEndIsNotOpenedAgain() async {
        let computer = Computer(), terminal = await live(computer)
        computer.lines[0].computer.yield(.ended(.agentEnded))
        await wait("ended") { terminal.phase == .ended(.agentEnded) }
        await wait("one more look") { computer.lines.count == 2 }
        computer.lines[1].computer.yield(.ended(.agentEnded))   // still another program
        terminal.show(true)
        try? await Task.sleep(for: .milliseconds(80))
        XCTAssertEqual(computer.lines.count, 2, "and no third one by itself")
        XCTAssertEqual(terminal.phase, .ended(.agentEnded))
        XCTAssertFalse(terminal.isTryingAgain)
        terminal.again()
        await wait("the person's wish") { computer.lines.count == 3 }
    }

    func testAProgramThatStoodThereForAMomentBringsHerBack() async {
        let computer = Computer(), terminal = await live(computer)
        computer.lines[0].computer.yield(.bytes(Data("her last words".utf8)))
        computer.lines[0].computer.yield(.ended(.agentEnded))
        await wait("one more look") { computer.lines.count == 2 }
        computer.lines[1].computer.yield(.opened)
        try? await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(engine.rows.first, "her last words", "until the new picture comes")
        computer.lines[1].computer.yield(.bytes(Data("back".utf8)))
        await wait("back") { self.engine.rows.first == "back" }
        XCTAssertEqual(terminal.phase, .live)
    }

    func testAShellIsKnownAlsoOverABrokenLine() async {
        let computer = Computer(), terminal = await live(computer)
        XCTAssertFalse(terminal.isShell)
        computer.lines[0].computer.yield(.shell)
        await wait("a shell") { terminal.isShell }
        computer.lines[0].computer.yield(.ended(.lost))
        await wait("another line") { computer.lines.count == 2 }
        XCTAssertTrue(terminal.isShell, "another program may stand in front while the line is new")
        XCTAssertEqual(computer.shells, [false, true], "and the computer is told which shell it was")
    }

    func testWhoComesBackToAShellNamesIt() async {
        let computer = Computer(), terminal = LiveTerminal(agent: agent, source: computer, engine: engine, isShell: true, pauses: quick)
        terminal.fit(.init(columns: 56, rows: 40))
        await wait("a line") { computer.lines.count == 1 }
        XCTAssertEqual(computer.shells, [true])
    }

    func testWhatTheComputerClosedForAReasonOfItsOwnCanBeOpenedAgain() async {
        // "mode": a shell that has just started tells its terminal about pasting, and KOVAN lets go of the view.
        for why in ["mode", "late", "a word of tomorrow"] {
            let computer = Computer(), terminal = await live(computer)
            computer.lines[0].computer.yield(.ended(.other(why)))
            await wait("the end") { terminal.phase == .ended(.other(why)) }
            XCTAssertTrue(terminal.canOpenAgain, why)
            terminal.again()
            await wait("another line") { computer.lines.count == 2 }
        }
        let computer = Computer(), terminal = await live(computer)
        computer.lines[0].computer.yield(.ended(.refused(.managed)))
        await wait("the end") { terminal.phase == .ended(.refused(.managed)) }
        XCTAssertFalse(terminal.canOpenAgain, "a no stays a no")
    }

    func testTheLastPictureStaysWhenTheViewCloses() async {
        let computer = Computer(), terminal = await live(computer)
        let line = computer.lines[0].computer
        // As KOVAN does it: its own screen, the picture, and at the end the empty one from before. In two pieces.
        line.yield(.bytes(Data("\u{1B}[?1049h\u{1B}[2J\u{1B}[Hher last words".utf8)))
        line.yield(.bytes(Data("\u{1B}[?25h\u{1B}[?10".utf8)))
        line.yield(.bytes(Data("49l\u{1B}[2J gone".utf8)))
        line.yield(.ended(.agentEnded))
        await wait("ended") { terminal.phase == .ended(.agentEnded) }
        XCTAssertEqual(engine.rows.first, "her last words")
    }

    func testOnlyTheWordOfLeavingIsHeldBack() {
        var last = LastPicture()
        XCTAssertEqual(last.take(Data("a\u{1B}[?1049h\u{1B}[31mb\u{1B}[?104".utf8)), Data("a\u{1B}[?1049h\u{1B}[31mb".utf8))
        XCTAssertEqual(last.take(Data("8hc".utf8)), Data("\u{1B}[?1048hc".utf8))
        XCTAssertEqual(last.take(Data("d\u{1B}".utf8)), Data("d".utf8))
        XCTAssertEqual(last.take(Data("\u{1B}[?1049lx".utf8)), Data("\u{1B}".utf8))
        XCTAssertEqual(last.take(Data("y".utf8)), Data())
    }

    func testAClosedScreenOpensNothingAndClosesALateLine() async {
        let computer = Computer(thinks: .milliseconds(60)), terminal = make(computer)
        terminal.fit(.init(columns: 56, rows: 40))
        try? await Task.sleep(for: .milliseconds(20))
        terminal.close()
        await wait("late line closed") { computer.lines.first?.closed == 1 }
        try? await Task.sleep(for: .milliseconds(60))
        XCTAssertEqual(computer.lines.count, 1)

        let second = Computer(), open = await live(second)
        open.close(.agentEnded)
        try? await Task.sleep(for: .milliseconds(60))
        XCTAssertEqual(second.lines.map(\.closed), [1])
        XCTAssertEqual(open.phase, .ended(.agentEnded))
    }

    func testAnOldComputerIsNamed() async {
        let terminal = make(Computer(refusals: [KovanError.notFound]))
        terminal.fit(.init(columns: 56, rows: 40))
        await wait("refused") { terminal.phase == .ended(.refused(.oldCore)) }
    }

    func testWhoMayOnlyLookStillAnswersTheView() async {
        let computer = Computer(), terminal = await live(computer)
        terminal.takesKeys = false
        engine.type("y")
        terminal.press(.escape)
        computer.lines[0].computer.yield(.bytes(Data("\u{1B}[5n".utf8)))
        await wait("answer") { !computer.lines[0].log.isEmpty }
        XCTAssertEqual(computer.lines[0].log, ["\u{1B}[0n"])
    }

    func testEscapeAndShiftTabArriveAsOneKeyEach() async {
        let computer = Computer(), terminal = await live(computer)
        terminal.press(.escape)
        terminal.press(.backTab)
        await wait("two") { computer.lines[0].log.count == 2 }
        XCTAssertEqual(computer.lines[0].log, ["\u{1B}", "\u{1B}[Z"])
    }

    func testWhoMayOnlyLookTurnsNoWheel() async {
        let computer = Computer(), terminal = await live(computer)
        terminal.turn(steps: 1, column: 3, row: 4)
        terminal.takesKeys = false
        terminal.turn(steps: 1, column: 3, row: 4)
        terminal.takesKeys = true
        terminal.press(.escape)
        await wait("two") { computer.lines[0].log.count == 2 }
        XCTAssertEqual(computer.lines[0].log, ["\u{1B}[<64;3;4M", "\u{1B}"])
    }

    func testArrowsTakeTheFormTheProgramAskedFor() async {
        let computer = Computer(), terminal = await live(computer)
        terminal.press(.up)
        engine.feed(Data("\u{1B}[?1h".utf8))
        terminal.press(.up)
        await wait("two") { computer.lines[0].log.count == 2 }
        XCTAssertEqual(computer.lines[0].log, ["\u{1B}[A", "\u{1B}OA"])
    }

    // MARK: Fit to phone

    private let glass = TerminalSize(columns: 54, rows: 46)

    /// A computer that can do it, with a pane of 118 x 32 and a first picture.
    private func fitting(_ computer: Computer) async -> LiveTerminal {
        let terminal = await live(computer)
        let line = computer.lines[0].computer
        line.yield(.size(.init(columns: 118, rows: 32)))
        line.yield(.fit(.possible))
        await wait("can fit") { terminal.canFit }
        terminal.glass(glass)
        return terminal
    }

    func testWithoutTheWordOfTheComputerThereIsNothingToFit() async {
        let computer = Computer(), terminal = await live(computer)
        terminal.glass(glass)
        terminal.fitToPhone(true)
        terminal.press(.escape)
        await wait("key") { !computer.lines[0].log.isEmpty }
        XCTAssertFalse(terminal.canFit)
        XCTAssertEqual(computer.lines[0].log, ["\u{1B}"])
    }

    func testNoKeyLeavesWhileHerProgramDrawsItselfAnew() async {
        let computer = Computer(), terminal = await fitting(computer), line = computer.lines[0]
        terminal.fitToPhone(true)
        terminal.press(.character("1"))   // for the picture that is just going
        line.computer.yield(.size(glass))
        line.computer.yield(.fit(.on))
        await wait("on") { terminal.isFitted }
        terminal.press(.character("2"))   // the answer is there, the new picture is not
        line.computer.yield(.bytes(Data("new".utf8)))
        await wait("picture") { self.engine.rows.first == "new" }
        XCTAssertEqual(engine.rows.count, 46)
        terminal.press(.character("3"))
        await wait("key") { line.log.last == "3" }
        XCTAssertEqual(line.log, ["fit 54x46", "3"])
    }

    func testARefusalChangesNothingAndLetsTheKeysGo() async {
        let computer = Computer(), terminal = await fitting(computer), line = computer.lines[0]
        terminal.fitToPhone(true)
        line.computer.yield(.fit(.off(.split)))
        await wait("refusal") { terminal.fitRefusal == .split }
        XCTAssertFalse(terminal.isFitted)
        terminal.press(.character("1"))
        await wait("key") { line.log.last == "1" }
        terminal.forgetFitRefusal()
        XCTAssertNil(terminal.fitRefusal)
    }

    func testTheOldSizeComesBackOnTheWish() async {
        let computer = Computer(), terminal = await fitting(computer), line = computer.lines[0]
        terminal.fitToPhone(true)
        line.computer.yield(.fit(.on))
        await wait("on") { terminal.isFitted }
        terminal.fitToPhone(false)
        line.computer.yield(.fit(.off(nil)))
        await wait("off") { !terminal.isFitted }
        XCTAssertEqual(line.log, ["fit 54x46", "fit back"])
        XCTAssertNil(terminal.fitRefusal)
    }

    func testWhoComesBackGetsTheFittedWindowAgain() async {
        let computer = Computer(), terminal = await fitting(computer), line = computer.lines[0]
        terminal.fitToPhone(true)
        line.computer.yield(.fit(.on))
        await wait("on") { terminal.isFitted }
        terminal.show(false)
        XCTAssertFalse(terminal.isFitted)
        terminal.show(true)
        // The phone slept: the word that the size went back is read only now, before the answer to the new wish.
        line.computer.yield(.fit(.off(.unseen)))
        line.computer.yield(.fit(.on))
        await wait("on again") { terminal.isFitted }
        XCTAssertNil(terminal.fitRefusal, "a pause is no refusal")
        await wait("asked") { line.log.count == 4 }
        XCTAssertEqual(line.log, ["fit 54x46", "hidden", "seen", "fit 54x46"])
    }

    /// Each new width costs repeated lines in her history. So a turned phone keeps the one it asked for.
    func testATurnedPhoneChangesNothingOnTheComputer() async {
        let computer = Computer(), terminal = await fitting(computer), line = computer.lines[0]
        terminal.fitToPhone(true)
        line.computer.yield(.fit(.on))
        await wait("on") { terminal.isFitted }
        terminal.glass(.init(columns: 99, rows: 22))
        terminal.press(.escape)
        await wait("key") { line.log.count == 2 }
        XCTAssertEqual(line.log, ["fit 54x46", "\u{1B}"])
        terminal.show(false)
        terminal.show(true)
        await wait("asked again") { line.log.count == 5 }
        XCTAssertEqual(line.log.last, "fit 54x46")
    }

    func testAnotherSizeGivenAtTheComputerEndsTheWish() async {
        let computer = Computer(), terminal = await fitting(computer), line = computer.lines[0]
        terminal.fitToPhone(true)
        line.computer.yield(.fit(.on))
        await wait("on") { terminal.isFitted }
        line.computer.yield(.fit(.off(.changed)))
        await wait("off") { terminal.fitRefusal == .changed }
        terminal.glass(.init(columns: 99, rows: 22))
        try? await Task.sleep(for: .milliseconds(60))
        XCTAssertEqual(line.log, ["fit 54x46"], "nobody asks against it")
    }

    func testANewLineAsksAgain() async {
        let computer = Computer(), terminal = await fitting(computer)
        terminal.fitToPhone(true)
        computer.lines[0].computer.yield(.fit(.on))
        await wait("on") { terminal.isFitted }
        computer.lines[0].computer.finish()
        await wait("again") { computer.lines.count == 2 }
        computer.lines[1].computer.yield(.opened)
        computer.lines[1].computer.yield(.fit(.possible))
        await wait("asked") { computer.lines[1].log == ["fit 54x46"] }
    }
}
