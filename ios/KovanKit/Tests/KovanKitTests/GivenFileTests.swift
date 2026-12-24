@testable import KovanKit
import ImageIO
import UniformTypeIdentifiers
import XCTest

/// A computer that has files of hers. The tests decide what becomes of a call.
private actor Giver: AgentSource {
    private(set) var asked: [String] = []
    private(set) var forgotten: [String] = []
    private var results: [String: GivenResult] = [:]
    private var waits = false
    private var items: [TalkItem] = [], files: [GivenFile]? = [], record = "r1", keepsAll = false
    private var forgets = true

    func has(_ items: [TalkItem], _ files: [GivenFile]?, record: String = "r1") { (self.items, self.files, self.record) = (items, files, record) }
    func answers(_ id: String, _ result: GivenResult) { results[id] = result }
    func hold(_ now: Bool) { waits = now }
    /// The word that a file was taken out is refused, or a reading goes on naming it.
    func refusesToForget() { forgets = false }
    func namesItStill() { keepsAll = true }

    func read() async throws -> AgentReading { throw KovanError.notFound }
    func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
    func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw KovanError.notFound }
    func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage {
        switch part {
        case .latest: TalkPage(source: record, cursor: "c", items: items, more: false, given: files)
        default: TalkPage(source: record, cursor: "c", items: [], more: false, given: files)
        }
    }
    func given(_ file: GivenFile) async -> GivenResult {
        asked.append(file.id)
        while waits, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(5)) }
        return results[file.id] ?? .gone
    }
    func forgetGiven(_ id: String) async -> Bool {
        forgotten.append(id)
        if forgets, !keepsAll { files?.removeAll { $0.id == id } }
        return forgets
    }
}

@MainActor
final class GivenFileTests: XCTestCase {
    private func at(_ s: Double) -> Date { Date(timeIntervalSince1970: 1_000 + s) }
    private func file(_ sign: String, at s: Double = 0, name: String = "Ders 2.pdf", kind: FileKind = .pdf, size: Int = 10) -> GivenFile {
        GivenFile(id: String(repeating: sign, count: 32), name: name, kind: kind, size: size, sha256: "", at: at(s))
    }
    private func item(_ id: String, at s: Double) -> TalkItem { TalkItem(id: id, at: at(s), who: .agent, body: .text(id, cut: false)) }

    private var folder = URL.temporaryDirectory
    override func setUp() async throws { folder = .temporaryDirectory.appending(path: "given-\(UUID().uuidString)") }
    override func tearDown() async throws { try? FileManager.default.removeItem(at: folder) }
    private var left: [String] { (try? FileManager.default.subpathsOfDirectory(atPath: folder.path)) ?? [] }

    private func until(_ what: @MainActor () -> Bool, _ line: UInt = #line) async {
        for _ in 0..<400 where !what() { try? await Task.sleep(for: .milliseconds(5)) }
        XCTAssertTrue(what(), line: line)
    }

    // MARK: where they stand

    func testEachStandsWhereSheGaveIt() {
        let items = [item("a", at: 10), item("b", at: 20), item("c", at: 30)]
        func order(_ files: [GivenFile], more: Bool = false) -> [String] { TalkEntry.order(items, files, more: more).map { String($0.id.suffix(1)) } }
        XCTAssertEqual(order([]), ["a", "b", "c"])
        XCTAssertEqual(order([file("9", at: 35), file("1", at: 15), file("2", at: 20)]), ["a", "1", "b", "2", "c", "9"])
        XCTAssertEqual(order([file("0", at: 5)]), ["0", "a", "b", "c"])
        XCTAssertEqual(order([file("0", at: 5), file("1", at: 15)], more: true), ["a", "1", "b", "c"], "the older one comes with the older part")
        XCTAssertEqual(TalkEntry.order([], [file("1")], more: false).count, 1, "a talk of a file alone")
    }

