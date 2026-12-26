import Combine
import Foundation

/// The page of the tasks, without a picture and without words: what is there, and the one new task that is being given.
@MainActor
public final class TaskRoom: ObservableObject {
    public enum Phase: Equatable, Sendable {
        case starting, live
        /// The program on the computer knows no tasks yet.
        case oldHost
        /// The computer does not answer. What is shown is the last reading.
        case old
    }

    public enum Giving: Equatable, Sendable {
        case ready, sending
        /// Nothing was started, and why.
        case failed(GiveResult)
        /// Nobody knows whether it arrived. The same task may be sent again: it is made only once.
        case unsure
    }

    @Published public private(set) var phase = Phase.starting
    @Published public private(set) var tasks: [HiveTask] = []
    @Published public private(set) var projects: [Project] = []
    @Published public private(set) var giving = Giving.ready
    /// The project that the person sees marked for a new task. It never moves by itself, whatever the list does.
    @Published public private(set) var chosen: Project.ID?
    /// Photos and files that go with the new task.
    private let basket: FileBasket
    private var link: AnyCancellable?
    /// Files of a try whose answer was lost. An agent may be reading them, so the computer is not told to throw them away.
    private var perhapsGiven: Set<UUID> = []
    public var files: [FileBasket.Attachment] { basket.files }
    public var limits: FileLimits? { basket.limits }
    /// Tasks whose end is on its way, so that nobody touches them twice.
    @Published public private(set) var leaving: Set<UUID> = []

    static let tries = 3
    private let source: any AgentSource
    private let pause: Duration, counts: Duration
    private let order = ReadOrder()
    /// The task that is being given keeps its id until the computer has spoken, also when the person asks again.
    private var draft: (id: UUID, text: String, project: String, files: [UUID], isDoubtful: Bool)?

    /// Whose tasks these are.
    public var computer: String { source.computer }

    public convenience init(_ source: any AgentSource) { self.init(source, pause: .seconds(1)) }
    init(_ source: any AgentSource, pause: Duration, counts: Duration = TapTime.counts) {
        self.counts = counts
        (self.source, self.pause) = (source, pause)
        basket = FileBasket(source)
        link = basket.objectWillChange.sink { [weak self] in self?.objectWillChange.send() }
    }

    /// In the order in which a person needs them; empty groups are left out.
    public var groups: [(state: HiveTask.State, tasks: [HiveTask])] {
        let shown = Dictionary(grouping: tasks) { $0.state == .unknown ? .done : $0.state }
        return [HiveTask.State.needsYou, .working, .waiting, .done].compactMap { state in
            shown[state].map { (state, $0.sorted { ($0.since, $0.id.uuidString) > ($1.since, $1.id.uuidString) }) }
        }
    }

    public func project(of task: HiveTask) -> Project? { projects.first { $0.id == task.project } }

    /// Nil when nothing is chosen, or the folder has left the list: then nothing can be given until the person chooses.
    public var target: Project? { projects.first { $0.id == chosen } }

    public func choose(_ project: Project.ID) {
        chosen = project
        forgetRefusal()
    }

    /// The page for a new task opens: the project of the last time, or the one used last. From here on it stands still.
    public func begin(with last: Project.ID?) {
        chosen = (projects.first { $0.id == last } ?? projects.first)?.id
        forgetRefusal()
    }

    // MARK: files of the new task

    /// Asked at each opening of the page: the program on the computer may be a newer one by now.
    public func askForFiles() async {
        do { basket.limits = try await source.fileLimits() } catch {} // a broken line has said nothing: what was known stays
    }

    /// False: the computer would start the task without them, or takes none at all.
    public var takesFiles: Bool { limits?.withTasks == true }
    public var placesLeft: Int { takesFiles && giving != .sending ? max(0, (limits?.withWords ?? 0) - files.count) : 0 }

