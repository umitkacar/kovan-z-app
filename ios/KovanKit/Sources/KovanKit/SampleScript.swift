import Foundation

/// The sample hive a person can look around in before any computer is connected.
/// Only data: who is there, what was said, one question with an outcome for each answer, and terminals that move.
public struct SampleScript: Decodable, Sendable {
    public enum Language: String, Sendable, CaseIterable { case en, tr }

    /// A text in both languages. A missing one fails the decoding, so it can never reach a screen.
    public struct Text: Decodable, Equatable, Sendable {
        public let en: String
        public let tr: String
        public subscript(language: Language) -> String { language == .tr ? tr : en }
    }

    /// What she did between two sentences, as numbers and steps.
    public struct Work: Decodable, Equatable, Sendable {
        public struct Step: Decodable, Equatable, Sendable {
            public let tool: String
            public let title: Text
        }
        public let read: Int, edited: Int, ran: Int, other: Int
        public let steps: [Step]
    }

    public struct Line: Decodable, Equatable, Sendable {
        public enum Who: String, Decodable, Sendable { case me, agent }
        public let agoS: Int
        public let who: Who
        public let text: Text?
        public let work: Work?
        /// The text goes on, but only its beginning is here.
        public let isCut: Bool
        private enum CodingKeys: String, CodingKey { case agoS = "ago_s", who, text, work, cut }
        public init(from decoder: Decoder) throws {
            let row = try decoder.container(keyedBy: CodingKeys.self)
            agoS = try row.decode(Int.self, forKey: .agoS)
            who = try row.decode(Who.self, forKey: .who)
            text = try row.decodeIfPresent(Text.self, forKey: .text)
            work = try row.decodeIfPresent(Work.self, forKey: .work)
            isCut = try row.decodeIfPresent(Bool.self, forKey: .cut) ?? false
        }
    }

    public struct Outcome: Decodable, Equatable, Sendable {
        public let state: PaneState
        public let task: Text
        public let talk: [Line]
        /// Only for work that ends by itself: how long after the start.
        public let afterS: Int?
        private enum CodingKeys: String, CodingKey { case state, task, talk, afterS = "after_s" }
    }

    public struct Choice: Decodable, Equatable, Sendable {
        public let n: Int
        public let role: String
        public let label: Text
        let then: Then

        enum Then: Decodable, Equatable, Sendable {
            case outcome(Outcome), sameAs(Int)
            private enum CodingKeys: String, CodingKey { case sameAs = "same_as" }
            init(from decoder: Decoder) throws {
                if let n = try decoder.container(keyedBy: CodingKeys.self).decodeIfPresent(Int.self, forKey: .sameAs) {
                    self = .sameAs(n)
                } else {
                    self = .outcome(try Outcome(from: decoder))
                }
            }
        }
    }

    public struct Question: Decodable, Equatable, Sendable {
        public let title: Text
        public let command: String
        public let choices: [Choice]

        /// What happens after an answer; nil when there is no such answer.
        public func outcome(of n: Int) -> Outcome? {
            switch choices.first(where: { $0.n == n })?.then {
            case .outcome(let outcome): return outcome
            case .sameAs(let other):
                // One step only: a script that points in a circle ends here instead of running for ever.
                guard case .outcome(let outcome)? = choices.first(where: { $0.n == other })?.then else { return nil }
                return outcome
            case nil: return nil
            }
        }
    }

    public struct Stretch: Decodable, Equatable, Sendable {
        public let state: PaneState
        public let minutes: Int
        public init(from decoder: Decoder) throws {
            var row = try decoder.unkeyedContainer()
            state = try row.decode(PaneState.self)
            minutes = try row.decode(Int.self)
        }
    }

    public struct Recap: Decodable, Equatable, Sendable {
        public let line: Text
        public let bar: [Stretch]
    }

    /// A folder in which a visitor can start an agent.
    public struct Folder: Decodable, Equatable, Sendable {
        public let name: String, place: String
        public let asks: Bool?
        private enum CodingKeys: String, CodingKey { case name, place = "where", asks }
    }

    /// A text file that she gave before the visitor came.
    public struct Gift: Decodable, Equatable, Sendable {
        public let agoS: Int
        public let name: Text
        public let text: Text
        private enum CodingKeys: String, CodingKey { case agoS = "ago_s", name, text }
    }

    public struct Agent: Decodable, Equatable, Sendable {
        public internal(set) var name: String
        public let program: String
        public let state: PaneState
        public let task: Text
        public let talk: [Line]
        public let gives: [Gift]
        public let question: Question?
        /// She works, and this is how it ends while the visitor looks. Without it a message would wait for ever.
        public let finishes: Outcome?
        /// What she answers to anything a person writes; nil when nothing can be sent to her.
        public let reply: Text?
        /// Why nothing can be sent, in the words of the contract (`agent_ended`, `not_ready`).
        public let refusal: String?
        /// False when there is no log of a talk: only the terminal can be shown.
        public let hasTalk: Bool
        public let recap: Recap
        let terminal: [Beat]
        private enum CodingKeys: String, CodingKey {
            case name, program, state, task, talk, gives, question, finishes, reply, recap, terminal, refusal = "sends", hasTalk = "talk_available"
        }
        public init(from decoder: Decoder) throws {
            let row = try decoder.container(keyedBy: CodingKeys.self)
            name = try row.decode(String.self, forKey: .name)
            program = try row.decode(String.self, forKey: .program)
            state = try row.decode(PaneState.self, forKey: .state)
            task = try row.decode(Text.self, forKey: .task)
            talk = try row.decode([Line].self, forKey: .talk)
            gives = try row.decodeIfPresent([Gift].self, forKey: .gives) ?? []
            question = try row.decodeIfPresent(Question.self, forKey: .question)
            finishes = try row.decodeIfPresent(Outcome.self, forKey: .finishes)
            reply = try row.decodeIfPresent(Text.self, forKey: .reply)
            refusal = try row.decodeIfPresent(String.self, forKey: .refusal)
            hasTalk = try row.decodeIfPresent(Bool.self, forKey: .hasTalk) ?? true
            recap = try row.decode(Recap.self, forKey: .recap)
            terminal = try row.decode([Beat].self, forKey: .terminal)
            guard (reply == nil) != (refusal == nil) else {
                throw DecodingError.dataCorruptedError(forKey: .reply, in: row, debugDescription: "\(name): a reply or a refusal, not both and not none")
            }
        }
    }

