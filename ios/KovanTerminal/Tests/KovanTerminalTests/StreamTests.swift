import SwiftTerm
import XCTest
@testable import KovanTerminal

/// tests/contract/terminal: what a phone really got from a private computer, and between the bytes the true picture that the
/// terminal core had at that moment. Android's engine is held against the same files, so both phones draw the same.
@MainActor
final class StreamTests: XCTestCase {
    private func file(_ name: String) throws -> [String: Any] {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { root.deleteLastPathComponent() }
        return try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: root.appending(path: "tests/contract/terminal/\(name).json"))) as? [String: Any])
    }

    private struct Run: Equatable { var text: String, look: String }

    private func name(_ color: Attribute.Color?) -> String? {
        switch color {
        case .ansi256(let code): "\(code)"
        case .trueColor(let r, let g, let b): "[\(r), \(g), \(b)]"
        case .defaultColor, .defaultInvertedColor, nil: nil
        }
    }

    private func look(ink: String?, paper: String?, line: String?, under: String?, looks: [String]) -> String {
        [ink.map { "ink \($0)" }, paper.map { "paper \($0)" }, line.map { "line \($0)" }, under.map { "under \($0)" }].compactMap { $0 }
            .joined(separator: ", ") + (looks.isEmpty ? "" : " " + looks.sorted().joined(separator: " "))
    }

    private func look(_ a: Attribute) -> String {
        let styles: [(CharacterStyle, String)] = [(.bold, "bold"), (.dim, "faint"), (.italic, "italic"), (.blink, "blinking"), (.inverse, "turned"),
                                                  (.invisible, "hidden"), (.crossedOut, "struck")]
        return look(ink: name(a.fg), paper: name(a.bg), line: name(a.underlineColor), under: a.underlineStyle == .none ? nil : a.underlineStyle == .curly ? "curled" : "\(a.underlineStyle)",
                    looks: styles.filter { a.style.contains($0.0) }.map(\.1))
    }

    private func runs(_ cells: [TerminalCellSnapshot]) -> [Run] {
        var runs: [Run] = []
        var cells = cells.filter { $0.width > 0 }
        while let last = cells.last, last.isBlank || last.text == " ", look(last.attribute).isEmpty { cells.removeLast() }
        for cell in cells {
            let text = cell.text.isEmpty || cell.text == "\0" ? " " : cell.text, look = look(cell.attribute)
            if runs.last?.look == look { runs[runs.count - 1].text += text } else { runs.append(Run(text: text, look: look)) }
        }
        return runs
    }

    /// THE ONE KNOWN DIFFERENCE: a line over the letters. The core writes it as "5:3", and SwiftTerm, which knows no such line,
    /// takes that for 5 and 3: blinking and italic. The letters, their colours and their places stay right.
    private func known(_ looks: [String]) -> [String] {
        looks.contains("overlined") ? Array(Set(looks).subtracting(["overlined"]).union(["blinking", "italic"])) : looks
    }

    private func wanted(_ row: [[Any]]) -> [Run] {
        row.reduce(into: []) { runs, run in
            let look = run.count > 1 ? run[1] as? [String: Any] ?? [:] : [:]
            func color(_ key: String) -> String? {
                if let code = look[key] as? Int { return "\(code)" }
                return (look[key] as? [Int]).map { "\($0)" }
            }
            let text = run[0] as? String ?? ""
            let name = self.look(ink: color("ink"), paper: color("paper"), line: color("line"), under: look["under"] as? String, looks: known(look["looks"] as? [String] ?? []))
            if runs.last?.look == name { runs[runs.count - 1].text += text } else { runs.append(Run(text: text, look: name)) }
        }
    }

    /// Feeds it in pieces of this size and returns how many pictures were compared.
    private func play(_ name: String, piece: Int = .max) throws -> Int {
        let events = try XCTUnwrap(try file(name)["events"] as? [[Any]])
        func word(_ event: [Any]) throws -> [String: Any] { try XCTUnwrap(event[1] as? [String: Any]) }
        func number(_ word: [String: Any], _ key: String) throws -> Int { try XCTUnwrap(word[key] as? Int) }
        let open = try word(events[0]), engine = try SwiftTermEngine(columns: number(open, "columns"), rows: number(open, "rows"))
        var pictures = 0
        for event in events.dropFirst() {
            switch event[0] as? String {
            case "b":
                var rest = try XCTUnwrap(Data(base64Encoded: XCTUnwrap(event[1] as? String)))[...]
                while !rest.isEmpty {
                    engine.feed(Data(rest.prefix(piece)))
                    rest = rest.dropFirst(piece)
                }
            case "w":
                let word = try word(event)
                if word["t"] as? String == "pane" { try engine.resize(columns: number(word, "columns"), rows: number(word, "rows")) }
            case "p":
                let rows = try XCTUnwrap(try word(event)["rows"] as? [[[Any]]]), mine = try XCTUnwrap(engine.picture).rows.map { runs($0.cells) }
                for (at, row) in mine.enumerated() {
                    XCTAssertEqual(row, rows.indices.contains(at) ? wanted(rows[at]) : [], "\(name) in pieces of \(piece), picture \(pictures), row \(at)")
                }
                XCTAssertTrue(rows.dropFirst(mine.count).allSatisfy(\.isEmpty), "\(name): rows beyond the picture")
                pictures += 1
            default: break
            }
        }
        return pictures
    }

    func testEveryRecordedPictureIsRight() throws {
        let pictures = try ["attributes", "claude", "fuzz0", "fuzz1", "looks", "size", "vim"].map { try play($0) }
        XCTAssertEqual(pictures.reduce(0, +), 43)
    }

    func testCutAnywhereItIsTheSame() throws {
        for piece in [1, 7] { for name in ["attributes", "claude", "looks", "size"] { _ = try play(name, piece: piece) } }
    }

    /// What the sign takes on the computer it takes here, or everything behind it would stand in another place.
    func testASignTakesTheCellsThatItHasOnTheComputer() throws {
        let signs = try XCTUnwrap(try file("widths")["signs"] as? [[Any]])
        XCTAssertGreaterThan(signs.count, 40)
        var other: [String] = []
        for sign in signs {
            let text = try XCTUnwrap(sign[0] as? String), cells = try XCTUnwrap(sign[1] as? Int)
            let engine = SwiftTermEngine(columns: 20, rows: 2)
            engine.feed(Data("\u{1B}[1;1H\u{1B}[0m\u{1B}[2K\(text)".utf8))
            let mine = engine.picture?.cursorColumn
            if mine != cells { other.append("\(text.unicodeScalars.map { String($0.value, radix: 16) }.joined(separator: " ")): \(mine ?? -1) and not \(cells)") }
        }
        // KNOWN: half a flag alone, and an emoji that is newer than the core's table. Behind them a row stands one cell to the
        // right until it is written anew. No agent has been seen to write either.
        XCTAssertEqual(other, ["1f1f9: 2 and not 1", "1fae9: 2 and not 1"])
    }
}
