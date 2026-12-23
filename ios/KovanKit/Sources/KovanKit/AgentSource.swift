import Foundation

/// Everything the screens need, wherever it comes from: a computer, or the sample hive.
public protocol AgentSource: Sendable {
    /// Prepared agents, for a person without a computer. The app says so on every page.
    var isSample: Bool { get }
    /// Where the drafts and the messages on their way are kept.
    var memory: TalkMemory { get }

    /// One reading of all agents.
    func read() async throws -> AgentReading
    /// The same in two parts, each with its own error: a failed list never hides an inbox that arrived.
    func readParts() async -> ReadingParts
    /// Throws `TalkError`, or `KovanError` when the computer does not answer.
    func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage
    /// Never throws: a broken line is `.noAnswer`, and the same id may be sent again.
    func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult
    /// The same with files that this computer has already.
    func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult

    /// What stood in her terminal. Nil: this computer does not hand it out.
    func oldLines(of agent: AgentID) async throws -> OldLines?

    /// Nil: this computer takes no files.
    func fileLimits() async throws -> FileLimits?
    /// Never throws. The same id with the same bytes is the same file.
    func put(_ data: Data, name: String, id: UUID) async -> PutResult
    /// The computer throws it away. When the word is lost it goes by itself after some days.
    func forgetFile(_ id: UUID) async
    /// `asShell`: the computer said that this is a plain shell. It opens it again then, whoever stands in front now.
    func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink
    /// The choice `n` of the question with this hash. Never throws, and the same id counts only once.
    func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult

    /// Both throw `TasksError.oldHost` when the computer knows no tasks.
    func projects() async throws -> [Project]
    /// Newest first.
    func tasks() async throws -> [HiveTask]
    /// The computer chooses who does it. The same id again is the same task.
    func give(_ text: String, in project: String, id: UUID) async -> GiveResult
    /// Takes back what nobody has begun.
    func drop(_ task: UUID) async -> RemoveResult
    /// Deletes what is over, with its text and the answer.
    func forget(_ task: UUID) async -> RemoveResult

    /// Stops the turn with this name and no other. Never throws, and the same id presses only once.
    func stop(_ turn: String, of agent: AgentID, id: UUID) async -> StopResult
}

public typealias ReadingParts = (sessions: Result<[SessionGroup], KovanError>, inbox: Result<InboxReport, KovanError>)

extension AgentSource {
    public var isSample: Bool { false }
    public var memory: TalkMemory { .standard() }

    public func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult {
        files.isEmpty ? await say(text, to: agent, id: id) : .noFile
    }
    public func oldLines(of agent: AgentID) async throws -> OldLines? { nil }
    public func fileLimits() async throws -> FileLimits? { nil }
    public func put(_ data: Data, name: String, id: UUID) async -> PutResult { .notAllowed }
    public func forgetFile(_ id: UUID) async {}

    public func projects() async throws -> [Project] { throw TasksError.oldHost }
    public func tasks() async throws -> [HiveTask] { throw TasksError.oldHost }
    public func give(_ text: String, in project: String, id: UUID) async -> GiveResult { .notAllowed }
    public func drop(_ task: UUID) async -> RemoveResult { .notAllowed }
    public func forget(_ task: UUID) async -> RemoveResult { .notAllowed }

    /// A source that only shows.
    public func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult { .notPossible }
    public func stop(_ turn: String, of agent: AgentID, id: UUID) async -> StopResult { .notPossible }

    public func readParts() async -> ReadingParts {
        switch await KovanClient.capture({ try await read() }) {
        case .success(let reading):
            return (.success(reading.sessions), reading.inbox.map { .success($0) } ?? .failure(.badReply("inbox")))
        case .failure(let error):
            return (.failure(error), .failure(error))
        }
    }
}

public struct AgentReading: Sendable {
    public let sessions: [SessionGroup]
    public let inbox: InboxReport?

    public init(sessions: [SessionGroup], inbox: InboxReport?) {
        self.sessions = sessions
        self.inbox = inbox
    }
}

public struct TerminalSize: Equatable, Sendable {
    public let columns: Int, rows: Int
    public init(columns: Int, rows: Int) {
        self.columns = columns
        self.rows = rows
    }
}