    func testTheTalkBringsThemAndAnotherTalkHasItsOwn() async throws {
        let giver = Giver(), room = TalkRoom(agent: AgentID(pin: "p", process: "7.1"), source: giver, memory: TalkMemory(folder: folder))
        await giver.has([item("a", at: 10)], [file("1", at: 15)])
        await room.look()
        XCTAssertEqual(room.entries.map(\.id), ["a", "given." + file("1").id])
        await giver.has([item("a", at: 10)], [file("1", at: 15), file("2", at: 16)])
        await room.look()
        XCTAssertEqual(room.given.count, 2, "it comes with a reading that has no new words")
        await giver.has([item("z", at: 40)], [], record: "r2")
        await room.look()
        XCTAssertEqual(room.entries.map(\.id), ["z"])
        await giver.has([item("z", at: 40)], nil, record: "r2")
        await room.look()
        XCTAssertEqual(room.given, [], "an older computer")
    }

    func testTakenOutStaysOut() async throws {
        let giver = Giver(), room = TalkRoom(agent: AgentID(pin: "p", process: "7.1"), source: giver, memory: TalkMemory(folder: folder))
        await giver.has([], [file("1"), file("2")])
        await giver.namesItStill()
        await room.look()
        let isOut = await room.takeOut(file("1"))
        XCTAssertTrue(isOut)
        XCTAssertEqual(room.given.map(\.id), [file("2").id])
        await room.look()
        XCTAssertEqual(room.given.map(\.id), [file("2").id], "a late reading does not bring it back")
        await giver.refusesToForget()
        let other = await room.takeOut(file("2")), asked = await giver.forgotten
        XCTAssertFalse(other)
        XCTAssertEqual([room.given.count, asked.count], [1, 2], "what the computer still has stays in the talk")
    }

