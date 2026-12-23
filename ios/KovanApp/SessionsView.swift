import KovanKit
import SwiftUI

struct SessionsView: View {
    @EnvironmentObject var model: AppModel
    /// The hive is the default; the list stays as the plain, text-first alternative.
    @AppStorage("sessions.layout") private var layout = "hive"
    @State private var target: HiveTarget?
    /// The sessions of the list whose other panes are unfolded.
    @State private var unfolded: Set<String> = []

    var body: some View {
        Group {
            if layout == "list" { list } else { hive }
        }
        .navigationTitle("Hive")
        .refreshable { await model.refresh() }
        .overlay {
            if model.sessions.isEmpty, model.link == .starting { ProgressView() }
        }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Picker("Layout", selection: $layout) {
                    Label("Hive", systemImage: "hexagon").tag("hive")
                    Label("List", systemImage: "list.bullet").tag("list")
                }
                .pickerStyle(.segmented)
                .fixedSize()
            }
        }
        .onChange(of: layout) { Sounds.shared.touch() }
        .navigationDestination(item: $target) { t in
            // A page belongs to one agent. Another target is another page, never the old terminal under a new name.
            AgentPage(target: t).id(t)
        }
    }

    var hive: some View {
        ScrollView {
            // Lazy, so that a comb scrolled away hears onDisappear and stops its clock.
            LazyVStack(alignment: .leading, spacing: 20) {
                LinkBanner()
                if model.sessions.isEmpty, model.link == .live {
                    Text("No KOVAN sessions on this computer.").foregroundStyle(Theme.textSecondary)
                }
                if !model.sessions.isEmpty {
                    HiveHero(bees: model.story.workers, mood: model.story.mood, tally: model.story.tally) { $0.name }
                }
                // Only a live reading may ask: an old question is not one any more.
                if model.link == .live, let call = model.call {
                    let open = { target = HiveTarget(session: call.session, pane: call.pane, title: call.name) }
                    Group {
                        if let question = call.question, let source = model.source {
                            QuestionCard(name: call.name, others: call.others, question: question, answering: model.answering, answer: { choice in
                                Task { await model.answering.answer(choice.n, to: question.hash, from: source) }
                            }, openTerminal: open)
                        } else {
                            QuestionStrip(call: call, open: open)
                        }
                    }
                    .transition(.move(edge: .top).combined(with: .opacity))
                }
                ForEach(model.sessions) { group in
                    VStack(alignment: .leading, spacing: 8) {
                        Text(clean(group.session))
                            .font(.system(.title3, design: .rounded, weight: .bold))
                            .foregroundStyle(Theme.textPrimary)
                            .accessibilityAddTraits(.isHeader)
                        if group.unavailable {
                            Label(group.unreadable,
                                  systemImage: "exclamationmark.triangle")
                                .font(.subheadline)
                                .foregroundStyle(Theme.warning)
                        }
                        HiveCluster(group: group, live: model.link == .live, workers: model.story.workers) { target = $0 }
                        if group.otherPaneCount > 0 {
                            Button {
                                unfolded.insert(group.id)
                                layout = "list"
                            } label: {
                                Text("\(group.otherPaneCount) other panes")
                                    .font(.subheadline)
                                    .foregroundStyle(Theme.textSecondary)
                                    .frame(minHeight: 44)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityHint("Shows the list")
                        }
                    }
                }
            }
            .padding(16)
            .animation(Theme.arrive, value: model.call)
        }
        .background(Theme.background.ignoresSafeArea())
    }

    var list: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            if model.sessions.isEmpty, model.link == .live {
                Text("No KOVAN sessions on this computer.").foregroundStyle(Theme.textSecondary)
            }
            ForEach(model.sessions) { group in
                Section {
                    if group.unavailable {
                        Label(group.unreadable,
                              systemImage: "exclamationmark.triangle")
                            .foregroundStyle(Theme.warning)
                    }
                    let labels = group.paneLabels
                    rows(group.agentPanes, of: group, labels)
                    if group.otherPaneCount > 0 {
                        // Shells and other programs: a person who looks for an agent does not walk past them.
                        DisclosureGroup(isExpanded: Binding(get: { unfolded.contains(group.id) },
                                                            set: { if $0 { unfolded.insert(group.id) } else { unfolded.remove(group.id) } })) {
                            rows(group.panes.filter { ($0.agent ?? "").isEmpty }, of: group, labels)
                        } label: {
                            Text("\(group.otherPaneCount) other panes").font(.subheadline).foregroundStyle(Theme.textSecondary)
                        }
                    }
                } header: {
                    Text(clean(group.session)).foregroundStyle(Theme.textSecondary)
                }
                .waxRows()
            }
        }
        .hiveGround()
    }

    private func rows(_ panes: [Pane], of group: SessionGroup, _ labels: [String: String]) -> some View {
        ForEach(panes) { pane in
            let name = clean(labels[pane.id] ?? pane.name)
            NavigationLink {
                AgentPage(target: HiveTarget(session: group.session, pane: pane.id, title: name))
            } label: {
                PaneRow(pane: pane, name: name)
            }
        }
    }
}

private extension SessionGroup {
    var unreadable: String {
        guard let error else { return String(localized: "This session could not be read.") }
        return String(localized: "This session could not be read: \(clean(error))", comment: "The argument is KOVAN's own message")
    }
}

struct PaneRow: View {
    let pane: Pane
    let name: String

    var body: some View {
        if (pane.agent ?? "").isEmpty {
            // A shell has no state to tell and no bee.
            Label { Text(verbatim: name).foregroundStyle(Theme.textPrimary) } icon: {
                Image(systemName: "apple.terminal").foregroundStyle(Theme.textSecondary)
            }
            .font(.subheadline)
        } else {
            AgentRow(look: pane.look, kind: pane.workerKind, name: name, task: pane.task)
        }
    }
}
