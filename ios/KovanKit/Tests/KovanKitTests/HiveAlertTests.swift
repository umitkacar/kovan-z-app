import CryptoKit
@testable import KovanKit
import XCTest

final class HiveAlertTests: XCTestCase {
    private func example() throws -> (sealed: [String: Any], text: [String: Any], key: AlertKey, bound: String) {
        let all = try ContractTwoVectorTests.vector("alert")
        let sealed = try XCTUnwrap((all["payload"] as? [String: Any])?["kovan"] as? [String: Any])
        let key = AlertKey(id: try XCTUnwrap(sealed["k"] as? String), key: try XCTUnwrap(Base64URL.read(try XCTUnwrap(all["key"] as? String))))
        return (sealed, try XCTUnwrap(all["text"] as? [String: Any]), key, try XCTUnwrap(all["sealed_with"] as? String))
    }

    /// Sealed here as the computer does it.
    private func seal(_ text: [String: Any], with key: AlertKey) throws -> [String: Any] {
        var words = try JSONSerialization.data(withJSONObject: text)
        words.append(Data(repeating: 0x20, count: max(0, 2_048 - words.count)))
        let box = try ChaChaPoly.seal(words, using: SymmetricKey(data: key.key), authenticating: Data("kovan-app-alert-1\n\(key.id)".utf8))
        return ["v": 1, "k": key.id, "n": RequestSigner.base64url(Data(box.nonce)), "s": RequestSigner.base64url(box.ciphertext + box.tag)]
    }

    static func sealed(_ text: [String: Any], with key: AlertKey) throws -> [String: Any] { try HiveAlertTests().seal(text, with: key) }

    /// These words, sealed as the computer does it and opened again.
    static func opened(_ text: [String: Any]) throws -> HiveAlert? {
        let key = AlertKey()
        return HiveAlert.open(try HiveAlertTests().seal(text, with: key), with: key)
    }

    private func alert(_ change: (inout [String: Any]) -> Void) throws -> HiveAlert? {
        var (_, text, key, _) = try example()
        change(&text)
        return HiveAlert.open(try seal(text, with: key), with: key)
    }

    private func asked(_ change: @escaping (inout [String: Any]) -> Void) throws -> HiveAlert.Buttons {
        try XCTUnwrap(try alert { text in
            var question = text["question"] as! [String: Any]
            change(&question)
            text["question"] = question
        }).buttons
    }

    func testTheExampleOfTheContractOpens() throws {
        let (sealed, _, key, bound) = try example()
        XCTAssertEqual(bound, "kovan-app-alert-1\n\(key.id)")
        let alert = try XCTUnwrap(HiveAlert.open(sealed, with: key))
        guard case .question(let question) = alert.kind else { return XCTFail("\(alert.kind)") }
        XCTAssertEqual([alert.name, question.command, question.hash], ["garden", "swift test", "7d793037a0760186"])
        XCTAssertEqual(alert.agent, AgentID(pin: "4242.1797800000.0.0.0.4250", process: "4260.1797800100000000"))
        XCTAssertEqual(alert.buttons, .init(allow: 1, deny: 2))
    }

    func testNothingOpensWithAnotherKeyOrAChangedSign() throws {
        let (sealed, _, key, _) = try example()
        XCTAssertNil(HiveAlert.open(sealed, with: AlertKey(id: key.id, key: AlertKey().key)))
        XCTAssertNil(HiveAlert.open(sealed, with: AlertKey(id: AlertKey().id, key: key.key)), "the name of the key is bound to it")
        for (part, value) in [("v", 2 as Any), ("k", "x"), ("n", "ZGVm"), ("s", ""), ("s", "AAAA"), ("s", 7)] {
            var other = sealed
            other[part] = value
            XCTAssertNil(HiveAlert.open(other, with: key), part)
        }
        var closed = try XCTUnwrap(Base64URL.read(try XCTUnwrap(sealed["s"] as? String)))
        for place in [0, 700, closed.count - 1] {
            closed[place] ^= 1
            var other = sealed
            other["s"] = RequestSigner.base64url(closed)
            XCTAssertNil(HiveAlert.open(other, with: key), "\(place)")
            closed[place] ^= 1
        }
        for nothing in [nil, "x", [1], [:] as [String: Any]] as [Any?] { XCTAssertNil(HiveAlert.open(nothing, with: key)) }
    }

    func testAKindThatNobodyKnowsShowsTheWordsInTheOpen() throws {
        for (kind, isKnown) in [("waiting", true), ("over", true), ("hello", true), ("question", true), ("applause", false)] {
            XCTAssertEqual(try alert { $0["kind"] = kind } != nil, isKnown, kind)
        }
        XCTAssertNil(try alert { $0["question"] = nil }, "a question without one")
        XCTAssertNil(try alert { $0["pin"] = nil })
        XCTAssertNil(try alert { $0["agent"] = "\u{202E}" })
        XCTAssertNil(try alert { $0["v"] = 2 })
        let trial = try XCTUnwrap(try alert { $0 = ["v": 1, "kind": "hello", "at_ms": 1] })
        XCTAssertEqual([trial.name.isEmpty, trial.agent == nil, trial.buttons == .none], [true, true, true])
        XCTAssertEqual(try XCTUnwrap(try alert { $0["agent"] = "gar\u{200B}den" }).name, "gar den")
        for kind in ["waiting", "over"] { XCTAssertEqual(try alert { $0["kind"] = kind }?.buttons, HiveAlert.Buttons.none) }
    }

