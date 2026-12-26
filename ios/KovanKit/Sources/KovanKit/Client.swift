import Foundation

public enum KovanError: Error, Equatable {
    /// No answer (TLS refused, pin mismatch, timeout, lost connection). Never retried by pairing.
    case unreachable(String)
    /// The request never left the phone: no network path yet (iOS refuses local network access while its
    /// permission prompt is open, the Wi-Fi is off, the host does not resolve or refuses the connection).
    case networkRefused(String)
    /// 401: the token is missing, wrong or revoked.
    case unauthorized
    /// 403 on pairing: the secret is wrong or already used.
    case pairingRefused
    case notFound
    case server(Int, String)
    case badReply(String)

    /// No answer came at all: another way to the computer may help.
    var isAboutTheLine: Bool {
        switch self {
        case .unreachable, .networkRefused: return true
        default: return false
        }
    }
}

/// Read-only client for `kovan-app serve` (docs/server-api.md). Every request is pinned to the paired
/// certificate, and redirects are refused.
public final class KovanClient: @unchecked Sendable {
    let base: URL
    let token: String?
    let session: URLSession

    public init(base: URL, fingerprint: String, token: String?, timeout: TimeInterval = 6, lines: Int = 4) {
        self.base = base
        self.token = token
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = timeout
        config.timeoutIntervalForResource = timeout * 2
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.urlCache = nil
        // An iPhone has four by itself, and four readings on a bad net take them all.
        config.httpMaximumConnectionsPerHost = lines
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

    static func claimBody(code: String, deviceName: String, key: PhoneKey? = nil) throws -> Data {
        var body = ["code": code, "device_name": String(deviceName.prefix(64))]
        body["key"] = key.map { RequestSigner.base64url($0.publicKey) }
        return try JSONSerialization.data(withJSONObject: body, options: [.sortedKeys])
    }

    static func pollBody(code: String, claim: String) throws -> Data {
        try JSONSerialization.data(withJSONObject: ["code": code, "claim": claim], options: [.sortedKeys])
    }

    public struct PairReply: Decodable, Sendable {
        public let version: Int
        /// Version 1 only.
        public let token: String?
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
    ///
    /// On a fresh install the first request to a LAN address fails at once while iOS shows its Local Network
    /// prompt. So while the network is refused (and only then) the same offer is retried every `every`, for at
    /// most `networkWait`; `onNetworkWait` is called once when the first refusal happens. A certificate or TLS
    /// failure is never retried. Cancelling the task stops the wait.
    public static func claim(
        offer: PairingOffer,
        deviceName: String,
        key: PhoneKey? = nil,
        networkWait: Duration = .seconds(60),
        every: Duration = .seconds(1),
        onNetworkWait: @Sendable () async -> Void = {}
    ) async throws -> Claim {
        let clock = ContinuousClock()
        let end = clock.now.advanced(by: networkWait)
        var told = false
        while true {
            do {
                return try await claimOnce(offer: offer, deviceName: deviceName, key: key)
            } catch let error as KovanError where shouldRetryClaim(after: error) {
                guard clock.now.advanced(by: every) < end else { throw error }
                if !told {
                    told = true
                    await onNetworkWait()
                }
                try await Task.sleep(for: every)
            }
        }
    }

    /// The retry decision: only a request that never left the phone is sent again.
    public static func shouldRetryClaim(after error: KovanError) -> Bool {
        if case .networkRefused = error { return true }
        return false
    }

    /// URL error codes that guarantee the request was not delivered, so resending the claim cannot claim twice.
    /// Not here on purpose: cancelled (a pin mismatch cancels the challenge), every TLS and certificate code,
    /// timedOut and networkConnectionLost (the server may have received the claim).
    static let networkRefusalCodes: Set<URLError.Code> = [
        .notConnectedToInternet, .cannotConnectToHost, .cannotFindHost, .dnsLookupFailed,
        .dataNotAllowed, .internationalRoamingOff,
    ]

    static func transportError(_ error: Error) -> KovanError {
        let ns = error as NSError
        if ns.domain == NSURLErrorDomain, networkRefusalCodes.contains(URLError.Code(rawValue: ns.code)) {
            return .networkRefused(ns.localizedDescription)
        }
        return .unreachable(ns.localizedDescription)
    }

    static func claimOnce(offer: PairingOffer, deviceName: String, key: PhoneKey? = nil) async throws -> Claim {
        let body = try claimBody(code: offer.code, deviceName: deviceName, key: key)
        let (status, data) = try await pairRequest(offer: offer, body: body, version: key == nil ? 1 : 2, key: key)
        guard status == 202, let reply = try? JSONDecoder().decode(ClaimReply.self, from: data),
              reply.version == (key == nil ? 1 : 2), reply.status == "waiting", let claim = reply.claim, PairingOffer.validCode(claim),
              let confirm = reply.confirmCode, validConfirmCode(confirm)
        else { throw KovanError.badReply("claim reply") }
        return Claim(secret: claim, confirmCode: confirm)
    }

    /// Step 2, repeated: has the person at the Mac answered?
    /// `key` is the handle of the phone's key when the claim was made with it (version 2).
    public static func poll(offer: PairingOffer, claim: String, key: Data? = nil) async throws -> PairStep {
        let version = key == nil ? 1 : 2
        let (status, data) = try await pairRequest(offer: offer, body: try pollBody(code: offer.code, claim: claim), version: version)
        if status == 202 {
            guard let reply = try? JSONDecoder().decode(ClaimReply.self, from: data), reply.version == version, reply.status == "waiting"
            else { throw KovanError.badReply("waiting reply") }
            return .waiting
        }
        guard status == 200, let reply = try? JSONDecoder().decode(PairReply.self, from: data) else {
            throw KovanError.badReply("pair reply")
        }
        guard reply.version == version else { throw KovanError.badReply("pair reply version \(reply.version)") }
        guard key != nil || reply.token?.isEmpty == false else { throw KovanError.badReply("empty token") }
        return .paired(Pairing(offer: offer, token: key == nil ? reply.token ?? "" : "", deviceID: reply.deviceID, serverName: reply.serverName, key: key))
    }

    /// The whole exchange: claim, then poll every `every` until the Mac answers or `limit` passes.
    /// `waiting` is called once, after the claim, with the code to show next to "Confirm on your computer".
    /// With a `key` it pairs by version 2; a computer that does not know it yet is paired by version 1, unless `goesBack` is false.
    /// While it waits for the person, a missing network is waited out, and a broken line is tried `patience` times more.
    public static func pair(
        offer: PairingOffer,
        deviceName: String,
        key: (key: PhoneKey, stored: Data)? = nil,
        every: Duration = .seconds(1),
        limit: Duration = .seconds(300),
        networkWait: Duration = .seconds(60),
        goesBack: Bool = true,
        onNetworkWait: @Sendable () async -> Void = {},
        waiting: @Sendable (Claim) async -> Void = { _ in }
    ) async throws -> Pairing {
        var key = key
        let claimed: Claim
        do {
            claimed = try await claim(offer: offer, deviceName: deviceName, key: key?.key, networkWait: networkWait, onNetworkWait: onNetworkWait)
        } catch KovanError.notFound where key != nil && goesBack {
            // The certificate was the paired one, so this is really an older KOVAN. The code is not used up.
            key = nil
            claimed = try await claim(offer: offer, deviceName: deviceName, networkWait: networkWait, onNetworkWait: onNetworkWait)
        }
        await waiting(claimed)
        let claim = claimed.secret
        let clock = ContinuousClock()
        let end = clock.now.advanced(by: limit)
        // On the way to the computer the phone changes its network or goes dark. Asking again is harmless: the claim is
        // this phone's own, and an answer that was lost turns the next one into a refusal, never into a second phone.
        var outcome = KovanError.pairingRefused, lost = 0
        while clock.now < end {
            try Task.checkCancellation()
            do {
                if case .paired(let pairing) = try await poll(offer: offer, claim: claim, key: key?.stored) { return pairing }
                (outcome, lost) = (.pairingRefused, 0)
            } catch let error as KovanError where error.isAboutTheLine {
                outcome = error
                // Without a network the question never left the phone. A line that breaks, or another certificate, ends it soon.
                if case .unreachable = error { lost += 1 }
                if lost > patience { throw error }
            }
            try await Task.sleep(for: every)
        }
        throw outcome
    }

    static let patience = 3

    static func pairRequest(offer: PairingOffer, body: Data, version: Int = 1, key: PhoneKey? = nil) async throws -> (Int, Data) {
        guard let base = offer.baseURL else { throw KovanError.badReply("bad address") }
        let client = KovanClient(base: base, fingerprint: offer.fp, token: nil)
        var request = URLRequest(url: base.appendingPathComponent("v\(version)/pair"))
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = body
        if let key { try RequestSigner(device: nil, fingerprint: offer.fp, key: key).sign(&request) }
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

    /// The pane as a live picture. Answers when it is another one than `since`, or after about a second and a half.
    public func screen(session: String, pane: String, since: String?, history: Int?) async throws -> Envelope<PaneScreen> {
        var query = [URLQueryItem(name: "session", value: session), URLQueryItem(name: "pane", value: pane)]
        if let since { query += [URLQueryItem(name: "since", value: since), URLQueryItem(name: "wait", value: "1500")] }
        if let history { query.append(URLQueryItem(name: "history", value: String(history))) }
        return try await get("v1/screen", query: query)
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
        let (status, data) = try await answer(to: request)
        switch status {
        case 200, 202:
            return (status, data)
        case 401:
            throw KovanError.unauthorized
        case 403 where pairing:
            throw KovanError.pairingRefused
        case 404:
            throw KovanError.notFound
        default:
            let env = try? JSONDecoder().decode(ErrorEnvelope.self, from: data)
            let text = [env?.error, env?.detail].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ": ")
            throw KovanError.server(status, Display.clean(String(text.prefix(200))))
        }
    }

    /// The answer as it came, whatever its status.
    func answer(to request: URLRequest) async throws -> (Int, Data) {
        do {
            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse else { throw KovanError.badReply("not http") }
            return (http.statusCode, data)
        } catch let error as KovanError {
            throw error
        } catch {
            throw KovanClient.transportError(error)
        }
    }
}

extension KovanClient {
    /// Sessions and Inbox read side by side, each result kept on its own: a slow or failed session list never
    /// hides an Inbox that arrived (and the other way round).
    public func readSessionsAndInbox() async -> (sessions: Result<Envelope<[SessionGroup]>, KovanError>,
                                                inbox: Result<Envelope<InboxReport>, KovanError>) {
        async let s = Self.capture { try await self.sessions() }
        async let i = Self.capture { try await self.inbox() }
        return await (s, i)
    }

    static func capture<T>(_ read: () async throws -> T) async -> Result<T, KovanError> {
        do {
            return .success(try await read())
        } catch let e as KovanError {
            return .failure(e)
        } catch {
            return .failure(.unreachable(error.localizedDescription))
        }
    }

    /// A new pairing can reuse the address. Check object identity and publish on the same actor turn.
    @MainActor public func applyRead(ifCurrent current: KovanClient?, _ apply: () -> Void) {
        guard current === self, !Task.isCancelled else { return }
        apply()
    }
}
