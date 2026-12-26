import Foundation

/// What the hive shows, told from the readings of the Mac: who is out, at home or waiting at the queen, who just
/// moved, and how the queen feels. A worker is one agent. Pure values: the time comes in with the reading.
///
/// Movement is a claim about an agent, so a worker moves only when her agent's state really changed between two
/// readings that follow each other. Nobody moves on the first reading, or on the first one after a pause.
public struct HiveStory: Equatable, Sendable {
    public enum Place: Sendable { case home, out, atQueen }

    public enum Mood: Sendable {
        /// Nobody waits for the person.
        case calm
        /// At least one agent is blocked.
        case calling
        /// The Mac does not answer; the rest is the last reading.
        case asleep
    }

    public enum Passage: Sendable { case leaves, comesHome }

    public struct Worker: Identifiable, Equatable, Sendable {
        public let id: String
        public let session: String
        public let pane: String
        /// Her own name, as the pane gave it at the last reading that could be read. It decides which bee she is.
        public fileprivate(set) var name: String
        public fileprivate(set) var place: Place
        /// Where she was before the change read at `since`. Without one she is simply in place.
        public fileprivate(set) var from: Place?
        public fileprivate(set) var since: Date?
        /// Her agent is done: she brings honey.
        public fileprivate(set) var honey: Bool

        /// Her last change led through the gate of the hive, and which way.
        public var passage: Passage? {
            guard let from, from != place else { return nil }
            if from == .home { return .leaves }
            return place == .home ? .comesHome : nil
        }
    }

    public struct Tally: Equatable, Sendable {
        public var working = 0, resting = 0, done = 0, waiting = 0
        /// Agents without a bee: her program is not running, or nobody knows what she does. The hive is not empty with them.
        public var down = 0, unclear = 0
        /// Sessions that could not be read: whether agents are in them nobody can say.
        public var unread = 0
        public init() {}

        public enum Part: Equatable, Sendable { case waiting(Int), working(Int), resting(Int), done(Int), unclear(Int), down(Int), unread(Int) }

        /// Who is there, in the order in which it is said. Empty: nobody, and every session could be read.
        /// `outOfReach`: the headline speaks of the computer then, so whoever waits for the person is said here, and first.
        public func parts(outOfReach: Bool) -> [Part] {
            let busy = [(outOfReach ? waiting : 0, Part.waiting(waiting)), (working, .working(working)), (resting, .resting(resting)), (done, .done(done))]
            let others = [(unclear, Part.unclear(unclear)), (down, .down(down)), (unread, .unread(unread))]
            let first = busy.filter { $0.0 > 0 }.map(\.1)
            return first.isEmpty ? others.filter { $0.0 > 0 }.map(\.1) : first
        }
    }

    /// Something the person may feel: at most one for each reading, the most important one.
    public struct Beat: Equatable, Sendable {
        public enum Kind: Sendable { case needsYou, honey }
        public let kind: Kind
        /// Grows with every beat, so two equal beats in a row are still two.
        public let count: Int
        /// The names of the agents that have finished, when that is what happened.
        public let who: [String]

        /// The pane of the first one, for her voice.
        public let pane: String?

        public init(kind: Kind, count: Int, who: [String] = [], pane: String? = nil) {
            (self.kind, self.count, self.who, self.pane) = (kind, count, who, pane)
        }
    }

    /// A change without news for the person: somebody began to work, came home to rest, or her program ended. One for a
    /// reading, in this order.
    public struct Turn: Equatable, Sendable {
        /// `working`, `idle` or `down`.
        public let state: PaneState
        public let pane: String
        /// Grows with every turn, as in Beat.
        public let count: Int
    }

    /// In the order of the sessions and panes.
    public private(set) var workers: [Worker] = []
    public private(set) var tally = Tally()
    public private(set) var beat: Beat?
    public private(set) var turn: Turn?
    /// False while the Mac does not answer.
    public private(set) var answers = true

    /// Longer than this between two readings, and the second one starts afresh: the app was away, or the Mac was.
    public static let pause: TimeInterval = 15

    private var lastReading: Date?
    /// The computer has answered at least once: what is told may be old, but it is known.
    public var hasReading: Bool { lastReading != nil }
    /// The last known state of every agent, also of one whose state cannot be read right now.
    private var known: [String: Worker] = [:]
    private var states: [String: PaneState] = [:]
    /// Agents whose state could not be read the last time.
    private var doubtful: Set<String> = []
    /// Agents without a bee, and whether that is because she is down.
    private var beeless: [String: Bool] = [:]

    public init() {}

    public var mood: Mood {
        if !answers { return .asleep }
        return tally.waiting > 0 ? .calling : .calm
    }

