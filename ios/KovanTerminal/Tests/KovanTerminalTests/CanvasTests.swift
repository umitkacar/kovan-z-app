#if canImport(UIKit)
import KovanKit
import UIKit
import XCTest
@testable import KovanTerminal

/// The real view on a glass of 393 points. Runs where UIKit runs: on an iPhone, or as a Mac Catalyst test.
@MainActor
final class CanvasTests: XCTestCase {
    private var window: UIWindow!
    private var engine: SwiftTermEngine!
    private var scroller: TerminalScroller!
    private var line: Line!

    private final class One: AgentSource, @unchecked Sendable {
        let line: Line
        init(_ line: Line) { self.line = line }
        func read() async throws -> AgentReading { .init(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .notReady(.unknown) }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { line }
    }

    override func setUp() async throws {
        line = Line()
        engine = SwiftTermEngine()
        let live = LiveTerminal(agent: .init(pin: "1.2.3.4.5.6", process: "7.8"), source: One(line), engine: engine)
        scroller = TerminalScroller(live)
        scroller.paint(ink: .init(red: 1, green: 0.95, blue: 0.85, alpha: 1), paper: .init(red: 0.063, green: 0.055, blue: 0.039, alpha: 1), cursor: .orange)
        window = UIWindow(frame: .init(x: 0, y: 0, width: 393, height: 600))
        window.addSubview(scroller)
        scroller.frame = window.bounds
        window.isHidden = false
        scroller.layoutIfNeeded()
        keep = live
    }
    private var keep: LiveTerminal!

