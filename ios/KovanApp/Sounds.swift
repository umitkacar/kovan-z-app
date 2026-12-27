import AVFoundation
import KovanKit
import os
import SwiftUI

/// A piece of music for the opening, made in design/sounds/music.py. The person chooses one in Settings. It has no words; the
/// bees in it call in the language on the screen.
enum Song: String, CaseIterable, Identifiable {
    case evening, honey, walk, meadow, comb, sunrise, feast

    static let key = "sounds.song.chosen"
    /// What plays until the person chooses another one.
    static let first = Song.evening
    static var chosen: Song { UserDefaults.standard.string(forKey: key).flatMap(Song.init) ?? first }

    var id: String { rawValue }
    var file: String { "song-\(rawValue)-\(AppLanguage.now.code)" }

    var title: String {
        switch self {
        case .meadow: String(localized: "Meadow", comment: "Name of a piece of music")
        case .comb: String(localized: "Honeycomb", comment: "Name of a piece of music")
        case .sunrise: String(localized: "Sunrise", comment: "Name of a piece of music")
        case .walk: String(localized: "A slow walk", comment: "Name of a piece of music")
        case .honey: String(localized: "Honey", comment: "Name of a piece of music")
        case .evening: String(localized: "Evening", comment: "Name of a piece of music")
        case .feast: String(localized: "Feast", comment: "Name of a piece of music")
        }
    }

    var pace: String {
        switch self {
        case .walk, .honey, .evening: String(localized: "Slow", comment: "How fast a piece of music is")
        case .meadow, .comb, .sunrise: String(localized: "Medium", comment: "How fast a piece of music is")
        case .feast: String(localized: "Lively", comment: "How fast a piece of music is")
        }
    }
}

/// The instrument of the short sounds: touches, calls and answers. Their notes and their meaning are the same in every set.
enum SoundSet: String, CaseIterable, Identifiable {
    case wings, wood, drop, bell, felt

    static let key = "sounds.set"
    static var chosen: SoundSet { UserDefaults.standard.string(forKey: key).flatMap(SoundSet.init) ?? .wings }

    var id: String { rawValue }
    func file(_ name: Sounds.Name) -> String { "\(rawValue)-\(name.rawValue)" }

    var title: String {
        switch self {
        case .wings: String(localized: "Wings", comment: "Name of a set of sounds")
        case .wood: String(localized: "Wood", comment: "Name of a set of sounds")
        case .drop: String(localized: "Honey drops", comment: "Name of a set of sounds")
        case .bell: String(localized: "Glass bell", comment: "Name of a set of sounds")
        case .felt: String(localized: "Felt piano", comment: "Name of a set of sounds")
        }
    }
}

/// The voice of the hive, made in design/sounds: a song, one motif in many short sounds, and the wings of the bees. They
/// follow the silent switch of the phone and lie over music without stopping it. Nothing waits for them.
@MainActor
final class Sounds {
    enum Name: String, CaseIterable {
        case opening, dance
        case tap, back, key, enter, calls, honey, sent, failed
        // What the bees say, by state and in five pitches (BeeVoice).
        case working1, working2, working3, working4, working5, idle1, idle2, idle3, idle4, idle5
        case blocked1, blocked2, blocked3, blocked4, blocked5, done1, done2, done3, done4, done5, down, unknown

        /// These are in every set.
        static let inSets: Set<Name> = [.tap, .back, .key, .enter, .calls, .honey, .sent, .failed]
        var file: String { Self.inSets.contains(self) ? SoundSet.chosen.file(self) : rawValue }

        static func voice(_ state: PaneState, of agent: String) -> Name { Name(rawValue: BeeVoice.name(state, of: agent)) ?? .unknown }
    }

    static let shared = Sounds()
    /// The switches in Settings: the calls of the hive, the song, the touches. On until the person switches them off.
    static let areOn = "sounds.on", haveSong = "sounds.song", haveTouches = "sounds.touches"

