import KovanKit
import SwiftUI

/// One field for the talk and the terminal of one agent. The computer hands over what it has, the search is made here,
/// and nothing of either is kept when the page closes: what a person looks for never leaves the phone.
struct SearchPage: View {
    let agent: AgentID
    let name: String
    let source: any AgentSource
    @State var side: AgentPage.Side

    private enum Phase: Equatable { case reading, there(OldLines), none, ended, broken }
    @State private var talk = Phase.reading
    @State private var terminal = Phase.reading
    /// Earlier messages are still on their way.
    @State private var goesOn = false
    @State var query = ""
    @State private var found: [AgentPage.Side: [OldLines.Place]] = [:]
    /// The place that the person opened out of the whole text.
    @State private var opened: OldLines.Place?
    @State private var tries = 0
    @FocusState private var typing: Bool
    @Environment(\.dismiss) private var dismiss
    @Environment(\.verticalSizeClass) private var height
    /// A phone on its side has some 200 points beside the keyboard. Bar, field, sides and notes left nothing of them for what was found.
    private var isLow: Bool { height == .compact }
    @Environment(\.scenePhase) private var scene

    /// So many messages at most. Each page of them is a question to the computer.
    private static let most = 1_000

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                head
                content.frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .foregroundStyle(Ink.text)
            .background(Ink.paper.ignoresSafeArea())
            .navigationTitle(String(localized: "Search"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
            .toolbarBackground(Ink.bar, for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbarColorScheme(.dark, for: .navigationBar)
            .toolbar(isLow ? .hidden : .automatic, for: .navigationBar)
        }
        .tint(Ink.cursor)
        .onAppear { typing = true }
        .task(id: tries) { await readTalk() }
        .task(id: tries) { await readTerminal() }
        .task(id: Wanted(query: wanted, talk: lines(.talk)?.lines.count, terminal: lines(.terminal)?.lines.count)) { await search() }
        .onChange(of: query) { opened = nil }
        .onChange(of: side) { opened = nil }
        // Behind a locked phone nothing of hers stays in the memory.
        .onChange(of: scene) { _, now in if now == .background { dismiss() } }
    }

    private struct Wanted: Equatable { let query: String, talk: Int?, terminal: Int? }
    private var wanted: String { query.trimmingCharacters(in: .whitespaces) }

    // MARK: reading and searching

    /// An older computer keeps the lines to itself, and the sample hive has only talks: then there is one side.
    private var hasTerminal: Bool { terminal != .none }

    private func lines(_ side: AgentPage.Side) -> OldLines? {
        if case .there(let old) = side == .talk ? talk : terminal { return old } else { return nil }
    }

    private func readTalk() async {
        talk = .reading
        defer { goesOn = false }
        do {
            let latest = try await source.talk(with: agent, .latest)
            show(latest.items, more: latest.more)
            guard latest.more else { return }
            goesOn = true
            // Once and not page by page: whoever reads already is moved one time at most.
            let all = try await source.everything(before: latest, with: agent, most: Self.most)
            if !Task.isCancelled { show(all.items, more: all.more) }
        } catch is TalkError {
            if lines(.talk) == nil { talk = Phase.none }
        } catch {
            if !Task.isCancelled, lines(.talk) == nil { talk = .broken } // what is there already stays
        }
    }

    private func show(_ items: [TalkItem], more: Bool) {
        let new = OldLines(talk: items, more: more) { item in
            (item.who == .me ? String(localized: "You", comment: "Over a message of the person, in a search") : name) + " · " + item.at.momentText(.shortened)
        }
        // Earlier messages stand before the first line, and every place moves down by them.
        if let old = lines(.talk) {
            let count = new.lines.count - old.lines.count
            found[.talk] = found[.talk]?.map { $0.moved(by: count) }
            if side == .talk { opened = opened?.moved(by: count) }
        }
        talk = .there(new)
    }

    private func readTerminal() async {
        terminal = .reading
        for attempt in 1...3 {
            do {
                terminal = try await source.oldLines(of: agent).map(Phase.there) ?? Phase.none
                if !hasTerminal { side = .talk }
                return
            } catch KovanError.server(409, _) {
                terminal = .ended // or another program is in her place: asking again would not bring her back
                return
            } catch KovanError.server(503, _) where attempt < 3 {
                try? await Task.sleep(for: .seconds(1))
            } catch {
                if !Task.isCancelled { terminal = .broken }
                return
            }
        }
    }

    private func search() async {
        // The letters come faster than anybody reads.
        try? await Task.sleep(for: .milliseconds(150))
        guard !Task.isCancelled else { return }
        let (query, one, other) = (wanted, lines(.talk), lines(.terminal))
        let now = await Task.detached { [AgentPage.Side.talk: one?.places(of: query) ?? [], .terminal: other?.places(of: query) ?? []] }.value
        if !Task.isCancelled { found = now }
    }

    private func count(_ side: AgentPage.Side) -> Int { found[side, default: []].reduce(0) { $0 + $1.found.count } }

    // MARK: the head

    private var head: some View {
        VStack(alignment: .leading, spacing: isLow ? 4 : 8) {
            HStack(spacing: 10) {
                field
                if isLow {
                    if hasTerminal { sides.frame(maxWidth: 260) }
                    Button("Close") { dismiss() }.frame(minHeight: 44)
                }
            }
            if hasTerminal, !isLow { sides }
            if opened != nil {
                Button { opened = nil } label: { Label("All places", systemImage: "chevron.backward").frame(minHeight: isLow ? 32 : 44) }
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Ink.cursor)
            } else if !isLow || !typing {
                notes
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, isLow ? 4 : 8)
        .background(Ink.bar)
    }

    private var field: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(Ink.text.opacity(0.7)).accessibilityHidden(true)
            TextField(text: $query, prompt: Text("Search").foregroundColor(Ink.text.opacity(0.6))) { Text("Search") }
                .accessibilityLabel(Text("Search"))
                .focused($typing)
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
                .submitLabel(.search)
            if !query.isEmpty {
                Button { query = "" } label: { Image(systemName: "xmark.circle.fill").dynamicTypeSize(...DynamicTypeSize.accessibility1).frame(width: 44, height: 44).contentShape(.rect) }
                    .foregroundStyle(Ink.text.opacity(0.7))
                    .accessibilityLabel("Clear the search")
            }
        }
        .padding(.leading, 12)
        .frame(minHeight: 44)
        .background(Ink.key, in: .rect(cornerRadius: 11))
    }

    private var sides: some View {
        Picker("View", selection: $side) {
            title(Text("Talk"), .talk).tag(AgentPage.Side.talk)
            title(Text("Terminal"), .terminal).tag(AgentPage.Side.terminal)
        }
        .pickerStyle(.segmented)
        .colorScheme(.dark)
    }

    private var notes: some View {
        VStack(alignment: .leading, spacing: 2) {
            if !wanted.isEmpty, lines(side) != nil { Text("\(count(side)) lines found") }
            if side == .talk, goesOn {
                Text("Reading earlier messages…")
            } else if lines(side)?.isWholeScreen == true {
                Text("This program keeps its older lines to itself. Look in the talk.")
            } else if lines(side)?.more == true {
                Text("Only the newest part is searched. The rest is on the computer.")
            }
            if lines(side)?.hasCutMessages == true { Text("Some long messages are searched only in their beginning.") }
        }
        .font(.footnote)
        .foregroundStyle(Ink.text.opacity(0.8))
        .fixedSize(horizontal: false, vertical: true)
    }

    private func title(_ word: Text, _ side: AgentPage.Side) -> Text {
        wanted.isEmpty || lines(side) == nil ? word : word + Text(verbatim: " · \(count(side))")
    }

    // MARK: the lines

    @ViewBuilder private var content: some View {
        switch side == .talk ? talk : terminal {
        case .reading: ProgressView("Reading the talk and the terminal").tint(Ink.cursor)
        case .there(let old): if opened != nil || wanted.isEmpty { whole(old) } else { results(old) }
        case .none: note(Text("There is no record of this talk."), "text.bubble")
        case .ended: note(Text("This agent has ended."), "moon.zzz")
        case .broken:
            VStack(spacing: 12) {
                note(Text("The computer does not answer"), "wifi.exclamationmark")
                Button { tries += 1 } label: { Text("Try again").fingertip() }.foregroundStyle(Ink.cursor)
            }
        }
    }

    private func note(_ words: Text, _ symbol: String) -> some View {
        Label { words } icon: { Image(systemName: symbol) }.font(.callout).padding(24)
    }

    private func results(_ old: OldLines) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                // On a low glass the head has no room for it beside the keyboard, and an empty list would look like a certain no.
                if isLow, typing, found[side, default: []].isEmpty { notes }
                ForEach(found[side, default: []].filter { $0.around.upperBound <= old.lines.count }) { place in
                    Button {
                        typing = false
                        opened = place
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            ForEach(place.around, id: \.self) { line(old.lines[$0], isFound: place.found.contains($0)) }
                        }
                        .padding(10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Ink.bar, in: .rect(cornerRadius: 10))
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint("Shows this place in the whole text")
                }
            }
            .padding(12)
        }
        .scrollDismissesKeyboard(.immediately)
    }

    private func whole(_ old: OldLines) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 2) {
                    ForEach(old.lines.indices, id: \.self) { index in
                        line(old.lines[index], isFound: opened?.found.contains(index) == true).textSelection(.enabled).id(index)
                    }
                }
                .padding(12)
            }
            .defaultScrollAnchor(.bottom)
            .scrollDismissesKeyboard(.immediately)
            .task {
                guard let first = opened?.found.first else { return }
                proxy.scrollTo(first, anchor: .center)
            }
        }
        .id(opened?.id) // another place begins there, and not where the last one was read
    }

    private func line(_ text: String, isFound: Bool) -> some View {
        var words = AttributedString(text.isEmpty ? " " : text)
        if isFound {
            for range in OldLines.ranges(of: wanted, in: text) {
                guard let place = Range(range, in: words) else { continue }
                words[place].backgroundColor = Ink.cursor
                words[place].foregroundColor = Ink.paper
            }
        }
        return Text(words)
            .font(.system(.footnote, design: .monospaced))
            .foregroundStyle(isFound ? Ink.text : Ink.text.opacity(0.75))
            .frame(maxWidth: .infinity, alignment: .leading)
            .fixedSize(horizontal: false, vertical: true)
    }
}
