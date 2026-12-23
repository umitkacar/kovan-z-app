import SwiftUI

/// Day or night, or as the phone does it. The colours of both are in `Theme`; the terminal stays dark in both, because
/// the programs in it choose their letters for a dark ground.
enum Appearance: String, CaseIterable, Identifiable {
    case phone, day, night

    static let key = "look.appearance"
    var id: String { rawValue }

    var style: UIUserInterfaceStyle {
        switch self {
        case .phone: return .unspecified
        case .day: return .light
        case .night: return .dark
        }
    }

    /// Set on the windows and not with `preferredColorScheme`: that one does not go back to the phone's own choice while a
    /// page is open, and sheets keep the old one.
    @MainActor
    static func wear(_ appearance: Appearance) {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows where window.overrideUserInterfaceStyle != appearance.style {
                window.overrideUserInterfaceStyle = appearance.style
            }
        }
    }
}
