import CryptoKit
import Foundation
import os

/// What the phone remembers about the talk with one agent: how far I have read, the text I have not sent,
/// and the message whose fate is not known yet.
///
/// A draft can hold private words. The files are readable only while the phone is unlocked, are left out of
/// backups, and go when the phone is unpaired. File names are digests, so a listing names no agent.
public struct TalkMemory: Sendable {
    public struct Note: Codable, Equatable, Sendable {
        /// The newest item I have seen, and the talk (`source`) it belongs to: after a new session of the
        /// agent the old mark means nothing.
        public var source: String?
        public var lastRead: String?
        public var draft: String
        /// Handed over, or waiting to be. It keeps its id until the computer has answered, so that a second
        /// try can never type it twice.
        public var outgoing: Outgoing?
        /// Files that the computer has and that no message has taken yet. Nil in the place of none, as in older notes.
        public var files: [SentFile]?
        /// Messages that lie at the computer. Nil in the place of none, as in older notes.
        public var kept: [Outgoing]?
        /// The draft was a message that she may have read. Nil in the place of false, as in older notes.
        public var mayBeRead: Bool?

        public init(source: String? = nil, lastRead: String? = nil, draft: String = "", outgoing: Outgoing? = nil, files: [SentFile] = [], kept: [Outgoing] = [], mayBeRead: Bool = false) {
            self.mayBeRead = mayBeRead ? true : nil
            self.kept = kept.isEmpty ? nil : kept
            self.files = files.isEmpty ? nil : files
            self.source = source
            self.lastRead = lastRead
            self.draft = draft
            self.outgoing = outgoing
        }

        /// A message on its way counts when it may have reached the computer with the wish to be kept.
        var lying: [Outgoing] { (kept ?? []) + [outgoing].compactMap { $0 }.filter { $0.keep != nil && $0.tried } }
    }

    public struct Outgoing: Codable, Equatable, Sendable {
        public let id: UUID
        public let text: String
        /// It was handed over at least once: it may have been typed.
        public var tried: Bool
        public let files: [SentFile]?
        /// Made once, when the person sends it, and the same at every try. Nil: this computer keeps nothing.
        public let keep: Keep?
        /// So long the computer keeps it, when it has said so.
        public var until: Date?
        /// It came back, and that is the end of it: the computer says so for a day only.
        public var back: KeptFate.Back?
        /// As whom the phone gave it to the computer (`AgentSource.device`).
        public var device: String?

        /// For whom it is, and when the person sent it. In a message that may lie at the computer: the names of these files say nothing, and
        /// her talk may never be opened again. Nil in older notes.
        public var agent: AgentID?
        public var made: Date?
        /// What the computer calls her. Written only when it did not reach her: the person has to know who has not got it.
        public var name: String?
        /// The person wanted it back, and the computer has not answered yet. It never goes to her by itself any more.
        public var isWantedBack: Bool?
        /// Inbox removal never returns text to the composer. Older notes have no removal.
        public struct Removed: Codable, Equatable, Sendable {
            public var isTooLate: Bool
        }
        public var removed: Removed?

        public init(id: UUID = UUID(), text: String, tried: Bool = false, files: [SentFile] = [], keep: Keep? = nil, until: Date? = nil, back: KeptFate.Back? = nil,
                    device: String? = nil, agent: AgentID? = nil, made: Date? = nil, name: String? = nil) {
            (self.keep, self.until, self.back, self.device) = (keep, until, back, device)
            (self.agent, self.made, self.name) = (agent, made, name)
            self.files = files.isEmpty ? nil : files
            self.id = id
            self.text = text
            self.tried = tried
        }
    }

    /// The date is kept inside: reading a file's own date is an API that Apple wants declared.
    private struct Stored: Codable {
        let saved: Date
        let note: Note
    }

    let folder: URL

    /// How often each folder was cleared. A screen that is still open at Unpair must not write its draft back.
    private static let clears = OSAllocatedUnfairLock<[String: Int]>(initialState: [:])
    private let born: Int
    private var isOver: Bool { Self.clears.withLock { $0[folder.path, default: 0] } != born }

