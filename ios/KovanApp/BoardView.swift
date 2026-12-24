import KovanKit
import SwiftUI

/// The way to the two lists that the owner names for this phone. It stands there only when there is one: every other phone hears
/// from the computer what an older one says, and sees nothing.
struct BoardLink: View {
    @ObservedObject var room: BoardRoom
    /// The page is open. When the owner takes the list away meanwhile, the row stays, or it would take the page with it before the page
    /// has said so.
    @State private var isOpen = false

    var body: some View {
        if room.isThere || isOpen {
            NavigationLink { BoardView(room: room).heardOpening().onAppear { isOpen = true }.onDisappear { isOpen = false } } label: {
                Label("The agents' board", systemImage: "list.bullet.clipboard")
                    .font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary).frame(minHeight: 44)
            }
        }
    }
}

/// Asks whether there is a board, for as long as nobody knows: behind the closed door nothing is asked, and a line can break. It hangs on
/// a row that is always there, since a row that only asks would stand as an empty strip in the list.
struct AsksForBoard: ViewModifier {
    @ObservedObject var room: BoardRoom
    /// Another number: the person has pulled the list, and wants to know anew.
    let wish: Int
    @Environment(\.scenePhase) private var phase

    func body(content: Content) -> some View {
        content.task(id: "\(phase) \(wish)") {
            while phase == .active, !Task.isCancelled {
                await room.refresh()
                if room.isKnown { return }
                try? await Task.sleep(for: AppModel.interval)
            }
        }
    }
}

/// "What happened", and below it the board when there is one.
struct LooksBack: View {
    let source: any AgentSource
    let wish: Int
    @StateObject private var room: BoardRoom

    init(source: any AgentSource, wish: Int) {
        (self.source, self.wish) = (source, wish)
        _room = StateObject(wrappedValue: BoardRoom(source) { !DoorWindow.shared.isClosed })
    }

    var body: some View {
        Section {
            NavigationLink { HappenedView(source: source).heardOpening() } label: {
                Label("What happened", systemImage: "clock.arrow.circlepath")
                    .font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary).frame(minHeight: 44)
            }
            .modifier(AsksForBoard(room: room, wish: wish))
            BoardLink(room: room)
        }
    }
}

/// What the agents have to do and what they write to each other, as a program of the person's own puts it down. Reading only.
struct BoardView: View {
    private enum Side { case tasks, messages }

    @ObservedObject var room: BoardRoom
    @State private var side: Side?
    @State private var open: Set<String> = []
    @Environment(\.scenePhase) private var phase

    private var hasBoth: Bool { room.boardPhase != .none && room.feedPhase != .none }
    private var shown: Side { hasBoth ? side ?? .tasks : room.boardPhase == .none ? .messages : .tasks }

    var body: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            if hasBoth {
                Section {
                    Picker("View", selection: Binding { shown } set: { side = $0 }) {
                        Text("Tasks").tag(Side.tasks)
                        Text("Messages", comment: "Side of the agents' board: what they write to each other").tag(Side.messages)
                    }
                    .pickerStyle(.segmented)
                }
                .listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            }
            switch shown {
            case .tasks: tasks
            case .messages: messages
            }
        }
        .hiveGround()
        .navigationTitle(String(localized: "The agents' board"))
        .modifier(WholeTitle())
        .refreshable { await room.refresh() }
        .task(id: phase) {
            while phase == .active, !Task.isCancelled {
                await room.refresh()
                try? await Task.sleep(for: AppModel.interval)
            }
        }
    }

    // MARK: Tasks

    @ViewBuilder private var tasks: some View {
        if room.boardPhase == .none || room.boardPhase == .unreadable {
            unreadable(room.boardPhase)
        } else if let board = room.board {
            if board.rows.isEmpty { Section { Said(title: Text("Nothing stands on the board."), text: Text(verbatim: board.name), character: .queen) }.waxRows() }
            ForEach(board.groups, id: \.state) { group in
                Section { ForEach(group.rows) { BoardRow(row: $0) } } header: {
                    Self.head(group.state).font(.system(.headline, design: .rounded)).foregroundStyle(Theme.color(Self.tone(group.state)))
                }
                .waxRows()
            }
            Section {} footer: { Quiet {
                VStack(alignment: .leading, spacing: 6) {
                    if board.hasMore { Text("Older ones are left out.") }
                    if board.leftOut > 0 { Text("Not shown here: \(board.leftOut)", comment: "How many rows of a list the computer keeps to itself or cannot read") }
                    Text("“\(board.name)”, written \(board.written.momentText(.shortened))", comment: "Under a list: its name, and when it was written at the computer")
                    Text("A program of your own writes this list. Nothing can be changed here.")
                }
            } }
        } else { waits }
    }

    static func head(_ state: Board.State) -> Text {
        switch state {
        case .working: Text("At work", comment: "Head over the tasks an agent works on")
        case .checking: Text("Being checked", comment: "Head over the tasks that somebody looks over")
        case .waiting: Text("Next in line", comment: "Head over the tasks that no agent has begun")
        case .done: Text("Finished", comment: "Head over the tasks that are over")
        case .other: Text("In another state", comment: "Head over tasks with a state that this app does not know")
        }
    }

    static func tone(_ state: Board.State) -> PaneLook.Tone {
        switch state {
        case .working, .checking: .honey   // coral is the colour of a call, and nobody waits for the person here
        case .done: .leaf
        case .waiting, .other: .wax
        }
    }

    // MARK: Messages

    @ViewBuilder private var messages: some View {
        if room.feedPhase == .none || room.feedPhase == .unreadable {
            unreadable(room.feedPhase)
        } else if room.messages.isEmpty, room.feedPhase == .starting || room.feedPhase == .old {
            waits
        } else {
            if room.hasGap {
                Section {
                    Label("The list was begun anew. Something may be missing.", systemImage: "exclamationmark.triangle").font(.subheadline).foregroundStyle(Theme.warning)
                }
                .waxRows()
            }
            Section {
                if room.messages.isEmpty { Said(title: Text("Nobody has written anything."), text: Text("New messages come here by themselves."), character: .queen) }
                // The newest on top, as everywhere in the app.
                ForEach(room.messages.reversed()) { one in
                    MessageRow(message: one, answered: room.answered(by: one), isOpen: open.contains(one.id)) { open.formSymmetricDifference([one.id]) }
                }
                if room.hasEarlier {
                    Button { Task { await room.readEarlier() } } label: { Text("Earlier ones", comment: "Button under a list of messages").frame(maxWidth: .infinity, minHeight: 44) }
                }
            } footer: { Quiet {
                VStack(alignment: .leading, spacing: 6) {
                    if room.leftOut > 0 { Text("Not shown here: \(room.leftOut)", comment: "How many rows of a list the computer keeps to itself or cannot read") }
                    Text("The seal means: the program that writes this list has checked who sent the message. KOVAN has not.")
                    Text("Nothing can be written from here.")
                }
            } }
            .waxRows()
        }
    }

    // MARK: Neither

    private var waits: some View { ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear) }

    private func unreadable(_ phase: BoardRoom.Phase) -> some View {
        Section {
            if phase == .none {
                Said(title: Text("This list is not here any more."), text: Text("The computer does not show it to this phone."), character: .queenAsleep)
            } else {
                Said(title: Text("The computer cannot read this list."), text: Text("At the computer, `kovan-app board` says why."), character: .queenAsleep)
            }
        }
        .waxRows()
    }
}

