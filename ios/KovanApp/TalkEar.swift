import AVFoundation
import KovanKit
import Speech
import SwiftUI

/// Speaking instead of typing. The phone itself understands the words: without that nothing is heard at all, because the
/// sound never leaves the phone and is kept nowhere. The words go into the field and never further by themselves.
@MainActor
final class TalkEar: ObservableObject {
    enum Phase { case off, asking, listening, ending }
    enum Trouble { case notAllowed, noLanguage, notReady, noSound }

    @Published private(set) var phase = Phase.off
    /// Set back by whoever has said so.
    @Published var trouble: Trouble?
    /// The field with the words in it.
    private(set) var draft = ""

    private var words = SpokenWords(after: "")
    private var write: (String) -> Void = { _ in }
    private var engine: AVAudioEngine?
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var quiet: Task<Void, Never>?
    private enum End: Sendable { case no, over, failed }
    /// Each listening has its own number: a late word of an older one is not taken.
    private var turn = 0
    /// So long without a new word, and the microphone closes by itself.
    private static let patience = 8.0

    init() {
        #if os(iOS)
        NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.stop() }
        }
        #endif
    }

    func start(after draft: String, write: @escaping (String) -> Void) {
        guard phase == .off else { return }
        turn += 1
        phase = .asking
        let mine = turn
        Task {
            guard await Self.mayListen() else { return refuse(.notAllowed, of: mine) }
            guard mine == turn, phase == .asking else { return }
            let language = AppLanguage.now.code == "tr" ? "tr-TR" : "en-US"
            guard let ear = SFSpeechRecognizer(locale: Locale(identifier: language)), ear.supportsOnDeviceRecognition else { return refuse(.noLanguage, of: mine) }
            self.draft = draft
            self.write = write
            words = SpokenWords(after: draft)
            open(ear)
        }
    }

    /// The last words may still come, for a moment.
    func finish() {
        guard phase == .listening else { return stop() }
        phase = .ending
        closeMicrophone()
        request?.endAudio()
        wait(1.5)
    }

    /// At once, and nothing more goes into the field.
    func stop() {
        guard phase != .off else { return }
        turn += 1
        quiet?.cancel()
        task?.cancel()
        closeMicrophone()
        (task, request, quiet) = (nil, nil, nil)
        write = { _ in }
        phase = .off
        Sounds.shared.isQuiet = false
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        Sounds.takeSession()
        #endif
    }

    private func refuse(_ why: Trouble, of mine: Int) {
        guard mine == turn else { return }
        stop()
        trouble = why
    }

    private func open(_ ear: SFSpeechRecognizer) {
        Sounds.shared.isQuiet = true
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setCategory(.record, mode: .measurement, options: .duckOthers)
        // A headset that goes away takes its microphone along: nobody should speak into one that is not there any more.
        try? AVAudioSession.sharedInstance().setPrefersInterruptionOnRouteDisconnect(true)
        try? AVAudioSession.sharedInstance().setActive(true, options: .notifyOthersOnDeactivation)
        #endif
        let request = SFSpeechAudioBufferRecognitionRequest()
        request.requiresOnDeviceRecognition = true
        request.shouldReportPartialResults = true
        request.addsPunctuation = true
        let engine = AVAudioEngine()
        let format = engine.inputNode.outputFormat(forBus: 0)
        // Without a microphone the format is empty, and a tap on it would end the app.
        guard format.sampleRate > 0, format.channelCount > 0 else { return refuse(.noSound, of: turn) }
        Self.pour(engine.inputNode, format, into: request)
        engine.prepare()
        do { try engine.start() } catch {
            engine.inputNode.removeTap(onBus: 0)
            return refuse(.noSound, of: turn)
        }
        (self.engine, self.request) = (engine, request)
        let mine = turn
        task = Self.listen(ear, request) { [weak self] text, pause, end in
            Task { @MainActor in self?.heard(text, pause: pause, end: end, of: mine) }
        }
        phase = .listening
        wait(Self.patience)
    }

    private func heard(_ text: String?, pause: Bool, end: End, of mine: Int) {
        guard mine == turn, phase == .listening || phase == .ending else { return }
        if let text, !text.isEmpty {
            words.hear(text, pause: pause)
            if words.draft != draft {
                draft = words.draft
                write(draft)
                if phase == .listening { wait(Self.patience) }
            }
        }
        // With dictation switched off, or its language not loaded yet, the phone gives up at once: said, not swallowed.
        if end == .failed, phase == .listening, !words.hasWords { refuse(.notReady, of: mine) } else if end != .no { stop() }
    }

    private func wait(_ seconds: Double) {
        quiet?.cancel()
        quiet = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            guard !Task.isCancelled, let self else { return }
            if self.phase == .listening { self.finish() } else { self.stop() }
        }
    }

    private func closeMicrophone() {
        engine?.inputNode.removeTap(onBus: 0)
        engine?.stop()
        engine = nil
    }

    /// Both answers of the person. The phone asks once; afterwards they are changed in its settings.
    private static func mayListen() async -> Bool {
        guard await AVAudioApplication.requestRecordPermission() else { return false }
        return await withCheckedContinuation { done in
            SFSpeechRecognizer.requestAuthorization { done.resume(returning: $0 == .authorized) }
        }
    }

    // The next two are called back on threads of the phone, not on the one of the page.
    private nonisolated static func pour(_ node: AVAudioInputNode, _ format: AVAudioFormat, into request: SFSpeechAudioBufferRecognitionRequest) {
        node.installTap(onBus: 0, bufferSize: 1024, format: format) { sound, _ in request.append(sound) }
    }

    private nonisolated static func listen(_ ear: SFSpeechRecognizer, _ request: SFSpeechAudioBufferRecognitionRequest,
                                           heard: @escaping @Sendable (String?, Bool, End) -> Void) -> SFSpeechRecognitionTask {
        ear.recognitionTask(with: request) { result, error in
            // 1110: nobody has said anything. That is an end like any other.
            let end: End = error.map { ($0 as NSError).code == 1110 ? .over : .failed } ?? (result?.isFinal == true ? .over : .no)
            heard(result?.bestTranscription.formattedString, result?.speechRecognitionMetadata != nil, end)
        }
    }
}

