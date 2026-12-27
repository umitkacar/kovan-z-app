import KovanKit
import SwiftUI

struct SessionsView: View {
    @EnvironmentObject var model: AppModel
    /// The hive is the default; the list stays as the plain, text-first alternative.
    @AppStorage("sessions.layout") private var layout = "hive"
    /// Whose page is open.
    @Binding var target: HiveTarget?
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// Her page stands at the right of the hive; else it comes over it.
    var isBeside = false
    @State private var begins = false
    @State private var changes = false
    /// Whoever was just started. Her page opens when the sheet has gone.
    @State private var newcomer: HiveTarget?
    /// The sessions of the list whose other panes are unfolded.
    @State private var unfolded: Set<String> = []
    @State private var query = ""
    /// Fewer are seen at a glance, and the field would only take their place.
    private static let manyAgents = 8

    var body: some View {
        Group {
            if layout == "list" { list } else { hive }
        }
        .navigationTitle(String(localized: "Hive"))
        // Under a large title the name in the bar is not shown, and with it the way to another computer.
        .navigationBarTitleDisplayMode(model.nameBesideOthers == nil ? .automatic : .inline)
        .refreshable { await model.refresh() }
        .overlay {
            if model.sessions.isEmpty, model.link == .starting { ProgressView() }
        }
        .toolbar {
            if model.canBegin, model.link == .live {
                ToolbarItem(placement: .topBarLeading) {
                    Button { begins = true } label: { Label("New agent", systemImage: "plus") }
                }
            }
            if let name = model.nameBesideOthers {
                ToolbarItem(placement: .principal) { ComputerTitle(name: name, others: model.others) { changes = true } }
            }
            ToolbarItem(placement: .topBarTrailing) {
                Picker("Layout", selection: $layout) {
                    // A segment shows the picture alone and takes its name from there: a label beside it is never said.
                    Image(systemName: "hexagon").accessibilityLabel(Text("Hive")).tag("hive")
                    Image(systemName: "list.bullet").accessibilityLabel(Text("List")).tag("list")
                }
                .pickerStyle(.segmented)
                .fixedSize()
            }
        }
        .onChange(of: layout) { Sounds.shared.touch() }
        .sheet(isPresented: $changes) {
            NavigationStack {
                ComputersPage(others: model.others).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { changes = false } } }
            }
        }
        .sheet(isPresented: $begins, onDismiss: { if let newcomer { (target, self.newcomer) = (newcomer, nil) } }) {
            if let source = model.source { NewAgentView(source: source, drafts: model.beginnings) { newcomer = $0 } }
        }
        .navigationDestination(item: isBeside ? .constant(nil) : $target) { t in
            // A page belongs to one agent. Another target is another page, never the old terminal under a new name.
            AgentPage(target: t).id(t)
        }
    }

    /// Whoever has just paired may have no agent yet, and stands here for the first time.
    private var nobodyHere: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("No KOVAN sessions on this computer.").foregroundStyle(Theme.textSecondary)
            HelpButton(topic: .empty)
        }
    }

    private enum Place { case question }

    var hive: some View { ScrollViewReader { hive($0) } }

    private func hive(_ proxy: ScrollViewProxy) -> some View {
        ScrollView {
            // Lazy, so that a comb scrolled away hears onDisappear and stops its clock.
            LazyVStack(alignment: .leading, spacing: 20) {
                LinkBanner()
                if model.sessions.isEmpty, model.link == .live { nobodyHere }
                if !model.sessions.isEmpty {
                    HiveHero(bees: model.story.workers, mood: model.story.mood, tally: model.story.tally, hasReading: model.story.hasReading) { $0.name }
                }
                // Only a live reading may ask: an old question is not one any more.
                if model.link == .live, let call = model.call, !isOpenBeside(call) {
                    let open = { target = HiveTarget(computer: model.computer, session: call.session, pane: call.pane, title: call.name) }
                    Group {
                        if let question = call.question, let source = model.source {
                            QuestionCard(name: call.name, others: call.others, agent: call.agent, question: question, isFront: !begins && !changes, answering: model.answering, answer: { choice in
                                Task { await model.answering.answer(choice.n, to: question.hash, of: call.agent, from: source) }
                            }, openTerminal: open, toHead: { word in if let word { proxy.scrollTo(word, anchor: .bottom) } else { proxy.scrollTo(Place.question, anchor: .top) } })
                            .id(Place.question)
                        } else {
                            QuestionStrip(call: call, open: open)
                        }
                    }
                    // Whatever comes below is drawn later, and may not lie over what somebody is about to allow.
                    .zIndex(1)
                    .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
                }
                GoThrough()
                ForEach(model.sessions) { group in
                    VStack(alignment: .leading, spacing: 8) {
                        Text(clean(group.heading))
                            .font(.system(.title3, design: .rounded, weight: .bold))
                            .foregroundStyle(Theme.textPrimary)
                            .accessibilityAddTraits(.isHeader)
                        if group.unavailable {
                            Label(group.unreadable,
                                  systemImage: "exclamationmark.triangle")
                                .font(.subheadline)
                                .foregroundStyle(Theme.warning)
                        }
                        if textSize.isAccessibilitySize {
                            // A cell holds three of such letters. Here each agent has a row of her own, with the whole of her name.
                            let labels = group.paneLabels
                            ForEach(group.agentPanes) { pane in
                                let name = clean(labels[pane.id] ?? pane.name)
                                Button { target = HiveTarget(computer: model.computer, session: group.session, pane: pane.id, title: name) } label: {
                                    PaneRow(pane: pane, name: name).frame(maxWidth: .infinity, alignment: .leading).waxCard().contentShape(.rect)
                                }
                                .buttonStyle(.plain)
                            }
                        } else {
                            HiveCluster(computer: model.computer, group: group, live: model.link == .live, workers: model.story.workers) { target = $0 }
                        }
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
            .animation(reduceMotion ? nil : Theme.arrive, value: model.call)
        }
        .background(Theme.background.ignoresSafeArea())
    }

    var list: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            if model.sessions.isEmpty, model.link == .live { nobodyHere.waxRows() }
            let finding = Finding(query), found = model.sessions.filter { !finds(finding, in: $0).isEmpty || $0.unavailable }
            // One that could not be read stays in sight: somebody may be in it.
            if !finding.isEmpty, !found.contains(where: { !$0.unavailable }) { Text("No matches").foregroundStyle(Theme.textSecondary).waxRows() }
            ForEach(finding.isEmpty ? model.sessions : found) { group in
                Section {
                    if group.unavailable {
                        Label(group.unreadable,
                              systemImage: "exclamationmark.triangle")
                            .foregroundStyle(Theme.warning)
                    }
                    let labels = group.paneLabels
                    rows(finds(finding, in: group), of: group, labels)
                    if group.otherPaneCount > 0, finding.isEmpty {
                        // Shells and other programs: a person who looks for an agent does not walk past them.
                        DisclosureGroup(isExpanded: Binding(get: { unfolded.contains(group.id) },
                                                            set: { if $0 { unfolded.insert(group.id) } else { unfolded.remove(group.id) } })) {
                            rows(group.panes.filter { !$0.isAgent }, of: group, labels)
                        } label: {
                            Text("\(group.otherPaneCount) other panes").font(.subheadline).foregroundStyle(Theme.textSecondary)
                        }
                    }
                } header: {
                    Text(clean(group.heading)).foregroundStyle(Theme.textSecondary)
                }
                .waxRows()
            }
        }
        .listStyle(.insetGrouped) // also where the system would take the one of a side bar
        .hiveGround()
        .modifier(FindsAgents(isWanted: !query.isEmpty || model.sessions.reduce(0) { $0 + $1.agentPanes.count } >= Self.manyAgents, query: $query))
    }

    private func finds(_ finding: Finding, in group: SessionGroup) -> [Pane] {
        if finding.isEmpty { return group.agentPanes }
        let labels = group.paneLabels
        return group.agentPanes.filter { finding.finds([labels[$0.id] ?? $0.name, $0.task, group.heading]) }
    }

    /// Her question stands on her own page already. One question has one place to answer it.
    private func isOpenBeside(_ call: HiveCall) -> Bool { isBeside && target?.leads(to: HiveTarget(computer: model.computer, session: call.session, pane: call.pane, title: "")) == true }

    private func rows(_ panes: [Pane], of group: SessionGroup, _ labels: [String: String]) -> some View {
        ForEach(panes) { pane in
            let name = clean(labels[pane.id] ?? pane.name)
            let hers = HiveTarget(computer: model.computer, session: group.session, pane: pane.id, title: name)
            if isBeside {
                Button { target = hers } label: {
                    HStack {
                        PaneRow(pane: pane, name: name).frame(maxWidth: .infinity, alignment: .leading)
                        // A paler ground alone is lost in bright light.
                        if target?.leads(to: hers) == true { Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.color(.honey)).accessibilityHidden(true) }
                    }
                    .contentShape(.rect)
                }
                    .buttonStyle(.plain)
                    .listRowBackground(target?.leads(to: hers) == true ? Theme.cellLight : Theme.cellFill)
                    .accessibilityAddTraits(target?.leads(to: hers) == true ? .isSelected : [])
            } else {
                NavigationLink { AgentPage(target: hers) } label: { PaneRow(pane: pane, name: name) }
            }
        }
    }
}

private struct FindsAgents: ViewModifier {
    let isWanted: Bool
    @Binding var query: String

    @ViewBuilder func body(content: Content) -> some View {
        if isWanted {
            content.searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: Text("Find an agent"))
                .autocorrectionDisabled().textInputAutocapitalization(.never)
        } else { content }
    }
}

private extension SessionGroup {
    var unreadable: String {
        guard let error else { return String(localized: "This session could not be read.") }
        return String(localized: "This session could not be read: \(clean(error))", comment: "The argument is KOVAN's own message")
    }
}

struct PaneRow: View {
    @EnvironmentObject private var model: AppModel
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
            AgentRow(look: model.seenEnds.look(pane), kind: pane.workerKind, name: name, task: pane.task)
        }
    }
}