/// One task of the owner's list.
struct BoardRow: View {
    let row: Board.Row

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(verbatim: row.isCut ? row.title + " …" : row.title).font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary)
            Text(verbatim: "\(row.owner) · \(row.changed.momentText(.shortened))").font(.subheadline).foregroundStyle(Theme.textSecondary)
            if let checker = row.checker {
                Label { Text("Looked over by \(checker)", comment: "The argument is the name of whoever checks a task") } icon: { Image(systemName: "eye").accessibilityHidden(true) }
                    .font(.subheadline).foregroundStyle(Theme.textSecondary)
            }
            LookAlikeNotes(look: row.lookAlikes).foregroundStyle(Theme.warning)
        }
        .padding(.vertical, 4)
        .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
        .accessibilityElement(children: .combine)
    }
}

/// One message. The text is shown as it is: no link in it opens.
struct MessageRow: View {
    let message: Feed.Message
    let answered: Feed.Message?
    let isOpen: Bool
    let turn: () -> Void

    static let short = 6
    private var isLong: Bool { message.text.count > 280 || message.text.split(separator: "\n", omittingEmptySubsequences: false).count > Self.short }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text("\(message.from) to \(message.to)", comment: "Head of a message: who wrote it, and to whom")
                        .font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary)
                    if message.isChecked { Image(systemName: "checkmark.seal.fill").foregroundStyle(Theme.color(.leaf)).accessibilityLabel(Text("Sender checked")) }
                }
                Text(verbatim: message.sent.momentText(.shortened)).font(.footnote).foregroundStyle(Theme.textSecondary)
                if let answered {
                    Text("Answers: \(String(answered.text.prefix(80)))", comment: "The argument is the beginning of the message that this one answers")
                        .font(.footnote).foregroundStyle(Theme.textSecondary).lineLimit(2)
                }
                Text(verbatim: message.isCut ? message.text + " …" : message.text).font(.subheadline).foregroundStyle(Theme.textPrimary).lineLimit(isLong && !isOpen ? Self.short : nil)
                if !message.isChecked {
                    note(Text("Nobody has checked who sent this."), "questionmark.circle")
                }
                if message.reaches == false { note(Text("This message woke nobody."), "bell.slash") }
                LookAlikeNotes(look: message.lookAlikes).foregroundStyle(Theme.warning)
            }
            .accessibilityElement(children: .combine)
            if isLong {
                Button(action: turn) {
                    (isOpen ? Text("Show less", comment: "Button under a long message") : Text("Show all of it", comment: "Button under a long message"))
                        .font(.subheadline.weight(.semibold)).frame(minHeight: 44).contentShape(Rectangle())
                }
                .buttonStyle(.plain).foregroundStyle(Theme.color(.honey))
            }
        }
        .padding(.vertical, 4)
        .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
    }

    private func note(_ text: Text, _ symbol: String) -> some View {
        Label { text } icon: { Image(systemName: symbol).accessibilityHidden(true) }.font(.footnote).foregroundStyle(Theme.textSecondary)
    }
}
