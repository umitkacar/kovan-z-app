import XCTest
@testable import KovanKit

final class MarksTests: XCTestCase {
    /// Each as it is typed, and with its marks apart.
    func testEverydayWordsOfManyLanguagesStay() {
        for word in ["İğne ışık çöl", "Việt Nam ế ậ", "ọ̀rọ̀", "שָׁלוֹם", "مُحَمَّد", "ที่นี่", "हिन्दी क्षेत्र", "বাংলা", "བོད་སྐད", "\u{101C}\u{103B}\u{103E}\u{102D}\u{102F}\u{1037}", "naïve café", "ស្ត្រី", "एक्स्ट्रा कार्त्स्न्य", "ເປັນ ນີ້", "日本語 が", "👩‍💻 ok"] {
            for text in [word, word.decomposedStringWithCanonicalMapping] { XCTAssertTrue(Marks.stayInTheirLine("echo \(text) # \(text)"), text) }
        }
    }

    func testAHeapIsRefusedWhereverItStands() {
        for heap in ["a\u{33F}\u{33F}", "\u{33F}", " \u{301}", "$\u{301}", "a\u{20DD}", "a\u{E34}", "\u{628}\u{64B}\u{64B}\u{64B}\u{64B}", "\u{E01}" + String(repeating: "\u{E34}", count: 3), "\u{101C}" + String(repeating: "\u{102D}", count: 7), "\u{A8F0}", "\u{1D11F}", "\u{1B05}\u{1B6D}", "\u{E01}\u{E34}\u{E34}\u{E34}",
                     "\u{F40}\u{F71}\u{F71}\u{F71}", "\u{F40}\u{F71}\u{F77}\u{F79}", "\u{1780}" + String(repeating: "\u{17D2}\u{1780}", count: 3), "\u{1780}\u{17D2}\u{1780}\u{17B7}\u{17D2}\u{1780}\u{17D2}\u{1780}",
                     "\u{11103}" + String(repeating: "\u{11133}\u{11103}", count: 3)] {
            for text in [heap, "rm -r x\n# \(heap)", "\(heap)\nrm -r x"] { XCTAssertFalse(Marks.stayInTheirLine(text), text.debugDescription) }
        }
    }

    /// Beside a question stand names that anybody can give, and they are drawn over it when they leave their line.
    func testANameStaysInItsLine() {
        for (name, seen) in [("notes", "notes"), ("Việt Nam şğı", "Việt Nam şğı"), ("n" + String(repeating: "\u{33F}", count: 30) + "otes", "notes"), ("a\u{A8F0}b", "a b"),
                             ("\u{1780}" + String(repeating: "\u{17D2}\u{1780}", count: 3), "\u{1780}\u{17D2}\u{1780}\u{17D2}\u{1780}\u{1780}"), ("Ⅳ\u{E34}", "Ⅳ")] {
            XCTAssertEqual(Display.clean(name), seen)
            XCTAssertEqual(Display.seen(name), seen)
        }
    }

    /// To put a heap together can take the square of its length.
    func testALargeHeapCostsNothing() {
        let start = ContinuousClock.now
        XCTAssertFalse(Marks.stayInTheirLine("a" + String(repeating: "\u{345}", count: 100_000) + String(repeating: "\u{334}", count: 100_000)))
        XCTAssertTrue(Marks.stayInTheirLine(String(repeating: "echo ş ", count: 20_000)))
        XCTAssertLessThan(ContinuousClock.now - start, .seconds(2))
    }

    /// A computer of before sends it as it came, with a yes.
    func testNobodyAllowsWhatCanLieOverAnotherLine() {
        let heap = "a" + String(repeating: "\u{33F}", count: 30)
        func question(title: String = "Run this command?", detail: String? = nil, command: String = "ls", yes: String = "Yes") -> Question {
            Question(hash: "h", title: title, detail: detail, command: command, choices: [.init(n: 1, label: yes, role: .allow), .init(n: 2, label: "No", role: .deny)])
        }
        XCTAssertTrue(question().canBeAllowed)
        for one in [question(title: heap), question(detail: heap), question(command: "rm -r x\n# \(heap)"), question(yes: heap)] {
            XCTAssertFalse(one.canBeAllowed)
            XCTAssertEqual(one.open.map(\.role), [.deny])
        }
    }
}
