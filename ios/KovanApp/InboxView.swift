import KovanKit
import SwiftUI

struct InboxView: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            Group {
                if let inbox = model.inbox {
                    let calls = inbox.items.filter(\.isWaiting), news = inbox.items.filter { !$0.isWaiting }
                    if inbox.notice == .incomplete {
                        Label("Some items may be missing. Pull to refresh.", systemImage: "exclamationmark.triangle")
                            .foregroundStyle(Theme.warning)
                    }
                    if calls.isEmpty, inbox.notice != .incomplete { nobodyWaits }
                    if !calls.isEmpty {
                        Section { rows(calls) } header: { head(Text("Waiting for you"), .coral) }
                    }
                    // Below whoever waits, and above the rest: the first question of somebody who was away.
                    if model.canBegin, let source = model.source {
                        Section {
                            NavigationLink { HappenedView(source: source).heardOpening() } label: {
                                Label("What happened", systemImage: "clock.arrow.circlepath")
                                    .font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary).frame(minHeight: 44)
                            }
                        }
                    }
                    if !news.isEmpty {
                        Section { rows(news) } header: { head(Text("News", comment: "Head over the agents that are done, have ended or hold a draft: good to know, and nobody waits"), .leaf) }
                    }
                    Section {
                        ForEach(inbox.errors.indices, id: \.self) { index in
                            Text(clean(inbox.errors[index])).font(.caption).foregroundStyle(Theme.warning)
                        }
                    }
                } else if model.link == .starting {
                    ProgressView()
                }
            }
            .waxRows()
        }
        .hiveGround()
        .navigationTitle("Inbox")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                if model.pairing?.canType == true, let source = model.source {
                    NavigationLink { TasksView(source: source).heardOpening() } label: { Label("Tasks", systemImage: "checklist") }
                }
            }
        }
        .refreshable { await model.refresh() }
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
                    AgentPage(target: HiveTarget(computer: model.computer, session: item.session, pane: item.id, title: paneName(item)))
                } label: { row(item) }
            } else {
                row(item)
            }
        }
    }

    @ViewBuilder private func row(_ item: InboxItem) -> some View {
        let since = item.ageMS.map(ageText)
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
