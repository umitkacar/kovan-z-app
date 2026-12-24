import Foundation
import SwiftTerm
#if canImport(UIKit)
import UIKit
public typealias PlatformView = UIView
#else
import AppKit
public typealias PlatformView = NSView
#endif

/// SwiftTerm behind `TerminalEngine`. No other file imports it.
@MainActor
public final class SwiftTermEngine: TerminalEngine {
    public var output: ((TerminalOutput) -> Void)?

    /// The view to put on the screen.
    public var view: PlatformView { screen }

    private let screen: Screen
    private let host = Host()
#if canImport(UIKit)
    /// The same terminal once more, for the lines above the picture. A view draws exactly as many rows as the pane
    /// has; on a phone that stands upright the glass is often taller than that. It says nothing and takes nothing.
    private let second: Screen
    private let silent = Host()
#endif

    public init(columns: Int = 80, rows: Int = 24, scrollback: Int = 2_000) {
        screen = Screen(frame: .zero, options: Self.options(columns: columns, rows: rows, scrollback: scrollback))
#if canImport(UIKit)
        second = Screen(frame: .zero, options: Self.options(columns: columns, rows: rows, scrollback: scrollback))
        second.terminalDelegate = silent
        second.takesKeys = false
        second.allowMouseReporting = false
        second.isUserInteractionEnabled = false
        second.accessibilityElementsHidden = true
        second.inputAccessoryView = nil
        second.font = .monospacedSystemFont(ofSize: Self.letters, weight: .regular)
#endif
        screen.heard = { [weak self] in Self.lastWords(of: self?.rows ?? []) }
        screen.answer = { [weak self] in self?.output?(.answer($0)) }
        host.typed = { [weak self] in self?.output?(.typed($0)) }
        screen.terminalDelegate = host
        // A finger moves the picture. As a mouse it would type into the pane.
        screen.allowMouseReporting = false
#if canImport(UIKit)
        screen.font = .monospacedSystemFont(ofSize: Self.letters, weight: .regular)
        // The bar of the app has the keys. The engine's own bar would come with the keyboard and lie over it.
        screen.inputAccessoryView = nil
#endif
    }

    public func feed(_ bytes: Data) {
        let bytes = Array(bytes)[...]
        screen.feed(byteArray: bytes)
#if canImport(UIKit)
        second.feed(byteArray: bytes)
#endif
    }

    /// RIS: colours, modes and the picture begin again.
    public func clear() { feed(Data("\u{1B}c".utf8)) }

    public var takesKeys: Bool {
        get { host.takesKeys }
        set {
            host.takesKeys = newValue
            screen.takesKeys = newValue
        }
    }

    public func press(_ key: TerminalKey) {
        host.hand(on: key.bytes(applicationCursor: screen.terminalInputStateSnapshot()?.applicationCursor ?? false))
    }

    public func turn(steps: Int, column: Int, row: Int) {
        guard steps != 0 else { return }
        host.hand(on: Wheel.report(steps: steps, column: column, row: row))
    }

    public func resize(columns: Int, rows: Int) {
        screen.resize(cols: max(2, columns), rows: max(1, rows))
#if canImport(UIKit)
        second.resize(cols: max(2, columns), rows: max(1, rows))
#endif
    }

    public var rows: [String] {
        let lines = screen.terminalContentSnapshot(region: .history(maximumScrollbackRows: 0))?.rows ?? []
        return lines.map { line in
            var text = line.text
            while text.last == " " { text.removeLast() }
            return text
        }
    }

    /// What a voice says of the picture: its last eight lines that hold a word. Frames and rules are lines too, and nobody wants to hear them.
    static func lastWords(of rows: [String]) -> String {
        rows.filter { $0.contains { $0.isLetter || $0.isNumber } }.suffix(8).map { $0.trimmingCharacters(in: .whitespaces) }.joined(separator: "\n")
    }

#if canImport(UIKit)
    var name: String? {
        get { screen.accessibilityLabel }
        set { screen.accessibilityLabel = newValue }
    }
#endif

