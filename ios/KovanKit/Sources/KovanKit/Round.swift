import Foundation

/// The person goes through everybody who needs them, one after the other, each on her own page. It leads and decides nothing: it never goes
/// on by itself, and nothing is sent by it. The order is that of the beginning, and whoever comes later stands behind. It lives in memory
/// alone.
public struct Round: Equatable, Sendable {
    /// In this order: a question, an error, an end that nobody has seen.
    public enum Need: Int, Comparable, Sendable {
        case asks, failed, done
        public static func < (one: Need, other: Need) -> Bool { one.rawValue < other.rawValue }
    }

    /// She is her pin and process: another program in her pane is somebody else.
    public struct Stop: Hashable, Sendable {
        public let agent: AgentID
        /// Nil: she needs nothing any more.
        public fileprivate(set) var need: Need?
        /// Tells one end of hers from the next.
        fileprivate let doneMS: Int64?
        /// Something of the person's may not have arrived there. Only she herself can be looked at for it.
        fileprivate var isInDoubt = false
    }

    /// What the phone knows at this moment.
    public struct Reading {
        let sessions: [SessionGroup], inbox: InboxReport?, seen: SeenEnds, isLive: Bool, isCurrent: Bool
        /// `isLive`: the computer has answered. An old reading says nothing about who waits. `asked`: when it left the phone. The link stays
        /// live in a pocket, and until the first call behind it has ended.
        public init(sessions: [SessionGroup], inbox: InboxReport?, seen: SeenEnds, isLive: Bool, asked: Date, now: Date = Date()) {
            (self.sessions, self.inbox, self.seen, self.isLive) = (sessions, inbox, seen, isLive)
            isCurrent = isLive && (-1...Round.current).contains(now.timeIntervalSince(asked))
        }

        /// Something stands under "Waiting for you" that is none of these agents, or the list has a hole. A handoff has no page in a round.
        fileprivate func waitsElsewhere(than looked: Set<AgentID>) -> Bool {
            guard let inbox, inbox.notice != .incomplete else { return true }
            return inbox.items.contains { item in
                item.isWaiting && !(item.kind == "pane" && item.pane(in: sessions)?.agentThere.map(looked.contains) == true)
            }
        }

        fileprivate var known: [AgentID: (group: SessionGroup, pane: Pane)] {
            Dictionary(sessions.filter { !$0.unavailable }.flatMap { group in group.panes.compactMap { pane in pane.agentThere.map { ($0, (group, pane)) } } }) { one, _ in one }
        }
    }

    /// For so many seconds a reading can say that nobody waits.
    static let current: TimeInterval = 15

    /// With fewer there is nothing to go through.
    public static let from = 2

    /// Whose page stands before the person.
    public private(set) var here: Stop
    private var line: [Stop]
    /// An error or an end that was looked at. It stands there for hours, and one look is enough.
    private var passed: Set<Stop> = []
    private var hasWrittenHere = false

    /// Nil: nobody needs the person.
    public init?(_ reading: Reading) {
        let found = Self.waiting(in: reading)
        guard reading.isLive, let first = found.first else { return nil }
        (here, line) = (first, Array(found.dropFirst()))
    }

    /// Everybody who needs the person and can be opened: whoever asks, then the errors, then the ends. Among those of one kind the longest
    /// wait comes first.
    public static func waiting(in reading: Reading) -> [Stop] {
        var found: [(stop: Stop, age: Int64)] = []
        for group in reading.sessions where !group.unavailable {
            for pane in group.agentPanes {
                guard let agent = pane.agentThere else { continue }
                let need: Need? = pane.isAsking ? .asks : pane.hasFailed ? .failed : pane.state == .done && !reading.seen.holds(pane) ? .done : nil
                guard let need, !found.contains(where: { $0.stop.agent == agent }) else { continue }
                let item = reading.inbox?.items.first { $0.kind == "pane" && $0.session == group.session && $0.id == pane.id }
                let age = item.flatMap { $0.ageMS ?? reading.inbox?.sinceDone($0, in: reading.sessions) } ?? -1
                found.append((Stop(agent: agent, need: need, doneMS: need == .asks ? nil : pane.reach?.doneMS), age))
            }
        }
        // The sort of the library does not promise to keep those who are equal in their order.
        return found.enumerated().sorted { one, other in
            let (a, b) = (one.element, other.element)
            if a.stop.need != b.stop.need { return (a.stop.need ?? .done) < (b.stop.need ?? .done) }
            return a.age != b.age ? a.age > b.age : one.offset < other.offset
        }.map(\.element.stop)
    }