    /// The Mac did not answer. Everybody stays where she was; nobody is still on her way.
    public mutating func lostTheMac() {
        answers = false
        workers = workers.map(Self.settled)
        known = known.mapValues(Self.settled)
    }

    /// Takes a new reading of all sessions, read at `now`.
    public mutating func read(_ sessions: [SessionGroup], at now: Date) {
        let follows = lastReading.map { (0...Self.pause).contains(now.timeIntervalSince($0)) } ?? false
        lastReading = now
        answers = true
        if !follows { (known, states, doubtful) = ([:], [:], []) }

        var nextWorkers: [Worker] = [], nextKnown: [String: Worker] = [:], nextStates: [String: PaneState] = [:]
        var nextDoubtful: Set<String> = []
        var called: String?, brought: [(name: String, pane: String)] = [], turned: [PaneState: String] = [:]

        for group in sessions {
            if group.unavailable {
                // The session is there but could not be read: its workers stay as they were.
                nextWorkers += workers.filter { $0.session == group.id && known[$0.id] != nil }
                for (id, worker) in known where worker.session == group.id {
                    nextKnown[id] = worker
                    nextStates[id] = states[id]
                    if doubtful.contains(id) { nextDoubtful.insert(id) }
                }
                continue
            }
            for pane in group.agentPanes {
                let id = group.id + " " + pane.id
                guard nextKnown[id] == nil else { continue }
                // Whoever has stopped at an error stands at the queen like one who asks: from the one to the other is no new call.
                let state = pane.needsPerson ? .blocked : pane.state
                guard let place = Self.place(of: state) else {
                    if pane.state == .down, known[id] != nil, turned[.down] == nil { turned[.down] = pane.id }
                    // Unknown is not a change. For one reading she stays as she was, then she is out of sight, and
                    // remembered. Down is gone.
                    if pane.state == .unknown, let before = known[id] {
                        if !doubtful.contains(id) { nextWorkers.append(before) }
                        nextDoubtful.insert(id)
                        nextKnown[id] = before
                        nextStates[id] = states[id]
                    }
                    continue
                }
                let before = known[id]
                var worker = before ?? Worker(id: id, session: group.id, pane: pane.id, name: pane.ownName, place: place, honey: false)
                if let before, before.place != place {
                    worker.from = before.place
                    worker.since = now
                    if place == .out, turned[.working] == nil { turned[.working] = pane.id }
                    if place == .home, before.place == .out, turned[.idle] == nil { turned[.idle] = pane.id }
                }
                worker.name = pane.ownName
                worker.place = place
                worker.honey = state == .done
                if follows, states[id] != state {
                    if state == .blocked, called == nil { called = pane.id }
                    if state == .done, before != nil { brought.append((pane.ownName, pane.id)) }
                }
                nextWorkers.append(worker)
                nextKnown[id] = worker
                nextStates[id] = state
            }
        }

        (workers, known, states, doubtful) = (nextWorkers, nextKnown, nextStates, nextDoubtful)
        let seen = Set(workers.map(\.id))
        beeless = sessions.reduce(into: [:]) { all, group in
            if group.unavailable { return all.merge(beeless.filter { $0.key.hasPrefix(group.id + " ") }) { $1 } }
            for pane in group.agentPanes where !seen.contains(group.id + " " + pane.id) { all[group.id + " " + pane.id] = pane.state == .down }
        }
        tally = Tally()
        tally.down = beeless.values.count { $0 }
        tally.unclear = beeless.count - tally.down
        tally.unread = sessions.count { $0.unavailable }
        for worker in workers {
            switch states[worker.id] {
            case .working: tally.working += 1
            case .idle: tally.resting += 1
            case .done: tally.done += 1
            case .blocked: tally.waiting += 1
            case .down, .unknown, nil: break
            }
        }
        if called != nil || !brought.isEmpty {
            beat = Beat(kind: called != nil ? .needsYou : .honey, count: (beat?.count ?? 0) + 1,
                        who: called != nil ? [] : brought.map(\.name), pane: called ?? brought.first?.pane)
        } else if let (state, pane) = [PaneState.working, .idle, .down].lazy.compactMap({ s in turned[s].map { (s, $0) } }).first {
            turn = Turn(state: state, pane: pane, count: (turn?.count ?? 0) + 1)
        }
    }

    /// Nil: no bee (down or unknown).
    static func place(of state: PaneState) -> Place? {
        switch state {
        case .working: return .out
        case .idle, .done: return .home
        case .blocked: return .atQueen
        case .down, .unknown: return nil
        }
    }

    private static func settled(_ worker: Worker) -> Worker {
        var worker = worker
        (worker.from, worker.since) = (nil, nil)
        return worker
    }
}
