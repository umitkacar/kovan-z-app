import KovanKit
import SwiftUI

struct FlowView: View {
    @EnvironmentObject var model: AppModel
    @AppStorage("flow.project") private var project = ""
    @State private var projects: [String]?
    @State private var selection = FlowSelection()
    @State private var problem: String?
    @State private var typed = ""

    var body: some View {
        List {
            Group {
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
                if selection.project == project, let problem {
                    Text(problem).foregroundStyle(Theme.warning)
                }
                if let report = selection.report, report.project == project {
                    Section("Quiet hours") {
                        Text(quietText(report.quietWindow))
                    }
                    Section("Workers") {
                        if report.workers.isEmpty { Text("No workers.").foregroundStyle(Theme.textSecondary) }
                        ForEach(report.workers) { w in
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(clean(w.name)).font(.body.weight(.medium))
                                    Text("\(clean(w.skill)) · \(clean(w.pane))\(w.enabled ? "" : " · paused")\(w.stale ? " · stale" : "")")
                                        .font(.caption).foregroundStyle(Theme.textSecondary)
                                }
                                Spacer()
                                if w.unread > 0 { Text("\(w.unread)").font(.caption.bold()).padding(4).background(Theme.accent.opacity(0.25), in: Capsule()) }
                                StateBadge(text: w.state)
                            }
                        }
                    }
                    Section("Handoffs") {
                        if report.jobs.isEmpty { Text("No handoffs.").foregroundStyle(Theme.textSecondary) }
                        ForEach(report.jobs) { j in
                            VStack(alignment: .leading, spacing: 2) {
                                HStack {
                                    Text(clean(j.title.isEmpty ? j.id : j.title)).font(.body.weight(.medium)).lineLimit(2)
                                    Spacer()
                                    StateBadge(text: j.state)
                                    switch j.result {
                                    case .succeeded: StateBadge(text: "ok")
                                    case .failed(let outcome): StateBadge(text: outcome == "partial" ? "partial" : "failed")
                                    case .none: EmptyView()
                                    }
                                }
                                Text("\(clean(j.id)) · \(j.worker.isEmpty ? "unassigned" : clean(j.worker)) · attempt \(j.attempt)\(j.overdue ? " · overdue" : "")")
                                    .font(.caption.monospaced()).foregroundStyle(Theme.textSecondary)
                            }
                        }
                    }
                }
            }
            .waxRows()
        }
        .hiveGround()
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
        let available = try? await client.projects().data
        guard !Task.isCancelled, model.client === client else { return }
        if let list = available {
            projects = list
            if !list.contains(project), let first = list.first { project = first }
        } else {
            projects = []
        }
    }

    func load() async {
        guard !Task.isCancelled, !project.isEmpty, let client = model.client else { return }
        let requested = project
        if selection.project != requested { problem = nil }
        let id = selection.begin(requested)
        do {
            let report = try await client.flow(project: requested).data
            guard !Task.isCancelled, model.client === client, selection.isCurrent(id, selected: project) else { return }
            guard selection.receive(report, id: id, selected: project) else {
                problem = "The Mac returned a different project. Pull to refresh."
                return
            }
            problem = nil
        } catch {
            guard !Task.isCancelled, model.client === client, selection.isCurrent(id, selected: project) else { return }
            switch error {
            case KovanError.notFound:
                selection.receive(nil, id: id, selected: project)
                problem = "No Flow data for this project."
            case KovanError.unreachable, KovanError.networkRefused:
                problem = selection.report == nil ? "Mac unreachable." : "Mac unreachable. Showing the last reading."
            case let failure as KovanError:
                model.handle(failure)
                problem = "Could not read Flow."
            default:
                problem = "Could not read Flow."
            }
        }
    }
}
