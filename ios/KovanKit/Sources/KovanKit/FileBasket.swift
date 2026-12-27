import Combine
import Foundation

/// Photos and files that go with the next words, in a talk or in a new task. Each has its place from the moment it is chosen, and
/// leaves the phone when it has been read; the words go when all are there.
@MainActor
public final class FileBasket: ObservableObject {
    public struct Attachment: Identifiable, Equatable, Sendable {
        public enum State: Equatable, Sendable {
            /// Chosen, and not read yet: a photo can be large, or come down from the cloud first.
            case coming
            case going, there, failed(PutResult)
            /// It had arrived, and the computer says now that one of them is not there any more.
            case lost
        }
        public let id: UUID
        public let name: String
        public fileprivate(set) var kind: FileKind
        public fileprivate(set) var state: State

        /// It has arrived, or only the answer to that was lost: then the computer has to hear that nobody wants it any more.
        var mayLieThere: Bool {
            switch state {
            case .there, .lost, .failed(.noAnswer), .failed(.busy), .failed(.clock): true
            case .coming, .going, .failed: false
            }
        }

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

    var source: any AgentSource
    /// The bytes of those that are not there yet.
    private var bytes: [UUID: Data] = [:]
    /// One file after the other: the computer takes one at a time from a phone, and calls the next one busy.
    private var carrying = false

    init(_ source: any AgentSource) { self.source = source }

    public var isWhole: Bool { files.allSatisfy { $0.state == .there } }

    /// A place for each that the person has chosen, before any of them is read: until then the words would go without it, and nobody
    /// would say so. `places`: how many more may go.
    func expect(_ names: [String], isPhoto: Bool, places: Int) -> [UUID] {
        guard limits != nil else { return [] }
        let new = names.prefix(max(0, places)).map { Attachment(id: UUID(), name: $0, kind: isPhoto ? .jpeg : .other, state: .coming) }
        files += new
        return new.map(\.id)
    }

    /// What was chosen has been read, or, without data, cannot be. A photo is drawn anew first, any other file goes as it is.
    func attach(_ data: Data?, as id: UUID, isPhoto: Bool) async {
        guard isComing(id) != nil else { return } // taken away before it was read
        let read = await Task.detached(priority: .userInitiated) { data.map { FileForm.ready($0, isPhoto: isPhoto) ?? (Data(), .other) } }.value
        guard let place = isComing(id) else { return }
        guard let (ready, kind) = read, let limits else {
            files.remove(at: place)
            changed()
            return
        }
        var one = files[place]
        (one.kind, one.state) = (kind, .going)
        // Looked at here: the computer would only cut the line in the middle of a file that is too large.
        if let largest = limits.largest(kind) { if ready.count > largest { one.state = .failed(.tooLong) } } else { one.state = .failed(.wrongKind) }
        files[place] = one
        guard one.state == .going else { return }
        bytes[id] = ready
        await carry(id)
    }

    private func isComing(_ id: UUID) -> Int? { files.firstIndex { $0.id == id && $0.state == .coming } }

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
        if forgets, was.mayLieThere { await source.forgetFile(id) }
    }

    /// The person leaves without having sent them.
    func empty(but kept: Set<UUID>) async {
        let all = files
        (files, bytes) = ([], [:])
        for one in all where !kept.contains(one.id) && one.mayLieThere { await source.forgetFile(one.id) }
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
