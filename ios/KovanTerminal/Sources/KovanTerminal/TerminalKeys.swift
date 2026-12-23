import Foundation

/// The keys a phone keyboard does not have.
public enum TerminalKey: Hashable, Sendable {
    case escape, tab, backTab, enter, up, down, left, right
    /// A plain character, such as the number of an answer.
    case character(Character)

    /// A program can ask for the other form of the arrow keys (DECCKM).
    public func bytes(applicationCursor: Bool = false) -> Data {
        let arrow = applicationCursor ? "\u{1B}O" : "\u{1B}["
        switch self {
        case .escape: return Data([0x1B])
        case .tab: return Data([0x09])
        case .enter: return Data([0x0D])
        case .backTab: return Data("\u{1B}[Z".utf8)
        case .up: return Data((arrow + "A").utf8)
        case .down: return Data((arrow + "B").utf8)
        case .right: return Data((arrow + "C").utf8)
        case .left: return Data((arrow + "D").utf8)
        case .character(let character): return Data(String(character).utf8)
        }
    }
}

/// The ctrl key of a phone: one tap holds it for the next key, a second tap locks it, a third lets go.
public enum ControlKey: Equatable, Sendable {
    case up, once, locked

    public var isDown: Bool { self != .up }

    public mutating func tap() {
        switch self {
        case .up: self = .once
        case .once: self = .locked
        case .locked: self = .up
        }
    }

    /// A key was pressed with it.
    public mutating func used() { if self == .once { self = .up } }
}
