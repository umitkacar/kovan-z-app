import KovanKit
import XCTest

final class WebAddressTests: XCTestCase {
    private func found(_ text: String) -> [String] { WebAddress.all(in: text).map { String(text[$0.range]) } }

    func testAnAddressEndsWhereTheSentenceGoesOn() {
        XCTAssertEqual(found("See https://example.org/a_b?x=1&y=2#top. Then http://localhost:3000, please"), ["https://example.org/a_b?x=1&y=2#top", "http://localhost:3000"])
        XCTAssertEqual(found("(https://example.org/a) [https://example.org/b] \"https://example.org/c\" <https://example.org/d>"),
                       ["https://example.org/a", "https://example.org/b", "https://example.org/c", "https://example.org/d"])
        XCTAssertEqual(found("https://en.example.org/wiki/Bee_(insect)"), ["https://en.example.org/wiki/Bee_(insect)"], "a bracket of its own stays")
        XCTAssertEqual(found("docs (https://example.org/x)…"), ["https://example.org/x"])
        XCTAssertEqual(found("HTTPS://Example.org/A"), ["HTTPS://Example.org/A"])
    }

    func testBracketsAreGivenBackOneByOne() {
        XCTAssertEqual(found("((https://example.org/a_(b)))."), ["https://example.org/a_(b)"])
        XCTAssertEqual(found("[[https://example.org/a[1]]]!"), ["https://example.org/a[1]"])
        XCTAssertEqual(found("(see [https://example.org/a_(b)]), and"), ["https://example.org/a_(b)"])
        XCTAssertEqual(found("https://example.org/a)b)"), ["https://example.org/a)b"], "one stands in the middle, and nothing opens it")
    }

    /// A word that is longer than any address is none, also when its end is points. What comes behind it is found.
    func testAWordThatIsTooLongHidesNothingBehindIt() {
        let long = "https://example.org/" + String(repeating: "a", count: 2_100)
        XCTAssertEqual(found(long), [])
        XCTAssertEqual(found("https://example.org/a" + String(repeating: ".", count: 2_100)), [])
        XCTAssertEqual(found(long + " https://example.org/b"), ["https://example.org/b"])
        XCTAssertEqual(found(long + "/https://example.org/b"), ["https://example.org/b"], "another one can begin in the same word")
        let longest = "https://example.org/" + String(repeating: "a", count: 2_028)
        XCTAssertEqual(found(longest), [longest])
    }

    /// The longest message there is, in many shapes. The clock is wide enough for a busy Mac.
    func testALongMessageIsReadAtOnce() {
        let shapes = ["http", "http://", "https://a", "http://a@", "http://a)", "http://a]", "(http://a", "http:/", "http://a:b/", "http://é/", ")", "."]
        let ends = ["", ")", "]", "."]
        for shape in shapes {
            for end in ends {
                for lead in ["", "http://", "http://a/"] {
                    let tail = String(repeating: end, count: end.isEmpty ? 0 : 1_000), count = (16_384 - lead.count - tail.count) / shape.count
                    let start = ContinuousClock.now
                    _ = WebAddress.all(in: lead + String(repeating: shape, count: count) + tail)
                    XCTAssertLessThan(start.duration(to: .now), .seconds(20))
                }
            }
        }
    }

    func testOnlyPagesAreAddresses() {
        for text in ["file:///etc/passwd", "javascript:alert(1)", "tel:112", "ssh://example.org", "example.org", "xhttps://example.org", "https://", "http:example.org", "https:///a"] {
            XCTAssertEqual(found(text), [], text)
        }
        for text in ["app-settings:x", "kovan://pair?v=1", " https://example.org", "https://example.org/a b"] { XCTAssertNil(WebAddress(text), text) }
    }

    /// What looks like one page and leads to another.
    func testAnAddressThatHidesItsHostIsNone() {
        for text in ["https://bank.example@other.example/", "https://bank.example:443@other.example/", "https://bаnk.example/", "https://example.org\u{202E}/a", "https://exa\u{200B}mple.org/"] {
            XCTAssertNil(WebAddress(text), text)
        }
        XCTAssertEqual(found("https://bank.example@other.example/"), [])
        XCTAssertEqual(found("https://example.org\u{202E}/gro.other"), ["https://example.org"], "nothing goes on behind a sign that nobody sees")
        XCTAssertNil(WebAddress("https://example.org/" + String(repeating: "a", count: 3_000)))
    }

    func testNoSignOfTheHostIsWrittenInAnotherWay() {
        for text in ["https://ex%61mple.org", "https://bank.example%40other.example/", "http://%6cocalhost"] { XCTAssertNil(WebAddress(text), text) }
        XCTAssertNotNil(WebAddress("https://example.org/a%20b?c=%40"))
    }

    func testAPageOnTheComputerIsKnown() throws {
        for text in ["http://localhost:3000", "http://LOCALHOST/a", "http://localhost./", "https://app.localhost", "http://127.0.0.1:8080/x", "http://127.1", "http://[::1]:3000", "http://0.0.0.0:80"] {
            XCTAssertTrue(try XCTUnwrap(WebAddress(text), text).isOnTheComputer, text)
        }
        for text in ["https://example.org/localhost", "https://localhost.example.org", "https://127.example.org", "https://127.0.0.1.example.org", "http://192.168.0.20"] {
            XCTAssertFalse(try XCTUnwrap(WebAddress(text), text).isOnTheComputer, text)
        }
    }

    func testThePersonReadsWhatWouldBeOpened() throws {
        let page = try XCTUnwrap(WebAddress("https://Example.org:8443/güneş?q=%2F#z"))
        XCTAssertEqual(page.shown, page.url.absoluteString)
        XCTAssertEqual(page.host, "example.org")
        XCTAssertTrue(page.shown.hasSuffix("?q=%2F#z"), page.shown)
        XCTAssertFalse(page.isOpenToOthers)
        XCTAssertEqual(WebAddress("http://example.org")?.isOpenToOthers, true)
    }

    /// A letter that only looks like a Latin one shows itself: the path stands there as it goes to the browser.
    func testLettersOfAnotherAlphabetStandAsNumbers() throws {
        let page = try XCTUnwrap(WebAddress("https://example.org/\u{440}\u{430}ypal?q=\u{e7}"))
        XCTAssertEqual(page.shown, "https://example.org/%D1%80%D0%B0ypal?q=%C3%A7")
        XCTAssertEqual(page.shown, page.url.absoluteString)
    }
}
