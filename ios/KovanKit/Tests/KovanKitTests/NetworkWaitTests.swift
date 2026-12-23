@testable import KovanKit
import XCTest

/// First pairing on a fresh install: iOS refuses the LAN request while its Local Network prompt is open.
/// The claim waits (bounded, cancellable) only while the request never left the phone. Runs against a real
/// TLS server (Fixtures/wire_server.py) that starts late, and against a dead port.
/// Shared real-server helpers: a per-test certificate and wire_server.py on a chosen port (no tests here).
class ServerTestCase: XCTestCase {
    actor Count {
        var value = 0
        func bump() { value += 1 }
    }

    var dir: URL!
    var cert = ""
    var key = ""
    var fp = ""
    var server: Process?

    override func setUpWithError() throws {
        dir = FileManager.default.temporaryDirectory.appendingPathComponent("kovankit-net-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        cert = dir.appendingPathComponent("cert.pem").path
        key = dir.appendingPathComponent("key.pem").path
        try run("/usr/bin/openssl", ["req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-pkeyopt",
                                     "ec_param_enc:named_curve", "-nodes", "-days", "1", "-subj", "/CN=kovan-test",
                                     "-keyout", key, "-out", cert])
        let der = dir.appendingPathComponent("cert.der").path
        try run("/usr/bin/openssl", ["x509", "-in", cert, "-outform", "der", "-out", der])
        fp = Fingerprint.sha256Hex(try Data(contentsOf: URL(fileURLWithPath: der)))
    }

    override func tearDown() {
        // Only signal: these tests are async, so the launching thread has no run loop that waitUntilExit
        // could use to see the exit (measured: it hangs). The server dies with SIGTERM at once.
        if let p = server, p.isRunning { kill(p.processIdentifier, SIGTERM) }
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

    /// A port nothing listens on right now (the OS gave it and it was released).
    func freePort() throws -> Int {
        let p = Process()
        let out = Pipe()
        p.executableURL = URL(fileURLWithPath: "/usr/bin/env")
        p.arguments = ["python3", "-I", "-c", "import socket;s=socket.socket();s.bind(('127.0.0.1',0));print(s.getsockname()[1]);s.close()"]
        p.standardOutput = out
        try p.run()
        p.waitUntilExit()
        let text = String(data: out.fileHandleForReading.readDataToEndOfFile(), encoding: .utf8) ?? ""
        return try XCTUnwrap(Int(text.trimmingCharacters(in: .whitespacesAndNewlines)))
    }

    /// Starts the server from the test's own thread (Process.waitUntilExit needs the launching thread's run
    /// loop), after `delay` seconds when asked, so the first requests meet a closed port.
    func startServer(port: Int, delay: Double = 0, wait: Bool = true, mode: String = "normal") throws {
        let script = try XCTUnwrap(Bundle.module.url(forResource: "wire_server", withExtension: "py", subdirectory: "Fixtures"))
        let portFile = dir.appendingPathComponent("port-\(UUID().uuidString)").path
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/bin/sh")
        p.arguments = ["-c", "sleep \(delay); exec /usr/bin/env python3 -I \"$0\" \"$1\" \"$2\" \"$3\" \"$4\" \"$5\"",
                       script.path, cert, key, portFile, String(port), mode]
        try p.run()
        server = p
        guard wait else { return }
        let deadline = Date().addingTimeInterval(10)
        while Date() < deadline, !FileManager.default.fileExists(atPath: portFile) { Thread.sleep(forTimeInterval: 0.05) }
    }

    func offer(port: Int, fp: String? = nil) throws -> PairingOffer {
        try PairingOffer.parse("kovan://pair?v=1&host=127.0.0.1&port=\(port)&fp=\(fp ?? self.fp)&code=\(String(repeating: "A", count: 43))")
    }
}

final class NetworkWaitTests: ServerTestCase {
    func testOnlyARequestThatNeverLeftThePhoneIsRetried() {
        let refused: [URLError.Code] = [.notConnectedToInternet, .cannotConnectToHost, .cannotFindHost, .dnsLookupFailed,
                                        .dataNotAllowed, .internationalRoamingOff]
        for code in refused {
            let e = KovanClient.transportError(URLError(code))
            XCTAssertTrue(KovanClient.shouldRetryClaim(after: e), "\(code.rawValue) should wait for the network")
        }
        // A pin mismatch cancels the challenge (cancelled); TLS and certificate failures; and failures after
        // which the server may already have the claim: never retried.
        let never: [URLError.Code] = [.cancelled, .secureConnectionFailed, .serverCertificateUntrusted,
                                      .serverCertificateHasBadDate, .serverCertificateNotYetValid,
                                      .serverCertificateHasUnknownRoot, .clientCertificateRejected,
                                      .timedOut, .networkConnectionLost, .badServerResponse]
        for code in never {
            let e = KovanClient.transportError(URLError(code))
            XCTAssertFalse(KovanClient.shouldRetryClaim(after: e), "\(code.rawValue) must not be retried")
            guard case .unreachable = e else { return XCTFail("\(code.rawValue) must read as unreachable, not as the network") }
        }
        for e in [KovanError.pairingRefused, .unauthorized, .notFound, .badReply("x"), .server(500, "")] {
            XCTAssertFalse(KovanClient.shouldRetryClaim(after: e))
        }
    }

    func testClaimWaitsForTheNetworkThenGoesOnWithTheSameOffer() async throws {
        let port = try freePort()
        let o = try offer(port: port)
        let waits = Count()
        let started = Date()
        try startServer(port: port, delay: 1.5, wait: false)
        let claim = try await KovanClient.claim(offer: o, deviceName: "My iPhone", networkWait: .seconds(15), every: .milliseconds(200)) {
            await waits.bump()
        }
        XCTAssertEqual(claim.confirmCode, "482913")
        let told = await waits.value
        XCTAssertEqual(told, 1, "the app is told once that it waits for the network")
        XCTAssertGreaterThan(Date().timeIntervalSince(started), 1.2)
    }

    func testCertificateMismatchIsNeverRetriedNorCalledANetworkProblem() async throws {
        let port = try freePort()
        try startServer(port: port)
        let o = try offer(port: port, fp: String(repeating: "0", count: 64))
        let waits = Count()
        let started = Date()
        do {
            _ = try await KovanClient.claim(offer: o, deviceName: "My iPhone", networkWait: .seconds(15), every: .milliseconds(200)) {
                await waits.bump()
            }
            XCTFail("a different certificate must not pair")
        } catch let e as KovanError {
            guard case .unreachable = e else { return XCTFail("expected unreachable, got \(e)") }
        }
        let told = await waits.value
        XCTAssertEqual(told, 0, "no network wait for a certificate mismatch")
        XCTAssertLessThan(Date().timeIntervalSince(started), 3)
    }

    func testThePhoneLosesItsNetworkOnTheWayToTheComputer() async throws {
        let port = try freePort()
        try startServer(port: port)
        let pairing = try await KovanClient.pair(offer: try offer(port: port), deviceName: "My iPhone", every: .milliseconds(100), limit: .seconds(20)) { _ in
            self.tearDown()
            try? self.startServer(port: port, delay: 1.5, wait: false, mode: "claimed")
        }
        XCTAssertEqual(pairing.token, "tok-123", "the digits stood there all the while, and the yes counts")
    }

    func testALineThatBreaksAFewTimesDoesNotEndThePairing() async throws {
        let port = try freePort()
        try startServer(port: port, mode: "drops-two")
        let pairing = try await KovanClient.pair(offer: try offer(port: port), deviceName: "My iPhone", every: .milliseconds(100), limit: .seconds(20))
        XCTAssertEqual(pairing.token, "tok-123")
    }

    func testALineThatStaysBrokenEndsIt() async throws {
        let port = try freePort()
        try startServer(port: port, mode: "drops-all")
        let started = Date()
        do {
            _ = try await KovanClient.pair(offer: try offer(port: port), deviceName: "My iPhone", every: .milliseconds(100), limit: .seconds(20))
            XCTFail("nobody answered")
        } catch let e as KovanError {
            guard case .unreachable = e else { return XCTFail("expected unreachable, got \(e)") }
        }
        XCTAssertLessThan(Date().timeIntervalSince(started), 10)
    }

    func testTheWaitIsBounded() async throws {
        let o = try offer(port: try freePort())
        let started = Date()
        do {
            _ = try await KovanClient.claim(offer: o, deviceName: "My iPhone", networkWait: .seconds(1), every: .milliseconds(200))
            XCTFail("nothing listens")
        } catch let e as KovanError {
            guard case .networkRefused = e else { return XCTFail("expected networkRefused, got \(e)") }
        }
        XCTAssertLessThan(Date().timeIntervalSince(started), 4)
    }

    func testTheWaitCanBeCancelled() async throws {
        let o = try offer(port: try freePort())
        let task = Task {
            try await KovanClient.claim(offer: o, deviceName: "My iPhone", networkWait: .seconds(30), every: .milliseconds(200))
        }
        try await Task.sleep(for: .milliseconds(500))
        let started = Date()
        task.cancel()
        do {
            _ = try await task.value
            XCTFail("a cancelled wait must not pair")
        } catch is CancellationError {
        } catch let e as KovanError {
            guard case .unreachable = e else { return XCTFail("cancel ended with \(e)") }
        }
        XCTAssertLessThan(Date().timeIntervalSince(started), 3)
    }
}
