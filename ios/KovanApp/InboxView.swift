import KovanKit
import SwiftUI

struct InboxView: View {
    @EnvironmentObject var model: AppModel
    /// The ends without which the list was drawn. It changes only while the list is before the person: a row that goes away
    /// under an open page could take that page with it, and the file that is being read on top of it.
    @State private var seen = SeenEnds()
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
                            HStack(alignment: .firstTextBaseline) {
                                head(Text("News", comment: "Head over the agents that are done, have ended or hold a draft: good to know, and nobody waits"), .leaf)
                                Spacer()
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
        .onChange(of: model.computer) { seen = model.seenEnds }
    }

    @ViewBuilder private var cameBack: some View {
        if !model.cameBack.isEmpty {
            Section { ForEach(model.cameBack) { CameBackRow(row: $0) } } header: {
                head(Text("Came back", comment: "Head over my messages that did not reach an agent"), .coral)
            }
        }
    }

    private func see(_ panes: [Pane]) {
        model.hasSeen(panes)
        withAnimation { seen = model.seenEnds }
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
                } label: { row(item) }
                .swipeActions(edge: .trailing) {
                    if let pane = item.pane(in: model.sessions), !item.isWaiting, SeenEnds.canMark(pane) {
                        Button { see([pane]) } label: {
                            Label(String(localized: "Seen", comment: "On a row of the news: the person has seen that this agent is done, and the row goes away"), systemImage: "checkmark")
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
                    Text(clean(task)).font(.subheadline).foregroundStyle(Theme.textSecondary).lineLimit(2)
                }
                if let since { Text(verbatim: since).font(.caption).foregroundStyle(Theme.textSecondary) }
            }
            .padding(.vertical, 4)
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
