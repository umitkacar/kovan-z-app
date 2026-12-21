@testable import KovanKit
import XCTest

/// Runs the client against a real TLS socket (Fixtures/wire_server.py) with a certificate made per test.
final class ClientTests: XCTestCase {
    var dir: URL!
    var server: Process!
    var port = 0
    var fp = ""

    override func setUpWithError() throws {
        dir = FileManager.default.temporaryDirectory.appendingPathComponent("kovankit-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let cert = dir.appendingPathComponent("cert.pem").path
        let key = dir.appendingPathComponent("key.pem").path
        try run("/usr/bin/openssl", ["req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-pkeyopt", "ec_param_enc:named_curve",
                                     "-nodes", "-days", "1", "-subj", "/CN=kovan-test", "-keyout", key, "-out", cert])
        let der = dir.appendingPathComponent("cert.der").path
        try run("/usr/bin/openssl", ["x509", "-in", cert, "-outform", "der", "-out", der])
        fp = Fingerprint.sha256Hex(try Data(contentsOf: URL(fileURLWithPath: der)))

        let script = try XCTUnwrap(Bundle.module.url(forResource: "wire_server", withExtension: "py", subdirectory: "Fixtures"))
        let portFile = dir.appendingPathComponent("port").path
        server = Process()
        server.executableURL = URL(fileURLWithPath: "/usr/bin/env")
        server.arguments = ["python3", "-I", script.path, cert, key, portFile]
        try server.run()
        let deadline = Date().addingTimeInterval(10)
        while Date() < deadline {
            if let text = try? String(contentsOfFile: portFile, encoding: .utf8), let p = Int(text) {
                port = p
                break
            }
            Thread.sleep(forTimeInterval: 0.05)
        }
        XCTAssertGreaterThan(port, 0, "wire server did not start")
    }

    override func tearDown() {
        server?.terminate()
        server?.waitUntilExit()
    }

    func run(_ tool: String, _ args: [String]) throws {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: tool)
        p.arguments = args
        p.standardOutput = FileHandle.nullDevice
        p.standardError = FileHandle.nullDevice
        try p.run()
        p.waitUntilExit()
        XCTAssertEqual(p.terminationStatus, 0, "\(tool) \(args)")
    }

    func offer(fp: String? = nil, code: String = String(repeating: "A", count: 43)) throws -> PairingOffer {
        try PairingOffer.parse("kovan://pair?v=1&host=127.0.0.1&port=\(port)&fp=\(fp ?? self.fp)&code=\(code)&name=Test%20Mac")
    }

    func pair(_ offer: PairingOffer) async throws -> Pairing {
        try await KovanClient.pair(offer: offer, deviceName: "test", every: .milliseconds(20), limit: .seconds(5))
    }

    func paired() async throws -> KovanClient {
        let pairing = try await pair(try offer())
        return try XCTUnwrap(KovanClient(pairing: pairing))
    }

    func testClaimWaitsForTheMacThenPairs() async throws {
        let o = try offer()
        let claimed = try await KovanClient.claim(offer: o, deviceName: "test")
        XCTAssertEqual(claimed.confirmCode, "482913")
        XCTAssertEqual(claimed.displayCode, "482 913")
        let claim = claimed.secret
        XCTAssertEqual(claim.count, 43)
        let first = try await KovanClient.poll(offer: o, claim: claim)
        XCTAssertEqual(first, KovanClient.PairStep.waiting, "no token before the person at the Mac answers")
        let second = try await KovanClient.poll(offer: o, claim: claim)
        guard case .paired(let pairing) = second else {
            return XCTFail("expected a pairing after the Mac said yes")
        }
        XCTAssertEqual(pairing.token, "tok-123")
        do {
            _ = try await KovanClient.poll(offer: o, claim: String(repeating: "Z", count: 43))
            XCTFail("a wrong claim must be refused")
        } catch {
            XCTAssertEqual(error as? KovanError, .pairingRefused)
        }
    }

    func testDeniedOnTheMacIsRefused() async throws {
        do {
            _ = try await pair(try offer(code: String(repeating: "D", count: 43)))
            XCTFail("a denied pairing must not give a token")
        } catch {
            XCTAssertEqual(error as? KovanError, .pairingRefused)
        }
    }

