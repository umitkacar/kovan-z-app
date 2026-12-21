import KovanKit
import SwiftUI

struct InboxView: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        List {
            Section { LinkBanner() }.listRowBackground(Color.clear).listRowInsets(EdgeInsets())
            if let inbox = model.inbox {
                if inbox.items.isEmpty {
                    Text("Nothing needs you.").foregroundStyle(.secondary)
                }
                ForEach(inbox.items) { item in
                    if item.kind == "pane" {
                        NavigationLink {
                            PreviewView(session: item.session, pane: item.id, title: clean(item.name ?? item.id))
                        } label: { row(item) }
                    } else {
                        row(item)
                    }
                }
                Section {
                    Text("Working \(inbox.working) · Idle \(inbox.idle) · Unknown \(inbox.unknown)")
                        .font(.caption).foregroundStyle(.secondary)
                    if !inbox.complete {
                        ForEach(inbox.errors, id: \.self) { Text(clean($0)).font(.caption).foregroundStyle(.orange) }
                    }
                }
            } else if model.link == .starting {
                ProgressView()
            }
        }
        .navigationTitle("Inbox")
        .refreshable { await model.refresh() }
    }

    func row(_ item: InboxItem) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack {
                Text(item.kind == "pane" ? clean(item.name ?? item.id) : "Handoff \(clean(item.from)) → \(clean(item.to))")
                    .font(.body.weight(.medium)).lineLimit(1)
                Spacer()
                StateBadge(text: item.state)
            }
            if let task = item.task, !task.isEmpty {
                Text(clean(task)).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
            }
            HStack(spacing: 8) {
                Text(clean(item.session)).font(.caption.monospaced())
                if let age = item.ageMS { Text(ageText(age)).font(.caption) }
                if item.needsReview { Text("needs review").font(.caption.weight(.semibold)).foregroundStyle(.orange) }
            }
            .foregroundStyle(.tertiary)
        }
    }

    func ageText(_ ms: Int64) -> String {
        let s = ms / 1000
        if s < 60 { return "\(s)s" }
        if s < 3600 { return "\(s / 60)m" }
        return "\(s / 3600)h \(s % 3600 / 60)m"
    }
}
