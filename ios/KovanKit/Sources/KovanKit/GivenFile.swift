import Combine
import Foundation

/// A file that the agent has given to the person. The phone knows its name, and loads it only when the person taps it.
public struct GivenFile: Decodable, Equatable, Identifiable, Sendable {
    /// Made by the computer.
    public let id: String
    public let name: String
    public let kind: FileKind
    public let size: Int
    /// Of the copy that the computer keeps.
    public let sha256: String
    public let at: Date

    /// More than this no phone loads, whatever a computer says.
    static let largest = 25_000_000

    enum CodingKeys: String, CodingKey { case id, name, kind, size, sha256, at = "at_ms" }

    public init(id: String, name: String, kind: FileKind, size: Int, sha256: String, at: Date) {
        (self.id, self.name, self.kind, self.size, self.sha256, self.at) = (id, Display.seen(name), kind, size, sha256, at)
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let id = try c.decode(String.self, forKey: .id)
        // It becomes a part of an address.
        guard id.utf8.count == 32, id.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else {
            throw DecodingError.dataCorruptedError(forKey: .id, in: c, debugDescription: "no id of a file")
        }
        self.init(id: id, name: try c.decode(String.self, forKey: .name), kind: try c.decode(FileKind.self, forKey: .kind),
                  size: try c.decode(Int.self, forKey: .size), sha256: try c.decode(String.self, forKey: .sha256),
                  at: Date(timeIntervalSince1970: Double(try c.decode(Int64.self, forKey: .at)) / 1000))
    }

    private struct Odd: Decodable {
        let file: GivenFile?
        init(from decoder: Decoder) throws { file = try? GivenFile(from: decoder) }
    }

    /// Nil: the computer does not know such files. One that this app cannot read hides neither the others nor the words.
    static func list<Key>(_ c: KeyedDecodingContainer<Key>, _ key: Key) -> [GivenFile]? {
        (try? c.decodeIfPresent([Odd].self, forKey: key))?.compactMap(\.file)
    }

    /// A kind of tomorrow has a name on the phone and no page.
    public var canBeShown: Bool { kind.isPicture || kind == .pdf || kind == .text }

    /// What stands on the phone while the person looks at it. The ending says what is in it, so no other app takes it for more.
    var nameOnDisk: String {
        let plain = name.map { "/:\\".contains($0) ? "-" : $0 }.drop { $0 == "." }
        let given = (String(plain) as NSString).pathExtension.lowercased()
        let endings: [String] = switch kind {
        case .pdf: ["pdf"]
        case .png: ["png"]
        case .jpeg: ["jpg", "jpeg"]
        // Text to read, and never a page that another app would run.
        default: Self.texts.contains(given) ? [given] : ["txt"]
        }
        var stem = endings.contains(given) ? (String(plain) as NSString).deletingPathExtension : String(plain)
        while stem.utf8.count > 180 { stem.removeLast() }
        return (stem.isEmpty ? "file" : stem) + "." + (endings.contains(given) ? given : endings[0])
    }
    private static let texts: Set = ["txt", "md", "csv", "tsv", "json", "log", "tex", "srt", "yaml", "yml", "toml"]
}

/// What became of loading one.
public enum GivenResult: Equatable, Sendable {
    case here(Data)
    /// The computer has it no more.
    case gone
    /// Others are on their way already.
    case busy
    /// Not the bytes that the computer has named.
    case broken
    case noAnswer
}

/// A talk as a page shows it, in the order in which it happened.
public enum TalkEntry: Identifiable, Equatable, Sendable {
    case item(TalkItem)
    case file(GivenFile)

    public var id: String {
        switch self {
        case .item(let item): item.id
        case .file(let file): "given." + file.id
        }
    }
    public var at: Date {
        switch self {
        case .item(let item): item.at
        case .file(let file): file.at
        }
    }

