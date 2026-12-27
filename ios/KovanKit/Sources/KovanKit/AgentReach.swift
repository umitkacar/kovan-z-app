import Foundation

/// Which agent: KOVAN's pin of the pane and the program that runs in it. A pane outlives its agents, so only both
/// together name one. The two texts are the computer's own; the phone compares them and sends them back unread.
public struct AgentID: Hashable, Codable, Sendable {
    public let pin: String
    /// Nil: the computer is not certain which program runs there. Then nothing is typed.
    public let process: String?

    public init(pin: String, process: String?) {
        self.pin = pin
        self.process = process
    }
}

/// What a phone can do with an agent beside seeing her state. Contract version 2 adds it to a pane as `reach`;
/// a version 1 pane has none.
public struct AgentReach: Equatable, Sendable, Decodable {
    /// Why nobody can type to her from here. A word this app does not know reads as `.unknown`.
    public enum Refusal: String, Sendable, Decodable {
        /// Her window has more panes, and keys could reach another one.
        case split
        /// The owner of the server allows nobody to type.
        case managed
        /// The program in the pane is not certain.
        case noProcess = "no_process"
        /// The KOVAN on the computer is too old for it.
        case oldCore = "old_core"
        /// This phone was paired only to look (contract version 1). The phone says it, no computer sends it.
        case oldPairing = "old_pairing"
        case unknown

        public init(from decoder: Decoder) throws {
            self = Refusal(rawValue: try decoder.singleValueContainer().decode(String.self)) ?? .unknown
        }
    }

    public let agent: AgentID
    /// Her own record of the talk was found, and it is hers for certain.
    public let talk: Bool
    /// Nil: typing is possible.
    public let refusal: Refusal?
    /// A question stands on her screen: a message now would answer it. True also when it could not be read.
    public let asks: Bool
    /// The question itself, when the computer can name it and this app can read it.
    public let question: Question?
    /// The last lines of her screen while she waits, for a question that nobody could name.
    public let screen: [String]
    /// The name of the turn in which she works now. Nil while she does not, and with a computer that cannot stop her.
    public let turn: String?
    /// One word of the computer for how she stands at this moment: at rest, at work, with a question, with a program behind
    /// her. Another word means that something has happened, also when she looks the same. The phone gives it back as it is.
    public let moment: String?
    /// The computer can end her from here. Only a true says so, and only with the word above: without it nobody could tell
    /// whether she still stands as the person saw her.
    public let closes: Bool
    /// A program that she started runs behind her, also while she seems to rest. It ends with her.
    public let background: Bool
    /// She works, and the computer can hand her a message in the middle of it. Only a true says so.
    public let takesNow: Bool
    /// Why no message can go in the middle of her work, when that is for her version of Claude Code or the owner's keys alone. Nil: it can, or
    /// there is another reason, or the computer said a word that this app does not know.
    public enum NowWhy: String, Sendable {
        /// The computer's list does not have it, also when a message at rest has gone well with it.
        case untried
        case fails
        case ownKeys = "own_keys"
    }
    public let nowWhy: NowWhy?
    /// The computer takes a message for her also when she is not free, and gives it to her later. Only a true says so.
    public let keeps: Bool
    /// Where she works, as a person writes it: "~/work/garden".
    public let folder: String?
    /// Nil: nobody can tell in which project she works, or the computer is older.
    public let project: ProjectWord?

    /// When she had her last word, by the computer's clock, while she is done. Another number is another end. Nil: she is not done,
    /// or the computer cannot say it.
    public let doneMS: Int64?

    /// Keys can go to her terminal. A message needs more: see `asks`.
    public var canType: Bool { refusal == nil && !agent.pin.isEmpty && !(agent.process ?? "").isEmpty }

    public init(agent: AgentID, talk: Bool, refusal: Refusal? = nil, asks: Bool = false, question: Question? = nil, screen: [String] = [],
                turn: String? = nil, moment: String? = nil, closes: Bool = false, background: Bool = false, folder: String? = nil,
                project: ProjectWord? = nil, doneMS: Int64? = nil, takesNow: Bool = false, keeps: Bool = false, nowWhy: NowWhy? = nil) {
        self.nowWhy = nowWhy
        self.keeps = keeps
        self.takesNow = takesNow
        self.agent = agent
        self.talk = talk
        self.refusal = refusal
        self.asks = asks || question != nil
        self.question = question
        self.screen = screen
        self.turn = turn
        self.moment = moment
        self.closes = closes && moment != nil
        self.background = background
        self.folder = folder
        self.project = project
        self.doneMS = doneMS
    }