    /// The same for every one of this folder, until it is cleared.
    var name: String { "\(folder.path)\n\(born)" }

    public init(folder: URL) {
        self.folder = folder
        born = Self.clears.withLock { $0[folder.path, default: 0] }
    }

    /// The drafts of one computer, apart from those of any other.
    public static func standard(of computer: String) -> TalkMemory {
        TalkMemory(folder: Computers.talk(of: computer, in: .applicationSupportDirectory))
    }

    /// There is a note and it cannot be read now: the phone is locked. It is not the same as no note.
    public struct Unreadable: Error, Equatable {}

    /// `agent` names one run of one agent (its pin and its process), never only its name: a new agent in the
    /// same place must not find another one's draft.
    public func load(_ agent: String) throws -> Note {
        try read(file(agent))?.note ?? Note()
    }

    /// False when it could not be saved: the text on the screen is then the only copy. A note that cannot be read
    /// is never replaced: it may hold the id of a message that was already typed.
    @discardableResult
    public func save(_ note: Note, for agent: String, now: Date = .now) -> Bool {
        guard !isOver else { return false }
        do {
            _ = try read(file(agent))
            if note == Note() {
                try remove(file(agent))
                return true
            }
            try prepare()
            try JSONEncoder().encode(Stored(saved: now, note: note)).write(to: file(agent), options: [.atomic, .completeFileProtection])
            return true
        } catch {
            return false
        }
    }

    /// One run of one agent, as `load` and `save` want her.
    static func key(of agent: AgentID) -> String { agent.pin + "\n" + (agent.process ?? "") }

    /// The messages of all agents that lie at the computer, or may, or came back from there.
    func allKept() -> [Outgoing] {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        return files.compactMap { (try? read($0))?.note }.flatMap(\.lying).sorted { ($0.made ?? .distantPast) < ($1.made ?? .distantPast) }
    }

    /// Changes one of them, or takes it out. False: it is not there, or the phone is locked.
    @discardableResult
    func change(_ id: UUID, of agent: AgentID, _ change: (inout Outgoing) -> Bool) -> Bool {
        guard var note = try? load(Self.key(of: agent)) else { return false }
        if var one = note.outgoing, one.id == id {
            note.outgoing = change(&one) ? one : nil
        } else if let place = note.kept?.firstIndex(where: { $0.id == id }), var one = note.kept?[place] {
            if change(&one) { note.kept?[place] = one } else { note.kept?.remove(at: place) }
            if note.kept?.isEmpty == true { note.kept = nil }
        } else { return false }
        return save(note, for: Self.key(of: agent))
    }

    /// Everything, for Unpair. Whoever holds this memory from before cannot write to it any more. False when
    /// something is still there.
    @discardableResult
    public func clear() -> Bool {
        Self.clears.withLock { $0[folder.path, default: 0] += 1 }
        return (try? remove(folder)) != nil
    }

    /// Agents end and never come back under the same key. Notes that nobody touched for `days` go.
    public func prune(days: Int = 30, now: Date = .now) {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        for file in files {
            // A file that cannot be read stays: the phone may be locked.
            guard let stored = try? read(file), now.timeIntervalSince(stored.saved) > Double(days) * 86_400 else { continue }
            try? remove(file)
        }
    }

    private func file(_ agent: String) -> URL {
        let name = SHA256.hash(data: Data(agent.utf8)).map { String(format: "%02x", $0) }.joined()
        return folder.appending(path: name + ".json")
    }

    /// Nil: no note, or one that is damaged and holds nothing to keep.
    private func read(_ file: URL) throws -> Stored? {
        guard FileManager.default.fileExists(atPath: file.path) else { return nil }
        guard let data = try? Data(contentsOf: file) else { throw Unreadable() }
        return try? JSONDecoder().decode(Stored.self, from: data)
    }

    private func prepare() throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var here = folder
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try here.setResourceValues(values)
    }

    private func remove(_ url: URL) throws {
        guard FileManager.default.fileExists(atPath: url.path) else { return }
        try FileManager.default.removeItem(at: url)
    }
}
