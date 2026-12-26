import KovanKit
import SwiftUI

/// A message of mine that did not reach her. It leads to her talk, where it lies as well, or to its words when she has ended.
struct CameBackRow: View {
    @EnvironmentObject var model: AppModel
    let row: CameBack.Row

    var body: some View {
        NavigationLink {
            // The message lies in her talk, and nothing of it in her terminal.
            if let target = model.target(of: row.agent) { AgentPage(target: target, begins: .talk) } else { CameBackPage(row: row) }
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
    }
}

struct CameBackPage: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let row: CameBack.Row
    @State private var copied = false
    @State private var isAsking = false
    @State private var stays = false
    @State private var asksFirst = false

    var body: some View {
        List {
            Section {
                Text(verbatim: TalkText.clean(row.text)).font(.body).foregroundStyle(Theme.textPrimary).textSelection(.enabled)
                if !row.files.isEmpty { SentFiles(files: row.files.map { .init(name: $0.name, kind: $0.kind) }, isMine: false) }
            } footer: {
                VStack(alignment: .leading, spacing: 6) {
                    Text(verbatim: row.reason(hasEnded: model.hasEnded(row.agent)))
                    if !row.files.isEmpty { Text("Its files do not go along. Add them again.") }
                }
                .foregroundStyle(Theme.textSecondary)
            }
                .waxRows()
            Section {
                Button {
                    UIPasteboard.general.string = row.text
                    copied = true
                } label: { Label(copied ? "Copied" : "Copy", systemImage: copied ? "checkmark" : "doc.on.doc").foregroundStyle(Theme.color(.honey)) }
                Button { asksFirst = true } label: { Label(String(localized: "Put away", comment: "Button: my message that did not reach an agent goes away from the Inbox"), systemImage: "tray.and.arrow.down").foregroundStyle(isAsking ? Theme.textSecondary : Theme.color(.honey)) }
                    .disabled(isAsking)
                    // One tap would take the only words away that are left of it.
                    .confirmationDialog("Remove this message?", isPresented: $asksFirst, titleVisibility: .visible) {
                        Button(String(localized: "Put away", comment: "Button: my message that did not reach an agent goes away from the Inbox"), role: .destructive, action: putAway)
                    } message: { Text("There is no other copy on this phone.") }
            } footer: { if stays { Text("The computer did not answer, so the message still stands here.").foregroundStyle(Theme.textSecondary) } }
                .waxRows()
        }
        .hiveGround()
        .navigationTitle(row.title(calledHere: nil, hasEnded: model.hasEnded(row.agent)))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func putAway() {
        isAsking = true
        Lasting.run {
            stays = !(await model.putAway(row))
            isAsking = false
            if !stays { dismiss() }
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
    func reason(hasEnded: Bool) -> String {
        // The computer names whatever it has got, so this one is no doubt.
        if waitsForHerTalk {
            return hasEnded ? String(localized: "She has ended, so it did not reach her.") : String(localized: "It has not reached your computer yet. Open her talk, and it goes.")
        }
        return why?.words ?? (hasEnded ? String(localized: "The agent has ended, and it is not certain whether she read this. If you send it to another agent, the work may be done twice.")
            : String(localized: "It may have arrived. Look at the terminal before you send it again."))
    }
}
