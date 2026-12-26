import Foundation

/// Every 200 reply from `kovan-app serve`: KOVAN's own JSON under `data`.
public struct Envelope<T: Decodable>: Decodable {
    public let version: Int
    public let capturedMS: Int64?
    /// Where the computer listens now. Nil from one that does not say it.
    public let addresses: [Address]?
    public let data: T

    enum CodingKeys: String, CodingKey {
        case version, data, addresses
        case capturedMS = "captured_ms"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decode(Int.self, forKey: .version)
        capturedMS = try c.decodeIfPresent(Int64.self, forKey: .capturedMS)
        addresses = try? c.decodeIfPresent([Address].self, forKey: .addresses) // a strange list hides no reading
        data = try c.decode(T.self, forKey: .data)
    }
}

struct ErrorEnvelope: Decodable {
    let error: String?
    let detail: String?
}

/// KOVAN pane state. Unknown values from a newer KOVAN read as `.unknown`, never as ready.
public enum PaneState: String, Decodable, Sendable, CaseIterable {
    case working, blocked, idle, done, down, unknown

    public init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = PaneState(rawValue: raw) ?? .unknown
    }
}

/// One `kovan list` / `home --json` pane. Fields KOVAN may add later are ignored.
public struct Pane: Decodable, Identifiable, Sendable, Equatable {
    public let id: String
    public let name: String
    public let window: String
    public let agent: String?
    public let kind: String?
    /// How she herself is. KOVAN calls it `working` with the `work_mode` `background` when her turn has ended and only a program that
    /// she started runs on, a server for example. She rests then and takes a text: `idle` here, and `background` is true.
    public let state: PaneState
    public let background: Bool
    public let detail: String?
    public let active: Bool
    public let attention: Bool
    public let task: String?
    public let report: String?
    public let workMode: String?
    /// Contract version 2 only: how a phone reaches this agent.
    public let reach: AgentReach?

    enum CodingKeys: String, CodingKey {
        case id, name, window, agent, kind, state, detail, active, attention, task, report, reach
        case workMode = "work_mode"
    }

    public init(id: String, name: String, window: String = "", agent: String?, state: PaneState, detail: String? = nil,
                attention: Bool = false, task: String? = nil, reach: AgentReach? = nil, background: Bool = false) {
        self.background = background
        (self.id, self.name, self.window, self.agent, self.state) = (id, name, window, agent, state)
        (self.detail, self.attention, self.task, self.reach) = (detail, attention, task, reach)
        (kind, active, report, workMode) = (nil, false, nil, nil)
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? id
        window = try c.decodeIfPresent(String.self, forKey: .window) ?? ""
        agent = try c.decodeIfPresent(String.self, forKey: .agent)
        kind = try c.decodeIfPresent(String.self, forKey: .kind)
        let said = try c.decodeIfPresent(PaneState.self, forKey: .state) ?? .unknown
        workMode = try c.decodeIfPresent(String.self, forKey: .workMode)
        background = said == .working && workMode == "background"
        state = background ? .idle : said
        detail = try c.decodeIfPresent(String.self, forKey: .detail)
        active = try c.decodeIfPresent(Bool.self, forKey: .active) ?? false
        // Only a JSON true marks attention.
        attention = (try? c.decodeIfPresent(Bool.self, forKey: .attention)) == true
        task = try c.decodeIfPresent(String.self, forKey: .task)
        report = try c.decodeIfPresent(String.self, forKey: .report)
        // A reach that cannot be read opens nothing; the pane still shows its state.
        reach = try? c.decodeIfPresent(AgentReach.self, forKey: .reach)
    }
}

/// One `/v1/sessions` entry: a KOVAN session and its panes (`kovan -t NAME list`).
public struct SessionGroup: Decodable, Identifiable, Sendable {
    public let session: String
    public let sessionID: String?
    public let panes: [Pane]
    public let unavailable: Bool
    public let error: String?

    public var id: String { sessionID ?? session }

    public init(session: String, panes: [Pane]) {
        (self.session, sessionID, self.panes, unavailable, error) = (session, nil, panes, false, nil)
    }

    enum CodingKeys: String, CodingKey {
        case session, panes, unavailable, error
        case sessionID = "id"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        session = try c.decode(String.self, forKey: .session)
        sessionID = try c.decodeIfPresent(String.self, forKey: .sessionID)
        panes = try c.decodeIfPresent([Pane].self, forKey: .panes) ?? []
        // Only a JSON true means unavailable.
        unavailable = (try? c.decodeIfPresent(Bool.self, forKey: .unavailable)) == true
        error = try? c.decodeIfPresent(String.self, forKey: .error)
    }
}

