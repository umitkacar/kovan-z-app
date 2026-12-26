import Foundation

/// A folder on the computer in which agents work or have worked. The phone knows its id and never sends a path.
public struct Project: Decodable, Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    /// Where it lies, as a person writes it: "~/work/garden".
    public let place: String
    public let agents: Int
    public let last: Date?
    /// Whether an agent asks here before she acts. False: she works without asking. Nil: the computer cannot tell.
    public let asks: Bool?

    enum CodingKeys: String, CodingKey { case id, name, place = "where", agents, last = "last_ms", asks }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = Display.clean(try c.decode(String.self, forKey: .name))
        place = Display.clean((try? c.decode(String.self, forKey: .place)) ?? "")
        agents = (try? c.decode(Int.self, forKey: .agents)) ?? 0
        last = (try? c.decode(Double.self, forKey: .last)).map { Date(timeIntervalSince1970: $0 / 1000) }
        asks = try? c.decode(Bool.self, forKey: .asks)
    }

    init(id: String, name: String, place: String, agents: Int, last: Date?, asks: Bool?) {
        (self.id, self.name, self.place, self.agents, self.last, self.asks) = (id, name, place, agents, last, asks)
    }
}

/// One text for an agent. Its state is read by the computer from what she really does; nobody sets it by hand.
public struct HiveTask: Decodable, Identifiable, Equatable, Sendable {
    public enum State: String, Sendable, CaseIterable {
        case needsYou = "needs_you", working, waiting, done, unknown
    }

    /// Why a task waits, or why nobody knows what became of it.
    public enum Why: String, Sendable {
        /// She works on something else; the person at the computer has begun to write there; a new agent starts.
        case busy, draft, starting
        /// Claude Code asks at the computer whether this folder can be trusted.
        case trust
        /// Enough agents were started by tasks already.
        case full
        /// She ended before anybody saw the end of the turn.
        case ended
        /// It has waited for a day.
        case late
        /// The computer stopped in the middle: nobody knows whether the text was typed.
        case uncertain
        /// The phone that gave it was taken off the list, or the owner allows no typing any more.
        case refused
        /// One of its files was taken out of the folder at the computer. Nothing was typed.
        case noFile = "no_file"
        /// Her conversation was begun anew (`/clear`). `wasTyped` says whether she had the task by then.
        case cleared
        case other
    }

    public struct Agent: Decodable, Equatable, Sendable {
        public let name: String, pin: String, process: String?
        public var id: AgentID { AgentID(pin: pin, process: process) }
        init(name: String, pin: String, process: String?) { (self.name, self.pin, self.process) = (name, pin, process) }
    }

    public let id: UUID
    public let project: String
    public let text: String
    public let state: State
    public let why: Why?
    public let agent: Agent?
    public let made: Date
    /// Since when it is in this state.
    public let since: Date
    /// The last thing she said in it.
    public let result: String?
    public let isResultCut: Bool
    /// What went along with the text, by its names.
    public let files: [TalkItem.File]
    /// It was given to her. Nil: an older computer does not say it.
    public let wasTyped: Bool?
    /// False: the computer named a state that this app does not know. It may well be one in which she still works.
    private let isKnown: Bool

    enum CodingKeys: String, CodingKey {
        case id, project, text, state, why, agent, result, files, made = "made_ms", since = "since_ms", isResultCut = "result_cut", wasTyped = "typed"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(UUID.self, forKey: .id)
        project = try c.decode(String.self, forKey: .project)
        text = TalkText.clean(try c.decode(String.self, forKey: .text))
        // A state of tomorrow is one that this app cannot read. It is never taken for done.
        let known = State(rawValue: try c.decode(String.self, forKey: .state))
        (state, isKnown) = (known ?? .unknown, known != nil)
        why = try c.decodeIfPresent(String.self, forKey: .why).map { Why(rawValue: $0) ?? .other }
        agent = try c.decodeIfPresent(Agent.self, forKey: .agent)
        let made = Date(timeIntervalSince1970: try c.decode(Double.self, forKey: .made) / 1000)
        self.made = made
        since = (try? c.decode(Double.self, forKey: .since)).map { Date(timeIntervalSince1970: $0 / 1000) } ?? made
        result = try c.decodeIfPresent(String.self, forKey: .result).map(TalkText.clean)
        isResultCut = (try? c.decode(Bool.self, forKey: .isResultCut)) ?? false
        files = TalkItem.files(c, .files)
        wasTyped = (try? c.decodeIfPresent(Bool.self, forKey: .wasTyped)) ?? nil
    }

    init(id: UUID, project: String, text: String, state: State, why: Why?, agent: Agent?, made: Date, since: Date, result: String?, wasTyped: Bool? = nil) {
        self.wasTyped = wasTyped
        (self.id, self.project, self.text, self.state, self.why) = (id, project, text, state, why)
        (self.agent, self.made, self.since, self.result, isResultCut, isKnown) = (agent, made, since, result, false, true)
        files = []
    }

    /// Nobody has begun it: it can be taken back.
    public var canBeDropped: Bool { state == .waiting }
    /// It is over: it can be deleted, with its text and her answer.
    public var canBeForgotten: Bool { isKnown && (state == .done || state == .unknown) }

    /// At most this many letters; the same limit as for a message.
    public static let longest = 4000
}

/// What became of a new task.
public enum GiveResult: Equatable, Sendable {
    case given(HiveTask)
    /// Nothing was started.
    case noProject, badText, tooMany, notAllowed, clock
    /// Nothing was started: the tap was too old.
    case late
    /// Nothing has left the phone: its own key did not sign. It does so again when the phone has been unlocked.
    case unsigned
    /// The computer has not got all of its files any more.
    case noFile
    /// Claude Code is not found there.
    case noClaude
    /// The line broke before the word came. The same id may be sent again: it makes one task only.
    case noAnswer
}

/// What became of taking a task back, or of deleting it.
public enum RemoveResult: Equatable, Sendable {
    case removed
    /// Too late to take it back, or too early to delete it.
    case underway
    case notAllowed
    case noAnswer
}

/// Why there are no tasks to show.
public enum TasksError: Error, Equatable, Sendable {
    /// The program on the computer is older than tasks.
    case oldHost
    /// Nothing has left the phone: its own key did not sign. The computer has not been asked, so nothing is said about it.
    case unsigned
}
