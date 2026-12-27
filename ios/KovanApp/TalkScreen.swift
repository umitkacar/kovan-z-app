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
    /// When the reading behind `reach` left the phone.
    let left: Date
    /// The person has come for her question.
    let atQuestion: Bool
    let source: any AgentSource
    /// False while her terminal covers the talk: a waiting message still goes, but nothing counts as read.
    var front = true
    /// A sheet of her page lies over the talk.
    let isUnderWindow: Bool
    /// For a question that only the terminal can answer.
    let openTerminal: () -> Void

    @StateObject private var room: TalkRoom
    @StateObject private var voice = TalkVoice()
    @StateObject private var ear = TalkEar()
    /// Her question, answered here. The one of the hive follows the queen, who may bring another agent.
    @StateObject private var answering = Answering()
    @StateObject private var stopping = Stopping()
    @StateObject private var shelf = GivenShelf()
    @EnvironmentObject private var model: AppModel
    @Environment(\.scenePhase) private var scene
    @Environment(\.verticalSizeClass) private var height
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var writing: Bool
    @State private var choosesPhotos = false
    @State private var choosesFiles = false
    @State private var commands: [HerCommand] = []
    @State private var showsCommands = false
    /// The person reads the end. New words then come into view by themselves; else a button leads there.
    @State private var following = true
    /// A talk opens with one page and is drawn whole. Only reading on backwards changes that; a row that comes by itself never does:
    /// another kind of list is another view, and whoever had scrolled up would stand at the end.
    @State private var isLazy = false
    @Environment(\.dynamicTypeSize) private var textSize
    @State private var placed = false
    /// The person has come to the card, and what is new stands above it unread until its first line has been on the glass.
    @State private var passedOver = false
    @State private var sight = Sight()

    /// The items on the screen now. Not a state of the view: nothing is drawn from it.
    private final class Sight { var ids: Set<String> = [] }

    private enum Place: Hashable { case unread, end, card }

    private struct Her: Equatable {
        let reach: AgentReach?
        let state: PaneState?
    }

    private struct Seen: Equatable { let turn: String?, asked: Date }
    private struct Asked: Equatable {
        let question: Question?
        let isCertain: Bool
        let left: Date
    }

    static let pause: Duration = .seconds(2)

    init(agent: AgentID, name: String, pane: Pane?, reach: AgentReach?, left: Date, source: any AgentSource, atQuestion: Bool = false, front: Bool = true, isUnderWindow: Bool = false,
         openTerminal: @escaping () -> Void) {
        self.agent = agent
        self.name = name
        self.pane = pane
        self.reach = reach
        self.left = left
        self.source = source
        self.atQuestion = atQuestion
        self.front = front
        self.isUnderWindow = isUnderWindow
        self.openTerminal = openTerminal
        _room = StateObject(wrappedValue: .of(agent, source: source, memory: source.memory) { time in
            // The agent reads it, and only when she has said something that the person had not seen.
            String(localized: "[Written at \(time.timeText(.shortened)), before your last words]", comment: "For the agent: put before my message when she has spoken since. Keep the square brackets")
        })
    }

    var body: some View {
        ScrollViewReader { proxy in
            Group {
                if room.isBlank { empty } else { talk(proxy) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                VStack(spacing: 0) {
                    if case .broken = room.phase, !room.isBlank { StaleNote(time: room.readAt) }
                    if room.notSaved { NotSavedNote() }
                    if voice.reading != nil { ReadingNote(stop: voice.stop) }
                    if ear.phase == .listening { ListeningNote() }
                    if room.gate == .open, !room.files.isEmpty {
                        FileTray(files: room.files, limits: room.limits, canRetry: room.canRetry, retry: { id in Task { await room.retry(id) } },
                                 remove: { id in Task { await room.detach(id) } })
                    }
                    if room.gate == .open, room.mayBeRead {
                        Label("The agent may have read these words already.", systemImage: "questionmark.circle").modifier(SmallNote())
                    }
                    if room.gate == .open, let most = room.tooManyFor {
                        Label("Too many files: at most \(most) can go at once. Remove some.", systemImage: "exclamationmark.triangle.fill").modifier(SmallNote())
                    }
                    // Somebody writes on a low glass: the field and the talk have it alone.
                    if let round = model.round, round.here.agent == agent, !(height == .compact && writing) {
                        RoundRow(round: round, isInDoubt: isInDoubt, isAnswered: isAnswered, hasWritten: room.hasWritten, hasWords: !room.notSaved && (!room.draft.isEmpty || !room.files.isEmpty))
                    }
                    let hints = room.gate == .open ? HerCommands.beginning(with: room.draft, in: commands) : []
                    if !hints.isEmpty { CommandHints(commands: hints, choose: write) }
                    TalkField(draft: $room.draft, gate: room.gate, ready: room.canSend, focus: $writing, takesFiles: room.limits != nil,
                              places: room.placesLeft, hasFiles: !room.files.isEmpty, choosePhotos: { choosesPhotos = true },
                              chooseFiles: { choosesFiles = true }, ear: ear.phase, speak: speak,
                              openCommands: commands.isEmpty ? nil : openCommands) {
                        ear.stop()
                        following = true
                        Lasting.run { await room.send() }
                    }
                }
            }
        }
        .background(Theme.background.ignoresSafeArea())
        .navigationDestination(item: .init(get: { shelf.shown }, set: { if $0 == nil { shelf.close() } })) { GivenPage(shown: $0) }
        .modifier(FilePicking(photos: $choosesPhotos, documents: $choosesFiles, places: room.placesLeft, expect: room.expect) { data, id, isPhoto in
            await room.attach(data, as: id, isPhoto: isPhoto)
        })
        .sensoryFeedback(.success, trigger: room.fate) { $0 != .sent && $1 == .sent }
        .sensoryFeedback(.error, trigger: room.fate) { _, now in if case .failed = now { return true } else { return false } }
        .sounds(room.fate)
        .sounds(room.arrival)
        .onChange(of: room.arrival) { _, now in
            switch now?.what {
            case .atHer: Aloud.say(TalkRoom.Fate.sent.words)
            case .atTheComputer: Aloud.say(String(localized: "On your computer. Not sent to the agent yet."))
            case nil: break
            }
        }
        .sounds(stopping.phase)
        // Where it makes a sound, it says what as well.
        .onChange(of: room.fate) { _, now in
            switch now {
            case .failed, .uncertain: if let now { Aloud.say(now.words) }
            default: break
            }
        }
        .onChange(of: stopping.phase) { _, now in if now == .stopped { Aloud.say(String(localized: "Stopped.")) } }
        .onChange(of: Seen(turn: reach?.turn, asked: left), initial: true) { _, now in stopping.show(now.turn, asked: now.asked) }
        .onChange(of: Her(reach: reach, state: pane?.state), initial: true) { _, her in room.update(reach: her.reach, state: her.state) }
        .onChange(of: Asked(question: asked, isCertain: room.phase == .ready, left: left), initial: true) { _, now in
            answering.show(now.question, of: agent, isCertain: now.isCertain, stillWaits: room.gate == .question, asked: now.left)
        }
        .onChange(of: front) { _, now in
            markSeen()
            if !now {
                voice.stop()
                ear.stop()
                shelf.leave()
            }
        }
        .onChange(of: room.draft) { _, now in
            if now != ear.draft { ear.stop() } // the person writes: their hand comes first
        }
        .onChange(of: room.gate) { _, now in
            if now != .open { ear.stop() }
        }
        .onChange(of: scene) { _, now in
            guard now != .active else { return }
            room.save()
            voice.stop() // nobody hears her words behind the closed door of the app
            // The question of the phone, whether the app may listen, takes the front for a moment too.
            if now == .background || ear.phase != .asking { ear.stop() }
        }
        .alert("This phone has no voice of its own for this language.", isPresented: $voice.hasNoVoice) {
            Button("OK") {}
        } message: { Text("You can add one in the settings of the phone.") }
        .modifier(EarTrouble(trouble: $ear.trouble))
        .sheet(isPresented: $showsCommands) { CommandsPage(commands: commands, choose: write) }
        // An agent who has just begun knows her commands only behind her first turn, so an empty list is asked for again with each word.
        .task(id: room.gate == .open ? room.entries.count : nil) { if room.gate == .open, commands.isEmpty { await readCommands() } }
        .onDisappear {
            room.save()
            voice.stop()
            ear.stop()
            if shelf.shown == nil { shelf.leave() } // else it is her file that has come over the talk
        }
        .task(id: scene == .active) {
            guard scene == .active else { return }
            while !Task.isCancelled {
                await room.look()
                try? await Task.sleep(for: Self.pause)
            }
        }
    }

    /// What is known stands there at once, and what somebody has written meanwhile comes to it.
    private func openCommands() {
        showsCommands = true
        Task { await readCommands() }
    }

    private func readCommands() async {
        if let all = try? await source.commands(of: agent), all != commands { commands = all }
    }

    /// Into the field, and never further.
    private func write(_ command: HerCommand) {
        room.draft = command.draft
        writing = true
    }

    private func speak() {
        guard ear.phase == .off else { return ear.finish() }
        voice.stop()
        ear.start(after: room.draft) { room.draft = $0 }
    }

    // MARK: the talk

    /// Measured with answers of 24 points each, a release build in a window of a Mac: 30 rows stand there after 1.1 s, 60 after 2.2 s
    /// and 120 after 4.5 s. A first page has 30.
    private static let drawnWhole = 60

    private func talk(_ proxy: ScrollViewProxy) -> some View {
        ScrollView {
            Group {
                // A lazy list only guesses how high the rows are that it has not drawn. Where they were higher, the way to the end
                // led beyond it, and a talk with a question stood empty. So it is lazy only where drawing all would be slow.
                if !isLazy {
                    VStack(alignment: .leading, spacing: 18) { lines(proxy) }
                } else {
                    LazyVStack(alignment: .leading, spacing: 18) { lines(proxy) }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
        }
        .defaultScrollAnchor(.bottom)
        .scrollDismissesKeyboard(.interactively)
        .task {
            // Once: to the first thing I have not read, else the end. Only then does an item on the screen count as read.
            // Whoever comes for her question lands at its card.
            if atQuestion, asked != nil {
                passedOver = room.firstUnread != nil
                // A long command is higher than the glass in any letters, and its end is no beginning.
                proxy.scrollTo(Place.card, anchor: .top)
            } else if room.firstUnread != nil { proxy.scrollTo(Place.unread, anchor: .top) }
            try? await Task.sleep(for: .milliseconds(350))
            placed = true
            markSeen()
        }
        .onChange(of: room.items.last?.id) { _, _ in follow(proxy) }
        .onChange(of: room.given.last?.id) { _, _ in follow(proxy) }
        .onChange(of: room.outgoing?.id) { _, now in if now != nil { move(proxy) } }
        .onChange(of: room.held) { _, _ in follow(proxy) }
        .onChange(of: room.gate) { _, _ in follow(proxy) }
        .onChange(of: room.firstUnread) { _, _ in markSeen() }
        .onChange(of: room.activity == nil) { _, _ in follow(proxy) }
        .onChange(of: writing) { _, now in
            guard now, following else { return }
            Task { // the keyboard has to be there first
                try? await Task.sleep(for: .milliseconds(300))
                move(proxy)
            }
        }
        .overlay(alignment: .bottom) {
            // In the largest letters it would lie over the very words of the question.
            if !following, placed, !(textSize.isAccessibilitySize && onCard != nil) {
                LatestButton { move(proxy) }
                .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            }
        }
        .overlay(alignment: .top) {
            if passedOver, placed, room.firstUnread != nil {
                Button { withAnimation(reduceMotion ? nil : Theme.arrive) { proxy.scrollTo(Place.unread, anchor: .top) } } label: {
                    Label("New", systemImage: "arrow.up").font(.footnote.weight(.semibold)).foregroundStyle(Theme.color(.honey))
                        .padding(.horizontal, 16).frame(minHeight: 44)
                        .background(Theme.cellFill, in: Capsule())
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .padding(.top, 8)
                .accessibilityHint(Text("New from here"))
                .transition(.opacity)
            }
        }
        .animation(reduceMotion ? nil : Theme.arrive, value: passedOver)
        .animation(reduceMotion ? nil : Theme.arrive, value: following)
    }

    @ViewBuilder private func lines(_ proxy: ScrollViewProxy) -> some View {
        if room.more { older(proxy) }
        ForEach(rows) { row in
            if let time = row.time { TimeMark(date: time) }
            if row.isFirstUnread { UnreadMark().id(Place.unread) }
            switch row.entry {
            case .item(let item):
                TalkRow(item: item)
                    .id(row.id)
                    .inSight { isSeen in
                        if isSeen { sight.ids.insert(row.id) } else { sight.ids.remove(row.id) }
                        markSeen()
                    }
                if row.id == newest, case .text(let text, _) = item.body {
                    AnswerButtons(text: text, isReading: voice.reading == row.id) {
                        if voice.reading == row.id { return voice.stop() }
                        ear.stop() // first: an open microphone would hear her, and closing it later would take the sound away from her
                        voice.read(text, of: row.id)
                    }
                    .padding(.top, -14)
                }
            case .file(let file):
                GivenCard(file: file, isLoading: shelf.loading == file.id, trouble: shelf.trouble[file.id],
                          open: { Sounds.shared.touch(); shelf.tap(file, from: source) },
                          takeOut: { Task { if !(await room.takeOut(file)) { shelf.missed(file) } } })
                    .id(row.id)
            }
        }
        if let activity = room.activity {
            NowLine(activity: activity, stopping: stopping, stop: { Task { await stopping.stop(agent, from: source) } }, openTerminal: openTerminal)
                .transition(.opacity)
        }
        ForEach(room.held.filter { $0.removed == nil }) { message in
            HeldWords(message: message, isBehind: room.isBehindUncertain(message), isLater: room.isLater(message), isAsking: room.isAsking(message), goesLater: isCutOff && room.goesByItself(message),
                      noWord: room.noWord == message.id,
                      sendNow: room.canSendNow(message) ? { Lasting.run { await room.sendNow(message) } } : nil, whyNotNow: room.whyNotNow(message), couldNotGo: room.notNow == message.id,
                      takeBack: room.canTakeBack(message) ? { Lasting.run { await room.takeBack(message) } } : nil, openTerminal: openTerminal)
        }
        if let message = room.outgoing, let fate = room.fate {
            OutgoingWords(text: message.text, files: message.files ?? [], fate: fate, sendNow: room.canSendNow ? { Lasting.run { await room.sendNow() } } : nil, whyNotNow: room.whyNotNow, couldNotGo: room.notNow == message.id,
                          takeBack: { let asks = room.takeBack(); Lasting.run { await asks?.value } }, openTerminal: openTerminal)
        }
        if room.gate == .question {
            if let question = onCard {
                QuestionCard(agent: agent, question: question, isFront: front && !isUnderWindow && !showsCommands && !choosesPhotos && !choosesFiles, answering: answering, answer: { choice in
                    Task { await answering.answer(choice.n, to: question.hash, of: agent, from: source) }
                }, openTerminal: openTerminal, toHead: { word in if let word { proxy.scrollTo(word, anchor: .bottom) } else { proxy.scrollTo(Place.card, anchor: .top) } })
                .id(Place.card)
            } else {
                // For a moment only: then her own card stands here, and a quick finger would have been led to the terminal.
                WaitingCard(question: reach?.question, screen: reach?.screen ?? [], isReading: room.phase == .loading && reach?.question?.isAnswerable == true, openTerminal: openTerminal)
            }
        }
        Color.clear.frame(height: 1).id(Place.end)
            .inSight { following = $0 }
            .accessibilityHidden(true)
    }

    private func older(_ proxy: ScrollViewProxy) -> some View {
        Button {
            let first = room.items.first?.id
            Task {
                await room.readOlder()
                if room.items.count > Self.drawnWhole { isLazy = true }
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
        if passedOver {
            // Her talk can begin anew meanwhile, and then nothing of the old one is unread any more.
            if let first = room.firstUnread, !sight.ids.contains(first) { return }
            passedOver = false
        }
        guard placed, front, let last = room.items.last(where: { sight.ids.contains($0.id) }) else { return }
        room.seen(last.id)
    }

    private struct Row: Identifiable {
        let entry: TalkEntry
        let time: Date?
        let isFirstUnread: Bool
        var id: String { entry.id }
    }

    private var isCutOff: Bool { if case .broken = room.phase { return true } else { return false } }

    private var isAnswered: Bool { if case .sent = answering.phase { return true } else { return false } }

    /// An answer that may not have arrived, or a message that is not hers yet: nothing leads the person back to it from another page.
    private var isInDoubt: Bool {
        switch answering.phase {
        case .sending, .unsure: return true
        case .ready, .sent, .failed: break
        }
        if room.outgoing != nil, room.fate != .sent { return true }
        return room.held.contains { message in
            guard message.removed == nil else { return false }
            switch message.fate {
            case .asking, .known(.uncertain), .known(.back): return true
            case .known(.waits), .known(.sent): return false
            }
        }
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
        return room.entries.map { entry in
            defer { before = entry.at }
            let quiet = before.map { entry.at.timeIntervalSince($0) > 900 } ?? true
            return Row(entry: entry, time: quiet ? entry.at : nil, isFirstUnread: entry.id == room.firstUnread)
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
            notice(Text("No record of this talk"), Text("In her terminal you see what is on its screen now."), symbol: "text.bubble")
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
                if let written = item.written { small(Text("Written at \(written.momentText(.shortened))")).frame(maxWidth: .infinity, alignment: .trailing) }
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

/// What is on the screen is old, and it says how old. Nil: her talk was never read, and only my own words stand there.
private struct StaleNote: View {
    let time: Date?

    var body: some View {
        Label {
            if let time { Text("The computer does not answer. Last read: \(time.momentText(.shortened)).") } else { Text("The computer does not answer") }
        } icon: { Image(systemName: "wifi.exclamationmark") }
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

private extension View {
    /// Tells whether any part of it stands on the glass now. That it is drawn says nothing: all rows of a short talk are.
    func inSight(_ tell: @escaping (Bool) -> Void) -> some View {
        modifier(OnTheGlass(tell: tell) { place in
            guard let glass = place.bounds(of: .scrollView(axis: .vertical)) else { return false }
            return glass.intersects(CGRect(origin: .zero, size: place.size))
        })
    }
}