    enum CodingKeys: String, CodingKey {
        case pin, process, talk, refusal, question, screen, turn, closes, background, moment, folder, project, now, keeps
        case nowWhy = "now_why"
        case doneMS = "done_ms"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        agent = AgentID(pin: try c.decode(String.self, forKey: .pin), process: try c.decodeIfPresent(String.self, forKey: .process))
        // Only a JSON true opens a talk.
        talk = (try? c.decodeIfPresent(Bool.self, forKey: .talk)) == true
        // A refusal that cannot be read is still a refusal.
        refusal = c.contains(.refusal) && !((try? c.decodeNil(forKey: .refusal)) ?? false)
            ? (try? c.decode(Refusal.self, forKey: .refusal)) ?? .unknown : nil
        // A question that is there and cannot be read is still a question: nobody writes a message over it.
        asks = c.contains(.question) && !((try? c.decodeNil(forKey: .question)) ?? false)
        question = try? c.decodeIfPresent(Question.self, forKey: .question)
        screen = (try? c.decodeIfPresent([String].self, forKey: .screen)) ?? []
        turn = ((try? c.decodeIfPresent(String.self, forKey: .turn)) ?? nil).flatMap { $0.isEmpty ? nil : $0 }
        moment = ((try? c.decodeIfPresent(String.self, forKey: .moment)) ?? nil).flatMap { $0.isEmpty ? nil : $0 }
        closes = (try? c.decodeIfPresent(Bool.self, forKey: .closes)) == true && moment != nil
        background = (try? c.decodeIfPresent(Bool.self, forKey: .background)) == true
        takesNow = (try? c.decodeIfPresent(Bool.self, forKey: .now)) == true
        nowWhy = ((try? c.decodeIfPresent(String.self, forKey: .nowWhy)) ?? nil).flatMap(NowWhy.init)
        keeps = (try? c.decodeIfPresent(Bool.self, forKey: .keeps)) == true
        folder = ((try? c.decodeIfPresent(String.self, forKey: .folder)) ?? nil).map(Display.clean).flatMap { $0.isEmpty ? nil : $0 }
        project = (try? c.decodeIfPresent(ProjectWord.self, forKey: .project)) ?? nil
        doneMS = (try? c.decodeIfPresent(Int64.self, forKey: .doneMS)) ?? nil
    }
}

/// In which project an agent works, as the computer says it: a word made out of the address of its remote, which leads nobody
/// back to the address. Two computers with the same word have the same project.
public struct ProjectWord: Equatable, Hashable, Sendable, Decodable {
    public let same: String
    /// Nil: none is checked out.
    public let branch: String?
    /// Something is not committed. Nil: the computer cannot tell.
    public let open: Bool?

    public init(same: String, branch: String? = nil, open: Bool? = nil) { (self.same, self.branch, self.open) = (same, branch, open) }

    enum CodingKeys: String, CodingKey { case same, branch, open }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        same = try c.decode(String.self, forKey: .same)
        guard same.utf8.count == 22, same.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || "-_".contains($0)) }) else {
            throw DecodingError.dataCorruptedError(forKey: .same, in: c, debugDescription: "no word of a project")
        }
        branch = ((try? c.decodeIfPresent(String.self, forKey: .branch)) ?? nil).map(Display.clean).flatMap { $0.isEmpty ? nil : $0 }
        open = (try? c.decodeIfPresent(Bool.self, forKey: .open)) ?? nil
    }
}

/// A question an agent asks, as data. An answer names its `hash`, so it can never reach another question.
public struct Question: Equatable, Sendable, Decodable, Identifiable {
    public struct Choice: Equatable, Sendable, Decodable, Identifiable {
        public enum Role: String, Sendable, Decodable {
            case allow, always, deny, other
            public init(from decoder: Decoder) throws {
                self = Role(rawValue: try decoder.singleValueContainer().decode(String.self)) ?? .other
            }
        }
        public let n: Int
        public let label: String
        public let role: Role
        public var id: Int { n }
        /// It holds for ever, so one tap is not enough.
        public var asksOnceMore: Bool { role == .always }

        public init(n: Int, label: String, role: Role) {
            self.n = n
            self.label = label
            self.role = role
        }
    }

