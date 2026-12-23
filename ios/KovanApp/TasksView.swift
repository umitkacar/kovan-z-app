import KovanKit
import SwiftUI

/// What the hive has to do: a sentence for an agent, in one of the folders of the computer. The states come from what
/// she really does; nobody keeps a board by hand.
struct TasksView: View {
    @EnvironmentObject private var model: AppModel
    @StateObject private var room: TaskRoom
    @Environment(\.scenePhase) private var phase
    @State private var isWriting = false
    /// What a person has to know after a task could not be taken back or deleted.
    @State private var trouble: RemoveResult?

    init(source: any AgentSource) { _room = StateObject(wrappedValue: TaskRoom(source)) }

    private var canGive: Bool { model.pairing?.canType == true && room.phase == .live && !room.projects.isEmpty }

    var body: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            switch room.phase {
            case .starting: ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            case .oldHost: Section { Said(title: Text("The computer is not ready for tasks"), text: Text("It needs a newer kovan-app. Then a task can be given from here."), character: .queenAsleep) }.waxRows()
            case .live, .old: content
            }
        }
        .hiveGround()
        .navigationTitle("Tasks")
        .toolbar {
            if canGive {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { isWriting = true } label: { Label("New task", systemImage: "plus") }
                }
            }
        }
        .sheet(isPresented: $isWriting) { NewTaskView(room: room) }
        .alert("Not now", isPresented: .init(get: { trouble != nil }, set: { if !$0 { trouble = nil } }), presenting: trouble) { _ in
            Button("OK") {}
        } message: { Text(verbatim: Self.sentence($0)) }
        .refreshable { await room.refresh() }
        .task(id: phase) {
            // The first reading does not ask whether the scene is active already: a page never opens on nothing.
            if room.phase == .starting { await room.refresh() }
            while phase == .active, !Task.isCancelled {
                await room.refresh()
                try? await Task.sleep(for: AppModel.interval)
            }
        }
    }

    @ViewBuilder private var content: some View {
        if room.tasks.isEmpty {
            Section {
                Said(title: Text("Nothing to do"), text: Text("Write one sentence, choose a project, and an agent begins."), character: .queen)
                if canGive {
                    Button("New task") { isWriting = true }.buttonStyle(HoneyButtonStyle()).listRowSeparator(.hidden)
                }
            }
            .waxRows()
        }
        ForEach(room.groups, id: \.state) { group in
            Section {
                ForEach(group.tasks) { task in
                    NavigationLink { TaskPage(id: task.id, room: room) } label: { TaskRow(task: task, project: room.project(of: task)?.name) }
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            if model.pairing?.canType == true, task.canBeDropped || task.canBeForgotten {
                                Button(role: .destructive) { Task { trouble = await room.remove(task) } } label: { TaskWords.removal(task) }
                            }
                        }
                        .disabled(room.leaving.contains(task.id))
                }
            } header: {
                TaskWords.head(group.state)
                    .font(.system(.headline, design: .rounded))
                    .foregroundStyle(Theme.color(TaskWords.look(group.state).tone))
            }
            .waxRows()
        }
        if !room.tasks.isEmpty {
            Section {} footer: { Text("The computer keeps the text of your tasks.") }
        }
    }

    static func sentence(_ result: RemoveResult) -> String {
        switch result {
        case .underway: String(localized: "She has begun already.", comment: "A task cannot be taken back any more")
        case .notAllowed: String(localized: "The computer does not allow it from this phone.")
        case .removed, .noAnswer: String(localized: "The computer did not answer. Look again in a moment.")
        }
    }
}

/// A sentence with a face, where a list would be empty.
private struct Said: View {
    let title: Text, text: Text
    let character: BeeCharacter

    var body: some View {
        VStack(spacing: 6) {
            BeeCharacterView(character: character, still: true).frame(width: 104, height: 104)
            title.font(.system(.title3, design: .rounded).weight(.bold)).foregroundStyle(Theme.textPrimary)
            text.font(.subheadline).foregroundStyle(Theme.textSecondary)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .accessibilityElement(children: .combine)
    }
}

/// The words and the look of a task.
enum TaskWords {
    static func look(_ state: HiveTask.State) -> PaneLook {
        let same: PaneState = switch state {
        case .needsYou: .blocked
        case .working: .working
        case .waiting: .idle
        case .done: .done
        case .unknown: .unknown
        }
        return PaneLook(state: same, attention: false)
    }

    static func head(_ state: HiveTask.State) -> Text {
        switch state {
        case .needsYou: Text("Waiting for you")
        case .working: Text("At work", comment: "Head over the tasks an agent works on")
        case .waiting: Text("Next in line", comment: "Head over the tasks that no agent has begun")
        case .done, .unknown: Text("Finished", comment: "Head over the tasks that are over")
        }
    }

    static func state(_ task: HiveTask) -> String {
        guard task.state == .waiting else { return Words.state(look(task.state).word) }
        return String(localized: "task.waiting", defaultValue: "in line", comment: "State of a task that no agent has begun")
    }

