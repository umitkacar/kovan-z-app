import Foundation

/// The agents of a paired computer over contract version 2: every call signed by the key of this phone.
public struct ComputerSource: AgentSource {
    public let computer: String
    public let device: String
    let ways: Ways
    private let client: KovanClient
    /// A file over a slow line takes longer than a word.
    private let carrier: KovanClient
    /// As many as each of the two sessions has, so that nothing waits in there. The computer lets one address have 32.
    private let lines: (word: FreeLines, long: FreeLines)
    private let signer: RequestSigner
    /// Whether the key of this phone gives a signature now. A locked phone, or a key that is gone, gives none.
    var canSign: Bool {
        var nothing = URLRequest(url: URL(string: "https://127.0.0.1/v2/check")!) // signed and never sent
        return (try? signer.sign(&nothing)) != nil
    }
    private let clock: Clock
    private let last = Last()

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
         patience: TimeInterval = 10, lines: (word: Int, long: Int) = (16, 4), phone: @escaping @Sendable () -> Date = { Date() }) {
        computer = fingerprint.lowercased()
        self.device = device
        ways = Ways(first: first, learned: learned, accepts: accepts) { address, patience in
            // Unsigned on purpose: any answer on the pinned certificate is the computer, and nothing is told to whoever
            // else stands at this address.
            guard let url = address.url?.appendingPathComponent("v1/health") else { return false }
            let seconds = Double(patience.components.seconds) + Double(patience.components.attoseconds) / 1e18
            let client = KovanClient(base: url, fingerprint: fingerprint, token: nil, timeout: seconds)
            return (try? await client.answer(to: URLRequest(url: url))) != nil
        }
        // `say` looks at the screen before and after it types: more patience than a reading needs.
        client = KovanClient(base: URL(fileURLWithPath: "/"), fingerprint: fingerprint, token: nil, timeout: patience, lines: lines.word) // every call brings its address
        carrier = KovanClient(base: URL(fileURLWithPath: "/"), fingerprint: fingerprint, token: nil, timeout: 60, lines: lines.long)
        self.lines = (FreeLines(lines.word), FreeLines(lines.long))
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

    /// The last whole answer with its word. The app asks every three seconds, and mostly nothing has happened: then the computer says so in
    /// one line, and what stands here is the reading. It lives as long as this source, so a word without its answer cannot be.
    private final class Last: @unchecked Sendable {
        struct Whole { let state: String, reading: AgentReading }
        private let lock = NSLock()
        private var whole: Whole?, times = 0
        var now: Whole? { get { lock.withLock { whole } } set { lock.withLock { whole = newValue } } }
        /// How often it was forgotten. An answer that was under way then is not kept either.
        var forgotten: Int { lock.withLock { times } }
        func forget() { lock.withLock { (whole, times) = (nil, times + 1) } }
        func keep(_ new: Whole?, since: Int) { lock.withLock { if times == since { whole = new } } }
    }
    private struct Word: Decodable {
        let version: Int, state: String?, same: Bool?, capturedMS: Int64?
        enum CodingKeys: String, CodingKey { case version, state, same, capturedMS = "captured_ms" }
    }

    public func forgetReading() { last.forget() }

    public func read() async throws -> AgentReading {
        let since = last.forgotten
        // Held here and not looked up behind the answer: another reading may have come in between, and 'same' is said of this one.
        let before = last.now
        var answer = try await call("v2/agents", query: before.map { [URLQueryItem(name: "state", value: $0.state)] } ?? [])
        // It does not take the word, of another version behind an update perhaps. Kept, it would be refused every three seconds.
        if before != nil, answer.status != 200 { last.now = nil }
        var word = try? JSONDecoder().decode(Word.self, from: answer.body)
        if let before, answer.status == 200, word?.same == true {
            if word?.version == 2, word?.state == before.state, let ms = word?.capturedMS { return before.reading.still(at: ms) }
            // The same as what? Nobody here knows, so everything once more.
            last.now = nil
            answer = try await call("v2/agents")
            word = try? JSONDecoder().decode(Word.self, from: answer.body)
        }
        let envelope: Envelope<Agents> = try envelope(of: answer)
        if let addresses = envelope.addresses { await ways.learn(addresses) }
        let reading = AgentReading(sessions: envelope.data.sessions, inbox: envelope.data.inbox)
        // Nil from an older computer. It is never asked with a word then.
        last.keep(word?.state.map { Last.Whole(state: $0, reading: reading) }, since: since)
        return reading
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

    public func commands(of agent: AgentID) async throws -> [HerCommand]? {
        guard let process = agent.process else { return nil }
        let answer = try await call("v2/commands", query: [URLQueryItem(name: "pin", value: agent.pin), URLQueryItem(name: "process", value: process)])
        return try Self.commands(answer)
    }

    static func commands(_ answer: Answer) throws -> [HerCommand]? {
        struct Whole: Decodable { let version: Int }
        switch answer.status {
        case 404: return nil
        case 200:
            guard (try? JSONDecoder().decode(Whole.self, from: answer.body))?.version == 2,
                  let body = try JSONSerialization.jsonObject(with: answer.body) as? [String: Any], let data = body["data"], JSONSerialization.isValidJSONObject(data) else { throw KovanError.badReply("commands") }
            return try HerCommands.read(JSONSerialization.data(withJSONObject: data))
        default: throw KovanError.server(answer.status, answer.refusal?.error ?? "")
        }
    }

    private struct Said: Decodable {
        let version: Int
        let result: String
        let why: String?, until: Int64?
        enum CodingKeys: String, CodingKey { case version, result, why, until = "until_ms" }
    }

    public func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { await say(text, to: agent, id: id, files: []) }

    public func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult { await say(text, to: agent, id: id, files: files, now: false) }

    public func sayNow(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult { await say(text, to: agent, id: id, files: files, now: true) }

    static func message(_ text: String, to agent: AgentID, process: String, id: UUID, files: [UUID], now: Bool, keep: Keep? = nil) -> [String: Any] {
        var message: [String: Any] = ["id": id.uuidString, "pin": agent.pin, "process": process, "text": text]
        if !files.isEmpty { message["files"] = files.map(\.uuidString) }
        if now { message["now"] = true }
        if let keep {
            var its: [String: Any] = ["line": keep.line, "seen_ms": keep.seenMS]
            if let old = keep.oldMS { its["old_ms"] = old }
            if let talk = keep.talk { its["talk"] = talk }
            message["keep"] = its
        }
        return message
    }

    public func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID], keep: Keep, now: Bool) async -> SayResult {
        await say(text, to: agent, id: id, files: files, now: now, with: keep)
    }

    public func kept() async throws -> KeptList? {
        let answer = try await call("v2/kept")
        switch answer.status {
        case 404: return nil
        case 200: return try JSONDecoder().decode(KeptList.self, from: answer.body)
        default: throw KovanError.server(answer.status, answer.refusal?.error ?? "")
        }
    }

    public func dropKept(_ id: UUID) async -> DropResult {
        guard let body = Self.body(["id": id.uuidString]), let answer = await told("v2/say/drop", body) else { return .noAnswer }
        return Self.dropped(answer)
    }

    static func dropped(_ answer: Answer) -> DropResult {
        switch (answer.status, answer.refusal?.error) {
        case (200, _):
            guard let said = try? JSONDecoder().decode(Said.self, from: answer.body), said.version == 2 else { return .noAnswer }
            // Another word than "dropped" is no promise that she has not read it: the computer has answered, and she may have it.
            return said.result == "dropped" ? .dropped : .begun
        // An older one keeps nothing now. What became of it before nobody can say any more.
        case (409, "begun"), (404, _): return .begun
        default: return .noAnswer
        }
    }

    private func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID], now: Bool, with keep: Keep? = nil) async -> SayResult {
        guard let process = agent.process else { return .notReady(.unknown) }
        let message = Self.message(text, to: agent, process: process, id: id, files: files, now: now, keep: keep)
        guard let body = try? JSONSerialization.data(withJSONObject: message, options: [.sortedKeys, .withoutEscapingSlashes]),
              let answer = await told("v2/say", body) else { return .noAnswer }
        return Self.result(answer)
    }

    /// Only an answer that says so means "nothing was typed". Whatever this app does not understand is `.noAnswer`:
    /// the same id again is safe, a new one is not.
    static func result(_ answer: Answer) -> SayResult {
        switch (answer.status, answer.refusal?.error) {
        case (Self.unsigned, _): return .unsigned
        case (200, _):
            guard let said = try? JSONDecoder().decode(Said.self, from: answer.body), said.version == 2 else { return .noAnswer }
            switch KeptFate(result: said.result, why: said.why, untilMS: said.until) {
            case .sent: return .sent
            case .uncertain, nil: return .uncertain
            case let fate?: return .kept(fate)
            }
        case (409, "agent_ended"): return .agentEnded
        case (409, "changed"): return .changed
        case (409, "not_ready"): return .notReady(answer.refusal?.why.flatMap(SayResult.Why.init) ?? .unknown)
        case (409, "refused"): return .notReady(.unknown)
        case (400, "bad_text"): return .badText
        case (409, "no_file"): return .noFile
        case (401, "clock"): return .clock
        case (401, "unauthorized"): return .takenOff // the next reading says so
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
              let answer = await told("v2/answer", body) else { return .noAnswer }
        return Self.answered(answer)
    }

    /// As with `result`: whatever this app does not understand is `.noAnswer`, never "nothing was sent".
    static func answered(_ answer: Answer) -> AnswerResult {
        switch (answer.status, answer.refusal?.error) {
        case (Self.unsigned, _): return .unsigned
        case (200, _):
            guard let said = try? JSONDecoder().decode(Said.self, from: answer.body), said.version == 2 else { return .noAnswer }
            return said.result == "sent" ? .sent : .uncertain
        case (409, "question_changed"): return answer.refusal?.by == "desk" ? .answeredThere : .questionChanged
        case (409, "not_ready"): return answer.refusal?.why == "late" ? .late : .notPossible
        case (409, "agent_ended"): return .agentEnded
        case (409, "changed"): return .changed
        case (409, "refused"), (400, "bad_request"), (404, _), (401, "unauthorized"): return .notPossible
        case (401, "clock"): return .clock
        default: return .noAnswer
        }
    }

    // MARK: Older lines

    private struct Lines: Decodable { let lines: [String], more: Bool, alternate: Bool }

    public func oldLines(of agent: AgentID) async throws -> OldLines? {
        guard let process = agent.process else { throw KovanError.notFound }
        let answer = try await call("v2/lines", query: [URLQueryItem(name: "pin", value: agent.pin), URLQueryItem(name: "process", value: process)], load: .long)
        // An older computer does not know the call. An agent that is gone is a 409.
        if answer.status == 404 { return nil }
        if answer.status == 503 { throw KovanError.server(503, "busy") } // one reading at a time for each phone
        let came: Lines = try data(of: answer)
        return await Task.detached(priority: .userInitiated) { OldLines(lines: came.lines, more: came.more, isWholeScreen: came.alternate) }.value
    }

    /// What goes over the line: a word, a file of the person, or a long answer. The last two have more time.
    enum Load { case word, file, long }

    // MARK: Files

    private struct Limits: Decodable {
        let version: Int
        let limits: FileLimits
        init(from decoder: Decoder) throws {
            enum Keys: CodingKey { case version }
            version = try decoder.container(keyedBy: Keys.self).decode(Int.self, forKey: .version)
            limits = try FileLimits(from: decoder)
        }
    }

    public func fileLimits() async throws -> FileLimits? {
        let answer = try await call("v2/file")
        switch answer.status {
        case 404: return nil
        case 200: return (try? JSONDecoder().decode(Limits.self, from: answer.body)).flatMap { $0.version == 2 ? $0.limits : nil }
        default: throw KovanError.server(answer.status, "")
        }
    }

    private struct Put: Decodable { let version: Int, file: SentFile }

    public func put(_ data: Data, name: String, id: UUID) async -> PutResult {
        let query = [URLQueryItem(name: "id", value: id.uuidString), URLQueryItem(name: "name", value: name)]
        guard let answer = try? await call("v2/file", query: query, body: data, load: .file) else { return .noAnswer }
        return Self.put(answer, of: id)
    }

    static func put(_ answer: Answer, of id: UUID) -> PutResult {
        switch (answer.status, answer.refusal?.error) {
        case (200, _):
            guard let put = try? JSONDecoder().decode(Put.self, from: answer.body), put.version == 2 else { return .noAnswer }
            // Another id than the one that was sent names a file that nobody here has chosen.
            return put.file.id == id ? .there(put.file) : .notAllowed
        case (413, _): return .tooLong
        case (507, _): return .noRoom
        case (503, _): return .busy
        case (400, "bad_file"):
            switch answer.refusal?.why {
            case "kind": return .wrongKind
            case "place": return .hasPlace
            default: return .noAnswer // broken on the way: once more
            }
        case (401, "clock"): return .clock
        case (400, _), (401, "unauthorized"), (403, _), (404, _), (409, _): return .notAllowed
        default: return .noAnswer
        }
    }

    public func forgetFile(_ id: UUID) async {
        guard let body = Self.body(["id": id.uuidString]) else { return }
        _ = try? await call("v2/file/forget", body: body)
    }

    public func given(_ file: GivenFile) async -> GivenResult {
        guard let answer = try? await call("v2/given", query: [URLQueryItem(name: "id", value: file.id)], load: .long) else { return .noAnswer }
        switch answer.status {
        case 200: return Fingerprint.sha256Hex(answer.body) == file.sha256 ? .here(answer.body) : .broken
        case 404: return .gone
        case 503: return .busy
        default: return .noAnswer
        }
    }

    public func forgetGiven(_ id: String) async -> Bool {
        guard let body = Self.body(["id": id]), let answer = try? await call("v2/given/forget", body: body) else { return false }
        return answer.status == 200
    }

    // MARK: Projects and tasks

    private struct Projects: Decodable { let projects: [Project] }
    private struct Tasks: Decodable { let tasks: [HiveTask] }

    public func projects() async throws -> [Project] {
        do { return try data(of: try await call("v2/projects"), as: Projects.self).projects } catch KovanError.notFound { throw TasksError.oldHost
        } catch is Unsigned { throw TasksError.unsigned }
    }

    public func tasks() async throws -> [HiveTask] {
        do { return try data(of: try await call("v2/tasks"), as: Tasks.self).tasks } catch KovanError.notFound { throw TasksError.oldHost }
    }

    public func happened(after cursor: String?) async throws -> HappenedReading {
        do {
            let answer: Envelope<Happened> = try envelope(of: try await call("v2/happened", query: cursor.map { [URLQueryItem(name: "after", value: $0)] } ?? []))
            guard let at = answer.capturedMS else { throw KovanError.badReply("no time") }
            return HappenedReading(happened: answer.data, at: Date(timeIntervalSince1970: Double(at) / 1000))
        } catch KovanError.notFound { throw TasksError.oldHost }
    }

    private struct NewTask: Encodable {
        // `agent` is written as null: the computer chooses.
        let id: String, project: String, text: String, files: [String]
        enum CodingKeys: CodingKey { case agent, files, id, project, text }
        func encode(to encoder: Encoder) throws {
            var c = encoder.container(keyedBy: CodingKeys.self)
            try c.encodeNil(forKey: .agent)
            if !files.isEmpty { try c.encode(files, forKey: .files) }
            try c.encode(id, forKey: .id)
            try c.encode(project, forKey: .project)
            try c.encode(text, forKey: .text)
        }
    }
    private struct Given: Decodable { let version: Int, task: HiveTask }

    public func give(_ text: String, in project: String, id: UUID) async -> GiveResult { await give(text, in: project, id: id, files: []) }

    public func give(_ text: String, in project: String, id: UUID, files: [UUID]) async -> GiveResult {
        guard let body = Self.body(NewTask(id: id.uuidString, project: project, text: text, files: files.map(\.uuidString))),
              let answer = await told("v2/tasks", body) else { return .noAnswer }
        return Self.given(answer)
    }

    /// As with `result`: whatever this app does not understand is `.noAnswer`, never "nothing was started".
    static func given(_ answer: Answer) -> GiveResult {
        switch (answer.status, answer.refusal?.error) {
        case (Self.unsigned, _): return .unsigned
        case (200, _):
            guard let given = try? JSONDecoder().decode(Given.self, from: answer.body), given.version == 2 else { return .noAnswer }
            return .given(given.task)
        case (409, "not_ready") where answer.refusal?.why == "late": return .late
        case (409, "no_project"): return .noProject
        case (409, "no_file"): return .noFile
        case (400, "bad_text"), (400, "bad_request"): return .badText
        case (409, "too_many"): return .tooMany
        case (409, "no_claude"): return .noClaude
        case (401, "clock"): return .clock
        case (409, "refused"), (403, _), (401, "unauthorized"), (404, _): return .notAllowed
        default: return .noAnswer
        }
    }

    public func drop(_ task: UUID) async -> RemoveResult { await remove(task, "v2/tasks/drop") }
    public func forget(_ task: UUID) async -> RemoveResult { await remove(task, "v2/tasks/forget") }

    private func remove(_ task: UUID, _ path: String) async -> RemoveResult {
        guard let body = Self.body(["id": task.uuidString]), let answer = try? await call(path, body: body) else { return .noAnswer }
        return Self.removed(answer)
    }

    static func removed(_ answer: Answer) -> RemoveResult {
        switch (answer.status, answer.refusal?.error) {
        case (200, _): return (try? JSONDecoder().decode(Said.self, from: answer.body))?.version == 2 ? .removed : .noAnswer
        case (409, "begun"), (409, "open"): return .underway
        case (409, "refused"), (403, _), (401, "unauthorized"), (404, _): return .notAllowed
        default: return .noAnswer
        }
    }

    // MARK: Alerts

    private struct Wanted: Encodable { let address: String, app: String, key: String, key_id: String, by: AlertHelper? }
    private struct Alerts: Decodable {
        struct Its: Decodable {
            struct By: Decodable { let fingerprint: String }
            let state: String, why: String?, passes: Bool?, by: By?
        }
        let version: Int, alerts: Its
    }
    private struct Slip: Encodable { let `for`: String, name: String, slip: String, address: String, app: String }
    private struct EndOf: Encodable { let `for`: String?, id: String? }
    private struct Passing: Decodable { let version: Int, passing: Alerts.Its }
    private struct PassesFor: Decodable { let version: Int, passes_for: [PassedOn] }

    public func wantAlerts(at address: String, app: String, key: AlertKey) async -> AlertAnswer {
        await wantAlerts(at: address, app: app, key: key, by: nil).answer
    }

    public func wantAlerts(at address: String, app: String, key: AlertKey, by: AlertHelper?) async -> AlertWord {
        guard let body = Self.body(Wanted(address: address, app: app, key: key.written, key_id: key.id, by: by)),
              let answer = try? await call("v2/alerts", body: body) else { return AlertWord(.noAnswer) }
        return Self.alertWord(answer)
    }

    public func alerts() async -> AlertAnswer { await alertWord().answer }

    public func alertWord() async -> AlertWord {
        guard let answer = try? await call("v2/alerts") else { return AlertWord(.noAnswer) }
        return Self.alertWord(answer)
    }

    static func alertWord(_ answer: Answer) -> AlertWord {
        let its = answer.status == 200 ? try? JSONDecoder().decode(Alerts.self, from: answer.body) : nil
        return AlertWord(alerts(answer), passes: its?.alerts.passes, by: its?.alerts.by?.fingerprint)
    }

    public func giveSlip(_ slip: String, for computer: String, name: String, address: String, app: String) async -> AlertAnswer {
        guard let body = Self.body(Slip(for: computer, name: name, slip: slip, address: address, app: app)),
              let answer = try? await call("v2/pass/slip", body: body) else { return .noAnswer }
        return Self.passing(answer)
    }

    static func passing(_ answer: Answer) -> AlertAnswer {
        guard answer.status == 200 else { return alerts(answer) } // the refusals mean the same
        guard let said = try? JSONDecoder().decode(Passing.self, from: answer.body), said.version == 2 else { return .noAnswer }
        return .state(state(said.passing.state, said.passing.why))
    }

    public func endSlip(for computer: String) async -> Bool { await end(EndOf(for: computer, id: nil)) }
    public func endPassing(_ row: PassedOn.ID) async -> Bool { await end(EndOf(for: nil, id: row)) }

    private func end(_ which: EndOf) async -> Bool {
        guard let body = Self.body(which), let answer = try? await call("v2/pass/end", body: body) else { return false }
        return answer.status == 200 || answer.status == 404 // an older one has never had any
    }

    public func passesFor() async -> [PassedOn]? {
        guard let answer = try? await call("v2/pass"), answer.status == 200,
              let said = try? JSONDecoder().decode(PassesFor.self, from: answer.body), said.version == 2 else { return nil }
        return said.passes_for
    }

    public func alertsOff() async -> AlertAnswer {
        guard let answer = try? await call("v2/alerts/off", body: Data("{}".utf8)) else { return .noAnswer }
        return Self.alerts(answer)
    }

    static func alerts(_ answer: Answer) -> AlertAnswer {
        switch (answer.status, answer.refusal?.error) {
        case (200, _):
            guard let said = try? JSONDecoder().decode(Alerts.self, from: answer.body), said.version == 2 else { return .noAnswer }
            return .state(state(said.alerts.state, said.alerts.why))
        case (404, _): return .oldHost
        case (403, _), (409, "refused"): return .notAllowed
        // Also 401: a busy computer has said "unauthorized" when it could not check. Whether this phone is still paired is for
        // the pairing to find out, and here nothing is known.
        default: return .noAnswer
        }
    }

    /// A word of tomorrow is never taken for "on".
    private static func state(_ word: String, _ why: String?) -> AlertState {
        switch word {
        case "on": .on
        case "off": .off
        default: .unavailable(why.flatMap(AlertState.Why.init) ?? .other)
        }
    }

    public func tryAlert() async -> AlertTrial {
        guard let answer = try? await call("v2/alerts/try", body: Data("{}".utf8)) else { return .noAnswer }
        return Self.trial(answer)
    }

    static func trial(_ answer: Answer) -> AlertTrial {
        switch (answer.status, answer.refusal?.error) {
        case (200, _):
            guard let said = try? JSONDecoder().decode(Said.self, from: answer.body), said.version == 2 else { return .noAnswer }
            return said.result == "sent" ? .sent : .unsure
        case (409, "not_ready"):
            let why = answer.refusal?.why
            return .notReady(why == "off" ? .off : state("unavailable", why))
        case (503, _): return .busy
        default: return .noAnswer
        }
    }

    private static func body(_ value: some Encodable) -> Data? {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return try? encoder.encode(value)
    }

    /// An older computer does not say it, and one that could not read her record neither.
    private struct Queued: Decodable { let queued: Int }

    struct Stop: Encodable {
        let id: String, pin: String, process: String, turn: String
    }

    public func stop(_ turn: String, of agent: AgentID, id: UUID) async -> StopResult {
        guard let process = agent.process else { return .notPossible }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        guard let body = try? encoder.encode(Stop(id: id.uuidString, pin: agent.pin, process: process, turn: turn)),
              let answer = await told("v2/stop", body) else { return .noAnswer }
        return Self.stopped(answer)
    }

    /// As with `result`: whatever this app does not understand is `.noAnswer`, never "nothing was pressed".
    static func stopped(_ answer: Answer) -> StopResult {
        switch (answer.status, answer.refusal?.error) {
        case (Self.unsigned, _): return .unsigned
        case (200, _):
            guard let said = try? JSONDecoder().decode(Said.self, from: answer.body), said.version == 2 else { return .noAnswer }
            guard said.result == "stopped" else { return .uncertain }
            let count = (try? JSONDecoder().decode(Queued.self, from: answer.body))?.queued ?? 0
            return count > 0 ? .goesOn(with: count) : .stopped
        case (409, "not_ready"):
            switch answer.refusal?.why {
            case "over": return .over
            case "late": return .late
            case "question": return .question
            default: return .notPossible
            }
        case (409, "agent_ended"): return .over
        case (409, "changed"), (409, "refused"), (400, "bad_request"), (404, _), (401, "unauthorized"): return .notPossible
        case (401, "clock"): return .clock
        default: return .noAnswer
        }
    }

    private struct Began: Decodable {
        let version: Int
        let agent: HiveTask.Agent?
    }

    public func begin(in project: String, id: UUID) async -> BeginResult {
        guard let body = Self.body(["id": id.uuidString, "project": project]),
              let answer = await told("v2/agents/new", body) else { return .noAnswer }
        return Self.began(answer)
    }

    static func began(_ answer: Answer) -> BeginResult {
        switch (answer.status, answer.refusal?.error) {
        case (Self.unsigned, _): return .unsigned
        case (200, _):
            guard let began = try? JSONDecoder().decode(Began.self, from: answer.body), began.version == 2 else { return .noAnswer }
            return .began(began.agent)
        // An older computer says "over" for the same thing: here there is nothing that could be over.
        case (409, "not_ready"): return ["late", "over"].contains(answer.refusal?.why) ? .late : .notAllowed
        case (409, "no_project"): return .noProject
        case (409, "too_many"): return .tooMany
        case (409, "no_claude"): return .noClaude
        case (502, _): return .kovanFailed
        case (404, _): return .oldHost
        case (409, "refused"), (400, "bad_request"), (403, _), (401, "unauthorized"): return .notAllowed
        case (401, "clock"): return .clock
        default: return .noAnswer
        }
    }

    private struct Close: Encodable {
        let id: String, pin: String, process: String, moment: String
    }

    public func close(_ agent: AgentID, seen: String, id: UUID) async -> CloseResult {
        guard let process = agent.process else { return .notPossible }
        guard let body = Self.body(Close(id: id.uuidString, pin: agent.pin, process: process, moment: seen)),
              let answer = await told("v2/agents/close", body) else { return .noAnswer }
        return Self.closed(answer)
    }

    /// As with `result`: whatever this app does not understand is `.noAnswer`, never "nothing was done".
    static func closed(_ answer: Answer) -> CloseResult {
        switch (answer.status, answer.refusal?.error) {
        case (Self.unsigned, _): return .unsigned
        case (200, _):
            guard let said = try? JSONDecoder().decode(Said.self, from: answer.body), said.version == 2 else { return .noAnswer }
            return said.result == "closed" ? .closed : .uncertain
        case (409, "agent_ended"): return .ended
        case (409, "not_ready"):
            switch answer.refusal?.why {
            case "over": return .movedOn
            case "late": return .late
            case "draft": return .draft
            case "scrolled": return .scrolled
            case "unknown": return .unclear
            default: return .notPossible
            }
        case (409, "changed"): return .changed
        case (409, "refused"), (400, "bad_request"), (403, _), (404, _), (401, "unauthorized"): return .notPossible
        case (401, "clock"): return .clock
        default: return .noAnswer
        }
    }

    public func changes(of agent: AgentID) async throws -> Changes { try data(of: Self.changed(try await callOfHers("v2/changes", agent))) }
    public func change(_ file: ChangedFile.ID, of agent: AgentID) async throws -> Change {
        try data(of: Self.changed(try await callOfHers("v2/change", agent, [URLQueryItem(name: "id", value: file)])))
    }

    public func board() async throws -> Board { try data(of: Self.listed(try await call("v2/board"))) }
    public func feed(_ part: FeedPart) async throws -> Feed {
        let place = switch part {
        case .newest: [URLQueryItem]()
        case .after(let cursor): [URLQueryItem(name: "after", value: cursor)]
        case .before(let message): [URLQueryItem(name: "before", value: message)]
        }
        return try data(of: Self.listed(try await call("v2/feed", query: place)))
    }

    static func listed(_ answer: Answer) throws -> Answer {
        switch answer.status {
        case 404: throw BoardError.none
        case 409: throw BoardError.unreadable
        case 503: throw BoardError.busy
        case 400: throw BoardError.noPlace
        default: return answer
        }
    }

    private struct Machines: Decodable {
        struct One: Decodable { let name: String }
        let machines: [One]
    }

    public func machines() async throws -> [String] {
        let answer = try await call("v2/machines")
        if answer.status == 404 { return [] }
        let came: Machines = try data(of: answer)
        return came.machines.map(\.name)
    }

    public func introduce(_ name: String, id: UUID) async -> IntroduceResult {
        // The computer gives SSH twelve seconds.
        guard let body = Self.body(["id": id.uuidString, "name": name]),
              let answer = try? await call("v2/machines/introduce", body: body, load: .long) else { return .noAnswer }
        return Self.introduced(answer)
    }

    private struct Introduced: Decodable {
        struct Offer: Decodable { let host: String, port: Int, fingerprint: String, code: String, name: String? }
        let version: Int
        let introduced: Offer
    }

    static func introduced(_ answer: Answer) -> IntroduceResult {
        switch (answer.status, answer.refusal?.error) {
        case (200, _):
            guard let came = try? JSONDecoder().decode(Introduced.self, from: answer.body), came.version == 2,
                  let offer = PairingOffer(introduced: came.introduced.host, port: came.introduced.port, fingerprint: came.introduced.fingerprint,
                                           code: came.introduced.code, name: came.introduced.name) else { return .not(.noHost) }
            return .introduced(offer)
        case (409, "not_introduced"): return .not(answer.refusal?.why.flatMap(IntroduceResult.Why.init) ?? .noHost)
        case (503, _): return .busy
        case (400, _), (401, _), (403, _), (404, _), (409, _): return .notAllowed
        default: return .noAnswer
        }
    }

    private func callOfHers(_ path: String, _ agent: AgentID, _ more: [URLQueryItem] = []) async throws -> Answer {
        guard let process = agent.process else { throw ChangesError.gone }
        return try await call(path, query: [URLQueryItem(name: "pin", value: agent.pin), URLQueryItem(name: "process", value: process)] + more, load: .long)
    }

    /// The same answer when it is one, else what it says.
    static func changed(_ answer: Answer) throws -> Answer {
        switch (answer.status, answer.refusal?.error) {
        case (404, _): throw ChangesError.oldHost
        case (409, "no_repository"): throw ChangesError.noRepository
        case (409, "no_change"): throw ChangesError.noChange
        case (409, "too_slow"): throw ChangesError.tooSlow
        case (409, _): throw ChangesError.gone
        case (503, _): throw ChangesError.busy
        default: return answer
        }
    }

    /// The picture has the size of her pane, so nothing on the computer moves and the phone moves over it.
    public func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink {
        let address = await ways.current, deaths = await ways.deaths()
        guard let base = address.url else { throw KovanError.badReply("bad address") }
        return try ComputerTerminal(base: base, signer: signer, agent: agent, size: nil, asShell: asShell, address: address, deaths: deaths) {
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

    struct Answer: Sendable {
        let status: Int
        let body: Data
        var refusal: Refusal? { status == 200 ? nil : try? JSONDecoder().decode(Refusal.self, from: body) }
    }

    /// Every address this computer is known by, for the pairing, and the one that is used now.
    public var addresses: [Address] { get async { await ways.addresses } }
    public var address: Address { get async { await ways.current } }

    func call(_ path: String, query: [URLQueryItem] = [], body: Data? = nil, load: Load = .word) async throws -> Answer {
        let answer = try await reached(path, query, body, load)
        guard answer.status == 401, let refusal = answer.refusal else { return answer }
        // A new signature is all it needs, and one is enough.
        switch refusal.error {
        case "clock":
            guard let ms = refusal.nowMS, ms.isFinite, ms > 0 else { return answer }
            clock.set(computer: Date(timeIntervalSince1970: ms / 1000))
            return try await reached(path, query, body, load)
        case "repeated":
            // Signed before the computer started: then nothing was done. Or a copy of a call that has arrived already, and that one may
            // have been carried out. Nobody can tell from here, so a second one that is not signed is no "nothing was sent".
            do { return try await reached(path, query, body, load) } catch where Self.hasNotLeft(error) { throw KovanError.unreachable("not signed again") }
        default: return answer
        }
    }

    /// Over the way that is used now, and once more when that is dead and another one is found. A second call does no
    /// harm: a reading changes nothing, and a message or an answer carries an id that counts only once.
    /// The phone's own key did not sign.
    struct Unsigned: Error {}
    /// The tap is older than half a minute. Nobody means it any more, so it is not signed.
    struct TooOld: Error {}
    /// No status of HTTP: such a call has never left the phone.
    static let unsigned = 0

    private static func hasNotLeft(_ error: Error) -> Bool { error is Unsigned || error is TooOld }

    /// The computer's own word for a tap that was too old, and as true when the phone says it.
    static let late = Answer(status: 409, body: Data(#"{"version":2,"error":"not_ready","why":"late"}"#.utf8))

    /// Something that a person sends. Nil: nobody knows whether it arrived. An unsigned one has certainly not.
    private func told(_ path: String, _ body: Data) async -> Answer? {
        do { return try await call(path, body: body) } catch is Unsigned { return Answer(status: Self.unsigned, body: Data()) } catch is TooOld { return Self.late } catch { return nil }
    }

    private func reached(_ path: String, _ query: [URLQueryItem], _ body: Data?, _ load: Load) async throws -> Answer {
        let address = await ways.current
        do {
            return try await onWay(address, path, query, body, load)
        } catch let error as KovanError {
            guard error.isAboutTheLine, let next = await ways.find(), next != address else { throw error }
            // The first one has left the phone and may have arrived. That a second one was not signed says nothing about it.
            do { return try await once(next, path, query, body, load) } catch let second where Self.hasNotLeft(second) { throw error }
        }
    }

    /// A call that has no answer after this time lets the phone look for another way, while it goes on waiting.
    static let doubt = Duration.seconds(1)

    /// Does not wait for an answer on a way that has died meanwhile: a dead address reports no error, it is only silent.
    private func onWay(_ address: Address, _ path: String, _ query: [URLQueryItem], _ body: Data?, _ load: Load) async throws -> Answer {
        let deaths = await ways.deaths()
        return try await withThrowingTaskGroup(of: Answer?.self) { group in
            group.addTask { try await once(address, path, query, body, load) }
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

    private func once(_ address: Address, _ path: String, _ query: [URLQueryItem], _ body: Data?, _ load: Load) async throws -> Answer {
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
            request.setValue(load == .file ? "application/octet-stream" : "application/json", forHTTPHeaderField: "Content-Type")
            if load == .file { request.setValue("", forHTTPHeaderField: RequestSigner.bodyHeader) } // filled in when it is signed
        }
        let ready = request
        return try await (load == .word ? lines.word : lines.long).hold(first: TapTime.current?.goesFirst == true) {
            var request = ready
            if TapTime.current?.isOver == true { throw TooOld() }
            do { try signer.sign(&request) } catch { throw Unsigned() }
            let (status, data) = try await (load == .word ? client : carrier).answer(to: request)
            return Answer(status: status, body: data)
        }
    }

    private func data<T: Decodable>(of answer: Answer, as type: T.Type = T.self) throws -> T { try envelope(of: answer).data }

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
