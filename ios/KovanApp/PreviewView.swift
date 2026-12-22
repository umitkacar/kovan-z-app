import KovanKit
import SwiftUI

/// Read-only view of a pane's last lines (KOVAN `preview --json`). Never sends input.
struct PreviewView: View {
    @EnvironmentObject var model: AppModel
    let session: String
    let pane: String
    let title: String

    @State private var preview: PanePreview?
    /// The timer and a pull can overlap; an older reply never replaces a newer one.
    @State private var order = ReadOrder()
    @State private var problem: String?
    @State private var updated: Date?

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if let problem {
                        Text(problem).font(.callout).foregroundStyle(.orange).padding(.bottom, 8)
                    }
                    if let preview {
                        if preview.truncated {
                            Text("… earlier lines omitted").font(.caption).foregroundStyle(.secondary)
                        }
                        ForEach(Array(preview.lines.enumerated()), id: \.offset) { _, line in
                            Text(clean(line).isEmpty ? " " : clean(line))
                                .font(.system(.footnote, design: .monospaced))
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .textSelection(.enabled)
                        }
                        Color.clear.frame(height: 1).id("end")
                    } else if problem == nil {
                        ProgressView().frame(maxWidth: .infinity)
                    }
                }
                .padding()
            }
            .onChange(of: preview?.lines.count) { _, _ in proxy.scrollTo("end", anchor: .bottom) }
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .status) {
                if let updated {
                    Text("Read only · \(updated.formatted(date: .omitted, time: .standard))").font(.caption2)
                }
            }
        }
        .task {
            while !Task.isCancelled {
                await load()
                try? await Task.sleep(for: AppModel.interval)
            }
        }
        .refreshable { await load() }
    }

    func load() async {
        guard let client = model.client else { return }
        let ticket = order.ticket()
        do {
            let result = try await client.preview(session: session, pane: pane).data
            client.applyRead(ifCurrent: model.client) {
                order.apply(ticket) {
                    preview = result
                    updated = Date()
                    problem = nil
                }
            }
        } catch {
            client.applyRead(ifCurrent: model.client) {
                order.apply(ticket) {
                switch error {
                case KovanError.notFound:
                    problem = "This pane is gone."
                case KovanError.unreachable, KovanError.networkRefused:
                    problem = "Mac unreachable. Showing the last reading."
                case let failure as KovanError:
                    model.handle(failure)
                    problem = "Could not read the pane."
                default:
                    problem = "Could not read the pane."
                }
                }
            }
        }
    }
}