    private func wait(_ what: String, until done: () -> Bool) async {
        for _ in 0..<300 {
            if done() { return }
            try? await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertTrue(done(), what)
    }

    private func show(_ size: TerminalSize, _ text: String) async {
        line.computer.yield(.size(size))
        line.computer.yield(.bytes(Data(text.utf8)))
        await wait("size") { self.keep.pane == size }
        scroller.pane = size
        scroller.layoutIfNeeded()
        try? await Task.sleep(for: .milliseconds(300))   // the engine draws in its own time
    }

    private func picture(_ name: String) throws {
        let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
        let shot = XCTAttachment(image: image)
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
        if let folder = ProcessInfo.processInfo.environment["PICTURES"] {
            try XCTUnwrap(image.pngData()).write(to: URL(fileURLWithPath: folder).appendingPathComponent(name + ".png"))
        }
    }

    func testAWidePaneKeepsItsColumnsAndTheCursorIsOnTheGlass() async throws {
        let rows = (0..<50).map { "\u{1B}[\($0 + 1);1Hrow \($0) " + String(repeating: "·", count: 180) + " end" }.joined()
        await show(.init(columns: 200, rows: 50), rows + "\u{1B}[48;150H")
        XCTAssertEqual(engine.rows.count, 50)
        XCTAssertTrue(engine.rows[49].hasPrefix("row 49") && engine.rows[49].hasSuffix("end"))
        XCTAssertEqual([engine.cursor.column, engine.cursor.row], [149, 47])
        let cell = engine.cell
        let caret = scroller.convert(CGRect(x: 149 * cell.width, y: 47 * cell.height, width: cell.width, height: cell.height), from: engine.terminal.superview)
        XCTAssertTrue(scroller.bounds.contains(caret), "\(caret) in \(scroller.bounds)")
        try picture("wide")
    }

    func testLargerLettersDoNotChangeTheGrid() async throws {
        await show(.init(columns: 120, rows: 40), "first\r\nsecond")
        for size in [11.0, 14, 22, 12] {
            scroller.letters = size
            scroller.layoutIfNeeded()
            scroller.scrollViewDidEndZooming(scroller, with: nil, atScale: scroller.zoomScale)
            scroller.layoutIfNeeded()
            XCTAssertEqual(engine.rows.count, 40, "\(size)")
            XCTAssertEqual(Array(engine.rows.prefix(2)), ["first", "second"], "\(size)")
            XCTAssertEqual(scroller.letters, size, accuracy: 0.01)
        }
        scroller.letters = 3
        XCTAssertEqual(scroller.letters, 11, accuracy: 0.01)
    }

    func testOlderLinesCanBeSeenAndTheEndComesBack() async throws {
        await show(.init(columns: 56, rows: 20), (0..<200).map { "line \($0)" }.joined(separator: "\r\n"))
        XCTAssertGreaterThan(scroller.contentSize.height, scroller.bounds.height * 3)
        let end = scroller.contentOffset.y
        XCTAssertGreaterThan(end, 0)
        scroller.scrollViewWillBeginDragging(scroller)
        scroller.contentOffset.y = 0
        scroller.layoutIfNeeded()
        try? await Task.sleep(for: .milliseconds(200))
        try picture("older")
        XCTAssertEqual(engine.older.contentOffset.y, 0, accuracy: 1, "the engine shows its oldest line")
        line.computer.yield(.bytes(Data("\r\nnew".utf8)))
        try? await Task.sleep(for: .milliseconds(200))
        XCTAssertEqual(scroller.contentOffset.y, 0, accuracy: 1, "new lines do not pull it away")
        keep.press(.escape)
        try? await Task.sleep(for: .milliseconds(200))
        XCTAssertEqual(scroller.contentOffset.y, end + engine.cell.height, accuracy: 1)
        try picture("end")
    }

    /// The ctrl of the bar and a letter of the phone's keyboard: what stops an agent.
    func testControlAndCStopsAndLetsGo() async throws {
        await show(.init(columns: 56, rows: 20), "$ ")
        let keyboard = try XCTUnwrap(engine.terminal as? UIKeyInput)
        keep.control.tap()
        keyboard.insertText("c")
        XCTAssertEqual(keep.control, .up, "one tap holds it for one key")
        keyboard.insertText("c")
        keep.control.tap()
        keep.control.tap()
        keyboard.insertText("c")
        keyboard.insertText("d")
        XCTAssertEqual(keep.control, .locked)
        await wait("four keys") { self.line.log.count == 4 }
        XCTAssertEqual(line.log, ["\u{3}", "c", "\u{3}", "\u{4}"])
    }

    /// KOVAN's own view keeps no older lines. The finger that goes on asks the computer for them.
    func testAFingerThatGoesOnLooksBackOnTheComputer() async throws {
        await show(.init(columns: 56, rows: 50), "picture\u{1B}[50;1H")
        let height = engine.cell.height * scroller.zoomScale, end = scroller.contentOffset.y
        XCTAssertGreaterThan(end, 0)
        scroller.go(to: 0, at: .zero, begins: true)
        scroller.contentOffset.y = 0   // the glass follows the finger to the top of the picture
        scroller.go(to: end, at: .zero, begins: false)
        XCTAssertEqual(line.log, [], "so far the glass had room")
        scroller.go(to: end + 6.5 * height, at: .init(x: 1, y: 1), begins: false)
        await wait("report") { !self.line.log.isEmpty }
        XCTAssertEqual(line.log, ["\u{1B}[<64;1;1M\u{1B}[<64;1;1M"])
    }

    func testOlderLinesOfTheEngineNeedNoWheel() async throws {
        await show(.init(columns: 56, rows: 20), (0..<200).map { "line \($0)" }.joined(separator: "\r\n"))
        scroller.go(to: 0, at: .zero, begins: true)
        scroller.go(to: 900, at: .zero, begins: false)
        try? await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(line.log, [])
    }

    /// A pane of 34 rows on a glass of 40: no empty third while there are older lines.
    func testATallGlassIsFilledWithOlderLines() async throws {
        await show(.init(columns: 56, rows: 34), (0..<200).map { "line \($0)" }.joined(separator: "\r\n"))
        XCTAssertEqual(scroller.contentOffset.y + scroller.bounds.height, scroller.contentSize.height, accuracy: 1)
        XCTAssertFalse(engine.older.isHidden)
        XCTAssertEqual(engine.older.frame.maxY, engine.terminal.frame.minY, accuracy: 1, "one stands right above the other")
        XCTAssertLessThanOrEqual(engine.older.frame.minY, scroller.contentOffset.y / scroller.zoomScale)
        XCTAssertEqual(engine.older.contentOffset.y, engine.older.frame.minY, accuracy: 1, "and shows the lines of that place")
        try picture("filled")
        for y in stride(from: 0, through: scroller.contentSize.height - scroller.bounds.height, by: 97) {
            scroller.contentOffset.y = y
            let glass = CGRect(origin: scroller.contentOffset, size: scroller.bounds.size).applying(.init(scaleX: 1 / scroller.zoomScale, y: 1 / scroller.zoomScale))
            let top = engine.older.isHidden ? engine.terminal.frame.minY : engine.older.frame.minY
            XCTAssertLessThanOrEqual(top, glass.minY + 1, "\(y)")
            XCTAssertGreaterThanOrEqual(engine.terminal.frame.maxY, glass.maxY - 1, "\(y)")
        }
    }

    /// The engine's view jumps to the end by itself, for example when its frame changes. It has to be brought back.
    func testAViewThatJumpedToTheEndIsBroughtBack() async throws {
        await show(.init(columns: 56, rows: 34), (0..<200).map { "line \($0)" }.joined(separator: "\r\n"))
        let place = engine.older.frame.minY
        engine.showOlder(line: 10_000)
        try? await Task.sleep(for: .milliseconds(300))
        XCTAssertEqual(engine.older.contentOffset.y, place, accuracy: 1, "by itself, with the next frame")

        engine.showOlder(line: 10_000)
        line.computer.yield(.bytes(Data("\r\nnew".utf8)))
        try? await Task.sleep(for: .milliseconds(300))
        XCTAssertEqual(engine.older.contentOffset.y, engine.older.frame.minY, accuracy: 1)
        XCTAssertEqual(engine.older.frame.maxY, engine.terminal.frame.minY, accuracy: 1)
        try picture("brought-back")
    }

    func testATapOnAnAddressAsksForThePage() async throws {
        await show(.init(columns: 56, rows: 34), (0..<200).map { "line \($0) at https://example.org/\($0)." }.joined(separator: "\r\n"))
        let marker = try XCTUnwrap(scroller.marker)
        func point(_ line: Int, _ column: Int) -> CGPoint {
            let foot = scroller.foot(of: .init(line: line, column: column), after: false)
            return CGPoint(x: foot.x + 2, y: foot.y - 3)
        }
        XCTAssertNil(marker.address(at: point(190, 14)), "nobody takes it: it is text")
        marker.openAddress = { _ in }
        XCTAssertEqual(marker.address(at: point(190, 14))?.shown, "https://example.org/190")
        XCTAssertEqual(marker.address(at: point(150, 30))?.shown, "https://example.org/150", "in the older lines too")
        XCTAssertNil(marker.address(at: point(190, 2)))
        XCTAssertNil(marker.address(at: point(190, 50)), "beside the text the keyboard opens")
        marker.begin(at: point(190, 14))
        XCTAssertNil(marker.address(at: point(150, 30)), "while something is marked a tap lets it go")
    }

    func testAWordIsMarkedByALongPressAndCopied() async throws {
        await show(.init(columns: 56, rows: 34), (0..<200).map { "line \($0) in ~/work/file-\($0).swift ok" }.joined(separator: "\r\n"))
        let marker = try XCTUnwrap(scroller.marker)
        var copied: [String] = []
        marker.copy = { copied.append($0) }
        func point(_ line: Int, _ column: Int) -> CGPoint {
            let foot = scroller.foot(of: .init(line: line, column: column), after: false)
            return CGPoint(x: foot.x + 2, y: foot.y - 3)
        }
        marker.begin(at: point(190, 14))
        XCTAssertEqual(engine.markedText, "~/work/file-190.swift")
        try? await Task.sleep(for: .milliseconds(300))
        try picture("marked")
        let letter = scroller.convert(CGPoint(x: point(190, 14).x, y: point(190, 14).y + 2), to: window)
        XCTAssertGreaterThan(try red(at: letter), 0.7, "the mark can be seen: \(letter)")
        marker.copyMarked()
        XCTAssertEqual(copied, ["~/work/file-190.swift"])
        XCTAssertNil(marker.marked)

        // Over the border between the two views, with new lines coming in.
        marker.begin(at: point(150, 0))
        marker.move(marker.handle(.last), to: point(171, 7))
        line.computer.yield(.bytes(Data("\r\nnew".utf8)))
        try? await Task.sleep(for: .milliseconds(300))
        marker.copyMarked()
        let lines = try XCTUnwrap(copied.last).split(separator: "\n").map(String.init)
        XCTAssertEqual(lines.count, 22)
        XCTAssertEqual(lines.first, "line 150 in ~/work/file-150.swift ok")
        XCTAssertEqual(lines.last, "line 171")
    }

    func testMarkingSendsNothingToTheComputer() async throws {
        await show(.init(columns: 56, rows: 20), "hello world")
        let marker = try XCTUnwrap(scroller.marker), step = 7 * engine.cell.height * scroller.zoomScale
        scroller.go(to: 0, at: .zero, begins: true)
        marker.begin(at: .init(x: 2, y: 3))
        scroller.go(to: step, at: .zero, begins: false)
        marker.move(marker.handle(.last), to: .init(x: 90, y: 3))
        scroller.go(to: 2 * step, at: .zero, begins: false)
        marker.clear()
        try? await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(line.log, [])
        scroller.go(to: 3 * step, at: .zero, begins: false)
        await wait("and afterwards the wheel turns again") { !self.line.log.isEmpty }
    }

    func testAKeyLetsTheMarkGo() async throws {
        await show(.init(columns: 56, rows: 20), "hello world")
        let marker = try XCTUnwrap(scroller.marker)
        marker.begin(at: .init(x: 2, y: 3))
        XCTAssertEqual(engine.markedText, "hello")
        XCTAssertFalse(engine.terminal.isUserInteractionEnabled)
        keep.press(.escape)
        XCTAssertNil(marker.marked)
        XCTAssertTrue(engine.terminal.isUserInteractionEnabled)
    }

    func testARecordedViewIsDrawn() async throws {
        let file = try XCTUnwrap(Bundle.module.url(forResource: "view", withExtension: "json", subdirectory: "Fixtures"))
        let recording = try JSONDecoder().decode(TerminalRecording.self, from: Data(contentsOf: file))
        await show(.init(columns: recording.columns, rows: recording.rows), recording.chunks.map { String(decoding: $0.bytes, as: UTF8.self) }.joined())
        try picture("recorded")
        let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
        XCTAssertGreaterThan(colours(in: image), 3, "letters in colours, not an empty glass")
    }

    /// The paper of the terminal is nearly black, the mark is orange.
    private func red(at point: CGPoint) throws -> CGFloat {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(bounds: CGRect(x: point.x, y: point.y, width: 1, height: 1), format: format)
            .image { _ in window.drawHierarchy(in: window.bounds, afterScreenUpdates: true) }
        var pixel = [UInt8](repeating: 0, count: 4)
        let context = CGContext(data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        context?.draw(try XCTUnwrap(image.cgImage), in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return CGFloat(pixel[0]) / 255
    }

    private func colours(in image: UIImage) -> Int {
        guard let picture = image.cgImage else { return 0 }
        let width = 200, height = 300
        var pixels = [UInt32](repeating: 0, count: width * height)
        let context = CGContext(data: &pixels, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        context?.draw(picture, in: CGRect(x: 0, y: 0, width: width, height: height))
        return Set(pixels.map { $0 & 0x00C0C0C0 }).count
    }
}
#endif
