@testable import KovanKit
import XCTest

final class HerCommandsTests: XCTestCase {
    private func example() throws -> [HerCommand] {
        let reply = try XCTUnwrap(try ContractTwoVectorTests.vector("commands")["reply"] as? [String: Any])
        return try HerCommands.read(JSONSerialization.data(withJSONObject: XCTUnwrap((reply["body"] as? [String: Any])?["data"])))
    }
    private func read(_ all: [[String: Any]]) throws -> [HerCommand] { try HerCommands.read(JSONSerialization.data(withJSONObject: ["commands": all])) }

    func testTheExampleOfTheContract() throws {
        let all = try example()
        XCTAssertEqual(all.map(\.name), ["release", "review", "docs:look-up"])
        XCTAssertEqual(all.map(\.origin), [.project, .owner, .other])
        XCTAssertEqual(all.map(\.hint), ["[version]", nil, nil])
        XCTAssertEqual(all[0].draft, "/release ")
        XCTAssertEqual(HerCommands.groups(all.reversed()).map(\.origin), [.project, .owner, .other])
        XCTAssertEqual(HerCommands.groups([all[1]]).map(\.origin), [.owner])
    }

    /// A tap puts the name into the field, so nothing else may stand in it.
    func testANameThatIsNoneIsLeftOutAndHidesNoOther() throws {
        let bad = ["", "a b", "a\nb", "/a", "a;rm", "a\u{202E}b", "a\u{200B}", "a\u{3164}b", "$(x)", String(repeating: "a", count: 101)]
        let all = try read(bad.map { ["name": $0, "about": "", "of": "owner"] } + [["about": "no name"], ["name": 7], ["name": "derle.şimdi_2:a-b", "of": "project"]])
        XCTAssertEqual(all.map(\.name), ["derle.şimdi_2:a-b"])
        XCTAssertEqual(all[0].about, "")
    }

    func testWordsOfAStrangerAreShownAsTheyAreSeen() throws {
        let all = try read([["name": "a", "about": "Safe\u{202E} and\n\nquiet " + String(repeating: "x", count: 400), "hint": " \u{200B} ", "of": "tomorrow"], ["name": "a", "about": "twice", "of": "owner"]])
        XCTAssertEqual(all.count, 1)
        XCTAssertTrue(all[0].about.hasPrefix("Safe and quiet xxx"), all[0].about)
        XCTAssertEqual(all[0].about.count, 200)
        XCTAssertNil(all[0].hint)
        XCTAssertEqual(all[0].origin, .other)
        XCTAssertEqual(try read((0..<400).map { ["name": "c\($0)", "of": "owner"] }).count, 300)
    }

    func testTheSearchAndTheBeginning() throws {
        let all = try example() + read([["name": "LİSTELE", "about": "Işıkları sayar", "of": "owner"]])
        XCTAssertEqual(HerCommands.search("  ", in: all).count, 4)
        XCTAssertEqual(HerCommands.search("changes today", in: all).map(\.name), ["review"])
        XCTAssertEqual(HerCommands.search("/rel", in: all).map(\.name), ["release"])
        XCTAssertEqual(HerCommands.search("listele isik", in: all).map(\.name), ["LİSTELE"])
        XCTAssertEqual(HerCommands.beginning(with: "/", in: all, most: 2).count, 2)
        XCTAssertEqual(HerCommands.beginning(with: "/RE", in: all).map(\.name), ["release", "review"])
        XCTAssertEqual(HerCommands.beginning(with: "/look", in: all).map(\.name), ["docs:look-up"])
        for none in ["", "re", "/release ", "/release 1", " /re", "/x"] { XCTAssertTrue(HerCommands.beginning(with: none, in: all).isEmpty, none) }
    }

    /// Another computer's idea of an empty list. It is a reply that cannot be read, and never the end of the app.
    func testAListThatIsNoneIsABadReply() {
        for data in ["null", "\"x\"", "7", "true"] {
            let answer = ComputerSource.Answer(status: 200, body: Data("{\"version\":2,\"data\":\(data)}".utf8))
            XCTAssertThrowsError(try ComputerSource.commands(answer), data)
        }
    }
}
