import Combine
import Foundation

/// What the agents did while the person did not look: one row for each, the latest first. Names, states and times, and no
/// word of a talk, a question or a task.
public struct Happened: Decodable, Equatable, Sendable {
    public struct Row: Decodable, Identifiable, Equatable, Sendable {
        public let name: String, session: String, pane: String
        /// How often a turn of hers was over, however it came to its end.
        public let finished: Int, asked: Int
        public let lastFinished: Date?, lastAsked: Date?, began: Date?, ended: Date?
        /// This very program. Another one in the same place later is another row.
        public let agent: AgentID
        public var id: AgentID { agent }

        /// The latest of all that is told of her.
        public var latest: Date? { [lastFinished, lastAsked, began, ended].compactMap { $0 }.max() }

        enum CodingKeys: String, CodingKey {
            case name, session, pane, pin, process, finished, asked
            case finishedMS = "finished_ms", askedMS = "asked_ms", beganMS = "began_ms", endedMS = "ended_ms"
        }

        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            func date(_ key: CodingKeys) throws -> Date? { try c.decodeIfPresent(Double.self, forKey: key).map { Date(timeIntervalSince1970: $0 / 1000) } }
            name = Display.clean(try c.decode(String.self, forKey: .name))
            session = try c.decode(String.self, forKey: .session)
            pane = try c.decode(String.self, forKey: .pane)
            agent = AgentID(pin: try c.decode(String.self, forKey: .pin), process: try c.decode(String.self, forKey: .process))
            (finished, asked) = (max(0, try c.decode(Int.self, forKey: .finished)), max(0, try c.decode(Int.self, forKey: .asked)))
            (lastFinished, lastAsked) = (try date(.finishedMS), try date(.askedMS))
            (began, ended) = (try date(.beganMS), try date(.endedMS))
        }

        init(name: String, session: String, pane: String, agent: AgentID, finished: Int = 0, asked: Int = 0,
             lastFinished: Date? = nil, lastAsked: Date? = nil, began: Date? = nil, ended: Date? = nil) {
            (self.name, self.session, self.pane, self.agent, self.finished, self.asked) = (name, session, pane, agent, finished, asked)
            (self.lastFinished, self.lastAsked, self.began, self.ended) = (lastFinished, lastAsked, began, ended)
        }
    }

    public let rows: [Row]
    /// A place in the computer's book. The phone gives it back as it is and reads nothing in it.
    public let cursor: String
    public let since: Date
    /// False: something may be missing. What is told is true all the same.
    public let isComplete: Bool
    /// Older ones were left out.
    public let hasMore: Bool

    enum CodingKeys: String, CodingKey { case rows = "agents", cursor, since = "since_ms", isComplete = "complete", hasMore = "more" }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        rows = try c.decode([Row].self, forKey: .rows)
        cursor = try c.decode(String.self, forKey: .cursor)
        since = Date(timeIntervalSince1970: try c.decode(Double.self, forKey: .since) / 1000)
        isComplete = try c.decode(Bool.self, forKey: .isComplete)
        hasMore = try c.decode(Bool.self, forKey: .hasMore)
    }

    init(rows: [Row], cursor: String, since: Date, isComplete: Bool = true, hasMore: Bool = false) {
        (self.rows, self.cursor, self.since, self.isComplete, self.hasMore) = (rows, cursor, since, isComplete, hasMore)
    }
}

/// An answer, and when the computer gave it, by the computer's clock.
public struct HappenedReading: Equatable, Sendable {
    public let happened: Happened, at: Date
}

/// How far the person has seen, on each computer. The mark is the phone's: no other phone moves it.
public struct SeenMark: Codable, Equatable, Sendable {
    public let cursor: String
    /// When the computer gave this place, by its own clock.
    public let at: Date

    static func key(_ computer: String) -> String { "happened.mark.\(computer)" }

    static func load(of computer: String, from defaults: UserDefaults) -> SeenMark? {
        defaults.data(forKey: key(computer)).flatMap { try? JSONDecoder().decode(SeenMark.self, from: $0) }
    }

    func save(for computer: String, in defaults: UserDefaults) {
        guard let data = try? JSONEncoder().encode(self) else { return }
        defaults.set(data, forKey: Self.key(computer))
    }
}

/// The page "What happened", without a picture and without words. From its opening to its closing it asks from the same
/// place, so nothing that the person has not read goes away while the page stands there.
@MainActor
public final class HappenedRoom: ObservableObject {
    public enum Phase: Equatable, Sendable {
        case starting, live
        /// The program on the computer does not tell it yet.
        case oldHost
        /// The computer does not answer. What is shown is the last reading.
        case old
    }

    /// From when on the page tells.
    public enum Span: Equatable, Sendable {
        /// Since the person looked last, and when that was.
        case sinceLook(Date)
        /// The last day: nobody has looked yet, or the computer does not know the place any more.
        case lastDay
        /// Less than a day, or more: the computer's book begins there.
        case from(Date)
    }

    @Published public private(set) var phase = Phase.starting
    @Published public private(set) var reading: HappenedReading?

    private let source: any AgentSource
    private let defaults: UserDefaults
    private let mark: SeenMark?
    private let order = ReadOrder()
    /// False while the door of the app is closed: then nobody sees the page, so it neither reads nor moves the mark.
    private let isInSight: @MainActor () -> Bool

    public var computer: String { source.computer }

    public convenience init(_ source: any AgentSource, isInSight: @escaping @MainActor () -> Bool) {
        self.init(source, defaults: .standard, isInSight: isInSight)
    }
    init(_ source: any AgentSource, defaults: UserDefaults, isInSight: @escaping @MainActor () -> Bool = { true }) {
        (self.source, self.defaults, self.isInSight) = (source, defaults, isInSight)
        // The sample hive begins anew with each visit.
        mark = source.isSample ? nil : SeenMark.load(of: source.computer, from: defaults)
    }

    public func refresh() async {
        guard isInSight() else { return }
        let ticket = order.ticket()
        do {
            let new = try await source.happened(after: mark?.cursor)
            order.apply(ticket) { (reading, phase) = (new, .live) }
        } catch TasksError.oldHost {
            order.apply(ticket) { (reading, phase) = (nil, .oldHost) }
        } catch is CancellationError {
        } catch {
            order.apply(ticket) { if phase != .oldHost { phase = .old } }
        }
    }

    public var span: Span? {
        guard let reading else { return nil }
        let since = reading.happened.since, day: TimeInterval = 86_400
        // A place that the computer knows lies at or before the look that gave it. A later beginning is another one.
        if let mark, since <= mark.at { return .sinceLook(mark.at) }
        return abs(reading.at.timeIntervalSince(since) - day) < 60 ? .lastDay : .from(since)
    }

    /// The person has had the page before them and leaves it. The next one begins behind what stood here.
    public func hasBeenSeen() {
        guard isInSight(), let reading, !source.isSample else { return }
        SeenMark(cursor: reading.happened.cursor, at: reading.at).save(for: source.computer, in: defaults)
    }
}
