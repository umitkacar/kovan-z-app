import Combine
import Foundation

/// What became of the wish for a new agent.
public enum BeginResult: Equatable, Sendable {
    /// She runs. Nil: the computer cannot name her yet, and the next reading has her.
    case began(HiveTask.Agent?)
    /// Nothing was started.
    case noProject, tooMany, notAllowed, clock
    /// Nothing was started: the tap was more than two seconds old when it arrived.
    case late
    /// Nothing has left the phone: its own key did not sign. It does so again when the phone has been unlocked.
    case unsigned
    /// Nothing was started: the program on the computer is older than this.
    case oldHost
    /// Nothing was started: Claude Code is not found there.
    case noClaude
    /// The line broke before the word came. The same id may be sent again: it starts one agent only.
    case noAnswer
    /// The computer has answered, and KOVAN there has not: down, or too slow to say whether she runs. As good as no answer, and
    /// the person has somewhere to look.
    case kovanFailed
}

/// What became of the wish to end her.
public enum CloseResult: Equatable, Sendable {
    /// Her program is gone.
    case closed
    /// She had ended before.
    case ended
    /// Nothing was done: she does something else than the person saw.
    case movedOn
    /// Nothing was done: her pane is gone, or another program stands in it.
    case changed
    /// Nothing was done: somebody has written half a message to her at the computer.
    case draft
    /// Nothing was done: somebody looks back in her terminal, or the computer cannot tell what she does.
    case scrolled, unclear
    /// Nothing has left the phone: its own key did not sign. It does so again when the phone has been unlocked.
    case unsigned
    /// Nothing was done: the clocks are too far apart; it does not go from here now.
    case clock, notPossible
    /// Nothing was done: the tap was more than two seconds old when it arrived.
    case late
    /// The line broke before the word came. The same id may be sent again: it counts only once.
    case noAnswer
    /// She was asked to end and still runs. Nobody ends her by force.
    case uncertain
}

/// The starts whose fate is not known, of every computer. They stand on the disk, for iOS may end the app in the very minutes in which
/// the person looks for her in the hive: whoever comes back in doubt must not start a second one beside the first.
@MainActor
public final class Beginnings {
    /// `asks`: what the computer said of the folder when the person tapped. A yes counts for that word alone.
    struct Draft: Codable { var id = UUID(), asks: Bool?, isDoubtful = false }
    struct Place { let computer: String, project: Project.ID }
    private struct Entry: Codable { let draft: Draft, at: Date }
    private typealias Book = [Project.ID: Entry]
    /// By then she stands in the hive, or she never came. Later the same id would bring her back, who may have ended long ago.
    static let doubt: TimeInterval = 600

    nonisolated static func key(_ computer: String) -> String { "begins.doubt.\(computer)" }

    private let defaults: UserDefaults?
    private let now: () -> Date
    /// Only without a disk.
    private var books: [String: Book] = [:]

    public init() { (defaults, now) = (.standard, { .now }) }
    init(in defaults: UserDefaults?, now: @escaping () -> Date = { .now }) { (self.defaults, self.now) = (defaults, now) }

    private func book(_ computer: String) -> Book {
        guard let defaults else { return books[computer] ?? [:] }
        return defaults.data(forKey: Self.key(computer)).flatMap { try? JSONDecoder().decode(Book.self, from: $0) } ?? [:]
    }

    private func write(_ book: Book, of computer: String) {
        guard let defaults else { return books[computer] = book }
        if !book.isEmpty, let data = try? JSONEncoder().encode(book) { defaults.set(data, forKey: Self.key(computer)) } else { defaults.removeObject(forKey: Self.key(computer)) }
    }

    /// Only when a page opens: under an open page nothing changes its id. A time that lies ahead comes from a clock that was turned back,
    /// and tells no age: it counts as old.
    func pageOpens(at computer: String) {
        let now = now(), book = book(computer), young = book.filter { (0..<Self.doubt).contains(now.timeIntervalSince($0.value.at)) }
        if young.count != book.count { write(young, of: computer) }
    }

    subscript(place: Place) -> Draft? {
        get { book(place.computer)[place.project]?.draft }
        set {
            var book = book(place.computer)
            book[place.project] = newValue.map { Entry(draft: $0, at: now()) }
            write(book, of: place.computer)
        }
    }
}

