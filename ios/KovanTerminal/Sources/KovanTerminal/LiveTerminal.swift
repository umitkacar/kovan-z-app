import Foundation
import KovanKit
import Observation

/// The terminal of one agent as a screen needs it: opened when the first size is known, opened again when the line
/// breaks, and closed for good when she is gone.
@MainActor
@Observable
public final class LiveTerminal {
    public private(set) var phase = TerminalSession.Phase.opening
    /// Her pane on the computer, when the computer told it.
    public private(set) var pane: TerminalSize?
    /// The terminal of a plain shell: another program in front is no reason to close it. The computer ends it.
    public private(set) var isShell: Bool
    /// The line is broken for the moment, the picture is old, and the link is trying by itself.
    public private(set) var isWaiting = false
    /// The line was slow, and what was typed meanwhile was not sent.
    public private(set) var droppedKeys = false
    /// The line broke and another try is on its way by itself.
    public private(set) var isTryingAgain = false

    /// This computer can give her window the size of the glass.
    public private(set) var canFit = false
    /// Her window has the size of the glass now.
    public private(set) var isFitted = false
    /// Why it has not, when that was not the person's wish.
    public private(set) var fitRefusal: TerminalFit.Why?
    @ObservationIgnored private var wantsFit = false
    /// What the glass has room for without the keyboard, in the letters that the person chose.
    @ObservationIgnored private var glass: TerminalSize?
    /// The size that was asked for. It stays when the phone is turned or the letters grow: at each new width her
    /// program writes its last lines once more, and they stay in her history.
    @ObservationIgnored private var asked: TerminalSize?

    @ObservationIgnored let engine: any TerminalEngine
    @ObservationIgnored private let agent: AgentID
    @ObservationIgnored private let source: any AgentSource
    @ObservationIgnored private let pauses: [Duration]
    /// How long after her end one more look is taken.
    @ObservationIgnored private let secondLook: Duration
    @ObservationIgnored private var hasLookedAgain = false
    @ObservationIgnored private var session: TerminalSession?
    @ObservationIgnored private var size: TerminalSize?
    @ObservationIgnored private var visible = true
    @ObservationIgnored private var tries = 0
    /// When the phone gave up. Nil: it has not, or the page was closed.
    @ObservationIgnored private var lostAt: Date?
    /// It has tried once by itself since the last picture.
    @ObservationIgnored private var hasComeBack = false
    @ObservationIgnored private var opening: Task<Void, Never>?

    /// The person has sent off what they typed.
    @ObservationIgnored public var returned: (() -> Void)?

    /// For the canvas.
    @ObservationIgnored var keyPressed: (() -> Void)?

    /// - Parameter isShell: the computer said so before, when this terminal was open already.
    public convenience init(agent: AgentID, source: any AgentSource, isShell: Bool = false) {
        self.init(agent: agent, source: source, engine: SwiftTermEngine(), isShell: isShell)
    }

    init(agent: AgentID, source: any AgentSource, engine: any TerminalEngine, isShell: Bool = false, pauses: [Duration] = [.seconds(1), .seconds(2), .seconds(4)],
         secondLook: Duration = .milliseconds(1500)) {
        self.agent = agent
        self.source = source
        self.engine = engine
        self.isShell = isShell
        self.pauses = pauses
        self.secondLook = secondLook
#if canImport(UIKit)
        watchLetters()
#endif
    }

    /// False: the person can look and not type. The engine's own answers still go, or KOVAN's view would wait.
    public var takesKeys: Bool {
        get { engine.takesKeys }
        set { engine.takesKeys = newValue }
    }

#if canImport(UIKit)
    /// The ctrl of the bar.
    public var control = ControlKey.up { didSet { (engine as? SwiftTermEngine)?.control = control.isDown } }

    /// Opens or closes the phone's keyboard.
    public func keyboard(_ open: Bool) {
        guard let view = (engine as? SwiftTermEngine)?.view else { return }
        _ = open ? view.becomeFirstResponder() : view.resignFirstResponder()
    }

    private func watchLetters() {
        (engine as? SwiftTermEngine)?.letterTyped = { [weak self] in
            guard let self else { return }
            self.control.used()
            self.keyPressed?()
        }
    }
#endif

    /// Looks back on the computer, for this view alone.
    func turn(steps: Int, column: Int, row: Int) { engine.turn(steps: steps, column: column, row: row) }

    public func press(_ key: TerminalKey) {
        engine.press(key)
        keyPressed?()
    }

    /// The size the screen has room for. The first one opens the terminal.
    public func fit(_ size: TerminalSize) {
        guard size != self.size else { return }
        self.size = size
        // Once her pane told its size, that one counts and not the glass.
        if pane == nil {
            engine.resize(columns: size.columns, rows: size.rows)
            session?.resize(size)
        }
        if session == nil, opening == nil, phase == .opening { open() }
    }

    /// The person's wish, both ways.
    public func fitToPhone(_ wanted: Bool) {
        guard canFit, wanted != wantsFit, !wanted || glass != nil else { return }
        wantsFit = wanted
        fitRefusal = nil
        asked = wanted ? glass : nil
        session?.ask(fit: asked)
    }

