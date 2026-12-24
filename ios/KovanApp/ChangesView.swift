import KovanKit
import SwiftUI

/// What is not committed in the folder of one agent: the files, and behind each its lines. It reads and has nothing that writes.
/// git does not know who changed something, so nothing here says that she did.
struct ChangesView: View {
    @StateObject private var room: ChangesRoom
    @Environment(\.dismiss) private var dismiss

    init(source: any AgentSource, agent: AgentID) { _room = StateObject(wrappedValue: ChangesRoom(source, agent: agent)) }

    var body: some View {
        NavigationStack {
            List {
                switch room.list {
                case .reading: ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
                case .there(let changes): content(changes)
                case .failed(let why): Section { Said(title: Text("Nothing to read"), text: Self.sentence(why), character: .queenAsleep) }.waxRows()
                case .broken: Section { Said(title: Text("Not now"), text: Text("The computer did not answer. Look again in a moment."), character: .queenAsleep) }.waxRows()
                }
            }
            .hiveGround()
            .navigationTitle(String(localized: "Changes in this folder"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
            .task { await room.read() }
            .refreshable { await room.read() }
        }
    }

    @ViewBuilder private func content(_ changes: Changes) -> some View {
        Section {
            VStack(alignment: .leading, spacing: 4) {
                ComputerLine()
                Text(verbatim: [changes.folder, changes.branch].compactMap { $0 }.joined(separator: " · "))
                    .font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary)
                if let base = changes.base {
                    Text(verbatim: base.commit + "  " + base.title).font(.footnote.monospaced()).foregroundStyle(Theme.textSecondary).lineLimit(2)
                }
            }
            .accessibilityElement(children: .combine)
        }
        .waxRows()
        Section {
            if changes.files.isEmpty { Said(title: Text("All is committed"), text: Text("Nothing is changed in this folder."), character: .queen) }
            ForEach(changes.files) { file in
                if file.hasLines {
                    NavigationLink { ChangePage(room: room, file: file) } label: { FileRow(file: file) }
                } else {
                    FileRow(file: file)
                }
            }
        } header: { Quiet {
            if !changes.files.isEmpty { Text("\(changes.files.count) files") + Text(verbatim: " · ") + Text("not committed yet") }
        } } footer: { Quiet {
            VStack(alignment: .leading, spacing: 8) {
                if changes.hasMore { Text("Only the first \(changes.files.count) files are shown.").foregroundStyle(Theme.warning) }
                if changes.base != nil {
                    Text("Compared with the last commit. Not every change must be from this agent. You only read here; nothing is changed on the computer.")
                } else {
                    Text("There is no commit yet, so every file is new. You only read here; nothing is changed on the computer.")
                }
            }
        } }
        .waxRows()
    }

    static func sentence(_ why: ChangesError) -> Text {
        switch why {
        case .oldHost: Text("The computer needs a newer kovan-app for this.")
        case .noRepository: Text("This folder is not kept with Git, so there is nothing to compare with.")
        case .noChange: Text("This file is not changed any more. It was committed, or it is as it was.")
        case .tooSlow: Text("The computer took too long to compare. Try again.")
        case .gone: Text("This agent has ended.")
        case .busy: Text("The computer is reading something else for this phone. Look again in a moment.")
        }
    }
}

/// One file: what happened to it in words, its name before the way to it, and how many lines came and went.
private struct FileRow: View {
    let file: ChangedFile
    @Environment(\.dynamicTypeSize) private var textSize

    private var isLarge: Bool { textSize.isAccessibilitySize }
    private var folder: String { file.name.split(separator: "/").dropLast().joined(separator: "/") }

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(alignment: .firstTextBaseline) {
                Text(verbatim: file.name.split(separator: "/").last.map(String.init) ?? file.name)
                    .font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary).lineLimit(isLarge ? nil : 2)
                Spacer(minLength: 8)
                if !isLarge { counts }
            }
            // The numbers take the half of such a line, and then two files have one name.
            if isLarge { counts }
            HStack(spacing: 6) {
                state.fontWeight(.semibold)
                if !folder.isEmpty { Text(verbatim: folder).lineLimit(isLarge ? nil : 1).truncationMode(.middle) }
            }
            .font(.footnote).foregroundStyle(Theme.textSecondary)
            if let was = file.was { Text("before: \(was)", comment: "The name of a renamed file before").font(.footnote).foregroundStyle(Theme.textSecondary) }
            if file.isSecret {
                Text("This kind of file often holds a secret. Look at it at the computer.").font(.footnote).foregroundStyle(Theme.warning)
            } else if file.isBinary {
                Text("Not text").font(.footnote).foregroundStyle(Theme.textSecondary)
            }
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
    }

    private var state: Text {
        switch file.state {
        case .new: Text("New", comment: "A file that was not there at the last commit")
        case .changed, .other: Text("Changed", comment: "A file that is not as it was at the last commit")
        case .deleted: Text("Deleted", comment: "A file that is gone since the last commit")
        case .renamed: Text("Renamed", comment: "A file that has another name since the last commit")
        }
    }

    @ViewBuilder private var counts: some View {
        if let added = file.added, let removed = file.removed {
            HStack(spacing: 6) {
                if added > 0 { Text(verbatim: "+\(added)").foregroundStyle(Theme.color(.leaf)).accessibilityLabel(Text("\(added) lines added")) }
                if removed > 0 { Text(verbatim: "−\(removed)").foregroundStyle(Theme.danger).accessibilityLabel(Text("\(removed) lines taken away")) }
            }
            .font(.footnote.weight(.semibold).monospacedDigit())
        }
    }
}

