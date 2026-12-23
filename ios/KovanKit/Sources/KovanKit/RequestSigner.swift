import CryptoKit
import Foundation

/// The key of this phone. A real one lives in the Secure Enclave: it cannot be copied, only asked to sign.
public struct PhoneKey: Sendable {
    /// X9.63, uncompressed: 65 bytes. This half goes to the computer when the phone is paired.
    public let publicKey: Data
    /// DER, as CryptoKit writes it and openssl reads it.
    let sign: @Sendable (Data) throws -> Data

    init(publicKey: Data, sign: @escaping @Sendable (Data) throws -> Data) {
        self.publicKey = publicKey
        self.sign = sign
    }

    /// A key in memory, for a Mac that runs the tests.
    init(_ key: P256.Signing.PrivateKey) {
        self.init(publicKey: key.publicKey.x963Representation) { try key.signature(for: $0).derRepresentation }
    }

    /// The key behind `stored`, or a new one when there is none. `stored` is only a handle: without this phone's
    /// Secure Enclave it opens nothing. The key works only while the phone is unlocked.
    public static func inSecureEnclave(_ stored: Data? = nil) throws -> (key: PhoneKey, stored: Data) {
        let key: SecureEnclave.P256.Signing.PrivateKey
        if let stored {
            key = try .init(dataRepresentation: stored)
        } else {
            var error: Unmanaged<CFError>?
            guard let access = SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleWhenUnlockedThisDeviceOnly, .privateKeyUsage, &error) else {
                throw error?.takeRetainedValue() ?? CocoaError(.featureUnsupported)
            }
            key = try .init(accessControl: access)
        }
        return (PhoneKey(publicKey: key.publicKey.x963Representation) { try key.signature(for: $0).derRepresentation }, key.dataRepresentation)
    }
}

/// Signs every call of contract version 2. The signature covers which computer, what, when and with which body,
/// so a copied call works neither elsewhere nor later nor twice.
public struct RequestSigner: Sendable {
    /// Nil only for the claim: the phone is not on the computer's list yet.
    let device: String?
    let fingerprint: String
    let key: PhoneKey
    var now: @Sendable () -> Date = { Date() }
    var word: @Sendable () -> Data = { Data((0..<16).map { _ in UInt8.random(in: .min ... .max) }) }

    public init(device: String?, fingerprint: String, key: PhoneKey) {
        (self.device, self.fingerprint, self.key) = (device, fingerprint, key)
    }

    static func text(fingerprint: String, method: String, path: String, query: String, time: String, word: String, body: Data) -> String {
        ["kovan-app-v2", fingerprint, method, path, query, time, word, Fingerprint.sha256Hex(body)].joined(separator: "\n")
    }

    /// Path and query are taken as they go over the wire, never decoded and written again.
    public func sign(_ request: inout URLRequest) throws {
        guard let url = request.url, let parts = URLComponents(url: url, resolvingAgainstBaseURL: true) else {
            throw KovanError.badReply("bad url")
        }
        let time = String(Int64((now().timeIntervalSince1970 * 1000).rounded(.down))), word = Self.base64url(word())
        let text = Self.text(fingerprint: fingerprint, method: request.httpMethod ?? "GET", path: parts.percentEncodedPath,
                             query: parts.percentEncodedQuery ?? "", time: time, word: word, body: request.httpBody ?? Data())
        // A file: the computer checks who sends it before it reads a single byte of it.
        if request.value(forHTTPHeaderField: Self.bodyHeader) != nil {
            request.setValue(Fingerprint.sha256Hex(request.httpBody ?? Data()), forHTTPHeaderField: Self.bodyHeader)
        }
        request.setValue(device, forHTTPHeaderField: "Kovan-Device")
        request.setValue(time, forHTTPHeaderField: "Kovan-Time")
        request.setValue(word, forHTTPHeaderField: "Kovan-Nonce")
        request.setValue(Self.base64url(try key.sign(Data(text.utf8))), forHTTPHeaderField: "Kovan-Signature")
    }

    static let bodyHeader = "Kovan-Body"

    static func base64url(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}