    /// The picture cell by cell, for the tests that hold it against the one of the computer.
    var picture: TerminalContentSnapshot? { screen.terminalContentSnapshot(region: .history(maximumScrollbackRows: 0)) }

    /// As the keyboard and the key bar do it.
    func type(_ text: String) { screen.send(txt: text) }

#if canImport(UIKit)
    /// The part of the view that the canvas needs.
    var terminal: UIScrollView { screen }
    var cell: CGSize {
        guard let size = screen.terminalInputStateSnapshot()?.dimensions, size.cols > 0, size.rows > 0 else { return .zero }
        let all = screen.getOptimalFrameSize()
        return CGSize(width: all.width / CGFloat(size.cols), height: all.height / CGFloat(size.rows))
    }
    /// Where the cursor stands in the picture, as the last bytes have put it. The drawn one comes a frame later, and
    /// not at all when the view changes its size in between.
    var cursor: (column: Int, row: Int) {
        if let at = screen.source?.getCursorLocation() { return (at.x, at.y) }
        guard cell.width > 0, cell.height > 0 else { return (0, 0) }
        return (Int(screen.caretFrame.minX / cell.width), Int((screen.caretFrame.minY - screen.contentOffset.y) / cell.height))
    }

    /// The one size of the letters. Larger and smaller is the business of the canvas: another font would divide the
    /// view into another number of columns, and the picture would break until the computer sends a new one.
    static let letters: CGFloat = 12

    /// Called after each frame that changed something.
    var drawn: (() -> Void)? {
        get { host.drawn }
        set {
            host.drawn = newValue
            silent.drawn = newValue
            second.notifyUpdateChanges = newValue != nil
            screen.notifyUpdateChanges = newValue != nil
        }
    }

    /// The view for the lines above.
    var older: UIScrollView { second }

    /// Shows the picture from this line on, counted from the oldest one.
    func show(line: Int) { screen.scrollTo(row: line, notifyAccessibility: false) }
    func showOlder(line: Int) { second.scrollTo(row: line, notifyAccessibility: false) }

    /// The texts of one line, a cell each. `last`: the first line of the picture.
    func cells(of line: Int, last: Int) -> [String] {
        guard let now = screen.terminalContentSnapshot(region: .history(maximumScrollbackRows: 0)) else { return [] }
        let row = now.liveTopRow - last + line
        return screen.terminalContentSnapshot(region: .rows(row..<row + 1))?.rows.first?.cells.map(\.text) ?? []
    }

    /// Both views show it, and the engine reads its text: a line that was broken only for want of room comes whole.
    func mark(_ marked: Marked?) {
        for view in [screen, second] {
            guard let marked else {
                view.selectNone()
                continue
            }
            view.setSelectionRange(start: Position(col: marked.first.column, row: marked.first.line),
                                   end: Position(col: marked.last.column + 1, row: marked.last.line))
        }
    }

    /// The engine forgets it when the size changes.
    var hasForgottenMark: Bool { !screen.selectionActive || !second.selectionActive }
    var markedText: String? { screen.getSelection() }

    func paintMark(_ paper: UIColor, ink: UIColor) {
        for view in [screen, second] {
            view.selectedTextBackgroundColor = paper
            view.selectedTextForegroundColor = ink
            view.selectionHandleColor = .clear   // the canvas has handles of its own, large enough for a finger
        }
    }

    /// The engine selects by itself only while the phone's keyboard is open. The canvas does it instead, for everybody.
    func letTapsWait(for other: UIGestureRecognizer) {
        for case let tap as UITapGestureRecognizer in (screen.gestureRecognizers ?? []) + (older.gestureRecognizers ?? []) { tap.require(toFail: other) }
    }

    func leaveSelectingToTheCanvas() {
        for gesture in screen.gestureRecognizers ?? [] {
            if gesture is UILongPressGestureRecognizer || (gesture as? UITapGestureRecognizer).map({ $0.numberOfTapsRequired > 1 }) == true {
                gesture.isEnabled = false
            }
        }
    }

    /// Called after a letter of the keyboard was sent, so that a ctrl for one key can let go.
    var letterTyped: (() -> Void)? {
        get { screen.letterTyped }
        set { screen.letterTyped = newValue }
    }

