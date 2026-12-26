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
        return Marks.within(String(out))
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
