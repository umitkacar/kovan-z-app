import CryptoKit
@testable import KovanKit
import XCTest

/// tests/contract/v2: what the computer answers under contract 2, read with the types of this app.
final class ContractTwoVectorTests: XCTestCase {
    private func vector(_ name: String) throws -> [String: Any] {
        var folder = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { folder.deleteLastPathComponent() }
        let data = try Data(contentsOf: folder.appendingPathComponent("tests/contract/v2/\(name).json"))
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any], name)
    }

    private func data(_ name: String) throws -> [String: Any] {
        let reply = try XCTUnwrap(try vector(name)["reply"] as? [String: Any])
        return try XCTUnwrap((reply["body"] as? [String: Any])?["data"] as? [String: Any])
    }

    func testAgentsWithTheirReach() throws {
        let all = try data("agents")
        let groups = try JSONDecoder().decode([SessionGroup].self, from: JSONSerialization.data(withJSONObject: all["sessions"]!))
        let panes = try XCTUnwrap(groups.first).panes
        XCTAssertEqual(panes.count, 3)
        let works = try XCTUnwrap(panes[0].reach), asks = try XCTUnwrap(panes[1].reach), shell = try XCTUnwrap(panes[2].reach)
        XCTAssertTrue(works.canType && works.talk && !works.asks)
        XCTAssertTrue(asks.canType && asks.asks)
        XCTAssertEqual(asks.question?.command, "swift test")
        XCTAssertEqual(asks.question?.choices.map(\.role), [.allow, .deny])
        XCTAssertEqual(asks.screen.count, 4)
        XCTAssertEqual(shell.refusal, .noProcess)
        XCTAssertFalse(shell.canType)
        XCTAssertNoThrow(try JSONDecoder().decode(InboxReport.self, from: JSONSerialization.data(withJSONObject: all["inbox"]!)))
    }

    func testATalk() throws {
        let page = try JSONDecoder().decode(TalkPage.self, from: JSONSerialization.data(withJSONObject: try data("talk")))
        XCTAssertEqual([page.source, page.cursor], ["s-1", "c-3"])
        XCTAssertTrue(page.more)
        XCTAssertEqual(page.items.map(\.who), [.me, .agent, .agent])
        XCTAssertEqual(page.items[0].said, UUID(uuidString: "6F1C2D34-5B6A-4C7D-8E9F-0123456789AB"))
        guard case .work(let work) = page.items[1].body else { return XCTFail("no work") }
        XCTAssertEqual([work.read, work.edited, work.ran, work.steps.count], [12, 2, 1, 2])
        XCTAssertEqual(page.items[2].body, .text("110 test geçti, hata yok.", cut: false))
        XCTAssertEqual(page.doing, TalkWork(ran: 1, steps: [.init(tool: "Bash", title: "swift build")]))
    }

    func testTheSignaturesAreGoodForCryptoKit() throws {
        let v = try vector("signature")
        func raw(_ text: String) throws -> Data {
            var s = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            while s.count % 4 != 0 { s += "=" }
            return try XCTUnwrap(Data(base64Encoded: s))
        }
        let key = try P256.Signing.PublicKey(x963Representation: raw(XCTUnwrap(v["public_key"] as? String)))
        let requests = try XCTUnwrap(v["requests"] as? [[String: Any]])
        XCTAssertEqual(requests.count, 3)
        for request in requests {
            let signature = try P256.Signing.ECDSASignature(derRepresentation: raw(XCTUnwrap(request["signature"] as? String)))
            let text = try XCTUnwrap(request["text"] as? String)
            XCTAssertTrue(key.isValidSignature(signature, for: Data(text.utf8)))
            XCTAssertFalse(key.isValidSignature(signature, for: Data((text + "x").utf8)))
        }
    }
}