/// `/v1/health`.
public struct Health: Decodable, Sendable {
    public let serverName: String?
    public let kovanVersion: String?
    public let api: Int?

    enum CodingKeys: String, CodingKey {
        case api
        case serverName = "server_name"
        case kovanVersion = "kovan_version"
    }
}

/// `kovan inbox --json`.
public struct InboxReport: Decodable, Sendable {
    public let capturedMS: Int64
    public let items: [InboxItem]
    /// The reply had no `items` array (missing or null): the report is incomplete whatever `complete` says.
    public let itemsMissing: Bool
    public let errors: [String]
    public let complete: Bool
    public let working: Int
    public let idle: Int
    public let unknown: Int

    enum CodingKeys: String, CodingKey {
        case items, errors, complete, working, idle, unknown
        case capturedMS = "captured_ms"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        capturedMS = try c.decodeIfPresent(Int64.self, forKey: .capturedMS) ?? 0
        // A missing or null `items` is an incomplete report, never an empty one: an empty Inbox says
        // "Nothing needs you", which must come only from a real empty array.
        let listed = try c.decodeIfPresent([InboxItem].self, forKey: .items)
        items = listed ?? []
        itemsMissing = listed == nil
        errors = try c.decodeIfPresent([String].self, forKey: .errors) ?? []
        complete = (try? c.decodeIfPresent(Bool.self, forKey: .complete)) == true && !itemsMissing
        working = try c.decodeIfPresent(Int.self, forKey: .working) ?? 0
        idle = try c.decodeIfPresent(Int.self, forKey: .idle) ?? 0
        unknown = try c.decodeIfPresent(Int.self, forKey: .unknown) ?? 0
    }
}

extension InboxReport {
    /// With everybody who needs the person here and does not stand in KOVAN's list as one who waits. She stands there once: what KOVAN
    /// says of her beside that, news for example, goes away as long as that is so.
    public func calling(in sessions: [SessionGroup]) -> InboxReport {
        func name(_ session: String, _ pane: String) -> String { session + "\n" + pane }
        // Her question is what the person can answer now. A row that says her turn has failed, or wants a look, gives way to it.
        let asks = Set(sessions.flatMap { group in group.agentPanes.filter(\.isAsking).map { name(group.session, $0.id) } })
        let listed = Set(items.filter { $0.kind == "pane" && $0.isWaiting && ($0.state == PaneState.blocked.rawValue || !asks.contains(name($0.session, $0.id))) }
            .map { name($0.session, $0.id) })
        let more = sessions.flatMap { group in group.agentPanes.filter { $0.needsPerson && !listed.contains(name(group.session, $0.id)) }.map { (group.session, $0) } }
        guard !more.isEmpty else { return self }
        let asking = Set(more.map { name($0.0, $0.1.id) })
        return InboxReport(self, items: items.filter { $0.kind != "pane" || !asking.contains(name($0.session, $0.id)) } + more.map { InboxItem(asking: $0.1, in: $0.0) })
    }

    /// The same list, looked at later: whatever waits has waited so much longer.
    func still(at ms: Int64) -> InboxReport {
        guard capturedMS > 0, ms > capturedMS else { return self }
        return InboxReport(self, items: items.map { $0.older(by: ms - capturedMS) }, at: ms)
    }

    private init(_ told: InboxReport, items: [InboxItem], at ms: Int64? = nil) {
        (capturedMS, self.items, itemsMissing, errors) = (ms ?? told.capturedMS, items, told.itemsMissing, told.errors)
        (complete, working, idle, unknown) = (told.complete, told.working, told.idle, told.unknown)
    }
}

public struct InboxItem: Decodable, Identifiable, Sendable {
    public let kind: String
    public let state: String
    public let session: String
    public let id: String
    public let task: String?
    public let name: String?
    public let window: String?
    public let ageMS: Int64?
    public let needsReview: Bool
    public let from: String?
    public let to: String?

    enum CodingKeys: String, CodingKey {
        case kind, state, session, id, task, name, window, from, to
        case ageMS = "age_ms"
        case needsReview = "needs_review"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "pane"
        state = try c.decodeIfPresent(String.self, forKey: .state) ?? "unknown"
        session = try c.decodeIfPresent(String.self, forKey: .session) ?? ""
        id = try c.decode(String.self, forKey: .id)
        task = try c.decodeIfPresent(String.self, forKey: .task)
        name = try c.decodeIfPresent(String.self, forKey: .name)
        window = try c.decodeIfPresent(String.self, forKey: .window)
        ageMS = try c.decodeIfPresent(Int64.self, forKey: .ageMS)
        needsReview = (try? c.decodeIfPresent(Bool.self, forKey: .needsReview)) == true
        from = try c.decodeIfPresent(String.self, forKey: .from)
        to = try c.decodeIfPresent(String.self, forKey: .to)
    }

