import XCTest
@testable import KovanKit

final class ScreenLinkTests: XCTestCase {
    private func screen(_ mark: String, _ lines: [String], scrolled: [String] = [], history: Int = 0, columns: Int = 20,
                        cursor: String = #"{"x":0,"y":0,"visible":true}"#) throws -> PaneScreen {
        let list = { (l: [String]) in String(decoding: try! JSONEncoder().encode(l), as: UTF8.self) }
        let json = #"{"mark":"\#(mark)","columns":\#(columns),"rows":\#(lines.count),"cursor":\#(cursor),"history":\#(history),"scrolled":\#(list(scrolled)),"lines":\#(list(lines))}"#
        return try JSONDecoder().decode(PaneScreen.self, from: Data(json.utf8))
    }

    /// Gives out prepared answers one by one, then waits like a computer where nothing happens. Remembers what was asked.
    private actor Script {
        private var answers: [Result<PaneScreen, Error>]
        private(set) var asked: [String] = []
        init(_ answers: [Result<PaneScreen, Error>]) { self.answers = answers }
        func next(_ since: String?, _ history: Int?) async throws -> PaneScreen {
            asked.append("\(since ?? "-") \(history.map(String.init) ?? "-")")
            guard !answers.isEmpty else {
                try await Task.sleep(for: .seconds(60))
                throw CancellationError()
            }
            return try answers.removeFirst().get()
        }
    }

    private func events(_ answers: [Result<PaneScreen, Error>], patience: Int = 3, until count: Int = .max) async -> ([TerminalEvent], [String]) {
        let script = Script(answers)
        let link = ScreenLink(pause: .milliseconds(1), patience: patience) { try await script.next($0, $1) }
        var seen: [TerminalEvent] = []
        for await event in link.events {
            seen.append(event)
            if seen.count == count { link.close() }
        }
        return (seen, await script.asked)
    }

    func testAPictureIsDrawnWholeAndScrolledLinesArePushedOutAtTheTop() throws {
        let picture = try XCTUnwrap(try screen("a", ["one", "\u{1B}[31mtwo"], scrolled: ["old"], cursor: #"{"x":3,"y":1,"visible":false}"#).picture)
        let line = "\u{0F}\u{1B}[0m\u{1B}[2K"
        XCTAssertEqual(String(decoding: picture.bytes, as: UTF8.self),
                       "\u{1B}[?2026h\u{1B}[?25l\u{1B}[?7l\u{1B})0\u{1B}[H" + line + "old\r\n" + line + "one\r\n" + line + "\u{1B}[31mtwo"
                       + "\u{0F}\u{1B}[0m\u{1B}[2;4H\u{1B}[?2026l")
    }

    func testTheCursorStaysInsideAndMissingLinesAreEmpty() throws {
        let json = #"{"mark":"a","columns":5,"rows":3,"cursor":{"x":99,"y":-4,"visible":true},"history":0,"lines":["x"]}"#
        let text = String(decoding: try XCTUnwrap(try JSONDecoder().decode(PaneScreen.self, from: Data(json.utf8)).picture).bytes, as: UTF8.self)
        XCTAssertEqual(text.components(separatedBy: "\r\n").count, 3)
        XCTAssertTrue(text.hasSuffix("\u{1B}[1;5H\u{1B}[?25h\u{1B}[?2026l"), text)
    }

    func testASizeThatCannotBeIsRefused() {
        for size in [(0, 24), (80, 0), (5000, 24)] {
            let json = #"{"mark":"a","columns":\#(size.0),"rows":\#(size.1),"cursor":{"x":0,"y":0,"visible":true},"history":0,"lines":[]}"#
            XCTAssertThrowsError(try JSONDecoder().decode(PaneScreen.self, from: Data(json.utf8)))
        }
    }

    func testItAsksForWhatItHasNotSeenAndNamesTheSizeBeforeThePicture() async throws {
        let same = try JSONDecoder().decode(PaneScreen.self, from: Data(#"{"mark":"a","unchanged":true}"#.utf8))
        let first = try screen("a", ["one"], history: 7), wider = try screen("b", ["one"], history: 9, columns: 30)
        let (seen, asked) = await events([.success(first), .success(same), .success(wider)], until: 4)
        XCTAssertEqual(seen, [.size(TerminalSize(columns: 20, rows: 1)), .bytes(first.picture!.bytes),
                              .size(TerminalSize(columns: 30, rows: 1)), .bytes(wider.picture!.bytes)])
        XCTAssertEqual(asked.prefix(3), ["- -", "a 7", "a 7"])
    }

    func testABrokenLineSaysThatThePictureIsOldAndGoesOnByItself() async throws {
        let first = try screen("a", ["one"]), then = try screen("b", ["two"])
        let (seen, _) = await events([.success(first), .failure(KovanError.unreachable("x")), .failure(KovanError.unreachable("x")), .success(then)], until: 4)
        XCTAssertEqual(seen, [.size(TerminalSize(columns: 20, rows: 1)), .bytes(first.picture!.bytes), .waiting, .bytes(then.picture!.bytes)])
    }

    func testEachEndHasItsReason() async throws {
        let ends: [(KovanError, TerminalEnd)] = [(.server(410, "pane_gone"), .paneChanged), (.notFound, .refused(.oldCore)), (.unauthorized, .revoked)]
        for (error, end) in ends {
            let (seen, _) = await events([.failure(error)])
            XCTAssertEqual(seen, [.ended(end)])
        }
        let (lost, _) = await events(Array(repeating: .failure(KovanError.unreachable("x")), count: 5), patience: 3)
        XCTAssertEqual(lost, [.waiting, .ended(.lost)])
    }

    /// Nobody looks, nothing is asked: the phone sleeps and the computer has no work with it.
    func testHiddenItAsksForNothing() async throws {
        let first = try screen("a", ["one"])
        let script = Script(Array(repeating: .success(first), count: 500))
        let link = ScreenLink(pause: .milliseconds(1)) { try await script.next($0, $1) }
        for await event in link.events { if case .bytes = event { break } }
        let other = ScreenLink(pause: .milliseconds(1)) { try await script.next($0, $1) }
        await other.show(false)
        try await Task.sleep(for: .milliseconds(120))
        let before = await script.asked.count
        try await Task.sleep(for: .milliseconds(300))
        let after = await script.asked.count
        XCTAssertLessThanOrEqual(after - before, 1)
        other.close()
        link.close()
    }
}
