import Foundation

public enum KovanError: Error, Equatable {
    /// No answer (network, TLS refused, pin mismatch, timeout).
    case unreachable(String)
    /// 401: the token is missing, wrong or revoked.
    case unauthorized
    /// 403 on pairing: the secret is wrong or already used.
    case pairingRefused
    case notFound
    case server(Int, String)
    case badReply(String)
}

/// Read-only client for `kovan-app serve` (docs/server-api.md). Every request is pinned to the paired
/// certificate, and redirects are refused.
public final class KovanClient: @unchecked Sendable {
    let base: URL
    let token: String?
    let session: URLSession

    public init(base: URL, fingerprint: String, token: String?, timeout: TimeInterval = 6) {
        self.base = base
        self.token = token
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = timeout
        config.timeoutIntervalForResource = timeout * 2
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.urlCache = nil
        config.httpCookieStorage = nil
        session = URLSession(configuration: config, delegate: PinnedTrustDelegate(pinned: fingerprint), delegateQueue: nil)
    }

    public convenience init?(pairing: Pairing) {
        guard let base = pairing.baseURL else { return nil }
        self.init(base: base, fingerprint: pairing.fp, token: pairing.token)
    }

    deinit { session.invalidateAndCancel() }

    // MARK: pairing
    //
    // Three steps (docs/server-api.md): POST {code, device_name} -> 202 {claim}; then POST {code, claim}
    // every second -> 202 while the person at the Mac decides, 200 {token} after "y", 403 when denied,
    // expired or claimed by another phone. No token exists before the person says yes.

    public enum PairStep: Equatable, Sendable {
        case waiting
        case paired(Pairing)
    }

    struct ClaimReply: Decodable {
        let version: Int
        let status: String
        let claim: String?
        let confirmCode: String?

        enum CodingKeys: String, CodingKey {
            case version, status, claim
            case confirmCode = "confirm_code"
        }
    }

    /// What step 1 returns: the claim secret and the 6-digit code the Mac also shows.
    public struct Claim: Equatable, Sendable {
        public let secret: String
        public let confirmCode: String

        /// "482913" -> "482 913"
        public var displayCode: String { "\(confirmCode.prefix(3)) \(confirmCode.suffix(3))" }
    }

    static func validConfirmCode(_ code: String) -> Bool {
        code.count == 6 && code.unicodeScalars.allSatisfy { ("0"..."9").contains($0) }
    }

    static func claimBody(code: String, deviceName: String) throws -> Data {
        try JSONSerialization.data(withJSONObject: ["code": code, "device_name": String(deviceName.prefix(64))], options: [.sortedKeys])
    }

    static func pollBody(code: String, claim: String) throws -> Data {
        try JSONSerialization.data(withJSONObject: ["code": code, "claim": claim], options: [.sortedKeys])
    }

    public struct PairReply: Decodable, Sendable {
        public let version: Int
        public let token: String
        public let deviceID: String
        public let serverName: String?
        enum CodingKeys: String, CodingKey {
            case version, token
            case deviceID = "device_id"
            case serverName = "server_name"
        }
    }

    /// Step 1: claim the code for this phone. Returns the claim secret to poll with and the 6-digit code
    /// the person compares with the one the Mac prints before it asks y/N.
    public static func claim(offer: PairingOffer, deviceName: String) async throws -> Claim {
        let (status, data) = try await pairRequest(offer: offer, body: try claimBody(code: offer.code, deviceName: deviceName))
        guard status == 202, let reply = try? JSONDecoder().decode(ClaimReply.self, from: data),
              reply.version == 1, reply.status == "waiting", let claim = reply.claim, PairingOffer.validCode(claim),
              let confirm = reply.confirmCode, validConfirmCode(confirm)
        else { throw KovanError.badReply("claim reply") }
        return Claim(secret: claim, confirmCode: confirm)
    }

    /// Step 2, repeated: has the person at the Mac answered?
    public static func poll(offer: PairingOffer, claim: String) async throws -> PairStep {
        let (status, data) = try await pairRequest(offer: offer, body: try pollBody(code: offer.code, claim: claim))
        if status == 202 {
            guard let reply = try? JSONDecoder().decode(ClaimReply.self, from: data), reply.version == 1, reply.status == "waiting"
            else { throw KovanError.badReply("waiting reply") }
            return .waiting
        }
        guard status == 200, let reply = try? JSONDecoder().decode(PairReply.self, from: data) else {
            throw KovanError.badReply("pair reply")
        }
        guard reply.version == 1 else { throw KovanError.badReply("pair reply version \(reply.version)") }
        guard !reply.token.isEmpty else { throw KovanError.badReply("empty token") }
        return .paired(Pairing(offer: offer, token: reply.token, deviceID: reply.deviceID, serverName: reply.serverName))
    }