    fileprivate func older(by ms: Int64) -> InboxItem { ageMS == nil ? self : InboxItem(self, ageMS: ageMS.map { $0 + ms }) }

    private init(_ told: InboxItem, ageMS: Int64?) {
        (kind, state, session, id, task) = (told.kind, told.state, told.session, told.id, told.task)
        (name, window, self.ageMS, needsReview, from, to) = (told.name, told.window, ageMS, told.needsReview, told.from, told.to)
    }

    fileprivate init(asking pane: Pane, in session: String) {
        (kind, state, self.session, id, task) = ("pane", pane.hasFailed ? Self.turnFailed : PaneState.blocked.rawValue, session, pane.id, pane.task)
        (name, window, ageMS, needsReview, from, to) = (pane.name, pane.window, nil, false, nil, nil)
    }
}

/// `kovan preview %ID --json` (version 1).
public struct PanePreview: Decodable, Sendable {
    public let version: Int
    public let pane: String
    public let lines: [String]
    public let truncated: Bool

    enum CodingKeys: String, CodingKey { case version, pane, lines, truncated }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        // version must be the integer 1: a JSON true or any other number is refused.
        let v = try c.decode(Int.self, forKey: .version)
        if v != 1 {
            throw DecodingError.dataCorruptedError(forKey: .version, in: c, debugDescription: "unsupported preview version")
        }
        version = v
        pane = try c.decode(String.self, forKey: .pane)
        lines = try c.decodeIfPresent([String].self, forKey: .lines) ?? []
        truncated = (try? c.decodeIfPresent(Bool.self, forKey: .truncated)) == true
    }
}

/// `kovan flow PROJECT status --json` Report, plus the optional quiet window.
public struct FlowReport: Decodable, Sendable {
    public let project: String
    public let workers: [FlowWorker]
    public let jobs: [FlowJob]
    public let quietWindow: [Int]?

    enum CodingKeys: String, CodingKey {
        case project, workers, jobs
        case quietWindow = "quiet_window"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        project = try c.decodeIfPresent(String.self, forKey: .project) ?? ""
        workers = try c.decodeIfPresent([FlowWorker].self, forKey: .workers) ?? []
        jobs = try c.decodeIfPresent([FlowJob].self, forKey: .jobs) ?? []
        quietWindow = try? c.decodeIfPresent([Int].self, forKey: .quietWindow)
    }
}

public struct FlowWorker: Decodable, Identifiable, Sendable {
    public let name: String
    public let pane: String?
    public let skill: String?
    public let enabled: Bool
    public let stale: Bool
    public let state: String
    public let unread: Int
    public var id: String { name }

    enum CodingKeys: String, CodingKey { case name, pane, skill, enabled, stale, state, unread }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        pane = try c.decodeIfPresent(String.self, forKey: .pane)
        skill = try c.decodeIfPresent(String.self, forKey: .skill)
        enabled = (try? c.decodeIfPresent(Bool.self, forKey: .enabled)) == true
        stale = (try? c.decodeIfPresent(Bool.self, forKey: .stale)) != false
        state = try c.decodeIfPresent(String.self, forKey: .state) ?? "unknown"
        unread = try c.decodeIfPresent(Int.self, forKey: .unread) ?? 0
    }
}

public struct FlowJob: Decodable, Identifiable, Sendable {
    public let id: String
    public let title: String
    public let worker: String
    public let attempt: Int
    public let state: String
    public let overdue: Bool
    public let outcome: String?

    enum CodingKeys: String, CodingKey { case id, title, worker, attempt, state, overdue, outcome }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        worker = try c.decodeIfPresent(String.self, forKey: .worker) ?? ""
        attempt = try c.decodeIfPresent(Int.self, forKey: .attempt) ?? 1
        state = try c.decodeIfPresent(String.self, forKey: .state) ?? "unknown"
        overdue = (try? c.decodeIfPresent(Bool.self, forKey: .overdue)) == true
        outcome = try c.decodeIfPresent(String.self, forKey: .outcome)
    }

    public enum Result: Equatable, Sendable {
        /// Finished with outcome "ok".
        case succeeded
        /// Finished with outcome "failed" or "partial", or any outcome this app does not know.
        case failed(String)
        /// Not finished yet, or finished without an outcome: never shown as success.
        case none
    }

    /// The job's result, independent of its review state: a verified job can still have failed.
    public var result: Result {
        guard let outcome, !outcome.isEmpty else { return .none }
        return outcome == "ok" ? .succeeded : .failed(outcome)
    }
}
