#if canImport(UIKit)
import UIKit
#else
import AppKit
#endif
import SwiftTerm
import XCTest
@testable import KovanTerminal

@MainActor
final class EngineTests: XCTestCase {
    private var engine: SwiftTermEngine!
    private var sent: [String] = []

    override func setUp() async throws {
        engine = SwiftTermEngine(columns: 40, rows: 6)
        sent = []
        engine.output = { self.sent.append(String(decoding: $0.bytes, as: UTF8.self)) }
    }

    private func feed(_ text: String) { engine.feed(Data(text.utf8)) }

    func testAVoiceSaysTheLastLinesThatHoldAWord() {
        let rows = ["old"] + (1...7).map { "line \($0)" } + ["────────", "  │ Run it? │ ", "", "❯ 1. Yes"]
        XCTAssertEqual(SwiftTermEngine.lastWords(of: rows), "line 2\nline 3\nline 4\nline 5\nline 6\nline 7\n│ Run it? │\n❯ 1. Yes")
        XCTAssertEqual(SwiftTermEngine.lastWords(of: ["", "───"]), "")
    }

    /// The library can show pictures, read them from a file of this very phone and take that file away. A pane asks for it with its
    /// output, so whoever prints there would choose the file. Three doors stand before it, and each is held by itself: pictures are
    /// switched off, no folder is trusted, and no answer about it goes back.
    func testAPaneCannotMakeThePhoneReadOrRemoveAFile() throws {
        let pictures = SwiftTermEngine.options(columns: 40, rows: 6, scrollback: 10).kittyGraphics
        XCTAssertEqual(pictures.storageLimitBytesPerScreen, 0)
        XCTAssertNil(pictures.trustedTemporaryDirectory)
        for answer in ["OK", "EINVAL: bad path"] { XCTAssertNil(ViewAnswer.passed(ArraySlice("\u{1B}_Gi=7;\(answer)\u{1B}\\".utf8))) }

        let file = FileManager.default.temporaryDirectory.appendingPathComponent("tty-graphics-protocol-\(UUID().uuidString)")
        try Data(repeating: 0x7F, count: 4).write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        let path = Data(file.resolvingSymlinksInPath().path.utf8).base64EncodedString()
        for way in ["t", "f"] { feed("\u{1B}_Ga=T,f=32,s=1,v=1,t=\(way),i=7;\(path)\u{1B}\\") }
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path), "the file was taken away")
        XCTAssertEqual(sent, [])
        XCTAssertEqual(engine.rows.joined(), "")
    }

    func testTheFirstQuestionsOfTheViewAreAnsweredInOrder() {
        // What KOVAN writes before its first picture: make paste marks, do you make them, leave them, and the question.
        feed("\u{1B}[?2004h\u{1B}[?2004$p\u{1B}[?2004l\u{1B}[5n")
        XCTAssertEqual(sent, ["\u{1B}[?2004;1$y", "\u{1B}[0n"])
        XCTAssertEqual(engine.rows.joined(), "", "nothing of it shows")
    }

    func testAKeyAfterTheQuestionDoesNotOvertakeTheAnswer() {
        engine.type("a")
        feed("\u{1B}[?2004h\u{1B}[5n")
        engine.type("b")   // in the same turn, before any other work of the main queue
        XCTAssertEqual(sent, ["a", "\u{1B}[0n", "b"])
    }

    func testNoOtherQuestionLeavesThePhone() async {
        let questions = [
            "\u{1B}[6n", "\u{1B}[?6n", "\u{1B}[c", "\u{1B}[>c", "\u{1B}[=c", "\u{1B}[>q", "\u{1B}[?25$p", "\u{1B}[4$p",
            "\u{1B}[14t", "\u{1B}[16t", "\u{1B}[18t", "\u{1B}[19t", "\u{1B}[20t", "\u{1B}[21t", "\u{1B}[?u", "\u{1B}[?996n",
            "\u{1B}[?15n", "\u{1B}[?26n", "\u{1B}[1;1;1;1;1;1*y", "\u{1B}[x", "\u{05}",
            "\u{1B}]4;1;?\u{07}", "\u{1B}]10;?\u{07}", "\u{1B}]11;?\u{07}", "\u{1B}]12;?\u{07}", "\u{1B}]52;c;?\u{07}",
            "\u{1B}]1337;Capabilities\u{07}", "\u{1B}]1337;ReportCellSize\u{07}",
            "\u{1B}P$qm\u{1B}\\", "\u{1B}P+q544e\u{1B}\\", "\u{1B}_Gi=1,a=q,s=1,v=1;AAAA\u{1B}\\",
        ]
        for question in questions { feed(question) }
        try? await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(sent, [])
        feed("\u{1B}[5n")
        XCTAssertEqual(sent, ["\u{1B}[0n"], "the engine still answers what the view asks")
    }

    func testATitleOrAnswerMadeByAProgramCannotBecomeInput() {
        feed("\u{1B}]2;echo x\r\u{07}\u{1B}[21t\u{1B}]0;\u{1B}[0n\u{07}\u{1B}[0n")
        XCTAssertEqual(sent, [])
    }

    func testTurkishIsShownAndTypedByteForByte() {
        let words = "ğ ü ş ı ö ç Ğ Ü Ş İ Ö Ç"
        feed(words)
        XCTAssertEqual(engine.rows.first, words)
        engine.type(words)
        XCTAssertEqual(Data(sent.joined().utf8), Data(words.utf8))
    }

    func testARecordedViewOfKovanShowsThePaneAndGetsItsTwoAnswers() throws {
        // KOVAN's own view (machine-join --interactive --own-window) of a 100x30 pane, recorded on a private server
        // with a script that prints and asks; no agent ran.
        let file = try XCTUnwrap(Bundle.module.url(forResource: "view", withExtension: "json", subdirectory: "Fixtures"))
        let recording = try JSONDecoder().decode(TerminalRecording.self, from: Data(contentsOf: file))
        recording.feed(engine)
        XCTAssertEqual(engine.rows.count, 30)
        XCTAssertEqual(engine.rows[0], "● Türkçe rapor hazırlanıyor: ğ ü ş ı ö ç Ğ Ü Ş İ Ö Ç")
        XCTAssertEqual(engine.rows[6], "✓ test 6 geçti  kalın ters altı çizili")
        XCTAssertEqual(engine.rows[7], " bal rengi zemin  日本 👩‍💻 ok")
        XCTAssertEqual(Array(engine.rows[9...11]), ["May I run `cargo test`?", "  ❯ 1. Yes", "    2. No"])
        XCTAssertEqual(sent, ["\u{1B}[?2004;1$y", "\u{1B}[0n"])
    }

    func testAProgramCannotReachTheClipboard() async {
        feed("\u{1B}]52;c;\(Data("from the pane".utf8).base64EncodedString())\u{07}")
        try? await Task.sleep(for: .milliseconds(50))
#if canImport(UIKit)
        XCTAssertNotEqual(UIPasteboard.general.string, "from the pane")
#else
        XCTAssertNotEqual(NSPasteboard.general.string(forType: .string), "from the pane")
#endif
    }

    func testASplitLetterIsPutTogether() {
        for byte in "ş✓".utf8 { engine.feed(Data([byte])) }
        XCTAssertEqual(engine.rows.first, "ş✓")
    }

    /// KOVAN's view asks it at the start. A program in the pane cannot change the answer.
    func testSwipesNeverBecomeArrowKeys() {
        feed("\u{1B}[?1007$p\u{1B}[?1007h\u{1B}[?1007$p\u{1B}[5n")
        XCTAssertEqual(sent, ["\u{1B}[?1007;2$y", "\u{1B}[?1007;2$y", "\u{1B}[0n"])
    }

    func testTheRuleKnowsOnlyTheAnswersOfTheView() {
        for good in ["\u{1B}[0n", "\u{1B}[?2004;0$y", "\u{1B}[?2004;4$y"] {
            XCTAssertEqual(ViewAnswer.passed(good.utf8), Array(good.utf8), good)
        }
        for bad in ["", "\u{1B}[", "\u{1B}[3n", "\u{1B}[0n\u{1B}[0n", "\u{1B}[0nx", "\u{1B}[?2004;5$y",
                    "\u{1B}[?2026;1$y", "\u{1B}[?1007;5$y", "\u{1B}[1;1R"] {
            XCTAssertNil(ViewAnswer.passed(bad.utf8), bad)
        }
    }
}
