import Foundation

/// How a worker sounds: her state decides what she says, and her agent in which of five pitches. So a person learns six
/// voices, and still knows one bee from another.
public enum BeeVoice {
    public static let pitches = 5

    /// The name of the sound: "working1" to "done5", and one each for a bee that is gone or cannot be read.
    public static func name(_ state: PaneState, of agent: String) -> String {
        name(state, pitch: agent.utf8.reduce(0) { $0 + Int($1) })
    }

    public static func name(_ state: PaneState, pitch: Int) -> String {
        switch state {
        case .working, .idle, .blocked, .done: state.rawValue + "\(pitch % pitches + 1)"
        case .down, .unknown: state.rawValue
        }
    }
}
