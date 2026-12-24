import XCTest
@testable import KovanKit

final class SampleSourceTests: XCTestCase {
    /// The visitor's watch. The source only asks what time it is.
    private final class Watch: @unchecked Sendable {
        private let lock = NSLock()
        private var date = Date(timeIntervalSince1970: 1_800_000_000)
        var now: Date { lock.withLock { date } }
        func pass(_ seconds: TimeInterval) { lock.withLock { date += seconds } }
    }

    private let watch = Watch()
    private func source(extras: Bool = false, _ language: SampleScript.Language = .en) throws -> SampleSource {
        try SampleSource(.bundled(), language: language, extras: extras, now: { [watch] in watch.now })
    }
    private func pane(_ name: String, _ source: SampleSource) async throws -> Pane {
        let panes = try await source.read().sessions.flatMap(\.panes)
        return try XCTUnwrap(panes.first { $0.name == name })
    }
    private func id(_ name: String) -> AgentID { AgentID(pin: "sample.\(name)", process: SampleSource.process) }
    private func texts(_ page: TalkPage) -> [String] {
        page.items.compactMap { if case .text(let text, _) = $0.body { return text } else { return nil } }
    }

    /// A draft from the sample must never stand among the real talks, and a new visit begins without the old one.
    func testTheSampleKeepsItsTalksApart() async throws {
        let first = try source(), second = try source()
        defer { [first, second].forEach { _ = $0.memory.clear() } }
        XCTAssertTrue(first.isSample)
        XCTAssertNotEqual(first.memory.folder, TalkMemory.standard(of: "").folder)
        XCTAssertNotEqual(first.memory.folder, second.memory.folder)
        XCTAssertTrue(first.memory.save(.init(draft: "a try"), for: "sample.x"))
        XCTAssertEqual(try first.memory.load("sample.x").draft, "a try")
        XCTAssertEqual(try second.memory.load("sample.x").draft, "")
        XCTAssertTrue(first.memory.clear())
        XCTAssertFalse(FileManager.default.fileExists(atPath: first.memory.folder.path), "nothing stays when the visitor goes")
    }

