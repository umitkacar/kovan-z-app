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
    @State private var asksToDelete: HiveTask?

    init(source: any AgentSource) { _room = StateObject(wrappedValue: TaskRoom(source)) }

    private var canGive: Bool { model.pairing?.canType == true && room.phase == .live && !room.projects.isEmpty }

    private func remove(_ task: HiveTask) { Task { trouble = await room.remove(task) } }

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
        .navigationTitle(String(localized: "Tasks"))
        .modifier(WholeTitle())
        .toolbar {
            if canGive {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { isWriting = true } label: { Label("New task", systemImage: "plus") }
                }
            }
        }
        // Told here and not by the sheet itself: the system's page for photos covers the sheet for a while, and that is no leaving.
        .sheet(isPresented: $isWriting, onDismiss: { Task { await room.leave() } }) { NewTaskView(room: room) }
        .confirmationDialog("Delete this task?", isPresented: .init(get: { asksToDelete != nil }, set: { if !$0 { asksToDelete = nil } }), titleVisibility: .visible,
                            presenting: asksToDelete) { task in
            Button("Delete", role: .destructive) { remove(task) }
            Button("Cancel", role: .cancel) {}
        } message: { _ in Text("Its text and her answer go from the list on the computer. Her work stays.") }
        .whenLeft { asksToDelete = nil }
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
        if room.tasks.isEmpty, room.phase != .live {
            // Nobody has read the list, or not lately: that there is nothing to do is not known.
            Section {
                Said(title: Text("The computer does not answer"), text: Text("The app keeps trying."), character: .queen)
                Button("Try again") { Task { await room.refresh() } }.buttonStyle(WaxButtonStyle()).listRowSeparator(.hidden)
            }
            .waxRows()
        } else if room.tasks.isEmpty {
            Section {
                // Without a project there is no button either: then the page does not ask for a sentence, and says what comes first.
                Said(title: Text("Nothing to do"), text: room.phase == .live && room.projects.isEmpty
                    ? Text("No agent has worked in a folder here yet. Start the first one at the computer.")
                    : Text("Write one sentence, choose a project, and an agent begins."), character: .queen)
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
                                Button(role: .destructive) { if task.canBeDropped { remove(task) } else { asksToDelete = task } } label: { TaskWords.removal(task) }.tint(Theme.danger)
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
            Section {} footer: { Quiet { Text("The computer keeps the text of your tasks.") } }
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
struct Said: View {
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
        case .done: Text("Finished", comment: "Head over the tasks that are over")
        case .unknown: Text("Status unknown", comment: "Head over the tasks of which nobody knows how they ended")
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
        case .noFile: String(localized: "A file of this task is not on the computer any more. Give the task anew.")
        // Only a computer that says so has not given it to her.
        case .cleared where task.wasTyped == false: String(localized: "The task was not given to her: her conversation was begun anew.")
        case .cleared: String(localized: "Her conversation was begun anew before the task was over. Look at the computer.")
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
    @Environment(\.dynamicTypeSize) private var textSize
    /// Two lines of the largest letters hold three words, and many tasks begin with the same three.
    private var most: Int { textSize.isAccessibilitySize ? 6 : 2 }

    var body: some View {
        let look = TaskWords.look(task.state)
        HStack(alignment: .top, spacing: 12) {
            CellBee(look: look, kind: TaskWords.bee(task))
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: task.text)
                    .font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary).lineLimit(most)
                // The head of the group says the state already. Only the one that nobody knows stands among the finished ones.
                Text(verbatim: ([task.state == .unknown ? TaskWords.state(task) : nil, task.agent?.name, project].compactMap { $0 } + [TaskWords.since(task)])
                    .joined(separator: " · ")).foregroundStyle(Theme.textSecondary).lineLimit(textSize.isAccessibilitySize ? 3 : 1)
                if let more = task.result ?? TaskWords.reason(task), !more.isEmpty {
                    Text(verbatim: more).foregroundStyle(Theme.textSecondary).lineLimit(most)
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
    /// Another phone, or the computer itself, has taken it off the list.
    private var isGone: Bool { room.phase == .live && last != nil && !room.tasks.contains { $0.id == id } }

    /// Her pane, while the same program still runs in it.
    private var target: HiveTarget? {
        guard let agent = task?.agent, agent.process != nil else { return nil }
        return model.target(of: agent.id)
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
                    if isGone { Text("This task is not in the list any more.").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.warning) }
                    if let reason = TaskWords.reason(task) { Text(verbatim: reason).font(.subheadline).foregroundStyle(Theme.textSecondary) }
                    card(Text("The task"), task.text, task.files)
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
                    if model.pairing?.canType == true, !isGone, task.canBeDropped || task.canBeForgotten {
                        Button(role: .destructive) { if task.canBeDropped { remove(task) } else { asks = true } } label: { TaskWords.removal(task).frame(maxWidth: .infinity, minHeight: 44) }
                            .foregroundStyle(Theme.danger)
                            .disabled(room.leaving.contains(id))
                    }
                }
                .padding(16)
            }
        }
        .background(Theme.background.ignoresSafeArea())
        .navigationTitle(String(localized: "Task"))
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: room.tasks, initial: true) { _, now in if let found = now.first(where: { $0.id == id }) { last = found } }
        .confirmationDialog("Delete this task?", isPresented: $asks, titleVisibility: .visible) {
            Button("Delete", role: .destructive) { if let task { remove(task) } }
            Button("Cancel", role: .cancel) {}
        } message: { Text("Its text and her answer go from the list on the computer. Her work stays.") }
        .whenLeft { asks = false }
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

    private func card(_ head: Text, _ text: String, _ files: [TalkItem.File] = []) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            head.font(.caption.weight(.semibold)).foregroundStyle(Theme.textSecondary)
            Text(verbatim: text).font(.body).foregroundStyle(Theme.textPrimary).textSelection(.enabled)
            if !files.isEmpty { SentFiles(files: files.map { .init(name: $0.name, kind: $0.kind) }, isMine: false) }
        }
        .waxCard()
    }
}

