import Foundation

/// Which ends the person has seen on one computer. An agent stays done until somebody gives her new work, for days if need be;
/// her end is news only once. The mark is the phone's and tells the computer nothing.
public struct SeenEnds: Codable, Equatable, Sendable {
    /// The agent, and when she had her last word. The next end has another time.
    private var ends: [String: Int64] = [:]

    public init() {}

    static func key(_ computer: String) -> String { "news.seen.\(computer)" }

    public static func load(of computer: String, from defaults: UserDefaults = .standard) -> SeenEnds {
        defaults.data(forKey: key(computer)).flatMap { try? JSONDecoder().decode(SeenEnds.self, from: $0) } ?? SeenEnds()
    }

    public func save(for computer: String, in defaults: UserDefaults = .standard) {
        guard let data = try? JSONEncoder().encode(self) else { return }
        defaults.set(data, forKey: Self.key(computer))
    }

    /// Her end, when it can be known again. Without a time nobody could tell the next one from it, so it is never marked.
    private static func end(of pane: Pane) -> (name: String, at: Int64)? {
        guard pane.state == .done, let reach = pane.reach, let process = reach.agent.process, let at = reach.doneMS else { return nil }
        return ("\(reach.agent.pin) \(process)", at)
    }

    public static func canMark(_ pane: Pane) -> Bool { end(of: pane) != nil }

    public func holds(_ pane: Pane) -> Bool {
        guard let end = Self.end(of: pane) else { return false }
        return ends[end.name] == end.at
    }

    /// How she is shown on this phone: without the dot of the unseen when her end has been seen here, whatever the computer still says.
    public func look(_ pane: Pane) -> PaneLook { holds(pane) && !pane.needsPerson ? PaneLook(state: pane.state, attention: false) : pane.look }

    /// True when one of them is new. Those who are not there any more leave the book: it never grows beyond the hive.
    public mutating func mark(_ panes: [Pane], among sessions: [SessionGroup]) -> Bool {
        let new = panes.compactMap(Self.end).filter { ends[$0.name] != $0.at }
        guard !new.isEmpty else { return false }
        let there = Set(sessions.flatMap(\.panes).compactMap(Self.end).map(\.name))
        ends = ends.filter { there.contains($0.key) }
        for end in new { ends[end.name] = end.at }
        return true
    }

    /// A tap too many is taken back. Whoever has ended once more meanwhile is news anyhow.
    public mutating func unmark(_ panes: [Pane]) -> Bool {
        let old = panes.compactMap(Self.end).filter { ends[$0.name] == $0.at }
        for end in old { ends[end.name] = nil }
        return !old.isEmpty
    }
}

extension InboxReport {
    /// Good to know, and nobody waits: without the ends that the person has seen. Whoever waits is never in question here.
    public func news(in sessions: [SessionGroup], seen: SeenEnds) -> [InboxItem] {
        items.filter { item in !item.isWaiting && !(item.pane(in: sessions).map(seen.holds) ?? false) }
    }

    /// How long ago she had her last word, by the computer's own clock.
    public func sinceDone(_ item: InboxItem, in sessions: [SessionGroup]) -> Int64? {
        guard item.state == PaneState.done.rawValue, capturedMS > 0, let at = item.pane(in: sessions)?.reach?.doneMS, at <= capturedMS else { return nil }
        return capturedMS - at
    }
}

extension InboxItem {
    /// Her pane in the same reading. Nil for a handoff.
    public func pane(in sessions: [SessionGroup]) -> Pane? {
        guard kind == "pane" else { return nil }
        return sessions.first { $0.session == session }?.panes.first { $0.id == id }
    }
}