    /// An answer is read aloud: nothing talks over it.
    var isQuiet = false { didSet { if isQuiet { endSong() } } }
    /// By the name of the file: a name has another one in another set, and a song in another language.
    private var players: [String: AVAudioPlayer] = [:]
    private var isSet = false
    private var hasOpened = false
    private let loader = DispatchQueue(label: "kovan.sounds", qos: .userInitiated)
    private let log = Logger(subsystem: "kovan", category: "sounds.played")

    private func isOn(_ key: String) -> Bool { !isQuiet && (UserDefaults.standard.object(forKey: key) == nil || UserDefaults.standard.bool(forKey: key)) }
    private func mayPlay(_ key: String) -> Bool { isOn(key) && UIApplication.shared.applicationState == .active }

    @discardableResult private func start(_ file: String, at time: TimeInterval = 0) -> Bool {
        guard let player = players[file] else { return false }
        player.volume = 1
        player.currentTime = time
        log.debug("\(file, privacy: .public)")
        return player.play()
    }

    func play(_ name: Name) {
        guard mayPlay(Self.areOn) else { return }
        let file = name.file
        load([file]) { [weak self] in
            guard let self, mayPlay(Self.areOn) else { return }
            if name == .dance || name == .calls { endSong() }   // one music at a time, and a call is always heard
            start(file)
        }
    }

    /// The opening scene does not wait: when the phone needs a moment to load, the sound begins where the scene is.
    /// Its first picture stands before the app is active, and the question for Face ID makes the app inactive again: so
    /// this one sound does not ask for `active`. The scene calls again when the phase changes, until it has played.
    /// The song begins with the scene and goes on in the hive; without it the scene has its own short sound.
    func open(since begin: Date, isEarly: @escaping () -> Bool) {
        let (first, key) = isOn(Self.haveSong) ? (Song.chosen.file, Self.haveSong) : (Name.opening.file, Self.areOn)
        // The person's own music comes first.
        guard isOn(key), !hasOpened, !AVAudioSession.sharedInstance().secondaryAudioShouldBeSilencedHint else { return prepare() }
        load([first]) { [weak self] in
            guard let self else { return }
            if isOn(key), !hasOpened, isEarly() { hasOpened = start(first, at: max(0, Date().timeIntervalSince(begin))) }
            prepare()
        }
    }

    /// All the short ones: a touch cannot wait for a file.
    private func prepare() { load(Name.allCases.filter { $0 != .opening }.map(\.file)) {} }

    /// Settings: the person hears the piece under the finger, from the motif on. Gives the seconds it will sound.
    func hear(_ song: Song) async -> TimeInterval {
        endSong()
        let file = song.file, motif = 1.55
        await withCheckedContinuation { done in load([file]) { done.resume() } }
        guard !Task.isCancelled else { return 0 }   // another piece was touched meanwhile, or the page was left
        guard mayPlay(Self.haveSong), let player = players[file], start(file, at: motif) else { return 0 }
        return player.duration - motif
    }

    /// Settings: a taste of a set, two touches and a drop of honey. The set is ready to use after it.
    func hear(_ set: SoundSet) {
        let taste: [(Name, Double)] = [(.tap, 0), (.key, 0.16), (.honey, 0.42)]
        load(taste.map { set.file($0.0) }) { [weak self] in
            for (name, wait) in taste {
                Task {
                    try? await Task.sleep(for: .seconds(wait))
                    guard let self, !self.isQuiet, UIApplication.shared.applicationState == .active, SoundSet.chosen == set else { return }
                    self.start(set.file(name))
                }
            }
            self?.prepare()
        }
    }

    /// The song belongs to the hive. Whoever goes to work has quiet.
    func endSong() { fade(players.keys.filter { $0.hasPrefix("song-") }, over: 0.8) }

    private func fade(_ files: [String], over length: TimeInterval) {
        for player in files.compactMap({ players[$0] }) where player.isPlaying {
            player.setVolume(0, fadeDuration: length)
            Task {
                try? await Task.sleep(for: .seconds(length + 0.1))
                if player.volume == 0 { player.pause() }   // unless it was started again
            }
        }
    }

