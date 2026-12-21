@testable import KovanKit
import Security
import XCTest

/// The pin decision on REAL SecTrust objects built from real certificates (no network).
final class PinTests: XCTestCase {
    var pinnedCert: SecCertificate!
    var otherCert: SecCertificate!
    var trust: SecTrust!
    var fp = ""

    static func makeCert(_ name: String) throws -> (SecCertificate, String) {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("kovankit-pin-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let key = dir.appendingPathComponent("key.pem").path
        let der = dir.appendingPathComponent("cert.der").path
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/bin/openssl")
        p.arguments = ["req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-pkeyopt", "ec_param_enc:named_curve",
                       "-nodes", "-days", "1", "-subj", "/CN=\(name)", "-keyout", key, "-outform", "der", "-out", der]
        p.standardOutput = FileHandle.nullDevice
        p.standardError = FileHandle.nullDevice
        try p.run()
        p.waitUntilExit()
        XCTAssertEqual(p.terminationStatus, 0)
        let data = try Data(contentsOf: URL(fileURLWithPath: der))
        return (try XCTUnwrap(SecCertificateCreateWithData(nil, data as CFData)), Fingerprint.sha256Hex(data))
    }

    /// A real two-level chain: a CA and a leaf it signed. Returns (leaf, leafFP, ca, caFP).
    static func makeChain() throws -> (SecCertificate, String, SecCertificate, String) {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("kovankit-chain-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        func path(_ n: String) -> String { dir.appendingPathComponent(n).path }
        let ec = ["-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-pkeyopt", "ec_param_enc:named_curve", "-nodes"]
        try openssl(["req", "-x509"] + ec + ["-days", "1", "-subj", "/CN=kovan-test-ca", "-keyout", path("ca.key"), "-out", path("ca.pem")])
        try openssl(["req", "-new"] + ec + ["-subj", "/CN=kovan-test-leaf", "-keyout", path("leaf.key"), "-out", path("leaf.csr")])
        try openssl(["x509", "-req", "-in", path("leaf.csr"), "-CA", path("ca.pem"), "-CAkey", path("ca.key"), "-set_serial", "2",
                     "-days", "1", "-outform", "der", "-out", path("leaf.der")])
        try openssl(["x509", "-in", path("ca.pem"), "-outform", "der", "-out", path("ca.der")])
        let leafData = try Data(contentsOf: URL(fileURLWithPath: path("leaf.der")))
        let caData = try Data(contentsOf: URL(fileURLWithPath: path("ca.der")))
        return (try XCTUnwrap(SecCertificateCreateWithData(nil, leafData as CFData)), Fingerprint.sha256Hex(leafData),
                try XCTUnwrap(SecCertificateCreateWithData(nil, caData as CFData)), Fingerprint.sha256Hex(caData))
    }

    static func openssl(_ args: [String]) throws {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/bin/openssl")
        p.arguments = args
        p.standardOutput = FileHandle.nullDevice
        p.standardError = FileHandle.nullDevice
        try p.run()
        p.waitUntilExit()
        XCTAssertEqual(p.terminationStatus, 0, "openssl \(args.first ?? "")")
    }

    static func makeTrust(_ chain: [SecCertificate]) throws -> SecTrust {
        var made: SecTrust?
        XCTAssertEqual(SecTrustCreateWithCertificates(chain as CFArray, SecPolicyCreateSSL(true, "127.0.0.1" as CFString), &made), errSecSuccess)
        return try XCTUnwrap(made)
    }

    override func setUpWithError() throws {
        (pinnedCert, fp) = try Self.makeCert("kovan-pin")
        (otherCert, _) = try Self.makeCert("kovan-other")
        trust = try Self.makeTrust([pinnedCert])
    }

    func flip(_ s: String, at index: Int) -> String {
        var chars = Array(s)
        chars[index] = chars[index] == "0" ? "1" : "0"
        return String(chars)
    }

    let serverTrust = NSURLAuthenticationMethodServerTrust

    func testMatchingPinIsTheOnlyAcceptance() {
        XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: trust, pinned: fp), .useCredential)
    }