/// The page for a new agent, without a picture and without words: a folder, whether she will ask there, and one start.
@MainActor
public final class Beginning: ObservableObject {
    public enum Phase: Equatable, Sendable {
        case looking, ready
        /// The program on the computer knows no folders.
        case oldHost
        /// The folders could not be read.
        case silent
        /// She would work without asking, or nobody can tell. That takes a tap of its own.
        case warns
        case sending
        /// Nothing was started, and why.
        case failed(BeginResult)
        /// Nobody knows whether it arrived. Once more is safe: it is one agent only.
        case unsure
        case began(HiveTask.Agent?)
    }

    @Published public private(set) var phase = Phase.looking
    @Published public private(set) var projects: [Project] = []
    @Published public private(set) var chosen: Project.ID?
    /// The computer spoke the last time, and KOVAN there did not: the connection check knows more.
    @Published public private(set) var kovanFailed = false

    static let tries = 3
    private let source: any AgentSource
    private let pause: Duration, counts: Duration
    /// The start keeps its id until the computer has spoken, also when the person asks again.
    /// One for each folder: a start in another one says nothing about this.
    private let drafts: Beginnings

    public convenience init(_ source: any AgentSource, drafts: Beginnings) { self.init(source, drafts: drafts, pause: .seconds(1)) }
    init(_ source: any AgentSource, drafts: Beginnings? = nil, pause: Duration, counts: Duration = TapTime.counts) {
        (self.source, self.drafts, self.pause, self.counts) = (source, drafts ?? Beginnings(in: nil), pause, counts)
        self.drafts.pageOpens(at: source.computer)
    }
    private func place(_ project: Project.ID) -> Beginnings.Place { .init(computer: source.computer, project: project) }

    /// Nil when nothing is chosen, or the folder has left the list.
    public var target: Project? { projects.first { $0.id == chosen } }
    public var isBusy: Bool { phase == .looking || phase == .sending }
    private var isOver: Bool { if case .began = phase { true } else { false } }
    /// Nobody knows whether she started in the chosen folder. Reading the folders anew does not answer that.
    private var isInDoubt: Bool { chosen.flatMap { drafts[place($0)] }?.isDoubtful == true }

    public func look(last: Project.ID?) async {
        phase = .looking
        do {
            projects = try await source.projects()
            chosen = (projects.first { $0.id == last } ?? projects.first)?.id
            phase = isInDoubt ? .unsure : .ready
        } catch TasksError.oldHost {
            phase = .oldHost
        } catch TasksError.unsigned {
            phase = isInDoubt ? .unsure : .failed(.unsigned)
        } catch {
            phase = isInDoubt ? .unsure : .silent
        }
    }

    public func choose(_ project: Project.ID) {
        guard !isBusy, !isOver else { return }
        chosen = project
        phase = isInDoubt ? .unsure : .ready
    }

    /// One tap. The folder is read anew right before: what stood on the glass may be old. Where she would not ask, the
    /// first tap only says so, and the second one counts for that word alone.
    public func start() async {
        guard !isBusy, !isOver, let seen = target else { return }
        let tap = TapTime(counts: counts)
        // What was told of the folder when the person said yes: on the glass now, or when the start that is in doubt was made.
        let yes: Bool?? = phase == .warns ? .some(seen.asks) : phase == .unsure && isInDoubt ? drafts[place(seen.id)].map(\.asks) : nil
        (phase, kovanFailed) = (.sending, false)
        let now: [Project]
        do { now = try await source.projects() } catch {
            phase = isInDoubt ? .unsure : .failed(error as? TasksError == .unsigned ? .unsigned : .noAnswer)
            return
        }
        projects = now
        guard let project = target else { return phase = .failed(.noProject) }
        guard project.asks == true || yes == .some(project.asks) else { return phase = .warns }
        // Another word about the same folder is still the same wish: a new id could start a second one beside the first.
        let place = place(project.id)
        var draft = drafts[place] ?? Beginnings.Draft()
        draft.asks = project.asks
        var onItsWay = draft
        onItsWay.isDoubtful = true   // before it leaves the phone: the page may be closed, or the app ended, before the word has come
        drafts[place] = onItsWay
        var result = BeginResult.noAnswer, runs = false
        for attempt in 1...Self.tries {
            result = await TapTime.hold(tap) { [draft] in await source.begin(in: project.id, id: draft.id) }
            kovanFailed = result == .kovanFailed
            if kovanFailed { result = .noAnswer }
            // These are about this try alone. About a try whose answer was lost they say nothing.
            if draft.isDoubtful, [.clock, .late, .notAllowed, .unsigned].contains(result) { result = .noAnswer }
            if result == .noAnswer { draft.isDoubtful = true }
            // She runs, and the computer could not name her yet. The same id names her.
            if result == .began(nil) { runs = true }
            guard result == .noAnswer || result == .began(nil), attempt < Self.tries else { break }
            try? await Task.sleep(for: pause)
        }
        if runs, result == .noAnswer { result = .began(nil) }
        if result != .noAnswer { kovanFailed = false }
        switch result {
        case .began(let agent): (drafts[place], phase) = (nil, .began(agent))
        case .noAnswer:
            keep(draft, at: place)
            phase = .unsure
        default:
            // A no about the start itself comes only when this id has never started anybody: the doubt is over.
            draft.isDoubtful = false
            keep(draft, at: place)
            phase = .failed(result)
        }
    }

