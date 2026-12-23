import Foundation

/// A live terminal on the computer: one signed WebSocket on the pinned connection.
/// Binary messages are terminal bytes, both ways; text messages are the few words around them.
public final class ComputerTerminal: TerminalLink, @unchecked Sendable {
    /// How often this phone gives a sign, and how long it waits for one.
    struct Patience: Sendable {
        var ping: Duration = .seconds(5)
        var silence: Duration = .seconds(15)
    }

    public let events: AsyncStream<TerminalEvent>
    public var saysPresent: Bool { true }
    private let out: AsyncStream<TerminalEvent>.Continuation
    private let session: URLSession
    private let socket: URLSessionWebSocketTask
    private let now: @Sendable () -> Date
    private let lock = NSLock()
    private var lastSign = ContinuousClock.now
    private var isOver = false
    private var work: [Task<Void, Never>] = []

    /// The largest message the computer takes, with the eight bytes of time in front.
    static let largest = 65_536

    /// Without a size the picture is as large as her pane, and the phone moves over it.
    /// `isListed` asks the computer whether this phone is still on its list; nil when it does not answer.
    /// `deaths`: ends this terminal as lost when its way to the computer is gone, long before the silence would tell.
    convenience init(base: URL, signer: RequestSigner, agent: AgentID, size: TerminalSize? = nil, asShell: Bool = false, address: Address? = nil,
                     deaths: AsyncStream<Address>? = nil, isListed: @escaping @Sendable () async -> Bool?) throws {
        try self.init(base: base, signer: signer, agent: agent, size: size, asShell: asShell, patience: Patience(), isListed: isListed)
        guard let address, let deaths else { return }
        let farewell = Task { [weak self] in
            for await gone in deaths where gone == address { return self?.end(.lost) ?? () }
        }
        lock.withLock { if isOver { farewell.cancel() } else { work.append(farewell) } }
    }

    init(base: URL, signer: RequestSigner, agent: AgentID, size: TerminalSize?, asShell: Bool = false, patience: Patience,
         isListed: @escaping @Sendable () async -> Bool?) throws {
        now = signer.now
        let request = try Self.request(base: base, signer: signer, agent: agent, size: size, asShell: asShell)
        // Its own session: the limits of the short calls would end a terminal after some seconds.
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 60
        config.urlCache = nil
        config.httpCookieStorage = nil
        session = URLSession(configuration: config, delegate: PinnedTrustDelegate(pinned: signer.fingerprint), delegateQueue: nil)
        socket = session.webSocketTask(with: request)
        socket.maximumMessageSize = 4 << 20
        (events, out) = AsyncStream.makeStream()
        socket.resume()
        let reader = Task { [weak self, socket] in
            while let message = try? await socket.receive() {
                guard let self, self.take(message) else { return }
            }
            // A refused upgrade: iOS shows only the 401, and that can also be a clock or a computer that started again.
            // "Taken off the list" is said only when the computer says so.
            let refused = (socket.response as? HTTPURLResponse)?.statusCode == 401
            let isOff = refused ? await isListed() == false : false
            self?.end(isOff ? .revoked : .lost)
        }
        let pulse = Task { [weak self, socket] in
            while !Task.isCancelled {
                socket.sendPing { [weak self] error in if error == nil { self?.heard() } }
                try? await Task.sleep(for: patience.ping)
                guard let self, !Task.isCancelled else { return }
                // A line that dies quietly reports no error: only the missing sign tells.
                if self.silence() > patience.silence { return self.end(.lost) }
            }
        }
        lock.withLock { work = [reader, pulse] }
    }

    deinit { close() }

    static func request(base: URL, signer: RequestSigner, agent: AgentID, size: TerminalSize?, asShell: Bool = false) throws -> URLRequest {
        guard let process = agent.process else { throw KovanError.notFound }
        guard var parts = URLComponents(url: base.appendingPathComponent("v2/terminal"), resolvingAgainstBaseURL: false) else {
            throw KovanError.badReply("bad url")
        }
        parts.queryItems = [URLQueryItem(name: "pin", value: agent.pin), URLQueryItem(name: "process", value: process)]
        if let size = size.map(taken) {
            parts.queryItems?.insert(URLQueryItem(name: "columns", value: String(size.columns)), at: 0)
            parts.queryItems?.append(URLQueryItem(name: "rows", value: String(size.rows)))
        }
        // An older computer passes the word over.
        if asShell { parts.queryItems?.append(URLQueryItem(name: "shell", value: "1")) }
        parts.percentEncodedQuery = parts.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        guard let url = parts.url else { throw KovanError.badReply("bad url") }
        var request = URLRequest(url: url)
        try signer.sign(&request)
        return request
    }

