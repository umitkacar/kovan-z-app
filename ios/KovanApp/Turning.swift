import SwiftUI
import UIKit

/// The app stands upright. Only the terminal turns with the phone: its lines are long, the other screens are drawn
/// for a narrow glass.
final class Turning: NSObject, UIApplicationDelegate {
    /// Counted: when one terminal takes the place of another, the new one comes before the old one goes.
    @MainActor private static var terminals = 0

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.terminals > 0 ? .allButUpsideDown : .portrait
    }

    @MainActor static func allow(_ turns: Bool) {
        terminals = max(0, terminals + (turns ? 1 : -1))
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            scene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            // Whoever leaves with the phone on its side finds the next screen upright.
            if terminals == 0 { scene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait)) }
        }
    }
}
