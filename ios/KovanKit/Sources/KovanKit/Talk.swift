import Foundation

/// One thing said or done in the talk with an agent.
public struct TalkItem: Identifiable, Equatable, Sendable, Decodable {
    public enum Who: String, Sendable, Decodable { case me, agent }

    public enum Body: Equatable, Sendable {
        /// `cut`: the computer shortened a very long text.
        case text(String, cut: Bool)
        /// What she did between two sentences, folded into one line.
        case work(TalkWork)
        /// Something a newer KOVAN knows and this app cannot show. The rest of the talk stays readable.
        case other
    }

    /// The same at every reading.
    public let id: String
    public let at: Date
    public let who: Who
    public let body: Body
    /// The id that `say` got for it, when this message came from a phone.
    public let said: UUID?
    /// What a phone sent along with it.
    public let files: [File]
    /// It was written earlier than it was typed, and she was told so. The computer leaves that line out of the words.
    public let written: Date?

    public struct File: Decodable, Equatable, Sendable {
        public let name: String
        public let kind: FileKind
        enum CodingKeys: CodingKey { case name, kind }
        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            (name, kind) = (Display.seen(try c.decode(String.self, forKey: .name)), try c.decode(FileKind.self, forKey: .kind))
        }
    }

    private struct Odd: Decodable {
        let file: File?
        init(from decoder: Decoder) throws { file = try? File(from: decoder) }
    }

    /// One entry that this app cannot read hides neither the others nor the words.
    static func files<Key>(_ c: KeyedDecodingContainer<Key>, _ key: Key) -> [File] {
        ((try? c.decodeIfPresent([Odd].self, forKey: key)) ?? []).compactMap(\.file)
    }

    public init(id: String, at: Date, who: Who, body: Body, said: UUID? = nil, written: Date? = nil) {
        files = []
        self.written = written
        self.id = id
        self.at = at
        self.who = who
        self.body = body
        self.said = said
    }

    enum CodingKeys: String, CodingKey {
        case id, who, text, cut, work, said, files
        case atMS = "at_ms", writtenMS = "written_ms"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        written = ((try? c.decodeIfPresent(Int64.self, forKey: .writtenMS)) ?? nil).map { Date(timeIntervalSince1970: Double($0) / 1000) }
        id = try c.decode(String.self, forKey: .id)
        at = Date(timeIntervalSince1970: Double(try c.decode(Int64.self, forKey: .atMS)) / 1000)
        who = try c.decode(Who.self, forKey: .who)
        if let work = try c.decodeIfPresent(TalkWork.self, forKey: .work) {
            body = .work(work)
        } else if let text = try c.decodeIfPresent(String.self, forKey: .text) {
            body = .text(text, cut: (try? c.decodeIfPresent(Bool.self, forKey: .cut)) == true)
        } else {
            body = .other
        }
        said = (try? c.decodeIfPresent(String.self, forKey: .said)).flatMap { UUID(uuidString: $0) }
        files = Self.files(c, .files)
    }
}

public struct TalkWork: Equatable, Sendable, Decodable {
    public struct Step: Equatable, Sendable, Decodable {
        public let tool: String
        public let title: String
        /// Nil: still running, or she did not say.
        public let ok: Bool?
        /// Somebody said No before it began, so it never ran.
        public let refused: Bool

        public init(tool: String, title: String, ok: Bool? = nil, refused: Bool = false) {
            (self.tool, self.title, self.ok, self.refused) = (tool, title, ok, refused)
        }

