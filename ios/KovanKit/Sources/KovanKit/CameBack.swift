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
        if memory.allKept().contains(where: { isOpen($0) && !isLost($0, at: time) || lacksHerName($0, at: time) }) {
            let asked = Set(memory.allKept().filter(isOpen).map(\.id)) // not one that goes there while the list is on its way
            do {
                let answer = try await source.kept()
                isOld = answer == nil
                if let answer { hear(answer, of: asked, at: time) }
            } catch {} // a broken line says nothing, and what is written down stands all the same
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
        for entry in list.entries {
            guard let one = open[entry.id], let agent = one.agent else { continue }
            switch entry.fate {
            case .waits: break
            case .sent: memory.change(one.id, of: agent) { _ in false } // she has it, and the matter is over
            case .back(let why): memory.change(one.id, of: agent) { ($0.back, $0.name) = (why, entry.name); return true }
            case .uncertain:
                doubts.insert(one.id)
                if one.name != entry.name { memory.change(one.id, of: agent) { $0.name = entry.name; return true } }
            }
        }
    }

    /// Its end is not known, and this phone may ask for it: under another pairing it would be a stranger who asks.
    private func isOpen(_ one: TalkMemory.Outgoing) -> Bool { one.back == nil && !isForeign(one) }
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
            guard let agent = one.agent, one.back != nil || doubts.contains(one.id) || unheard.contains(one.id) || isForeign(one) || isLost(one, at: time) else { return nil }
            return Row(id: one.id, agent: agent, name: one.name ?? "", text: one.text, files: one.files ?? [], why: one.back,
                       waitsForHerTalk: unheard.contains(one.id) && mayStillGo(one, at: time))
        }
    }

    /// As her talk decides it when it is opened: not one that is wanted back, and no command of an earlier visit.
    private func mayStillGo(_ one: TalkMemory.Outgoing, at time: Date) -> Bool {
        // Had the computer said once that it lies there, and does not know it now, then it has lost its book: she may have read it.
        guard one.back == nil, one.until == nil, !isForeign(one), one.isWantedBack != true, !one.text.hasPrefix("/"), let keep = one.keep else { return false }
        return HeldMessage(one, keep: keep, fate: .asking, device: source.device).mayBeSaidUntil.map { $0 > time } == true
    }

    /// The person needs it no more. False: it stays, for the computer has to let go of a doubt or everything behind it waits on.
    public func putAway(_ row: Row, at time: Date = .now) async -> Bool {
        let isForeign = memory.allKept().first { $0.id == row.id }.map(isForeign) == true
        let answer = isForeign ? .begun : await source.dropKept(row.id)
        if answer == .noAnswer, doubts.contains(row.id) { return false }
        guard memory.change(row.id, of: row.agent, { _ in false }) else { return false }
        doubts.remove(row.id)
        rows.removeAll { $0.id == row.id }
        return true
    }
}
