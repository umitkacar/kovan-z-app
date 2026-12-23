import KovanKit
import SwiftUI

/// The talk with one agent: what I wrote, what she wrote, her work in one line. It opens at the first thing I have
/// not read, and keeps what I have not sent.
struct TalkScreen: View {
    let agent: AgentID
    let name: String
    let pane: Pane?
    /// Nil: she is gone. The talk can still be read, nothing can be sent.
    let reach: AgentReach?
    let source: any AgentSource
    /// False while her terminal covers the talk: a waiting message still goes, but nothing counts as read.
    var front = true
    /// For a question that only the terminal can answer.
    let openTerminal: () -> Void

    @StateObject private var room: TalkRoom
    @StateObject private var voice = TalkVoice()
    /// Her question, answered here. The one of the hive follows the queen, who may bring another agent.
    @StateObject private var answering = Answering()
    @StateObject private var stopping = Stopping()
    @Environment(\.scenePhase) private var scene
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var writing: Bool
    @State private var choosesPhotos = false
    @State private var choosesFiles = false
    /// The person reads the end. New words then come into view by themselves; else a button leads there.
    @State private var following = true
    @State private var placed = false
    @State private var sight = Sight()

    /// The items on the screen now. Not a state of the view: nothing is drawn from it.
    private final class Sight { var ids: Set<String> = [] }

    private enum Place: Hashable { case unread, end }

    private struct Her: Equatable {
        let reach: AgentReach?
        let state: PaneState?
    }

    private struct Asked: Equatable {
        let question: Question?
        let isCertain: Bool
    }

    static let pause: Duration = .seconds(2)

    init(agent: AgentID, name: String, pane: Pane?, reach: AgentReach?, source: any AgentSource, front: Bool = true,
         openTerminal: @escaping () -> Void) {
        self.agent = agent
        self.name = name
        self.pane = pane
        self.reach = reach
        self.source = source
        self.front = front
        self.openTerminal = openTerminal
        _room = StateObject(wrappedValue: TalkRoom(agent: agent, source: source, memory: source.memory))
    }