    /// The nearest size the computer takes.
    static func taken(_ size: TerminalSize) -> TerminalSize {
        TerminalSize(columns: min(max(size.columns, 20), 500), rows: min(max(size.rows, 5), 300))
    }

    /// Each message says when it was typed. A line that stalls keeps what it has and delivers it later, perhaps to
    /// another question: the computer does not type what is older than two seconds.
    static func messages(_ bytes: Data, at time: Date) -> [Data] {
        var time = UInt64(max(0, (time.timeIntervalSince1970 * 1000).rounded(.down))).bigEndian
        let stamp = Data(bytes: &time, count: 8), room = largest - 8
        return stride(from: 0, to: bytes.count, by: room).map { stamp + bytes.dropFirst($0).prefix(room) }
    }

    // MARK: From the computer

    struct Word: Decodable {
        let t: String
        let why: String?
        let refusal: AgentReach.Refusal?
        let columns: Int?, rows: Int?, bytes: Int?
        let fits: Bool?, on: Bool?, shell: Bool?

        /// The size of her pane. A strange one is left out: the screen then keeps what it has.
        var size: TerminalSize? {
            guard let columns, let rows, (1...1000).contains(columns), (1...1000).contains(rows) else { return nil }
            return TerminalSize(columns: columns, rows: rows)
        }
    }

    /// False: this was the last one.
    private func take(_ message: URLSessionWebSocketTask.Message) -> Bool {
        heard()
        switch message {
        case .data(let bytes):
            if !bytes.isEmpty { out.yield(.bytes(bytes)) }
        case .string(let text):
            // A word this app does not know is no reason to stop.
            guard let word = try? JSONDecoder().decode(Word.self, from: Data(text.utf8)) else { return true }
            switch word.t {
            case "open", "pane":
                if word.t == "open" { out.yield(.opened) }
                if word.t == "open", word.shell == true { out.yield(.shell) }
                if let size = word.size { out.yield(.size(size)) }
                if word.t == "open", word.fits == true { out.yield(.fit(.possible)) }
            case "fitted":
                guard let on = word.on else { break }
                out.yield(.fit(on ? .on : .off(word.why.map { TerminalFit.Why(rawValue: $0) ?? .refused })))
            case "present":
                if let bytes = word.bytes, bytes >= 0 { out.yield(.present(bytes: bytes)) }
            case "end":
                end(Self.reason(word))
                return false
            default: break
            }
        @unknown default: break
        }
        return true
    }

    static func reason(_ word: Word) -> TerminalEnd {
        switch word.why {
        case "agent_ended": return .agentEnded
        case "changed": return .paneChanged
        case "revoked": return .revoked
        case "refused": return .refused(word.refusal ?? .unknown)
        case let why: return .other(Display.clean(String((why ?? "").prefix(60))))
        }
    }

    private func heard() { lock.withLock { lastSign = .now } }
    private func silence() -> Duration { lock.withLock { lastSign.duration(to: .now) } }

    private func end(_ reason: TerminalEnd) {
        guard finish() else { return }
        out.yield(.ended(reason))
        out.finish()
    }

    /// True for the first caller only.
    private func finish() -> Bool {
        let (first, tasks) = lock.withLock { () -> (Bool, [Task<Void, Never>]) in
            defer { isOver = true; work = [] }
            return (!isOver, work)
        }
        guard first else { return false }
        tasks.forEach { $0.cancel() }
        socket.cancel(with: .normalClosure, reason: nil)
        session.finishTasksAndInvalidate()
        return true
    }

    // MARK: To the computer

    public func type(_ bytes: Data) async { await type(bytes, at: Date()) }

    public func type(_ bytes: Data, at pressed: Date) async {
        // The age is the phone's own measure, the time is the computer's: a wrong clock makes no key old or young.
        for message in Self.messages(bytes, at: now() - max(0, Date().timeIntervalSince(pressed))) {
            guard (try? await socket.send(.data(message))) != nil else { return }
        }
    }

    public func resize(_ size: TerminalSize) async {
        let size = Self.taken(size)
        await say(["t": "size", "columns": size.columns, "rows": size.rows])
    }
    public func fit(_ size: TerminalSize?) async {
        guard let size else { return await say(["t": "fit"]) }
        await say(["t": "fit", "columns": min(max(size.columns, 40), 300), "rows": min(max(size.rows, 10), 200)])
    }
    public func show(_ visible: Bool) async { await say(["t": "seen", "seen": visible]) }
    public func drawn(_ total: Int) async { await say(["t": "drawn", "bytes": total]) }

    private func say(_ word: [String: Any]) async {
        guard let data = try? JSONSerialization.data(withJSONObject: word, options: [.sortedKeys]) else { return }
        try? await socket.send(.string(String(decoding: data, as: UTF8.self)))
    }

    public func close() {
        if finish() { out.finish() }
    }
}
