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
        if (0xE0000...0xE007F).contains(v) || (0xE0100...0xE01EF).contains(v) { return true } // tags, VS supplement
        return false
    }
}

extension InboxReport {
    public enum Notice: Equatable, Sendable { case empty, incomplete }

    public var notice: Notice? {
        // HTTP 200 can still be a partial scan. Only a complete, error-free scan can give an all-clear.
        guard complete, errors.isEmpty else { return .incomplete }
        return items.isEmpty ? .empty : nil
    }
}
