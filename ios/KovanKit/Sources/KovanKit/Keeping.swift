import Foundation

/// What goes with a message that the computer may keep until she can take it.
public struct Keep: Codable, Equatable, Sendable {
    /// When it was written, in the language of the person: "[Written at 14:38, before your last words]". She reads it only when she has
    /// said something that the person had not seen: then an old "yes" is no answer to it.
    public let line: String
    /// The time of her last words that the person has seen, by the computer's own clock. 0: none.
    public let seenMS: Int64
    /// The conversation that the person had before them (`TalkPage.source`). Her "yes" was meant for this one: in another it is not typed, and
    /// the message comes back. Nil: no page of her talk has been read.
    public let talk: String?
    /// How long ago it was written, taken anew for every try: the two hours count from the writing, and the computer's clock is not the
    /// phone's. It is never kept.
    var oldMS: Int64?

    private enum CodingKeys: CodingKey { case line, seenMS, talk }

    /// A sentence of two hours ago may mean something else by now.
    static let good = 2 * 3_600.0

    /// Nil: no computer would take this line.
    public init?(line: String, seenMS: Int64, talk: String? = nil) {
        guard line.wholeMatch(of: #/\[[^\[\]\n]{1,198}\]/#) != nil, seenMS >= 0 else { return nil }
        (self.line, self.seenMS, self.talk) = (line, seenMS, talk)
    }
}

/// What the computer says of a message that it has taken.
public enum KeptFate: Equatable, Sendable {
    /// Why it came back. Nothing was typed.
    public enum Back: String, Codable, Sendable {
        case late, ended, cleared, spoken, refused
        /// The person took it back, and only the answer to that was lost.
        case dropped
        case noFile = "no_file"
    }

    case waits(SayResult.Why, until: Date)
    case sent
    case back(Back)
    /// It may have been typed.
    case uncertain

    /// Nil: this app does not understand it, and then it says nothing about the message.
    init?(result: String, why: String?, untilMS: Int64?) {
        switch result {
        case "waits":
            guard let untilMS else { return nil }
            self = .waits(why.flatMap(SayResult.Why.init) ?? .unknown, until: Date(timeIntervalSince1970: Double(untilMS) / 1000))
        case "sent": self = .sent
        // Only a reason that is known says that nothing was typed.
        case "back": self = why.flatMap(Back.init).map(KeptFate.back) ?? .uncertain
        case "unknown": self = .uncertain
        default: return nil
        }
    }
}

/// All that this phone has given to the computer and that waits there or came back.
public struct KeptList: Decodable, Sendable {
    struct Entry: Equatable, Sendable {
        let id: UUID, fate: KeptFate
        /// For whom it was. The computer knows her name also when she has ended.
        var agent = AgentID(pin: "", process: nil), name = ""
    }
    let entries: [Entry]
    var fates: [UUID: KeptFate] { Dictionary(entries.map { ($0.id, $0.fate) }) { $1 } }

    init(_ entries: [Entry]) { self.entries = entries }

    private struct Row: Decodable {
        let id: String, result: String, why: String?, until: Int64?, pin: String?, process: String?, name: String?
        enum CodingKeys: String, CodingKey { case id, result, why, until = "until_ms", pin, process, name }
    }
    private enum Keys: CodingKey { case version, kept }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        guard try c.decode(Int.self, forKey: .version) == 2 else { throw KovanError.badReply("kept") }
        entries = try c.decode([Row].self, forKey: .kept).map { row in
            // Whatever cannot be understood is there all the same: a row left out would read as "not there any more".
            guard let id = UUID(uuidString: row.id) else { throw KovanError.badReply("kept") }
            return Entry(id: id, fate: KeptFate(result: row.result, why: row.why, untilMS: row.until) ?? .uncertain,
                         agent: AgentID(pin: row.pin ?? "", process: row.process), name: Display.clean(row.name ?? ""))
        }
    }
}

public enum DropResult: Equatable, Sendable {
    case dropped
    /// She has it, or may have it.
    case begun
    case noAnswer
}

/// A message of mine that lies at the computer, as the page shows it.
public struct HeldMessage: Identifiable, Equatable, Sendable {
    public enum Fate: Equatable, Sendable {
        /// The app has begun anew and has not heard from the computer yet.
        case asking
        case known(KeptFate)
    }
    public let id: UUID
    public let text: String
    public let files: [SentFile]
    let keep: Keep
    let device: String?
    /// It was given under another pairing. The computer takes this phone for a new one: asking for the message would say it a second time, and
    /// a "dropped" would be no promise.
    let isForeign: Bool
    let agent: AgentID?, made: Date?
    var name: String?
    /// The person has asked for it back, and the computer has not let go of it yet. The phone asks again as long as her talk is open.
    public internal(set) var isWantedBack: Bool
    public internal(set) var removed: TalkMemory.Outgoing.Removed?
    public internal(set) var fate: Fate { didSet { if case .known(.waits(_, let until)) = fate { self.until = until } } }
    /// So long the computer keeps it. Nil: it never said so.
    var until: Date?

    init(_ message: TalkMemory.Outgoing, keep: Keep, fate: Fate, device now: String) {
        (device, isForeign) = (message.device, (message.device ?? "") != now)
        (id, text, files, self.keep, self.fate, until) = (message.id, message.text, message.files ?? [], keep, isForeign && message.back == nil ? .known(.uncertain) : fate, message.until)
        removed = message.removed
        (agent, made, name, isWantedBack) = (message.agent, message.made, message.name, message.isWantedBack == true)
        if case .known(.waits(_, let until)) = fate { self.until = until }
    }

    /// For the disk. It has left the phone.
    var note: TalkMemory.Outgoing {
        var note = TalkMemory.Outgoing(id: id, text: text, tried: true, files: files, keep: keep, until: until, back: back, device: device, agent: agent, made: made, name: name)
        if isWantedBack { note.isWantedBack = true }
        note.removed = removed
        return note
    }

    var back: KeptFate.Back? { if case .known(.back(let why)) = fate { return why } else { return nil } }
    /// So long the same id may be said again by itself, when the computer does not name it. Never, when it has said once that it lies there: it has
    /// lost its book then, she may have read it, and the same id would be a new one. Else the two hours count from the tap, and only a message
    /// that names its conversation goes: in another one it comes back.
    var mayBeSaidUntil: Date? { until != nil || keep.talk == nil ? nil : made?.addingTimeInterval(Keep.good) }
    /// Nothing more will become of it.
    var isOver: Bool { removed?.isTooLate == true || fate == .known(.sent) || back != nil || isForeign }
}