    /// The whole exchange: claim, then poll every `every` until the Mac answers or `limit` passes.
    /// `waiting` is called once, after the claim, with the code to show next to "Confirm on your Mac".
    public static func pair(
        offer: PairingOffer,
        deviceName: String,
        every: Duration = .seconds(1),
        limit: Duration = .seconds(300),
        waiting: @Sendable (Claim) async -> Void = { _ in }
    ) async throws -> Pairing {
        let claimed = try await claim(offer: offer, deviceName: deviceName)
        await waiting(claimed)
        let claim = claimed.secret
        let clock = ContinuousClock()
        let end = clock.now.advanced(by: limit)
        while clock.now < end {
            try Task.checkCancellation()
            if case .paired(let pairing) = try await poll(offer: offer, claim: claim) { return pairing }
            try await Task.sleep(for: every)
        }
        throw KovanError.pairingRefused
    }

    static func pairRequest(offer: PairingOffer, body: Data) async throws -> (Int, Data) {
        guard let base = offer.baseURL else { throw KovanError.badReply("bad address") }
        let client = KovanClient(base: base, fingerprint: offer.fp, token: nil)
        var request = URLRequest(url: base.appendingPathComponent("v1/pair"))
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = body
        return try await client.exchange(request, pairing: true)
    }

    // MARK: reads

    public func health() async throws -> Envelope<Health> { try await get("v1/health") }
    public func sessions() async throws -> Envelope<[SessionGroup]> { try await get("v1/sessions") }
    public func inbox() async throws -> Envelope<InboxReport> { try await get("v1/inbox") }
    public func projects() async throws -> Envelope<[String]> { try await get("v1/projects") }

    public func flow(project: String) async throws -> Envelope<FlowReport> {
        try await get("v1/flow", query: [URLQueryItem(name: "project", value: project)])
    }

    public func preview(session: String, pane: String, lines: Int = 40) async throws -> Envelope<PanePreview> {
        try await get("v1/preview", query: [
            URLQueryItem(name: "session", value: session),
            URLQueryItem(name: "pane", value: pane),
            URLQueryItem(name: "lines", value: String(max(1, min(lines, 500)))),
        ])
    }

    // MARK: transport

    func get<T: Decodable>(_ path: String, query: [URLQueryItem] = []) async throws -> Envelope<T> {
        guard var parts = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false) else {
            throw KovanError.badReply("bad url")
        }
        if !query.isEmpty { parts.queryItems = query }
        // URLComponents leaves "%" in "%3" alone only when it is already encoded; encode it explicitly.
        parts.percentEncodedQuery = parts.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        guard let url = parts.url else { throw KovanError.badReply("bad url") }
        let data = try await send(URLRequest(url: url), pairing: false)
        do {
            let env = try JSONDecoder().decode(Envelope<T>.self, from: data)
            guard env.version == 1 else { throw KovanError.badReply("envelope version \(env.version)") }
            return env
        } catch let e as KovanError {
            throw e
        } catch {
            throw KovanError.badReply(String(describing: T.self))
        }
    }

    func send(_ original: URLRequest, pairing: Bool) async throws -> Data {
        let (status, data) = try await exchange(original, pairing: pairing)
        guard status == 200 else { throw KovanError.badReply("status \(status)") }
        return data
    }

    /// Sends one request and returns 2xx replies with their status; every other status becomes an error.
    func exchange(_ original: URLRequest, pairing: Bool) async throws -> (Int, Data) {
        var request = original
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch {
            throw KovanError.unreachable((error as NSError).localizedDescription)
        }
        guard let http = response as? HTTPURLResponse else { throw KovanError.badReply("not http") }
        switch http.statusCode {
        case 200, 202:
            return (http.statusCode, data)
        case 401:
            throw KovanError.unauthorized
        case 403 where pairing:
            throw KovanError.pairingRefused
        case 404:
            throw KovanError.notFound
        default:
            let env = try? JSONDecoder().decode(ErrorEnvelope.self, from: data)
            let text = [env?.error, env?.detail].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ": ")
            throw KovanError.server(http.statusCode, Display.clean(String(text.prefix(200))))
        }
    }
}

extension KovanClient {
    /// A new pairing can reuse the address. Check object identity and publish on the same actor turn.
    @MainActor public func applyRead(ifCurrent current: KovanClient?, _ apply: () -> Void) {
        guard current === self, !Task.isCancelled else { return }
        apply()
    }
}
