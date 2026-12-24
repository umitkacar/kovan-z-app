import Combine
import Foundation

/// What the phone knows of a computer that is not open. Two things and no more: no name of an agent, no question, no folder.
public enum Glance: Equatable, Sendable {
    /// How many agents wait for the person there. Nil: it answers, and nobody could count.
    case answers(waiting: Int?)
    case silent
    /// It answers, and says something that is no reading: that it does not know this phone, for example. Whoever opens it reads
    /// what is the matter.
    case unclear
}

/// Looks at the computers that are not open, now and then. Of each reading only the count is kept.
@MainActor
public final class OtherComputers: ObservableObject {
    public static let interval = Duration.seconds(30)

    /// By computer. One that is not in it was not asked yet.
    @Published public private(set) var glances: [String: Glance] = [:]
    /// Somebody waits on one of them.
    public var somebodyWaits: Bool { glances.values.contains { if case .answers(let count?) = $0 { count > 0 } else { false } } }

    private struct Known { let device: String, source: any AgentSource }
    private let connect: (Pairing) -> (any AgentSource)?
    private var known: [String: Known] = [:]
    /// Whose answer is still under way. Nobody is asked twice at a time.
    private var asked: Set<String> = []

    public init(connect: @escaping (Pairing) -> (any AgentSource)?) { self.connect = connect }

    /// Asks all of them at the same time. Whoever is not among them any more, because it was opened or taken off, is forgotten at
    /// once, and an answer of it that comes later is thrown away.
    public func look(at others: [Pairing]) async {
        let wanted = Dictionary(uniqueKeysWithValues: others.map { ($0.computer, $0.deviceID) })
        known = known.filter { wanted[$0.key] == $0.value.device }
        glances = glances.filter { known[$0.key] != nil }
        for one in others where known[one.computer] == nil {
            guard let source = connect(one) else {
                glances[one.computer] = .unclear
                continue
            }
            known[one.computer] = Known(device: one.deviceID, source: source)
        }
        await withTaskGroup(of: Void.self) { group in
            for one in others { group.addTask { await self.ask(one.computer) } }
        }
    }

    private func ask(_ computer: String) async {
        guard let known = known[computer], asked.insert(computer).inserted else { return }
        defer { asked.remove(computer) }
        let glance = Self.glance(await known.source.readParts())
        // The same pairing still stands there: not opened, not taken off and not paired anew meanwhile.
        guard self.known[computer]?.device == known.device, !Task.isCancelled else { return }
        glances[computer] = glance
    }

    static func glance(_ parts: ReadingParts) -> Glance {
        switch (parts.inbox, parts.sessions) {
        case (.success(let inbox), _): .answers(waiting: inbox.waiting)
        case (_, .success): .answers(waiting: nil)
        case (.failure(.unreachable), _), (.failure(.networkRefused), _): .silent
        default: .unclear
        }
    }
}
