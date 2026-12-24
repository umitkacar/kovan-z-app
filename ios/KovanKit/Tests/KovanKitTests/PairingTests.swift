import KovanKit
import XCTest

final class PairingTests: XCTestCase {
    let fp = String(repeating: "ab", count: 32)
    let code = String(repeating: "Ab-_", count: 10) + "xyz"

    func link(_ q: String) -> String { "kovan://pair?\(q)" }

    func testValidLink() throws {
        let o = try PairingOffer.parse(link("v=1&host=100.64.0.7&port=8765&fp=\(fp)&code=\(code)&name=my%20mac"))
        XCTAssertEqual(o.baseURL?.absoluteString, "https://100.64.0.7:8765")
        XCTAssertEqual(o.name, "my mac")
        XCTAssertEqual(o.code.count, 43)
    }

    func testAddressIsPlainDigitsInEveryLocale() throws {
        let o = try PairingOffer.parse(link("v=1&host=100.64.0.1&port=18783&fp=\(fp)&code=\(code)"))
        XCTAssertEqual(o.address, "100.64.0.1:18783")
        let six = try PairingOffer.parse(link("v=1&host=fd7a:115c::1&port=65535&fp=\(fp)&code=\(code)"))
        XCTAssertEqual(six.address, "[fd7a:115c::1]:65535")
        // The fault being guarded: locale-aware formatting of the same port in Turkish adds a separator.
        XCTAssertEqual(18783.formatted(.number.locale(Locale(identifier: "tr_TR"))), "18.783")
        XCTAssertFalse(o.address.contains("18.783"))
        let long = String(repeating: "ğ", count: 1_000)
        XCTAssertEqual(Pairing(offer: o, token: "t", deviceID: "d", serverName: long).name, String(long.prefix(64)), "a page shows it whole")
        let pairing = Pairing(offer: o, token: "t", deviceID: "d", serverName: "my-mac")
        XCTAssertEqual(pairing.address, "100.64.0.1:18783")
    }

    func testIPv6AndTailnetName() throws {
        let a = try PairingOffer.parse(link("v=1&host=fd7a:115c::1&port=1&fp=\(fp)&code=\(code)"))
        XCTAssertEqual(a.baseURL?.absoluteString, "https://[fd7a:115c::1]:1")
        let b = try PairingOffer.parse(link("v=1&host=my-mac.tail1234.ts.net&port=443&fp=\(fp)&code=\(code)"))
        XCTAssertNil(b.name)
    }

    func testRefusals() {
        let ok = "v=1&host=h&port=1&fp=\(fp)&code=\(code)"
        let cases: [(String, PairingOffer.Invalid)] = [
            ("not a link", .notALink),
            ("https://pair?\(ok)", .notALink),
            ("kovan://other?\(ok)", .notALink),
            (link(ok + "&v=1"), .notALink),
            (link("v=2&host=h&port=1&fp=\(fp)&code=\(code)"), .version),
            (link("host=h&port=1&fp=\(fp)&code=\(code)"), .version),
            (link("v=1&host=h/evil&port=1&fp=\(fp)&code=\(code)"), .host),
            (link("v=1&host=u@h&port=1&fp=\(fp)&code=\(code)"), .host),
            (link("v=1&host=&port=1&fp=\(fp)&code=\(code)"), .host),
            (link("v=1&host=h&port=0&fp=\(fp)&code=\(code)"), .port),
            (link("v=1&host=h&port=70000&fp=\(fp)&code=\(code)"), .port),
            (link("v=1&host=h&port=+80&fp=\(fp)&code=\(code)"), .port),
            (link("v=1&host=h&port=1&fp=\(fp.uppercased())&code=\(code)"), .fingerprint),
            (link("v=1&host=h&port=1&fp=abc&code=\(code)"), .fingerprint),
            (link("v=1&host=h&port=1&fp=\(fp)&code=short"), .code),
            (link("v=1&host=h&port=1&fp=\(fp)&code=\(String(code.dropLast()))="), .code),
        ]
        for (text, expected) in cases {
            XCTAssertThrowsError(try PairingOffer.parse(text), text) { error in
                XCTAssertEqual(error as? PairingOffer.Invalid, expected, text)
            }
        }
    }

    func testDisplayCleansControlAndBidi() {
        XCTAssertEqual(Display.clean("ok\u{1B}[31m\u{202E}x\u{E0041}\u{FE0F}"), "ok [31m x  ")
        XCTAssertEqual(Display.clean("Çalışıyor ✓"), "Çalışıyor ✓")
    }
}