    /// Why it waits, or why nobody knows. Nil when there is nothing to say.
    static func reason(_ task: HiveTask) -> String? {
        switch task.why {
        case .busy: String(localized: "She works on something else. This comes next.")
        case .draft: String(localized: "Somebody is writing at the computer. It begins when that is sent.")
        case .starting: String(localized: "A new agent is starting.")
        case .trust: String(localized: "Claude Code asks at the computer whether it can trust this folder.")
        case .full: String(localized: "The agents for tasks are all busy. This one waits for a free place.")
        case .ended: String(localized: "She ended before the task was over. Look at the computer.")
        case .late: String(localized: "It waited for a day, so nobody began it. Give it anew if you still want it.")
        case .uncertain: String(localized: "Nobody knows whether she got it. Look at the computer before you give it anew.")
        case .refused: String(localized: "The computer did not allow it any more when its turn came.")
        case .other: String(localized: "Look at the computer: this phone does not know the reason.")
        case nil: nil
        }
    }

    static func removal(_ task: HiveTask) -> Label<Text, Image> {
        task.canBeDropped ? Label("Take it back", systemImage: "arrow.uturn.backward") : Label("Delete", systemImage: "trash")
    }

    static func since(_ task: HiveTask, now: Date = Date()) -> String {
        Duration.seconds(max(0, now.timeIntervalSince(task.since).rounded()))
            .formatted(.units(allowed: [.days, .hours, .minutes, .seconds], width: .abbreviated, maximumUnitCount: 1).locale(AppLanguage.now.locale))
    }

    static func bee(_ task: HiveTask) -> WorkerKind { WorkerKind(for: task.agent?.name ?? task.id.uuidString) }
}

struct TaskRow: View {
    let task: HiveTask
    let project: String?

    var body: some View {
        let look = TaskWords.look(task.state)
        HStack(alignment: .top, spacing: 12) {
            CellBee(look: look, kind: TaskWords.bee(task))
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: task.text)
                    .font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary).lineLimit(2)
                // The head of the group says the state already. Only the one that nobody knows stands among the finished ones.
                Text(verbatim: ([task.state == .unknown ? TaskWords.state(task) : nil, task.agent?.name, project].compactMap { $0 } + [TaskWords.since(task)])
                    .joined(separator: " · ")).foregroundStyle(Theme.textSecondary).lineLimit(1)
                if let more = task.result ?? TaskWords.reason(task), !more.isEmpty {
                    Text(verbatim: more).foregroundStyle(Theme.textSecondary).lineLimit(2)
                }
            }
            .font(.subheadline)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
        .accessibilityValue(Text(verbatim: TaskWords.state(task)))
    }
}

/// One task: the whole sentence, what she answered, and the way to her.
struct TaskPage: View {
    let id: UUID
    @ObservedObject var room: TaskRoom
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    /// Stays readable when the task has left the list.
    @State private var last: HiveTask?
    @State private var trouble: RemoveResult?
    @State private var asks = false

    private var task: HiveTask? { room.tasks.first { $0.id == id } ?? last }

    /// Her pane, while the same program still runs in it.
    private var target: HiveTarget? {
        guard let agent = task?.agent, agent.process != nil else { return nil }
        for group in model.sessions {
            if let pane = group.panes.first(where: { $0.reach?.agent == agent.id }) {
                return HiveTarget(session: group.session, pane: pane.id, title: clean(group.paneLabels[pane.id] ?? pane.name))
            }
        }
        return nil
    }

