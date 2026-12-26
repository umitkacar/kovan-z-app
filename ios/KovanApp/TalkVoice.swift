import AVFoundation
import KovanKit
import NaturalLanguage
import SwiftUI

/// Reads an answer aloud with a voice of the phone itself, never with one of another app. Nothing leaves the phone.
@MainActor
final class TalkVoice: NSObject, ObservableObject {
    /// The item that is being read.
    @Published private(set) var reading: String?
    /// The phone has no voice of its own for the language of the answer. Set back by whoever has said so.
    @Published var hasNoVoice = false
    private let mouth = AVSpeechSynthesizer()
    /// What is being read now. An older piece may still say that it was stopped.
    private var pieces: [AVSpeechUtterance] = []

    override init() {
        super.init()
        mouth.delegate = self
        #if os(iOS)
        // A call, or another app that takes the sound: she is silent then, and does not begin again by herself.
        NotificationCenter.default.addObserver(self, selector: #selector(interrupted), name: AVAudioSession.interruptionNotification, object: nil)
        #endif
    }

    func read(_ text: String, of item: String) {
        stop()
        // Without a voice the phone would take the one that is set for everything, and that can be another app's.
        guard let voice = Self.voice(for: text) else { return hasNoVoice = true }
        let pieces = TalkText.spoken(text).map { piece -> AVSpeechUtterance in
            switch piece {
            case .words(let words): return AVSpeechUtterance(string: words)
            case .code: return AVSpeechUtterance(string: Self.codeWords(voice.language))
            }
        }
        guard !pieces.isEmpty else { return }
        for piece in pieces {
            piece.voice = voice
            piece.postUtteranceDelay = 0.15
        }
        #if os(iOS)
        // Music gets quieter meanwhile. The person asked for it, so the silent switch does not keep it back.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio, options: .duckOthers)
        // Headphones that go away are an interruption then. Else iOS reads on over the speaker, for the whole room.
        try? AVAudioSession.sharedInstance().setPrefersInterruptionOnRouteDisconnect(true)
        try? AVAudioSession.sharedInstance().setActive(true)
        #endif
        Sounds.shared.isQuiet = true
        self.pieces = pieces
        reading = item
        pieces.forEach(mouth.speak)
    }

    func stop() {
        guard reading != nil else { return }
        pieces = []
        mouth.stopSpeaking(at: .immediate)
        finished()
    }

    #if os(iOS)
    @objc private nonisolated func interrupted() { Task { @MainActor in stop() } }
    #endif

    /// One piece came to its end, or the phone took it away.
    private func ended(_ piece: ObjectIdentifier, whole: Bool) {
        guard pieces.contains(where: { ObjectIdentifier($0) == piece }) else { return }
        if !whole { stop() } else if pieces.last.map(ObjectIdentifier.init) == piece {
            pieces = []
            finished()
        }
    }

    private func finished() {
        reading = nil
        Sounds.shared.isQuiet = false
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        Sounds.takeSession()
        #endif
    }

    /// The language of the answer, not of the app: a Turkish voice cannot read English, nor the other way round.
    private static func voice(for text: String) -> AVSpeechSynthesisVoice? {
        let words = TalkText.spoken(text).compactMap { if case .words(let words) = $0 { words } else { nil } }.joined(separator: "\n")
        let ear = NLLanguageRecognizer()
        ear.languageConstraints = [.turkish, .english]
        ear.processString(words)
        let language = ear.dominantLanguage == .turkish ? "tr-TR" : ear.dominantLanguage == .english ? "en-US" : AppLanguage.now.code == "tr" ? "tr-TR" : "en-US"
        let all = AVSpeechSynthesisVoice.speechVoices() + [AVSpeechSynthesisVoice(language: language)].compactMap { $0 }
        let best = SpeakingVoice.best(of: all.map { .init(id: $0.identifier, language: $0.language, quality: $0.quality.rawValue) }, for: language)
        return all.first { $0.identifier == best?.id }
    }

    /// Said by the voice of the answer, so it is in her language and not in that of the app.
    private static func codeWords(_ language: String?) -> String {
        language?.hasPrefix("tr") == true ? "Kod ekranda." : "The code is on the screen."
    }
}

extension TalkVoice: AVSpeechSynthesizerDelegate {
    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        let piece = ObjectIdentifier(utterance)
        Task { @MainActor in ended(piece, whole: true) }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        let piece = ObjectIdentifier(utterance)
        Task { @MainActor in ended(piece, whole: false) }
    }
}

/// Above the text field as long as anything is read: the words may have left the glass, or newer ones came.
struct ReadingNote: View {
    let stop: () -> Void

    var body: some View {
        Button(action: stop) {
            Label("Stop reading", systemImage: "stop.fill")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.color(.honey))
                .frame(maxWidth: .infinity, minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .background(Theme.accent.opacity(0.14))
        .background(Theme.background)
    }
}

/// Under her newest words: hear them, or take them along.
struct AnswerButtons: View {
    let text: String
    let isReading: Bool
    let read: () -> Void
    @State private var copied = false
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        (textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 22))) {
            Button(action: read) {
                look(isReading ? Text("Stop reading") : Text("Read aloud"), isReading ? "stop.fill" : "speaker.wave.2")
            }
            Button {
                #if canImport(UIKit)
                UIPasteboard.general.string = TalkText.copied(text)
                #endif
                copied = true
            } label: {
                look(copied ? Text("Copied") : Text("Copy"), copied ? "checkmark" : "doc.on.doc")
            }
        }
        .buttonStyle(.plain)
        .task(id: copied) {
            guard copied else { return }
            try? await Task.sleep(for: .seconds(2))
            copied = false
        }
    }

    private func look(_ words: Text, _ symbol: String) -> some View {
        Label { words } icon: { Image(systemName: symbol) }
            .font(.footnote.weight(.semibold))
            .foregroundStyle(Theme.color(.honey))
            .frame(minHeight: 44)
            .contentShape(Rectangle())
    }
}