    /// Each file stands where she gave it. One from before the first item comes with the older part of the talk.
    static func order(_ items: [TalkItem], _ files: [GivenFile], more: Bool) -> [TalkEntry] {
        var rest = files.sorted { ($0.at, $0.id) < ($1.at, $1.id) }[...]
        if more, let first = items.first { rest = rest.drop { $0.at < first.at } }
        var all: [TalkEntry] = []
        for item in items {
            while let file = rest.first, file.at < item.at {
                all.append(.file(file))
                rest.removeFirst()
            }
            all.append(.item(item))
        }
        return all + rest.map(TalkEntry.file)
    }
}

/// The file of hers that the person looks at. It comes with a tap, and it is on this phone only while its page is open.
@MainActor
public final class GivenShelf: ObservableObject {
    public struct Shown: Identifiable, Hashable, Sendable {
        public let id = UUID()
        public let file: GivenFile
        public let data: Data
        /// For the phone's own page that shares it. Nil: the phone could not keep it.
        public let place: URL?
        public static func == (a: Shown, b: Shown) -> Bool { a.id == b.id }
        public func hash(into hasher: inout Hasher) { hasher.combine(id) }
    }
    public enum Trouble: Equatable, Sendable {
        case gone, busy, broken, noAnswer
        /// Too large, or a kind that this app does not know.
        case notShown
    }

    /// The one that is on its way.
    @Published public private(set) var loading: String?
    @Published public private(set) var shown: Shown?
    @Published public private(set) var trouble: [String: Trouble] = [:]
    private let folder: URL
    private var task: Task<Void, Never>?
    private let kept = Kept()

    /// Goes with the shelf, also when nobody has said good-bye to the page.
    private final class Kept {
        var folder: URL?
        func clear() {
            if let folder { try? FileManager.default.removeItem(at: folder) }
            folder = nil
        }
        deinit { clear() }
    }

    /// What a sudden end of the app has left goes with the next start.
    private static let sweep: Void = { try? FileManager.default.removeItem(at: standard) }()
    private static let standard = URL.temporaryDirectory.appending(path: "given", directoryHint: .isDirectory)

    public convenience init() {
        _ = Self.sweep
        self.init(folder: Self.standard)
    }
    init(folder: URL) { self.folder = folder }

    /// A second tap lets it be, and a tap on another one takes its place.
    public func tap(_ file: GivenFile, from source: any AgentSource) {
        let wasOnItsWay = loading == file.id
        task?.cancel()
        (task, loading) = (nil, nil)
        guard !wasOnItsWay else { return }
        guard file.canBeShown, file.size <= GivenFile.largest else { return trouble[file.id] = .notShown }
        (trouble[file.id], loading) = (nil, file.id)
        task = Task { [weak self] in
            let result = await source.given(file)
            guard !Task.isCancelled else { return }
            self?.arrived(file, result)
        }
    }

    private func arrived(_ file: GivenFile, _ result: GivenResult) {
        (task, loading) = (nil, nil)
        switch result {
        case .here(let data):
            close()
            shown = Shown(file: file, data: data, place: keep(data, file.nameOnDisk))
        case .gone: trouble[file.id] = .gone
        case .busy: trouble[file.id] = .busy
        case .broken: trouble[file.id] = .broken
        case .noAnswer: trouble[file.id] = .noAnswer
        }
    }

    /// Behind a locked phone nobody can read it.
    private func keep(_ data: Data, _ name: String) -> URL? {
        let own = folder.appending(path: UUID().uuidString, directoryHint: .isDirectory), place = own.appending(path: name)
        kept.folder = own
        do {
            try FileManager.default.createDirectory(at: own, withIntermediateDirectories: true)
            try data.write(to: place, options: [.completeFileProtection, .withoutOverwriting])
            return place
        } catch {
            kept.clear()
            return nil
        }
    }

    /// The person has left its page.
    public func close() {
        kept.clear()
        if shown != nil { shown = nil }
    }

    /// The computer did not take it out.
    public func missed(_ file: GivenFile) { trouble[file.id] = .noAnswer }

    /// The person has left the talk.
    public func leave() {
        task?.cancel()
        (task, loading) = (nil, nil)
        close()
    }
}
