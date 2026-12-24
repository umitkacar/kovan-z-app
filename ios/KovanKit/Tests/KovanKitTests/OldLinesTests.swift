@testable import KovanKit
import XCTest

final class OldLinesTests: XCTestCase {
    private func texts(_ query: String, in line: String) -> [String] { OldLines.ranges(of: query, in: line).map { String(line[$0]) } }

    func testTheLinesOfTheContract() throws {
        var folder = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { folder.deleteLastPathComponent() }
        let all = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: folder.appendingPathComponent("tests/contract/v2/lines.json"))) as? [String: Any])
        let body = try XCTUnwrap((all["reply"] as? [String: Any])?["body"] as? [String: Any])
        let data = try XCTUnwrap(body["data"] as? [String: Any])
        let old = OldLines(lines: try XCTUnwrap(data["lines"] as? [String]), more: try XCTUnwrap(data["more"] as? Bool))
        XCTAssertTrue(old.more)
        XCTAssertNotNil(data["alternate"] as? Bool)
        XCTAssertEqual(old.places(of: "gunaydin").map(\.found), [[3]])
    }

    func testATalkIsReadWithWhoAndWhen() {
        let items = [TalkItem(id: "1", at: .now, who: .me, body: .text("Testler geçti mi?", cut: false)),
                     TalkItem(id: "2", at: .now, who: .agent, body: .work(TalkWork(ran: 1, steps: [.init(tool: "Bash", title: "swift test --filter Hive")]))),
                     TalkItem(id: "3", at: .now, who: .agent, body: .text("Evet.\nHepsi yeşil.", cut: false))]
        let old = OldLines(talk: items, more: false) { $0.who == .me ? "me" : "she" }
        XCTAssertEqual(old.lines, ["me", "Testler geçti mi?", "› swift test --filter Hive", "", "she", "Evet.", "Hepsi yeşil."])
        XCTAssertFalse(old.hasCutMessages)
        XCTAssertTrue(OldLines(talk: [TalkItem(id: "1", at: .now, who: .agent, body: .text("a", cut: true))], more: false) { _ in "she" }.hasCutMessages)
        let place = old.places(of: "yesil", around: 0)
        XCTAssertEqual(place.map(\.found), [[6]])
        let earlier = [TalkItem(id: "0", at: .now, who: .me, body: .text("Günaydın", cut: false))] + items
        let longer = OldLines(talk: earlier, more: false) { $0.who == .me ? "me" : "she" }
        XCTAssertEqual(place.map { $0.moved(by: longer.lines.count - old.lines.count) }, longer.places(of: "yesil", around: 0))
    }

    func testAsATurkishReaderTypes() {
        let old = OldLines(lines: ["IŞIK AÇIK", "İstanbul", "ısı", "Isı ölçümü", "SWIFT"], more: false)
        for query in ["ışık", "isik", "IŞIK", "Işik"] { XCTAssertEqual(old.places(of: query, around: 0).map(\.found), [[0]], query) }
        for query in ["istanbul", "İSTANBUL", "ıstanbul"] { XCTAssertEqual(old.places(of: query, around: 0).map(\.found), [[1]], query) }
        XCTAssertEqual(old.places(of: "swıft", around: 0).map(\.found), [[4]])
        XCTAssertEqual(texts("isi", in: "Isı ölçümü, ısı"), ["Isı", "ısı"])
        XCTAssertEqual(texts("strasse", in: "Straße 5"), texts("straße", in: "Straße 5"))
    }

    func testPlacesThatTouchAreOneAndTheNewestComesFirst() {
        let old = OldLines(lines: (0..<30).map { [3, 6, 20].contains($0) ? "error \($0)" : "line" }, more: false)
        let places = old.places(of: "error")
        XCTAssertEqual(places.map(\.found), [[20], [3, 6]])
        XCTAssertEqual(places.map(\.around), [18..<23, 1..<9])
        XCTAssertEqual(old.places(of: "line 3"), [])
        XCTAssertEqual(old.places(of: "  "), [], "nothing is looked for")
        XCTAssertEqual(OldLines(lines: ["x"], more: false).places(of: "x").map(\.around), [0..<1])
    }

    func testAWordOfEveryLineIsManySmallPlaces() {
        let old = OldLines(lines: (0..<5_000).map { "Compiling \($0)" }, more: false)
        let places = old.places(of: "compiling")
        XCTAssertLessThanOrEqual(places.map(\.around.count).max() ?? 0, OldLines.widest + 4)
        XCTAssertEqual(places.reversed().flatMap(\.found), Array(0..<5_000), "each one once")
        XCTAssertEqual(places.reversed().flatMap { Array($0.around) }, Array(0..<5_000), "no line stands twice")
        XCTAssertTrue(places.allSatisfy { place in place.found.allSatisfy(place.around.contains) })
    }

    func testWhatAProgramPrintsIsCleaned() {
        let old = OldLines(lines: ["a\u{202E}b", "\u{1B}[31mred"], more: false)
        XCTAssertEqual(old.lines, ["a b", " [31mred"])
        XCTAssertEqual(texts("🐝", in: "Günaydın 🐝"), ["🐝"])
    }

    func testOneEndlessLineBecomesManyShortOnes() {
        let start = ContinuousClock.now
        let old = OldLines(lines: [String(repeating: "x", count: 600_000) + "iğne" + String(repeating: "y", count: 400_000)], more: false)
        XCTAssertLessThanOrEqual(old.lines.map(\.count).max() ?? 0, OldLines.longest)
        XCTAssertEqual(old.lines.joined().count, 1_000_004, "nothing is lost")
        XCTAssertEqual(old.places(of: "igne").count, 1)
        for line in old.lines { _ = OldLines.ranges(of: "x", in: line) }
        print("SEARCH in one endless line: \(start.duration(to: .now))")
        let words = String(repeating: "kelime ", count: 400)
        XCTAssertTrue(OldLines.pieces(of: words).dropLast().allSatisfy { $0.hasSuffix("kelime ") }, "no word is broken")
        XCTAssertEqual(OldLines.pieces(of: words).joined(), words)
    }

    func testALongOutputIsSearchedInAMoment() {
        let line = String(repeating: "Bir satır, İçinde ölçüm. ", count: 8)
        let old = OldLines(lines: (0..<5_000).map { "\($0) " + line }, more: true)
        let start = ContinuousClock.now
        XCTAssertEqual(old.places(of: "4999 bir").count, 1)
        let took = start.duration(to: .now)
        print("SEARCH in \(old.lines.count) lines: \(took)")
        XCTAssertLessThan(took, .milliseconds(500))
    }

    /// A computer with the pages of a talk, written down before. The last one comes again for ever.
    private actor Record: AgentSource {
        var pages: [TalkPage]
        private(set) var asked: [String] = []
        init(_ pages: [TalkPage]) { self.pages = pages }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage {
            guard case .older(let before) = part else { throw TalkError.noTalk }
            asked.append(before)
            return pages.count > 1 ? pages.removeFirst() : pages[0]
        }
    }
    private func page(_ ids: ClosedRange<Int>, more: Bool, source: String = "a") -> TalkPage {
        TalkPage(source: source, cursor: "", items: ids.map { TalkItem(id: "\($0)", at: .init(timeIntervalSince1970: Double($0)), who: .me, body: .text("\($0)", cut: false)) }, more: more)
    }

    func testAPageThatComesAgainIsTheEndOfTheSearch() async throws {
        let her = AgentID(pin: "1", process: "2"), latest = page(7...9, more: true)
        func read(_ pages: [TalkPage], most: Int = 100) async throws -> (ids: [Int], more: Bool, asked: [String]) {
            let record = Record(pages), all = try await record.everything(before: latest, with: her, most: most)
            return (all.items.compactMap { Int($0.id) }, all.more, await record.asked)
        }
        var all = try await read([page(4...6, more: true), page(1...3, more: false)])
        XCTAssertEqual(all.ids, Array(1...9))
        XCTAssertEqual(all.asked, ["7", "4"])
        XCTAssertFalse(all.more)
        all = try await read([page(4...6, more: true)])
        XCTAssertEqual(all.ids, Array(4...9), "the same page for ever")
        XCTAssertEqual(all.asked, ["7", "4"])
        XCTAssertTrue(all.more, "nobody says that this was all")
        all = try await read([page(5...8, more: false)])
        XCTAssertEqual(all.ids, Array(5...9), "what stands there already does not come twice")
        all = try await read([page(4...6, more: true, source: "b")])
        XCTAssertEqual(all.ids, [7, 8, 9], "another record is another talk")
        all = try await read([page(4...6, more: true), page(1...3, more: true)], most: 6)
        XCTAssertEqual(all.ids, Array(4...9))
        XCTAssertTrue(all.more)
    }
}
