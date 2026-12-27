import KovanKit
import SwiftUI

extension EnvironmentValues {
    /// The name of the open computer, where there are several. Nil with one: then nobody has to be told.
    @Entry var computerName: String?
}

/// Whose agent this is, on her page and on every card. Nothing with one computer.
struct ComputerLine: View {
    @Environment(\.computerName) private var name
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        if let name {
            let isLarge = textSize.isAccessibilitySize
            // With the largest letters the word in front would cost the name its place, and the name is what counts.
            Label { if isLarge { Text(verbatim: name) } else { Text("Computer: \(name)") } } icon: { Image(systemName: "desktopcomputer") }
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.textSecondary)
                .lineLimit(isLarge ? 2 : 1)
                .truncationMode(.middle)
                .dynamicTypeSize(...DynamicTypeSize.accessibility2) // it stands above a page that needs the room
                .accessibilityLabel(Text("Computer: \(name)"))
        }
    }
}

/// Another computer has the same project open. A fact and no lock. Nothing here says that nobody else works on it.
struct SameProjectLines: View {
    let project: ProjectWord?
    @ObservedObject var others: OtherComputers
    let names: [String: String]
    /// Where there is little room: only what a person should act on.
    var onlyUrgent = false
    /// It stands above something that needs the page. In the largest letters it would push that off: there it is two lines of the
    /// most urgent one, and a tap opens the rest.
    var folds = false
    @State private var isOpen = false
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        let found = others.same(as: project).filter { names[$0.computer] != nil && (!onlyUrgent || $0.bothOpen) }
        if let first = found.first(where: \.bothOpen) ?? found.first {
            if folds, textSize.isAccessibilitySize {
                Button { isOpen.toggle() } label: {
                    HStack(alignment: .firstTextBaseline) {
                        lines(isOpen ? found : [first]).lineLimit(isOpen ? nil : 2)
                        Image(systemName: isOpen ? "chevron.up" : "chevron.down").font(.footnote).foregroundStyle(Theme.textSecondary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            } else {
                lines(found)
            }
        }
    }

    private func lines(_ shown: [SameProject]) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            ForEach(shown) { one in
                Label { Self.sentence(one, on: names[one.computer] ?? "") } icon: {
                    Image(systemName: one.bothOpen ? "exclamationmark.triangle" : "arrow.triangle.branch")
                }
                .font(.footnote)
                .foregroundStyle(one.bothOpen ? Theme.warning : Theme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    static func sentence(_ one: SameProject, on name: String) -> Text {
        if one.bothOpen { return Text("The same project and the same branch are open on \(name). Both have changes that are not committed.") }
        if one.isSameBranch { return Text("The same project and the same branch are open on \(name).") }
        if let branch = one.branch { return Text("The same project is open on \(name), branch \(branch).") }
        return Text("The same project is open on \(name).")
    }
}

/// The name over the hive, and the way to another one.
struct ComputerTitle: View {
    let name: String
    @ObservedObject var others: OtherComputers
    let change: () -> Void
    @Environment(\.horizontalSizeClass) private var size

    var body: some View {
        Button(action: change) {
            HStack(spacing: 5) {
                Text(verbatim: name).font(.system(.headline, design: .rounded).weight(.bold)).lineLimit(1).truncationMode(.middle)
                    .atMost(size == .regular ? 320 : 150)
                Image(systemName: "chevron.down").font(.caption2.weight(.bold)).foregroundStyle(Theme.textSecondary)
                // No words: who and what stands there only in that hive.
                if others.somebodyWaits { Circle().fill(Theme.color(.coral)).frame(width: 9, height: 9) }
            }
            .foregroundStyle(Theme.textPrimary)
            // A bar does not grow with the letters: larger ones would leave two of the name.
            .dynamicTypeSize(...DynamicTypeSize.xLarge)
            .frame(minHeight: 44)
            .contentShape(.rect)
        }
        .accessibilityShowsLargeContentViewer { Label(name, systemImage: "desktopcomputer") }
        .accessibilityLabel(Text("Computer: \(name)"))
        .accessibilityValue(others.somebodyWaits ? Text("An agent waits on another computer.") : Text(verbatim: ""))
        .accessibilityHint(Text("Shows your computers"))
    }
}

/// The middle of a bar gives a view all the room that it asks for, also that of the buttons on both sides. So the view asks for less.
private struct AtMost: Layout {
    let width: CGFloat

    private func less(_ proposal: ProposedViewSize) -> ProposedViewSize { .init(width: min(proposal.width ?? width, width), height: proposal.height) }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize { subviews.first?.sizeThatFits(less(proposal)) ?? .zero }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews.first?.place(at: bounds.origin, proposal: .init(bounds.size))
    }
}

extension View {
    func atMost(_ width: CGFloat) -> some View { AtMost(width: width) { self } }
}

/// All computers of this phone. One is open; a tap opens another, and with it another hive.
struct ComputersPage: View {
    @EnvironmentObject private var model: AppModel
    @ObservedObject var others: OtherComputers
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    @State private var leaving: Pairing?
    @State private var renaming: Pairing?
    @State private var name = ""
    /// The computers to which the open one can bring this phone.
    @State private var further: [String] = []
    @State private var wanted: Wanted?
    private struct Wanted: Identifiable { let id: String }

    var body: some View {
        List {
            if model.notice != nil { Section { PairingNotice() }.waxRows() }
            Section {
                ForEach(model.paired, id: \.computer) { one in
                    row(one)
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            // The tint of the app would make it honey, like the harmless one beside it.
                            Button(role: .destructive) { leaving = one } label: { Label("Unpair", systemImage: "trash") }.tint(Theme.danger)
                            Button { begin(one) } label: { Label("Name on this phone", systemImage: "pencil") }.tint(Theme.accent)
                        }
                        .contextMenu {
                            Button { begin(one) } label: { Label("Name on this phone", systemImage: "pencil") }
                            Button(role: .destructive) { leaving = one } label: { Label("Unpair", systemImage: "trash") }
                        }
                }
            }
            .waxRows()
            Section {
                Button { model.pairsAnother = true } label: { Label("Pair another computer", systemImage: "qrcode.viewfinder").foregroundStyle(Theme.color(.honey)) }
                    .disabled(model.paired.count >= Computers.most)
            } footer: { Quiet {
                if model.paired.count >= Computers.most { Text("Eight computers are the most. Take one off first.") }
            } }
            .waxRows()
            if !further.isEmpty, model.paired.count < Computers.most, let open = model.pairing {
                Section {
                    ForEach(further, id: \.self) { one in
                        Button { wanted = Wanted(id: one) } label: { Label { Text(verbatim: clean(one)) } icon: { Image(systemName: "plus.circle") }.foregroundStyle(Theme.color(.honey)) }
                    }
                } header: { Quiet {
                    Text("Known to \(title(open))")
                } } footer: { Quiet {
                    Text("It can bring this phone there without a code to scan.")
                } }
                .waxRows()
            }
        }
        .hiveGround()
        .navigationTitle(String(localized: "Computers"))
        .task { await model.lookAtOthers() }
        .task(id: model.pairing?.computer) { further = []; further = await names() }
        .refreshable { await model.lookAtOthers(); further = await names() }
        .sheet(item: $wanted) { one in
            if let open = model.pairing, let room = model.introduction() { IntroducePage(room: room, name: one.id, from: title(open)) { dismiss() }.environmentObject(model) }
        }
        .navigationBarTitleDisplayMode(.inline)
        .confirmationDialog(Text("Unpair from \(leaving.map(title) ?? "")?"), isPresented: .init(get: { leaving != nil }, set: { if !$0 { leaving = nil } }), titleVisibility: .visible, presenting: leaving) { one in
            Button("Unpair", role: .destructive) { model.unpair(one.computer) }
        } message: { _ in Text("Your unsent messages for it are deleted as well. The others stay paired.") + Text(verbatim: "\n") + Text("Messages that your computer already has can still reach your agents, for two hours at most after you sent them. 'kovan-app revoke' on the computer stops them.") }
        .whenLeft { leaving = nil }
        .alert("Name on this phone", isPresented: .init(get: { renaming != nil }, set: { if !$0 { renaming = nil } }), presenting: renaming) { one in
            TextField(clean(one.name), text: $name)
            Button("OK") { model.rename(one.computer, to: name) }
            Button("Cancel", role: .cancel) {}
        }
    }

    private func title(_ one: Pairing) -> String { model.names[one.computer] ?? clean(one.name) }

    /// Each once, whatever the owner's file says. No answer is no list: the QR code is there all the same.
    private func names() async -> [String] {
        var seen = Set<String>()
        return ((try? await model.source?.machines()) ?? []).filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    private func begin(_ one: Pairing) {
        name = title(one)
        renaming = one
    }

    /// Whether it answers, and how many wait there. Nothing while nobody knows.
    @ViewBuilder private func state(_ one: Pairing, isOpen: Bool) -> some View {
        let glance: Glance? = isOpen ? (model.link == .live ? .answers(waiting: model.inbox?.waiting) : nil) : others.glances[one.computer]
        switch glance {
        case .answers(let count?) where count > 0:
            Text("\(count) agents wait").font(.subheadline.weight(.semibold)).foregroundStyle(Theme.color(.coral))
        case .answers(let count):
            (count == nil ? Text("It answers") : Text("It answers") + Text(verbatim: " · ") + Text("nobody waits")).font(.subheadline).foregroundStyle(Theme.textSecondary)
        case .silent:
            Text("It does not answer").font(.subheadline).foregroundStyle(Theme.textSecondary)
        case .unclear, nil: EmptyView()
        }
    }

    private func row(_ one: Pairing) -> some View {
        let isOpen = one.computer == model.pairing?.computer
        return Button {
            model.open(one.computer)
            dismiss()
        } label: {
            // Side by side, the largest letters broke a word in the middle on the smallest phone.
            Group {
                if textSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack { sign(isOpen); Spacer(); if isOpen { mark } }
                        words(one, isOpen: isOpen)
                    }
                } else {
                    HStack(spacing: 12) { sign(isOpen); words(one, isOpen: isOpen); Spacer(); if isOpen { mark } }
                }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isOpen ? .isSelected : [])
    }

    private func sign(_ isOpen: Bool) -> some View {
        Image(systemName: "desktopcomputer").font(.body).foregroundStyle(Theme.color(isOpen ? .honey : .gray)).dynamicTypeSize(...DynamicTypeSize.xxxLarge).frame(width: 28)
    }

    private func words(_ one: Pairing, isOpen: Bool) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: title(one)).font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary)
            state(one, isOpen: isOpen)
            // Two of the same name have it in the name already.
            if !title(one).contains(one.address) { Text(verbatim: one.address).font(.caption).foregroundStyle(Theme.textSecondary) }
        }
    }

    private var mark: some View { Image(systemName: "checkmark").foregroundStyle(Theme.color(.honey)).fontWeight(.bold) }
}
