import KovanKit
import XCTest

final class TalkTextTests: XCTestCase {
    /// A Makefile without its tabs does not run.
    func testABoxOfCodeKeepsItsTabs() {
        XCTAssertEqual(TalkText.blocks("```make\nall:\n\tswift test\n```"), [.code(language: "make", "all:\n\tswift test")])
        XCTAssertEqual(TalkText.blocks("  ```\n  a\n\tb\n ```"), [.code(language: nil, "a\n\tb")], "only the blanks of the box itself go")
        XCTAssertEqual(TalkText.blocks("```\nrm\u{202E}x\n```"), [.code(language: nil, "rm x")], "and nothing that cannot be seen")
        XCTAssertEqual(TalkText.blocks("one\ttwo"), [.paragraph("one    two")])
    }

    func testWhatIsCopiedIsWhatWasRead() {
        XCTAssertEqual(TalkText.copied("make:\n\tswift test"), "make:\n\tswift test", "a tab stays a tab")
        XCTAssertEqual(TalkText.copied("one\r\ntwo\rthree"), "one\ntwo\nthree")
        XCTAssertEqual(TalkText.copied("Günaydın 👩‍💻 — ok"), TalkText.clean("Günaydın 👩‍💻 — ok"))
        for hidden in ["\u{202E}", "\u{200B}", "\u{E0041}", "\u{2066}"] {
            XCTAssertFalse(TalkText.copied("rm\(hidden) x").unicodeScalars.contains(hidden.unicodeScalars.first!), hidden.debugDescription)
        }
        XCTAssertEqual(TalkText.copied(""), "")
    }

    func testOneOfEachBlock() {
        let text = """
        # Notes are written

        The first line
        and the second.
        - one
          more of one
          - inside
        2. two
        > said before
        > and after
        ---
        ```swift
        let a = 1
            indented
        ```
        | name | state |
        |---|---|
        | a | done |
        End.
        """
        XCTAssertEqual(TalkText.blocks(text), [
            .heading("Notes are written"),
            .paragraph("The first line\nand the second."),
            .item(mark: "•", level: 0, "one\nmore of one"),
            .item(mark: "•", level: 1, "inside"),
            .item(mark: "2.", level: 0, "two"),
            .quote("said before\nand after"),
            .line,
            .code(language: "swift", "let a = 1\n    indented"),
            .code(language: nil, "| name | state |\n|---|---|\n| a | done |"),
            .paragraph("End."),
        ])
    }

    func testCodeKeepsWhatLooksLikeMarkdown() {
        XCTAssertEqual(TalkText.blocks("```\n# not a heading\n- not a list\n\n| x |\n```"),
                       [.code(language: nil, "# not a heading\n- not a list\n\n| x |")])
        XCTAssertEqual(TalkText.blocks("````\n```\ninner\n```\n````"), [.code(language: nil, "```\ninner\n```")])
        XCTAssertEqual(TalkText.blocks("```bash\nstill being writ"), [.code(language: "bash", "still being writ")],
                       "an answer cut inside a code block")
    }

    func testOrdinarySentencesAreNotMarkdown() {
        for text in ["#48 is open", "3.5 seconds", "-5 degrees", "a | b", "| alone", "1234. year", "*bold* start", "```one line```"] {
            XCTAssertEqual(TalkText.blocks(text), [.paragraph(text)], text)
        }
    }

    func testTurkishStaysByteForByte() {
        let text = "Şu çığ gibi büyüyen işi, İzmir'de IŞIĞI görünce bitirdik: ğüşıöç ĞÜŞİÖÇ"
        XCTAssertEqual(TalkText.blocks(text), [.paragraph(text)])
        XCTAssertEqual(Array(TalkText.clean(text).utf8), Array(text.utf8))
        XCTAssertEqual(String(TalkText.inline("**İşi** `bitirdik`").characters), "İşi bitirdik")
    }

    func testNoWordIsLost() {
        let text = "# A b\nc d\n\n- e\n  f\n1) g\n> h\n```x\ni j\n```\n| k |\n| l |\n***\nm"
        let shown = TalkText.blocks(text).map { block -> String in
            switch block {
            case .paragraph(let t), .heading(let t), .quote(let t), .item(_, _, let t), .code(_, let t): return t
            case .line: return ""
            }
        }.joined(separator: " ")
        for letter in "Abcdefghijklm" { XCTAssertTrue(shown.contains(letter), "\(letter) is missing") }
    }

    func testLinksShowTheirAddressAndOpenNothing() {
        let shown = TalkText.inline("see [the docs](https://example.com/a) and <https://example.com/b> and ![pic](https://example.com/c.png)")
        XCTAssertEqual(String(shown.characters),
                       "see the docs (https://example.com/a) and https://example.com/b and pic (https://example.com/c.png)")
        XCTAssertTrue(shown.runs.allSatisfy { $0.link == nil && $0.imageURL == nil })
    }

