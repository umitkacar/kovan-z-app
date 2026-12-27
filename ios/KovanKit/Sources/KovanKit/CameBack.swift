import Foundation

/// Messages that waited at the computer and did not reach her, for all agents. Nobody opens the talk of one who has ended: without this
/// the person would go on believing that she has read it.
///
/// The computer says for a day only what became of a message. So the phone writes down what it hears, and a row stands until the person
/// puts it away, also when the app is opened again after a week.
@MainActor
public final class CameBack {
    public struct Row: Identifiable, Equatable, Sendable {
        public let id: UUID
        public let agent: AgentID
        /// As the computer calls her. Empty: it has never said it.
        public let name: String
        public let text: String
        public let files: [SentFile]
        /// Why it came back. Nil: it may have arrived after all.
        public let why: KeptFate.Back?
        /// The computer has never heard of it, and it goes as soon as her talk is opened.
        public var waitsForHerTalk = false
        public var removal: Removal?
    }

    public enum Removal: Equatable, Sendable {
        case gone, tooLate, noAnswer, notWritten, changed
    }

    public private(set) var rows: [Row] = []
    private let source: any AgentSource
    private let memory: TalkMemory
    private var asked: Date?
    private var isOld = false, busy = false
    /// What the last list called uncertain. That can still turn into "sent", so it is not written down.
    private var doubts: Set<UUID> = []
    /// What the last list did not name. The computer holds nothing back for these, and outside of her talk nothing sends them.
    private var unheard: Set<UUID> = []
    /// Wanted back, and the last list said that they wait there all the same.
    private var wished: Set<UUID> = []
    private var removing: Set<UUID> = []
    /// So long one may be on its way at this very moment.
    static let underway = 60.0
    /// Nobody waits before the screen for it, and most of the time there is nothing to ask for.
    static let pause = 30.0, pauseWhenOld = 600.0
    /// So long after it was sent the computer still knows of it, whatever became of it.
    static let remembered = 24 * 3_600.0

    public init(_ source: any AgentSource, memory: TalkMemory? = nil) { (self.source, self.memory) = (source, memory ?? source.memory) }

    /// Asks only while it is open what became of a message of this phone. `now`: the person has pulled the list.
    public func look(now: Bool = false, at time: Date = .now) async {
        if !now, let asked, abs(time.timeIntervalSince(asked)) < (isOld ? Self.pauseWhenOld : Self.pause) { return }
        guard !busy else { return }
        busy = true
        defer { busy = false }
        asked = time
        let records = memory.allKept()
        let pendingIDs = Set(records.filter(pending).map(\.id))
        if !pendingIDs.isEmpty || records.contains(where: { isOpen($0) && !isLost($0, at: time) || lacksHerName($0, at: time) }) {
            let asked = Set(records.filter(isOpen).map(\.id)).union(pendingIDs) // not one that goes there while the list is on its way
            do {
                let answer = try await source.kept()
                isOld = answer == nil
                if let answer {
                    hear(answer, of: asked, at: time)
                    await letGo(of: answer)
                }
                for one in memory.allKept() where pendingIDs.contains(one.id) && pending(one) {
                    if let agent = one.agent, !removing.contains(one.id) {
                        _ = await drop(one.id, agent: agent, dismissDoubt: false)
                    }
                }
            } catch {} // A failed list leaves the intent on disk until the next reading.
        }
        draw(at: time)
    }

    private func hear(_ list: KeptList, of asked: Set<UUID>, at time: Date) {
        (doubts, unheard) = ([], [])
        // An open talk hears by itself that a message has come back, and not for whom it was.
        let names = Dictionary(list.entries.map { ($0.id, $0.name) }) { $1 }
        for one in memory.allKept() where one.back != nil && (one.name ?? "").isEmpty && !isForeign(one) {
            if let agent = one.agent, let name = names[one.id], !name.isEmpty { memory.change(one.id, of: agent) { $0.name = name; return true } }
        }
        let open = Dictionary(memory.allKept().filter(isOpen).map { ($0.id, $0) }) { $1 }
        // The computer names for a day whatever it has got. The person may have left her talk, and believes that it goes from anywhere.
        let named = Set(list.entries.map(\.id))
        for one in open.values where asked.contains(one.id) && !named.contains(one.id) && time > (one.made ?? .distantPast).addingTimeInterval(Self.underway) { unheard.insert(one.id) }
        for one in memory.allKept() where pending(one) && asked.contains(one.id) {
            guard let agent = one.agent, let fate = list.fates[one.id] else { continue }
            switch fate {
            case .sent: memory.change(one.id, of: agent) { $0.removed?.isTooLate = true; return true }
            case .back: memory.change(one.id, of: agent) { _ in false }
            case .waits, .uncertain: break
            }
        }
        for entry in list.entries {
            guard let one = open[entry.id], let agent = one.agent else { continue }
            switch entry.fate {
            // That it lay there once is worth knowing when the computer names it no more.
            case .waits(_, let until): if one.until == nil { memory.change(one.id, of: agent) { $0.until = until; return true } }
            case .sent: memory.change(one.id, of: agent) { _ in false } // she has it, and the matter is over
            case .back(let why): memory.change(one.id, of: agent) { ($0.back, $0.name) = (why, entry.name); return true }
            case .uncertain:
                doubts.insert(one.id)
                if one.name != entry.name { memory.change(one.id, of: agent) { $0.name = entry.name; return true } }
            }
        }
    }