    /// One moment of a terminal: a pause in milliseconds and what is printed after it, or something that goes on.
    enum Beat: Decodable, Equatable, Sendable {
        case print(afterMs: Int, [Piece])
        case spin(seconds: Int)
        case count(to: Int)

        enum Piece: Decodable, Equatable, Sendable {
            case plain(String), text(Text)
            init(from decoder: Decoder) throws {
                if let plain = try? decoder.singleValueContainer().decode(String.self) { self = .plain(plain) }
                else { self = .text(try Text(from: decoder)) }
            }
        }

        init(from decoder: Decoder) throws {
            var row = try decoder.unkeyedContainer()
            if let verb = try? row.decode(String.self) {
                let n = try row.decode(Int.self)
                switch verb {
                case "spin" where n > 0: self = .spin(seconds: n)
                case "count" where n > 0: self = .count(to: n)
                default: throw DecodingError.dataCorruptedError(in: row, debugDescription: "unknown beat \(verb) \(n)")
                }
                return
            }
            let pause = try row.decode(Int.self)
            var pieces: [Piece] = []
            while !row.isAtEnd { pieces.append(try row.decode(Piece.self)) }
            self = .print(afterMs: pause, pieces)
        }
    }

    public let version: Int
    public let computer: Text
    public let session: String
    public let agents: [Agent]
    /// An ended agent, one without a talk and a cut text: for tests and pictures, never in the visitor's hive.
    public let extras: [Agent]
    public let projects: [Folder]
    /// Whoever a visitor starts. She gets the name of her folder.
    let newcomer: Agent
    /// By agent. The list is made of the files themselves.
    let changes: [String: Prepared]
    struct Prepared: Decodable, Sendable { let list: Changes, files: [Change] }
    let spinText: Text
    let countText: Text
    private enum CodingKeys: String, CodingKey {
        case version, computer, session, agents, extras, projects, newcomer, changes, spinText = "spin_text", countText = "count_text"
    }

    /// The script that ships with the app.
    public static func bundled() throws -> SampleScript {
        guard let url = Bundle.module.url(forResource: "sample-hive", withExtension: "json") else {
            throw CocoaError(.fileNoSuchFile)
        }
        return try JSONDecoder().decode(SampleScript.self, from: Data(contentsOf: url))
    }
}

/// What a sample terminal shows at a moment. A function of time only: a person who comes back gets the picture
/// of now, and a test or a store picture can ask for any moment without waiting.
public struct SampleTerminal: Sendable {
    public struct Frame: Equatable, Sendable {
        /// Printed for good.
        public var printed = ""
        /// The line that still changes. It clears itself first, so it can be sent again and again.
        public var moving = ""
        public init() {}

        /// What a terminal that shows `old` still needs in order to show this frame.
        public func bytes(after old: Frame) -> [UInt8] {
            guard self != old else { return [] }
            // A moving line that is gone leaves nothing behind.
            let cleared = moving.isEmpty && !old.moving.isEmpty ? clearLine : ""
            return Array(cleared.utf8) + Array(printed.utf8.dropFirst(old.printed.utf8.count)) + Array(moving.utf8)
        }
    }

    static let clearLine = "\r\u{1B}[2K"
    static let spinMs = 100
    static let countMs = 40
    static let wheel = ["✶", "✸", "✹", "✺", "✹", "✷"]

    let beats: [SampleScript.Beat]
    let language: SampleScript.Language
    let spinText: String
    let countText: String

    public init(_ agent: SampleScript.Agent, in script: SampleScript, language: SampleScript.Language) {
        beats = agent.terminal
        self.language = language
        spinText = script.spinText[language]
        countText = script.countText[language]
    }

    public func frame(at elapsed: Double) -> Frame {
        var left = elapsed.isFinite ? Int(min(max(0, elapsed), 86_400) * 1000) : 0
        var frame = Frame()
        for beat in beats {
            switch beat {
            case .print(let pause, let pieces):
                guard left >= pause else { return frame }
                left -= pause
                for piece in pieces {
                    switch piece {
                    case .plain(let plain): frame.printed += plain
                    case .text(let text): frame.printed += text[language]
                    }
                }
            case .spin(let seconds):
                // She goes on thinking: the wheel turns, and the seconds start again after each round.
                let turn = Self.wheel[left / Self.spinMs % Self.wheel.count]
                frame.moving = "\(Self.clearLine)\u{1B}[33m\(turn) \(spinText)\u{1B}[0m \(left / 1000 % seconds + 1) s"
                return frame
            case .count(let to):
                let done = min(to, left / Self.countMs)
                let line = "\(Self.clearLine)\(done)/\(to) \(countText)"
                guard done == to else {
                    frame.moving = line
                    return frame
                }
                left -= to * Self.countMs
                frame.printed += line + "\r\n"
            }
        }
        return frame
    }
}
