import KovanKit
import SwiftUI

/// The page of one agent: her real terminal first, the talk with her one tap beside.
///
/// It belongs to the agent that was opened. When her program ends and another one starts in the same pane, the page
/// says so instead of showing the other one under her name. Only the terminal of a plain shell stays with its pane.
struct AgentPage: View {
    enum Side: Hashable { case talk, terminal }

    @EnvironmentObject var model: AppModel
    @Environment(\.verticalSizeClass) private var height
    @Environment(\.dismiss) private var dismiss
    let target: HiveTarget
    /// Beside the hive there is no way back: the place at the right becomes free.
    var close: (() -> Void)?
    /// What the person has come for.
    var begins = Side.terminal
    /// The first agent that was certain here. Nobody else ever takes her place on this page.
    @State private var opened: AgentID?
    /// She is an agent and no other program. It decides the words, not the rights.
    @State private var isAgent = true
    /// The computer says that this is the terminal of a plain shell.
    @State private var isShell = false
    @State private var side = Side.terminal
    @State private var hasNoTerminal = false
    @State private var searches = false
    @StateObject private var ending = Ending()
    @State private var closes = false
    @State private var readsChanges = false

    /// Whoever is in that pane now.
    private var pane: Pane? {
        target.pane(in: model.sessions, of: model.computer)
    }

    private var place: OpenedPane? { opened.map { OpenedPane($0, in: pane, isShell: isShell) } }
    private var hers: Pane? { place?.hers }
    /// Before anybody is opened, whoever is there.
    private var shown: Pane? { place.map(\.shown) ?? pane }

    private func open(_ agent: AgentID) {
        (isAgent, isShell) = (pane?.isAgent ?? true, false)
        let first = target.atQuestion ? Side.talk : begins
        if side != first { side = first }
        opened = agent
    }

    var body: some View {
        // On its side the phone has few rows, and the terminal gets them all.
        TerminalEdge(isOn: isTerminalOnItsSide, name: target.title, pane: shown, back: { leave() }) { content }
            .toolbar(isTerminalOnItsSide ? .hidden : .automatic, for: .navigationBar)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { bar }
            .sheet(isPresented: $searches) {
                if let opened, let source = model.source { SearchPage(agent: opened, name: target.title, source: source, side: side) }
            }
            .sheet(isPresented: $readsChanges) {
                if let opened, let source = model.source { ChangesView(source: source, agent: opened) }
            }
            .sheet(isPresented: $closes, onDismiss: { if ending.phase == .over { leave() } else { ending.keep() } }) { endCard }
            .whenLeft { closes = false }
            .onChange(of: model.readingAsked) { _, asked in
                if let now = hers?.reach { ending.show(now.moment, asked: asked) }
            }
            .onChange(of: side) { Sounds.shared.touch() }
            // Whoever had her page before them has seen her end. The list takes it over when it stands there again.
            .onDisappear { if let hers, target.computer == model.computer { model.hasSeen([hers]) } }
            .task {
                Sounds.shared.buzz(target.pane, pane?.state ?? .unknown)
                Sounds.shared.endSong()
            }
            .onChange(of: pane?.reach, initial: true) { _, reach in
                guard let reach, reach.agent.process != nil, opened == nil else { return }
                open(reach.agent)
            }
    }

    private func leave() { if let close { close() } else { dismiss() } }

    @ViewBuilder private var endCard: some View {
        if let opened, let source = model.source {
            EndCard(ending: ending, name: target.title, place: target.session, pane: hers, agent: opened, source: source) {
                side = .terminal
                closes = false
            }
        }
    }