        enum CodingKeys: String, CodingKey { case tool, title, ok, refused }

        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            (tool, title) = (try c.decode(String.self, forKey: .tool), try c.decode(String.self, forKey: .title))
            ok = try c.decodeIfPresent(Bool.self, forKey: .ok)
            refused = (try? c.decodeIfPresent(Bool.self, forKey: .refused)) ?? false
        }
    }

    /// `failed` are those that ran and ended badly, `refused` those that never ran: in no other number, and not among the failed ones.
    public let read: Int, edited: Int, ran: Int, other: Int, failed: Int, refused: Int
    public let steps: [Step]

    public init(read: Int = 0, edited: Int = 0, ran: Int = 0, other: Int = 0, failed: Int = 0, refused: Int = 0, steps: [Step] = []) {
        (self.read, self.edited, self.ran, self.other, self.failed, self.refused) = (read, edited, ran, other, failed, refused)
        self.steps = steps
    }

    enum CodingKeys: String, CodingKey { case read, edited, ran, other, failed, refused, steps }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func count(_ key: CodingKeys) -> Int { max(0, (try? c.decodeIfPresent(Int.self, forKey: key)) ?? 0) }
        (read, edited, ran, other) = (count(.read), count(.edited), count(.ran), count(.other))
        // The computer counts a refused step among the failed ones too, for a phone that knows only those.
        (failed, refused) = (max(0, count(.failed) - count(.refused)), count(.refused))
        steps = (try? c.decodeIfPresent([Step].self, forKey: .steps)) ?? []
    }
}

/// A piece of a talk, oldest first.
public struct TalkPage: Equatable, Sendable, Decodable {
    /// Which record it comes from. Another source is another talk: never join the two.
    public let source: String
    /// Where the next `.newer` goes on.
    public let cursor: String
    public let items: [TalkItem]
    /// There is more before the first item.
    public let more: Bool
    /// What she is doing now, new at every reading. It becomes an item when something else follows it.
    public let doing: TalkWork?
    /// The files that she has given in this talk, all that the computer still has. Nil: it does not know such files.
    public let given: [GivenFile]?

    public init(source: String, cursor: String, items: [TalkItem], more: Bool, doing: TalkWork? = nil, given: [GivenFile]? = nil) {
        (self.doing, self.given) = (doing, given)
        self.source = source
        self.cursor = cursor
        self.items = items
        self.more = more
    }

    enum CodingKeys: String, CodingKey { case source, cursor, items, more, doing, given }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        source = try c.decode(String.self, forKey: .source)
        cursor = try c.decode(String.self, forKey: .cursor)
        items = try c.decode([TalkItem].self, forKey: .items)
        more = (try? c.decodeIfPresent(Bool.self, forKey: .more)) == true
        doing = try? c.decodeIfPresent(TalkWork.self, forKey: .doing)
        given = GivenFile.list(c, .given)
    }
}

public enum TalkPart: Equatable, Sendable {
    /// The end of the talk.
    case latest
    case newer(after: String)
    /// Before the item with this id.
    case older(before: String)
}

public enum TalkError: Error, Equatable, Sendable {
    /// The talk is another one now (a new session in the same program): begin again with `.latest`.
    case changed
    /// There is no record that is hers for certain.
    case noTalk
}

/// What became of a message.
public enum SayResult: Equatable, Sendable {
    public enum Why: String, Sendable {
        /// A question stands on her screen: a message would answer it.
        case question
        case working
        /// The person at the computer has begun to write there.
        case draft
        case scrolled
        case unknown
    }

    case sent
    /// Nothing was typed.
    case agentEnded, changed
    /// Nothing was typed: she cannot take a message now.
    case notReady(Why)
    /// The computer has it and gives it to her later, or it came back. Never `.sent` or `.uncertain`: those have a word of their own here.
    case kept(KeptFate)
    /// Nothing was typed: the text is too long or holds signs that are not writing.
    case badText
    /// This try typed nothing: the clocks of the phone and the computer are too far apart.
    case clock
    /// Nothing has left the phone: its own key did not sign. It does so again when the phone has been unlocked.
    case unsigned
    /// This try typed nothing: the computer does not know this phone (any more).
    case takenOff
    /// Nothing was typed: a file that belongs to it is not on the computer any more.
    case noFile
    /// The line broke before the answer came. Ask again with the SAME id: the computer types one id only once.
    case noAnswer
    /// The computer itself does not know: it stopped between the id and the key. Asking again never helps. The person
    /// looks at the terminal before writing it anew.
    case uncertain
}