    var body: some View {
        ScrollViewReader { proxy in
            Group {
                if room.items.isEmpty { empty } else { talk(proxy) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                VStack(spacing: 0) {
                    if case .broken = room.phase, let time = room.readAt { StaleNote(time: time) }
                    if room.notSaved { NotSavedNote() }
                    if voice.reading != nil { ReadingNote(stop: voice.stop) }
                    if room.gate == .open, !room.files.isEmpty {
                        FileTray(files: room.files, limits: room.limits, canRetry: room.canRetry, retry: { id in Task { await room.retry(id) } },
                                 remove: { id in Task { await room.detach(id) } })
                    }
                    TalkField(draft: $room.draft, gate: room.gate, ready: room.canSend, focus: $writing, takesFiles: room.limits != nil,
                              places: room.placesLeft, hasFiles: !room.files.isEmpty, choosePhotos: { choosesPhotos = true },
                              chooseFiles: { choosesFiles = true }) {
                        following = true
                        Task { await room.send() }
                    }
                }
            }
        }
        .background(Theme.background.ignoresSafeArea())
        .modifier(FilePicking(photos: $choosesPhotos, documents: $choosesFiles, places: room.placesLeft) { data, name, isPhoto in
            await room.attach(data, name: name, isPhoto: isPhoto)
        })
        .sensoryFeedback(.success, trigger: room.fate) { $0 != .sent && $1 == .sent }
        .sensoryFeedback(.error, trigger: room.fate) { _, now in if case .failed = now { return true } else { return false } }
        .sounds(room.fate)
        .sounds(stopping.phase)
        .onChange(of: reach?.turn, initial: true) { _, turn in stopping.show(turn) }
        .onChange(of: Her(reach: reach, state: pane?.state), initial: true) { _, her in room.update(reach: her.reach, state: her.state) }
        .onChange(of: Asked(question: asked, isCertain: room.phase == .ready), initial: true) { _, now in
            answering.show(now.question, of: agent, isCertain: now.isCertain)
        }
        .onChange(of: front) { _, now in
            markSeen()
            if !now { voice.stop() }
        }
        .onChange(of: scene) { _, now in
            guard now != .active else { return }
            room.save()
            voice.stop() // nobody hears her words behind the closed door of the app
        }
        .alert("This phone has no voice of its own for this language.", isPresented: $voice.hasNoVoice) {
            Button("OK") {}
        } message: { Text("You can add one in the settings of the phone.") }
        .onDisappear {
            room.save()
            voice.stop()
        }
        .task(id: scene == .active) {
            guard scene == .active else { return }
            while !Task.isCancelled {
                await room.look()
                try? await Task.sleep(for: Self.pause)
            }
        }
    }

    // MARK: the talk

    private func talk(_ proxy: ScrollViewProxy) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                if room.more { older(proxy) }
                ForEach(rows) { row in
                    if let time = row.time { TimeMark(date: time) }
                    if row.isFirstUnread { UnreadMark().id(Place.unread) }
                    TalkRow(item: row.item)
                        .id(row.id)
                        .onAppear { sight.ids.insert(row.id); markSeen() }
                        .onDisappear { sight.ids.remove(row.id); markSeen() }
                    if row.id == newest, case .text(let text, _) = row.item.body {
                        AnswerButtons(text: text, isReading: voice.reading == row.id) {
                            if voice.reading == row.id { voice.stop() } else { voice.read(text, of: row.id) }
                        }
                        .padding(.top, -14)
                    }
                }
                if let activity = room.activity {
                    NowLine(activity: activity, stopping: stopping, stop: { Task { await stopping.stop(agent, from: source) } }, openTerminal: openTerminal)
                        .transition(.opacity)
                }
                if let message = room.outgoing, let fate = room.fate {
                    OutgoingWords(text: message.text, files: message.files ?? [], fate: fate, takeBack: room.takeBack, openTerminal: openTerminal)
                }
                if room.gate == .question {
                    if let question = onCard {
                        QuestionCard(question: question, answering: answering, answer: { choice in
                            Task { await answering.answer(choice.n, to: question.hash, from: source) }
                        }, openTerminal: openTerminal)
                    } else {
                        WaitingCard(question: reach?.question, screen: reach?.screen ?? [], openTerminal: openTerminal)
                    }
                }
                Color.clear.frame(height: 1).id(Place.end)
                    .onAppear { following = true }
                    .onDisappear { following = false }
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
        }
        .defaultScrollAnchor(.bottom)
        .scrollDismissesKeyboard(.interactively)
        .task {
            // Once: to the first thing I have not read, else the end. Only then does an item on the screen count as read.
            if room.firstUnread != nil { proxy.scrollTo(Place.unread, anchor: .top) }
            try? await Task.sleep(for: .milliseconds(350))
            placed = true
            markSeen()
        }
        .onChange(of: room.items.last?.id) { _, _ in follow(proxy) }
        .onChange(of: room.outgoing?.id) { _, now in if now != nil { move(proxy) } }
        .onChange(of: room.gate) { _, _ in follow(proxy) }
        .onChange(of: room.activity == nil) { _, _ in follow(proxy) }
        .onChange(of: writing) { _, now in
            guard now, following else { return }
            Task { // the keyboard has to be there first
                try? await Task.sleep(for: .milliseconds(300))
                move(proxy)
            }
        }
        .overlay(alignment: .bottom) {
            if !following, placed {
                Button { move(proxy) } label: {
                    Label("Latest", systemImage: "arrow.down")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.background)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(Theme.textPrimary, in: Capsule())
                        .shadow(color: .black.opacity(0.25), radius: 10, y: 4)
                }
                .buttonStyle(.plain)
                .padding(.bottom, 12)
                .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(reduceMotion ? nil : Theme.arrive, value: following)
    }

