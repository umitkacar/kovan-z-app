import Foundation

/// Marks heaped on one letter are drawn over the lines above and below it. An alert is drawn by iOS, and a computer of before does not write
/// them out: a question with such a text is allowed by nobody, and a name comes without them. The numbers are those of the computer (`ask.py`), and more than every language needs.
enum Marks {
    /// Of those made for any script; of those that pile up; of all together. Counted when Unicode has put the letter together.
    static let most = (forAny: 1, piled: 3, all: 6)
    /// More than Unicode puts together with any letter. To sort them can take the square of their number, so nobody asks for it.
    static let heap = 32

    private static let anyScript: [ClosedRange<UInt32>] = [0x300...0x36F, 0x483...0x489, 0x1AB0...0x1AFF, 0x1DC0...0x1DFF, 0x20D0...0x20FF, 0xFE20...0xFE2F]
    /// One of them alone, or on its own letter, reaches the next line. `HIGH_RANGES` of the computer, word for word.
    private static let high = """
        08E8 1058-1059 105E-105F 1886 1B6B-1B73 1BE8 1BED-1BEE 1BF1 1C2F-1C32 1C36 1CD0-1CFF 2DE0-2DE1 2DE3-2DE6 2DE8-2DE9 \
        2DEB 2DEF-2DFF 302A-302D A8E0-A8FF A983 A988 A98A-A98B A98E A999 A9B8-A9BB A9BD-A9BE A9C0 A9C3-A9C5 A9D2-A9D3 AA31 \
        11180 111BD-111BE 114BF-114C0 115B2-115B5 115DC-115DD 11C92-11CA7 11CA9-11CB0 11CB2 12031 1D100-1D1FF 1E8D0-1E8D6
        """.split(separator: " ").map { its in
        let ends = its.split(separator: "-").compactMap { UInt32($0, radix: 16) }
        return ends[0]...ends[ends.count - 1]
    }
    private static func isHigh(_ sign: Unicode.Scalar) -> Bool { high.contains { $0.contains(sign.value) } }

    /// Khmer and Chakma hang a consonant under the one before it. A true word hangs two there; more go over the next line, and each letter has
    /// one mark alone.
    private struct Hung {
        private var count = 0, isNext = false
        private static let letters: [ClosedRange<UInt32>] = [0x1780...0x17B3, 0x11103...0x11126, 0x11144...0x11144, 0x11147...0x11147]
        private static let between: [ClosedRange<UInt32>] = [0x17B6...0x17D1, 0x17DD...0x17DD, 0x11100...0x11102, 0x11127...0x11132, 0x11134...0x11134, 0x11145...0x11146]

        /// False: this one is the third.
        mutating func takes(_ sign: Unicode.Scalar) -> Bool {
            if sign.value == 0x17D2 || sign.value == 0x11133 {
                if isNext { count = 0 }
                isNext = true
            } else if isNext, Self.letters.contains(where: { $0.contains(sign.value) }) {
                (count, isNext) = (count + 1, false)
            } else if isNext || !Self.between.contains(where: { $0.contains(sign.value) }) {
                (count, isNext) = (0, false)
            }
            return count < 3
        }
    }

    static func stayInTheirLine(_ text: String) -> Bool {
        var letter: Unicode.Scalar?, marks: [Unicode.Scalar] = [], hung = Hung()
        for sign in text.unicodeScalars {
            // Nearly everything ends here, so a long text costs nothing.
            if sign.isASCII {
                if !marks.isEmpty { guard may(letter, bear: marks) else { return false }; marks = [] }
                (letter, hung) = (sign, Hung())
                continue
            }
            if isHigh(sign) { return false }
            guard hung.takes(sign) else { return false }
            if isMark(sign) {
                marks.append(sign)
                if marks.count > heap { return false }
            } else {
                if !marks.isEmpty { guard may(letter, bear: marks) else { return false }; marks = [] }
                letter = sign
            }
        }
        return marks.isEmpty || may(letter, bear: marks)
    }

    /// The same words without what would leave their line. For a name: it stands beside things that it may not lie over.
    static func within(_ text: String) -> String {
        guard !stayInTheirLine(text) else { return text }
        var out = String.UnicodeScalarView(), letter: Unicode.Scalar?, marks: [Unicode.Scalar] = [], hung = Hung()
        func close() {
            if marks.count <= heap, !marks.isEmpty, may(letter, bear: marks) { out.append(contentsOf: marks) }
            marks = []
        }
        for sign in text.unicodeScalars {
            if isHigh(sign) {
                close()
                out.append(" ")
                (letter, hung) = (" ", Hung())
            } else if isMark(sign) {
                _ = hung.takes(sign)
                if marks.count <= heap { marks.append(sign) }
            } else {
                // The third that hangs stands beside the others.
                if !hung.takes(sign) { (hung, marks) = (Hung(), marks.dropLast()) }
                close()
                out.append(sign)
                letter = sign
            }
        }
        close()
        return String(out)
    }

    private static func isMark(_ sign: Unicode.Scalar) -> Bool { [.nonspacingMark, .spacingMark, .enclosingMark].contains(sign.properties.generalCategory) }

    private static func may(_ letter: Unicode.Scalar?, bear marks: [Unicode.Scalar]) -> Bool {
        var whole = String.UnicodeScalarView()
        if let letter { whole.append(letter) }
        whole.append(contentsOf: marks)
        let left = Array(String(whole).precomposedStringWithCanonicalMapping.unicodeScalars.dropFirst(letter == nil ? 0 : 1))
        let forAny = left.count { sign in anyScript.contains { $0.contains(sign.value) } }
        let isLetter = letter.map { [.uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter].contains($0.properties.generalCategory) } == true, isDigit = letter?.properties.numericType != nil
        guard forAny <= (isLetter || isDigit ? most.forAny : 0), left.count <= most.all,
              left.count(where: { $0.properties.canonicalCombiningClass != .notReordered }) <= most.piled,
              // The vowels of Thai and Lao have no class and stand in one place, and the long a of Tibetan goes down with each, also from within two others.
              left.count(where: { (0xE01...0xEFF).contains($0.value) }) <= 2, left.count(where: { [0xF71, 0xF77, 0xF79].contains($0.value) }) <= 2,
              !left.contains(where: { $0.properties.generalCategory == .enclosingMark }) else { return false }
        // The marks of a script stand on its own letters.
        return left.count == forAny || isLetter && letter?.isASCII == false
    }
}