public enum TerminalEvent: Equatable, Sendable {
    case opened
    /// The terminal of a plain shell: programs come and go in it, and only the computer knows its end.
    case shell
    /// The computer decides how large the picture is that follows. It comes before the bytes of that size.
    case size(TerminalSize)
    case bytes(Data)
    /// After `show(true)`: the picture of now is complete when this many bytes since the start are drawn. A key before
    /// that would answer an old picture.
    case present(bytes: Int)
    case fit(TerminalFit)
    /// The line is broken for the moment and the picture is old. The next bytes make it live again.
    case waiting
    case ended(TerminalEnd)
}

/// Her window with the size of the glass, while the person looks. Only on a wish: it changes the computer.
public enum TerminalFit: Equatable, Sendable {
    /// This computer can do it here.
    case possible
    case on
    /// The old size is back or was never touched. `Why` only when the phone did not ask for it.
    case off(Why?)

    public enum Why: String, Equatable, Sendable {
        /// Somebody gave the window another size on the computer. That one counts.
        case changed
        case split, refused
        /// Nobody looked for a while. No refusal: whoever looks again asks again.
        case unseen
    }
}

/// Why a terminal closed. Each has its own sentence on the screen.
public enum TerminalEnd: Equatable, Sendable {
    /// Her program ended: what was typed after that went nowhere.
    case agentEnded
    /// The pane was split, replaced or closed.
    case paneChanged
    /// This phone was taken off the list.
    case revoked
    /// The line broke. A new terminal begins with the present picture.
    case lost
    case refused(AgentReach.Refusal)
    case other(String)
}

/// One live terminal, both ways. KOVAN draws the present picture at the start and again after a gap, so a missed
/// piece is never a hole. The bytes are for a terminal engine and for nothing else.
public protocol TerminalLink: AnyObject, Sendable {
    /// One reader. It ends after `.ended`.
    var events: AsyncStream<TerminalEvent> { get }
    /// `.present` comes once for each `show(true)`. Without it the next bytes have to do as the picture of now.
    var saysPresent: Bool { get }
    /// Keys of the person, and the engine's own answers to the program's questions, in the order they arise.
    func type(_ bytes: Data) async
    /// The same for keys that waited on the phone: `pressed` is when the person pressed them. What is too old when it
    /// reaches the computer is not typed.
    func type(_ bytes: Data, at pressed: Date) async
    func resize(_ size: TerminalSize) async
    /// Nobody sees it: the computer draws it only now and then.
    func show(_ visible: Bool) async
    /// Gives her window this size, and with nil the old one back. After a pause it has to be asked for anew.
    func fit(_ size: TerminalSize?) async
    /// All bytes drawn since the start. The computer waits when the phone is far behind.
    func drawn(_ total: Int) async
    func close()
}

extension TerminalLink {
    public var saysPresent: Bool { false }
    /// For a link whose computer cannot do it.
    public func fit(_ size: TerminalSize?) async {}

    /// For a link that types nowhere far away.
    public func type(_ bytes: Data, at pressed: Date) async { await type(bytes) }
}

/// A computer that speaks only contract version 1: it shows states and live terminals, and nobody types.
public struct ReadOnlySource: AgentSource {
    private let client: KovanClient
    public init(client: KovanClient) { self.client = client }

    /// Version 1 names a pane by its session and number. That is enough to look and never enough to type, so there is
    /// no process in it.
    public static func watching(session: String, pane: String) -> AgentReach {
        AgentReach(agent: AgentID(pin: pane + " " + session, process: nil), talk: false, refusal: .oldPairing)
    }

    public func read() async throws -> AgentReading {
        let (sessions, inbox) = await client.readSessionsAndInbox()
        return AgentReading(sessions: try sessions.get().data, inbox: try? inbox.get().data)
    }

    public func readParts() async -> ReadingParts {
        let (sessions, inbox) = await client.readSessionsAndInbox()
        return (sessions.map(\.data), inbox.map(\.data))
    }

    public func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
    public func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .notReady(.unknown) }

    public func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink {
        let parts = agent.pin.split(separator: " ", maxSplits: 1).map(String.init)
        guard parts.count == 2, parts[0].hasPrefix("%") else { throw KovanError.notFound }
        let client = client
        return ScreenLink { since, history in
            try await client.screen(session: parts[1], pane: parts[0], since: since, history: history).data
        }
    }
}

public extension AgentSource {
    func terminal(of agent: AgentID, size: TerminalSize) async throws -> any TerminalLink { try await terminal(of: agent, size: size, asShell: false) }
}
