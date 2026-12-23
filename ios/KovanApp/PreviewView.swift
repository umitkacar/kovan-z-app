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
        PreviewScreen(agent: agent, preview: preview, problem: problem, updated: updated)
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            while !Task.isCancelled {
                await load()
                try? await Task.sleep(for: AppModel.interval)
            }
        }
        .refreshable { await load() }
    }

    /// The name comes from the screen that opened this one; the rest is the last reading of the sessions.
    private var agent: PreviewScreen.Agent {
        guard let now = model.sessions.first(where: { $0.session == session })?.panes.first(where: { $0.id == pane }) else {
            return .init(name: title)
        }
        return .init(name: title, look: now.look, kind: now.workerKind, task: clean(now.task))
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
                    problem = String(localized: "This pane is gone.")
                case KovanError.unreachable, KovanError.networkRefused:
                    problem = String(localized: "Computer unreachable. Showing the last reading.")
                case let failure as KovanError:
                    model.handle(failure)
                    problem = String(localized: "Could not read the pane.")
                default:
                    problem = String(localized: "Could not read the pane.")
                }
                }
            }
        }
    }
}
