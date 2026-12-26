import KovanKit
import XCTest
@testable import KovanTerminal

/// A computer in memory: it sends what the test says and keeps what arrives, with a slow line if asked.
final class Line: TerminalLink, @unchecked Sendable {
    let events: AsyncStream<TerminalEvent>
    let computer: AsyncStream<TerminalEvent>.Continuation
    private let lock = NSLock()
    private var arrived: [String] = [], seen: [Int] = [], closes = 0
    private let delay: Duration?

    let saysPresent: Bool

    init(delay: Duration? = nil, saysPresent: Bool = false) {
        self.delay = delay
        self.saysPresent = saysPresent
        (events, computer) = AsyncStream.makeStream()
    }

    var log: [String] { lock.withLock { arrived } }
    var drawnTotals: [Int] { lock.withLock { seen } }
    var closed: Int { lock.withLock { closes } }

    /// How long before its arrival here each key was pressed.
    var ages: [TimeInterval] { lock.withLock { waits } }
    private var waits: [TimeInterval] = []

    func type(_ bytes: Data, at pressed: Date) async {
        lock.withLock { waits.append(Date().timeIntervalSince(pressed)) }
        await type(bytes)
    }
    func type(_ bytes: Data) async {
        if let delay { try? await Task.sleep(for: delay) }
        lock.withLock { arrived.append(String(decoding: bytes, as: UTF8.self)) }
    }
    func resize(_ size: TerminalSize) async { lock.withLock { arrived.append("\(size.columns)x\(size.rows)") } }
    func fit(_ size: TerminalSize?) async { lock.withLock { arrived.append(size.map { "fit \($0.columns)x\($0.rows)" } ?? "fit back") } }
    func show(_ visible: Bool) async { lock.withLock { arrived.append(visible ? "seen" : "hidden") } }
    func drawn(_ total: Int) async { lock.withLock { seen.append(total) } }
    func close() { lock.withLock { closes += 1 } }
}

@MainActor
final class SessionTests: XCTestCase {
    private var engine: SwiftTermEngine!
    private var session: TerminalSession!

    override func setUp() async throws {
        engine = SwiftTermEngine(columns: 40, rows: 6)
        session = TerminalSession(engine: engine)
    }

