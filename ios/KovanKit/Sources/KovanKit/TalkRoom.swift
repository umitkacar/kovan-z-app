import Combine
import Foundation

/// The talk with one agent as a screen needs it: what was said, what I have not read, the text I am writing,
/// and my message until the computer has answered for it. It draws nothing and knows no words of a language.
@MainActor
public final class TalkRoom: ObservableObject {
    public enum Phase: Equatable, Sendable {
        case loading
        case ready
        /// There is no record of the talk that is hers for certain.
        case noTalk
        /// The computer did not answer. What was read stays; the date is that of the last good reading.
        case broken(KovanError)
    }

    /// Whether a message can be written now, and why not.
    public enum Gate: Equatable, Sendable {
        case open
        /// A question stands on her screen: a message would answer it.
        case question
        /// She has ended, or another one is in her place.
        case ended
        /// Nobody can type to her from here.
        case readOnly(AgentReach.Refusal)
    }

    /// My message on its way. Only the computer can say that it was sent.
    public enum Fate: Equatable, Sendable {
        /// Not sent yet: she works, or cannot take it now. It goes by itself while the talk is open.
        case waiting(SayResult.Why)
        case sending
        /// The line broke after sending. The same id is asked for again; it cannot be typed twice.
        case unsure
        /// It was typed. It stays here until it shows up in the talk.
        case sent
        /// Nobody knows whether it was typed. The person looks at the terminal; the app never tries again.
        case uncertain
        /// Nothing was typed, and nothing will be.
        case failed(Failure)
    }

    public enum Failure: Equatable, Sendable {
        case ended, changed, badText, clock, noFile
        /// The phone could not note that it was about to send. Without that note a restart would forget it.
        case notKept
    }

    @Published public private(set) var phase = Phase.loading
    @Published public private(set) var items: [TalkItem] = []
    /// What she is doing now, from the last reading of the end of the talk.
    @Published public private(set) var doing: TalkWork?

    /// What to show as going on now. Nil when nothing goes on, and also when it is not certain: an old reading, a
    /// question, an end. Then a moving line would be a lie.
    public enum Activity: Equatable, Sendable {
        /// She works, and has not taken a tool in hand yet.
        case thinking
        case work(TalkWork)
    }
    public var activity: Activity? {
        guard working, phase == .ready, gate != .question, gate != .ended else { return nil }
        return doing.map(Activity.work) ?? .thinking
    }
    /// There is more before the first item.
    @Published public private(set) var more = false
    /// The first item that is new to me. It keeps its place while the talk is open.
    @Published public private(set) var firstUnread: String?
    @Published public private(set) var readAt: Date?
    /// Closed until `update` has said how she is.
    @Published public private(set) var gate = Gate.readOnly(.unknown)
    @Published public private(set) var outgoing: TalkMemory.Outgoing?
    @Published public private(set) var fate: Fate?
    /// A photo or a file that goes with my next words. It leaves the phone when it is chosen; the words go when all are there.
    public struct Attachment: Identifiable, Equatable, Sendable {
        public enum State: Equatable, Sendable { case going, there, failed(PutResult) }
        public let id: UUID
        public let name: String
        public let kind: FileKind
        public fileprivate(set) var state: State

        public init(id: UUID, name: String, kind: FileKind, state: State) {
            (self.id, self.name, self.kind, self.state) = (id, Display.seen(name), kind, state)
        }
    }
    @Published public private(set) var files: [Attachment] = []
    /// Nil: this computer takes none, or it has not said yet.
    @Published public private(set) var limits: FileLimits?
    /// The bytes of those that are not there yet.
    private var bytes: [UUID: Data] = [:]
    private var knowsLimits = false
    /// One file after the other: the computer takes one at a time from a phone, and calls the next one busy.
    private var carrying = false

    @Published public var draft = "" { didSet { if draft != oldValue { unsaved = true } } }
    /// The last look could not save the draft: the text on the screen is the only copy.
    @Published public private(set) var notSaved = false

    public let agent: AgentID
    private let source: any AgentSource
    private let memory: TalkMemory
    private let key: String
    private var record: String?
    private var cursor: String?
    private var lastRead: String?
    @Published private var working = false
    /// The note was read, so it may be written. Before that nothing is sent: an older message may stand in it.
    @Published private var remembered = false
    private var unsaved = false
    private var busy = false
    private var retries = 0
    /// How often a lost answer is asked for again before the person has to look.
    static let patience = 20

    public init(agent: AgentID, source: any AgentSource, memory: TalkMemory) {
        self.agent = agent
        self.source = source
        self.memory = memory
        key = agent.pin + "\n" + (agent.process ?? "")
        remember()
    }

    // MARK: what the app knows about her

