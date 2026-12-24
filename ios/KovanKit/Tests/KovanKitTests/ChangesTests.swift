@testable import KovanKit
import XCTest

/// What is not committed in her folder, read with the shared examples of the contract, and the page's own rules.
@MainActor
final class ChangesTests: XCTestCase {
    private static func example(_ name: String, _ change: (inout [String: Any]) -> Void = { _ in }) throws -> Data {
        var folder = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { folder.deleteLastPathComponent() }
        let all = try JSONSerialization.jsonObject(with: Data(contentsOf: folder.appendingPathComponent("tests/contract/v2/\(name).json"))) as? [String: Any]
        let body = try XCTUnwrap((all?["reply"] as? [String: Any])?["body"] as? [String: Any])
        var data = try XCTUnwrap(body["data"] as? [String: Any])
        change(&data)
        return try JSONSerialization.data(withJSONObject: data)
    }
    private func list(_ change: (inout [String: Any]) -> Void = { _ in }) throws -> Changes { try JSONDecoder().decode(Changes.self, from: Self.example("changes", change)) }
    private func one(_ change: (inout [String: Any]) -> Void = { _ in }) throws -> Change { try JSONDecoder().decode(Change.self, from: Self.example("change", change)) }

    // MARK: reading

    func testTheListOfTheExample() throws {
        let list = try list()
        XCTAssertEqual([list.folder, list.branch, list.base?.commit], ["~/work/garden", "main", "3f2a9c1"])
        XCTAssertEqual(list.files.map(\.state), [.changed, .new, .renamed, .deleted, .changed, .new])
        XCTAssertEqual(list.files.map(\.hasLines), [true, true, true, true, false, false], "a picture has none, and of a secret one nothing is asked")
        XCTAssertEqual(list.files[2].was, "src/box.py")
        XCTAssertNil(try self.list { $0["base"] = NSNull() }.base)
        XCTAssertEqual(try self.list { $0["files"] = ($0["files"] as! [[String: Any]]).map { var f = $0; f["state"] = "of tomorrow"; return f } }.files.first?.state, .other)
    }

    func testWhateverIsNoPlainNoIsASecret() throws {
        for word in [true, NSNull(), "false", nil] as [Any?] {
            let file = try list { data in
                var file = (data["files"] as! [[String: Any]])[0]
                file["secret"] = word
                data["files"] = [file]
            }.files[0]
            XCTAssertTrue(file.isSecret, "\(String(describing: word))")
            XCTAssertFalse(file.hasLines)
        }
    }

    func testEachLineHasItsNumberOnTheSideWhereItIs() throws {
        let lines = try one().pieces[0]
        XCTAssertEqual(lines.map(\.mark), [.both, .gone, .added, .added])
        XCTAssertEqual(lines.map(\.old), [10, 11, nil, nil])
        XCTAssertEqual(lines.map(\.new), [10, nil, 11, 12])
        XCTAssertTrue(lines[2].text.hasPrefix("    ask("))
        // One that came moves the new side alone, one that went the old side alone.
        let mixed = try one { $0["pieces"] = [["from_old": 5, "from_new": 7, "lines": ["+a", "-b", "+c", " d", "-e"].map { ["mark": String($0.first!), "text": String($0.dropFirst())] }]] }.pieces[0]
        XCTAssertEqual(mixed.map(\.old), [nil, 5, nil, 6, 7])
        XCTAssertEqual(mixed.map(\.new), [7, nil, 8, 9, nil])
        let two = try one { $0["pieces"] = ($0["pieces"] as! [[String: Any]]) + [["from_old": 40, "from_new": 41, "lines": [["mark": " ", "text": "\tx\u{202E}y"]]]] }
        XCTAssertEqual(two.pieces[1].map(\.new), [41])
        XCTAssertEqual(two.pieces.flatMap { $0 }.map(\.id), [0, 1, 2, 3, 4], "each has a place of its own")
        XCTAssertEqual(two.pieces[1][0].text, "    x y", "a sign that turns the writing never reaches the page")
    }