    func testOneHexCharacterOffAnywhereIsCancelled() {
        for i in [0, 7, 8, 31, 32, 63] {
            XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: trust, pinned: flip(fp, at: i)),
                           .cancelAuthenticationChallenge, "pin differing at hex \(i) must cancel")
        }
    }

    func testMismatchCancelsAndNeverFallsBackToDefaultHandling() {
        let other = String(repeating: "0", count: 64)
        let d = Fingerprint.disposition(method: serverTrust, trust: trust, pinned: other)
        XCTAssertEqual(d, .cancelAuthenticationChallenge)
        XCTAssertNotEqual(d, .performDefaultHandling)
    }

    func testOtherChallengesAndBadPinsAreCancelled() {
        XCTAssertEqual(Fingerprint.disposition(method: NSURLAuthenticationMethodHTTPBasic, trust: trust, pinned: fp), .cancelAuthenticationChallenge)
        XCTAssertEqual(Fingerprint.disposition(method: NSURLAuthenticationMethodClientCertificate, trust: trust, pinned: fp), .cancelAuthenticationChallenge)
        XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: nil, pinned: fp), .cancelAuthenticationChallenge)
        XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: trust, pinned: fp.uppercased()), .cancelAuthenticationChallenge)
        XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: trust, pinned: String(fp.prefix(8))), .cancelAuthenticationChallenge)
    }

    /// Only the LEAF counts: a pinned certificate further up the chain must not make another leaf trusted.
    func testPinnedCertBehindAnotherLeafIsCancelled() throws {
        let wrongLeaf = try Self.makeTrust([otherCert, pinnedCert])
        XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: wrongLeaf, pinned: fp), .cancelAuthenticationChallenge)
        let rightLeaf = try Self.makeTrust([pinnedCert, otherCert])
        XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: rightLeaf, pinned: fp), .useCredential)
    }

    /// A real chain [leaf, CA]: the leaf's pin is accepted, the CA's pin is not. This is what tells
    /// "first certificate" from "last certificate" (a chain of two self-signed certificates collapses to one).
    func testOnlyTheLeafOfARealChainIsPinned() throws {
        let (leaf, leafFP, ca, caFP) = try Self.makeChain()
        let chain = try Self.makeTrust([leaf, ca])
        XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: chain, pinned: leafFP), .useCredential)
        XCTAssertEqual(Fingerprint.disposition(method: serverTrust, trust: chain, pinned: caFP), .cancelAuthenticationChallenge,
                       "pinning the issuing CA must not trust its leaf")
    }

    // MARK: the delegate itself, with a real challenge carrying a real SecTrust

    final class TrustSpace: URLProtectionSpace, @unchecked Sendable {
        let trustValue: SecTrust?
        let method: String

        init(trust: SecTrust?, method: String) {
            trustValue = trust
            self.method = method
            super.init(host: "127.0.0.1", port: 8765, protocol: "https", realm: nil, authenticationMethod: method)
        }

        required init?(coder: NSCoder) { nil }
        override var serverTrust: SecTrust? { trustValue }
        override var authenticationMethod: String { method }
    }

    /// The challenge sender is not called by URLSession delegates that use the completion handler.
    final class UnusedSender: NSObject, URLAuthenticationChallengeSender {
        func use(_ credential: URLCredential, for challenge: URLAuthenticationChallenge) {}
        func continueWithoutCredential(for challenge: URLAuthenticationChallenge) {}
        func cancel(_ challenge: URLAuthenticationChallenge) {}
    }

    func delegateAnswer(trust: SecTrust?, method: String) -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        let challenge = URLAuthenticationChallenge(protectionSpace: TrustSpace(trust: trust, method: method), proposedCredential: nil,
                                                   previousFailureCount: 0, failureResponse: nil, error: nil, sender: UnusedSender())
        var answer: (URLSession.AuthChallengeDisposition, URLCredential?) = (.performDefaultHandling, nil)
        let delegate = PinnedTrustDelegate(pinned: fp)
        delegate.urlSession(URLSession.shared, didReceive: challenge) { answer = ($0, $1) }
        return answer
    }

    func testDelegateUsesCredentialOnlyForThePinnedLeaf() throws {
        let ok = delegateAnswer(trust: trust, method: serverTrust)
        XCTAssertEqual(ok.0, .useCredential)
        XCTAssertNotNil(ok.1)

        let mismatch = delegateAnswer(trust: try Self.makeTrust([otherCert]), method: serverTrust)
        XCTAssertEqual(mismatch.0, .cancelAuthenticationChallenge, "a mismatch must cancel, never fall back to default handling")
        XCTAssertNil(mismatch.1)

        let behind = delegateAnswer(trust: try Self.makeTrust([otherCert, pinnedCert]), method: serverTrust)
        XCTAssertEqual(behind.0, .cancelAuthenticationChallenge)

        XCTAssertEqual(delegateAnswer(trust: trust, method: NSURLAuthenticationMethodHTTPBasic).0, .cancelAuthenticationChallenge)
        XCTAssertEqual(delegateAnswer(trust: nil, method: serverTrust).0, .cancelAuthenticationChallenge)
    }
}