    func testPairOnceThenRefused() async throws {
        let pairing = try await pair(try offer())
        XCTAssertEqual(pairing.token, "tok-123")
        XCTAssertEqual(pairing.deviceID, "d1")
        XCTAssertEqual(pairing.name, "my-mac", "the server's name wins over the QR's")
        do {
            _ = try await pair(try offer())
            XCTFail("a used code must be refused")
        } catch {
            XCTAssertEqual(error as? KovanError, .pairingRefused)
        }
    }

    func testWrongPinIsRefusedBeforeAnyRequest() async throws {
        let wrong = String(fp.reversed())
        do {
            _ = try await pair(try offer(fp: wrong))
            XCTFail("a different certificate must not be trusted")
        } catch {
            guard case .unreachable = error as? KovanError else { return XCTFail("\(error)") }
        }
        // The code was never sent, so the real pin still pairs.
        let pairing = try await pair(try offer())
        XCTAssertEqual(pairing.token, "tok-123")
    }

    func testNoTokenIsUnauthorized() async throws {
        let client = KovanClient(base: try XCTUnwrap(try offer().baseURL), fingerprint: fp, token: nil)
        do {
            _ = try await client.sessions()
            XCTFail("expected 401")
        } catch {
            XCTAssertEqual(error as? KovanError, .unauthorized)
        }
    }

    func testSessionsDecodeAndNeverInventState() async throws {
        let sessions = try await paired().sessions()
        XCTAssertEqual(sessions.capturedMS, 1797375551982)
        XCTAssertEqual(sessions.data.map(\.id), ["$0", "$1"])
        XCTAssertTrue(sessions.data[1].unavailable)
        XCTAssertEqual(sessions.data[1].error, "no such session")
        let panes = try XCTUnwrap(sessions.data.first).panes
        XCTAssertEqual(panes.map(\.id), ["%1", "%2"])
        XCTAssertEqual(panes[0].state, .blocked)
        XCTAssertTrue(panes[0].attention)
        XCTAssertEqual(panes[1].state, .unknown, "a state this app does not know reads unknown")
        XCTAssertFalse(panes[1].attention, "attention needs a JSON true, not 1")
    }

    func testInboxPreviewFlow() async throws {
        let client = try await paired()
        let inbox = try await client.inbox().data
        XCTAssertTrue(inbox.complete)
        XCTAssertEqual(inbox.items.first?.state, "blocked")
        let preview = try await client.preview(session: "work", pane: "%1").data
        XCTAssertEqual(preview.lines.last, "Allow edit? (y/n)")
        do {
            _ = try await client.preview(session: "work", pane: "%9")
            XCTFail("expected 404")
        } catch {
            XCTAssertEqual(error as? KovanError, .notFound)
        }
        let flow = try await client.flow(project: "site").data
        XCTAssertEqual(flow.workers.first?.unread, 2)
        XCTAssertEqual(flow.jobs.first?.state, "running")
        XCTAssertEqual(flow.quietWindow, [22, 7])
    }

    func testHealthRedirectAndKovanFailure() async throws {
        let client = try await paired()
        let health = try await client.health().data
        XCTAssertEqual(health.serverName, "my-mac")
        XCTAssertEqual(health.api, 1)
        do {
            let _: Envelope<[SessionGroup]> = try await client.get("v1/redirect")
            XCTFail("a redirect must not be followed")
        } catch {
            XCTAssertEqual(error as? KovanError, .server(302, ""))
        }
        do {
            let _: Envelope<[SessionGroup]> = try await client.get("v1/kovan-down")
            XCTFail("expected 502")
        } catch {
            XCTAssertEqual(error as? KovanError, .server(502, "kovan_failed: no server running"))
        }
    }

    func testUnknownEnvelopeVersionIsRefused() async throws {
        let client = try await paired()
        do {
            let _: Envelope<[SessionGroup]> = try await client.get("v1/bad")
            XCTFail("version 2 must be refused")
        } catch {
            guard case .badReply = error as? KovanError else { return XCTFail("\(error)") }
        }
    }

    func testPreviewVersionMustBeOne() throws {
        for bad in [#"{"version":2,"pane":"%1","lines":[]}"#, #"{"version":true,"pane":"%1","lines":[]}"#] {
            XCTAssertThrowsError(try JSONDecoder().decode(PanePreview.self, from: Data(bad.utf8)), bad)
        }
        XCTAssertNoThrow(try JSONDecoder().decode(PanePreview.self, from: Data(#"{"version":1,"pane":"%1","lines":["a"]}"#.utf8)))
    }
}
