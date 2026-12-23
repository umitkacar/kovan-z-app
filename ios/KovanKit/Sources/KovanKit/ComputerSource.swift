import Foundation

/// The agents of a paired computer over contract version 2: every call signed by the key of this phone.
public struct ComputerSource: AgentSource {
    private let ways: Ways
    private let client: KovanClient
    private let signer: RequestSigner
    private let clock: Clock

    /// How far the computer's clock is ahead of the phone's. A phone whose clock is wrong still signs a time the
    /// computer takes, and nobody has to repair a clock.
    private final class Clock: @unchecked Sendable {
        private let lock = NSLock()
        private var ahead: TimeInterval = 0
        private let phone: @Sendable () -> Date
        init(phone: @escaping @Sendable () -> Date) { self.phone = phone }
        var now: Date { phone() + lock.withLock { ahead } }
        func set(computer: Date) { lock.withLock { ahead = computer.timeIntervalSince(phone()) } }
    }

    /// Nil when the pairing is one of version 1, or its key is not in this phone.
    public init?(pairing: Pairing) {
        guard let stored = pairing.key, let key = try? PhoneKey.inSecureEnclave(stored).key else { return nil }
        self.init(first: pairing.firstAddress, learned: pairing.learned ?? [], fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        let ways = ways
        Task { await ways.watch() }
    }

    init(first: Address, learned: [Address] = [], fingerprint: String, device: String, key: PhoneKey, accepts: @escaping @Sendable (Address) -> Bool = \.canBeLearned,
         phone: @escaping @Sendable () -> Date = { Date() }) {
        ways = Ways(first: first, learned: learned, accepts: accepts) { address, patience in
            // Unsigned on purpose: any answer on the pinned certificate is the computer, and nothing is told to whoever
            // else stands at this address.
            guard let url = address.url?.appendingPathComponent("v1/health") else { return false }
            let seconds = Double(patience.components.seconds) + Double(patience.components.attoseconds) / 1e18
            let client = KovanClient(base: url, fingerprint: fingerprint, token: nil, timeout: seconds)
            return (try? await client.answer(to: URLRequest(url: url))) != nil
        }
        // `say` looks at the screen before and after it types: more patience than a reading needs.
        client = KovanClient(base: URL(fileURLWithPath: "/"), fingerprint: fingerprint, token: nil, timeout: 10) // every call brings its address
        let clock = Clock(phone: phone)
        var signer = RequestSigner(device: device, fingerprint: fingerprint, key: key)
        signer.now = { clock.now }
        (self.clock, self.signer) = (clock, signer)
    }

    // MARK: AgentSource

    private struct Agents: Decodable {
        let sessions: [SessionGroup]
        let inbox: InboxReport?
        enum CodingKeys: CodingKey { case sessions, inbox }
        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            sessions = try c.decode([SessionGroup].self, forKey: .sessions)
            inbox = try? c.decodeIfPresent(InboxReport.self, forKey: .inbox) // a damaged inbox never hides the agents
        }
    }

    public func read() async throws -> AgentReading {
        let envelope: Envelope<Agents> = try envelope(of: try await call("v2/agents"))
        if let addresses = envelope.addresses { await ways.learn(addresses) }
        let agents = envelope.data
        return AgentReading(sessions: agents.sessions, inbox: agents.inbox)
    }

    public func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage {
        guard let process = agent.process else { throw TalkError.noTalk }
        var query = [URLQueryItem(name: "pin", value: agent.pin), URLQueryItem(name: "process", value: process)]
        switch part {
        case .latest: break
        case .newer(let cursor): query.insert(URLQueryItem(name: "after", value: cursor), at: 0)
        case .older(let item): query.insert(URLQueryItem(name: "before", value: item), at: 0)
        }
        let answer = try await call("v2/talk", query: query)
        switch (answer.status, answer.refusal?.error) {
        case (409, "changed"): throw TalkError.changed
        case (409, _), (404, _): throw TalkError.noTalk
        default: return try data(of: answer)
        }
    }

    private struct Said: Decodable {
        let version: Int
        let result: String
    }

    public func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult {
        guard let process = agent.process else { return .notReady(.unknown) }
        let message = ["id": id.uuidString, "pin": agent.pin, "process": process, "text": text]
        guard let body = try? JSONSerialization.data(withJSONObject: message, options: [.sortedKeys, .withoutEscapingSlashes]),
              let answer = try? await call("v2/say", body: body) else { return .noAnswer }
        return Self.result(answer)
    }

    /// Only an answer that says so means "nothing was typed". Whatever this app does not understand is `.noAnswer`:
    /// the same id again is safe, a new one is not.
    static func result(_ answer: Answer) -> SayResult {
        switch (answer.status, answer.refusal?.error) {
        case (200, _):
            guard let said = try? JSONDecoder().decode(Said.self, from: answer.body), said.version == 2 else { return .noAnswer }
            return said.result == "sent" ? .sent : .uncertain
        case (409, "agent_ended"): return .agentEnded
        case (409, "changed"): return .changed
        case (409, "not_ready"): return .notReady(answer.refusal?.why.flatMap(SayResult.Why.init) ?? .unknown)
        case (409, "refused"): return .notReady(.unknown)
        case (400, "bad_text"): return .badText
        case (401, "clock"): return .clock
        case (401, "unauthorized"): return .notReady(.unknown) // the next reading says that this phone was taken off
        default: return .noAnswer
        }
    }

    private struct Choice: Encodable {
        let hash: String, id: String, n: Int, pin: String, process: String
    }

    public func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult {
        guard let process = agent.process else { return .notPossible }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        guard let body = try? encoder.encode(Choice(hash: hash, id: id.uuidString, n: n, pin: agent.pin, process: process)),
              let answer = try? await call("v2/answer", body: body) else { return .noAnswer }
        return Self.answered(answer)
    }

