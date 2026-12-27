import Foundation

/// Everything the screens need, wherever it comes from: a computer, or the sample hive.
public protocol AgentSource: Sendable {
    /// Prepared agents, for a person without a computer. The app says so on every page.
    var isSample: Bool { get }
    /// Which computer this is (`Pairing.computer`). Whatever the phone keeps about it is kept under this name.
    var computer: String { get }
    /// The name under which that computer knows this phone. Another pairing is another phone there. Empty: it has none.
    var device: String { get }
    /// Where the drafts and the messages on their way are kept.
    var memory: TalkMemory { get }

    /// One reading of all agents.
    func read() async throws -> AgentReading
    /// The same in two parts, each with its own error: a failed list never hides an inbox that arrived.
    func readParts() async -> ReadingParts
    /// The last reading is kept in memory, so that an unchanged one costs a line. Nobody looks now: it goes, and the next one is whole.
    func forgetReading()
    /// Throws `TalkError`, or `KovanError` when the computer does not answer.
    func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage
    /// What can be written to her with a "/" in front. Nil: this computer has no list of it.
    func commands(of agent: AgentID) async throws -> [HerCommand]?
    /// Never throws: a broken line is `.noAnswer`, and the same id may be sent again.
    func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult
    /// The same with files that this computer has already.
    func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult
    /// The same, also in the middle of her work: she stops what she says and reads it, and a command goes on behind her. Only where
    /// `AgentReach.takesNow` says so.
    func sayNow(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult
    /// The same, and the computer keeps it when she is not free. Only where `AgentReach.keeps` says so. `now`: as with `sayNow`.
    func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID], keep: Keep, now: Bool) async -> SayResult
    /// What waits there or came back, for all agents. Nil: this computer keeps no messages.
    func kept() async throws -> KeptList?
    /// Takes back what waits there, or takes away the word that it came back. Never throws.
    func dropKept(_ id: UUID) async -> DropResult

    /// What stood in her terminal. Nil: this computer does not hand it out.
    func oldLines(of agent: AgentID) async throws -> OldLines?

    /// Nil: this computer takes no files.
    func fileLimits() async throws -> FileLimits?
    /// Never throws. The same id with the same bytes is the same file.
    func put(_ data: Data, name: String, id: UUID) async -> PutResult
    /// The computer throws it away. When the word is lost it goes by itself after some days.
    func forgetFile(_ id: UUID) async
    /// The copy of a file that she has given to the person. Never throws.
    func given(_ file: GivenFile) async -> GivenResult
    /// Her own file stays where it is. True: the computer has the copy no more.
    func forgetGiven(_ id: String) async -> Bool
    /// `asShell`: the computer said that this is a plain shell. It opens it again then, whoever stands in front now.
    func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink
    /// The choice `n` of the question with this hash. Never throws, and the same id counts only once.
    func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult

    /// Both throw `TasksError.oldHost` when the computer knows no tasks.
    func projects() async throws -> [Project]
    /// Newest first.
    func tasks() async throws -> [HiveTask]
    /// What the agents did behind this place in the computer's book; without one, during the last day.
    func happened(after cursor: String?) async throws -> HappenedReading
    /// The computer chooses who does it. The same id again is the same task.
    func give(_ text: String, in project: String, id: UUID) async -> GiveResult
    /// The same with files that this computer has already. Only for one whose `FileLimits` say `withTasks`.
    func give(_ text: String, in project: String, id: UUID, files: [UUID]) async -> GiveResult
    /// Takes back what nobody has begun.
    func drop(_ task: UUID) async -> RemoveResult
    /// Deletes what is over, with its text and the answer.
    func forget(_ task: UUID) async -> RemoveResult

    /// What is not committed in her folder. Both throw `ChangesError`.
    func changes(of agent: AgentID) async throws -> Changes
    /// One file of that list by its id.
    func change(_ file: ChangedFile.ID, of agent: AgentID) async throws -> Change

    /// The two lists that the owner names for this phone. Both throw `BoardError`.
    func board() async throws -> Board
    func feed(_ part: FeedPart) async throws -> Feed

    /// The names of the computers to which this one can bring the phone. None with an older one, or where the owner named none.
    func machines() async throws -> [String]
    /// `id` belongs to one wish: the same id gives the same answer, and never a second code.
    func introduce(_ name: String, id: UUID) async -> IntroduceResult

    /// Stops the turn with this name and no other. Never throws, and the same id presses only once.
    func stop(_ turn: String, of agent: AgentID, id: UUID) async -> StopResult
    /// Starts a new agent in this folder. The same `id` again starts none.
    func begin(in project: String, id: UUID) async -> BeginResult
    /// Ends her program. `seen`: how she stood when the person looked (`AgentReach.moment`); else she is left alone.
    func close(_ agent: AgentID, seen: String, id: UUID) async -> CloseResult

    /// Alerts for this phone: where Apple finds it, for which app, and the key that seals them. The same again is no harm.
    func wantAlerts(at address: String, app: String, key: AlertKey) async -> AlertAnswer
    /// How it stands, and whether this computer can send any at all. It changes nothing.
    func alerts() async -> AlertAnswer
    /// The computer forgets the address and the key.
    func alertsOff() async -> AlertAnswer
    func tryAlert() async -> AlertTrial
    /// Nil in `passes`: an older computer, which knows no ways.
    func alertWord() async -> AlertWord
    /// As above, and `by` whom they may go when this computer has no key of its own.
    func wantAlerts(at address: String, app: String, key: AlertKey, by: AlertHelper?) async -> AlertWord
    /// Whoever brings this slip may wake this phone, for the alerts of `computer`.
    func giveSlip(_ slip: String, for computer: String, name: String, address: String, app: String) async -> AlertAnswer
    /// True when this computer has said that it passes nothing on for `computer` any more.
    func endSlip(for computer: String) async -> Bool
    /// For whom this computer passes alerts on. Nil: it has not answered, or it is an older one.
    func passesFor() async -> [PassedOn]?
    func endPassing(_ row: PassedOn.ID) async -> Bool

    /// One look at the connection. Nil: there is none, as in the sample hive, or the pairing is one of version 1.
    func checkConnection() async -> ConnectionReport?
}

