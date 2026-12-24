import Combine
import Foundation

/// The list of tasks that a program of the person's own writes at the computer. KOVAN's own tasks are something else.
public struct Board: Decodable, Equatable, Sendable {
    public enum State: String, Sendable, CaseIterable { case waiting, working, checking, done, other }

    public struct Row: Decodable, Identifiable, Equatable, Sendable {
        public let id: String, title: String, owner: String
        public let state: State
        public let checker: String?
        public let changed: Date
        /// The title was longer.
        public let isCut: Bool
        public let lookAlikes: LookAlikes

        enum CodingKeys: String, CodingKey { case id, title, state, owner, checker, changedMS = "changed_ms", isCut = "cut", lookAlikes = "look_alikes" }

        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            id = try c.decode(String.self, forKey: .id)
            title = Display.clean(try c.decode(String.self, forKey: .title))
            owner = Display.clean(try c.decode(String.self, forKey: .owner))
            state = State(rawValue: try c.decode(String.self, forKey: .state)) ?? .other
            checker = try c.decodeIfPresent(String.self, forKey: .checker).map(Display.clean)
            changed = Date(timeIntervalSince1970: try c.decode(Double.self, forKey: .changedMS) / 1000)
            isCut = try c.decodeIfPresent(Bool.self, forKey: .isCut) ?? false
            lookAlikes = c.lookAlikes(.lookAlikes)
        }
    }

    public let name: String
    /// The newest change first.
    public let rows: [Row]
    /// There are others that are not shown.
    public let hasMore: Bool
    /// Rows that the computer could not read, or keeps to itself.
    public let leftOut: Int
    public let written: Date

    enum CodingKeys: String, CodingKey { case name, rows = "tasks", hasMore = "more", leftOut = "left_out", writtenMS = "written_ms" }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = Display.clean(try c.decode(String.self, forKey: .name))
        rows = try c.decode([Row].self, forKey: .rows)
        hasMore = try c.decode(Bool.self, forKey: .hasMore)
        leftOut = max(0, try c.decode(Int.self, forKey: .leftOut))
        written = Date(timeIntervalSince1970: try c.decode(Double.self, forKey: .writtenMS) / 1000)
    }

    /// Whoever works stands above whoever is done; in each the newest first, as the computer has them.
    public var groups: [(state: State, rows: [Row])] {
        [State.working, .checking, .waiting, .other, .done].compactMap { state in
            let its = rows.filter { $0.state == state }
            return its.isEmpty ? nil : (state, its)
        }
    }
}

/// A page of the messages that the agents write to each other, the oldest first.
public struct Feed: Decodable, Equatable, Sendable {
    public struct Message: Decodable, Identifiable, Equatable, Sendable {
        public let id: String, from: String, to: String, text: String
        public let sent: Date
        /// The id of the message that this one answers.
        public let answers: String?
        /// The word of the program that writes the list, and not of KOVAN. Whatever is no plain yes is a no.
        public let isChecked: Bool
        /// False: it woke nobody. Nil: that is not known.
        public let reaches: Bool?
        public let isCut: Bool
        public let lookAlikes: LookAlikes

        enum CodingKeys: String, CodingKey { case id, from, to, text, sentMS = "sent_ms", answers, checked, reaches, isCut = "cut", lookAlikes = "look_alikes" }

        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            id = try c.decode(String.self, forKey: .id)
            from = Display.clean(try c.decode(String.self, forKey: .from))
            to = Display.clean(try c.decode(String.self, forKey: .to))
            text = try c.decode(String.self, forKey: .text).split(separator: "\n", omittingEmptySubsequences: false).map { Display.clean(String($0)) }.joined(separator: "\n")
            sent = Date(timeIntervalSince1970: try c.decode(Double.self, forKey: .sentMS) / 1000)
            answers = try c.decodeIfPresent(String.self, forKey: .answers)
            isChecked = (try? c.decode(Bool.self, forKey: .checked)) ?? false
            reaches = try? c.decode(Bool.self, forKey: .reaches)
            isCut = try c.decodeIfPresent(Bool.self, forKey: .isCut) ?? false
            lookAlikes = c.lookAlikes(.lookAlikes)
        }
    }

    public let name: String
    public let messages: [Message]
    /// A place in the computer's list. The phone gives it back as it is.
    public let cursor: String
    /// False: this is the newest page, and something before it may be missing.
    public let isComplete: Bool
    public let hasEarlier: Bool
    public let leftOut: Int

    enum CodingKeys: String, CodingKey { case name, messages, cursor, isComplete = "complete", hasEarlier = "earlier", leftOut = "left_out" }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = Display.clean(try c.decode(String.self, forKey: .name))
        messages = try c.decode([Message].self, forKey: .messages)
        cursor = try c.decode(String.self, forKey: .cursor)
        isComplete = try c.decode(Bool.self, forKey: .isComplete)
        hasEarlier = try c.decode(Bool.self, forKey: .hasEarlier)
        leftOut = max(0, try c.decode(Int.self, forKey: .leftOut))
    }
}

/// Which messages.
public enum FeedPart: Equatable, Sendable {
    case newest
    case after(cursor: String)
    case before(message: String)
}

public enum BoardError: Error, Equatable, Sendable {
    /// The owner has named no such list for this phone, or the computer is older. It says one and the same for both.
    case none
    /// There is a list and it cannot be read. Why, the computer tells its owner.
    case unreadable
    /// It is being written.
    case busy
    /// No such place: the message is not in the list any more.
    case noPlace
}