    /// Found by a reader with a real host: the example had an empty list, and the page fell silent in the very file for which the
    /// warning is made.
    func testAWordThatIsNotWhatItSeemsIsNamed() throws {
        let look = try one().lookAlikes
        XCTAssertEqual(look.known.map(\.reads), ["paypal"])
        XCTAssertEqual(look.known.first?.script, .cyrillic)
        XCTAssertNotEqual(look.known.first?.written, "paypal")
        XCTAssertFalse(look.hasUnreadable)
        XCTAssertTrue(try one().pieces[0].contains { $0.mark == .added && $0.text.contains(look.known[0].written) })
        let good = ["word": "раypal", "letters": "ра", "script": "Klingon", "reads": "paypal"]
        let half = try one { $0["look_alikes"] = [good, ["word": "x"], "y"] as [Any] }
        XCTAssertEqual(half.lookAlikes.known.map(\.script), [.other])
        XCTAssertTrue(half.lookAlikes.hasUnreadable, "one that cannot be read hides neither the others nor the warning")
        XCTAssertFalse(half.pieces.isEmpty, "nor the lines")
        for strange in ["x", 7, ["word": "x"]] as [Any] {
            let change = try one { $0["look_alikes"] = strange }
            XCTAssertTrue(change.lookAlikes.hasUnreadable && !change.lookAlikes.isEmpty, "\(strange)")
        }
        for nothing in [nil, NSNull(), [Any]()] as [Any?] { XCTAssertTrue(try one { $0["look_alikes"] = nothing }.lookAlikes.isEmpty) }
    }

    func testEndsOfLinesAsOnWindowsAreSaidOnce() throws {
        XCTAssertEqual(try [one { $0["crlf"] = true }.endsAsOnWindows, one { $0["crlf"] = false }.endsAsOnWindows, one { $0["crlf"] = nil }.endsAsOnWindows], [true, false, false])
    }

    func testAnUnknownMarkIsNoLineThatStayed() {
        XCTAssertThrowsError(try one { $0["pieces"] = [["from_old": 1, "from_new": 1, "lines": [["mark": "?", "text": "x"]]]] })
    }