public typealias ReadingParts = (sessions: Result<[SessionGroup], KovanError>, inbox: Result<InboxReport, KovanError>)

extension AgentSource {
    public var isSample: Bool { false }
    public var computer: String { "" }
    public var device: String { "" }
    public var memory: TalkMemory { .standard(of: computer) }

    public func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult {
        files.isEmpty ? await say(text, to: agent, id: id) : .noFile
    }
    public func sayNow(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult { await say(text, to: agent, id: id, files: files) }
    public func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID], keep: Keep, now: Bool) async -> SayResult {
        now ? await sayNow(text, to: agent, id: id, files: files) : await say(text, to: agent, id: id, files: files)
    }
    public func kept() async throws -> KeptList? { nil }
    public func dropKept(_ id: UUID) async -> DropResult { .begun }
    public func commands(of agent: AgentID) async throws -> [HerCommand]? { nil }
    public func oldLines(of agent: AgentID) async throws -> OldLines? { nil }
    public func fileLimits() async throws -> FileLimits? { nil }
    public func put(_ data: Data, name: String, id: UUID) async -> PutResult { .notAllowed }
    public func forgetFile(_ id: UUID) async {}
    public func given(_ file: GivenFile) async -> GivenResult { .gone }
    public func forgetGiven(_ id: String) async -> Bool { false }

    public func projects() async throws -> [Project] { throw TasksError.oldHost }
    public func tasks() async throws -> [HiveTask] { throw TasksError.oldHost }
    public func happened(after cursor: String?) async throws -> HappenedReading { throw TasksError.oldHost }
    public func give(_ text: String, in project: String, id: UUID) async -> GiveResult { .notAllowed }
    public func give(_ text: String, in project: String, id: UUID, files: [UUID]) async -> GiveResult {
        files.isEmpty ? await give(text, in: project, id: id) : .noFile
    }
    public func drop(_ task: UUID) async -> RemoveResult { .notAllowed }
    public func forget(_ task: UUID) async -> RemoveResult { .notAllowed }

    /// A source that only shows.
    public func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult { .notPossible }
    public func stop(_ turn: String, of agent: AgentID, id: UUID) async -> StopResult { .notPossible }
    public func begin(in project: String, id: UUID) async -> BeginResult { .oldHost }
    public func changes(of agent: AgentID) async throws -> Changes { throw ChangesError.oldHost }
    public func change(_ file: ChangedFile.ID, of agent: AgentID) async throws -> Change { throw ChangesError.oldHost }
    public func board() async throws -> Board { throw BoardError.none }
    public func feed(_ part: FeedPart) async throws -> Feed { throw BoardError.none }
    public func machines() async throws -> [String] { [] }
    public func introduce(_ name: String, id: UUID) async -> IntroduceResult { .notAllowed }
    public func close(_ agent: AgentID, seen: String, id: UUID) async -> CloseResult { .notPossible }
    public func wantAlerts(at address: String, app: String, key: AlertKey) async -> AlertAnswer { .oldHost }
    public func alerts() async -> AlertAnswer { .oldHost }
    public func alertsOff() async -> AlertAnswer { .oldHost }
    public func tryAlert() async -> AlertTrial { .notReady(.off) }
    public func alertWord() async -> AlertWord { AlertWord(await alerts()) }
    public func wantAlerts(at address: String, app: String, key: AlertKey, by: AlertHelper?) async -> AlertWord {
        AlertWord(await wantAlerts(at: address, app: app, key: key))
    }
    public func giveSlip(_ slip: String, for computer: String, name: String, address: String, app: String) async -> AlertAnswer { .oldHost }
    public func endSlip(for computer: String) async -> Bool { false }
    public func passesFor() async -> [PassedOn]? { nil }
    public func endPassing(_ row: PassedOn.ID) async -> Bool { false }
    public func checkConnection() async -> ConnectionReport? { nil }

    public func forgetReading() {}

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

    /// The computer has looked anew at this time, and nothing has happened but the time.
    func still(at ms: Int64) -> AgentReading { AgentReading(sessions: sessions, inbox: inbox?.still(at: ms)) }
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
    public let computer: String
    public init(client: KovanClient, computer: String = "") { (self.client, self.computer) = (client, computer) }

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
