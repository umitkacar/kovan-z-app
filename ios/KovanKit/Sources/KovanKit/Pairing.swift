import Foundation

/// The pairing link that `kovan-app pair` prints and shows as a QR:
/// `kovan://pair?v=1&host=H&port=P&fp=<64 hex>&code=<43 base64url>&name=<computer name>`
public struct PairingOffer: Equatable, Sendable {
    public let host: String
    public let port: Int
    /// SHA-256 of the server certificate (DER), 64 lowercase hex characters.
    public let fp: String
    /// One-time pairing code, 32 random bytes in base64url (43 characters).
    public let code: String
    public let name: String?

    public enum Invalid: Error, Equatable {
        case notALink
        case version
        case host
        case port
        case fingerprint
        case code
    }

    /// Parses and validates the scanned or opened link. Nothing is trusted that fails a check.
    public static func parse(_ text: String) throws -> PairingOffer {
        guard let parts = URLComponents(string: text.trimmingCharacters(in: .whitespacesAndNewlines)),
              parts.scheme?.lowercased() == "kovan",
              parts.host?.lowercased() == "pair" || parts.path == "pair" || parts.path == "//pair"
        else { throw Invalid.notALink }
        var q: [String: String] = [:]
        for item in parts.queryItems ?? [] {
            // A repeated key is ambiguous: refuse rather than pick one.
            guard q[item.name] == nil else { throw Invalid.notALink }
            q[item.name] = item.value ?? ""
        }
        guard q["v"] == "1" else { throw Invalid.version }
        guard let host = q["host"], validHost(host) else { throw Invalid.host }
        guard let portText = q["port"], portText.allSatisfy(\.isASCII), portText.allSatisfy(\.isNumber),
              let port = Int(portText), (1...65535).contains(port)
        else { throw Invalid.port }
        guard let fp = q["fp"], Fingerprint.isValid(fp) else { throw Invalid.fingerprint }
        guard let code = q["code"], validCode(code) else { throw Invalid.code }
        let name = q["name"].flatMap { $0.isEmpty ? nil : String($0.prefix(longestName)) }
        return PairingOffer(host: host, port: port, fp: fp, code: code, name: name)
    }

    static let longestName = 64

    /// An IPv4 or IPv6 literal, or a host name (for example a tailnet name). No ports, paths or user info.
    static func validHost(_ host: String) -> Bool {
        guard !host.isEmpty, host.count <= 253 else { return false }
        let allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-:")
        guard host.unicodeScalars.allSatisfy({ allowed.contains($0) }) else { return false }
        if host.contains(":") { return host.filter { $0 == ":" }.count >= 2 } // IPv6 literal
        return !host.hasPrefix("-") && !host.hasPrefix(".") && !host.contains("..")
    }

    /// 43 base64url characters (32 random bytes): the pairing code and the claim secret.
    static func validCode(_ code: String) -> Bool {
        let allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_")
        return code.count == 43 && code.unicodeScalars.allSatisfy { allowed.contains($0) }
    }

    /// Base URL of the server; IPv6 literals are bracketed. Always https.
    public var baseURL: URL? { serverURL(host: host, port: port) }

    /// "host:port" for display, never locale-formatted.
    public var address: String { displayAddress(host: host, port: port) }
}

/// "host:port" for display: IPv6 literals bracketed, the port as plain ASCII digits. Built as a plain
/// String so no locale can add grouping separators (a Turkish phone showed 18783 as "18.783").
func displayAddress(host: String, port: Int) -> String {
    (host.contains(":") ? "[\(host)]" : host) + ":" + String(port)
}

func serverURL(host: String, port: Int) -> URL? {
    let h = host.contains(":") ? "[\(host)]" : host
    return URL(string: "https://\(h):\(port)")
}

/// What the phone keeps after a successful pairing (stored in the Keychain as one item).
public struct Pairing: Codable, Equatable, Sendable {
    public let host: String
    public let port: Int
    public let fp: String
    public let token: String
    public let deviceID: String
    public let name: String
    /// Contract version 2: the handle of this phone's key in the Secure Enclave. Then there is no token.
    public let key: Data?
    /// Other addresses of the same computer, as it has named them. Nil from a pairing before they were learned.
    public private(set) var learned: [Address]?

    public var firstAddress: Address { Address(host: host, port: port) }

    /// The same pairing that knows these addresses.
    public func knowing(_ addresses: [Address]) -> Pairing {
        var pairing = self
        pairing.learned = addresses.filter { $0 != firstAddress }
        return pairing
    }

    /// A phone paired by version 1 watches; one with a key may also type.
    public var canType: Bool { key != nil }

    public init(offer: PairingOffer, token: String, deviceID: String, serverName: String?, key: Data? = nil) {
        self.key = key
        host = offer.host
        port = offer.port
        fp = offer.fp
        self.token = token
        self.deviceID = deviceID
        // As much as a link may bring: the computer says its name itself, and pages show it whole.
        name = serverName.flatMap { $0.isEmpty ? nil : String($0.prefix(PairingOffer.longestName)) } ?? offer.name ?? offer.host
    }

    public var baseURL: URL? { serverURL(host: host, port: port) }

    /// "host:port" for display, never locale-formatted.
    public var address: String { displayAddress(host: host, port: port) }
}
