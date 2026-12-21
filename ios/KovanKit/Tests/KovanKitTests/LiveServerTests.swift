import KovanKit
import XCTest

/// End to end against a real `kovan-app serve` and a real KOVAN.
/// Set KOVAN_APP_E2E_LINK to a fresh `kovan://pair?...` link from that server (one use); the person at
/// the Mac answers "y" to the pairing question within 60 seconds.
/// Optional: KOVAN_APP_E2E_SESSION names a session that must be listed with at least one pane.
/// Skipped explicitly when the variable is not set.
final class LiveServerTests: XCTestCase {
    func testPairThenReadEverything() async throws {
        guard let link = ProcessInfo.processInfo.environment["KOVAN_APP_E2E_LINK"], !link.isEmpty else {
            throw XCTSkip("KOVAN_APP_E2E_LINK not set: no live kovan-app server for this run")
        }
        let offer = try PairingOffer.parse(link)
        let pairing = try await KovanClient.pair(offer: offer, deviceName: "My iPhone", limit: .seconds(60))
        XCTAssertFalse(pairing.token.isEmpty)
        let client = try XCTUnwrap(KovanClient(pairing: pairing))

        let health = try await client.health().data
        XCTAssertEqual(health.api, 1)

        let sessions = try await client.sessions().data
        if let name = ProcessInfo.processInfo.environment["KOVAN_APP_E2E_SESSION"] {
            let session = try XCTUnwrap(sessions.first { $0.session == name }, "session \(name) not listed")
            XCTAssertFalse(session.unavailable)
            let pane = try XCTUnwrap(session.panes.first)
            let preview = try await client.preview(session: name, pane: pane.id).data
            XCTAssertEqual(preview.pane, pane.id)
        }

        let inbox = try await client.inbox().data
        XCTAssertGreaterThan(inbox.capturedMS, 0)

        do {
            _ = try await KovanClient.claim(offer: offer, deviceName: "My iPhone")
            XCTFail("the pairing code must work once")
        } catch {
            XCTAssertEqual(error as? KovanError, .pairingRefused)
        }

        let stranger = KovanClient(base: try XCTUnwrap(offer.baseURL), fingerprint: offer.fp, token: String(repeating: "x", count: 43))
        do {
            _ = try await stranger.sessions()
            XCTFail("an unknown token must get 401")
        } catch {
            XCTAssertEqual(error as? KovanError, .unauthorized)
        }
    }
}