    @ToolbarContentBuilder private var bar: some ToolbarContent {
        ToolbarItem(placement: .principal) { AgentTitle(name: target.title, pane: shown) }
        if opened != nil {
            ToolbarItem(placement: .topBarTrailing) {
                Button { searches = true } label: { Image(systemName: "magnifyingglass") }.accessibilityLabel("Search")
            }
            if isAgent, let reach = hers?.reach {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button { readsChanges = true } label: { Label("Changes in this folder", systemImage: "plus.forwardslash.minus") }
                        // Here alone, never in a list: whoever closes her stands on her page.
                        if reach.closes, let moment = reach.moment {
                            Button(role: .destructive) {
                                ending.ask(moment)
                                closes = true
                            } label: { Label("Close this agent", systemImage: "xmark.circle") }
                        }
                    } label: { Label("More", systemImage: "ellipsis") }
                }
            }
        }
    }

    private var isTerminalOnItsSide: Bool { height == .compact && side == .terminal && !hasNoTerminal }

    /// A computer of contract version 1 names no agent, only a pane. Its terminal can be watched.
    private var watching: AgentReach? {
        guard pane != nil else { return nil }
        return ReadOnlySource.watching(session: target.session, pane: target.pane)
    }

    @ViewBuilder private var content: some View {
        if let opened, let source = model.source {
            VStack(spacing: 0) {
                if !isTerminalOnItsSide {
                    ComputerLine().padding(.top, 4).padding(.horizontal, 16)
                    // The terminal needs its rows: there only what a person should act on.
                    SameProjectLines(project: hers?.reach?.project, others: model.others, names: model.names, onlyUrgent: side == .terminal, folds: true)
                        .padding(.top, 4).padding(.horizontal, 16)
                    Picker("View", selection: $side) {
                        Text("Terminal").tag(Side.terminal)
                        Text("Talk").tag(Side.talk)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                }
                // Without her `reach` is nil: nothing can be sent, what was read stays.
                // The talk stays behind the terminal: a message that waits for her still goes.
                ZStack {
                    TalkScreen(agent: opened, name: target.title, pane: hers, reach: hers?.reach, left: model.readingAsked, source: source, atQuestion: target.atQuestion, front: side == .talk, isUnderWindow: closes || searches || readsChanges) {
                        side = .terminal
                    }
                    .opacity(side == .talk ? 1 : 0)
                    .allowsHitTesting(side == .talk)
                    .accessibilityHidden(side != .talk)
                    if side == .terminal {
                        TerminalScreen(agent: opened, reach: place?.terminal, source: source, isAgent: isAgent, isShell: $isShell, opensAnother: {
                            guard let now = pane?.reach?.agent, now.process != nil, now != opened else { return false }
                            open(now)
                            return true
                        })
                    }
                }
            }
            .id(opened)
            .background(Theme.background.ignoresSafeArea())
        } else if !hasNoTerminal, let source = model.source as? ReadOnlySource {
            TerminalScreen(agent: ReadOnlySource.watching(session: target.session, pane: target.pane).agent, reach: watching, source: source) {
                hasNoTerminal = true
            }
        } else if model.client != nil {
            // The server on the computer is older than the live terminal: her last lines.
            PreviewView(session: target.session, pane: target.pane, title: target.title)
        } else {
            VStack(spacing: 0) {
                // From a silent computer this is the last reading and not what it knows now.
                LinkBanner().padding(16)
                ContentUnavailableView {
                    Label("No agent here", systemImage: "hexagon")
                } description: {
                    Text("The computer does not know for certain which program runs in this pane.")
                }
                .frame(maxHeight: .infinity)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Theme.background.ignoresSafeArea())
        }
    }
}

/// Her face, her name and how she is, in the bar of her page.
struct AgentTitle: View {
    let name: String
    let pane: Pane?

    var body: some View {
        let look = pane?.look
        HStack(spacing: 8) {
            if let character = look?.character {
                BeeCharacterView(character: character, kind: pane?.workerKind ?? WorkerKind(for: name), still: true)
                    .frame(width: 34, height: 34)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 0) {
                Text(name)
                    .font(.system(.subheadline, design: .rounded).weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                    .lineLimit(1)
                Text(verbatim: look.map { Words.state($0.word) } ?? String(localized: "not there now", comment: "In place of the state: the agent is not in the last reading"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Theme.color(look?.tone ?? .gray))
            }
        }
        // A bar does not grow with the letters: larger ones would leave one of her name.
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
        .accessibilityShowsLargeContentViewer { Text(verbatim: name) }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }
}
