import SwiftUI
import UIKit

/// What iOS asks of the app itself: which way it may turn, and where the alerts go.
///
/// On a phone the app stands upright. Only the terminal turns with the phone: its lines are long, the other screens are drawn
/// for a narrow glass.
final class Turning: NSObject, UIApplicationDelegate {
    /// Counted: when one terminal takes the place of another, the new one comes before the old one goes.
    @MainActor private static var terminals = 0

    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        AlertPost.shared.open()
        return true
    }
    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken address: Data) { AlertPost.shared.came(address) }
    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: any Error) { AlertPost.shared.came(nil) }

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        if application.isOnPad { return .all }
        return Self.terminals > 0 ? .allButUpsideDown : .portrait
    }

    @MainActor static func allow(_ turns: Bool) {
        terminals = max(0, terminals + (turns ? 1 : -1))
        if UIApplication.shared.isOnPad { return }
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            scene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            // Whoever leaves with the phone on its side finds the next screen upright.
            if terminals == 0 { scene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait)) }
        }
    }
}

private extension UIApplication {
    /// An iPad is held as it lies, and the app turns with it.
    @MainActor var isOnPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }
}
