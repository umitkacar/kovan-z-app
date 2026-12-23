import AVFoundation
import KovanKit
import SwiftUI

/// An agent has finished: the bees dance around their queen, under fireworks. The film is made in Blender from the same
/// characters (design/bees/dance.py) and has transparency. While it lies over the page, a touch ends it and reaches nothing
/// under it; and when an agent begins to wait, it is gone in the same moment as the question appears.
@MainActor
final class Dance: ObservableObject {
    static let shared = Dance()
    /// The switch in Settings. On until the person switches it off.
    static let isOn = "dance.on"

    struct Show: Equatable {
        let id = UUID()
        /// Whose work it is. Empty when a person only wants to see it.
        let who: [String]
    }

    @Published private(set) var show: Show?
    private var rule = DanceRule()
    private var buzz = BuzzRule()
    /// The person types. Then nothing lies over the page.
    @Published private(set) var types = false
    private var watchers: [NSObjectProtocol] = []

    private init() {
        for (name, types) in [(UIResponder.keyboardWillShowNotification, true), (UIResponder.keyboardDidHideNotification, false)] {
            watchers.append(NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { _ in
                MainActor.assumeIsolated { Dance.shared.types = types }
            })
        }
    }

    /// No film for a person who wants no movement, or whose battery is low.
    private var mayMove: Bool { !UIAccessibility.isReduceMotionEnabled && !ProcessInfo.processInfo.isLowPowerModeEnabled }

    var isBusy: Bool { types || Sounds.shared.isQuiet }

    /// True when the bees dance for this beat; then the dance has the sound too.
    func begins(for beat: HiveStory.Beat, waiting: Int) -> Bool {
        guard UserDefaults.standard.object(forKey: Self.isOn) as? Bool ?? true, mayMove,
              rule.starts(beat, waiting: waiting, busy: isBusy, at: Date()) else { return false }
        show = Show(who: beat.who)
        return true
    }

    /// Not under a dance, and not while the person types or listens.
    func buzzes(for turn: HiveStory.Turn) {
        guard show == nil, !isBusy, buzz.sounds(at: Date()) else { return }
        Sounds.shared.play(.voice(turn.state, of: turn.pane))
    }

    /// To see it once, from Settings.
    func rehearse() { if mayMove { show = Show(who: []) } }

    func ends(_ id: UUID) { if show?.id == id { show = nil } }

    /// Before its end: a touch, a question, the first letter. At once, without a fade, and the sound goes too.
    func breaksOff() {
        guard show != nil else { return }
        Sounds.shared.leave(.dance)
        var now = Transaction()
        now.disablesAnimations = true
        withTransaction(now) { show = nil }
    }
}

/// Put this once over the whole app.
struct DanceFloor: View {
    /// How many wait for the person. The film is drawn only for zero, so it never shares a picture with a question.
    let waiting: Int
    @ObservedObject private var dance = Dance.shared
    @Environment(\.scenePhase) private var phase

    var body: some View {
        ZStack {
            if let show = dance.show, isFree {
                DanceScene(who: show.who) { FilmView { dance.ends(show.id) } }
                    .id(show.id)
                    .transition(.opacity)
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0).onChanged { _ in dance.breaksOff() }) // with the first touch
                    .onAppear { if !show.who.isEmpty { AccessibilityNotification.Announcement(DanceScene<EmptyView>.line(show.who)).post() } }
            }
        }
        .animation(.easeOut(duration: 0.25), value: dance.show)
        // For a question it does not fade: not one frame of it over the buttons.
        .transaction { if !isFree { ($0.animation, $0.disablesAnimations) = (nil, true) } }
        .allowsHitTesting(dance.show != nil && isFree)
        .accessibilityHidden(true)
        .onChange(of: isFree) { _, free in if !free { dance.breaksOff() } }
        // A film that stands still in the background would still lie there on the way back.
        .onChange(of: phase) { _, now in if now == .background { dance.breaksOff() } }
    }

    private var isFree: Bool { DanceRule.isFree(waiting: waiting, busy: dance.isBusy) }
}

/// The film, the shade under it and whose work it is.
struct DanceScene<Film: View>: View {
    let who: [String]
    @ViewBuilder let film: Film

    static func line(_ who: [String]) -> String {
        who.count == 1 ? String(localized: "\(who[0]) has finished", comment: "The argument is the name of an agent")
            : String(localized: "\(who.count) agents have finished")
    }

    var body: some View {
        VStack(spacing: 4) {
            film.aspectRatio(0.8, contentMode: .fit)
            if !who.isEmpty {
                Text(verbatim: Self.line(who))
                    .font(.system(.headline, design: .rounded))
                    .foregroundStyle(Theme.textPrimary)
                    .lineLimit(1)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 10)
                    .background(Theme.cellFill, in: Capsule())
                    .overlay(Capsule().strokeBorder(Theme.cellStroke.opacity(0.6)))
                    .padding(.horizontal, 24)
            }
        }
        .frame(maxWidth: 460)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        // The page stays, but steps back: words under the wings would be hard to look at.
        .background(Theme.background.opacity(0.82).ignoresSafeArea())
    }
}

/// Plays the film once. The sound starts with its first picture. Whatever goes wrong, it ends.
private struct FilmView: UIViewRepresentable {
    let ended: () -> Void

    func makeUIView(context: Context) -> Screen { Screen(ended: ended) }
    func updateUIView(_ view: Screen, context: Context) {}
    static func dismantleUIView(_ view: Screen, coordinator: ()) { view.player.pause() }

    final class Screen: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        let player = AVPlayer()
        private var ready: NSKeyValueObservation?
        private var end: NSObjectProtocol?
        private var ended: (() -> Void)?

        init(ended: @escaping () -> Void) {
            self.ended = ended
            super.init(frame: .zero)
            isOpaque = false
            guard let url = Bundle.main.url(forResource: "dance", withExtension: "mov"), let layer = layer as? AVPlayerLayer else {
                finish()
                return
            }
            let item = AVPlayerItem(url: url)
            player.replaceCurrentItem(with: item)
            player.isMuted = true
            player.preventsDisplaySleepDuringVideoPlayback = false
            layer.player = player
            layer.videoGravity = .resizeAspect
            layer.pixelBufferAttributes = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA] // keeps the transparency
            end = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.finish() }
            }
            ready = layer.observe(\.isReadyForDisplay, options: [.initial, .new]) { [weak self] layer, _ in
                guard layer.isReadyForDisplay else { return }
                Task { @MainActor in self?.start() }
            }
            Task { [weak self] in
                try? await Task.sleep(for: .seconds(6))
                self?.finish()
            }
        }

        @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

        private func start() {
            guard ready != nil, ended != nil else { return }
            ready = nil
            player.play()
            Sounds.shared.play(.dance)
        }

        /// Once, and never while SwiftUI is still making the view.
        private func finish() {
            guard let ended else { return }
            self.ended = nil
            if let end { NotificationCenter.default.removeObserver(end) }
            Task { @MainActor in ended() }
        }
    }
}