    func testEachNoKeepsItsMeaning() throws {
        func error(_ status: Int, _ word: String) -> ChangesError? {
            do { _ = try ComputerSource.changed(.init(status: status, body: Data(#"{"version": 2, "error": "\#(word)"}"#.utf8))) } catch { return error as? ChangesError }
            return nil
        }
        XCTAssertEqual(error(404, "not_found"), .oldHost)
        XCTAssertEqual(error(409, "no_repository"), .noRepository)
        XCTAssertEqual(error(409, "no_change"), .noChange)
        XCTAssertEqual(error(409, "too_slow"), .tooSlow)
        for word in ["agent_ended", "changed", "refused"] { XCTAssertEqual(error(409, word), .gone, word) }
        XCTAssertEqual(error(503, "busy"), .busy)
        XCTAssertNil(error(200, ""), "an answer goes on")
        XCTAssertNil(error(500, "kovan_failed"), "and what is broken is told apart where it is read")
    }

    // MARK: the page

    private actor Desk: AgentSource {
        var lists: [Result<Changes, any Error>]
        var files: [ChangedFile.ID: Result<Change, any Error>] = [:]
        private(set) var asked: [String] = []
        private var meanwhile: (@MainActor @Sendable () async -> Void)?
        init(_ lists: [Result<Changes, any Error>]) { self.lists = lists }
        func set(_ id: ChangedFile.ID, _ result: Result<Change, any Error>) { files[id] = result }
        func before(_ act: (@MainActor @Sendable () async -> Void)?) { meanwhile = act }
        func changes(of agent: AgentID) async throws -> Changes {
            asked.append("list")
            return try (lists.count > 1 ? lists.removeFirst() : lists[0]).get()
        }
        func change(_ file: ChangedFile.ID, of agent: AgentID) async throws -> Change {
            asked.append(file)
            let act = meanwhile
            meanwhile = nil
            await act?()
            return try (files[file] ?? .failure(ChangesError.noChange)).get()
        }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
    }
    private func room(_ desk: Desk) -> ChangesRoom { ChangesRoom(desk, agent: AgentID(pin: "1", process: "2"), pause: .zero) }

    func testTheListThenOneFile() async throws {
        let list = try list(), change = try one(), desk = Desk([.success(list)]), room = room(desk)
        await desk.set(list.files[0].id, .success(change))
        XCTAssertEqual(room.list, .reading)
        await room.read()
        XCTAssertEqual(room.list, .there(list))
        await room.open(list.files[0])
        XCTAssertEqual(room.file, .there(change))
        XCTAssertFalse(room.isNewer)
        room.close()
        XCTAssertEqual(room.file, .reading, "nothing of it is kept")
        let asked = await desk.asked
        XCTAssertEqual(asked, ["list", list.files[0].id])
    }

    func testAFileWithoutLinesIsNotAskedFor() async throws {
        let list = try list(), desk = Desk([.success(list)]), room = room(desk)
        for file in list.files where !file.hasLines { await room.open(file) }
        let asked = await desk.asked
        XCTAssertTrue(asked.isEmpty)
    }

    func testAFileThatChangedMeanwhileSaysSoAndTheListIsReadAnew() async throws {
        let old = try list(), change = try one { data in
            var file = data["file"] as! [String: Any]
            file["stamp"] = "ffffffffffffffff"
            data["file"] = file
        }
        let new = try list { $0["branch"] = "other" }, desk = Desk([.success(old), .success(new)]), room = room(desk)
        await desk.set(old.files[0].id, .success(change))
        await room.read()
        await room.open(old.files[0])
        XCTAssertTrue(room.isNewer)
        XCTAssertEqual(room.file, .there(change), "it shows how it is now")
        XCTAssertEqual(room.list, .there(new))
    }

    func testAFileThatWasCommittedMeanwhile() async throws {
        let old = try list(), new = try list { $0["files"] = [[String: Any]]() }, desk = Desk([.success(old), .success(new)]), room = room(desk)
        await room.read()
        await room.open(old.files[0])
        XCTAssertEqual(room.file, .failed(.noChange))
        XCTAssertEqual(room.list, .there(new))
    }

    func testTheAnswerAboutOneNeverStandsUnderAnother() async throws {
        let list = try list(), change = try one(), desk = Desk([.success(list)]), room = room(desk)
        await desk.set(list.files[0].id, .success(change))
        await desk.set(list.files[1].id, .failure(ChangesError.tooSlow))
        // While the first is on its way the person goes back and opens the second.
        await desk.before { await room.open(list.files[1]) }
        await room.open(list.files[0])
        XCTAssertEqual(room.file, .failed(.tooSlow))
        await desk.before { room.close() }
        await room.open(list.files[0])
        XCTAssertEqual(room.file, .reading, "the page is closed")
    }

    func testBusyIsAskedAgainAndTheRestIsNot() async throws {
        let list = try list()
        var desk = Desk([.failure(ChangesError.busy), .failure(ChangesError.busy), .success(list)]), room = room(desk)
        await room.read()
        XCTAssertEqual(room.list, .there(list))
        desk = Desk([.failure(ChangesError.busy)])
        room = self.room(desk)
        await room.read()
        XCTAssertEqual(room.list, .failed(.busy))
        var asked = await desk.asked.count
        XCTAssertEqual(asked, ChangesRoom.tries)
        for why in [ChangesError.tooSlow, .noRepository, .oldHost, .gone] {
            desk = Desk([.failure(why)])
            room = self.room(desk)
            await room.read()
            XCTAssertEqual(room.list, .failed(why))
            asked = await desk.asked.count
            XCTAssertEqual(asked, 1)
        }
        desk = Desk([.failure(KovanError.unreachable("x"))])
        room = self.room(desk)
        await room.read()
        XCTAssertEqual(room.list, .broken)
    }

    func testTheSampleHasChangesThatHoldTogether() async throws {
        let source = try SampleSource(.bundled(), language: .en), panes = try await source.read().sessions[0].panes
        let her = try XCTUnwrap(panes.first { $0.name == "ios-builder" }?.reach?.agent)
        let list = try await source.changes(of: her)
        XCTAssertEqual(list.files.filter(\.isSecret).map(\.name), [".env"])
        for file in list.files where file.hasLines {
            let change = try await source.change(file.id, of: her), lines = change.pieces.flatMap { $0 }
            XCTAssertEqual(change.file, file)
            XCTAssertEqual([lines.count { $0.mark == .added }, lines.count { $0.mark == .gone }], [file.added, file.removed], file.name)
        }
        let other = try XCTUnwrap(panes.first { $0.name == "help-desk" }?.reach?.agent)
        do { _ = try await source.changes(of: other); XCTFail("she has no folder") } catch { XCTAssertEqual(error as? ChangesError, .noRepository) }
    }
}
