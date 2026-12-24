import Combine
import Foundation

/// One file that is not as it was at the last commit. Nobody knows who changed it.
public struct ChangedFile: Decodable, Identifiable, Equatable, Sendable {
    public enum State: String, Sendable { case new, changed, deleted, renamed, other }

    /// Made by the computer. The phone never sends a path.
    public let id: String
    public let name: String
    /// The name before, for a renamed one.
    public let was: String?
    public let state: State
    /// Nil for one without lines, and for a secret one.
    public let added: Int?, removed: Int?
    public let isBinary: Bool
    /// Its kind often holds a secret: the computer names it and hands over no line.
    public let isSecret: Bool
    /// Another one means that the file has changed since.
    public let stamp: String

    public var hasLines: Bool { !isBinary && !isSecret }

    enum CodingKeys: String, CodingKey { case id, name, was, state, added, removed, isBinary = "binary", isSecret = "secret", stamp }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = Display.clean(try c.decode(String.self, forKey: .name))
        was = try c.decodeIfPresent(String.self, forKey: .was).map(Display.clean)
        state = State(rawValue: try c.decode(String.self, forKey: .state)) ?? .other
        (added, removed) = (try c.decodeIfPresent(Int.self, forKey: .added), try c.decodeIfPresent(Int.self, forKey: .removed))
        isBinary = try c.decode(Bool.self, forKey: .isBinary)
        // Whatever is not a plain "no" keeps the lines away.
        isSecret = (try? c.decode(Bool.self, forKey: .isSecret)) != false
        stamp = try c.decode(String.self, forKey: .stamp)
    }
}

/// What is not committed in the folder of one agent: the files, and no line of any.
public struct Changes: Decodable, Equatable, Sendable {
    public struct Base: Decodable, Equatable, Sendable {
        public let commit: String, title: String, at: Date
        enum CodingKeys: String, CodingKey { case commit, title, at = "at_ms" }
        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            (commit, title) = (Display.clean(try c.decode(String.self, forKey: .commit)), Display.clean(try c.decode(String.self, forKey: .title)))
            at = Date(timeIntervalSince1970: try c.decode(Double.self, forKey: .at) / 1000)
        }
    }

    public let folder: String
    /// Nil when none is checked out.
    public let branch: String?
    /// The last commit. Nil when there is none yet: then every file is new.
    public let base: Base?
    public let files: [ChangedFile]
    /// There are more files than these.
    public let hasMore: Bool

    enum CodingKeys: String, CodingKey { case folder, branch, base, files, hasMore = "more" }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        folder = Display.clean(try c.decode(String.self, forKey: .folder))
        branch = try c.decodeIfPresent(String.self, forKey: .branch).map(Display.clean)
        base = try c.decodeIfPresent(Base.self, forKey: .base)
        files = try c.decode([ChangedFile].self, forKey: .files)
        hasMore = try c.decode(Bool.self, forKey: .hasMore)
    }
}

/// The lines of one file.
public struct Change: Decodable, Equatable, Sendable {
    public struct Line: Equatable, Sendable, Identifiable {
        public enum Mark: String, Sendable { case both = " ", added = "+", gone = "-" }
        /// Its place on the page.
        public let id: Int
        public let mark: Mark
        public let text: String
        /// Its number in the file as it was, and as it is now. A line stands only on the side on which it exists.
        public let old: Int?, new: Int?
    }

    public let file: ChangedFile
    /// The pieces, one after the other. Between two of them lines are left out that nobody has changed.
    public let pieces: [[Line]]
    /// Only the beginning is here.
    public let isCut: Bool
    /// The computer has written out signs that cannot be seen.
    public let isAltered: Bool
    /// Every line ends as on Windows. Said once, and not behind each line.
    public let endsAsOnWindows: Bool
    /// Words of the new lines that read as something else than they are.
    public let lookAlikes: LookAlikes

