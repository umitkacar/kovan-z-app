import KovanKit
import SwiftUI

struct FlowView: View {
    @EnvironmentObject var model: AppModel
    @AppStorage("flow.project") private var project = ""
    @State private var projects: [String]?
    @State private var report: FlowReport?
    @State private var problem: String?
    @State private var typed = ""

    var body: some View {
        List {
            Section("Project") {
                if let projects, !projects.isEmpty {
                    Picker("Project", selection: $project) {
                        ForEach(projects, id: \.self) { Text(clean($0)).tag($0) }
                    }
                } else {
                    HStack {
                        TextField("project name", text: $typed)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Button("Show") { project = typed.trimmingCharacters(in: .whitespaces) }
                            .disabled(typed.trimmingCharacters(in: .whitespaces).isEmpty)
                    }
                }
            }
            if let problem {
                Text(problem).foregroundStyle(.orange)
            }
            if let report {
                Section("Quiet hours") {
                    Text(quietText(report.quietWindow))
                }
                Section("Workers") {
                    if report.workers.isEmpty { Text("No workers.").foregroundStyle(.secondary) }
                    ForEach(report.workers) { w in
                        HStack {
                            VStack(alignment: .leading) {
                                Text(clean(w.name)).font(.body.weight(.medium))
                                Text("\(clean(w.skill)) · \(clean(w.pane))\(w.enabled ? "" : " · paused")\(w.stale ? " · stale" : "")")
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if w.unread > 0 { Text("\(w.unread)").font(.caption.bold()).padding(4).background(.orange.opacity(0.2), in: Capsule()) }
                            StateBadge(text: w.state)
                        }
                    }
                }
                Section("Handoffs") {
                    if report.jobs.isEmpty { Text("No handoffs.").foregroundStyle(.secondary) }
                    ForEach(report.jobs) { j in
                        VStack(alignment: .leading, spacing: 2) {
                            HStack {
                                Text(clean(j.title.isEmpty ? j.id : j.title)).font(.body.weight(.medium)).lineLimit(2)
                                Spacer()
                                StateBadge(text: j.state)
                            }
                            Text("\(clean(j.id)) · \(j.worker.isEmpty ? "unassigned" : clean(j.worker)) · attempt \(j.attempt)\(j.overdue ? " · overdue" : "")")
                                .font(.caption.monospaced()).foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
        .navigationTitle("Flow")
        .refreshable { await load() }
        .task(id: project) {
            await loadProjects()
            while !Task.isCancelled {
                await load()
                try? await Task.sleep(for: .seconds(5))
            }
        }
    }

    func quietText(_ w: [Int]?) -> String {
        guard let w, w.count == 2 else { return "None set" }
        let span = String(format: "%02d:00–%02d:00 UTC", w[0], w[1])
        return w[0] > w[1] ? "\(span) (overnight)" : span
    }

    func loadProjects() async {
        guard projects == nil, let client = model.client else { return }
        if let list = try? await client.projects().data {
            projects = list
            if project.isEmpty, let first = list.first { project = first }
        } else {
            projects = []
        }
    }

    func load() async {
        guard !project.isEmpty, let client = model.client else { return }
        do {
            report = try await client.flow(project: project).data
            problem = nil
        } catch KovanError.notFound {
            report = nil
            problem = "No Flow data for this project."
        } catch KovanError.unreachable {
            problem = "Mac unreachable. Showing the last reading."
        } catch let e as KovanError {
            model.handle(e)
        } catch {
            problem = "Could not read Flow."
        }
    }
}