    private func older(_ proxy: ScrollViewProxy) -> some View {
        Button {
            let first = room.items.first?.id
            Task {
                await room.readOlder()
                proxy.scrollTo(first, anchor: .top)
            }
        } label: {
            Text("Earlier in this talk")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.color(.honey))
                .frame(maxWidth: .infinity, minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func follow(_ proxy: ScrollViewProxy) {
        if following, placed { move(proxy) }
    }

    private func move(_ proxy: ScrollViewProxy) {
        withAnimation(reduceMotion ? nil : Theme.arrive) { proxy.scrollTo(Place.end, anchor: .bottom) }
    }

    private func markSeen() {
        guard placed, front, let last = room.items.last(where: { sight.ids.contains($0.id) }) else { return }
        room.seen(last.id)
    }

    private struct Row: Identifiable {
        let item: TalkItem
        let time: Date?
        let isFirstUnread: Bool
        var id: String { item.id }
    }

    /// Her question while it is certain that it stands there now. An old one may be read, and not answered.
    private var asked: Question? { room.phase == .ready && room.gate == .question ? reach?.question : nil }

    /// The question whose card stands there: the certain one, or the one that was answered when the line broke.
    private var onCard: Question? { asked ?? answering.underway }

    /// Her last words: the ones to hear or to copy.
    private var newest: String? {
        room.items.last { if $0.who == .agent, case .text = $0.body { true } else { false } }?.id
    }

    /// A time stands where the talk begins and after a quarter of an hour of silence.
    private var rows: [Row] {
        var before: Date?
        return room.items.map { item in
            defer { before = item.at }
            let quiet = before.map { item.at.timeIntervalSince($0) > 900 } ?? true
            return Row(item: item, time: quiet ? item.at : nil, isFirstUnread: item.id == room.firstUnread)
        }
    }

    // MARK: nothing to show

    @ViewBuilder private var empty: some View {
        switch room.phase {
        case .loading:
            ProgressView("Reading the talk").foregroundStyle(Theme.textSecondary)
        case .ready:
            ContentUnavailableView("Nothing said yet", systemImage: "text.bubble", description: Text("Write the first words."))
        case .noTalk:
            notice(Text("No record of this talk"), Text("Her terminal shows everything."), symbol: "text.bubble")
        case .broken:
            notice(Text("The computer does not answer"), Text("The app keeps trying."), symbol: "wifi.exclamationmark")
        }
    }

    private func notice(_ title: Text, _ detail: Text, symbol: String) -> some View {
        ContentUnavailableView {
            Label { title } icon: { Image(systemName: symbol) }
        } description: {
            detail
        } actions: {
            if room.gate == .question || room.phase == .noTalk {
                Button("Open the terminal", action: openTerminal).buttonStyle(HoneyButtonStyle()).frame(maxWidth: 280)
            }
        }
    }
}

private struct TalkRow: View {
    let item: TalkItem

    var body: some View {
        switch item.body {
        case .text(let text, let cut):
            VStack(alignment: .leading, spacing: 6) {
                if item.who == .me { MyWords(text: text) } else { TalkBlocks(text) }
                if !item.files.isEmpty { SentFiles(files: item.files.map { .init(name: $0.name, kind: $0.kind) }) }
                if cut { small(Text("The rest is too long for the phone. It is on the computer.")) }
            }
        case .work(let work):
            WorkLine(work: work)
        case .other:
            small(Text("Something this app cannot show"))
        }
    }

    private func small(_ words: Text) -> some View {
        words.font(.footnote).foregroundStyle(Theme.textSecondary).fixedSize(horizontal: false, vertical: true)
    }
}

/// What is on the screen is old, and it says how old.
private struct StaleNote: View {
    let time: Date

    var body: some View {
        Label("The computer does not answer. As of \(time.momentText(.shortened)).", systemImage: "wifi.exclamationmark")
            .modifier(SmallNote())
    }
}

private struct NotSavedNote: View {
    var body: some View {
        Label("Your text could not be saved. It is only on this screen.", systemImage: "exclamationmark.triangle.fill").modifier(SmallNote())
    }
}

private struct SmallNote: ViewModifier {
    func body(content: Content) -> some View {
        content
            .font(.footnote.weight(.medium))
            .foregroundStyle(Theme.textPrimary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 18)
            .padding(.vertical, 9)
            .background(Theme.accent.opacity(0.18))
            .background(Theme.background)
    }
}