    /// As with `result`: whatever this app does not understand is `.noAnswer`, never "nothing was sent".
    static func answered(_ answer: Answer) -> AnswerResult {
        switch (answer.status, answer.refusal?.error) {
        case (200, _):
            guard let said = try? JSONDecoder().decode(Said.self, from: answer.body), said.version == 2 else { return .noAnswer }
            return said.result == "sent" ? .sent : .uncertain
        case (409, "question_changed"): return answer.refusal?.by == "desk" ? .answeredThere : .questionChanged
        case (409, "agent_ended"): return .agentEnded
        case (409, "changed"): return .changed
        case (409, "refused"), (400, "bad_request"), (404, _), (401, "unauthorized"): return .notPossible
        case (401, "clock"): return .clock
        default: return .noAnswer
        }
    }

    /// The picture has the size of her pane, so nothing on the computer moves and the phone moves over it.
    public func terminal(of agent: AgentID, size: TerminalSize) async throws -> any TerminalLink {
        let address = await ways.current, deaths = await ways.deaths()
        guard let base = address.url else { throw KovanError.badReply("bad address") }
        return try ComputerTerminal(base: base, signer: signer, agent: agent, address: address, deaths: deaths) {
            // One short call: it also repairs the clock, so the next terminal opens.
            guard let answer = try? await call("v2/agents") else { return nil }
            return answer.status == 200 ? true : answer.refusal?.error == "unauthorized" ? false : nil
        }
    }

    // MARK: One call

    struct Refusal: Decodable {
        let error: String?
        let why: String?
        let by: String?
        let nowMS: Double?
        enum CodingKeys: String, CodingKey { case error, why, by, nowMS = "now_ms" }
    }

    struct Answer {
        let status: Int
        let body: Data
        var refusal: Refusal? { status == 200 ? nil : try? JSONDecoder().decode(Refusal.self, from: body) }
    }

    /// Every address this computer is known by, for the pairing, and the one that is used now.
    public var addresses: [Address] { get async { await ways.addresses } }
    public var address: Address { get async { await ways.current } }

    private func call(_ path: String, query: [URLQueryItem] = [], body: Data? = nil) async throws -> Answer {
        let answer = try await reached(path, query, body)
        guard answer.status == 401, let refusal = answer.refusal else { return answer }
        // Both mean that the call was not carried out. A new signature is all it needs, and one is enough.
        switch refusal.error {
        case "clock":
            guard let ms = refusal.nowMS, ms.isFinite, ms > 0 else { return answer }
            clock.set(computer: Date(timeIntervalSince1970: ms / 1000))
        case "repeated": break
        default: return answer
        }
        return try await reached(path, query, body)
    }

    /// Over the way that is used now, and once more when that is dead and another one is found. A second call does no
    /// harm: a reading changes nothing, and a message or an answer carries an id that counts only once.
    private func reached(_ path: String, _ query: [URLQueryItem], _ body: Data?) async throws -> Answer {
        let address = await ways.current
        do {
            return try await onWay(address, path, query, body)
        } catch let error as KovanError {
            guard error.isAboutTheLine, let next = await ways.find(), next != address else { throw error }
            return try await once(next, path, query, body)
        }
    }

    /// A call that has no answer after this time lets the phone look for another way, while it goes on waiting.
    static let doubt = Duration.seconds(1)

    /// Does not wait for an answer on a way that has died meanwhile: a dead address reports no error, it is only silent.
    private func onWay(_ address: Address, _ path: String, _ query: [URLQueryItem], _ body: Data?) async throws -> Answer {
        let deaths = await ways.deaths()
        return try await withThrowingTaskGroup(of: Answer?.self) { group in
            group.addTask { try await once(address, path, query, body) }
            group.addTask {
                for await gone in deaths where gone == address { throw KovanError.unreachable("another way") }
                return nil
            }
            group.addTask {
                try await Task.sleep(for: Self.doubt)
                // On its own: whoever has an answer meanwhile does not wait for the end of the search.
                Task { await ways.findAnother() }
                return nil
            }
            defer { group.cancelAll() }
            while let answer = try await group.next() { if let answer { return answer } }
            throw KovanError.unreachable("no answer")
        }
    }

    private func once(_ address: Address, _ path: String, _ query: [URLQueryItem], _ body: Data?) async throws -> Answer {
        guard let base = address.url else { throw KovanError.badReply("bad address") }
        guard var parts = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false) else {
            throw KovanError.badReply("bad url")
        }
        if !query.isEmpty { parts.queryItems = query }
        parts.percentEncodedQuery = parts.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        guard let url = parts.url else { throw KovanError.badReply("bad url") }
        var request = URLRequest(url: url)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            request.httpMethod = "POST"
            request.httpBody = body
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        try signer.sign(&request)
        let (status, data) = try await client.answer(to: request)
        return Answer(status: status, body: data)
    }

    private func data<T: Decodable>(of answer: Answer) throws -> T { try envelope(of: answer).data }

    private func envelope<T: Decodable>(of answer: Answer) throws -> Envelope<T> {
        switch answer.status {
        case 200: break
        case 401 where answer.refusal?.error != "clock" && answer.refusal?.error != "repeated": throw KovanError.unauthorized
        case 404: throw KovanError.notFound
        default: throw KovanError.server(answer.status, Display.clean(String((answer.refusal?.error ?? "").prefix(200))))
        }
        guard let envelope = try? JSONDecoder().decode(Envelope<T>.self, from: answer.body), envelope.version == 2 else {
            throw KovanError.badReply(String(describing: T.self))
        }
        return envelope
    }
}