/// The page of the two lists, without a picture and without words. It only reads, and nothing of it is kept on the phone.
@MainActor
public final class BoardRoom: ObservableObject {
    public enum Phase: Equatable, Sendable {
        case starting, live, none, unreadable
        /// The computer does not answer. What is shown is the last reading.
        case old
    }

    @Published public private(set) var boardPhase = Phase.starting
    @Published public private(set) var board: Board?
    @Published public private(set) var feedPhase = Phase.starting
    /// The oldest first.
    @Published public private(set) var messages: [Feed.Message] = []
    @Published public private(set) var hasEarlier = false
    /// The list was begun anew while the page stood here, so between what was read and what is shown something may be missing.
    @Published public private(set) var hasGap = false

    static let most = 1_000, atOnce = 200

    /// Whether the person has to see a way here: a list has answered. One that is silent is none that anybody knows of.
    public var isThere: Bool { [boardPhase, feedPhase].contains { $0 == .live || $0 == .unreadable } || board != nil || !messages.isEmpty }
    /// Whether both have said what they are. Until then somebody has to ask again: the door was closed, or the line was broken.
    public var isKnown: Bool { ![boardPhase, feedPhase].contains { $0 == .starting || $0 == .old } }

    private let source: any AgentSource
    private let order = ReadOrder()
    private let isInSight: @MainActor () -> Bool
    private var cursor: String?
    /// How many were left out of each answer, by the oldest message that came with it: when that one goes, so does its number.
    private var left: [String: Int] = [:]

    /// Messages between those that are shown, which the computer could not read or keeps to itself.
    public var leftOut: Int { left.values.reduce(0, +) }
    private var isReadingFeed = false

    public var computer: String { source.computer }

    public init(_ source: any AgentSource, isInSight: @escaping @MainActor () -> Bool = { true }) { (self.source, self.isInSight) = (source, isInSight) }

    public func refresh() async {
        guard isInSight() else { return }
        async let one: Void = readBoard()
        async let other: Void = readFeed()
        _ = await (one, other)
    }

    private func readBoard() async {
        let ticket = order.ticket()
        do {
            let new = try await source.board()
            order.apply(ticket) { (board, boardPhase) = (new, .live) }
        } catch is CancellationError {
        } catch {
            order.apply(ticket) {
                boardPhase = Self.phase(after: error, in: boardPhase)
                if boardPhase == .none || boardPhase == .unreadable { board = nil }
            }
        }
    }

    private func readFeed() async {
        guard !isReadingFeed else { return }
        isReadingFeed = true
        defer { isReadingFeed = false }
        do {
            // Whoever comes back after a while has more behind the place than one answer holds.
            for _ in 0..<5 where try await readNewer() < Self.atOnce { break }
            feedPhase = .live
        } catch is CancellationError {
        } catch {
            feedPhase = Self.phase(after: error, in: feedPhase)
            if feedPhase == .none || feedPhase == .unreadable { forget() }
        }
    }

    /// How many came.
    private func readNewer() async throws -> Int {
        let place = cursor
        let new = try await source.feed(place.map { .after(cursor: $0) } ?? .newest)
        if place == nil || !new.isComplete {
            (messages, hasEarlier, hasGap, left) = (Self.each(new.messages), new.hasEarlier, place != nil, [:])
            count(new)
            cursor = new.cursor
            return 0
        }
        count(new)
        messages = Self.each(messages + new.messages)
        // Only when new ones came: what the person has just fetched from before stays there.
        if !new.messages.isEmpty, messages.count > Self.most {
            for gone in messages.prefix(messages.count - Self.most) { left[gone.id] = nil }
            messages.removeFirst(messages.count - Self.most)
            hasEarlier = true
        }
        cursor = new.cursor
        return new.messages.count
    }

    /// The page before the oldest one that is shown.
    public func readEarlier() async {
        guard isInSight(), hasEarlier, !isReadingFeed, let first = messages.first else { return }
        isReadingFeed = true
        defer { isReadingFeed = false }
        do {
            let new = try await source.feed(.before(message: first.id))
            count(new)
            messages = Self.each(new.messages + messages)
            hasEarlier = new.hasEarlier
        } catch BoardError.noPlace {
            hasEarlier = false   // the computer reads only the end of a long list
        } catch is CancellationError {
        } catch {
            feedPhase = Self.phase(after: error, in: feedPhase)
            if feedPhase == .none || feedPhase == .unreadable { forget() }
        }
    }

    /// The message that this one answers, when it is shown.
    public func answered(by message: Feed.Message) -> Feed.Message? { message.answers.flatMap { id in messages.first { $0.id == id } } }

    private func forget() { (messages, hasEarlier, hasGap, cursor, left) = ([], false, false, nil, [:]) }

    private func count(_ new: Feed) {
        if new.leftOut > 0 { left[new.messages.first?.id ?? messages.last?.id ?? "", default: 0] += new.leftOut }
    }

    private static func each(_ all: [Feed.Message]) -> [Feed.Message] {
        var seen = Set<String>()
        return all.filter { seen.insert($0.id).inserted }
    }

    private static func phase(after error: Error, in phase: Phase) -> Phase {
        switch error {
        case BoardError.none: .none
        case BoardError.unreadable: .unreadable
        case BoardError.busy: phase   // it is being written: what is shown stays, and the next look comes soon
        default: phase == .none ? .none : .old
        }
    }
}