    /// A finger on a button, a tab or a switch. At once or not at all: a late click is worse than none.
    func touch(_ name: Name = .tap) {
        guard mayPlay(Self.haveTouches) else { return }
        if players[name.file] == nil { load([name.file]) {} } else { start(name.file) }
    }

    /// The bee under the finger answers: how she is, in the pitch of her own.
    func buzz(_ agent: String, _ state: PaneState) { touch(.voice(state, of: agent)) }

    /// The page about the voices: the person asks to hear this one, whatever the switches say.
    func demonstrate(_ name: Name) {
        guard UIApplication.shared.applicationState == .active else { return }
        let file = name.file
        load([file]) { [weak self] in _ = self?.start(file) }
    }

    /// A key of the terminal, as the phone's own keyboard has one. A key is pressed often: it is ready before the first.
    func tap(isEnter: Bool = false) {
        guard mayPlay(Self.haveTouches) else { return }
        start((isEnter ? Name.enter : .key).file)
    }

    /// Before the first key is pressed: reading a file takes longer than a finger.
    func prepareKeys() {
        guard isOn(Self.haveTouches) else { return }
        load([Name.key.file, Name.enter.file]) {}
    }

    /// A tap goes in at once: the sound leaves with the scene.
    func leaveOpening() { fade(players.keys.filter { $0 == Name.opening.file || $0.hasPrefix("song-") }, over: 0.45) }

    /// Goes out softly. The next `play` begins at full strength again.
    func leave(_ name: Name) { fade([name.file], over: 0.45) }

    /// `ambient`: the silent switch counts, and music goes on.
    static func takeSession() { try? AVAudioSession.sharedInstance().setCategory(.ambient, options: .mixWithOthers) }

    /// Reading a file and waking the audio of the phone takes some ten milliseconds: never on the main thread.
    private func load(_ files: [String], then act: @escaping @MainActor () -> Void) {
        let missing = files.filter { players[$0] == nil }
        // Once, before the first sound. After that only TalkVoice changes it, and gives it back.
        if !isSet { isSet = true; Self.takeSession() }
        loader.async {
            let made = missing.compactMap { file -> (String, AVAudioPlayer)? in
                guard let url = Bundle.main.url(forResource: file, withExtension: "m4a"), let player = try? AVAudioPlayer(contentsOf: url) else { return nil }
                player.prepareToPlay()
                return (file, player)
            }
            Task { @MainActor in
                // Two calls may load the same file at once. The first player stays: it may be playing already.
                for (file, player) in made where Sounds.shared.players[file] == nil { Sounds.shared.players[file] = player }
                act()
            }
        }
    }
}

extension View {
    /// The touch on the row that opened this page is heard when the page comes. A gesture on the row itself could keep
    /// a link in a list from opening.
    func heardOpening() -> some View { task { Sounds.shared.touch() } }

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

    func sounds(_ phase: Stopping.Phase) -> some View {
        onChange(of: phase) { _, now in
            switch now {
            case .stopped: Sounds.shared.play(.sent)
            case .failed(.over), .failed(.question), .ready, .sending: break
            case .failed, .unsure, .goesOn: Sounds.shared.play(.failed)
            }
        }
    }

    /// The same for a message in the talk. `unsure` is asked for again by itself, so it makes no sound yet.
    /// Only what has arrived for certain sounds so: a message can also leave the field because nobody has answered.
    func sounds(_ arrival: TalkRoom.Arrival?) -> some View { onChange(of: arrival) { _, now in if now != nil { Sounds.shared.play(.sent) } } }

    func sounds(_ fate: TalkRoom.Fate?) -> some View {
        onChange(of: fate) { _, now in
            switch now {
            case .failed, .uncertain: Sounds.shared.play(.failed)
            default: break
            }
        }
    }
}
