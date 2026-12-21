import KovanKit
import SwiftUI

struct SessionsView: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            if model.sessions.isEmpty, model.link == .live {
                Text("No KOVAN sessions on this Mac.").foregroundStyle(.secondary)
            }
            ForEach(model.sessions) { group in
                Section {
                    if group.unavailable {
                        Label(group.error.map { "This session could not be read: \(clean($0))" } ?? "This session could not be read.",
                              systemImage: "exclamationmark.triangle")
                            .foregroundStyle(.orange)
                    }
                    ForEach(group.panes) { pane in
                        NavigationLink {
                            PreviewView(session: group.session, pane: pane.id, title: clean(pane.name))
                        } label: {
                            PaneRow(pane: pane)
                        }
                    }
                } header: {
                    Text(clean(group.session))
                }
            }
        }
        .navigationTitle("Sessions")
        .refreshable { await model.refresh() }
        .overlay {
            if model.sessions.isEmpty, model.link == .starting { ProgressView() }
        }
    }
}

struct PaneRow: View {
    let pane: Pane

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Circle()
                .fill(pane.attention ? Color.orange : Color.clear)
                .frame(width: 8, height: 8)
                .padding(.top, 6)
                .accessibilityHidden(!pane.attention)
                .accessibilityLabel("Needs attention")
            VStack(alignment: .leading, spacing: 3) {
                HStack {
                    Text(clean(pane.name)).font(.body.weight(.medium)).lineLimit(1)
                    Spacer()
                    StateBadge(pane.state)
                }
                if let task = pane.task, !task.isEmpty {
                    Text(clean(task)).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
                }
                Text("\(pane.id) · \(clean(pane.window))").font(.caption.monospaced()).foregroundStyle(.tertiary)
            }
        }
        .padding(.vertical, 2)
    }
}
