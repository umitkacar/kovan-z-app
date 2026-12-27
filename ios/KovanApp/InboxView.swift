import KovanKit
import SwiftUI

struct InboxView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dynamicTypeSize) private var textSize
    /// Handoffs whose task is shown whole.
    @State private var unfolded: Set<String> = []
    /// The ends without which the list was drawn. It changes only while the list is before the person: a row that goes away
    /// under an open page could take that page with it, and the file that is being read on top of it.
    @State private var seen = SeenEnds()
    /// Marked a moment ago, and still to be taken back.
    @State private var justSeen: [Pane] = []
    /// Each tap has its own ten seconds, also when it is the same agent once more.
    @State private var marked = UUID()
    @State private var pulls = 0

    var body: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            Group {
                if let inbox = model.inbox {
                    let calls = inbox.items.filter(\.isWaiting), news = inbox.news(in: model.sessions, seen: seen)
                    if inbox.notice == .incomplete {
                        Label("Some items may be missing. Pull to refresh.", systemImage: "exclamationmark.triangle")
                            .foregroundStyle(Theme.warning)
                    }
                    if calls.isEmpty, model.cameBack.isEmpty, inbox.notice != .incomplete { nobodyWaits }
                    if Round.waiting(in: model.reading).count >= Round.from { GoThrough() }
                    if !calls.isEmpty {
                        Section { rows(calls) } header: { head(Text("Waiting for you"), .coral) }
                    }
                    cameBack
                    // Below whoever waits, and above the rest: the first question of somebody who was away.
                    if model.canBegin, let source = model.source {
                        LooksBack(source: source, wish: pulls).id(source.computer)
                    }
                    if !news.isEmpty {
                        let ends = news.compactMap { $0.pane(in: model.sessions) }.filter(SeenEnds.canMark)
                        Section { rows(news) } header: {
                            // Beside each other the largest letters break their words.
                            (textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline))) {
                                head(Text("News", comment: "Head over the agents that are done, have ended or hold a draft: good to know, and nobody waits"), .leaf)
                                if !textSize.isAccessibilitySize { Spacer() }
                                if !ends.isEmpty {
                                    Button { see(ends) } label: {
                                        Text("All seen", comment: "Button beside the head News: all agents of this list that are done go away from it")
                                            .font(.subheadline.weight(.semibold))
                                            .frame(minHeight: 44)
                                            .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                    .foregroundStyle(Theme.color(.honey)) // the accent has 3:1 as letters by day
                                }
                            }
                        }
                    }
                    if !justSeen.isEmpty {
                        Section {
                            HStack {
                                Label(justSeen.count == 1 ? seenWord : String(localized: "All seen", comment: "Button beside the head News: all agents of this list that are done go away from it"), systemImage: "checkmark")
                                    .foregroundStyle(Theme.textSecondary)
                                Spacer()
                                Button { takeBack() } label: {
                                    Text("Undo", comment: "Button: what was just marked as seen is news again").fontWeight(.semibold).foregroundStyle(Theme.color(.honey))
                                        .frame(minWidth: 64, minHeight: 44).contentShape(Rectangle())
                                }
                                .buttonStyle(.borderless)
                                .accessibilityLabel(justSeen.count == 1 ? Text("Undo: seen") : Text("Undo: all seen"))
                            }
                            .font(.subheadline)
                        }
                    }
                    Section {
                        ForEach(inbox.errors.indices, id: \.self) { index in
                            Text(clean(inbox.errors[index])).font(.caption).foregroundStyle(Theme.warning)
                        }
                    }
                } else {
                    // The phone has these itself. The number on the Inbox counts them, also while the computer cannot be reached.
                    cameBack
                    if model.link == .starting { ProgressView() }
                }
            }
            .waxRows()
        }
        .hiveGround()
        .navigationTitle(String(localized: "Inbox"))
        .modifier(WholeTitle())
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                if model.pairing?.canType == true, let source = model.source {
                    NavigationLink { TasksView(source: source).heardOpening() } label: { Label("Tasks", systemImage: "checklist") }
                }
            }
        }
        .refreshable {
            pulls += 1
            await model.refresh()
            await model.lookAtWhatCameBack(now: true)
        }
        .onAppear { seen = model.seenEnds }
        .onDisappear { justSeen = [] }
        .alert(Text(verbatim: model.removalIssue?.words ?? ""), isPresented: Binding(
            get: { model.removalIssue != nil }, set: { if !$0 { model.removalIssue = nil } }
        )) { Button("OK") {} }
        .onChange(of: model.computer) {
            seen = model.seenEnds
            justSeen = []
        }
        // Long enough to notice a tap too many, and then the page is as it was.
        .task(id: marked) {
            guard !justSeen.isEmpty else { return }
            try? await Task.sleep(for: .seconds(10))
            if !Task.isCancelled { withAnimation { justSeen = [] } }
        }
    }

    @ViewBuilder private var cameBack: some View {
        if !model.cameBack.isEmpty {
            Section { ForEach(model.cameBack) { CameBackRow(row: $0) } } header: {
                head(Text("Not delivered yet", comment: "Head over my messages that did not reach an agent"), .coral)
            }
        }
    }

    private func see(_ panes: [Pane]) {
        model.hasSeen(panes)
        marked = UUID()
        withAnimation { (seen, justSeen) = (model.seenEnds, panes) }
    }

    private func takeBack() {
        model.hasNotSeen(justSeen)
        withAnimation { (seen, justSeen) = (model.seenEnds, []) }
    }

    private var seenWord: String {
        String(localized: "Seen", comment: "On a row of the news: the person has seen that this agent is done, and the row goes away")
    }

    /// Good news with a face: nobody stands still because of the person.
    private var nobodyWaits: some View {
        VStack(spacing: 6) {
            BeeCharacterView(character: .queen, kind: .scout, still: true)
                .frame(width: 104, height: 104)
                .accessibilityHidden(true)
            Text("Nothing needs you.")
                .font(.system(.title3, design: .rounded).weight(.bold))
                .foregroundStyle(Theme.textPrimary)
            Text("When an agent has a question, the queen brings her here.")
                .font(.subheadline)
                .foregroundStyle(Theme.textSecondary)
            // All of this is said of the open computer alone.
            if model.others.somebodyWaits {
                NavigationLink { ComputersPage(others: model.others) } label: {
                    Label("An agent waits on another computer.", systemImage: "desktopcomputer").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.color(.coral)).fingertip()
                }
                .buttonStyle(.plain)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .accessibilityElement(children: .combine)
    }

    private func head(_ text: Text, _ tone: PaneLook.Tone) -> some View {
        text.font(.system(.headline, design: .rounded)).foregroundStyle(Theme.color(tone))
    }

    private func rows(_ items: [InboxItem]) -> some View {
        ForEach(items) { item in
            if item.kind == "pane" {
                NavigationLink {
                    AgentPage(target: HiveTarget(computer: model.computer, session: item.session, pane: item.id, title: paneName(item),
                                                 atQuestion: item.pane(in: model.sessions)?.asksOnCard == true))
                } label: {
                    HStack {
                        row(item).frame(maxWidth: .infinity, alignment: .leading)
                        // In sight as well: nobody guesses a swipe.
                        if let pane = item.pane(in: model.sessions), !item.isWaiting, SeenEnds.canMark(pane) {
                            Button { see([pane]) } label: {
                                Image(systemName: "checkmark.circle").font(.title3).foregroundStyle(Theme.color(.honey)).frame(width: 44, height: 44).contentShape(Rectangle())
                            }
                            .buttonStyle(.borderless)
                            .accessibilityLabel(Text(verbatim: seenWord))
                        }
                    }
                }
                .swipeActions(edge: .trailing) {
                    if let pane = item.pane(in: model.sessions), !item.isWaiting, SeenEnds.canMark(pane) {
                        Button { see([pane]) } label: {
                            Label(seenWord, systemImage: "checkmark")
                        }
                        .tint(Theme.accent)
                    }
                }
            } else {
                row(item)
            }
        }
    }

    @ViewBuilder private func row(_ item: InboxItem) -> some View {
        let since = (item.ageMS ?? model.inbox?.sinceDone(item, in: model.sessions)).map(ageText)
        if item.kind == "pane" {
            let name = paneName(item)
            AgentRow(look: item.look, kind: kind(item, name), name: name, word: item.state,
                     note: item.needsReview ? [since, String(localized: "needs review")].compactMap { $0 }.joined(separator: " · ") : since,
                     task: item.task)
        } else {
            VStack(alignment: .leading, spacing: 3) {
                HStack {
                    Text(verbatim: String(localized: "Handoff \(clean(item.from)) → \(clean(item.to))", comment: "From one agent to another"))
                        .font(.system(.body, design: .rounded).weight(.semibold)).lineLimit(1)
                    Spacer()
                    StateBadge(text: item.state)
                }
                if let task = item.task, !task.isEmpty {
                    // No other page has the rest of it.
                    Text(clean(task)).font(.subheadline).foregroundStyle(Theme.textSecondary).lineLimit(unfolded.contains(item.id) ? nil : 2)
                }
                if let since { Text(verbatim: since).font(.caption).foregroundStyle(Theme.textSecondary) }
            }
            .padding(.vertical, 4)
            .contentShape(Rectangle())
            .onTapGesture { unfolded.formSymmetricDifference([item.id]) }
        }
    }

    /// The bee she is in the hive.
    private func kind(_ item: InboxItem, _ name: String) -> WorkerKind {
        model.sessions.first { $0.session == item.session }?.panes.first { $0.id == item.id }?.workerKind ?? WorkerKind(for: name)
    }

    /// The same name as in Sessions; the Inbox's own when that pane is not in the last reading.
    func paneName(_ item: InboxItem) -> String {
        let group = model.sessions.first { $0.session == item.session }
        return clean(group?.paneLabels[item.id] ?? item.name ?? item.id)
    }

    func ageText(_ ms: Int64) -> String {
        // "3 min", "1 hr, 5 min": in the words of the person's language.
        Duration.seconds(ms / 1000).formatted(.units(allowed: [.days, .hours, .minutes, .seconds], width: .abbreviated, maximumUnitCount: 2).locale(AppLanguage.now.locale))
    }
}