    func testNothingIsHiddenByMarkdown() {
        for text in [
            "before [](https://example.com/a) after", "![](https://example.com/a.png)", "[a]: https://example.com/a",
            "[ok](https://example.com/a \"another title\")", "AT&amp;T", "x &#x202E; y", "x &#8203; y", "x &#27; y", "&#x1b;[31m",
            "[x]: https://example.com 'title'\nnext line", "&rlm;a", "&ZeroWidthSpace;a", "&#7;", "&#xE0041;", "[a&#8238;b](https://example.com)",
        ] {
            let shown = TalkText.inline(text)
            XCTAssertEqual(String(shown.characters), text, "shown as it was written")
            XCTAssertTrue(shown.runs.allSatisfy { $0.link == nil && $0.imageURL == nil })
            XCTAssertFalse(shown.characters.contains { $0.unicodeScalars.contains(Unicode.Scalar(0x202E)!) })
        }
        XCTAssertEqual(String(TalkText.inline("a \u{202E}b").characters), "a  b", "also without `blocks` before it")
    }

    func testNamesAndSumsKeepTheirSigns() {
        for text in ["__init__.py and __main__", "2*3*4=24", "snake_case_name", "a * b * c", "~/.config/*.json"] {
            XCTAssertEqual(String(TalkText.inline(text).characters), text)
        }
        let cases = [("`__init__` stays", "__init__ stays"), ("``a ` b*c*d`` e", "a ` b*c*d e"), ("an open ` tick __x__", "an open ` tick __x__"),
                     ("**kovan**ın adı", "kovanın adı"), ("`a", "`a"), ("```", "```")]
        for (text, shown) in cases { XCTAssertEqual(String(TalkText.inline(text).characters), shown, text) }
    }

    func testAnAddressKeepsItsSigns() {
        for text in ["https://example.com/__x__/a_b", "see https://example.com/__init__.py now", "https://example.com/2*3"] {
            XCTAssertEqual(String(TalkText.inline(text).characters), text)
        }
        XCTAssertEqual(String(TalkText.inline("[a](https://example.com/__x__)").characters), "a (https://example.com/__x__)")
    }

    func testTheEarGetsNoCodeAndNoLongAddress() {
        let text = """
        ## Hazır
        **Üç** başlık, `README.md` dosyasında. [Belge](https://example.com/a/b?c=d) ve https://www.example.com/uzun/yol?x=1 burada.
        ```sh
        kovan start
        ```
        | a | b |
        |---|---|
        ---
        - Şimdi *İzmir* notları
        """
        XCTAssertEqual(TalkText.spoken(text), [
            .words("Hazır"), .words("Üç başlık, README.md dosyasında. Belge  ve example.com burada."), .code, .words("Şimdi İzmir notları"),
        ])
        XCTAssertEqual(TalkText.spoken("```\nx\n```"), [.code])
        XCTAssertEqual(TalkText.spoken("…"), [])
    }

    func testInvisibleLettersBecomeSpaces() {
        XCTAssertEqual(Display.clean("a\u{3164}b\u{2028}c\u{AD}d\u{FFFC}e"), "a b c d e")
    }

    func testBoldItalicAndCodeKeepTheirLook() {
        let shown = TalkText.inline("a **b** *c* `d & e`")
        XCTAssertEqual(String(shown.characters), "a b c d & e")
        XCTAssertEqual(shown.runs.compactMap(\.inlinePresentationIntent), [.stronglyEmphasized, .emphasized, .code])
    }

    func testControlAndBidiCharactersNeverReachTheScreen() {
        XCTAssertEqual(TalkText.clean("a\u{1B}[31mb\u{202E}c\u{200B}d\te\nf"), "a [31mb c d    e\nf")
        XCTAssertEqual(TalkText.blocks("one\r\ntwo\rthree"), [.paragraph("one\ntwo\nthree")])
        XCTAssertEqual(TalkText.clean("👩‍💻 ❤️"), "👩‍💻 ❤️", "the joiners of an emoji stay")
        XCTAssertEqual(TalkText.clean("a\u{200D}b\u{FE0F}1\u{FE0F}"), "a b 1 ", "the same joiners do not hide between letters")
    }

    /// Twice the text takes about twice the work. Counted in processor time of this thread, so that a busy
    /// computer does not turn it red.
    func testALongAnswerDoesNotGrowTooFast() {
        func cost(_ count: Int) -> Double {
            let text = String(repeating: "A sentence with **bold** and `code` in it, 2*3 and __x__.\n- item\n\n", count: count)
            return (0..<3).map { _ in
                let start = clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID)
                for block in TalkText.blocks(text) { if case .paragraph(let words) = block { _ = TalkText.inline(words) } }
                return Double(clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID) - start)
            }.min()!
        }
        XCTAssertLessThan(cost(400) / cost(200), 3)
    }
}