    public func forgetFitRefusal() { fitRefusal = nil }

    func glass(_ size: TerminalSize) { glass = size }

    private func take(_ fit: TerminalFit?) {
        guard let fit else { return }
        canFit = true
        switch fit {
        // Opened anew: the computer has given the old size back meanwhile.
        case .possible: if wantsFit, visible, !isFitted { session?.ask(fit: asked) }
        case .on: isFitted = wantsFit
        // The wish stands. The word may also come late, when the person is back and has asked anew: then the answer follows.
        case .off(.unseen): isFitted = false
        case .off(let why):
            isFitted = false
            guard let why else { return }
            wantsFit = false
            fitRefusal = why
        }
    }

    public func show(_ visible: Bool) {
        self.visible = visible
        session?.show(visible)
        // The computer gives the old size back while nobody looks. Whoever comes back gets the fitted one again.
        if !visible { isFitted = false } else if wantsFit { session?.ask(fit: asked) }
        // What broke while nobody looked is opened when somebody does.
        if visible, phase == .ended(.lost) { again() }
    }

    public func forgetDroppedKeys() {
        session?.forgetDroppedKeys()
        droppedKeys = false
    }

    /// Whether another try can help: not when the computer refuses this phone or this kind of terminal.
    public var canOpenAgain: Bool {
        switch phase {
        case .ended(.lost), .ended(.other), .ended(.agentEnded), .ended(.paneChanged): true
        default: false
        }
    }

    /// The person asks for another try.
    public func again() {
        guard canOpenAgain, opening == nil || isTryingAgain else { return }
        opening?.cancel()
        tries = 0
        open(after: .zero) // so that the page says it, and shows no button meanwhile
    }

    /// A reading of this computer has arrived. `asked`: when it left. The phone had given up, and the computer is there again: then one more
    /// round goes without a tap. Behind it, without a picture, the person decides.
    public func computerAnswered(asked: Date) {
        guard phase == .ended(.lost), visible, opening == nil, !hasComeBack, let lostAt, asked > lostAt else { return }
        hasComeBack = true
        again()
    }

    /// She is gone, or the screen is.
    public func close(_ end: TerminalEnd = .lost) {
        opening?.cancel()
        opening = nil
        isTryingAgain = false
        let last = session
        session = nil   // first, so that its end is not taken for a broken line
        last?.close()
        phase = .ended(end)
        tries = pauses.count
        hasLookedAgain = true
        lostAt = nil
    }

    private func open(after pause: Duration? = nil) {
        guard let size else { return }
        isTryingAgain = pause != nil
        opening = Task { [weak self, agent, source, isShell] in
            if let pause { try? await Task.sleep(for: pause) }
            guard !Task.isCancelled else { return }
            let result: Result<any TerminalLink, Error>
            do { result = .success(try await source.terminal(of: agent, size: size, asShell: isShell)) } catch { result = .failure(error) }
            // Closed while the computer was still thinking: nobody would ever read this line.
            guard let self, !Task.isCancelled else {
                if case .success(let link) = result { link.close() }
                return
            }
            self.opening = nil
            self.isTryingAgain = false
            switch result {
            case .success(let link): self.start(link, opened: size)
            case .failure(KovanError.notFound): self.phase = .ended(.refused(.oldCore))
            case .failure: self.over(.lost)
            }
        }
    }

    private func start(_ link: any TerminalLink, opened: TerminalSize) {
        // The old picture stays until there is a new one: this line may only say again that she has ended.
        let session = TerminalSession(engine: engine, clears: true)
        self.session = session
        session.returned = { [weak self] in self?.returned?() }
        isFitted = false
        var known = 0
        session.changed = { [weak self, weak session] in
            guard let self, let session, session === self.session else { return }
            self.pane = session.pane ?? self.pane
            self.isShell = self.isShell || session.isShell
            self.droppedKeys = session.droppedKeys
            self.isWaiting = session.isWaiting
            if session.fitWords != known {
                known = session.fitWords
                self.take(session.fit)
            }
            switch session.phase {
            case .opening: break
            case .live:
                // Open alone is not back: a line that breaks before each picture would be tried for ever.
                if session.hasPicture { (self.tries, self.hasLookedAgain, self.hasComeBack, self.lostAt) = (0, false, false, nil) }
                self.phase = .live
            case .ended(let end):
                self.session = nil
                self.isFitted = false
                self.over(end)
            }
        }
        session.run(link)
        if pane == nil, let size, size != opened { session.resize(size) }
        if !visible { session.show(false) }
    }

    private func over(_ end: TerminalEnd) {
        phase = .ended(end)
        if end == .agentEnded, visible, !hasLookedAgain {
            // A program that stood in her place for a moment looks like an end. The computer opens only for the same
            // program as before, so one more look can bring back nobody else.
            hasLookedAgain = true
            return open(after: secondLook)
        }
        guard end == .lost, visible, tries < pauses.count else {
            if end == .lost, visible { lostAt = .now }
            return
        }
        tries += 1
        open(after: pauses[tries - 1])
    }
}