/// One sentence, one project. Who does it, the computer decides.
struct NewTaskView: View {
    @ObservedObject var room: TaskRoom
    @EnvironmentObject var model: AppModel
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.dismiss) private var dismiss
    @AppStorage private var last: String
    @State private var text = ""
    @FocusState private var isWriting: Bool
    @State private var choosesPhotos = false
    @State private var choosesFiles = false

    @State private var asks = false

    private var isEmpty: Bool { text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && room.files.isEmpty }

    init(room: TaskRoom) {
        self.room = room
        _last = AppStorage(wrappedValue: "", Computers.Folder.tasks.key(room.computer))
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    TextField("What shall be done?", text: $text, axis: .vertical)
                        .lineLimit(3...10)
                        .focused($isWriting)
                        .accessibilityLabel(Text("What shall be done?"))
                        // What came now would go with the page when the task has arrived.
                        .disabled(room.giving == .sending)
                    if !room.files.isEmpty {
                        FileTray(files: room.files, limits: room.limits, canRetry: room.canRetry, retry: { id in Task { await room.retry(id) } },
                                 remove: { id in Task { await room.detach(id) } })
                            .padding(.bottom, 8)
                            .listRowInsets(EdgeInsets())
                            .disabled(room.giving == .sending)
                    }
                    if room.placesLeft > 0 {
                        AddFile(photos: { choosesPhotos = true }, documents: { choosesFiles = true }) {
                            Label("Add a photo or a file", systemImage: "paperclip")
                                .foregroundStyle(Theme.color(.honey))
                                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                .contentShape(Rectangle())
                        }
                    }
                }
                .waxRows()
                Section {
                    ForEach(room.projects) { one in
                        ProjectRow(project: one, isChosen: one.id == room.target?.id) { room.choose(one.id) }
                    }
                } header: { Quiet { Text("Project") } } footer: { Quiet {
                    Text("A Claude Code of its own does it there. The sessions that you opened yourself are left alone.")
                } }
                .waxRows()
                if textSize.isAccessibilitySize { Section { foot.listRowInsets(EdgeInsets()).listRowBackground(Color.clear) } }
            }
            .hiveGround()
            .navigationTitle(String(localized: "New task"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { if isEmpty { dismiss() } else { asks = true } } } }
            // Both doors in sight: a sheet leaves the way back to a tap beside it, and nobody says so.
            .alert("Delete what you wrote?", isPresented: $asks) {
                Button("Keep writing", role: .cancel) {}
                Button("Delete", role: .destructive) { dismiss() }
            } message: {
                if room.giving == .sending || room.giving == .unsure { Text("It may have been given already. Look in the list.") }
            }
            .whenLeft { asks = false }
            .safeAreaInset(edge: .bottom) { if !textSize.isAccessibilitySize { foot } }
            .onChange(of: text) { room.forgetRefusal() }
            .onAppear {
                room.begin(with: last)
                isWriting = true
            }
            .task { await room.askForFiles() }
            .modifier(FilePicking(photos: $choosesPhotos, documents: $choosesFiles, places: room.placesLeft, expect: room.expect) { data, id, isPhoto in
                await room.attach(data, as: id, isPhoto: isPhoto)
            })
            .interactiveDismissDisabled(room.giving == .sending || !isEmpty)
        }
    }

    /// The computer says it for the folder of an agent; a project without anybody in it has no word.
    private func word(of project: Project) -> ProjectWord? {
        model.sessions.flatMap(\.panes).compactMap(\.reach).first { $0.folder == project.place && $0.project != nil }?.project
    }

    /// With the largest letters it is the last thing of the list, else it would be a lid over it.
    private var foot: some View {
        VStack(spacing: 8) {
            // Beside the button, so that it is read before the task goes.
            ComputerLine()
            if let project = room.target {
                ProjectWarning(project: project)
                SameProjectLines(project: word(of: project), others: model.others, names: model.names)
            }
            if let sentence { Text(verbatim: sentence).font(.subheadline).foregroundStyle(Theme.danger).multilineTextAlignment(.center) }
            Button { give() } label: {
                if room.giving == .sending { ProgressView() } else if room.giving == .unsure { Text("Send again") } else { Text("Give the task") }
            }
            .buttonStyle(HoneyButtonStyle())
            .disabled(room.target == nil || !room.canGive(text))
        }
        .padding(16)
        .background(Theme.background)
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
        case .failed(.noFile): String(localized: "Nothing was started. A file is not on the computer any more.")
        case .failed(.noClaude): String(localized: "Claude Code was not found on the computer, so no agent was started. Install it there, or start kovan-app from a terminal that knows it.")
        case .failed(.badText): String(localized: "The computer cannot take this text.")
        case .failed(.tooMany): String(localized: "Too many tasks are open. Take some back, or wait until some are finished.")
        case .failed(.unsigned): String(localized: "The phone could not use its key, so nothing was sent. That happens when it was locked at that moment. Try again. If it stays so, copy what you still need, then unpair in Settings and pair again.")
        case .failed(.clock): String(localized: "The clocks of the phone and the computer are too far apart.")
        case .failed(.late): String(localized: "Too late to be sure, so nobody was started. Try again.")
        case .failed: String(localized: "The computer does not allow it from this phone.")
        }
    }
}