/// The microphone in the field.
struct EarButton: View {
    let phase: TalkEar.Phase
    let tap: () -> Void

    var body: some View {
        Button(action: tap) {
            Image(systemName: phase == .listening ? "stop.fill" : "mic.fill")
                .font(.headline)
                .foregroundStyle(phase == .listening ? Theme.color(.honey) : Theme.textSecondary)
                .frame(width: 44, height: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(phase == .asking || phase == .ending)
        .accessibilityLabel(phase == .listening ? Text("Stop listening") : Text("Speak a message"))
    }
}

/// Above the field as long as the microphone is open: nobody should have to wonder.
struct ListeningNote: View {
    var body: some View {
        Label("Listening…", systemImage: "waveform")
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Theme.color(.honey))
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(Theme.accent.opacity(0.14))
            .background(Theme.background)
    }
}

/// Why nothing is heard, said once.
struct EarTrouble: ViewModifier {
    @Binding var trouble: TalkEar.Trouble?

    func body(content: Content) -> some View {
        content.alert(title, isPresented: Binding(get: { trouble != nil }, set: { if !$0 { trouble = nil } }), presenting: trouble) { why in
            #if canImport(UIKit)
            if why == .notAllowed {
                Button("Open the settings") {
                    if let place = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(place) }
                }
            }
            #endif
            Button("OK") {}
        } message: { why in
            switch why {
            case .notAllowed: Text("The microphone is not allowed. You can allow it in the settings of the phone.")
            case .noLanguage: Text("This phone cannot turn this language into text by itself, so it does not listen.")
            case .notReady: Text("Turn on dictation for this language in the keyboard settings of the phone, then try again.")
            case .noSound: Text("The microphone could not be opened. Another app may be using it.")
            }
        }
    }

    private var title: Text { Text("Speaking is not possible now") }
}
