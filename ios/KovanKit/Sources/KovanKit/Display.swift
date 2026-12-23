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

    static func unsafe(_ s: Unicode.Scalar) -> Bool {
        let v = s.value
        if v < 0x20 || (0x7F...0x9F).contains(v) { return true }         // C0, DEL, C1
        if (0x200B...0x200F).contains(v) || (0x202A...0x202E).contains(v) { return true } // zero width, bidi
        if (0x2060...0x2069).contains(v) || v == 0xFEFF { return true }   // word joiner, isolates, BOM
        if (0x180B...0x180F).contains(v) || (0xFE00...0xFE0F).contains(v) { return true } // variation selectors
        if [0x00AD, 0x034F, 0x061C, 0x115F, 0x1160, 0x2028, 0x2029, 0x3164, 0xFFA0, 0xFFFC].contains(v) { return true } // blank or invisible
        if (0xE0000...0xE007F).contains(v) || (0xE0100...0xE01EF).contains(v) { return true } // tags, VS supplement
        return false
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