    var body: some View {
        ScrollView {
            if let task {
                let look = TaskWords.look(task.state)
                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 14) {
                        CellBee(look: look, kind: TaskWords.bee(task))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: TaskWords.state(task)).font(.system(.title3, design: .rounded).weight(.bold)).foregroundStyle(Theme.color(look.tone))
                            Text(verbatim: [task.agent?.name, room.project(of: task)?.name, TaskWords.since(task)].compactMap { $0 }.joined(separator: " · "))
                                .font(.subheadline).foregroundStyle(Theme.textSecondary)
                        }
                    }
                    .accessibilityElement(children: .combine)
                    if let reason = TaskWords.reason(task) { Text(verbatim: reason).font(.subheadline).foregroundStyle(Theme.textSecondary) }
                    card(Text("The task"), task.text)
                    if let result = task.result, !result.isEmpty {
                        card(Text("Her answer"), result)
                        if task.isResultCut { Text("Only the beginning. The whole answer is in her talk.").font(.caption).foregroundStyle(Theme.textSecondary) }
                    }
                    if let target {
                        NavigationLink { AgentPage(target: target) } label: {
                            task.state == .needsYou ? Text("Answer her") : Text("Open her page")
                        }
                        .buttonStyle(HoneyButtonStyle())
                    }
                    if model.pairing?.canType == true, task.canBeDropped || task.canBeForgotten {
                        Button(role: .destructive) { if task.canBeDropped { remove(task) } else { asks = true } } label: { TaskWords.removal(task).frame(maxWidth: .infinity, minHeight: 44) }
                            .foregroundStyle(Theme.danger)
                            .disabled(room.leaving.contains(id))
                    }
                }
                .padding(16)
            }
        }
        .background(Theme.background.ignoresSafeArea())
        .navigationTitle("Task")
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: room.tasks, initial: true) { _, now in if let found = now.first(where: { $0.id == id }) { last = found } }
        .confirmationDialog("Delete this task?", isPresented: $asks, titleVisibility: .visible) {
            Button("Delete", role: .destructive) { if let task { remove(task) } }
            Button("Cancel", role: .cancel) {}
        } message: { Text("Its text and her answer go from the list on the computer. Her work stays.") }
        .alert("Not now", isPresented: .init(get: { trouble != nil }, set: { if !$0 { trouble = nil } }), presenting: trouble) { _ in
            Button("OK") {}
        } message: { Text(verbatim: TasksView.sentence($0)) }
    }

    private func remove(_ task: HiveTask) {
        Task {
            trouble = await room.remove(task)
            if trouble == nil { dismiss() }
        }
    }

    private func card(_ head: Text, _ text: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            head.font(.caption.weight(.semibold)).foregroundStyle(Theme.textSecondary)
            Text(verbatim: text).font(.body).foregroundStyle(Theme.textPrimary).textSelection(.enabled)
        }
        .waxCard()
    }
}

/// One sentence, one project. Who does it, the computer decides.
struct NewTaskView: View {
    @ObservedObject var room: TaskRoom
    @Environment(\.dismiss) private var dismiss
    @AppStorage("tasks.project") private var last = ""
    @State private var text = ""
    @FocusState private var isWriting: Bool

    var body: some View {
        NavigationStack {
            List {
                Section {
                    TextField("What shall be done?", text: $text, axis: .vertical)
                        .lineLimit(3...10)
                        .focused($isWriting)
                }
                .waxRows()
                Section {
                    ForEach(room.projects) { one in
                        Button { room.choose(one.id) } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(verbatim: one.name).font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary)
                                    Text(verbatim: one.place).font(.caption).foregroundStyle(Theme.textSecondary).lineLimit(1).truncationMode(.middle)
                                }
                                Spacer()
                                if one.asks == false { Image(systemName: "exclamationmark.triangle").font(.footnote).foregroundStyle(Theme.warning).accessibilityHidden(true) }
                                if one.id == room.target?.id { Image(systemName: "checkmark").foregroundStyle(Theme.color(.honey)).fontWeight(.bold) }
                            }
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(one.id == room.target?.id ? .isSelected : [])
                    }
                } header: { Text("Project") } footer: {
                    Text("A Claude Code of its own does it there. The sessions that you opened yourself are left alone.")
                }
                .waxRows()
            }
            .hiveGround()
            .navigationTitle("New task")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 8) {
                    // Beside the button, so that it is read before the task goes.
                    if let project = room.target, project.asks != true {
                        Label { project.asks == false ? Text("In this project agents work without asking you first.") : Text("The computer cannot tell whether agents ask you first in this project.") } icon: { Image(systemName: "exclamationmark.triangle") }
                            .font(.subheadline).foregroundStyle(Theme.warning).frame(maxWidth: .infinity, alignment: .leading)
                    }
                    if let sentence { Text(verbatim: sentence).font(.subheadline).foregroundStyle(Theme.danger).multilineTextAlignment(.center) }
                    Button { give() } label: {
                        if room.giving == .sending { ProgressView() } else if room.giving == .unsure { Text("Send again") } else { Text("Give the task") }
                    }
                    .buttonStyle(HoneyButtonStyle())
                    .disabled(room.target == nil || !TaskRoom.canGive(text) || room.giving == .sending)
                }
                .padding(16)
                .background(Theme.background)
            }
            .onChange(of: text) { room.forgetRefusal() }
            .onAppear {
                room.begin(with: last)
                isWriting = true
            }
            .interactiveDismissDisabled(room.giving == .sending || !text.isEmpty)
        }
    }

    private func give() {
        guard let project = room.target else { return }
        last = project.id
        Task { if await room.give(text, in: project.id) { dismiss() } }
    }

    private var sentence: String? {
        switch room.giving {
        case .ready, .sending: nil
        case .unsure: String(localized: "The computer did not answer. Sending again is safe: it is one task only.")
        case .failed(.noProject): String(localized: "This folder is not there any more.")
        case .failed(.badText): String(localized: "The computer cannot take this text.")
        case .failed(.tooMany): String(localized: "Too many tasks are open. Take some back, or wait until some are finished.")
        case .failed(.clock): String(localized: "The clocks of the phone and the computer are too far apart.")
        case .failed: String(localized: "The computer does not allow it from this phone.")
        }
    }
}