    func testARealComputerIsNoSample() {
        struct Real: AgentSource {
            func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
            func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
            func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
            func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw KovanError.notFound }
        }
        XCTAssertFalse(Real().isSample)
        XCTAssertEqual(Real().memory.folder, TalkMemory.standard(of: Real().computer).folder)
    }

    func testTheHiveShowsSevenAgentsThatCanBeReached() async throws {
        let reading = try await source().read()
        let panes = try XCTUnwrap(reading.sessions.first).panes
        XCTAssertEqual(panes.count, 7)
        XCTAssertEqual(reading.sessions[0].agentPanes.count, 7, "all of them are in the comb")
        XCTAssertTrue(panes.allSatisfy { $0.reach?.canType == true && $0.reach?.talk == true })
        XCTAssertEqual(panes.filter(\.attention).map(\.name), ["release-notes"])
        XCTAssertEqual(reading.inbox?.items.compactMap(\.name), ["release-notes", "test-runner", "docs-writer"])
        XCTAssertEqual(reading.inbox?.working, 3)
        XCTAssertEqual(reading.inbox?.complete, true)
    }

    func testAVisitorStartsAnAgentAndClosesHer() async throws {
        let source = try source()
        let folders = try await source.projects()
        XCTAssertEqual(folders.map(\.asks), [true, false], "one of each, so that a visitor sees the warning")
        let id = UUID(), folder = folders[0].id
        guard case .began(let first?) = await source.begin(in: folder, id: id) else { return XCTFail("she starts") }
        let again = await source.begin(in: folder, id: id)
        XCTAssertEqual(again, .began(first), "the same start is one agent")
        func panes() async throws -> [Pane] { try await source.read().sessions[0].panes }
        var there = try await panes()
        XCTAssertEqual(there.count, 8)
        XCTAssertEqual(there.last?.reach?.agent, first.id)
        XCTAssertEqual(there.last?.reach?.closes, true)
        let atFirst = try XCTUnwrap(there.last?.reach?.moment)
        let sent = await source.say("hello", to: first.id, id: UUID())
        XCTAssertEqual(sent, .sent)
        let atWork = await source.close(first.id, seen: atFirst, id: UUID())
        XCTAssertEqual(atWork, .movedOn, "the visitor saw her at rest, and she works")
        watch.pass(SampleSource.thinking + 1)
        let hasWorked = await source.close(first.id, seen: atFirst, id: UUID())
        XCTAssertEqual(hasWorked, .movedOn, "she rests again, with words that nobody has read")
        let rests = try await panes()
        let moment = try XCTUnwrap(rests.last?.reach?.moment)
        let closed = await source.close(first.id, seen: moment, id: UUID())
        XCTAssertEqual(closed, .closed)
        there = try await panes()
        XCTAssertEqual(there.count, 7)
        XCTAssertFalse(there.contains { $0.reach?.agent == first.id })
        guard case .began(let second?) = await source.begin(in: folder, id: UUID()) else { return XCTFail("the next one starts") }
        XCTAssertNotEqual(second.id, first.id, "nobody gets the place of one who is gone")
        let nowhere = await source.begin(in: "nowhere", id: UUID())
        XCTAssertEqual(nowhere, .noProject)
    }

    func testAMessageIsAnsweredAndNeverTakenTwice() async throws {
        let source = try source(), message = UUID()
        let before = try await source.talk(with: id("help-desk"), .latest)
        let first = await source.say("Günaydın, İzmir notlarını yaz", to: id("help-desk"), id: message)
        XCTAssertEqual(first, .sent)
        let working = try await pane("help-desk", source).state
        XCTAssertEqual(working, .working)
        let again = await source.say("Günaydın, İzmir notlarını yaz", to: id("help-desk"), id: message)
        XCTAssertEqual(again, .sent, "the same id gets the stored result, although she works now")
        let other = await source.say("one more", to: id("help-desk"), id: UUID())
        XCTAssertEqual(other, .notReady(.working))
        watch.pass(SampleSource.thinking)
        let news = try await source.talk(with: id("help-desk"), .newer(after: before.cursor))
        XCTAssertEqual(texts(news), ["Günaydın, İzmir notlarını yaz", "Got it. Starting now."])
        XCTAssertEqual(news.items.map(\.said), [message, nil])
        let done = try await pane("help-desk", source).state
        XCTAssertEqual(done, .done)
        let nothing = try await source.talk(with: id("help-desk"), .newer(after: news.cursor))
        XCTAssertEqual(nothing.items, [])
        XCTAssertEqual(nothing.cursor, news.cursor)
    }

    func testAKeyInsideAMessageIsRefused() async throws {
        let source = try source()
        for bad in ["a\u{03}", "a\u{1B}[A", "a\rb", String(repeating: "ş", count: 8193)] {
            let result = await source.say(bad, to: id("help-desk"), id: UUID())
            XCTAssertEqual(result, .badText)
        }
        let fine = await source.say("two\nlines\t" + String(repeating: "ş", count: 8000), to: id("help-desk"), id: UUID())
        XCTAssertEqual(fine, .sent)
    }

    func testNothingIsTypedOverAQuestion() async throws {
        let source = try source()
        let result = await source.say("yes", to: id("release-notes"), id: UUID())
        XCTAssertEqual(result, .notReady(.question))
        let question = try await pane("release-notes", source).reach?.question
        XCTAssertEqual(question?.choices.map(\.role), [.allow, .always, .deny])
    }

    func testAnAnswerBelongsToItsQuestion() async throws {
        let source = try source()
        let question = try await pane("release-notes", source).reach?.question
        let hash = try XCTUnwrap(question).hash
        let wrong = await source.answer(1, to: id("release-notes"), hash: "another")
        let missing = await source.answer(9, to: id("release-notes"), hash: hash)
        XCTAssertFalse(wrong || missing)
        let allowed = await source.answer(1, to: id("release-notes"), hash: hash)
        XCTAssertTrue(allowed)
        let late = await source.answer(3, to: id("release-notes"), hash: hash)
        XCTAssertFalse(late, "the question is gone")
        let during = try await pane("release-notes", source)
        XCTAssertEqual(during.state, .working)
        XCTAssertNil(during.reach?.question)
        watch.pass(SampleSource.thinking)
        let after = try await pane("release-notes", source)
        XCTAssertEqual(after.state, .done)
        XCTAssertEqual(after.task, "Pull request open")
        let talk = try await source.talk(with: id("release-notes"), .latest)
        XCTAssertTrue(texts(talk).last?.hasPrefix("The pull request is open.") == true)
    }

    func testWorkEndsWhileTheVisitorLooks() async throws {
        let source = try source()
        let doing = try await source.talk(with: id("ios-builder"), .latest).doing
        XCTAssertEqual(doing?.steps, [.init(tool: "Bash", title: "xcodebuild test")], "it still goes on: neither good nor bad")
        watch.pass(24.9)
        let before = try await pane("ios-builder", source).state
        XCTAssertEqual(before, .working)
        watch.pass(0.1)
        let after = try await pane("ios-builder", source)
        XCTAssertEqual(after.state, .done)
        XCTAssertEqual(after.task, "Tests passed")
        let done = try await source.talk(with: id("ios-builder"), .latest).doing
        XCTAssertNil(done)
        let result = await source.say("thanks", to: id("ios-builder"), id: UUID())
        XCTAssertEqual(result, .sent)
    }

    func testAnotherProgramInThePaneIsAnotherAgent() async throws {
        let source = try source(), stranger = AgentID(pin: "sample.help-desk", process: "sample.2")
        let result = await source.say("hello", to: stranger, id: UUID())
        XCTAssertEqual(result, .agentEnded)
        do { _ = try await source.talk(with: stranger, .latest); XCTFail("a talk") } catch { XCTAssertEqual(error as? TalkError, .noTalk) }
    }

    func testTheExtrasRefuseWithTheirReason() async throws {
        let source = try source(extras: true)
        let ended = await source.say("x", to: id("old-task"), id: UUID())
        let shell = await source.say("x", to: id("plain-shell"), id: UUID())
        XCTAssertEqual([ended, shell], [.agentEnded, .notReady(.unknown)])
        do { _ = try await source.talk(with: id("plain-shell"), .latest); XCTFail("a talk") } catch { XCTAssertEqual(error as? TalkError, .noTalk) }
        guard case .text(_, cut: true)? = try await source.talk(with: id("long-answer"), .latest).items.last?.body else { return XCTFail("not cut") }
        let visitor = try await self.source().read().sessions[0].panes.map(\.name)
        XCTAssertFalse(visitor.contains("old-task"))
    }

    func testAnUnknownPlaceInTheTalkStartsAgain() async throws {
        let source = try source()
        for part in [TalkPart.newer(after: "?"), .older(before: "?")] {
            do { _ = try await source.talk(with: id("help-desk"), part); XCTFail("\(part)") } catch { XCTAssertEqual(error as? TalkError, .changed) }
        }
        let talk = try await source.talk(with: id("test-runner"), .latest)
        let older = try await source.talk(with: id("test-runner"), .older(before: talk.items[1].id))
        XCTAssertEqual(older.items, [talk.items[0]])
    }

    // MARK: Her terminal

    func testKeysWriteALineAndEnterSendsIt() async throws {
        let source = try source(.tr)
        _ = try await source.terminal(of: id("help-desk"), size: .init(columns: 60, rows: 30))
        for byte in Array("şığ".utf8) { await source.type(Data([byte]), to: id("help-desk")) }
        await source.type(Data([0x7F]), to: id("help-desk"))
        let line = await source.frame(of: id("help-desk")).moving
        XCTAssertTrue(line.hasSuffix("> şı"), "one delete takes one letter, not one byte: \(line)")
        let draft = await source.say("from the talk", to: id("help-desk"), id: UUID())
        XCTAssertEqual(draft, .notReady(.draft), "somebody writes in the terminal")
        await source.type(Data([0x0D]), to: id("help-desk"))
        let talk = try await source.talk(with: id("help-desk"), .latest)
        XCTAssertEqual(texts(talk).last, "şı")
    }

    func testAKeyAnswersTheQuestionAndTheRestOfAPasteDoesNot() async throws {
        let source = try source()
        await source.type(Data("\u{1B}[A".utf8), to: id("release-notes"))
        let still = try await pane("release-notes", source).state
        XCTAssertEqual(still, .blocked, "an arrow is not an answer")
        await source.type(Data("3 and more\r".utf8), to: id("release-notes"))
        let line = await source.frame(of: id("release-notes")).moving
        XCTAssertEqual(line, "", "nothing of it waits in the line")
        watch.pass(SampleSource.thinking)
        let after = try await pane("release-notes", source).state
        XCTAssertEqual(after, .idle, "denied")
        let talk = try await source.talk(with: id("release-notes"), .latest)
        XCTAssertFalse(talk.items.contains { $0.said != nil })
    }

    func testEscapeDeniesAndEnterAllows() async throws {
        for (key, state) in [(UInt8(0x1B), PaneState.idle), (0x0D, .done)] {
            let source = try source()
            await source.type(Data([key]), to: id("release-notes"))
            watch.pass(SampleSource.thinking)
            let after = try await pane("release-notes", source).state
            XCTAssertEqual(after, state)
        }
    }

    /// Whatever the visitor does and whenever, a terminal that was open all the time shows the same as a new one.
    func testPrintedTextOnlyGrows() async throws {
        for name in ["release-notes", "ios-builder", "help-desk"] {
            let source = try source()
            _ = try await source.terminal(of: id(name), size: .init(columns: 60, rows: 30))
            var shown = await source.frame(of: id(name))
            for step in 0..<400 {
                watch.pass(0.1)
                if step == 5 { await source.type(Data("1".utf8), to: id(name)) }        // before her own text is complete
                if step == 300 { await source.type(Data("2 more\r".utf8), to: id(name)) }
                let next = await source.frame(of: id(name))
                XCTAssertTrue(next.printed.hasPrefix(shown.printed), "\(name), step \(step)")
                shown = next
            }
        }
    }

    func testALineThatIsGoneIsCleared() {
        var old = SampleTerminal.Frame(), new = SampleTerminal.Frame()
        old.moving = SampleTerminal.clearLine + "> x"
        XCTAssertEqual(new.bytes(after: old), Array(SampleTerminal.clearLine.utf8))
        new.printed = "done"
        XCTAssertEqual(new.bytes(after: old), Array((SampleTerminal.clearLine + "done").utf8))
    }

    func testAnOpenTerminalSendsThePictureThenOnlyChanges() async throws {
        let source = try SampleSource(.bundled(), language: .en) // the real clock: this one runs
        let link = try await source.terminal(of: id("help-desk"), size: .init(columns: 60, rows: 30))
        let limit = Task { try await Task.sleep(for: .seconds(10)); link.close() } // a silent terminal fails, it does not hang
        defer { limit.cancel() }
        var seen: [TerminalEvent] = []
        for await event in link.events {
            seen.append(event)
            if seen.count == 2 { await link.type(Data("a".utf8)) }
            if seen.count == 3 { await link.resize(.init(columns: 40, rows: 20)) }
            if seen.count == 4 { link.close() }
        }
        let empty = "\u{1B}[H\u{1B}[2J", line = SampleTerminal.clearLine + "> a"
        XCTAssertEqual(seen, [.opened, .bytes(Data((empty + "$ ").utf8)), .bytes(Data(line.utf8)), .bytes(Data((empty + "$ " + line).utf8))])
    }

    func testTheTerminalOfAnEndedAgentSaysSo() async throws {
        let link = try await source(extras: true).terminal(of: id("old-task"), size: .init(columns: 60, rows: 30))
        var last: TerminalEvent?
        for await event in link.events { last = event }
        XCTAssertEqual(last, .ended(.agentEnded))
    }

    /// Whoever has no computer here sees that an agent can give a file, in both languages.
    func testAnAgentHasGivenAFile() async throws {
        for language in SampleScript.Language.allCases {
            let source = try source(language)
            defer { _ = source.memory.clear() }
            let page = try await source.talk(with: id("docs-writer"), .latest), again = try await source.talk(with: id("docs-writer"), .latest)
            XCTAssertEqual(page.given, again.given, "the same at every reading")
            let file = try XCTUnwrap(page.given?.first)
            XCTAssertEqual([page.given?.count, 1], [1, 1])
            XCTAssertEqual([file.kind.rawValue, (file.nameOnDisk as NSString).pathExtension], ["text", "md"])
            let order = TalkEntry.order(page.items, page.given ?? [], more: page.more).map(\.id)
            XCTAssertEqual(order.dropLast().last, "given." + file.id, "it stands above the words that tell of it")
            guard case .here(let data) = await source.given(file) else { return XCTFail("not there") }
            XCTAssertEqual([data.count.description, Fingerprint.sha256Hex(data)], [file.size.description, file.sha256])
            XCTAssertTrue(String(decoding: data, as: UTF8.self).contains(language == .tr ? "KOVAN'ı başlatın" : "Start KOVAN"))
            let isOut = await source.forgetGiven(file.id), left = try await source.talk(with: id("docs-writer"), .latest).given, gone = await source.given(file)
            XCTAssertEqual([isOut, left == [], gone == .gone], [true, true, true])
            let others = try await source.talk(with: id("help-desk"), .latest).given
            XCTAssertEqual(others, [])
        }
    }

    func testWhatHappenedInTheSampleFollowsItsAgents() async throws {
        let source = try source()
        func told() async throws -> [String: Happened.Row] {
            Dictionary(try await source.happened(after: nil).happened.rows.map { ($0.name, $0) }, uniquingKeysWith: { a, _ in a })
        }
        let panes = try await source.read().sessions.flatMap(\.panes).filter { $0.agent == "claude" }, rows = try await told()
        XCTAssertFalse(rows.isEmpty)
        for pane in panes {
            XCTAssertEqual(rows[pane.name]?.finished == 1, pane.state == .done, pane.name)
            XCTAssertEqual(rows[pane.name]?.asked == 1, pane.state == .blocked, pane.name)
            if let row = rows[pane.name] { XCTAssertEqual([row.pane, row.agent.pin], [pane.id, pane.reach?.agent.pin]) }
        }
        let all = try await source.happened(after: nil), latest = all.happened.rows.compactMap(\.latest)
        XCTAssertEqual(latest, latest.sorted(by: >))
        XCTAssertTrue(latest.allSatisfy { $0 >= all.happened.since && $0 <= all.at })
    }
}
