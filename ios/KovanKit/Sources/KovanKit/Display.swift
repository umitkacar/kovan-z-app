import Foundation

/// KOVAN text fields are data: `list` and `home --json` keep control and bidi characters.
/// Replace them before showing anything on screen.
public enum Display {
    public static func clean(_ text: String) -> String {
        var out = String.UnicodeScalarView()
        for s in text.unicodeScalars {
            if unsafe(s) {
                out.append(" ")
            } else {
                out.append(s)
            }
        }
        return String(out)
    }

    /// The text as it looks: without what cannot be seen, and with one space where there are several.
    public static func seen(_ text: String) -> String {
        clean(text).split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }

    /// What cannot be seen, or changes how the rest is seen. Asked of Unicode, so that no list here can be too short.
    static func unsafe(_ s: Unicode.Scalar) -> Bool {
        if s.properties.isDefaultIgnorableCodePoint { return true }     // zero width, bidi, joiners, selectors, tags, fillers
        switch s.properties.generalCategory {
        case .control, .format, .lineSeparator, .paragraphSeparator, .privateUse, .surrogate, .unassigned: return true
        default: break
        }
        return s.value == 0x2800 || (0xFFF9...0xFFFC).contains(s.value) // the empty braille cell, annotations, the object sign
    }
}

extension InboxItem {
    /// It stands still until the person does something. An agent that is done or has ended does not.
    public var isWaiting: Bool {
        kind != "pane" || needsReview || state == PaneState.blocked.rawValue || state == Self.turnFailed
    }

    /// Beside the states of a pane the Inbox has two of its own (docs/json-api.md of KOVAN, "inbox --json").
    static let turnFailed = "turn failed", unsentInput = "unsent input"

    /// How she looks in a list. Her word is always the item's own `state`: a list never hides an agent because
    /// it does not know her state.
    public var look: PaneLook {
        switch state {
        case Self.turnFailed: return PaneLook(state: .blocked, attention: false)
        case Self.unsentInput: return PaneLook(state: .idle, attention: false)
        default: return PaneLook(state: PaneState(rawValue: state) ?? .unknown, attention: false)
        }
    }
}

extension InboxReport {
    /// How many things stand still until the person does something: the number on the tab. An agent that has
    /// finished is good news and not a call, so she is in the list and not in the number.
    public var waiting: Int {
        items.filter(\.isWaiting).count
    }

    public enum Notice: Equatable, Sendable { case empty, incomplete }

    public var notice: Notice? {
        // HTTP 200 can still be a partial scan. Only a complete, error-free scan can give an all-clear.
        guard complete, errors.isEmpty else { return .incomplete }
        return items.isEmpty ? .empty : nil
    }
}