    public let hash: String
    public let title: String
    /// What she asks for. Nil: an older computer, which knew permissions alone.
    public let kind: String?
    /// `command` is something that a yes lets run, and has to look like it. Her own question and a plan stand there as well, and nothing of them
    /// runs. Of a kind that this app does not know nobody can say it, so whatever could be allowed counts as one.
    public var runs: Bool {
        switch kind {
        case nil, "permission": true
        case "choice", "plan": false
        default: isAnswerable && canBeAllowed && choices.contains { $0.role != .deny }
        }
    }
    /// Her own words about it. She can write anything over any command, so it is never the head of a question.
    public let detail: String?
    /// The command she wants to run, whole. An allowed command is one the person could read.
    public let command: String?
    /// What in the command is the computer's own and not hers.
    let ownWords: [OwnWord]
    /// The name of a session alone is why nobody can allow it here. Another name for that session helps.
    public let isStoppedByASessionsName: Bool
    /// The computer sent only the beginning of the command.
    public let isCut: Bool
    /// The computer put something else in the place of signs that cannot be shown.
    public let isAltered: Bool
    /// False: the computer cannot carry an answer to this question. Only the terminal can.
    public let isAnswerable: Bool
    /// Words of the command that read as something else than they are. The computer finds them, and the card says so; it
    /// forbids nothing.
    public let lookAlikes: LookAlikes
    public let choices: [Choice]
    public var id: String { hash }

    /// Everything on the glass is, sign for sign, what she asked. A text with hidden signs looks different from what it
    /// says, and nobody can allow what cannot be read.
    public var canBeAllowed: Bool {
        guard !isCut, !isAltered else { return false }
        return ([title, detail, command].compactMap { $0 } + choices.map(\.label)).allSatisfy {
            TalkText.clean($0) == $0.replacingOccurrences(of: "\t", with: "    ") && Marks.stayInTheirLine($0)
        }
    }

    /// One yes, one no, at most one "for good", and nothing else: then the two words "Allow" and "Deny" say it all. With a
    /// second one of a kind, or one of another, every choice is shown with its own words, or one would be left out.
    public var isPlainPermission: Bool {
        func count(_ role: Choice.Role) -> Int { choices.count { $0.role == role } }
        return count(.allow) == 1 && count(.deny) == 1 && count(.always) <= 1 && count(.other) == 0
    }

    /// The choices that may go from here. To a question that nobody can read whole there is only a no: a choice of a
    /// kind that this app does not know could be a yes.
    public var open: [Choice] { !isAnswerable ? [] : canBeAllowed ? choices : choices.filter { $0.role == .deny } }

    public init(hash: String, title: String, detail: String? = nil, command: String? = nil, isCut: Bool = false, isAltered: Bool = false, isAnswerable: Bool = true,
                kind: String? = nil, lookAlikes: LookAlikes = .none, ownWords: [OwnWord] = [], choices: [Choice]) {
        (self.ownWords, isStoppedByASessionsName) = (ownWords, false)
        self.kind = kind
        (self.isCut, self.isAltered, self.isAnswerable, self.lookAlikes) = (isCut, isAltered, isAnswerable, lookAlikes)
        self.hash = hash
        self.title = title
        self.detail = detail
        self.command = command
        self.choices = choices
    }

    enum CodingKeys: String, CodingKey { case hash, title, kind, detail, command, choices, answerable, isAltered = "command_altered", isCut = "command_cut", lookAlikes = "look_alikes", ownWords = "own_words", alteredBy = "altered_by" }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        hash = try c.decode(String.self, forKey: .hash)
        title = try c.decode(String.self, forKey: .title)
        kind = (try? c.decodeIfPresent(String.self, forKey: .kind)) ?? nil
        detail = try c.decodeIfPresent(String.self, forKey: .detail)
        command = try c.decodeIfPresent(String.self, forKey: .command)
        choices = try c.decode([Choice].self, forKey: .choices)
        // A command is whole and as she wrote it only when the computer says both.
        isCut = command != nil && (try? c.decode(Bool.self, forKey: .isCut)) != false
        isAltered = command != nil && (try? c.decode(Bool.self, forKey: .isAltered)) != false
        // Only a computer that says so takes an answer.
        isAnswerable = (try? c.decodeIfPresent(Bool.self, forKey: .answerable)) == true
        lookAlikes = c.lookAlikes(.lookAlikes)
        // One that this app does not understand stays as it is written, and the others count all the same.
        ownWords = ((try? c.decodeIfPresent([OwnWord.Read].self, forKey: .ownWords)) ?? nil)?.compactMap(\.word) ?? []
        isStoppedByASessionsName = ((try? c.decodeIfPresent(String.self, forKey: .alteredBy)) ?? nil) == "session_name"
    }
}
