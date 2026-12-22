import KovanKit
import SwiftUI

struct StateBadge: View {
    let state: String

    init(_ state: PaneState) { self.state = state.rawValue }
    init(text: String) { state = text }

    var body: some View {
        Text(state.uppercased())
            .font(.caption2.weight(.semibold).monospaced())
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .foregroundStyle(color)
            .background(color.opacity(0.15), in: RoundedRectangle(cornerRadius: 4))
            .accessibilityLabel("State \(state)")
    }

    var color: Color {
        switch state {
        case "working", "running", "accepted": return .blue
        case "blocked", "needs_input", "unsent input": return .orange
        case "down", "failed", "expired", "orphaned", "offline": return .red
        case "done", "ok": return .green
        case "verified", "result": return .blue
        case "partial": return .orange
        case "idle", "waiting", "pending": return .secondary
        default: return .gray
        }
    }
}

/// Shown above every list: says plainly whether the data is live or the last good reading.
struct LinkBanner: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        switch model.link {
        case .live, .starting:
            EmptyView()
        case .unreachable:
            banner("Mac unreachable", detail: since, systemImage: "wifi.exclamationmark", color: .red)
        case .failing(let text):
            banner(text, detail: since, systemImage: "exclamationmark.triangle", color: .orange)
        }
    }

    var since: String {
        guard let t = model.lastGood else { return "No data yet." }
        return "Showing the last reading from \(t.formatted(date: .omitted, time: .standard))."
    }

    func banner(_ title: String, detail: String, systemImage: String, color: Color) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: systemImage).foregroundStyle(color)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.subheadline.weight(.semibold))
                Text(detail).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
        }
        .padding(10)
        .background(color.opacity(0.1), in: RoundedRectangle(cornerRadius: 8))
        .accessibilityElement(children: .combine)
    }
}

func clean(_ text: String?) -> String { Display.clean(text ?? "") }