    func testWhatTheComputerNames() throws {
        func page(_ given: String) throws -> TalkPage {
            try JSONDecoder().decode(TalkPage.self, from: Data(#"{"source":"s","cursor":"c","items":[],"more":false\#(given)}"#.utf8))
        }
        XCTAssertNil(try page("").given, "an older computer")
        let good = String(repeating: "a", count: 32)
        let one = { (id: String, more: String) in #"{"id":"\#(id)","name":"a\u202egnp.\n\u0007pdf","kind":"pdf","size":7,"sha256":"x","at_ms":1000\#(more)}"# }
        let read = try XCTUnwrap(try page(",\"given\":[\(one("../../etc", "")),\(one(good.uppercased(), "")),7,\(one(good, ",\"new\":1")),{}]").given)
        XCTAssertEqual(read.map(\.id), [good], "one that nobody can read hides no other")
        XCTAssertEqual([read[0].name, read[0].kind.rawValue], [Display.seen("a\u{202e}gnp.\n\u{7}pdf"), "pdf"])
        XCTAssertFalse(read[0].name.unicodeScalars.contains("\u{202e}"))
        let odd = try XCTUnwrap(try page(",\"given\":[\(one(good, "").replacingOccurrences(of: "\"pdf\",\"size\"", with: "\"film\",\"size\""))]").given?.first)
        XCTAssertEqual([odd.kind == .other, odd.canBeShown], [true, false], "a kind of tomorrow has a name and no page")
    }

    // MARK: one on the phone

    func testATapLoadsItAndLeavingItsPageTakesItAway() async throws {
        let giver = Giver(), shelf = GivenShelf(folder: folder), it = file("1", name: "Ders 2.pdf")
        await giver.answers(it.id, .here(Data("%PDF-".utf8)))
        shelf.tap(it, from: giver)
        XCTAssertEqual(shelf.loading, it.id)
        await until { shelf.shown != nil }
        XCTAssertNil(shelf.loading)
        let place = try XCTUnwrap(shelf.shown?.place)
        XCTAssertEqual([place.lastPathComponent, String(data: try Data(contentsOf: place), encoding: .utf8)], ["Ders 2.pdf", "%PDF-"])
        shelf.close()
        XCTAssertNil(shelf.shown)
        XCTAssertEqual(left, [], "nothing stays on the phone")
        shelf.tap(it, from: giver)
        await until { shelf.shown != nil }
        shelf.leave()
        XCTAssertEqual(left, [])
    }

    func testASecondTapLetsItBeAndAnotherOneTakesItsPlace() async throws {
        let giver = Giver(), shelf = GivenShelf(folder: folder)
        for one in [file("1"), file("2")] { await giver.answers(one.id, .here(Data(one.id.utf8))) }
        await giver.hold(true)
        shelf.tap(file("1"), from: giver)
        shelf.tap(file("1"), from: giver)
        XCTAssertNil(shelf.loading)
        shelf.tap(file("1"), from: giver)
        shelf.tap(file("2"), from: giver)
        XCTAssertEqual(shelf.loading, file("2").id)
        await giver.hold(false)
        await until { shelf.shown != nil }
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(shelf.shown?.file.id, file("2").id)
        XCTAssertEqual(left.filter { $0.hasSuffix(".pdf") }.count, 1)
        XCTAssertEqual(shelf.trouble, [:])
    }

    func testWhyItIsNotThere() async throws {
        let giver = Giver(), shelf = GivenShelf(folder: folder)
        for (result, why) in [(GivenResult.gone, GivenShelf.Trouble.gone), (.busy, .busy), (.broken, .broken), (.noAnswer, .noAnswer)] {
            await giver.answers(file("1").id, result)
            shelf.tap(file("1"), from: giver)
            XCTAssertNil(shelf.trouble[file("1").id], "a new try begins clean")
            await until { shelf.loading == nil }
            XCTAssertEqual(shelf.trouble[file("1").id], why)
        }
        let before = await giver.asked.count
        shelf.tap(file("2", size: GivenFile.largest + 1), from: giver)
        shelf.tap(file("3", kind: .other), from: giver)
        let after = await giver.asked.count
        XCTAssertEqual([shelf.trouble[file("2").id], shelf.trouble[file("3").id]], [.notShown, .notShown])
        XCTAssertEqual(before, after, "nobody asks for what cannot be shown")
        XCTAssertNil(shelf.shown)
    }

    func testAPictureIsAsLargeAsAPhoneCanHold() throws {
        func png(_ width: Int, _ height: Int) throws -> Data {
            let paper = try XCTUnwrap(CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: 0))
            let out = NSMutableData(), target = try XCTUnwrap(CGImageDestinationCreateWithData(out, UTType.png.identifier as CFString, 1, nil))
            CGImageDestinationAddImage(target, try XCTUnwrap(paper.makeImage()), nil)
            XCTAssertTrue(CGImageDestinationFinalize(target))
            return out as Data
        }
        let small = try XCTUnwrap(FileForm.picture(png(300, 200))), long = try XCTUnwrap(FileForm.picture(png(400, 8_000), dots: 800_000))
        XCTAssertEqual([small.width, small.height], [300, 200], "no picture is made larger or smaller without need")
        XCTAssertEqual([long.width, long.height], [200, 4_000], "a long one stays readable")
        var wall = try png(10, 10)
        for (at, byte) in [(16, UInt8(0)), (17, 0), (18, 0x75), (19, 0x30), (20, 0), (21, 0), (22, 0x75), (23, 0x30)] { wall[at] = byte } // 30,000 x 30,000
        XCTAssertNil(FileForm.picture(wall), "it says that it is a wall")
        XCTAssertNil(FileForm.picture(Data("%PDF-".utf8)))
    }

    func testTheNameOnThePhoneSaysWhatIsInIt() {
        for (name, kind, expected) in [("Ders 2.pdf", FileKind.pdf, "Ders 2.pdf"), ("photo.pdf", .png, "photo.pdf.png"), ("a.JPEG", .jpeg, "a.jpeg"),
                                       ("notes.md", .text, "notes.md"), ("page.html", .text, "page.html.txt"), ("no ending", .text, "no ending.txt"),
                                       ("../../x/y.txt", .text, "-..-x-y.txt"), ("...", .pdf, "file.pdf"), (".pdf", .pdf, "pdf.pdf")] {
            XCTAssertEqual(file("1", name: name, kind: kind).nameOnDisk, expected, name)
        }
        let long = file("1", name: String(repeating: "ğ", count: 300) + ".pdf").nameOnDisk
        XCTAssertTrue(long.utf8.count <= 200 && long.hasSuffix(".pdf"), long)
    }
}