    private func wait(_ what: String, until done: @escaping () -> Bool) async {
        for _ in 0..<300 {
            if done() { return }
            try? await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertTrue(done(), what)
    }

    /// Open, with a first picture: three bytes that draw nothing.
    private func open(_ line: Line) async {
        session.run(line)
        line.computer.yield(.opened)
        line.computer.yield(.bytes(Data("\u{1B}[m".utf8)))
        await wait("live") { line.drawnTotals == [3] }
    }

    /// The byte counts and not the key; letters and arrows have said nothing to her.
    func testWhatIsSentOffIsTold() async {
        var returns = 0
        session.returned = { returns += 1 }
        engine.type("\r")
        XCTAssertEqual(returns, 0, "before the first picture nothing goes")
        let line = Line()
        await open(line)
        engine.type("go on")
        engine.type("\u{1B}[A")
        XCTAssertEqual(returns, 0)
        engine.type("\r")
        engine.type("text\n")
        XCTAssertEqual(returns, 2)
    }

    func testKeysArriveInTheOrderInWhichTheyWereMade() async {
        let line = Line()
        await open(line)
        let keys = (0..<300).map { "\($0) " }
        for key in keys { engine.type(key) }
        await wait("all keys") { line.log.count == 300 }
        XCTAssertEqual(line.log, keys)
    }

    func testAnswerKeysAndSizesShareOneOrder() async {
        let line = Line(delay: .milliseconds(5))
        await open(line)
        engine.type("a")
        engine.feed(Data("\u{1B}[5n".utf8))
        engine.type("b")
        session.resize(.init(columns: 50, rows: 7))
        engine.type("c")
        session.show(false)
        await wait("all") { line.log.count == 6 }
        XCTAssertEqual(line.log, ["a", "\u{1B}[0n", "b", "50x7", "c", "hidden"])
    }

    func testTheComputerHearsHowMuchWasDrawn() async {
        let line = Line()
        await open(line)
        line.computer.yield(.bytes(Data("abc".utf8)))
        line.computer.yield(.bytes(Data("ş".utf8)))
        await wait("drawn") { line.drawnTotals.count == 3 }
        XCTAssertEqual(line.drawnTotals, [3, 6, 8])
        XCTAssertEqual(engine.rows.first, "abcş")
    }

    func testAfterHerEndNothingGoesOutAndThePictureStays() async {
        let line = Line(delay: .milliseconds(60))
        await open(line)
        line.computer.yield(.bytes(Data("last words".utf8)))
        await wait("picture") { self.engine.rows.first == "last words" }
        for key in ["1", "2", "3"] { engine.type(key) }   // the slow line still holds them
        line.computer.yield(.ended(.agentEnded))
        await wait("ended") { self.session.phase == .ended(.agentEnded) }
        engine.type("y")
        session.resize(.init(columns: 50, rows: 7))
        line.computer.yield(.bytes(Data(" and more".utf8)))
        try? await Task.sleep(for: .milliseconds(200))
        XCTAssertLessThanOrEqual(line.log.count, 1, "only what was already on its way: \(line.log)")
        XCTAssertFalse(line.log.contains("y"))
        XCTAssertEqual(engine.rows.first, "last words")
        XCTAssertEqual(line.closed, 1)
    }

    func testABrokenLineIsLostAndNotAnEndOfTheAgent() async {
        let line = Line()
        await open(line)
        line.computer.finish()
        await wait("lost") { self.session.phase == .ended(.lost) }
    }

    func testNothingIsTypedBeforeTheFirstPicture() async {
        let line = Line()
        session.run(line)
        engine.type("too early")
        line.computer.yield(.opened)
        await wait("live") { self.session.phase == .live }
        engine.type("on an empty glass")
        line.computer.yield(.bytes(Data("picture".utf8)))
        await wait("picture") { self.engine.rows.first == "picture" }
        engine.type("now")
        await wait("key") { !line.log.isEmpty }
        XCTAssertEqual(line.log, ["now"])
    }

    func testASecondLinkIsClosedAtOnce() async {
        let first = Line(), second = Line()
        await open(first)
        session.run(second)
        XCTAssertEqual([first.closed, second.closed], [0, 1])
        session.close()
        XCTAssertEqual(first.closed, 1)
        XCTAssertEqual(session.phase, .ended(.lost))
    }

    func testKeysThatWaitedTooLongAreNotSentAndAnswersAre() async {
        session = TerminalSession(engine: engine, patience: .milliseconds(80))
        let line = Line(delay: .milliseconds(150))
        await open(line)
        engine.type("a")   // on its way at once, and slow
        engine.type("1")
        engine.feed(Data("\u{1B}[5n".utf8))
        try? await Task.sleep(for: .milliseconds(100))
        engine.type("\r")   // young, but behind a key that is lost
        await wait("dropped") { self.session.droppedKeys }
        await wait("answer") { line.log.count == 2 }
        try? await Task.sleep(for: .milliseconds(50))   // the line is free again
        engine.type("b")
        await wait("the next key") { line.log.count == 3 }
        XCTAssertEqual(line.log, ["a", "\u{1B}[0n", "b"])
        session.forgetDroppedKeys()
        XCTAssertFalse(session.droppedKeys)
    }

    func testTheMomentOfThePressGoesWithTheKey() async {
        let line = Line(delay: .milliseconds(200))
        await open(line)
        engine.type("a")
        engine.type("b")   // waits here while the line is busy with the first
        await wait("both") { line.log == ["a", "b"] }
        XCTAssertLessThan(line.ages[0], 0.1)
        XCTAssertGreaterThan(line.ages[1], 0.18, "the press counts and not the sending")
    }

    func testNoKeyGoesToAnOldPicture() async {
        let line = Line()
        await open(line)
        session.show(false)
        engine.type("1")
        session.show(true)
        engine.type("2")   // seen again, and still the old picture
        engine.feed(Data("\u{1B}[5n".utf8))
        line.computer.yield(.bytes(Data("now".utf8)))
        await wait("the new picture") { self.engine.rows.first == "now" }
        engine.type("3")
        await wait("the key") { line.log.last == "3" }
        XCTAssertEqual(line.log, ["hidden", "seen", "\u{1B}[0n", "3"])
        XCTAssertTrue(session.droppedKeys)

        line.computer.yield(.waiting)
        await wait("waiting") { self.session.isWaiting }
        engine.type("4")
        try? await Task.sleep(for: .milliseconds(30))
        XCTAssertEqual(line.log.last, "3")
    }

    func testAComputerThatSaysPresentIsWaitedFor() async {
        let line = Line(saysPresent: true)
        await open(line)
        engine.type("a")   // the first picture is the present one
        session.show(false)
        session.show(true)
        line.computer.yield(.bytes(Data("old, for a new size".utf8)))
        await wait("bytes") { self.engine.rows.first == "old, for a new size" }
        engine.type("b")
        line.computer.yield(.present(bytes: 25))   // 3 + 19 are drawn, 3 are missing
        line.computer.yield(.bytes(Data("\u{1B}[H".utf8)))
        await wait("drawn") { line.drawnTotals.last == 25 }
        engine.type("c")
        await wait("the key") { line.log.last == "c" }
        XCTAssertEqual(line.log, ["a", "hidden", "seen", "c"])
    }

    func testEachLookHasItsOwnAnswer() {
        var sight = Sight()
        sight.saysPresent = true
        XCTAssertFalse(sight.isFresh, "an empty glass")
        sight.drew(until: 10)
        XCTAssertTrue(sight.isFresh)
        sight.look(false)
        sight.look(true)
        sight.look(true)
        sight.present(at: 10)
        XCTAssertFalse(sight.isFresh, "that was for the look before")
        sight.present(at: 12)
        XCTAssertFalse(sight.isFresh)
        sight.drew(until: 12)
        XCTAssertTrue(sight.isFresh)
        sight.look(false)
        XCTAssertFalse(sight.isFresh)
        sight.present(at: 0)
        XCTAssertFalse(sight.isFresh, "nobody looks")
    }
}
