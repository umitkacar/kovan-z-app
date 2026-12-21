import KovanKit
import SwiftUI

struct SettingsView: View {
    @EnvironmentObject var model: AppModel
    @State private var confirm = false

    var body: some View {
        Form {
            if let p = model.pairing {
                Section("Paired Mac") {
                    LabeledContent("Name", value: clean(p.name))
                    LabeledContent("Address", value: p.address)
                    LabeledContent("Certificate") {
                        Text(p.fp.prefix(16) + "…").font(.caption.monospaced())
                    }
                    LabeledContent("Device ID", value: clean(p.deviceID))
                }
                Section("Status") {
                    LabeledContent("Link", value: linkText)
                    if let t = model.lastGood {
                        LabeledContent("Last reading", value: t.formatted(date: .omitted, time: .standard))
                    }
                }
                Section {
                    Text("This app only reads. It never types into a pane.").font(.caption).foregroundStyle(.secondary)
                    Button("Unpair this phone", role: .destructive) { confirm = true }
                } footer: {
                    Text("To cut this phone off on the Mac as well, run `kovan-app revoke` there.")
                }
            }
        }
        .navigationTitle("Settings")
        .confirmationDialog("Forget the pairing on this phone?", isPresented: $confirm, titleVisibility: .visible) {
            Button("Unpair", role: .destructive) { model.unpair() }
        }
    }

    var linkText: String {
        switch model.link {
        case .starting: return "Connecting"
        case .live: return "Live"
        case .unreachable: return "Mac unreachable"
        case .failing(let t): return t
        }
    }
}
