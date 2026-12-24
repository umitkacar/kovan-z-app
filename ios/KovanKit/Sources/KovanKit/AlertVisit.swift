import Foundation

/// A tap on an alert leads to whom it speaks of: to the computer that has sealed it, and there to her, as she is now.
public struct AlertVisit: Equatable, Sendable {
    /// Read from the key that has opened the alert, and never from what stands on it in the open.
    public let computer: String
    /// Nil: it speaks of nobody alone, and the hive is the place.
    public let agent: AgentID?
    public let name: String
    /// Two taps are two visits, also on the same alert.
    public let id = UUID()

    public init(computer: String, agent: AgentID?, name: String) { (self.computer, self.agent, self.name) = (computer, agent, name) }

    /// Nil when nobody here can open it: then the app opens as it was.
    public init?(_ sealed: Any?, keys: some AlertKeys) {
        guard let id = (sealed as? [String: Any])?["k"] as? String, let owner = keys.owner(of: id),
              let alert = HiveAlert.open(sealed, with: owner.key) else { return nil }
        self.init(computer: owner.computer, agent: alert.agent, name: alert.name)
    }

    public enum Place: Equatable, Sendable {
        /// Nothing can be said yet.
        case unknown
        case hive
        case hers(AgentID)
        /// She has ended, or another one stands in her place. Nobody is taken for her.
        case gone
    }

    /// Where she is. `asked`: when the reading behind `sessions` left the phone. One from before the visit says nothing about now.
    public func place(in sessions: [SessionGroup], of computer: String, asked: Date, since: Date) -> Place {
        guard computer == self.computer else { return .unknown }
        guard let agent else { return .hive }
        guard asked >= since else { return .unknown }
        if sessions.contains(where: { $0.panes.contains { $0.reach?.agent == agent } }) { return .hers(agent) }
        return sessions.contains(where: \.unavailable) ? .unknown : .gone
    }
}
