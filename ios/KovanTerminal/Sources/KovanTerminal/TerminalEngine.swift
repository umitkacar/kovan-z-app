import Foundation

/// What the app needs from a terminal engine, and nothing of the engine itself.
///
/// The computer runs KOVAN's own view of an agent's pane and sends its bytes here. The engine keeps the picture and
/// makes bytes for the computer: what the person typed, and the answers to the view's questions.
@MainActor
public protocol TerminalEngine: AnyObject {
    /// What goes to the computer, in the order in which it was made. Typed keys and answers share this one way on
    /// purpose: the view tells from the order of the two which keys were made before a change of its paste mode.
    var output: ((TerminalOutput) -> Void)? { get set }

    /// Bytes from the computer. An answer to a question in them has left through `output` when this returns.
    func feed(_ bytes: Data)

    /// The size of the view on the computer. The pane behind it keeps its own size.
    func resize(columns: Int, rows: Int)

    /// Everything away: a new view begins with an empty screen.
    func clear()

    /// Whether what the person types goes to the computer. The answers to the view's questions always do.
    var takesKeys: Bool { get set }

    /// A key of the bar, in the form that the program asked for.
    func press(_ key: TerminalKey)

    /// The wheel of a mouse, as a report and never as a key. Positive steps lead to older lines.
    func turn(steps: Int, column: Int, row: Int)

    /// The visible rows as text, without the spaces at their ends.
    var rows: [String] { get }
}

public enum TerminalOutput: Equatable, Sendable {
    /// By the person. Too late it would mean another thing.
    case typed(Data)
    /// By the engine, to a question of KOVAN's view, which waits for it.
    case answer(Data)

    public var bytes: Data {
        switch self { case .typed(let bytes), .answer(let bytes): bytes }
    }
}

/// The questions of KOVAN's view, and the only words that go to the computer without the person.
///
/// Whatever a program prints reaches the engine, also a question made to put bytes into the pane: where the cursor is,
/// which colours are set, what the clipboard holds. An engine answers dozens of them by itself. None of that leaves the
/// phone; KOVAN's own view asks three things and gets these answers.
enum ViewAnswer {
    /// "I have worked off everything before this": the answer to ESC [5n.
    static let done = Array("\u{1B}[0n".utf8)
    /// The state of paste marks: the answer to ESC [?2004$p.
    static let pasteMarks = (0...4).map { Array("\u{1B}[?2004;\($0)$y".utf8) }

    /// "A swipe does not become arrow keys": the answer to ESC [?1007$p. It is always this one, whatever a program has
    /// set, because on the phone a finger only moves the picture.
    static let noArrowsForSwipes = Array("\u{1B}[?1007;2$y".utf8)
    private static let swipes = (0...4).map { Array("\u{1B}[?1007;\($0)$y".utf8) }

    /// What goes out for a reply of the engine. Nil: nothing.
    static func passed(_ reply: some Sequence<UInt8>) -> [UInt8]? {
        let bytes = Array(reply)
        if swipes.contains(bytes) { return noArrowsForSwipes }
        return bytes == done || pasteMarks.contains(bytes) ? bytes : nil
    }
}
