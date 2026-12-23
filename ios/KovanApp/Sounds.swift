import AVFoundation
import KovanKit
import SwiftUI

/// The voice of the hive: one motif, five short sounds, made in design/sounds. They follow the silent switch of the
/// phone and lie over music without stopping it. Nothing waits for them.
@MainActor
final class Sounds {
    enum Name: String, CaseIterable { case opening, calls, honey, sent, failed }

    static let shared = Sounds()
    /// The switch in Settings. On until the person switches it off.
    static let areOn = "sounds.on"

    /// An answer is read aloud: nothing talks over it.
    var isQuiet = false
    private var players: [Name: AVAudioPlayer] = [:]
    private var isSet = false
    private var hasOpened = false
    private let loader = DispatchQueue(label: "kovan.sounds", qos: .userInitiated)

    private var isOn: Bool { !isQuiet && UserDefaults.standard.object(forKey: Self.areOn) as? Bool ?? true }
    private var mayPlay: Bool { isOn && UIApplication.shared.applicationState == .active }

    func play(_ name: Name) {
        guard mayPlay else { return }
        load([name]) { [weak self] in
            guard let self, mayPlay, let player = players[name] else { return }
            player.volume = 1
            player.currentTime = 0
            player.play()
        }
    }

    /// The opening scene does not wait: when the phone needs a moment to load, the sound begins where the scene is.
    /// Its first picture stands before the app is active, and the question for Face ID makes the app inactive again: so
    /// this one sound does not ask for `active`. The scene calls again when the phase changes, until it has played.
    func open(since start: Date, isEarly: @escaping () -> Bool) {
        guard isOn, !hasOpened, !AVAudioSession.sharedInstance().secondaryAudioShouldBeSilencedHint else { return } // his music comes first
        load([.opening]) { [weak self] in
            guard let self, isOn, !hasOpened, isEarly(), let player = players[.opening] else { return }
            player.currentTime = max(0, Date().timeIntervalSince(start))
            hasOpened = player.play()
            load(Name.allCases) {}
        }
    }

    /// A tap goes in at once: the sound leaves with the scene.
    func leaveOpening() { players[.opening]?.setVolume(0, fadeDuration: 0.45) }

    /// `ambient`: the silent switch counts, and music goes on.
    static func takeSession() { try? AVAudioSession.sharedInstance().setCategory(.ambient, options: .mixWithOthers) }

    /// Reading a file and waking the audio of the phone takes some ten milliseconds: never on the main thread.
    private func load(_ names: [Name], then act: @escaping @MainActor () -> Void) {
        let missing = names.filter { players[$0] == nil }
        // Once, before the first sound. After that only TalkVoice changes it, and gives it back.
        if !isSet { isSet = true; Self.takeSession() }
        loader.async {
            let made = missing.compactMap { name -> (Name, AVAudioPlayer)? in
                guard let url = Bundle.main.url(forResource: name.rawValue, withExtension: "m4a"), let player = try? AVAudioPlayer(contentsOf: url) else { return nil }
                player.prepareToPlay()
                return (name, player)
            }
            Task { @MainActor in
                // Two calls may load the same file at once. The first player stays: it may be playing already.
                for (name, player) in made where Sounds.shared.players[name] == nil { Sounds.shared.players[name] = player }
                act()
            }
        }
    }
}

extension View {
    /// What became of an answer or a message, for the ear.
    func sounds(_ phase: Answering.Phase) -> some View {
        onChange(of: phase) { _, now in
            switch now {
            case .sent: Sounds.shared.play(.sent)
            case .failed, .unsure: Sounds.shared.play(.failed)
            case .ready, .sending: break
            }
        }
    }

    /// The same for a message in the talk. One that shows up in the talk at once is never `sent`: it goes from
    /// `sending` to nothing. `unsure` is asked for again by itself, so it makes no sound yet.
    func sounds(_ fate: TalkRoom.Fate?) -> some View {
        onChange(of: fate) { old, now in
            switch now {
            case .sent: Sounds.shared.play(.sent)
            case nil where old == .sending || old == .unsure: Sounds.shared.play(.sent)
            case .failed, .uncertain: Sounds.shared.play(.failed)
            default: break
            }
        }
    }
}
