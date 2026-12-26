import KovanKit
import SwiftUI

/// What the bees say: every state of an agent, with her picture, what it means, and her voice under the finger.
struct VoicesView: View {
    /// Each touch takes the next of the five pitches, so a person hears that agents differ.
    @State private var pitch = 0

    private static let states: [PaneState] = [.working, .idle, .blocked, .done, .down, .unknown]

    var body: some View {
        List {
            Section {
                ForEach(Self.states, id: \.self) { state in
                    let look = PaneLook(state: state, attention: false)
                    Button {
                        Sounds.shared.demonstrate(Sounds.Name(rawValue: BeeVoice.name(state, pitch: pitch)) ?? .unknown)
                        pitch += 1
                    } label: {
                        HStack(spacing: 12) {
                            CellBee(look: look, kind: WorkerKind.allCases[pitch % WorkerKind.allCases.count])
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: Words.state(look.word))
                                    .font(.system(.body, design: .rounded).weight(.semibold))
                                    .foregroundStyle(Theme.color(look.tone))
                                Text(verbatim: Self.meaning(state)).font(.subheadline).foregroundStyle(Theme.textSecondary)
                            }
                            Spacer(minLength: 0)
                            Image(systemName: "speaker.wave.2").foregroundStyle(Theme.textSecondary).accessibilityHidden(true)
                        }
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
            } footer: { Quiet {
                Text("Every agent has a pitch of her own. Tap a row to hear it.")
            } }
            .waxRows()
        }
        .hiveGround()
        .navigationTitle(String(localized: "What the bees say"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private static func meaning(_ state: PaneState) -> String {
        switch state {
        case .working: String(localized: "She is at work: a lively buzz.")
        case .idle: String(localized: "She rests and is ready for new work: a calm hum.")
        case .blocked: String(localized: "She needs your yes, an answer, or has stopped at an error: two buzzes that rise.")
        case .done: String(localized: "Her work is finished: a glad turn and a drop of honey.")
        case .down: String(localized: "Her program has ended: the wings run down.")
        case .unknown: String(localized: "Her state cannot be read: an unsure buzz.")
        }
    }
}
