import KovanKit
import SwiftUI

/// What the hive feels like in the hand. Only two things are worth a touch: an agent began to wait for you, and an
/// agent finished. HiveStory decides when; the phone's own haptics setting decides if.
struct Feel: ViewModifier {
    let beat: HiveStory.Beat?

    func body(content: Content) -> some View {
        content.sensoryFeedback(trigger: beat) { _, now in
            switch now?.kind {
            case .needsYou: return .warning
            case .honey: return .impact(flexibility: .soft, intensity: 0.7)
            case nil: return nil
            }
        }
    }
}

extension View {
    /// Put this once, on the root of the app.
    func feel(_ beat: HiveStory.Beat?) -> some View { modifier(Feel(beat: beat)) }
}
