import KovanKit
@testable import KovanTerminal
import XCTest

final class AddressAtTests: XCTestCase {
    /// Lines of `width` columns, filled with blanks.
    private func at(_ line: Int, _ column: Int, _ width: Int, _ lines: String...) -> String? {
        address(at: .init(line: line, column: column)) { index in
            guard lines.indices.contains(index) else { return [] }
            let row = lines[index].map(String.init)
            return row + Array(repeating: "", count: width - row.count)
        }?.shown
    }

    func testTheOneUnderTheFinger() {
        let line = "a https://one.example/x, https://two.example"
        XCTAssertEqual(at(0, 2, 60, line), "https://one.example/x")
        XCTAssertEqual(at(0, 22, 60, line), "https://one.example/x")
        for column in [0, 1, 23, 24, 50] { XCTAssertNil(at(0, column, 60, line), "\(column)") }
        XCTAssertEqual(at(0, 43, 60, line), "https://two.example")
        XCTAssertNil(at(0, 70, 60, line))
    }

    func testALongOneGoesOnInTheNextLine() {
        let lines = ["go https://exampl", "e.org/a/very/long", "/way  and further "]
        for (line, column) in [(0, 5), (1, 0), (1, 16), (2, 3)] {
            XCTAssertEqual(at(line, column, 17, lines[0], lines[1], String(lines[2].prefix(17))), "https://example.org/a/very/long/way", "\(line) \(column)")
        }
        XCTAssertNil(at(2, 7, 17, lines[0], lines[1], String(lines[2].prefix(17))))
    }

    func testALineThatEndsBeforeTheEdgeEndsTheAddress() {
        XCTAssertEqual(at(0, 3, 30, "https://example.org/a", "b/c"), "https://example.org/a")
        XCTAssertNil(at(1, 1, 30, "https://example.org/a", "b/c"))
    }

    func testWideLettersBeforeIt() {
        let row = ["界", "", " "] + "https://example.org".map(String.init)
        XCTAssertEqual(address(at: .init(line: 0, column: 3)) { $0 == 0 ? row : [] }?.shown, "https://example.org")
        XCTAssertNil(address(at: .init(line: 0, column: 1)) { $0 == 0 ? row : [] })
    }
}
