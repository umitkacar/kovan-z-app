import KovanKit
import SwiftUI

/// What the person can write to her with a "/" in front, so that nobody has to know it by heart. A tap writes it into the field
/// of the talk and sends nothing.
struct CommandsPage: View {
    let commands: [HerCommand]
    let choose: (HerCommand) -> Void
    @State private var query = ""
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scene

    private var found: [HerCommand] { HerCommands.search(query, in: commands) }

    var body: some View {
        NavigationStack {
            List {
                ForEach(HerCommands.groups(found), id: \.origin) { group in
                    Section {
                        ForEach(group.commands) { one in
                            Button {
                                choose(one)
                                dismiss()
                            } label: { CommandRow(command: one) }
                        }
                    } header: { Quiet { Self.title(group.origin) } } footer: { Quiet {
                        if group.origin == .project { Text("These come with the project. Some let her do things without asking.") }
                    } }
                    .waxRows()
                }
                if found.isEmpty {
                    Section { Text("Nothing found").foregroundStyle(Theme.textSecondary) }.waxRows()
                } else {
                    Section {} footer: { Quiet { Text("A tap puts it into the field. You send it yourself.") } }
                }
            }
            .hiveGround()
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: Text("Find a command"))
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .navigationTitle(String(localized: "Her commands"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
        }
        .onChange(of: scene) { _, now in if now == .background { dismiss() } }
    }

    private static func title(_ origin: HerCommand.Origin) -> Text {
        switch origin {
        case .project: Text("From this project")
        case .owner: Text("Yours", comment: "Head over the commands that belong to the owner of the computer")
        case .other: Text("From plugins")
        }
    }
}

/// The name as it is written, what may stand behind it, and what its author says about it.
struct CommandRow: View {
    let command: HerCommand
    var isShort = false

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            (Text(verbatim: "/" + command.name).foregroundStyle(Theme.textPrimary) + Text(verbatim: command.hint.map { " " + $0 } ?? "").foregroundStyle(Theme.textSecondary))
                .font(.system(.body, design: .monospaced).weight(.semibold))
                // Two long names can differ at their ends alone.
                .lineLimit(isShort ? 2 : nil).truncationMode(.middle)
            // In the list its group says it.
            if isShort, command.origin == .project { Text("From this project").font(.footnote.weight(.semibold)).foregroundStyle(Theme.color(.honey)) }
            if !command.about.isEmpty {
                Text(verbatim: command.about).font(.subheadline).foregroundStyle(Theme.textSecondary).lineLimit(isShort ? 1 : 4)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

/// Above the field while the name is being written.
struct CommandHints: View {
    let commands: [HerCommand]
    let choose: (HerCommand) -> Void

    var body: some View {
        VStack(spacing: 0) {
            ForEach(commands) { one in
                Button { choose(one) } label: { CommandRow(command: one, isShort: true).padding(.vertical, 5) }.buttonStyle(.plain)
                if one != commands.last { Divider() }
            }
        }
        .padding(.horizontal, 18)
        .background(Theme.background)
    }
}
