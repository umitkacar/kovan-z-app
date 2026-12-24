@testable import KovanKit
import XCTest

/// "What happened": the mark is the phone's, one for each computer, and it moves only when the person has seen the page.
@MainActor final class HappenedRoomTests: XCTestCase {
    /// A computer with a book of places 0, 1, 2 ... One row stands behind each.
    private actor Book: AgentSource {
        nonisolated let computer: String
        nonisolated let isSample: Bool
        var id = "a", last = 0, begun = 0.0, now = 200_000.0
        private(set) var asked: [String?] = []
        var trouble: Error?
        private var held: [CheckedContinuation<Void, Never>] = [], holds = false

        init(_ computer: String = "studio", isSample: Bool = false) { (self.computer, self.isSample) = (computer, isSample) }

        func write(_ count: Int = 1) { last += count; now += 100 }
        func beginAnew() { (id, last, begun) = ("b", 1, now); now += 100 }
        func pass(_ seconds: Double) { now += seconds }
        func fail(_ error: Error?) { trouble = error }
        func hold(_ now: Bool) { holds = now }
        func waiting() -> Int { held.count }
        func release() { held.forEach { $0.resume() }; held = [] }

        func happened(after cursor: String?) async throws -> HappenedReading {
            asked.append(cursor)
            let trouble = trouble, last = last
            if holds { await withCheckedContinuation { held.append($0) } }
            if let trouble { throw trouble }
            let parts = cursor?.split(separator: "-") ?? [], knows = parts.first.map(String.init) == id
            let place = knows ? Int(parts[1]) ?? 0 : 0
            let rows = (place..<max(place, last)).reversed().map {
                Happened.Row(name: "bee \($0 + 1)", session: "garden", pane: "%\($0)", agent: AgentID(pin: "p\($0)", process: "7.1"), finished: 1)
            }
            let since = knows ? now - 150 : max(begun, now - 86_400)
            return HappenedReading(happened: Happened(rows: rows, cursor: "\(id)-\(last)", since: Date(timeIntervalSince1970: since), isComplete: cursor == nil || knows),
                                   at: Date(timeIntervalSince1970: now))
        }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
    }

    private let suite = "happened.\(UUID().uuidString)"
    private lazy var defaults = UserDefaults(suiteName: suite)!
    override func tearDown() { defaults.removePersistentDomain(forName: suite) }

    private func room(_ book: Book) -> HappenedRoom { HappenedRoom(book, defaults: defaults) }
    private func names(_ room: HappenedRoom) -> [String]? { room.reading?.happened.rows.map(\.name) }

    func testTheFirstLookIsTheLastDayAndTheNextOneBeginsBehindIt() async {
        let book = Book()
        await book.write(2)
        let first = room(book)
        XCTAssertEqual(first.phase, .starting)
        XCTAssertNil(first.span)
        await first.refresh()
        XCTAssertEqual(first.phase, .live)
        XCTAssertEqual(first.span, .lastDay)
        XCTAssertEqual(names(first), ["bee 2", "bee 1"])
        let looked = first.reading?.at
        first.hasBeenSeen()
        await book.write()
        let second = room(book)
        await second.refresh()
        XCTAssertEqual(names(second), ["bee 3"])
        XCTAssertEqual(second.span, looked.map(HappenedRoom.Span.sinceLook), "the time of the look, by the computer's clock")
    }

    func testNothingGoesAwayWhileThePageStandsThere() async {
        let book = Book(), room = room(book)
        await book.write()
        await room.refresh()
        room.hasBeenSeen()   // the app goes to the background and comes back, or a page of an agent lies over this one
        await book.write()
        await room.refresh()
        XCTAssertEqual(names(room), ["bee 2", "bee 1"])
        let asked = await book.asked
        XCTAssertEqual(asked, [nil, nil], "one visit asks from one place")
    }

