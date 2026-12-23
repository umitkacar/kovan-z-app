import KovanKit
import SwiftUI

@main
struct KovanApp: App {
    @UIApplicationDelegateAdaptor(Turning.self) private var turning
    @StateObject private var model = AppModel()
    @StateObject private var language = LanguageChoice()
    @AppStorage(Appearance.key) private var appearance = Appearance.phone
    @Environment(\.scenePhase) private var phase

    init() { Art.prepare() }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .environmentObject(language)
                .environment(\.locale, AppLanguage.now.locale)
                .tint(Theme.color(.honey)) // text buttons too: 5:1 on wax, where the accent has 2.6:1
                .feel(model.story.beat)
                .onChange(of: appearance, initial: true) { _, now in Appearance.wear(now) }
                .onOpenURL { url in
                    if url.scheme?.lowercased() == "kovan" {
                        // A newer link replaces a running pairing: the older attempt can no longer save.
                        model.cancelPairing()
                        model.pendingLink = url.absoluteString
                    }
                }
                .onChange(of: phase) { _, now in
                    if now == .active { model.start() } else { model.stop() }
                    Appearance.wear(appearance) // a window that has come since then
                }
        }
    }
}

struct RootView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.scenePhase) private var phase
    @State private var showSplash = true
    /// Off until the person says yes: once after a pairing that may type, or in Settings.
    @AppStorage(Owner.asks) private var asks = false
    @AppStorage("door.offered") private var wasOffered = false
    @State private var offers = false
    /// Nil until the first look at the pairing.
    @State private var gate: AppGate?

    /// Only a phone that may type has a door.
    private var isNeeded: Bool { asks && model.pairing?.canType == true }
    private var isClosed: Bool { !(gate?.isOpen ?? !isNeeded) }

    /// Outside the views that a new language draws again, so the person stays in Settings.
    @State private var tab = Tab.hive
    @EnvironmentObject private var language: LanguageChoice

    enum Tab { case hive, inbox, settings }

    var body: some View {
        ZStack {
            content
                .id(language.language)
                // Behind the closed door nothing can be seen, touched, read aloud or typed.
                .opacity(isClosed ? 0 : 1)
                .disabled(isClosed)
                // Hide pane text in the app switcher snapshot.
                .blur(radius: phase == .active ? 0 : 12)
                .animation(.default, value: phase)
                .accessibilityHidden(showSplash || isClosed)

            if !isClosed { DanceFloor(waiting: max(model.story.tally.waiting, model.call == nil ? 0 : 1)) }

            if isClosed { DoorView(isAsking: gate?.isAsking ?? false) { knock(byItself: false) } }

            if showSplash {
                SplashView {
                    withAnimation(.easeOut(duration: 0.35)) {
                        showSplash = false
                    }
                }
                .transition(.opacity)
                .zIndex(1)
            }
        }
        .onChange(of: phase, initial: true) { _, now in
            if gate == nil { gate = AppGate(isNeeded: isNeeded) }
            switch now {
            case .background:
                Sounds.shared.endSong()
                gate?.leave(isNeeded: isNeeded)
                // A keyboard of glass or of keys must not go on typing behind the door.
                UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
            case .active: knock(byItself: true)
            default: break // the question itself lies over the app
            }
        }
        .onChange(of: language.language) { if model.isSample { model.startSample() } }
        .onChange(of: isNeeded) { _, needed in if !needed { gate?.remove() } }
        .onChange(of: tab) {
            Sounds.shared.touch()
            Sounds.shared.endSong()
        }
        // One call for one question, one drop for one finished agent: the story beats once for each. Behind the closed
        // door the hive says nothing.
        .onChange(of: model.story.beat) { _, beat in
            guard let beat, !isClosed, !showSplash else { return }
            if Dance.shared.begins(for: beat, waiting: model.story.tally.waiting) { return }
            // The hive calls, and the bee who asks is heard in it. Finished work has her glad voice.
            if beat.kind == .needsYou { Sounds.shared.play(.calls) }
            if let pane = beat.pane { Sounds.shared.play(.voice(beat.kind == .needsYou ? .blocked : .done, of: pane)) }
        }
        // No news, only life in the hive: a soft buzz when somebody takes off, comes home or is gone.
        .onChange(of: model.story.turn) { _, turn in
            guard let turn, !isClosed, !showSplash else { return }
            Dance.shared.buzzes(for: turn)
        }
        .onChange(of: model.pairing) { old, now in
            guard now?.canType == true, old?.deviceID != now?.deviceID, !wasOffered, !asks else { return }
            offers = true
        }
        .alert("Open Hive-Z only for you?", isPresented: $offers) {
            Button("Yes, ask each time") { (asks, wasOffered) = (true, true) }
            Button("Not now", role: .cancel) { wasOffered = true }
        } message: {
            Text("This phone can now write to your agents. Hive-Z can ask for Face ID or the passcode when it opens. You can change it in Settings.")
        }
    }

    private func knock(byItself: Bool) {
        guard let id = gate?.ask(byItself: byItself) else { return }
        Task {
            let isOwner = await Owner.isThere()
            withAnimation(.easeOut(duration: 0.25)) { _ = gate?.answer(id, isOwner: isOwner) }
        }
    }

    @ViewBuilder var content: some View {
        if model.pairing == nil && !model.isSample || model.pendingLink != nil {
            PairView()
        } else {
            VStack(spacing: 0) {
                if model.isSample { SampleBar() }
                tabs
            }
            .background(Theme.background.ignoresSafeArea())
        }
    }

    private var tabs: some View {
        TabView(selection: $tab) {
            NavigationStack { SessionsView() }
                .tabItem { Label("Hive", systemImage: "hexagon") }
                .tag(Tab.hive)
            NavigationStack { InboxView() }
                .tabItem { Label(String(localized: "tab.inbox", defaultValue: "Inbox", comment: "Tab, short"), systemImage: "tray") }
                .badge(model.inbox?.waiting ?? 0)
                .tag(Tab.inbox)
            NavigationStack { SettingsView() }
                .tabItem { Label("Settings", systemImage: "gearshape") }
                .tag(Tab.settings)
        }
        .onAppear { model.start() }
    }
}
