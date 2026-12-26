import SwiftUI

/// A message leaves with the tap, and comes back with one. Whoever locks the phone right behind it does not break it off: iOS gives the app some seconds more.
@MainActor
enum Lasting {
    static func run(_ work: @escaping @MainActor () async -> Void) {
        #if os(iOS)
        let time = Time()
        time.begin()
        Task {
            await work()
            time.end()
        }
        #else
        Task { await work() }
        #endif
    }

    #if os(iOS)
    @MainActor
    private final class Time {
        private var id = UIBackgroundTaskIdentifier.invalid

        func begin() {
            // An app that does not give the time back when it is over is ended by iOS.
            id = UIApplication.shared.beginBackgroundTask { [weak self] in MainActor.assumeIsolated { self?.end() } }
        }

        func end() {
            guard id != .invalid else { return }
            UIApplication.shared.endBackgroundTask(id)
            id = .invalid
        }
    }
    #endif
}