    /// The person took it back where nobody answered, and left her talk. The computer still has it and would give it to her. An open talk asks by
    /// itself, and sooner: only what stood there in the list before as well is asked for here.
    private func letGo(of list: KeptList) async {
        func isWished(_ id: UUID) -> TalkMemory.Outgoing? { memory.allKept().first { $0.id == id && isOpen($0) && $0.isWantedBack == true } }
        let waiting = list.entries.filter { if case .waits = $0.fate { return isWished($0.id) != nil } else { return false } }
        let again = waiting.filter { wished.contains($0.id) }
        wished = Set(waiting.map(\.id))
        for entry in again {
            // The person can have changed their mind while the one before was asked for.
            guard let agent = isWished(entry.id)?.agent, await source.dropKept(entry.id) == .dropped else { continue }
            // Its words are nowhere else: they stand among what did not reach her, until the person puts them away.
            memory.change(entry.id, of: agent) { ($0.back, $0.name) = (.dropped, entry.name); return true }
            wished.remove(entry.id)
        }
    }

    private func pending(_ one: TalkMemory.Outgoing) -> Bool {
        one.removed?.isTooLate == false && !isForeign(one)
    }

    /// Its end is not known, and this phone may ask for it: under another pairing it would be a stranger who asks.
    private func isOpen(_ one: TalkMemory.Outgoing) -> Bool { one.removed == nil && one.back == nil && !isForeign(one) }
    private func isForeign(_ one: TalkMemory.Outgoing) -> Bool { (one.device ?? "") != source.device }

    /// The computer can still say her name.
    private func lacksHerName(_ one: TalkMemory.Outgoing, at time: Date) -> Bool {
        one.back != nil && (one.name ?? "").isEmpty && !isForeign(one) && time.timeIntervalSince(one.made ?? .distantPast) <= Self.remembered
    }

    /// The computer does not know any more what became of it, and the phone was never told.
    private func isLost(_ one: TalkMemory.Outgoing, at time: Date) -> Bool {
        one.back == nil && time.timeIntervalSince(one.made ?? .distantPast) > Self.remembered
    }

    private func draw(at time: Date) {
        rows = memory.allKept().compactMap { one in
            guard let agent = one.agent, one.removed != nil || one.back != nil || doubts.contains(one.id) || unheard.contains(one.id) || isForeign(one) || isLost(one, at: time) else { return nil }
            return Row(id: one.id, agent: agent, name: one.name ?? "", text: one.text, files: one.files ?? [], why: one.back,
                       waitsForHerTalk: unheard.contains(one.id) && mayStillGo(one, at: time),
                       removal: one.removed.map { $0.isTooLate ? .tooLate : .noAnswer })
        }
    }

    /// As her talk decides it when it is opened: not one that is wanted back, and no command of an earlier visit.
    private func mayStillGo(_ one: TalkMemory.Outgoing, at time: Date) -> Bool {
        // Had the computer said once that it lies there, and does not know it now, then it has lost its book: she may have read it.
        guard one.back == nil, one.until == nil, !isForeign(one), one.isWantedBack != true, !one.text.hasPrefix("/"), let keep = one.keep else { return false }
        return HeldMessage(one, keep: keep, fate: .asking, device: source.device).mayBeSaidUntil.map { $0 > time } == true
    }

    /// Persist the intent before yielding. A different row may be removed while this one is in flight.
    public func putAway(_ row: Row, at time: Date = .now) async -> Removal {
        guard !removing.contains(row.id) else { return .noAnswer }
        let key = TalkMemory.key(of: row.agent)
        guard let note = try? memory.load(key) else { return .notWritten }
        guard let one = note.lying.first(where: { $0.id == row.id }), one.agent == row.agent else { return .changed }
        if one.removed?.isTooLate == true && row.removal != .tooLate { return .tooLate }
        if one.back != nil || isForeign(one) || isLost(one, at: time) || one.removed?.isTooLate == true {
            guard memory.change(row.id, of: row.agent, { _ in false }) else { return .notWritten }
            draw(at: time)
            return .gone
        }
        if one.removed == nil {
            guard memory.change(row.id, of: row.agent, {
                $0.isWantedBack = true
                $0.removed = .init(isTooLate: false)
                return true
            }) else { return .notWritten }
        }
        let result = await drop(row.id, agent: row.agent, dismissDoubt: doubts.contains(row.id))
        draw(at: time)
        return result
    }

    private func drop(_ id: UUID, agent: AgentID, dismissDoubt: Bool) async -> Removal {
        guard removing.insert(id).inserted else { return .changed }
        defer { removing.remove(id) }
        let answer = await source.dropKept(id)
        guard let note = try? memory.load(TalkMemory.key(of: agent)) else { return .notWritten }
        guard let one = note.lying.first(where: { $0.id == id }) else { return answer == .begun ? .changed : .gone }
        guard pending(one) else { return one.removed?.isTooLate == true ? .tooLate : .changed }
        if answer == .noAnswer { return .noAnswer }
        let late = answer == .begun && !dismissDoubt
        guard memory.change(id, of: agent, {
            $0.removed?.isTooLate = late
            return late
        }) else { return .notWritten }
        doubts.remove(id)
        return late ? .tooLate : .gone
    }
}