    func testAPageThatNobodyLeftMovesNothing() async {
        let book = Book()
        await book.write()
        await room(book).refresh()
        let next = room(book)
        await next.refresh()
        XCTAssertEqual(names(next), ["bee 1"], "a reading is not a look")
    }

    func testWithoutAReadingThereIsNothingToHaveSeen() async {
        let book = Book()
        await book.write()
        let seen = room(book)
        await seen.refresh()
        seen.hasBeenSeen()
        let blind = room(book)
        await book.write()
        await book.fail(KovanError.unreachable("gone"))
        await blind.refresh()
        XCTAssertEqual(blind.phase, .old)
        blind.hasBeenSeen()
        await book.fail(nil)
        let next = room(book)
        await next.refresh()
        XCTAssertEqual(names(next), ["bee 2"])
    }

    func testEachComputerHasItsOwnMark() async {
        let studio = Book("studio"), laptop = Book("laptop")
        await studio.write(2)
        await laptop.write(2)
        let one = room(studio)
        await one.refresh()
        one.hasBeenSeen()
        let other = room(laptop)
        await other.refresh()
        XCTAssertEqual(names(other), ["bee 2", "bee 1"])
        let asked = await laptop.asked
        XCTAssertEqual(asked, [nil], "the place in one book means nothing in another")
    }

    func testABookBegunAnewIsNotCalledSinceTheLook() async {
        let book = Book()
        await book.write(3)
        let first = room(book)
        await first.refresh()
        first.hasBeenSeen()
        await book.pass(50)
        await book.beginAnew()
        let next = room(book)
        await next.refresh()
        XCTAssertEqual(next.reading?.happened.isComplete, false)
        XCTAssertEqual(next.span, .from(Date(timeIntervalSince1970: 200_150)), "it tells only from its own beginning")
        await book.pass(200_000)
        await next.refresh()
        XCTAssertEqual(next.span, .lastDay)
    }

    func testAnOldComputerAndOneThatIsGone() async {
        let book = Book(), room = room(book)
        await book.write()
        await room.refresh()
        await book.fail(KovanError.unreachable("gone"))
        await room.refresh()
        XCTAssertEqual(room.phase, .old)
        XCTAssertEqual(names(room), ["bee 1"], "the last reading stays")
        await book.fail(TasksError.oldHost)
        await room.refresh()
        XCTAssertEqual(room.phase, .oldHost)
        XCTAssertNil(room.reading)
    }

    func testAnAnswerThatComesLateTakesNothingBack() async {
        let book = Book(), room = room(book)
        await book.write()
        await book.hold(true)
        async let slow: Void = room.refresh()
        while await book.waiting() == 0 { await Task.yield() }
        await book.hold(false)
        await book.write()
        await room.refresh()
        await book.release()   // the first question is answered after the second one
        await slow
        XCTAssertEqual(names(room), ["bee 2", "bee 1"])
    }

    func testBehindTheClosedDoorNothingIsReadAndNothingIsSeen() async {
        final class Door { var isClosed = false }
        let book = Book(), door = Door()
        let room = HappenedRoom(book, defaults: defaults) { !door.isClosed }
        await book.write()
        await room.refresh()
        door.isClosed = true
        await book.write()
        await room.refresh()
        XCTAssertEqual(names(room), ["bee 1"], "nobody reads behind the door")
        room.hasBeenSeen()
        XCTAssertNil(SeenMark.load(of: "studio", from: defaults))
        door.isClosed = false
        await room.refresh()
        room.hasBeenSeen()
        XCTAssertEqual(names(room), ["bee 2", "bee 1"])
        XCTAssertEqual(SeenMark.load(of: "studio", from: defaults)?.cursor, "a-2")
    }

    func testTheSampleKeepsNoMark() async {
        let book = Book("sample", isSample: true)
        await book.write()
        let first = room(book)
        await first.refresh()
        first.hasBeenSeen()
        XCTAssertNil(SeenMark.load(of: "sample", from: defaults))
    }
}
