import KovanKit
import SwiftUI

/// A message of mine that did not reach her. It leads to her talk, where it lies as well, or to its words when she has ended.
struct CameBackRow: View {
    @EnvironmentObject var model: AppModel
    let row: CameBack.Row
    @State private var asksFirst = false
    /// It has not left the phone, and a tap on the row leads to her talk, where it goes. Whoever has changed their mind needs another way.
    private var canBeDropped: Bool { row.removal != nil || row.waitsForHerTalk && !model.hasEnded(row.agent) }

    var body: some View {
        NavigationLink {
            // The message lies in her talk, and nothing of it in her terminal.
            if row.removal == nil, let target = model.target(of: row.agent) { AgentPage(target: target, begins: .talk) } else { CameBackPage(row: row) }
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: row.title(calledHere: model.target(of: row.agent)?.title, hasEnded: model.hasEnded(row.agent))).font(.system(.body, design: .rounded).weight(.semibold)).foregroundStyle(Theme.textPrimary)
                Text(verbatim: TalkText.clean(row.text)).font(.subheadline).foregroundStyle(Theme.textPrimary).lineLimit(2)
                Text(verbatim: row.reason(hasEnded: model.hasEnded(row.agent))).font(.footnote).foregroundStyle(Theme.textSecondary)
            }
            .fixedSize(horizontal: false, vertical: true)
            .padding(.vertical, 4)
            .accessibilityElement(children: .combine)
        }
        // Not red and never by a long pull alone: it asks first, and the row stays until then.
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if canBeDropped {
                Button { asksFirst = true } label: {
                    Label(String(localized: "Remove", comment: "Button: my message that did not reach an agent goes away from the Inbox"), systemImage: "tray.and.arrow.down")
                }
                .tint(Theme.danger)
            }
        }
        .alert("Remove this message?", isPresented: $asksFirst) {
            Button("Cancel", role: .cancel) {}
            Button(String(localized: "Remove", comment: "Button: my message that did not reach an agent goes away from the Inbox"), role: .destructive) {
                // It may have gone while the question stood there.
                model.putAway(row)
            }
        } message: {
            if row.removal == .tooLate { Text("There is no other copy on this phone.") }
            else { Text("If it has not reached her yet, it will not be sent.") }
        }
        .whenLeft { asksFirst = false }
    }
}

struct CameBackPage: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let row: CameBack.Row
    @State private var copied = false
    @State private var isAsking = false
    @State private var outcome: CameBack.Removal?
    @State private var asksFirst = false

    var body: some View {
        let current = model.cameBack.first { $0.id == row.id } ?? row
        List {
            Section {
                Text(verbatim: TalkText.clean(row.text)).font(.body).foregroundStyle(Theme.textPrimary).textSelection(.enabled)
                if !row.files.isEmpty { SentFiles(files: row.files.map { .init(name: $0.name, kind: $0.kind) }, isMine: false) }
            } footer: {
                VStack(alignment: .leading, spacing: 6) {
                    Text(verbatim: current.reason(hasEnded: model.hasEnded(row.agent), hasNoPage: model.target(of: row.agent) == nil))
                    if !row.files.isEmpty { Text("Its files do not go along. Add them again.") }
                }
                .foregroundStyle(Theme.textSecondary)
            }
                .waxRows()
            // The computer has answered while this page stood open.
            if current.waitsForHerTalk || current.removal == .tooLate, let target = model.target(of: row.agent) {
                Section { NavigationLink { AgentPage(target: target, begins: .talk) } label: { Text("Open her talk").foregroundStyle(Theme.color(.honey)) } }.waxRows()
            }
            Section {
                Button {
                    UIPasteboard.general.string = row.text
                    copied = true
                } label: { Label(copied ? "Copied" : "Copy", systemImage: copied ? "checkmark" : "doc.on.doc").foregroundStyle(Theme.color(.honey)) }
                Button { asksFirst = true } label: { Label(String(localized: "Remove", comment: "Button: my message that did not reach an agent goes away from the Inbox"), systemImage: "tray.and.arrow.down").foregroundStyle(isAsking ? Theme.textSecondary : Theme.color(.honey)) }
                    .disabled(isAsking)
                    // One tap would take the only words away that are left of it.
                    .confirmationDialog("Remove this message?", isPresented: $asksFirst, titleVisibility: .visible) {
                        Button(String(localized: "Remove", comment: "Button: my message that did not reach an agent goes away from the Inbox"), role: .destructive, action: putAway)
                    } message: {
                        if current.why == nil && current.removal != .tooLate {
                            Text("If it has not reached her yet, it will not be sent.")
                        }
                        Text("There is no other copy on this phone.")
                    }
            } footer: {
                if let outcome, outcome == .notWritten || outcome == .changed {
                    Text(verbatim: outcome.words).foregroundStyle(Theme.warning)
                }
            }
                .waxRows()
        }
        .hiveGround()
        .navigationTitle(current.title(calledHere: nil, hasEnded: model.hasEnded(row.agent)))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func putAway() {
        isAsking = true
        let current = model.cameBack.first { $0.id == row.id } ?? row
        model.putAway(current) { result in
            outcome = result
            isAsking = false
            if result == .gone { dismiss() }
        }
    }
}

extension CameBack.Removal {
    var words: String {
        switch self {
        case .gone: return ""
        case .noAnswer: return String(localized: "You removed it. The computer has not answered yet, so it may still reach her.")
        case .tooLate: return String(localized: "You removed it, but it was on its way already, so she may have it. Look into her talk before you write it again.")
        case .notWritten: return String(localized: "This phone could not write that down, so nothing was removed. Try again.")
        case .changed: return String(localized: "Something changed meanwhile, and nothing was removed. Look at the list again.")
        }
    }
}

private extension CameBack.Row {
    /// `calledHere`: the computer has never told the name of one that it never got.
    func title(calledHere: String?, hasEnded: Bool) -> String {
        let name = name.isEmpty ? calledHere ?? "" : name
        if waitsForHerTalk, !hasEnded {
            return name.isEmpty ? String(localized: "Not sent yet") : String(localized: "Not sent yet: \(name)", comment: "The argument is the name of an agent")
        }
        // A doubt is called a doubt, also when nobody knows her name.
        let isDoubt = why == nil && !waitsForHerTalk
        guard !name.isEmpty else { return isDoubt ? String(localized: "Perhaps not delivered") : String(localized: "Not delivered") }
        return isDoubt ? String(localized: "Perhaps not delivered: \(name)", comment: "The argument is the name of an agent")
            : String(localized: "Not delivered: \(name)", comment: "The argument is the name of an agent")
    }
    /// Whoever has ended has no terminal any more at which somebody could look.
    func reason(hasEnded: Bool, hasNoPage: Bool = false) -> String {
        if let removal, removal != .tooLate || !hasEnded { return removal.words }
        // The computer names whatever it has got, so this one is no doubt.
        if waitsForHerTalk {
            if hasNoPage, !hasEnded { return String(localized: "It has not reached your computer yet. When the computer answers, open her talk, and it goes.") }
            return hasEnded ? String(localized: "She has ended, so it did not reach her.") : String(localized: "It has not reached your computer yet. Open her talk and stay there until it has gone.")
        }
        return why?.words ?? (hasEnded ? String(localized: "The agent has ended, and it is not certain whether she read this. If you send it to another agent, the work may be done twice.")
            : String(localized: "It may have arrived. Look at the terminal before you send it again."))
    }
}
