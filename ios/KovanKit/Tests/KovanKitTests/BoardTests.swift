@testable import KovanKit
import XCTest

/// The two lists of the owner: read with the shared examples of the contract, and the page's own rules.
@MainActor
final class BoardTests: XCTestCase {
    nonisolated private static func example(_ name: String) throws -> [String: Any] {
        var folder = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { folder.deleteLastPathComponent() }
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(contentsOf: folder.appendingPathComponent("tests/contract/v2/\(name).json"))) as? [String: Any])
    }
    nonisolated private static func data(_ name: String) throws -> [String: Any] {
        try XCTUnwrap(((try example(name)["reply"] as? [String: Any])?["body"] as? [String: Any])?["data"] as? [String: Any])
    }
    nonisolated private static func read<T: Decodable>(_ value: Any, as type: T.Type = T.self) throws -> T {
        try JSONDecoder().decode(T.self, from: JSONSerialization.data(withJSONObject: value))
    }
    nonisolated static func message(_ id: String, _ more: [String: Any] = [:]) -> [String: Any] {
        ["id": id, "from": "ada", "to": "ben", "text": "text \(id)", "sent_ms": 1_797_801_029_282, "answers": NSNull(), "checked": true, "reaches": NSNull()]
            .merging(more) { $1 }
    }

    /// A computer with a list of messages m0, m1 ... It pages as the host does.
    private actor Garden: AgentSource {
        nonisolated let computer = "studio"
        var book = "a", all: [String] = [], trouble: Error?, boardTrouble: Error?
        private(set) var asked: [FeedPart] = []
        /// So many the next answer leaves out.
        var leaves = 0
        func leave(_ count: Int) { leaves = count }
        func write(_ count: Int) { all += (all.count..<all.count + count).map { "m\($0)" } }
        func beginAnew(_ ids: [String]) { (book, all) = ("b", ids) }
        func fail(_ error: Error?) { trouble = error }
        func failBoard(_ error: Error?) { boardTrouble = error }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
        func board() async throws -> Board {
            if let boardTrouble { throw boardTrouble }
            return try BoardTests.read(BoardTests.data("board"))
        }
        func feed(_ part: FeedPart) async throws -> Feed {
            asked.append(part)
            if let trouble { throw trouble }
            var page = all.suffix(30), earlier = all.count > 30, complete = true, cursor = "\(book)-\(all.count)"
            switch part {
            case .newest: break
            case .after(let place):
                let parts = place.split(separator: "-")
                if String(parts[0]) == book {
                    page = all.dropFirst(Int(parts[1])!).prefix(200)
                    (earlier, cursor) = (Int(parts[1])! > 0, "\(book)-\(Int(parts[1])! + page.count)")
                } else { complete = false }
            case .before(let id):
                guard let at = all.firstIndex(of: id) else { throw BoardError.noPlace }
                page = all.prefix(at).suffix(30)
                earlier = at > 30
            }
            return try BoardTests.read(["name": "Garden", "messages": page.map { BoardTests.message($0) }, "cursor": cursor, "complete": complete, "earlier": earlier, "left_out": leaves] as [String: Any])
        }
    }

    // MARK: reading

    func testTheBoardOfTheExample() throws {
        let board: Board = try Self.read(Self.data("board"))
        XCTAssertEqual([board.name, board.rows[0].title, board.rows[0].owner], ["Garden", "Water the tomatoes before noon", "ada"])
        XCTAssertEqual(board.rows.map(\.state), [.working, .checking])
        XCTAssertEqual(board.rows.map(\.checker), [nil, "ada"])
        XCTAssertEqual([board.leftOut, board.hasMore ? 1 : 0], [1, 0])
        let cut: Board.Row = try Self.read(XCTUnwrap((Self.example("board")["cut"] as? [String: Any])?["row"]))
        XCTAssertTrue(cut.isCut)
        XCTAssertFalse(board.rows[0].isCut)
    }

    func testTheOneWhoWorksStandsAboveTheOneWhoIsDone() throws {
        var data = try Self.data("board")
        let row = try XCTUnwrap((data["tasks"] as? [[String: Any]])?.first)
        data["tasks"] = ["done", "waiting", "of tomorrow", "working", "checking", "working"].enumerated().map { n, state in row.merging(["id": "\(n)", "state": state]) { $1 } }
        let board: Board = try Self.read(data)
        XCTAssertEqual(board.groups.map(\.state), [.working, .checking, .waiting, .other, .done])
        XCTAssertEqual(board.groups[0].rows.map(\.id), ["3", "5"], "in each as the computer has them")
    }

    func testTheFeedOfTheExample() throws {
        let feed: Feed = try Self.read(Self.data("feed"))
        XCTAssertEqual(feed.messages.map(\.id), ["m-204", "m-205"])
        XCTAssertEqual(feed.messages.map(\.isChecked), [true, false])
        XCTAssertEqual(feed.messages.map(\.reaches), [true, false])
        XCTAssertEqual(feed.messages[1].answers, "m-204")
        XCTAssertTrue(feed.isComplete && feed.hasEarlier)
        let anew: Feed = try Self.read(XCTUnwrap((Self.example("feed")["anew"] as? [String: Any])?["data"]))
        XCTAssertFalse(anew.isComplete)
    }

    func testOnlyAPlainYesIsChecked() throws {
        for word in ["yes", 2, NSNull(), nil] as [Any?] {
            var row = Self.message("m")
            row["checked"] = word
            XCTAssertFalse(try Self.read(row, as: Feed.Message.self).isChecked, "\(String(describing: word))")
        }
        let its: Feed.Message = try Self.read(Self.message("m", ["text": "one\u{202E}two\nthree", "from": "a\u{1B}da"]))
        XCTAssertNil(its.reaches, "not known is not a no")
        XCTAssertEqual([its.text, its.from], ["one two\nthree", "a da"], "no sign that turns the writing, and the lines stay")
    }

    func testWhatTheComputerSays() throws {
        for (status, error) in [(404, BoardError.none), (409, .unreadable), (503, .busy), (400, .noPlace)] {
            XCTAssertThrowsError(try ComputerSource.listed(.init(status: status, body: Data()))) { XCTAssertEqual($0 as? BoardError, error) }
        }
        XCTAssertNoThrow(try ComputerSource.listed(.init(status: 200, body: Data())))
        XCTAssertNoThrow(try ComputerSource.listed(.init(status: 401, body: Data())), "that is about the pairing, and is said elsewhere")
    }

    // MARK: the page

    func testNewOnesComeBehindAndNoneTwice() async {
        let garden = Garden(), room = BoardRoom(garden)
        await garden.write(2)
        await room.refresh()
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.live, .live])
        XCTAssertEqual(room.messages.map(\.id), ["m0", "m1"])
        await garden.write(1)
        await room.refresh()
        await room.refresh()
        XCTAssertEqual(room.messages.map(\.id), ["m0", "m1", "m2"])
        let asked = await garden.asked
        XCTAssertEqual(asked, [.newest, .after(cursor: "a-2"), .after(cursor: "a-3")])
    }

    func testAfterALongWhileAllOfThemCome() async {
        let garden = Garden(), room = BoardRoom(garden)
        await garden.write(1)
        await room.refresh()
        await garden.write(450)
        await room.refresh()
        XCTAssertEqual(room.messages.count, 451)
        XCTAssertEqual(room.messages.last?.id, "m450")
        await garden.write(900)
        await room.refresh()
        XCTAssertEqual(room.messages.count, BoardRoom.most)
        XCTAssertEqual(room.messages.last?.id, "m1350")
        XCTAssertTrue(room.hasEarlier, "what was let go can be fetched again")
    }

    func testTheEarlierPages() async {
        let garden = Garden(), room = BoardRoom(garden)
        await garden.write(70)
        await room.refresh()
        XCTAssertEqual(room.messages.first?.id, "m40")
        await room.readEarlier()
        XCTAssertEqual([room.messages.first?.id, room.messages.last?.id], ["m10", "m69"])
        await room.readEarlier()
        XCTAssertEqual(room.messages.map(\.id), (0..<70).map { "m\($0)" })
        XCTAssertFalse(room.hasEarlier)
        await garden.write(1)
        await room.refresh()
        XCTAssertEqual(room.messages.count, 71, "the place for the new ones has not moved")
    }

    func testAListThatWasBegunAnew() async {
        let garden = Garden(), room = BoardRoom(garden)
        await garden.write(5)
        await room.refresh()
        XCTAssertFalse(room.hasGap)
        await garden.beginAnew(["n0"])
        await room.refresh()
        XCTAssertEqual(room.messages.map(\.id), ["n0"])
        XCTAssertTrue(room.hasGap)
        // The oldest one that is shown is gone at the computer.
        let other = Garden(), late = BoardRoom(other)
        await other.write(40)
        await late.refresh()
        await other.beginAnew(["n0"])
        await late.readEarlier()
        XCTAssertFalse(late.hasEarlier)
        XCTAssertEqual(late.messages.count, 30)
    }

    func testWhatStaysAndWhatGoes() async {
        let garden = Garden(), room = BoardRoom(garden)
        await garden.write(3)
        await room.refresh()
        for error in [BoardError.busy as Error, KovanError.unreachable("x")] {
            await garden.fail(error)
            await garden.failBoard(error)
            await room.refresh()
            XCTAssertEqual(room.messages.count, 3, "\(error)")
            XCTAssertNotNil(room.board)
        }
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.old, .old])
        await garden.failBoard(BoardError.unreadable)
        await garden.fail(BoardError.none)   // the owner has taken this phone off the list
        await room.refresh()
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.unreadable, .none])
        XCTAssertNil(room.board)
        XCTAssertEqual(room.messages, [])
        await garden.fail(nil)
        await room.refresh()
        XCTAssertEqual(room.messages.count, 3, "from the beginning, and not from the old place")
    }

    /// Found by the reader: a phone that no list is named for had the row after one broken line.
    func testTheWayThereStandsOnlyWhenAListHasAnswered() async {
        let garden = Garden(), room = BoardRoom(garden)
        await garden.failBoard(BoardError.none)
        await garden.fail(KovanError.unreachable("x"))
        XCTAssertFalse(room.isThere || room.isKnown)
        await room.refresh()
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.none, .old])
        XCTAssertFalse(room.isThere, "one says no and one is silent")
        XCTAssertFalse(room.isKnown, "so it is asked again")
        await garden.fail(BoardError.none)
        await room.refresh()
        XCTAssertTrue(room.isKnown, "and now never again")
        XCTAssertFalse(room.isThere)
        await garden.fail(BoardError.unreadable)
        await room.refresh()
        XCTAssertTrue(room.isThere && room.isKnown)
        await garden.fail(nil)
        await garden.write(1)
        await room.refresh()
        await garden.fail(KovanError.unreachable("x"))
        await room.refresh()
        XCTAssertTrue(room.isThere, "what was read is still there")
    }

    func testWhatThePersonHasFetchedStays() async {
        let garden = Garden(), room = BoardRoom(garden)
        await garden.write(1)
        await room.refresh()
        await garden.write(1_199)
        await room.refresh()
        await room.refresh()
        XCTAssertEqual([room.messages.count, room.messages.first?.id == "m200" ? 1 : 0], [1_000, 1])
        await room.readEarlier()
        await room.refresh()
        XCTAssertEqual(room.messages.first?.id, "m170", "a look without news takes nothing away")
        await garden.write(1)
        await room.refresh()
        XCTAssertEqual(room.messages.count, 1_000)
        XCTAssertEqual(room.messages.last?.id, "m1200")
    }

    func testHowManyAreNotShown() async {
        let garden = Garden(), room = BoardRoom(garden)
        await garden.write(70)
        await garden.leave(2)
        await room.refresh()
        XCTAssertEqual(room.leftOut, 2)
        await garden.leave(0)
        await room.refresh()
        XCTAssertEqual(room.leftOut, 2, "a look without news changes nothing")
        await garden.leave(1)
        await room.refresh()
        XCTAssertEqual(room.leftOut, 3, "a new one that is kept back comes without a message")
        await garden.leave(3)
        await room.readEarlier()
        XCTAssertEqual(room.leftOut, 6, "and those between the earlier ones")
        await garden.leave(0)
        await garden.write(1_100)
        await room.refresh()
        XCTAssertEqual(room.leftOut, 0, "what was let go takes its number along")
        await garden.leave(4)
        await garden.beginAnew(["n0"])
        await room.refresh()
        XCTAssertEqual(room.leftOut, 4, "another list, another number")
    }

    func testBehindAClosedDoorNothingIsAsked() async {
        let garden = Garden(), room = BoardRoom(garden) { false }
        await room.refresh()
        await room.readEarlier()
        let asked = await garden.asked
        XCTAssertEqual(asked, [])
        XCTAssertEqual(room.feedPhase, .starting)
    }
}
