import KovanKit
import XCTest
@testable import KovanTerminal

final class LayoutTests: XCTestCase {
    private func layout(_ pane: TerminalSize?) -> TerminalLayout {
        .init(cell: .init(width: 7, height: 14), visible: .init(width: 393, height: 560), pane: pane)
    }

    func testAWidePaneIsAskedForWhole() {
        XCTAssertEqual(layout(.init(columns: 200, rows: 50)).grid, .init(columns: 200, rows: 50))
        XCTAssertEqual(layout(.init(columns: 40, rows: 10)).grid, .init(columns: 40, rows: 10), "the bytes are made for her size")
        XCTAssertEqual(layout(nil).grid, .init(columns: 56, rows: 40))
        XCTAssertEqual(layout(.init(columns: 90_000, rows: 90_000)).grid, .init(columns: 500, rows: 300))
    }

    func testBeforeTheFirstLayoutThereIsAnOrdinarySize() {
        XCTAssertEqual(TerminalLayout(cell: .zero, visible: .zero, pane: nil).grid, .init(columns: 80, rows: 24))
    }

    func testTheBeginningOfTheLinesStaysWhileTheCursorFits() {
        let wide = layout(.init(columns: 200, rows: 50))
        XCTAssertEqual(wide.offset(from: .init(x: 300, y: 0), showing: 10, 5), .zero)
    }

    func testTheCursorCanAlwaysBeSeen() {
        let wide = layout(.init(columns: 200, rows: 50))
        for column in stride(from: 0, to: 200, by: 7) {
            for row in stride(from: 0, to: 50, by: 3) {
                for start in [CGPoint.zero, .init(x: 1007, y: 140), .init(x: 400, y: 70)] {
                    let at = wide.offset(from: start, showing: column, row)
                    let glass = CGRect(origin: at, size: wide.visible)
                    XCTAssertTrue(glass.contains(CGRect(x: CGFloat(column) * 7, y: CGFloat(row) * 14, width: 7, height: 14)), "\(column),\(row)")
                    XCTAssertTrue(CGRect(origin: .zero, size: wide.content).contains(glass), "\(column),\(row)")
                }
            }
        }
    }

    func testAPlaceInSightIsNotMoved() {
        let wide = layout(.init(columns: 200, rows: 50))
        let now = CGPoint(x: 500, y: 100)
        XCTAssertEqual(wide.offset(from: now, showing: 100, 40), now)
    }

    func testTheWheelTakesOnlyWhatTheGlassLeft() {
        var wheel = Wheel()
        XCTAssertEqual(wheel.move(finger: 100, glass: 100, line: 10), 0, "the glass went along")
        XCTAssertEqual(wheel.move(finger: 29, glass: 0, line: 10), 0)
        XCTAssertEqual(wheel.move(finger: 1, glass: 0, line: 10), 1, "three lines are one step")
        XCTAssertEqual(wheel.move(finger: -75, glass: 0, line: 10), -2)
        XCTAssertEqual(wheel.move(finger: -15, glass: 0, line: 10), -1, "the rest is kept")
        XCTAssertEqual(wheel.move(finger: 100_000, glass: 0, line: 10), 20)
        XCTAssertEqual(wheel.move(finger: 100, glass: 0, line: 0), 0)
        XCTAssertEqual(Wheel.report(steps: 2, column: 10, row: 5), Data("\u{1B}[<64;10;5M\u{1B}[<64;10;5M".utf8))
        XCTAssertEqual(Wheel.report(steps: -1, column: 0, row: 0), Data("\u{1B}[<65;1;1M".utf8))
    }

    func testAPathIsOneWordAndTheEndOfASentenceIsNot() {
        func word(_ text: String, _ at: Int) -> String {
            let cells = text.map(String.init), range = Marked.word(in: cells, at: at)
            return cells[range].joined()
        }
        XCTAssertEqual(word("see ~/work/app/Main.swift:42 now", 9), "~/work/app/Main.swift:42")
        XCTAssertEqual(word("Yeniden bağlanıyor.", 10), "bağlanıyor")
        XCTAssertEqual(word("(origin/main)", 3), "origin/main")
        XCTAssertEqual(word("a  b", 1), " ", "no word: only that place")
        XCTAssertEqual(Marked.word(in: ["日", "", "本", "", " "], at: 1), 0...3, "both halves of a wide letter")
        XCTAssertEqual(Marked.word(in: ["a"], at: 7), 7...7)
        for picture in ["🐝", "✅", "❤️"] { for at in 0...1 { XCTAssertEqual(Marked.word(in: [picture, "", "a", "b"], at: at), 0...1, "a picture is one letter, whichever half was pressed") } }
    }

    func testAnEndThatPassesTheOtherTakesItsPart() {
        var marked = Marked(.init(line: 3, column: 10), .init(line: 3, column: 14))
        XCTAssertEqual(marked.move(.last, to: .init(line: 5, column: 2)), .last)
        XCTAssertEqual(marked.move(.last, to: .init(line: 1, column: 9)), .first)
        XCTAssertEqual(marked.first, .init(line: 1, column: 9))
        XCTAssertEqual(marked.last, .init(line: 3, column: 10))
        XCTAssertEqual(marked.move(.first, to: .init(line: 3, column: 10)), .last, "one letter is left")
    }

    func testKeysInBothForms() {
        XCTAssertEqual(TerminalKey.up.bytes(), Data("\u{1B}[A".utf8))
        XCTAssertEqual(TerminalKey.left.bytes(applicationCursor: true), Data("\u{1B}OD".utf8))
        XCTAssertEqual(TerminalKey.backTab.bytes(), Data("\u{1B}[Z".utf8))
        XCTAssertEqual(TerminalKey.enter.bytes(), Data("\r".utf8))
        XCTAssertEqual(TerminalKey.character("2").bytes(), Data("2".utf8))
    }

    func testControlHoldsForOneKeyOrUntilLetGo() {
        var control = ControlKey.up
        control.tap()
        XCTAssertEqual(control, .once)
        control.used()
        XCTAssertEqual(control, .up)
        control.tap(); control.tap(); control.used()
        XCTAssertEqual(control, .locked)
        control.tap()
        XCTAssertEqual(control, .up)
    }
}