    /// `reach` is nil when she is gone. `state` is that of her pane.
    public func update(reach: AgentReach?, state: PaneState?) {
        if working != (state == .working) { working.toggle() }
        let now: Gate
        if let reach {
            if reach.asks || state == .blocked {
                now = .question
            } else if reach.canType {
                now = .open
            } else {
                now = .readOnly(reach.refusal ?? .noProcess)
            }
        } else {
            now = .ended
        }
        if gate != now { gate = now }
    }

    // MARK: reading

    /// One look: what is new in the talk, and my waiting message if she can take it. The screen calls it again and
    /// again; two looks never run at once.
    public func look() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        if !remembered { remember() }
        await read()
        await askForLimits()
        await deliver()
        save()
    }

    /// What was said before the first item. The place of the reader does not move.
    public func readOlder() async {
        guard more, !busy, let first = items.first else { return }
        busy = true
        defer { busy = false }
        guard let page = try? await source.talk(with: agent, .older(before: first.id)), page.source == record else { return }
        let known = Set(items.map(\.id))
        items = page.items.filter { !known.contains($0.id) } + items
        more = page.more && !page.items.isEmpty
    }

    private func read() async {
        do {
            if let cursor, let page = try await newer(after: cursor) {
                append(page)
            } else {
                begin(with: try await source.talk(with: agent, .latest))
            }
        } catch TalkError.noTalk {
            phase = .noTalk
        } catch {
            if Task.isCancelled { return } // the screen went away; that is not a broken line
            phase = .broken(error as? KovanError ?? .unreachable(error.localizedDescription))
        }
    }

    /// Nil: the talk is another one now, and two talks are never joined.
    private func newer(after cursor: String) async throws -> TalkPage? {
        do {
            let page = try await source.talk(with: agent, .newer(after: cursor))
            return page.source == record ? page : nil
        } catch TalkError.changed {
            return nil
        }
    }

    private func begin(with page: TalkPage) {
        let same = page.source == record
        record = page.source
        items = page.items
        more = page.more
        firstUnread = nil
        if same, let lastRead, items.last?.id != lastRead {
            // The place is older than this page: everything on it is new.
            let next = items.firstIndex { $0.id == lastRead }.map { $0 + 1 } ?? 0
            firstUnread = items[next...].first { $0.who == .agent }?.id
        } else if !same {
            lastRead = nil
        }
        settle(page)
    }

    private func append(_ page: TalkPage) {
        let known = Set(items.map(\.id))
        let new = page.items.filter { !known.contains($0.id) }
        if !new.isEmpty { items += new }
        settle(page)
    }

    private func settle(_ page: TalkPage) {
        cursor = page.cursor
        if doing != page.doing { doing = page.doing }
        readAt = .now
        if phase != .ready { phase = .ready }
        if let outgoing, items.contains(where: { $0.said == outgoing.id }) { finish() }
    }

    /// The person has this item on the screen.
    public func seen(_ id: String) {
        guard let place = items.lastIndex(where: { $0.id == id }) else { return }
        if let lastRead, let before = items.lastIndex(where: { $0.id == lastRead }), before >= place { return }
        lastRead = id
        unsaved = true
    }

    // MARK: files

    private func askForLimits() async {
        guard !knowsLimits, gate == .open, case .ready = phase else { return }
        // An older computer has said no, and is not asked at every look. A broken line has said nothing.
        do { (limits, knowsLimits) = (try await source.fileLimits(), true) } catch {}
    }

    /// How many more go with the next words.
    public var placesLeft: Int { gate == .open && outgoing == nil ? max(0, (limits?.withWords ?? 0) - files.count) : 0 }

    /// A photo is drawn anew first, any other file goes as it is.
    public func attach(_ data: Data, name: String, isPhoto: Bool) async {
        guard placesLeft > 0, let limits else { return }
        let id = UUID()
        let (ready, kind) = await Task.detached(priority: .userInitiated) { FileForm.ready(data, isPhoto: isPhoto) }.value ?? (Data(), .other)
        guard placesLeft > 0 else { return }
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
            unsaved = true
            save()
        } else {
            files[place].state = .failed(result)
            if !result.mayPassLater { bytes[id] = nil }
        }
    }

    public func detach(_ id: UUID) async {
        guard let place = files.firstIndex(where: { $0.id == id }) else { return }
        let was = files.remove(at: place)
        bytes[id] = nil
        unsaved = true
        save()
        if was.state == .there { await source.forgetFile(id) }
    }

    // MARK: writing

    public var canSend: Bool {
        gate == .open && remembered && outgoing == nil && files.allSatisfy { $0.state == .there } && !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// Takes the draft as my message. It leaves with this call, or waits until she is ready.
    public func send() async {
        guard canSend else { return }
        outgoing = .init(text: draft.trimmingCharacters(in: .whitespacesAndNewlines), files: files.map { SentFile(id: $0.id, name: $0.name, kind: $0.kind) })
        files = []
        fate = .waiting(working ? .working : .unknown)
        draft = ""
        retries = 0
        unsaved = true
        save()
        if working { return }
        while busy { try? await Task.sleep(for: .milliseconds(20)) }
        busy = true
        defer { busy = false }
        await deliver()
        save()
    }

    /// Possible while nothing was sent, and after a failure. The text comes back into the field.
    public var canTakeBack: Bool {
        switch fate {
        case .waiting, .failed, .uncertain: return true
        case .sending, .unsure, .sent, nil: return false
        }
    }

    public func takeBack() {
        guard canTakeBack, let outgoing else { return }
        draft = draft.isEmpty ? outgoing.text : outgoing.text + "\n" + draft
        // Of a message whose files are gone only the words come back.
        if fate != .failed(.noFile) { bring(outgoing.files) }
        finish()
        save()
    }

    private func bring(_ back: [SentFile]?) {
        files = (back ?? []).map { .init(id: $0.id, name: $0.name, kind: $0.kind, state: .there) } + files
    }

    private func deliver() async {
        guard var message = outgoing else { return }
        switch fate {
        case .waiting:
            switch gate {
            case .ended: fate = .failed(.ended); return
            case .question: fate = .waiting(.question); return
            case .readOnly: fate = .waiting(.unknown); return
            case .open: if working { fate = .waiting(.working); return }
            }
        case .unsure:
            retries += 1
            if retries > Self.patience { fate = .uncertain; return }
        case .sending, .sent, .uncertain, .failed, nil:
            return
        }
        let wasTried = message.tried
        // The mark goes to the disk before the first key: after a sudden end the app must not send it again.
        if !message.tried {
            message.tried = true
            outgoing = message
            unsaved = true
            save()
            if unsaved {
                message.tried = false
                outgoing = message
                fate = .failed(.notKept)
                return
            }
        }
        if fate != .unsure { fate = .sending }
        let result = await source.say(message.text, to: agent, id: message.id, files: message.files?.map(\.id) ?? [])
        guard outgoing?.id == message.id, fate != .sent else { return }
        /// Nothing was typed, so it waits like a new one.
        func wait(_ why: SayResult.Why) {
            fate = .waiting(why)
            message.tried = false
            outgoing = message
            unsaved = true
        }
        switch result {
        case .sent: fate = items.contains { $0.said == message.id } ? nil : .sent
        case .agentEnded: fate = .failed(.ended)
        case .changed: fate = .failed(.changed)
        case .badText: fate = .failed(.badText)
        // The computer says these two before it looks the message up. About an earlier try they say nothing: that one may
        // have been typed, and only its answer was lost.
        case .clock: fate = wasTried ? .unsure : .failed(.clock)
        case .takenOff:
            if wasTried { fate = .unsure } else { wait(.unknown) }
        case .noFile: fate = .failed(.noFile)
        case .uncertain: fate = .uncertain
        case .noAnswer: fate = .unsure
        case .notReady(let why): wait(why)
        }
        if fate == nil { finish() }
    }

    private func finish() {
        outgoing = nil
        fate = nil
        unsaved = true
    }

    // MARK: remembering

    private func remember() {
        guard let note = try? memory.load(key) else { return }
        remembered = true
        record = note.source
        lastRead = note.lastRead
        let written = draft // before the phone was unlocked
        draft = [note.draft, written].filter { !$0.isEmpty }.joined(separator: "\n")
        bring(note.files)
        guard outgoing == nil, let old = note.outgoing else { return }
        if old.tried {
            // It may have arrived. Sending it now, much later, would surprise everybody: the person decides.
            outgoing = old
            fate = .uncertain
        } else {
            // It never left. A message of yesterday does not go by itself today.
            draft = draft.isEmpty ? old.text : old.text + "\n" + draft
            bring(old.files)
            unsaved = true
        }
    }

    /// Also when the screen goes away and when the app leaves the front.
    public func save() {
        guard unsaved else { return }
        // Loaded behind the lock, saved after it: first bring back what is there, or its message would be lost.
        if !remembered { remember() }
        guard remembered else { return }
        let kept = fate == .sent ? nil : outgoing
        let there = files.filter { $0.state == .there }.map { SentFile(id: $0.id, name: $0.name, kind: $0.kind) }
        let done = memory.save(.init(source: record, lastRead: lastRead, draft: draft, outgoing: kept, files: there), for: key)
        unsaved = !done
        if notSaved == done { notSaved = !done }
    }
}
