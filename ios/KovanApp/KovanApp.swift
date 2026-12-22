import SwiftUI

@main
struct KovanApp: App {
    @StateObject private var model = AppModel()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .onOpenURL { url in
                    if url.scheme?.lowercased() == "kovan" {
                        // A newer link replaces a running pairing: the older attempt can no longer save.
                        model.cancelPairing()
                        model.pendingLink = url.absoluteString
                    }
                }
                .onChange(of: phase) { _, now in
                    if now == .active { model.start() } else { model.stop() }
                }
        }
    }
}

struct RootView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.scenePhase) private var phase

    var body: some View {
        content
            // Hide pane text in the app switcher snapshot.
            .blur(radius: phase == .active ? 0 : 12)
            .animation(.default, value: phase)
    }

    @ViewBuilder var content: some View {
        if model.pairing == nil || model.pendingLink != nil {
            PairView()
        } else {
            TabView {
                NavigationStack { SessionsView() }
                    .tabItem { Label("Sessions", systemImage: "rectangle.split.3x1") }
                NavigationStack { InboxView() }
                    .tabItem { Label("Inbox", systemImage: "tray") }
                    .badge(model.inbox?.items.count ?? 0)
                NavigationStack { FlowView() }
                    .tabItem { Label("Flow", systemImage: "arrow.triangle.branch") }
                NavigationStack { SettingsView() }
                    .tabItem { Label("Settings", systemImage: "gearshape") }
            }
            .onAppear { model.start() }
        }
    }
}