    /// One by her name, and many at once as one alert with their number: a line that is down stops them all in the same minute.
    func testWhoeverStoppedIsNamedOrCounted() throws {
        let one = try XCTUnwrap(try alert { $0["kind"] = "stopped"; $0["question"] = nil })
        XCTAssertEqual(one.kind, .stopped(count: 1))
        XCTAssertEqual([one.name, one.agent?.pin], ["garden", "4242.1797800000.0.0.0.4250"])
        let many = try XCTUnwrap(try alert { $0 = ["v": 1, "kind": "stopped", "count": 12, "at_ms": 1] })
        XCTAssertEqual(many.kind, .stopped(count: 12))
        XCTAssertNil(many.agent)
        for alert in [one, many] { XCTAssertEqual(alert.buttons, .none, "there is nothing to allow") }
        XCTAssertNil(try alert { $0 = ["v": 1, "kind": "stopped", "at_ms": 1] }, "nobody is named and nobody counted")
        for count in [1, 0, -3] { XCTAssertNil(try alert { $0 = ["v": 1, "kind": "stopped", "count": count, "at_ms": 1] }, "\(count)") }
        XCTAssertNil(try alert { $0["kind"] = "stopped"; $0["count"] = 3 }, "one of them by name would hide the others")
    }

    /// Nobody allows on a lock screen what does not stand there whole.
    func testAllowNeedsTheWholeCommandOnTheGlass() throws {
        let deny = HiveAlert.Buttons(allow: nil, deny: 2), both = HiveAlert.Buttons(allow: 1, deny: 2)
        XCTAssertEqual(try asked { $0["command"] = String(repeating: "a", count: 120) }, both)
        XCTAssertEqual(try asked { $0["command"] = String(repeating: "a", count: 121) }, deny)
        XCTAssertEqual(try asked { $0["command"] = "a\nb\nc" }, both)
        XCTAssertEqual(try asked { $0["command"] = "a\nb\nc\nd" }, deny)
        XCTAssertEqual(try asked { $0["command"] = "a\n\n\nrm" }, deny, "an empty line is a line")
        XCTAssertEqual(try asked { $0["command_cut"] = true }, deny)
        XCTAssertEqual(try asked { $0["command_cut"] = nil }, deny, "the computer has to say that it is whole")
        XCTAssertEqual(try asked { $0["command_altered"] = true }, deny)
        XCTAssertEqual(try asked { $0["command"] = "ls \u{202E}x" }, deny)
        XCTAssertEqual(try asked { $0["title"] = "Run\u{200B} this?" }, deny)
        for nothing in [nil, "", " \n"] as [String?] { XCTAssertEqual(try asked { $0["command"] = nothing }, deny, "a question without its command is read in the app") }
    }

    /// What the app may allow, since its card scrolls, and a lock screen would hide.
    func testNothingHidesBehindMarksOrGaps() throws {
        let deny = HiveAlert.Buttons(allow: nil, deny: 2), both = HiveAlert.Buttons(allow: 1, deny: 2)
        XCTAssertEqual(try asked { $0["command"] = "ls" + String(repeating: "\u{301}", count: 1_500) + "; rm x" }, deny)
        for blank in [" ", "\u{A0}", "\u{3000}", "\t"] {
            XCTAssertEqual(try asked { $0["command"] = "ls" + String(repeating: blank, count: 100) + "; rm x" }, deny)
            XCTAssertEqual(try asked { $0["command"] = "ls" + String(repeating: blank, count: 4) + "; rm x" }, deny)
        }
        XCTAssertEqual(try asked { $0["command"] = "ls \u{A0} \u{3000}; rm x" }, deny, "different ones in a row")
        XCTAssertEqual(try asked { $0["command"] = "if a\n   b" }, both, "three are an indent, and a line begins anew")
        XCTAssertEqual(try asked { $0["command"] = "a\r\nb\r\nc\r\nd" }, deny)
    }

    func testAQuestionThatIsNoPlainYesOrNoHasNoButton() throws {
        XCTAssertEqual(try asked { $0["answerable"] = false }, .none)
        XCTAssertEqual(try asked { $0["answerable"] = nil }, .none)
        XCTAssertEqual(try asked { $0["choices"] = [["n": 1, "label": "Red", "role": "other"], ["n": 2, "label": "Blue", "role": "other"]] }, .none)
        XCTAssertEqual(try asked { $0["choices"] = [["n": 1, "label": "Yes", "role": "allow"], ["n": 2, "label": "Yes, all", "role": "allow"], ["n": 3, "label": "No", "role": "deny"]] }, .none)
        XCTAssertEqual(try asked { $0["choices"] = [["n": 1, "label": "Yes", "role": "allow"], ["n": 2, "label": "Always", "role": "always"], ["n": 3, "label": "No", "role": "deny"]] },
                       .init(allow: 1, deny: 3), "for good is never on a lock screen")
        XCTAssertEqual(try alert { $0["process"] = nil }?.buttons, HiveAlert.Buttons.none, "nobody knows which program is there")
    }

    func testEachKeyIsNew() throws {
        let (one, two) = (AlertKey(), AlertKey())
        XCTAssertEqual([one.key.count, Base64URL.read(one.id)?.count, Base64URL.read(one.written)?.count], [32, 16, 32])
        XCTAssertNotEqual(one.id, two.id)
        XCTAssertNotEqual(one.key, two.key)
        XCTAssertEqual(try JSONDecoder().decode(AlertKey.self, from: JSONEncoder().encode(one)), one)
    }
}
