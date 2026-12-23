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
    /// Tasks whose end is on its way, so that nobody touches them twice.
    @Published public private(set) var leaving: Set<UUID> = []

    static let tries = 3
    private let source: any AgentSource
    private let pause: Duration
    private let order = ReadOrder()
    /// The task that is being given keeps its id until the computer has spoken, also when the person asks again.
    private var draft: (id: UUID, text: String, project: String, isDoubtful: Bool)?

    public init(_ source: any AgentSource) { (self.source, pause) = (source, .seconds(1)) }
    init(_ source: any AgentSource, pause: Duration) { (self.source, self.pause) = (source, pause) }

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
        guard giving != .sending, Self.canGive(text) else { return false }
        if draft?.text != text || draft?.project != project { draft = (UUID(), text, project, false) }
        guard let id = draft?.id else { return false }
        giving = .sending
        var result = GiveResult.noAnswer
        for attempt in 1...Self.tries {
            result = await source.give(text, in: project, id: id)
            // Both are said before the computer looks the task up. About a try whose answer was lost they say nothing.
            if draft?.isDoubtful == true, result == .clock || result == .notAllowed { result = .noAnswer }
            if result == .noAnswer { draft?.isDoubtful = true }
            guard result == .noAnswer, attempt < Self.tries else { break }
            try? await Task.sleep(for: pause)
        }
        switch result {
        case .given(let task):
            (draft, giving) = (nil, .ready)
            if !tasks.contains(where: { $0.id == task.id }) { tasks.insert(task, at: 0) }
            await refresh()
            return true
        case .noAnswer:
            // Perhaps only the word was lost. If the task is on the list, it is given.
            await refresh()
            if tasks.contains(where: { $0.id == id }) {
                (draft, giving) = (nil, .ready)
                return true
            }
            giving = .unsure
        default: giving = .failed(result)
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
