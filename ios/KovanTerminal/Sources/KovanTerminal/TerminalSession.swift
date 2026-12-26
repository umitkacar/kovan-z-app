import Foundation
import KovanKit
import Observation

/// One opened terminal: the bytes of the computer into the engine, and what the engine makes back to the computer.
@MainActor
@Observable
public final class TerminalSession {
    public enum Phase: Equatable, Sendable {
        case opening
        case live
        /// Over. The last picture stays on the screen, and nothing that is typed goes anywhere.
        case ended(TerminalEnd)
    }

    public private(set) var phase = Phase.opening { didSet { if phase != oldValue { changed?() } } }
    /// Her pane on the computer, when the computer told it.
    public private(set) var pane: TerminalSize? { didSet { if pane != oldValue { changed?() } } }
    /// The terminal of a plain shell. It stays while programs come and go in it.
    public private(set) var isShell = false { didSet { if isShell != oldValue { changed?() } } }
    /// The line is broken for the moment, and the picture is old.
    public private(set) var isWaiting = false { didSet { if isWaiting != oldValue { changed?() } } }
    /// The first bytes are here. Before them the line has only said that it is open.
    @ObservationIgnored private(set) var hasPicture = false { didSet { if hasPicture != oldValue { changed?() } } }
    /// The line was slow, and what was typed meanwhile was thrown away.
    public private(set) var droppedKeys = false { didSet { if droppedKeys != oldValue { changed?() } } }
    @ObservationIgnored private var sight = Sight()
    @ObservationIgnored var changed: (() -> Void)?

    /// Nil: the computer has not said that it can.
    public private(set) var fit: TerminalFit? {
        didSet {
            fitWords += 1   // the same word twice is two answers: before a pause and after it
            changed?()
        }
    }
    @ObservationIgnored private(set) var fitWords = 0
    @ObservationIgnored private var paneAsked: TerminalSize?
    @ObservationIgnored private var noAnswer: Task<Void, Never>?
    @ObservationIgnored private let answerTime: Duration

    /// A key that waited longer was meant for a screen that is gone: "1" would answer the next question.
    public static let patience: Duration = .seconds(2)
    @ObservationIgnored private let patience: Duration
    @ObservationIgnored private var clears: Bool

    /// The person has sent off what they typed.
    @ObservationIgnored var returned: (() -> Void)?

    @ObservationIgnored private let engine: any TerminalEngine
    @ObservationIgnored private var link: (any TerminalLink)?
    @ObservationIgnored private var line: AsyncStream<Message>.Continuation?
    @ObservationIgnored private var writer: Task<Void, Never>?

    private enum Message: Sendable { case typed(Data, ContinuousClock.Instant, Date), answer(Data), size(TerminalSize), visible(Bool), fit(TerminalSize?) }

    /// - Parameter clears: the engine still shows an older picture, which goes when the first bytes of this one come.
    public init(engine: any TerminalEngine, clears: Bool = false, patience: Duration = TerminalSession.patience,
                answerTime: Duration = .seconds(4)) {
        self.clears = clears
        self.answerTime = answerTime
        self.patience = patience
        self.engine = engine
        engine.output = { [weak self] in self?.send($0) }
    }

