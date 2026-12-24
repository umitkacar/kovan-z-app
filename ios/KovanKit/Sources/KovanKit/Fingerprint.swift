import CryptoKit
import Foundation
import Security

public enum Fingerprint {
    public static func isValid(_ fp: String) -> Bool {
        fp.count == 64 && fp.unicodeScalars.allSatisfy { ("0"..."9").contains($0) || ("a"..."f").contains($0) }
    }

    /// The beginning in groups of four, to hold it beside what the computer shows. A help, and no proof.
    public static func beginning(_ fp: String) -> String {
        let signs = Array(fp.prefix(16))
        return stride(from: 0, to: signs.count, by: 4).map { String(signs[$0..<min($0 + 4, signs.count)]) }.joined(separator: " ")
    }

    public static func sha256Hex(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// Constant-time comparison of two hex strings of equal length.
    static func equal(_ a: String, _ b: String) -> Bool {
        let x = Array(a.utf8), y = Array(b.utf8)
        guard x.count == y.count else { return false }
        var diff: UInt8 = 0
        for i in 0..<x.count { diff |= x[i] ^ y[i] }
        return diff == 0
    }

    /// What to answer a TLS challenge: `.useCredential` only for a server-trust challenge whose leaf
    /// certificate matches the pin; everything else is `.cancelAuthenticationChallenge`, never the
    /// system's default handling (which would let a CA-trusted certificate bypass the pin).
    public static func disposition(method: String, trust: SecTrust?, pinned: String) -> URLSession.AuthChallengeDisposition {
        guard method == NSURLAuthenticationMethodServerTrust, let trust, leafMatches(trust, pinned: pinned) else {
            return .cancelAuthenticationChallenge
        }
        return .useCredential
    }

    /// The pin decision: trust only when the leaf certificate's DER hashes to `pinned`.
    /// No CA evaluation, no fallback: an empty chain or any mismatch is a refusal.
    public static func leafMatches(_ trust: SecTrust, pinned: String) -> Bool {
        guard isValid(pinned),
              let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate],
              let leaf = chain.first
        else { return false }
        let der = SecCertificateCopyData(leaf) as Data
        return equal(sha256Hex(der), pinned)
    }
}

/// URLSession delegate that pins the server certificate and refuses redirects.
/// Every other challenge is refused.
public final class PinnedTrustDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    let pinned: String

    public init(pinned: String) {
        self.pinned = pinned
    }

    public func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        let space = challenge.protectionSpace
        let decision = Fingerprint.disposition(method: space.authenticationMethod, trust: space.serverTrust, pinned: pinned)
        if decision == .useCredential, let trust = space.serverTrust {
            completionHandler(.useCredential, URLCredential(trust: trust))
        } else {
            completionHandler(.cancelAuthenticationChallenge, nil)
        }
    }

    /// A redirect could carry the bearer token to another path or host: never follow one.
    public func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}