/// The lines of one file. The sign stands before each line that came or went: the colour alone says nothing.
private struct ChangePage: View {
    @ObservedObject var room: ChangesRoom
    let file: ChangedFile

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                switch room.file {
                case .reading: ProgressView().tint(Ink.cursor).frame(maxWidth: .infinity).padding(40)
                case .failed(let why): note(ChangesView.sentence(why))
                case .broken: note(Text("The computer did not answer. Look again in a moment."))
                case .there(let change): lines(change)
                }
            }
            .padding(.vertical, 8)
        }
        .background(Ink.paper.ignoresSafeArea())
        .navigationTitle(Text(verbatim: file.name.split(separator: "/").last.map(String.init) ?? file.name))
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(Ink.bar, for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
        .toolbarColorScheme(.dark, for: .navigationBar)
        .task { await room.open(file) }
        .refreshable { await room.open(file) }
        .onDisappear { room.close() }
    }

    @ViewBuilder private func lines(_ change: Change) -> some View {
        if room.isNewer { note(Text("The file has changed since the list was read. This is how it is now.")) }
        if change.isAltered { note(Text("The computer has written out signs that cannot be seen.")) }
        if change.endsAsOnWindows { note(Text("Each line of this file ends as on Windows.")) }
        if !change.lookAlikes.isEmpty {
            LookAlikeNotes(look: change.lookAlikes).foregroundStyle(Ink.cursor).padding(.horizontal, 12).padding(.vertical, 8).frame(maxWidth: .infinity, alignment: .leading)
        }
        ForEach(change.pieces.indices, id: \.self) { index in
            if index > 0 { Text(verbatim: "⋯").foregroundStyle(Ink.text.opacity(0.5)).padding(.horizontal, 12).padding(.vertical, 6).accessibilityHidden(true) }
            ForEach(change.pieces[index]) { LineRow(line: $0, marked: change.lookAlikes.known.map(\.written)) }
        }
        if change.isCut { note(Text("Only the beginning is shown. Read the rest on the computer.")) }
    }

    private func note(_ words: Text) -> some View {
        words.font(.footnote).foregroundStyle(Ink.cursor).padding(.horizontal, 12).padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading).fixedSize(horizontal: false, vertical: true)
    }
}

private struct LineRow: View {
    let line: Change.Line
    /// Words that are not what they seem: they stand out in the line itself.
    let marked: [String]

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            Text(verbatim: (line.new ?? line.old).map(String.init) ?? "")
                .foregroundStyle(Ink.text.opacity(0.55)).frame(minWidth: 34, alignment: .trailing)
            Text(verbatim: line.mark == .added ? "+" : line.mark == .gone ? "−" : " ").fontWeight(.bold).foregroundStyle(sign)
            // Long lines break: nobody has to look to the side for what stands there.
            Text(words).foregroundStyle(Ink.text).textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading).fixedSize(horizontal: false, vertical: true)
        }
        .font(.system(.footnote, design: .monospaced))
        .padding(.horizontal, 8)
        .padding(.vertical, 1.5)
        .background(paper)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: line.text))
        .accessibilityValue(line.mark == .added ? Text("added") : line.mark == .gone ? Text("taken away") : Text(verbatim: ""))
    }

    private var words: AttributedString {
        var words = AttributedString(line.text.isEmpty ? " " : line.text)
        for word in marked where line.mark == .added && !word.isEmpty {
            var rest = words.startIndex..<words.endIndex
            while let place = words[rest].range(of: word) {
                words[place].backgroundColor = Ink.cursor
                words[place].foregroundColor = Ink.paper
                rest = place.upperBound..<words.endIndex
            }
        }
        return words
    }

    private var sign: Color {
        switch line.mark {
        case .added: Color(red: 0.55, green: 0.86, blue: 0.5)
        case .gone: Color(red: 0.96, green: 0.56, blue: 0.69)
        case .both: Ink.text
        }
    }
    private var paper: Color {
        switch line.mark {
        case .added: Color(red: 0.10, green: 0.23, blue: 0.10)
        case .gone: Color(red: 0.29, green: 0.09, blue: 0.14)
        case .both: .clear
        }
    }
}