    /// Reads the link until it ends. A session has one link; for a new one make a new session.
    public func run(_ link: any TerminalLink) {
        guard self.link == nil, phase == .opening else { return link.close() }
        self.link = link
        sight.saysPresent = link.saysPresent

        // Everything for the computer goes through one line with one reader. A task for each key could change their
        // order, and KOVAN reads the order: a key before or behind its question means another thing.
        let (messages, line) = AsyncStream<Message>.makeStream()
        self.line = line
        let patience = patience
        writer = Task { [weak self] in
            var goneBefore: ContinuousClock.Instant?
            for await message in messages {
                // A cancelled stream still gives out what it holds.
                guard !Task.isCancelled else { return }
                switch message {
                case .answer(let bytes): await link.type(bytes)
                case .typed(let bytes, let at, let pressed):
                    let now = ContinuousClock.now
                    // With one key too late, all that were typed until now go: half a line is worse than none.
                    if now - at > patience { goneBefore = now }
                    if let goneBefore, at <= goneBefore {
                        await self?.dropped()
                    } else {
                        // The moment of the press goes along: a line that stalls behind the phone is seen there.
                        await link.type(bytes, at: pressed)
                    }
                case .size(let size): await link.resize(size)
                case .visible(let visible): await link.show(visible)
                case .fit(let size): await link.fit(size)
                }
            }
        }
        Task { [weak self] in
            var drawn = 0, last = LastPicture()
            for await event in link.events {
                guard let self else { return link.close() }
                switch event {
                case .opened:
                    if self.phase == .opening { self.phase = .live }
                case .shell: self.isShell = true
                case .size(let size):
                    // At once and before anything else: the next bytes are made for it.
                    self.engine.resize(columns: size.columns, rows: size.rows)
                    self.pane = size
                case .waiting:
                    self.isWaiting = true
                case .present(let bytes): self.sight.present(at: bytes)
                case .fit(let fit):
                    self.answered(self.pane != self.paneAsked)
                    self.fit = fit
                case .bytes(let bytes):
                    guard !self.isOver else { return }
                    self.phase = .live
                    self.isWaiting = false
                    if self.clears {
                        self.clears = false
                        self.engine.clear()
                    }
                    self.engine.feed(last.take(bytes))
                    self.hasPicture = true
                    drawn += bytes.count
                    self.sight.drew(until: drawn)
                    await link.drawn(drawn)
                case .ended(let end):
                    return self.finish(end)
                }
            }
            self?.finish(.lost)   // the line broke without a word
        }
    }

    public func resize(_ size: TerminalSize) {
        engine.resize(columns: size.columns, rows: size.rows)
        line?.yield(.size(size))
    }

    /// Asks for her window in this size, or for the old one. No key leaves until the computer has answered and her
    /// program has drawn itself anew: it would answer a picture that is just going.
    public func ask(fit size: TerminalSize?) {
        guard !isOver, fit != nil else { return }
        paneAsked = pane
        sight.changes()
        line?.yield(.fit(size))
        noAnswer?.cancel()
        noAnswer = Task { [weak self, answerTime] in
            try? await Task.sleep(for: answerTime)
            guard let self, !Task.isCancelled else { return }
            self.answered(self.pane != self.paneAsked)
            self.fit = .off(.refused)
        }
    }

    private func answered(_ redraws: Bool) {
        noAnswer?.cancel()
        sight.changed(redraws: redraws)
    }

    public func show(_ visible: Bool) {
        sight.look(visible)
        line?.yield(.visible(visible))
    }

    public func close() { finish(.lost) }

    private var isOver: Bool { if case .ended = phase { true } else { false } }

    private func send(_ output: TerminalOutput) {
        guard phase == .live else { return }   // before the first picture there is nothing to answer
        switch output {
        case .typed(let bytes):
            guard sight.isFresh, !isWaiting else { return dropped() }
            line?.yield(.typed(bytes, .now, Date()))
            // The byte and not the key: some keyboards write the end of a line as text, and Ctrl+M is one as well.
            if bytes.contains(0x0D) || bytes.contains(0x0A) { returned?() }
        case .answer(let bytes): line?.yield(.answer(bytes))
        }
    }

    private func dropped() { droppedKeys = true }

    /// The person has seen it.
    public func forgetDroppedKeys() { droppedKeys = false }

    private func finish(_ end: TerminalEnd) {
        guard !isOver else { return }
        phase = .ended(end)
        writer?.cancel()   // keys that still wait were meant for an agent who is not there any more
        line?.finish()
        link?.close()
    }
}