    /// The ctrl of the bar, for the letters of the phone's keyboard.
    var control: Bool {
        get { screen.control }
        set { screen.control = newValue }
    }

    func paint(ink: UIColor, paper: UIColor, cursor: UIColor) {
        for view in [screen, second] {
            view.nativeForegroundColor = ink
            view.nativeBackgroundColor = paper
            view.caretColor = cursor
        }
    }
#endif

    /// What a pane may ask of the phone is a picture made of text. Pictures, links and the clipboard stay out:
    /// memory for them would be chosen by whoever prints into the pane.
    private static func options(columns: Int, rows: Int, scrollback: Int) -> TerminalOptions {
        TerminalOptions(
            cols: columns, rows: rows, scrollback: scrollback, enableSixelReported: false,
            kittyGraphics: .init(storageLimitBytesPerScreen: 0, maximumImageDimension: 0, maximumImageBytes: 0),
            inlineImages: .init(maximumPixelDimension: 0, maximumDecodedBytes: 0),
            maximumOscBytes: 64 * 1024, kittyClipboardPolicy: [], enableOsc8Hyperlinks: false)
    }
}

/// SwiftTerm's view with our rule for its replies.
private final class Screen: TerminalView {
    /// For whoever does not see it: the name of the picture, and its last lines when they are asked for.
    var heard: (() -> String)?
#if canImport(UIKit)
    override var accessibilityValue: String? { get { heard?() } set {} }
#endif
    var answer: ((Data) -> Void)?
    var takesKeys = true

#if canImport(UIKit)
    var control = false
    var letterTyped: (() -> Void)?

    /// Who may only look gets no keyboard.
    override var canBecomeFirstResponder: Bool { takesKeys && super.canBecomeFirstResponder }

    /// The terminal behind the view. SwiftTerm names it only to those who listen.
    nonisolated(unsafe) private(set) weak var source: Terminal?

    nonisolated override func sizeChanged(source: Terminal) {
        self.source = source
        super.sizeChanged(source: source)
    }

    override func insertText(_ text: String) {
        controlModifier = control
        super.insertText(text)
        controlModifier = false
        letterTyped?()
    }
#endif

    /// The engine's own replies. SwiftTerm hands them on in a later turn of the main queue, where a key that was
    /// pressed after them can overtake them; the view on the computer would then judge a paste by the wrong mode.
    /// Everything is fed on the main actor, so they can leave at once.
    nonisolated override func send(source: Terminal, data: ArraySlice<UInt8>) {
        guard let passed = ViewAnswer.passed(data) else { return }
        let bytes = Data(passed)
        MainActor.assumeIsolated { answer?(bytes) }
    }
}

/// What the view may do outside of itself: hand on what was typed, and nothing else.
@MainActor
private final class Host: TerminalViewDelegate {
    var typed: ((Data) -> Void)?
    /// A frame was drawn. Only now do the cursor and the number of lines stand where the bytes have put them.
    var drawn: (() -> Void)?

    var takesKeys = true

    func send(source: TerminalView, data: ArraySlice<UInt8>) { hand(on: Data(data)) }

    func hand(on bytes: Data) {
        guard takesKeys else { return }
        typed?(bytes)
    }

    // A program in the pane asks for these. The clipboard would let it replace what the person copied.
    func clipboardCopy(source: TerminalView, content: Data) {}
    func clipboardRead(source: TerminalView) -> Data? { nil }
    func requestOpenLink(source: TerminalView, link: String, params: [String: String]) {}
    func setTerminalTitle(source: TerminalView, title: String) {}
    func hostCurrentDirectoryUpdate(source: TerminalView, directory: String?) {}
    func notification(source: TerminalView, title: String, body: String) {}
    func bell(source: TerminalView) {}
    func sizeChanged(source: TerminalView, newCols: Int, newRows: Int) {}
    func scrolled(source: TerminalView, position: Double) { drawn?() }
    func rangeChanged(source: TerminalView, startY: Int, endY: Int) { drawn?() }
}