    enum CodingKeys: String, CodingKey { case file, pieces, isCut = "cut", isAltered = "altered", endsAsOnWindows = "crlf", lookAlikes = "look_alikes" }
    private struct Piece: Decodable {
        struct Line: Decodable { let mark: String, text: String }
        let fromOld: Int, fromNew: Int, lines: [Line]
        enum CodingKeys: String, CodingKey { case fromOld = "from_old", fromNew = "from_new", lines }
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        file = try c.decode(ChangedFile.self, forKey: .file)
        isCut = try c.decode(Bool.self, forKey: .isCut)
        isAltered = try c.decode(Bool.self, forKey: .isAltered)
        endsAsOnWindows = try c.decodeIfPresent(Bool.self, forKey: .endsAsOnWindows) ?? false
        lookAlikes = c.lookAlikes(.lookAlikes)
        var place = 0
        pieces = try c.decode([Piece].self, forKey: .pieces).map { piece in
            var (old, new) = (piece.fromOld, piece.fromNew)
            return try piece.lines.map { line in
                // A mark that this app does not know could stand for a line that is gone: then nobody reads a wrong page.
                guard let mark = Line.Mark(rawValue: line.mark) else {
                    throw DecodingError.dataCorruptedError(forKey: .pieces, in: c, debugDescription: "mark \(line.mark.debugDescription)")
                }
                defer {
                    place += 1
                    if mark != .added { old += 1 }
                    if mark != .gone { new += 1 }
                }
                return Line(id: place, mark: mark, text: TalkText.clean(line.text), old: mark == .added ? nil : old, new: mark == .gone ? nil : new)
            }
        }
    }
}

/// Why there is nothing to read. Each has its own sentence.
public enum ChangesError: Error, Equatable, Sendable {
    /// The program on the computer is older than this.
    case oldHost
    /// No git there that this computer reads.
    case noRepository
    /// This file is in the list no more: committed, or as it was.
    case noChange
    case tooSlow
    /// She has ended, or another program stands in her place.
    case gone
    /// Another reading is under way.
    case busy
}

/// The page of the changes: the list, and the one file that is open. Nothing of it is kept when the page closes.
@MainActor
public final class ChangesRoom: ObservableObject {
    public enum Phase<Value: Equatable & Sendable>: Equatable, Sendable {
        case reading
        case there(Value)
        case failed(ChangesError)
        /// The computer did not answer, or nobody could read what it said.
        case broken
    }

    @Published public private(set) var list = Phase<Changes>.reading
    @Published public private(set) var file = Phase<Change>.reading
    /// The file has changed since the list was read. What is shown is how it is now.
    @Published public private(set) var isNewer = false

    static let tries = 3
    private let source: any AgentSource
    private let agent: AgentID
    private let pause: Duration
    /// The file that is open. An answer about another one is not shown.
    private var opened: ChangedFile.ID?
    private let order = ReadOrder()

    public convenience init(_ source: any AgentSource, agent: AgentID) { self.init(source, agent: agent, pause: .seconds(1)) }
    init(_ source: any AgentSource, agent: AgentID, pause: Duration) { (self.source, self.agent, self.pause) = (source, agent, pause) }

    public func read() async {
        let ticket = order.ticket()
        let phase = await phase { try await self.source.changes(of: self.agent) }
        guard !Task.isCancelled else { return }
        order.apply(ticket) { list = phase }
    }

    /// Reads one file of the list. One without lines is not asked for.
    public func open(_ one: ChangedFile) async {
        guard one.hasLines else { return }
        (opened, file, isNewer) = (one.id, .reading, false)
        let phase = await phase { try await self.source.change(one.id, of: self.agent) }
        guard opened == one.id, !Task.isCancelled else { return }
        if case .there(let change) = phase { isNewer = change.file.stamp != one.stamp }
        file = phase
        // The list is old: it named a file that is not in it any more, or its numbers are those of before.
        if isNewer || phase == .failed(.noChange) { await read() }
    }

    public func close() { (opened, file, isNewer) = (nil, .reading, false) }

    private func phase<Value>(_ ask: () async throws -> Value) async -> Phase<Value> {
        for attempt in 1...Self.tries {
            do { return .there(try await ask()) } catch ChangesError.busy where attempt < Self.tries {
                try? await Task.sleep(for: pause)
            } catch let error as ChangesError {
                return .failed(error)
            } catch {
                return .broken
            }
        }
        return .failed(.busy)
    }
}
