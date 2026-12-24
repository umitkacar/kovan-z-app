import Combine
import Foundation

/// Photos and files that go with the next words, in a talk or in a new task. Each leaves the phone when it is chosen; the
/// words go when all are there.
@MainActor
public final class FileBasket: ObservableObject {
    public struct Attachment: Identifiable, Equatable, Sendable {
        public enum State: Equatable, Sendable {
            case going, there, failed(PutResult)
            /// It had arrived, and the computer says now that one of them is not there any more.
            case lost
        }
        public let id: UUID
        public let name: String
        public let kind: FileKind
        public fileprivate(set) var state: State

        public init(id: UUID, name: String, kind: FileKind, state: State) {
            (self.id, self.name, self.kind, self.state) = (id, Display.seen(name), kind, state)
        }
        var sent: SentFile { SentFile(id: id, name: name, kind: kind) }
    }

    @Published public private(set) var files: [Attachment] = []
    /// Nil: this computer takes none, or it has not said yet.
    @Published public internal(set) var limits: FileLimits?
    /// A file has arrived, or the person took one away.
    var changed: () -> Void = {}

    private let source: any AgentSource
    /// The bytes of those that are not there yet.
    private var bytes: [UUID: Data] = [:]
    /// One file after the other: the computer takes one at a time from a phone, and calls the next one busy.
    private var carrying = false

    init(_ source: any AgentSource) { self.source = source }

    public var isWhole: Bool { files.allSatisfy { $0.state == .there } }

    /// A photo is drawn anew first, any other file goes as it is. `places`: how many more may go, asked before and after that.
    func attach(_ data: Data, name: String, isPhoto: Bool, places: () -> Int) async {
        guard places() > 0, let limits else { return }
        let id = UUID()
        let (ready, kind) = await Task.detached(priority: .userInitiated) { FileForm.ready(data, isPhoto: isPhoto) }.value ?? (Data(), .other)
        guard places() > 0 else { return }
        var one = Attachment(id: id, name: name, kind: kind, state: .going)
        // Looked at here: the computer would only cut the line in the middle of a file that is too large.
        if let largest = limits.largest(kind) { if ready.count > largest { one.state = .failed(.tooLong) } } else { one.state = .failed(.wrongKind) }
        files.append(one)
        guard one.state == .going else { return }
        bytes[id] = ready
        await carry(id)
    }

    /// Once more, after a line that broke.
    public func retry(_ id: UUID) async {
        guard let place = files.firstIndex(where: { $0.id == id }), case .failed = files[place].state, bytes[id] != nil else { return }
        files[place].state = .going
        await carry(id)
    }
    public func canRetry(_ id: UUID) -> Bool { bytes[id] != nil }

    private func carry(_ id: UUID) async {
        while carrying { try? await Task.sleep(for: .milliseconds(20)) }
        guard let name = files.first(where: { $0.id == id })?.name else { return } // taken away before it left
        carrying = true
        defer { carrying = false }
        var result = PutResult.noAnswer
        for attempt in 1...4 {
            guard let data = bytes[id] else { break } // taken away meanwhile; it may have arrived all the same
            result = await source.put(data, name: name, id: id)
            guard result == .noAnswer || result == .busy, attempt < 4 else { break }
            try? await Task.sleep(for: .milliseconds(700 * attempt))
        }
        guard let place = files.firstIndex(where: { $0.id == id }) else {
            await source.forgetFile(id) // the person changed their mind while it was on its way
            return
        }
        if case .there = result {
            files[place].state = .there
            bytes[id] = nil
            changed()
        } else {
            files[place].state = .failed(result)
            if !result.mayPassLater { bytes[id] = nil }
        }
    }

    /// `forgets`: false while words that name it may be at the computer already.
    func detach(_ id: UUID, forgets: Bool = true) async {
        guard let place = files.firstIndex(where: { $0.id == id }) else { return }
        let was = files.remove(at: place)
        bytes[id] = nil
        changed()
        if forgets, was.state == .there || was.state == .lost { await source.forgetFile(id) }
    }

    /// The person leaves without having sent them.
    func empty(but kept: Set<UUID>) async {
        let all = files
        (files, bytes) = ([], [:])
        for one in all where !kept.contains(one.id) && (one.state == .there || one.state == .lost) { await source.forgetFile(one.id) }
    }

    /// They go with the words now, and the basket is empty for the next ones.
    @discardableResult
    func take() -> [SentFile] {
        defer { files = [] }
        return files.map(\.sent)
    }

    func bring(_ back: [SentFile]) { files = back.map { .init(id: $0.id, name: $0.name, kind: $0.kind, state: .there) } + files }

    /// The computer has not got them all. It does not say which, so the person chooses each again.
    func lose() { for place in files.indices where files[place].state == .there { files[place].state = .lost } }

    var arrived: [SentFile] { files.filter { $0.state == .there }.map(\.sent) }
}
