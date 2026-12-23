@testable import KovanKit
import XCTest

/// Reads the shared contract vectors (tests/contract/*.json, written from a live server) and checks that
/// this client parses every reply and builds every request exactly as the server expects.
/// KOVAN_APP_CONTRACT_DIR overrides the folder; the test is skipped explicitly when it is absent.
final class ContractVectorTests: XCTestCase {
    var dir: URL!

    override func setUpWithError() throws {
        if let env = ProcessInfo.processInfo.environment["KOVAN_APP_CONTRACT_DIR"], !env.isEmpty {
            dir = URL(fileURLWithPath: env)
        } else {
            // ios/KovanKit/Tests/KovanKitTests/<this file> -> repository root
            dir = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
                .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
                .appendingPathComponent("tests/contract")
        }
        guard FileManager.default.fileExists(atPath: dir.appendingPathComponent("qr.json").path) else {
            throw XCTSkip("no contract vectors at \(dir.path)")
        }
    }

    func vector(_ name: String) throws -> [String: Any] {
        let data = try Data(contentsOf: dir.appendingPathComponent("\(name).json"))
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any], name)
    }

    func replyBody(_ name: String) throws -> Data {
        let reply = try XCTUnwrap(try vector(name)["reply"] as? [String: Any], name)
        return try JSONSerialization.data(withJSONObject: try XCTUnwrap(reply["body"], name))
    }

    func status(_ name: String) throws -> Int {
        try XCTUnwrap((try vector(name)["reply"] as? [String: Any])?["status"] as? Int, name)
    }

    func requestBody(_ name: String) throws -> NSDictionary {
        let request = try XCTUnwrap(try vector(name)["request"] as? [String: Any], name)
        return try XCTUnwrap(request["body"] as? NSDictionary, name)
    }

    func testQRText() throws {
        let v = try vector("qr")
        let offer = try PairingOffer.parse(try XCTUnwrap(v["text"] as? String))
        let fields = try XCTUnwrap(v["fields"] as? [String: String])
        XCTAssertEqual(offer.host, fields["host"])
        XCTAssertEqual(String(offer.port), fields["port"])
        XCTAssertEqual(offer.fp, fields["fp"])
        XCTAssertEqual(offer.code, fields["code"])
        XCTAssertEqual(offer.name, fields["name"])
    }

    func testPairingRequestsAndReplies() throws {
        let code = try XCTUnwrap(requestBody("pair-claim")["code"] as? String)
        let device = try XCTUnwrap(requestBody("pair-claim")["device_name"] as? String)
        let claimBody = try JSONSerialization.jsonObject(with: try KovanClient.claimBody(code: code, deviceName: device)) as? NSDictionary
        XCTAssertEqual(claimBody, try requestBody("pair-claim"), "claim request must match the vector exactly")

        XCTAssertEqual(try status("pair-claim"), 202)
        let claim = try JSONDecoder().decode(KovanClient.ClaimReply.self, from: try replyBody("pair-claim"))
        XCTAssertEqual(claim.status, "waiting")
        let claimSecret = try XCTUnwrap(claim.claim)
        XCTAssertTrue(PairingOffer.validCode(claimSecret))
        XCTAssertTrue(KovanClient.validConfirmCode(try XCTUnwrap(claim.confirmCode)), "the first 202 carries a 6-digit confirm_code")

        for name in ["pair-waiting", "pair-paired", "pair-refused"] {
            let pollBody = try JSONSerialization.jsonObject(with: try KovanClient.pollBody(code: code, claim: claimSecret)) as? NSDictionary
            XCTAssertEqual(pollBody, try requestBody(name), "\(name): poll request must match the vector exactly")
        }
        XCTAssertEqual(try status("pair-waiting"), 202)
        XCTAssertEqual(try JSONDecoder().decode(KovanClient.ClaimReply.self, from: try replyBody("pair-waiting")).status, "waiting")
        XCTAssertEqual(try status("pair-paired"), 200)
        let paired = try JSONDecoder().decode(KovanClient.PairReply.self, from: try replyBody("pair-paired"))
        XCTAssertEqual(paired.version, 1)
        XCTAssertEqual(paired.token?.isEmpty, false)
        XCTAssertEqual(paired.deviceID.count, 16)
        XCTAssertEqual(try status("pair-refused"), 403)
        XCTAssertEqual(try JSONDecoder().decode(ErrorEnvelope.self, from: try replyBody("pair-refused")).error, "pairing_refused")
    }

    func testReadReplies() throws {
        let sessions = try JSONDecoder().decode(Envelope<[SessionGroup]>.self, from: try replyBody("sessions"))
        XCTAssertEqual(sessions.version, 1)
        XCTAssertFalse(sessions.data.isEmpty)
        XCTAssertFalse(try XCTUnwrap(sessions.data.first).panes.isEmpty)
        let inbox = try JSONDecoder().decode(Envelope<InboxReport>.self, from: try replyBody("inbox"))
        XCTAssertGreaterThan(inbox.data.capturedMS, 0)
        let preview = try JSONDecoder().decode(Envelope<PanePreview>.self, from: try replyBody("preview"))
        XCTAssertEqual(preview.data.version, 1)
        let health = try JSONDecoder().decode(Envelope<Health>.self, from: try replyBody("health"))
        XCTAssertEqual(health.data.api, 1)
        _ = try JSONDecoder().decode(Envelope<[String]>.self, from: try replyBody("projects"))
        _ = try JSONDecoder().decode(Envelope<FlowReport>.self, from: try replyBody("flow"))
    }

    func testErrorReplies() throws {
        let expected = ["unauthorized": (401, "unauthorized"), "bad-request": (400, "bad_request"),
                        "not-found": (404, "not_found"), "kovan-failed": (502, "kovan_failed")]
        for (name, (code, error)) in expected {
            XCTAssertEqual(try status(name), code, name)
            XCTAssertEqual(try JSONDecoder().decode(ErrorEnvelope.self, from: try replyBody(name)).error, error, name)
        }
    }
}