    /// The person has sent her words in her terminal. Until the next step only: another visit is another look.
    public mutating func wrote(to agent: AgentID) { if agent == here.agent { hasWrittenHere = true } }

    /// She asks still, for all that is known.
    public var isAsked: Bool { here.need == .asks }

    /// Those who are still to come and can be opened now.
    public func coming(in reading: Reading) -> [(agent: AgentID, group: SessionGroup, pane: Pane)] {
        let known = reading.known
        return line.compactMap { stop in known[stop.agent].map { (stop.agent, $0.group, $0.pane) } }
    }

    /// So many wait for certain and have no page to which the person could be led: nobody knows which program runs there.
    public static func unopened(in reading: Reading) -> Int {
        !reading.isCurrent ? 0 : reading.sessions.filter { !$0.unavailable }.flatMap(\.agentPanes).count { $0.needsPerson && $0.agentThere == nil }
    }

    /// Nobody stands behind the one who is here, and that is certain.
    public func isLast(in reading: Reading) -> Bool {
        guard line.isEmpty, reading.isCurrent, !reading.sessions.contains(where: \.unavailable) else { return false }
        let looked = Set(passed.map(\.agent)).union([here.agent])
        return !reading.waitsElsewhere(than: looked) && reading.sessions.flatMap(\.agentPanes).allSatisfy { pane in
            guard let agent = pane.agentThere else { return false } // nobody knows who that is, and she may wait
            return !pane.needsPerson || looked.contains(agent)
        }
    }

    /// An old reading says nothing about who waits, and one with a hole nothing about whoever is not in it.
    public mutating func hear(_ reading: Reading) {
        guard reading.isLive else { return }
        let found = Self.waiting(in: reading), now = Dictionary(found.map { ($0.agent, $0) }) { one, _ in one }, known = reading.known
        func isThrough(_ agent: AgentID) -> Bool { now[agent] == nil && (known[agent] != nil || agent.hasEnded(in: reading.sessions)) }
        if let fresh = now[here.agent] { here = fresh } else if isThrough(here.agent) { here.need = nil }
        // A doubt can only be looked at while she is there.
        let still = line.filter { !isThrough($0.agent) || $0.isInDoubt && known[$0.agent] != nil }.map { stop in
            guard var fresh = now[stop.agent] else { return stop }
            fresh.isInDoubt = stop.isInDoubt
            return fresh
        }
        passed = passed.filter { found.contains($0) || !isThrough($0.agent) }
        let there = Set(still.map(\.agent)).union([here.agent])
        line = still + found.filter { !there.contains($0.agent) && !passed.contains($0) }
    }

    /// By the tap of the person, and only so. `to`: the one whose name stood on the row. Whoever still asks, or is in doubt, comes once more
    /// behind the others, but not she whose question is answered. `hasWritten`: she got a message on her page, and may fail again before any
    /// reading has seen her at work: that error looks like the one before, so she does not count as looked at. False: that one is not the next any more, and nothing has changed.
    public mutating func goOn(to next: AgentID, in reading: Reading, isInDoubt: Bool = false, isAnswered: Bool = false,
                              hasWritten: Bool = false) -> Bool {
        let known = reading.known
        guard let place = line.firstIndex(where: { known[$0.agent] != nil }), line[place].agent == next else { return false }
        var left = here
        let comesAgain = isInDoubt || left.need == .asks && !isAnswered
        // Her next question would look the same here, so one that is answered is not remembered.
        if !comesAgain, !hasWritten, !hasWrittenHere, left.need == .failed || left.need == .done { passed.insert(left) }
        here = line.remove(at: place)
        here.isInDoubt = false
        hasWrittenHere = false
        if comesAgain {
            left.isInDoubt = isInDoubt
            line.append(left)
        }
        return true
    }
}

private extension Pane {
    /// Nil: nobody can be opened there for certain.
    var agentThere: AgentID? { reach.flatMap { $0.agent.process == nil ? nil : $0.agent } }
}
