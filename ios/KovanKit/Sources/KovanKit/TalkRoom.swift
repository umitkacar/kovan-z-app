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
    public var isBlank: Bool { entries.isEmpty && held.isEmpty && (outgoing == nil || phase == .loading && fate == .uncertain) }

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
    /// My last message that somebody has got for certain. `fate` becomes nil also when nobody knows what became of it, and then it is not here.
    @Published public private(set) var arrival: Arrival?
    public struct Arrival: Equatable, Sendable {
        public enum What: Sendable { case atHer, atTheComputer }
        public let id: UUID, what: What
    }
    /// My messages that lie at the computer, oldest first. The phone may be locked: they do not need it any more.
    @Published public private(set) var held: [HeldMessage] = []
    /// The computer did not answer when the person wanted this one back, so it is still there.
    @Published public private(set) var notTakenBack: UUID?
    /// The computer did not answer when this one was to go now. The next look knows more.
    @Published public private(set) var noWord: UUID?
    /// It was to go now and could not: somebody at the computer has just written to her, or the tap came too late. It waits as before, and
    /// without a word the tap would look like none.
    @Published public private(set) var notNow: UUID?
    /// Photos and files that go with my next words.
    public typealias Attachment = FileBasket.Attachment
    private let basket: FileBasket
    private var link: AnyCancellable?
    public var files: [Attachment] { basket.files }
    /// Nil: this computer takes none, or it has not said yet.
    public var limits: FileLimits? { basket.limits }
    private var knowsLimits = false

    @Published public var draft = "" { didSet { if draft != oldValue { unsaved = true; if draft.isEmpty { mayBeRead = false } } } }
    /// Words of which nobody knows whether she has read them have come back into the draft. It holds until the draft is sent or empty.
    @Published public private(set) var mayBeRead = false
    /// The last look could not save the draft: the text on the screen is the only copy.
    @Published public private(set) var notSaved = false
    /// The person has given her a message while this page was open.
    @Published public private(set) var hasWritten = false

    public let agent: AgentID
    private var source: any AgentSource
    private let memory: TalkMemory
    private let key: String
    private var record: String?
    private var cursor: String?
    private var lastRead: String?
    @Published private var working = false
    /// The computer can hand her a message while she works.
    @Published private var takesNow = false
    @Published private var nowWhy: AgentReach.NowWhy?
    /// The computer takes a message in her place while she is not free.
    private var keeps = false
    /// Says when a message was written, in the language of the person. Without it nothing is left at the computer.
    private let written: (@Sendable (Date) -> String)?
    private let now: @Sendable () -> Date
    /// The one that is asked to go now, and the one that is taken back, until the computer has answered.
    @Published private var moving: UUID?
    /// The person has said so of the message that waits. It holds for this one message and for one try.
    @Published private var goesNow = false
    /// "Now" is a tap on what she does at this moment. Older than half a minute it does not go, and the message waits like any other.
    private var nowTap: TapTime?
    /// The note was read, so it may be written. Before that nothing is sent: an older message may stand in it.
    @Published private var remembered = false
    private var unsaved = false
    /// Of my messages at the computer, those that the last note names.
    private var noted: Set<UUID> = []
    private var busy = false
    private var retries = 0
    var taps = TapAges.shared
    /// Given on an earlier visit to her page, and not on this one.
    private var fromBefore: Set<UUID> = []
    /// How often a lost answer is asked for again before the person has to look.
    static let patience = 20

    public init(agent: AgentID, source: any AgentSource, memory: TalkMemory, now: @escaping @Sendable () -> Date = { .now }, written: (@Sendable (Date) -> String)? = nil) {
        (self.written, self.now) = (written, now)
        self.agent = agent
        self.source = source
        self.memory = memory
        basket = FileBasket(source)
        key = TalkMemory.key(of: agent)
        link = basket.objectWillChange.sink { [weak self] in self?.objectWillChange.send() }
        basket.changed = { [weak self] in
            self?.unsaved = true
            self?.save()
        }
        remember()
    }

    /// One room for one agent, whatever page asks for it: the hive keeps her page in one tab while the Inbox opens her in another. Two rooms
    /// would write over each other's note, and an older draft would come over a newer one. It lives as long as a page holds it.
    public static func of(_ agent: AgentID, source: any AgentSource, memory: TalkMemory, written: (@Sendable (Date) -> String)? = nil) -> TalkRoom {
        open = open.filter { $0.value.room != nil }
        let name = [memory.name, source.device, TalkMemory.key(of: agent)].joined(separator: "\n")
        if let room = open[name]?.room {
            room.isOpened(by: source)
            return room
        }
        let room = TalkRoom(agent: agent, source: source, memory: memory, written: written)
        open[name] = Open(room: room)
        return room
    }

    private struct Open { weak var room: TalkRoom? }
    private static var open: [String: Open] = [:]

    /// The way to the computer can be a newer one by now. And whoever opens her page anew is on a new visit to it.
    private func isOpened(by source: any AgentSource) {
        self.source = source
        basket.source = source
        fromBefore.formUnion(held.map(\.id) + [outgoing?.id].compactMap { $0 })
        // A command that never left comes back into the field, as after a new start of the app.
        if let outgoing, !outgoing.tried, outgoing.text.hasPrefix("/"), canTakeBack { takeBack() }
    }

    // MARK: what the app knows about her

    /// `reach` is nil when she is gone. `state` is that of her pane.
    public func update(reach: AgentReach?, state: PaneState?) {
        if working != (state == .working) { working.toggle() }
        if takesNow != (reach?.takesNow == true) { takesNow.toggle() }
        keeps = reach?.keeps == true
        if nowWhy != reach?.nowWhy { nowWhy = reach?.nowWhy }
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
        // Her page went away meanwhile. A cancelled call sends nothing, and the message would stand there as one that may have arrived.
        guard !Task.isCancelled else { return save() }
        await deliver()
        await askForKept()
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
        takeOver()
        if let outgoing, items.contains(where: { $0.said == outgoing.id }) {
            hasArrived(outgoing.id, .atHer)
            finish()
        }
        let here = Set(items.compactMap(\.said))
        if held.contains(where: { here.contains($0.id) }) {
            for one in held where here.contains(one.id) && one.removed != nil {
                memory.change(one.id, of: agent) { $0.removed?.isTooLate = true; return true }
            }
            leave { here.contains($0.id) && $0.removed == nil }
        }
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

    /// So many go with one message, when more than that stand here: two that came back can bring them together. Nil: they are not too many.
    public var tooManyFor: Int? {
        guard let most = limits?.withWords, files.count > most else { return nil }
        return most
    }

    public var canSend: Bool {
        gate == .open && tooManyFor == nil && remembered && outgoing == nil && basket.isWhole && !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// Takes the draft as my message. It leaves with this call, or waits until she is ready.
    public func send() async {
        guard canSend else { return }
        let keep = keeps ? written.flatMap { Keep(line: $0(.now), seenMS: seenMS, talk: record) } : nil
        outgoing = .init(text: draft.trimmingCharacters(in: .whitespacesAndNewlines), files: basket.take(), keep: keep,
                         device: keep == nil ? nil : source.device, agent: keep == nil ? nil : agent, made: now())
        if let outgoing { taps.given(outgoing.id) }
        fate = .waiting(working ? .working : .unknown)
        hasWritten = true
        draft = ""
        retries = 0
        unsaved = true
        save()
        if working, keep == nil { return }
        while busy { try? await Task.sleep(for: .milliseconds(20)) }
        busy = true
        defer { busy = false }
        await deliver()
        save()
    }

    /// The time of her newest words that the person has seen, as the computer wrote it. Too small a number only puts a line before the
    /// message; too large a one would let an old "yes" answer something new.
    private var seenMS: Int64 {
        guard let lastRead, let place = items.lastIndex(where: { $0.id == lastRead }) else { return 0 }
        let hers = items[...place].last { item in
            if item.who == .agent, case .text = item.body { return true } else { return false }
        }
        return hers.map { Int64(($0.at.timeIntervalSince1970 * 1000).rounded()) } ?? 0
    }

    /// My message waits for the end of her work, and need not. A command, as "/clear", is no message: it always waits.
    public var canSendNow: Bool {
        fate == .waiting(.working) && working && takesNow && !goesNow && gate == .open && remembered && outgoing?.text.hasPrefix("/") == false
    }

    /// Why the button "Send now" is missing under the message that waits on the phone. Said only where it would stand.
    public var whyNotNow: AgentReach.NowWhy? {
        fate == .waiting(.working) && working && !takesNow && gate == .open && outgoing?.text.hasPrefix("/") == false ? nowWhy : nil
    }

    /// She stops where she is and reads it. A question that comes up meanwhile is never answered by it.
    public func sendNow() async {
        guard canSendNow else { return }
        (goesNow, notNow, nowTap) = (true, nil, TapTime())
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

    /// What is still to be asked, for whoever wants to wait for it. Nil: the words are in the field already.
    @discardableResult
    public func takeBack() -> Task<Void, Never>? {
        guard canTakeBack, let outgoing else { return nil }
        if let keep = outgoing.keep, outgoing.tried {
            // "Not now" is no proof: an earlier try can still be on its way there. Only the computer's word that it lets go makes the words
            // free for another message.
            var one = HeldMessage(outgoing, keep: keep, fate: .asking, device: source.device)
            one.isWantedBack = true // with the tap: the app can end before the task below begins
            held.append(one)
            finish()
            save()
            return Task { await letGo(one) }
        }
        draft = draft.isEmpty ? outgoing.text : outgoing.text + "\n" + draft
        if fate == .uncertain { mayBeRead = true }
        // Of a message whose files are gone only the words come back.
        if fate != .failed(.noFile) { basket.bring(outgoing.files ?? []) }
        finish()
        save()
        return nil
    }

    private func deliver() async {
        takeOver()
        guard var message = outgoing else { return }
        switch fate {
        case .waiting:
            // It never left, and the person has long been elsewhere: words of yesterday do not go by themselves today. With `keep` an earlier
            // try may be on its way, and the computer has to let go of it first.
            if let made = message.made, now().timeIntervalSince(made) > Keep.good || taps.isTooOld(message.id) {
                takeBack()
                return
            }
            if gate != .open { goesNow = false }
            switch gate {
            case .ended: fate = .failed(.ended); return
            case .question: fate = .waiting(.question); return
            case .readOnly: fate = .waiting(.unknown); return
            case .open: if working, !goesNow, message.keep == nil || !keeps { fate = .waiting(.working); return }
            }
        case .unsure:
            retries += 1
            if retries > (message.keep == nil ? Self.patience : 1) { // one that keeps messages has a list to be asked for
                guard let keep = message.keep else { fate = .uncertain; return }
                held.append(HeldMessage(message, keep: keep, fate: .asking, device: source.device)) // the computer's list knows it
                return finish()
            }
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
        let keep = message.keep.map { aged($0, of: message.id, made: message.made) }
        let result = await TapTime.hold(isNow ? nowTap : nil) { [source, agent, message] in
            if let keep { return await source.say(message.text, to: agent, id: message.id, files: files, keep: keep, now: isNow) }
            return isNow ? await source.sayNow(message.text, to: agent, id: message.id, files: files)
                : await source.say(message.text, to: agent, id: message.id, files: files)
        }
        takeOver()
        guard outgoing?.id == message.id, fate != .sent else { return }
        /// Nothing was typed, so it waits like a new one.
        func wait(_ why: SayResult.Why) {
            fate = .waiting(why)
            message.tried = message.keep != nil // with it an earlier try may still arrive, so a restart must not take it for new
            outgoing = message
            unsaved = true
        }
        switch result {
        case .sent:
            hasArrived(message.id, .atHer)
            fate = items.contains { $0.said == message.id } ? nil : .sent
            unsaved = true // else the note would go on saying that it may have arrived
        case .kept(let known):
            if case .waits = known { hasArrived(message.id, .atTheComputer) }
            hold(message, known)
        // The computer lets nothing of mine go behind it before it is certain, so it stands among those that lie there.
        case .uncertain where message.keep != nil: hold(message, .uncertain)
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
        case .notReady(let why):
            wait(why)
            if isNow { notNow = message.id }
        }
        if case .failed = fate, !wasTried {
            // The person reads now that nothing was sent. So it is, also after a new start: its words are only words again.
            message.tried = false
            outgoing = message
            unsaved = true
        }
        if fate == nil { finish() }
        save() // the look goes on to other calls, and the app can end in each of them
    }

    // MARK: what lies at the computer

    /// The computer has it now, and the field is free again.
    private func hold(_ message: TalkMemory.Outgoing, _ known: KeptFate) {
        guard let keep = message.keep else { fate = .uncertain; return } // nobody asked for it
        held.append(HeldMessage(message, keep: keep, fate: .known(known), device: source.device))
        fate = nil
    }

    /// Those that a tap has asked about since the last list left: it is older than the answer to the tap.
    private var tapped: Set<UUID> = []

    /// Nothing goes behind one of which nobody knows whether it was typed.
    public func isBehindUncertain(_ message: HeldMessage) -> Bool {
        held.prefix { $0.id != message.id }.contains { $0.fate == .known(.uncertain) && !$0.isForeign }
    }

    /// One look at the computer's list. It knows more than the phone, also of what happened while the phone was locked.
    /// `settled`: the one that is taken back at this moment. Of it the list alone is heard: to ask for it again, or to have it let go of once
    /// more, would lead back here. Returns whether the computer names it; nil: it did not answer.
    @discardableResult
    private func askForKept(settled: UUID? = nil) async -> Bool? {
        takeOver() // what was put away in the Inbox is not asked for any more
        guard held.contains(where: { !$0.isOver }) else { return nil }
        let asked = Set(held.filter { !$0.isOver }.map(\.id)) // not one that goes there while the list is on its way
        if settled == nil { tapped = Set([moving].compactMap { $0 }) }
        let answer: KeptList?
        do { answer = try await source.kept() } catch { return nil } // a broken line says nothing
        guard let list = answer else { // an older computer in the place of the one that took them
            for id in asked where !tapped.contains(id) { know(id, .uncertain) }
            return nil
        }
        takeOver() // the same, while the list was on its way
        for id in held.map(\.id) where asked.contains(id) {
            takeOver()
            // As it stands now: while the one before was asked for, the person may have tapped this one.
            guard moving != id || settled == id, settled != nil || !tapped.contains(id), let message = held.first(where: { $0.id == id }), !message.isOver else { continue }
            if message.removed != nil {
                switch list.fates[id] {
                case .sent?: settleRemoval(id, .begun)
                case .back?: settleRemoval(id, .dropped)
                default: if settled == nil { await letGo(message) }
                }
                continue
            }
            guard let fate = list.fates[message.id] else {
                if settled == nil { await askOnce(message) }
                continue
            }
            if settled != nil {
                know(id, fate)
                continue
            }
            // Wanted back where nobody answered: the computer has it, and would still give it to her.
            if message.isWantedBack, case .waits = fate { await letGo(message) } else { know(message.id, fate) }
        }
        return settled.map { list.fates[$0] != nil }
    }

    /// It is not on the list any more, and that alone is no proof that she has it. The same id says what became of it and is never typed
    /// twice. Later than the computer would have kept it nobody asks: one that has lost its book would take it for new.
    private func askOnce(_ message: HeldMessage) async {
        // Of one that is uncertain by now only the person can say whether they want its words.
        if message.isWantedBack { return message.fate == .known(.uncertain) ? () : await letGo(message) }
        guard mayBeSaid(message) else { return know(message.id, .uncertain) }
        switch await source.say(message.text, to: agent, id: message.id, files: message.files.map(\.id), keep: aged(message.keep, of: message.id, made: message.made), now: false) {
        case .sent: know(message.id, .sent)
        case .kept(let fate): know(message.id, fate)
        case .uncertain: know(message.id, .uncertain)
        case .agentEnded, .changed: know(message.id, .uncertain) // she is gone, and whether she had it nobody says
        case .notReady, .badText, .clock, .unsigned, .takenOff, .noFile, .noAnswer: break // the next look
        }
    }

    /// Since the tap that gave it. The clock on the wall can be set by hand or by the net, so it is asked only where there is no other; and when it
    /// stands before the tap, nobody can say the age.
    private func aged(_ keep: Keep, of id: UUID, made: Date?) -> Keep {
        var keep = keep
        let age = taps.age(of: id) ?? made.map { now().timeIntervalSince($0) }
        keep.oldMS = age.flatMap { $0 >= 0 ? Int64(($0 * 1000).rounded()) : nil }
        return keep
    }

    private func know(_ id: UUID, _ fate: KeptFate) {
        guard let place = held.firstIndex(where: { $0.id == id }) else { return }
        if held[place].removed != nil {
            switch fate {
            case .sent: settleRemoval(id, .begun)
            case .back: settleRemoval(id, .dropped)
            default: break
            }
            return
        }
        if fate == .sent, items.contains(where: { $0.said == id }) { return leave { $0.id == id } }
        if fate == .back(.dropped) { return bringBack(held[place]) }
        defer { forgive(id) }
        if case .waits = fate {} else if notNow == id { notNow = nil } // while it waits the word stands
        guard held[place].fate != .known(fate) else { return }
        held[place].fate = .known(fate)
        unsaved = true
    }

    /// The computer has spoken of it, so nothing is open about the last tap any more.
    private func forgive(_ id: UUID) {
        if noWord == id { noWord = nil }
        if notTakenBack == id { notTakenBack = nil }
    }

    private func leave(_ gone: (HeldMessage) -> Bool) {
        held.removeAll(where: gone)
        if let id = notNow, id != outgoing?.id, !held.contains(where: { $0.id == id }) { notNow = nil }
        for id in [notTakenBack, noWord].compactMap({ $0 }) where !held.contains(where: { $0.id == id }) { forgive(id) }
        unsaved = true
    }

    /// As with one that waits on the phone, and only for the first one: she reads them in their order.
    public func canSendNow(_ message: HeldMessage) -> Bool {
        // As it stands now, and not as it stood when the button was drawn.
        guard let message = held.first(where: { $0.id == message.id }), message.removed == nil, case .known(.waits(.working, _)) = message.fate, working, takesNow, gate == .open, moving == nil, !message.text.hasPrefix("/") else { return false }
        return held.first { !$0.isOver }?.id == message.id
    }

    /// As above, for the first one that waits at the computer.
    public func whyNotNow(_ message: HeldMessage) -> AgentReach.NowWhy? {
        guard case .known(.waits(.working, _)) = message.fate, working, !takesNow, gate == .open, !message.text.hasPrefix("/") else { return nil }
        return held.first { !$0.isOver }?.id == message.id ? nowWhy : nil
    }

    /// One tap is one try. Whatever becomes of its answer, the list says how the message stands.
    public func sendNow(_ message: HeldMessage) async {
        takeOver()
        guard canSendNow(message) else { return }
        (moving, notNow) = (message.id, nil)
        tapped.insert(message.id)
        // A change of mind: else it would be taken away behind the person's back.
        if let place = held.firstIndex(where: { $0.id == message.id }), held[place].isWantedBack {
            held[place].isWantedBack = false
            unsaved = true
            save()
        }
        defer { moving = nil }
        let keep = aged(message.keep, of: message.id, made: message.made)
        let result = await TapTime.hold(TapTime()) { [source, agent] in
            await source.say(message.text, to: agent, id: message.id, files: message.files.map(\.id), keep: keep, now: true)
        }
        switch result {
        case .sent: know(message.id, .sent)
        case .kept(let fate):
            know(message.id, fate)
            if case .waits = fate { notNow = message.id }
        case .uncertain: know(message.id, .uncertain)
        // Nothing was typed by this tap, for certain, and it lies there as before.
        case .notReady, .clock, .unsigned: notNow = message.id
        default: noWord = message.id
        }
        save()
    }

    /// It goes by itself as soon as the computer answers: only then the page may say so.
    public func goesByItself(_ message: HeldMessage) -> Bool {
        !message.isWantedBack && mayBeSaid(message)
    }

    /// Not a command out of the notes: whoever has left her page and opens it to read does not mean "/clear" any more.
    private func mayBeSaid(_ message: HeldMessage) -> Bool {
        if fromBefore.contains(message.id), message.text.hasPrefix("/") { return false }
        return message.mayBeSaidUntil.map { $0 > now() } == true && !taps.isTooOld(message.id)
    }

    /// The person waits for the computer's answer about this one.
    public func isAsking(_ message: HeldMessage) -> Bool { moving == message.id }

    /// Another one of mine goes before it.
    public func isLater(_ message: HeldMessage) -> Bool { held.prefix { $0.id != message.id }.contains { !$0.isOver } }

    public func canTakeBack(_ message: HeldMessage) -> Bool {
        if moving != nil || message.removed != nil { return false }
        switch message.fate {
        case .known(.sent): return false
        case .asking, .known(.waits), .known(.back), .known(.uncertain): return true
        }
    }

    /// The words come back into the field when the computer has let go of them: else they could be there twice.
    public func takeBack(_ message: HeldMessage) async {
        if canTakeBack(message) { await letGo(message) }
    }

    private func settleRemoval(_ id: UUID, _ answer: DropResult) {
        guard answer != .noAnswer else { return }
        memory.change(id, of: agent) { one in
            guard let mark = one.removed, !mark.isTooLate else { return true }
            if answer == .dropped { return false }
            one.removed?.isTooLate = true
            return true
        }
        takeOver()
    }

    private func letGo(_ message: HeldMessage) async {
        // On the disk before the call: whatever becomes of its answer, nothing gives this one to her again.
        if let place = held.firstIndex(where: { $0.id == message.id }), !held[place].isWantedBack {
            held[place].isWantedBack = true
            unsaved = true
            save()
        }
        guard moving == nil else { return } // one after the other; the next look finds the wish
        moving = message.id
        defer { moving = nil }
        tapped.insert(message.id)
        let answer = message.isForeign ? .begun : await source.dropKept(message.id)
        takeOver()
        guard let now = held.first(where: { $0.id == message.id }), now.fate != .known(.sent) else { return save() } // she has it meanwhile
        if now.removed != nil { return settleRemoval(message.id, answer) }
        let isBack = now.back != nil // nothing was typed, and nothing will be
        switch answer {
        case .noAnswer where !isBack:
            notTakenBack = message.id
            return
        // She has it, or gets it this moment. Of one that is uncertain here the list may know more by now; when it does not, as with an
        // older computer, the person has looked and decides.
        case .begun where !isBack:
            let isNamed = now.isForeign ? nil : await askForKept(settled: message.id)
            guard let then = held.first(where: { $0.id == message.id }) else { return save() }
            if now.fate != .known(.uncertain) {
                // The computer does not name it any more, so it will never say what became of it. The person decides with the next tap.
                if isNamed == false, !then.isOver { know(message.id, .uncertain) }
                return save()
            }
            guard then.fate == .known(.uncertain) else { return save() }
        case .dropped, .begun, .noAnswer: break
        }
        bringBack(now)
        save()
    }

    private func bringBack(_ message: HeldMessage) {
        draft = draft.isEmpty ? message.text : message.text + "\n" + draft
        if message.fate == .known(.uncertain) { mayBeRead = true }
        if message.back != .noFile { basket.bring(message.files) }
        leave { $0.id == message.id }
    }

    private func hasArrived(_ id: UUID, _ what: Arrival.What) {
        if arrival != Arrival(id: id, what: what) { arrival = Arrival(id: id, what: what) }
    }

    private func finish() {
        if notNow == outgoing?.id { notNow = nil }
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
        if note.mayBeRead == true, !draft.isEmpty { mayBeRead = true }
        basket.bring(note.files ?? [])
        noted = Set(note.lying.map(\.id))
        fromBefore.formUnion((note.kept ?? []).map(\.id) + [note.outgoing?.id].compactMap { $0 })
        held = (note.kept ?? []).compactMap { one in one.keep.map { HeldMessage(one, keep: $0, fate: one.back.map { .known(.back($0)) } ?? .asking, device: source.device) } } + held
        guard outgoing == nil, let old = note.outgoing else { return }
        if old.tried, let keep = old.keep {
            // Its answer was lost with the app. The computer's list says whether it lies there.
            held.append(HeldMessage(old, keep: keep, fate: old.back.map { .known(.back($0)) } ?? .asking, device: source.device))
            unsaved = true
        } else if old.tried {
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

    /// The Inbox writes into the same note: what it has heard of a message, and that the person has put one away.
    private func takeOver() {
        guard !noted.isEmpty || outgoing?.tried == true, let note = try? memory.load(key) else { return }
        if let until = note.outgoing?.until, note.outgoing?.id == outgoing?.id, outgoing?.until == nil { outgoing?.until = until }
        let there = Dictionary(note.lying.map { ($0.id, $0) }) { $1 }
        if let current = outgoing, current.tried, let keep = current.keep {
            if let marked = there[current.id], marked.removed != nil {
                held.append(HeldMessage(marked, keep: keep, fate: .asking, device: source.device))
                noted.insert(current.id)
                finish()
            } else if noted.contains(current.id), there[current.id] == nil {
                finish()
            }
        }
        held.removeAll { noted.contains($0.id) && there[$0.id] == nil && $0.fate != .known(.sent) }
        for place in held.indices {
            guard let one = there[held[place].id] else { continue }
            held[place].name = one.name
            if let mark = one.removed {
                held[place].removed = mark
                held[place].isWantedBack = true
            }
            if held[place].until == nil { held[place].until = one.until }
            if !held[place].isOver, let why = one.back { held[place].fate = .known(.back(why)) }
        }
    }

    /// Also when the screen goes away and when the app leaves the front.
    public func save() {
        guard unsaved else { return }
        // Loaded behind the lock, saved after it: first bring back what is there, or its message would be lost.
        if !remembered { remember() }
        guard remembered else {
            if !notSaved { notSaved = true } // the old note cannot be read, and is never replaced: the words stand on the screen alone
            return
        }
        takeOver()
        let open = fate == .sent ? nil : outgoing
        let kept = held.filter { $0.fate != .known(.sent) }.map(\.note)
        let done = memory.save(.init(source: record, lastRead: lastRead, draft: draft, outgoing: open, files: basket.arrived, kept: kept, mayBeRead: mayBeRead), for: key)
        unsaved = !done
        if done {
            noted = Set(kept.map(\.id))
            if let open, open.tried, open.keep != nil { noted.insert(open.id) }
        }
        if notSaved == done { notSaved = !done }
    }
}