    /// As in a talk: a place for each at once, and the task waits for them.
    public func expect(_ names: [String], isPhoto: Bool) -> [UUID] {
        forgetRefusal()
        return basket.expect(names, isPhoto: isPhoto, places: placesLeft)
    }
    public func attach(_ data: Data?, as id: UUID, isPhoto: Bool) async { await basket.attach(data, as: id, isPhoto: isPhoto) }
    public func attach(_ data: Data, name: String, isPhoto: Bool) async {
        for id in expect([name], isPhoto: isPhoto) { await attach(data, as: id, isPhoto: isPhoto) }
    }
    public func retry(_ id: UUID) async { await basket.retry(id) }
    public func canRetry(_ id: UUID) -> Bool { basket.canRetry(id) }

    public func detach(_ id: UUID) async {
        guard giving != .sending else { return }
        forgetRefusal()
        await basket.detach(id, forgets: !perhapsGiven.contains(id))
    }

    /// The page is closed. What was chosen for a task that was never given leaves the computer again.
    public func leave() async {
        guard giving != .sending else { return }
        await basket.empty(but: perhapsGiven)
    }

    /// Everything for the new task is there: words that can be given, and all of its files.
    public func canGive(_ text: String) -> Bool { giving != .sending && Self.canGive(text) && basket.isWhole }

    public func refresh() async {
        let ticket = order.ticket()
        do {
            async let list = source.tasks(), folders = source.projects()
            let (tasks, projects) = try await (list, folders)
            order.apply(ticket) { (self.tasks, self.projects, phase) = (tasks, projects, .live) }
        } catch TasksError.oldHost {
            order.apply(ticket) { (tasks, projects, phase) = ([], [], .oldHost) }
        } catch is CancellationError {
        } catch {
            order.apply(ticket) { if phase != .oldHost { phase = .old } }
        }
    }

    /// A text that can be given: something is in it, and it is not too long.
    public static func canGive(_ text: String) -> Bool {
        !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && text.count <= HiveTask.longest
    }

    /// True when the task is at the computer. The same text for the same project keeps its id until then, so a second
    /// try after a broken line never makes a second task.
    @discardableResult
    public func give(_ text: String, in project: String) async -> Bool {
        guard canGive(text) else { return false }
        let ids = files.map(\.id)
        if draft?.text != text || draft?.project != project || draft?.files != ids { draft = (UUID(), text, project, ids, false) }
        guard let id = draft?.id else { return false }
        giving = .sending
        // A task that names nobody starts an agent, so it counts as long as such a tap does. Its words stay in the field.
        let tap = TapTime(counts: counts)
        var result = GiveResult.noAnswer
        for attempt in 1...Self.tries {
            result = await TapTime.hold(tap) { [source] in await source.give(text, in: project, id: id, files: ids) }
            // Both are said before the computer looks the task up. About a try whose answer was lost they say nothing.
            if draft?.isDoubtful == true, [.clock, .late, .notAllowed, .unsigned].contains(result) { result = .noAnswer }
            if result == .noAnswer {
                draft?.isDoubtful = true
                perhapsGiven.formUnion(ids)
            }
            guard result == .noAnswer, attempt < Self.tries else { break }
            try? await Task.sleep(for: pause)
        }
        switch result {
        case .given(let task):
            (draft, giving) = (nil, .ready)
            basket.take()
            if !tasks.contains(where: { $0.id == task.id }) { tasks.insert(task, at: 0) }
            await refresh()
            return true
        case .noAnswer:
            // Perhaps only the word was lost. If the task is on the list, it is given.
            await refresh()
            if tasks.contains(where: { $0.id == id }) {
                (draft, giving) = (nil, .ready)
                basket.take()
                return true
            }
            giving = .unsure
        default:
            if result == .noFile { basket.lose() }
            giving = .failed(result)
        }
        return false
    }

    /// The person changes the text or leaves: an old refusal is not about the new one.
    public func forgetRefusal() { if giving != .sending { giving = .ready } }

    /// Takes a waiting task back, or deletes one that is over. Returns what the person has to know, or nil.
    @discardableResult
    public func remove(_ task: HiveTask) async -> RemoveResult? {
        guard task.canBeDropped || task.canBeForgotten, leaving.insert(task.id).inserted else { return nil }
        defer { leaving.remove(task.id) }
        let result = task.canBeDropped ? await source.drop(task.id) : await source.forget(task.id)
        if result == .removed { tasks.removeAll { $0.id == task.id } }
        await refresh()
        return result == .removed ? nil : result
    }
}
