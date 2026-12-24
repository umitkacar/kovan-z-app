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
        case ended, changed, badText, clock, noFile, unsigned
        /// The phone could not note that it was about to send. Without that note a restart would forget it.
        case notKept
    }

    @Published public private(set) var phase = Phase.loading
    @Published public private(set) var items: [TalkItem] = []
    /// What she is doing now, from the last reading of the end of the talk.
    @Published public private(set) var doing: TalkWork?
    /// The files that she has given here, as the computer has them now.
    @Published public private(set) var given: [GivenFile] = []
    /// Taken out by the person. A reading that left before that still names them.
    private var takenOut: Set<String> = []
    /// Everything in the order in which it happened.
    public var entries: [TalkEntry] { TalkEntry.order(items, given, more: more) }

    /// Nothing stands here, so the page says why. My own words are something, also when her talk was never read or has not begun. Only a
    /// message of before waits for the talk while that is being read: the page opens at the first thing that is new.
    public var isBlank: Bool { entries.isEmpty && (outgoing == nil || phase == .loading && fate == .uncertain) }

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
    /// Photos and files that go with my next words.
    public typealias Attachment = FileBasket.Attachment
    private let basket: FileBasket
    private var link: AnyCancellable?
    public var files: [Attachment] { basket.files }
    /// Nil: this computer takes none, or it has not said yet.
    public var limits: FileLimits? { basket.limits }
    private var knowsLimits = false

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
    /// The computer can hand her a message while she works.
    @Published private var takesNow = false
    /// The person has said so of the message that waits. It holds for this one message and for one try.
    @Published private var goesNow = false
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
        basket = FileBasket(source)
        key = agent.pin + "\n" + (agent.process ?? "")
        link = basket.objectWillChange.sink { [weak self] in self?.objectWillChange.send() }
        basket.changed = { [weak self] in
            self?.unsaved = true
            self?.save()
        }
        remember()
    }

    // MARK: what the app knows about her

    /// `reach` is nil when she is gone. `state` is that of her pane.
    public func update(reach: AgentReach?, state: PaneState?) {
        if working != (state == .working) { working.toggle() }
        if takesNow != (reach?.takesNow == true) { takesNow.toggle() }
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
        show(page.given)
    }

    private func read() async {
        do {
            if let cursor, let page = try await newer(after: cursor) {
                append(page)
            } else {
                begin(with: try await source.talk(with: agent, .latest))
            }
        } catch TalkError.noTalk, TalkError.changed {
            // Also when another one stands in her pane now: the computer has said so, and is not silent.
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
        show(page.given)
        readAt = .now
        if phase != .ready { phase = .ready }
        if let outgoing, items.contains(where: { $0.said == outgoing.id }) { finish() }
    }

    private func show(_ files: [GivenFile]?) {
        let now = (files ?? []).filter { !takenOut.contains($0.id) }
        if given != now { given = now }
    }

    /// Takes her file out of the talk, on the computer too. False: the computer did not do it, and the file stays.
    public func takeOut(_ file: GivenFile) async -> Bool {
        guard await source.forgetGiven(file.id) else { return false }
        takenOut.insert(file.id)
        show(given)
        return true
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
        do { (basket.limits, knowsLimits) = (try await source.fileLimits(), true) } catch {}
    }

    /// How many more go with the next words.
    public var placesLeft: Int { gate == .open && outgoing == nil ? max(0, (limits?.withWords ?? 0) - files.count) : 0 }

    /// A place for each at once, in the order of the names. The words wait for them.
    public func expect(_ names: [String], isPhoto: Bool) -> [UUID] { basket.expect(names, isPhoto: isPhoto, places: placesLeft) }
    /// Without data it could not be read, and gives its place back.
    public func attach(_ data: Data?, as id: UUID, isPhoto: Bool) async { await basket.attach(data, as: id, isPhoto: isPhoto) }
    public func attach(_ data: Data, name: String, isPhoto: Bool) async {
        for id in expect([name], isPhoto: isPhoto) { await attach(data, as: id, isPhoto: isPhoto) }
    }
    public func retry(_ id: UUID) async { await basket.retry(id) }
    public func canRetry(_ id: UUID) -> Bool { basket.canRetry(id) }
    public func detach(_ id: UUID) async { await basket.detach(id) }

    // MARK: writing

    public var canSend: Bool {
        gate == .open && remembered && outgoing == nil && basket.isWhole && !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// Takes the draft as my message. It leaves with this call, or waits until she is ready.
    public func send() async {
        guard canSend else { return }
        outgoing = .init(text: draft.trimmingCharacters(in: .whitespacesAndNewlines), files: basket.take())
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

    /// My message waits for the end of her work, and need not. A command, as "/clear", is no message: it always waits.
    public var canSendNow: Bool {
        fate == .waiting(.working) && working && takesNow && !goesNow && gate == .open && remembered && outgoing?.text.hasPrefix("/") == false
    }

    /// She stops where she is and reads it. A question that comes up meanwhile is never answered by it.
    public func sendNow() async {
        guard canSendNow else { return }
        goesNow = true
        while busy { try? await Task.sleep(for: .milliseconds(20)) } // that look may have taken it along already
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
        if fate != .failed(.noFile) { basket.bring(outgoing.files ?? []) }
        finish()
        save()
    }

    private func deliver() async {
        guard var message = outgoing else { return }
        switch fate {
        case .waiting:
            if gate != .open { goesNow = false }
            switch gate {
            case .ended: fate = .failed(.ended); return
            case .question: fate = .waiting(.question); return
            case .readOnly: fate = .waiting(.unknown); return
            case .open: if working, !goesNow { fate = .waiting(.working); return }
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
        let files = message.files?.map(\.id) ?? []
        // One tap is one try. When its answer is lost, the next one may go half an hour later, into other work that nobody has seen: it
        // asks what became of the message and waits like any other.
        let isNow = goesNow
        goesNow = false
        let result = isNow ? await source.sayNow(message.text, to: agent, id: message.id, files: files) : await source.say(message.text, to: agent, id: message.id, files: files)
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
        case .unsigned: fate = wasTried ? .unsure : .failed(.unsigned)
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
        goesNow = false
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
        basket.bring(note.files ?? [])
        guard outgoing == nil, let old = note.outgoing else { return }
        if old.tried {
            // It may have arrived. Sending it now, much later, would surprise everybody: the person decides.
            outgoing = old
            fate = .uncertain
        } else {
            // It never left. A message of yesterday does not go by itself today.
            draft = draft.isEmpty ? old.text : old.text + "\n" + draft
            basket.bring(old.files ?? [])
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
        let done = memory.save(.init(source: record, lastRead: lastRead, draft: draft, outgoing: kept, files: basket.arrived), for: key)
        unsaved = !done
        if notSaved == done { notSaved = !done }
    }
}