    /// Not when the wish is over: another page may have heard meanwhile that she began, and a closed one must not bring the doubt back.
    private func keep(_ draft: Beginnings.Draft, at place: Beginnings.Place) {
        if drafts[place]?.id == draft.id { drafts[place] = draft }
    }
}

/// The one question before an agent is ended. What the person saw counts: when she begins something else while the card
/// is open, the button goes and the person looks again.
@MainActor
public final class Ending: ObservableObject {
    public enum Phase: Equatable, Sendable {
        case idle
        /// The card is open. `seen`: how she stood when it opened.
        case asks(seen: String)
        /// Something has happened since.
        case movedOn
        case sending
        case over
        /// She still stands there, and why.
        case failed(CloseResult)
    }

    /// The button comes where something else stood a moment ago. A finger on its way does not count.
    public static let settling: TimeInterval = 0.6
    static let tries = 3

    @Published public private(set) var phase = Phase.idle
    private var since = Date.distantPast
    /// When the word of the computer came, and how she stood on the card that it is about.
    private var answered = (at: Date.distantFuture, seen: String?.none)
    private let now: @Sendable () -> Date
    private let pause: Duration, counts: Duration

    public init() { (now, pause, counts) = ({ Date() }, .seconds(1), TapTime.counts) }
    init(now: @escaping @Sendable () -> Date, pause: Duration, counts: Duration = TapTime.counts) { (self.now, self.pause, self.counts) = (now, pause, counts) }

    /// The person opens the card, or looks again.
    public func ask(_ seen: String) {
        guard phase != .sending, phase != .over else { return }
        (phase, since, answered) = (.asks(seen: seen), now(), (.distantFuture, nil))
    }

    /// Each reading while she is there. `asked`: when it left the phone. No word counts more than what is seen after it: she
    /// is there, so she has not ended; or she stands as she stood, so the tap was only too old.
    public func show(_ moment: String?, asked: Date = .distantPast) {
        if case .asks(let seen) = phase, seen != moment { phase = .movedOn }
        guard asked > answered.at else { return }
        if phase == .over { phase = .failed(.uncertain) }
        if phase == .movedOn, moment != nil, answered.seen == moment { phase = .failed(.late) }
    }

    /// The card is closed without an end.
    public func keep() { if phase != .sending, phase != .over { phase = .idle } }

    /// False: nothing was asked of the computer.
    @discardableResult
    public func end(_ agent: AgentID, from source: any AgentSource) async -> Bool {
        guard case .asks(let seen) = phase, now().timeIntervalSince(since) >= Self.settling else { return false }
        phase = .sending
        let id = UUID(), tap = TapTime(counts: counts)
        var result = CloseResult.noAnswer
        for attempt in 1...Self.tries {
            result = await TapTime.hold(tap) { await source.close(agent, seen: seen, id: id) }
            // As above: a refusal at the door says nothing about the try before.
            if attempt > 1, [.clock, .late, .notPossible, .unsigned].contains(result) { result = .noAnswer }
            guard result == .noAnswer, attempt < Self.tries else { break }
            try? await Task.sleep(for: pause)
        }
        answered = (now(), seen)
        switch result {
        case .closed, .ended: phase = .over
        case .movedOn: phase = .movedOn
        default: phase = .failed(result)
        }
        return true
    }
}
