import KovanKit
import SwiftUI

/// What the agents did since the person looked last: one row for each, the latest first. A tap opens her page while she
/// is there. It tells how often and when, and never what: that stands in the talk.
struct HappenedView: View {
    @EnvironmentObject private var model: AppModel
    @StateObject private var room: HappenedRoom
    @Environment(\.scenePhase) private var phase

    init(source: any AgentSource) { _room = StateObject(wrappedValue: HappenedRoom(source) { !DoorWindow.shared.isClosed }) }

    var body: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            switch room.phase {
            case .starting: ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            case .oldHost:
                Section {
                    Said(title: Text("What happened"), text: Text("The kovan-app on the computer is older than this page. Update it there."), character: .queenAsleep)
                }
                .waxRows()
            case .live, .old: if let told = room.reading?.happened { content(told) }
            }
        }
        .hiveGround()
        .navigationTitle(String(localized: "What happened"))
        .modifier(WholeTitle())
        .refreshable { await room.refresh() }
        .task(id: phase) {
            // As on the page of the tasks: it never opens on nothing.
            if room.phase == .starting { await room.refresh() }
            while phase == .active, !Task.isCancelled {
                await room.refresh()
                try? await Task.sleep(for: AppModel.interval)
            }
        }
        // Whoever leaves the page or the app has seen what stood there. A page of a computer that was just taken off
        // closes too, and leaves nothing behind.
        .onDisappear(perform: seen)
        // At the first step out, while the door is still open: in the background it has closed already.
        .onChange(of: phase) { old, _ in if old == .active { seen() } }
    }

    private func seen() { if model.computer == room.computer { room.hasBeenSeen() } }

    @ViewBuilder private func content(_ told: Happened) -> some View {
        if !told.isComplete {
            Section {
                Label("The computer did not look the whole time. Something may be missing.", systemImage: "exclamationmark.triangle")
                    .font(.subheadline).foregroundStyle(Theme.warning)
            }
            .waxRows()
        }
        Section {
            if told.rows.isEmpty {
                Said(title: Text("Nothing has happened since then."), text: Text("Only Claude Code tells this so far."), character: .queen)
            }
            ForEach(told.rows) { row in
                if let target = model.target(of: row.agent) {
                    NavigationLink { AgentPage(target: target) } label: { HappenedRow(row: row, name: target.title) }
                } else {
                    HappenedRow(row: row, name: row.name)
                }
            }
        } header: { head } footer: { Quiet {
            VStack(alignment: .leading, spacing: 6) {
                if told.hasMore { Text("Older ones are left out.") }
                if !told.rows.isEmpty {
                    Text("The end of a turn does not say that the work is good or complete.")
                    Text("Only Claude Code tells this so far.")
                }
            }
        } }
        .waxRows()
    }

    @ViewBuilder private var head: some View {
        VStack(alignment: .leading, spacing: 2) {
            switch room.span {
            case .sinceLook(let date):
                Text("Since you last looked").font(.system(.headline, design: .rounded)).foregroundStyle(Theme.textPrimary)
                Text(verbatim: date.momentText(.shortened)).font(.subheadline).foregroundStyle(Theme.textSecondary)
            case .lastDay: Text("The last 24 hours").font(.system(.headline, design: .rounded)).foregroundStyle(Theme.textPrimary)
            case .from(let date):
                Text("From: \(date.momentText(.shortened))", comment: "Head of a list: the moment from which on it tells")
                    .font(.system(.headline, design: .rounded)).foregroundStyle(Theme.textPrimary)
            case nil: EmptyView()
            }
        }
    }
}

/// One agent: her bee, her name, and a line for each kind of thing that she did.
struct HappenedRow: View {
    let row: Happened.Row
    let name: String
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        (textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))) {
            CellBee(look: look, kind: WorkerKind(for: name))
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: name).font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary).lineLimit(textSize.isAccessibilitySize ? 3 : 1)
                Group {
                    if row.finished > 0 { line(finished, "checkmark.circle", .leaf) }
                    if row.asked > 0 { line(asked, "questionmark.bubble", nil) }
                    if let began = row.began { line(Text("Began: \(began.momentText(.shortened))", comment: "When an agent began"), "play.circle", nil) }
                    if let ended = row.ended { line(Text("Closed: \(ended.momentText(.shortened))", comment: "When an agent was gone"), "xmark.circle", nil) }
                }
                .font(.subheadline)
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }

    private var finished: Text {
        let last = row.lastFinished?.momentText(.shortened) ?? "–"
        return row.finished == 1 ? Text("Her turn ended once: \(last)", comment: "The argument is a time") : Text("Her turn ended \(row.finished) times. Last: \(last)", comment: "The second argument is a time")
    }

    private var asked: Text {
        let last = row.lastAsked?.momentText(.shortened) ?? "–"
        return row.asked == 1 ? Text("She asked once: \(last)", comment: "The argument is a time") : Text("She asked \(row.asked) times. Last: \(last)", comment: "The second argument is a time")
    }

    private func line(_ text: Text, _ symbol: String, _ tone: PaneLook.Tone?) -> some View {
        Label { text.foregroundStyle(Theme.textSecondary) } icon: {
            Image(systemName: symbol).foregroundStyle(tone.map(Theme.color) ?? Theme.textSecondary).accessibilityHidden(true)
        }
    }

    /// Home with honey, resting, or gone. Never the colour of a call: a question of this list may have been answered long ago.
    private var look: PaneLook {
        PaneLook(state: row.ended != nil ? .down : row.finished > 0 ? .done : .idle, attention: false)
    }
}
