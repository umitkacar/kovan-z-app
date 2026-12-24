import KovanKit
import SwiftUI
import UIKit

/// The door of the app, and the cover that hides it in the app switcher, in a window of their own. It lies above everything
/// that a page can open over itself: a sheet, a question of the phone, an alert. So the page that comes tomorrow is covered
/// too, and nobody has to think of it.
@MainActor
final class DoorWindow: ObservableObject {
    static let shared = DoorWindow()

    @Published private(set) var stands = AppCover.none
    /// While it goes it keeps the look it had.
    @Published private(set) var look = AppCover.cover
    @Published var isAsking = false
    /// Nobody knows yet whether there is a hive behind the door, so there is nothing to knock at.
    @Published var isUnread = false
    /// Since some seconds: then it says why.
    @Published var isLate = false
    /// The person knocks.
    var knock: () -> Void = {}

    var isClosed = false { didSet { settle() } }
    var isFilm = true { didSet { settle(softly: true) } }
    private var isFront = true { didSet { settle() } }
    private var window: UIWindow?
    /// Has the keys again when the door is open.
    private weak var page: UIWindow?

    /// The phone says it before it takes its picture for the app switcher; a view of SwiftUI hears it one step later.
    private init() {
        for (name, isFront) in [(UIScene.willDeactivateNotification, false), (UIScene.didActivateNotification, true)] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: nil) { _ in
                MainActor.assumeIsolated { DoorWindow.shared.isFront = isFront }
            }
        }
    }

    private func settle(softly: Bool = false) {
        let now = AppCover.now(isClosed: isClosed, isFront: isFront, isFilm: isFilm)
        // The phone may take the scene of a resting app away and give it a new one: then the door comes along.
        guard now != stands || now != .none && window?.windowScene !== scene else { return }
        stands = now
        if now == .none { go() } else { come(now, softly: softly) }
    }

    private func come(_ now: AppCover, softly: Bool) {
        look = now
        if window == nil || window?.windowScene !== scene { window = made() }
        guard let window else { return }
        window.layer.removeAllAnimations()
        window.alpha = softly && window.isHidden ? 0 : 1
        window.isHidden = false
        Appearance.wear(Appearance(rawValue: UserDefaults.standard.string(forKey: Appearance.key) ?? "") ?? .phone)
        if window.alpha < 1 { UIView.animate(withDuration: 0.35) { window.alpha = 1 } }
        if now == .door, !window.isKeyWindow {
            page = window.windowScene?.keyWindow
            window.makeKey() // the keys of a keyboard stay outside too
            UIAccessibility.post(notification: .screenChanged, argument: window)
        }
    }

    private func go() {
        guard let window else { return }
        page?.makeKey()
        UIAccessibility.post(notification: .screenChanged, argument: nil)
        UIView.animate(withDuration: UIAccessibility.isReduceMotionEnabled ? 0 : 0.25, delay: 0, options: .allowUserInteraction) { window.alpha = 0 } completion: { _ in
            if self.stands == .none { window.isHidden = true }
        }
    }

    private var scene: UIWindowScene? {
        UIApplication.shared.connectedScenes.lazy.compactMap { $0 as? UIWindowScene }.first { $0.session.role == .windowApplication }
    }

    private func made() -> UIWindow? {
        guard let scene else { return nil }
        let window = UIWindow(windowScene: scene)
        window.windowLevel = .alert + 1
        window.backgroundColor = UIColor(Theme.background) // it hides already before its picture is drawn
        let host = UIHostingController(rootView: DoorFrame(door: self))
        host.view.backgroundColor = .clear
        window.rootViewController = host
        for view in [window, host.view!] { view.accessibilityViewIsModal = true }
        window.isHidden = true
        return window
    }
}

private struct DoorFrame: View {
    @ObservedObject var door: DoorWindow

    var body: some View {
        DoorView(isAsking: door.isAsking, isCover: door.look != .door || door.isUnread, isLate: door.look == .door && door.isUnread && door.isLate) { door.knock() }
            .id(AppLanguage.now.code)
            .environment(\.locale, AppLanguage.now.locale)
            .environment(\.scenePhase, door.stands == .door ? .active : .inactive) // no scene of SwiftUI tells it here
            .tint(Theme.color(.honey))
    }
}

extension View {
    /// A yes that waits for a finger does not wait behind the door: whoever comes back asks for it anew.
    func whenLeft(_ forget: @escaping () -> Void) -> some View { modifier(WhenLeft(forget: forget)) }
}

private struct WhenLeft: ViewModifier {
    let forget: () -> Void
    @Environment(\.scenePhase) private var scene

    func body(content: Content) -> some View { content.onChange(of: scene) { _, now in if now == .background { forget() } } }
}
