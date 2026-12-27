import KovanKit
import SwiftUI

struct ProjectRow: View {
    let project: Project
    let isChosen: Bool
    let choose: () -> Void
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        let isLarge = textSize.isAccessibilitySize
        Button(action: choose) {
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: project.name).font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary)
                        Text(verbatim: project.place).font(.caption).foregroundStyle(Theme.textSecondary).lineLimit(isLarge ? nil : 1).truncationMode(.middle)
                    }
                    Spacer(minLength: isLarge ? 0 : nil)
                    if !isLarge { signs }
                }
                if isLarge { HStack { signs } }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isChosen ? .isSelected : [])
    }

    @ViewBuilder private var signs: some View {
        if project.asks == false { Image(systemName: "exclamationmark.triangle").font(.footnote).foregroundStyle(Theme.warning).accessibilityLabel(Text("In this project agents work without asking you first.")) }
        if isChosen { Image(systemName: "checkmark").foregroundStyle(Theme.color(.honey)).fontWeight(.bold) }
    }
}

/// What a person has to know before an agent works there. Nothing where she asks.
struct ProjectWarning: View {
    let project: Project

    var body: some View {
        if project.asks != true {
            Label { project.asks == false ? Text("In this project agents work without asking you first.") : Text("The computer cannot tell whether agents ask you first in this project.") } icon: { Image(systemName: "exclamationmark.triangle") }
                .font(.subheadline).foregroundStyle(Theme.warning).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// A folder and one tap: Claude Code starts there, and her page opens.
struct NewAgentView: View {
    /// So long the phone looks for her after the start. Then the hive shows her when she comes.
    private static let patience = Duration.seconds(10)

    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    @StateObject private var beginning: Beginning
    @AppStorage private var last: String
    let open: (HiveTarget) -> Void

    init(source: any AgentSource, drafts: Beginnings, open: @escaping (HiveTarget) -> Void) {
        _beginning = StateObject(wrappedValue: Beginning(source, drafts: drafts))
        _last = AppStorage(wrappedValue: "", Computers.Folder.agents.key(source.computer))
        self.open = open
    }

    private var hasBegun: Bool { if case .began = beginning.phase { true } else { false } }

    var body: some View {
        NavigationStack {
            List {
                switch beginning.phase {
                case .oldHost: Section { Said(title: Text("Not yet"), text: Text("The computer needs a newer kovan-app for this."), character: .queenAsleep) }.waxRows()
                case .silent: Section { Said(title: Text("Not now"), text: Text("The computer did not answer. Look again in a moment."), character: .queenAsleep) }.waxRows()
                case .failed(.unsigned) where beginning.projects.isEmpty: Section { Said(title: Text("Not now"), text: Text(verbatim: sentence ?? ""), character: .queenAsleep) }.waxRows()
                case .looking where beginning.projects.isEmpty: ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
                case .began: Section { Said(title: Text("A new agent is starting."), text: Text("Her page opens when she is there."), character: .queen) }.waxRows()
                default: projects
                }
                if hasFoot, textSize.isAccessibilitySize { Section { foot.listRowInsets(EdgeInsets()).listRowBackground(Color.clear) } }
            }
            .hiveGround()
            .navigationTitle(String(localized: "New agent"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button { dismiss() } label: { if hasBegun { Text("Close") } else { Text("Cancel") } } } }
            .safeAreaInset(edge: .bottom) { if hasFoot, !textSize.isAccessibilitySize { foot } }
            .task { await beginning.look(last: last) }
            .refreshable { if !hasBegun, beginning.phase != .sending { await beginning.look(last: beginning.chosen) } }
            .task(id: hasBegun) { if case .began(let agent) = beginning.phase { await show(agent) } }
            .interactiveDismissDisabled(beginning.phase == .sending)
            .sensoryFeedback(trigger: hasBegun) { _, now in now ? .success : nil }
        }
    }

    /// With the largest letters it is the last thing of the list, else it would be a lid over it.
    private var hasFoot: Bool { !hasBegun && (beginning.target != nil || beginning.phase == .failed(.noProject)) }

    @ViewBuilder private var projects: some View {
        Section {
            if beginning.projects.isEmpty { Text("No agent has worked in a folder here yet. Start the first one at the computer.").foregroundStyle(Theme.textSecondary) }
            ForEach(beginning.projects) { one in
                ProjectRow(project: one, isChosen: one.id == beginning.chosen) { beginning.choose(one.id) }
            }
        } header: { Quiet { Text("In which project?") } } footer: { Quiet { Text("Claude Code starts there, with your own settings.") } }
        .waxRows()
        .disabled(beginning.isBusy)
    }

    private var foot: some View {
        VStack(spacing: 8) {
            ComputerLine()
            if let project = beginning.target { ProjectWarning(project: project) }
            if let sentence { Text(verbatim: sentence).font(.subheadline).foregroundStyle(Theme.danger).multilineTextAlignment(.center) }
            if beginning.kovanFailed || beginning.phase == .failed(.noClaude) {
                NavigationLink { ConnectionCheckPage().heardOpening() } label: { Text("Connection check").font(.callout.weight(.semibold)).frame(minHeight: 44) }
            }
            Button {
                last = beginning.chosen ?? last
                Task { await beginning.start() }
            } label: {
                if beginning.phase == .sending { ProgressView() } else if beginning.phase == .warns { Text("Start all the same") } else { Text("Start") }
            }
            .buttonStyle(HoneyButtonStyle())
            .disabled(beginning.isBusy || beginning.target == nil)
        }
        .padding(16)
        .background(Theme.background)
    }

    private var sentence: String? {
        switch beginning.phase {
        case .unsure where beginning.kovanFailed: String(localized: "KOVAN on the computer did not say whether she started. The connection check shows what is missing there.")
        case .unsure: String(localized: "It is not certain that she started. Look at the hive before you try again.")
        case .failed(.noClaude): String(localized: "Claude Code was not found on the computer, so no agent was started. Install it there, or start kovan-app from a terminal that knows it.")
        case .failed(.noProject): String(localized: "This folder is not there any more.")
        case .failed(.tooMany): String(localized: "Too many agents that were started from here are running. Close one first.")
        case .failed(.unsigned): String(localized: "The phone could not use its key, so nothing was sent. That happens when it was locked at that moment. Try again. If it stays so, copy what you still need, then unpair in Settings and pair again.")
        case .failed(.clock): String(localized: "The clocks of the phone and the computer are too far apart.")
        case .failed(.late): String(localized: "Too late to be sure, so nobody was started. Try again.")
        case .failed(.oldHost): String(localized: "The computer needs a newer kovan-app for this.")
        case .failed(.noAnswer): String(localized: "The computer did not answer. Look again in a moment.")
        case .failed: String(localized: "The computer does not allow it from this phone.")
        default: nil
        }
    }

    /// Waits until the hive has her, then opens her page. Without a name nobody guesses which one she is.
    private func show(_ agent: HiveTask.Agent?) async {
        await model.refresh()
        guard let agent else {
            try? await Task.sleep(for: .seconds(2))
            return dismiss()
        }
        let end = ContinuousClock.now + Self.patience
        while !Task.isCancelled, ContinuousClock.now < end {
            if let target = model.target(of: agent.id) {
                open(target)
                break
            }
            try? await Task.sleep(for: .milliseconds(500))
            await model.refresh()
        }
        if !Task.isCancelled { dismiss() }
    }
}

/// The one question before she is closed: who she is, what she does now, what is lost and what stays.
struct EndCard: View {
    @ObservedObject var ending: Ending
    /// `place`: her session, for a reading that does not name her folder.
    let name: String, place: String
    /// Nil when she is not in the last reading any more.
    let pane: Pane?
    let agent: AgentID
    let source: any AgentSource
    let openTerminal: () -> Void
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                head
                content
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Theme.background.ignoresSafeArea())
        .presentationDetents([.medium, .large])
        .interactiveDismissDisabled(ending.phase == .sending)
        .sensoryFeedback(trigger: ending.phase) { _, now in Self.feel(now) }
        .onChange(of: ending.phase) { _, now in if now == .over { Task { await model.refresh() } } }
    }

    /// The question still stands.
    private var isOpen: Bool {
        switch ending.phase {
        case .failed(.late): true
        case .over, .failed: false
        default: true
        }
    }

    private static func feel(_ phase: Ending.Phase) -> SensoryFeedback? {
        switch phase {
        case .over: .success
        case .movedOn: .warning
        default: nil
        }
    }

    private var head: some View {
        let look: PaneLook = pane?.look ?? PaneLook(state: .down, attention: false)
        let kind: WorkerKind = pane?.workerKind ?? WorkerKind(for: name)
        return HStack(spacing: 14) {
            CellBee(look: look, kind: kind)
            VStack(alignment: .leading, spacing: 2) {
                (isOpen ? Text("Close \(name)?") : Text(verbatim: name)).font(.system(.title3, design: .rounded).weight(.bold)).foregroundStyle(Theme.textPrimary)
                Text(verbatim: pane?.reach?.folder ?? place).font(.subheadline).foregroundStyle(Theme.textSecondary).lineLimit(1).truncationMode(.middle)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private var content: some View {
        switch ending.phase {
        case .idle, .asks: ComputerLine(); now; facts; choice
        case .sending:
            HStack(spacing: 10) { ProgressView(); Text("Closing…") }.foregroundStyle(Theme.textSecondary).frame(maxWidth: .infinity, minHeight: 60)
        case .movedOn:
            word(Text("She has begun something else. Look once more."), Theme.warning)
            now
            lookAgain
            keep
        case .failed(.late):
            word(Text("Too late to be sure, so nothing was closed. Look once more."), Theme.warning)
            now
            lookAgain
            keep
        case .over:
            word(Text("Closed. Her talk is still at the computer."), Theme.textPrimary)
            Button("OK") { dismiss() }.buttonStyle(HoneyButtonStyle())
        case .failed(let why):
            word(sentence(why), Theme.danger)
            if why == .uncertain { Button("Open the terminal", action: openTerminal).buttonStyle(HoneyButtonStyle()) }
            Button { dismiss() } label: { Text("OK").frame(maxWidth: .infinity).fingertip() }
        }
    }

    /// The computer lets nobody but Claude Code be closed from here, so there is no other agent whose question could stand over the field.
    private var hasUnsentWords: Bool {
        guard let pane, pane.state == .unknown, !pane.hasFailed, !pane.isAsking else { return false }
        return model.inbox?.hasUnsentWords(in: pane.id, of: place) == true
    }

    /// What she does at this moment, and what that means for a closing.
    @ViewBuilder private var now: some View {
        VStack(alignment: .leading, spacing: 6) {
            switch pane?.isAsking == true ? .blocked : pane?.state {   // the question is what is lost, also while KOVAN calls her at work
            case .working: Text("She is at work. It ends in the middle.").foregroundStyle(Theme.warning)
            case .blocked: Text("She waits for your answer. Her question goes with her.").foregroundStyle(Theme.warning)
            case nil: Text("not there now", comment: "In place of the state: the agent is not in the last reading").foregroundStyle(Theme.textSecondary)
            case .unknown where hasUnsentWords: Text("She rests now. Words that nobody has sent stand in the field of her terminal. Send them or delete them first, then you can close her.").foregroundStyle(Theme.warning)
            case .unknown where pane?.hasFailed != true: Text("It is not known whether she works right now.").foregroundStyle(Theme.warning)
            default: Text("She rests now.").foregroundStyle(Theme.textPrimary)
            }
            if let task = pane?.task, !task.isEmpty { Text(verbatim: clean(task)).font(.subheadline).foregroundStyle(Theme.textSecondary).lineLimit(3) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .waxCard()
    }

    @ViewBuilder private var facts: some View {
        if pane?.leavesAProgram == true { word(Text("A program that she runs in the background ends with her."), Theme.warning) }
        Text("Her talk stays. At the computer, claude --resume takes it up again.").font(.subheadline).foregroundStyle(Theme.textSecondary)
    }

    @ViewBuilder private var choice: some View {
        Button(role: .destructive) { Task { await ending.end(agent, from: source) } } label: {
            Text("Close").font(.system(.headline, design: .rounded)).foregroundStyle(.white).frame(maxWidth: .infinity, minHeight: 50)
                .background(Theme.dangerFill, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
        .disabled(pane == nil || hasUnsentWords)
        .opacity(hasUnsentWords ? 0.5 : 1)
        keep
    }

    private var lookAgain: some View {
        Button("Look again") { if let moment = pane?.reach?.moment { ending.ask(moment) } }.buttonStyle(HoneyButtonStyle()).disabled(pane?.reach?.moment == nil)
    }

    private var keep: some View {
        Button { dismiss() } label: { Text("Keep her").frame(maxWidth: .infinity).fingertip() }.font(.system(.headline, design: .rounded)).foregroundStyle(Theme.textPrimary)
    }

    private func word(_ text: Text, _ colour: Color) -> some View {
        text.font(.subheadline).foregroundStyle(colour).fixedSize(horizontal: false, vertical: true)
    }

    private func sentence(_ why: CloseResult) -> Text {
        switch why {
        case .draft: Text("Somebody has begun to write to her at the computer. Nothing was closed.")
        case .scrolled: Text("Somebody is looking back in her terminal at the computer. Nothing was closed.")
        case .unclear: Text("The computer cannot read her at the moment. Nothing was closed. Try again soon.")
        case .changed: Text("She does not stand there any more. Nothing was closed.")
        case .uncertain: Text("She was asked to end and still runs. Look at her terminal.")
        case .noAnswer: Text("It is not certain that she was closed. Look at the hive.")
        case .unsigned: Text("The phone could not use its key, so nothing was sent. That happens when it was locked at that moment. Try again. If it stays so, copy what you still need, then unpair in Settings and pair again.")
        case .clock: Text("The clocks of the phone and the computer are too far apart. Nothing was sent.")
        default: Text("Nothing was closed. The computer does not allow it here.")
        }
    }
}
