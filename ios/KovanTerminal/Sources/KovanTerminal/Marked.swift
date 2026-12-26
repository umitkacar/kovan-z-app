/// One letter's place, with the lines counted from the oldest one that the engine keeps.
struct TextPlace: Equatable, Comparable {
    var line: Int, column: Int

    static func < (one: TextPlace, other: TextPlace) -> Bool {
        (one.line, one.column) < (other.line, other.column)
    }
}

/// What the person has marked, both ends included.
struct Marked: Equatable {
    enum End { case first, last }

    private(set) var first: TextPlace
    private(set) var last: TextPlace

    init(_ one: TextPlace, _ other: TextPlace) {
        (first, last) = one < other ? (one, other) : (other, one)
    }

    /// Moves one end. When it passes the other one they change their parts: the finger goes on with the end it holds.
    mutating func move(_ end: End, to place: TextPlace) -> End {
        let fixed = end == .first ? last : first
        self = Marked(fixed, place)
        return place < fixed ? .first : .last
    }

    /// The word at this place, or the one letter when it is none. A path, an address or a number is one word: that is
    /// what a person wants out of a terminal.
    /// - Parameter cells: one text for each column; the second column of a wide letter is empty.
    static func word(in cells: [String], at column: Int) -> ClosedRange<Int> {
        guard cells.indices.contains(column) else { return column...column }
        func isWide(_ index: Int) -> Bool { cells[index].unicodeScalars.contains { $0.value > 0x2E7F || $0.properties.isEmojiPresentation } }
        func isSecondHalf(_ index: Int) -> Bool { index > 0 && cells[index].isEmpty && isWide(index - 1) }
        /// The second half of a wide letter belongs to it; a cell without anything to nobody.
        func belongs(_ index: Int) -> Bool {
            if isSecondHalf(index) { return belongs(index - 1) }
            guard let letter = cells[index].unicodeScalars.first, letter.value != 0 else { return false }
            return letter.properties.isAlphabetic || letter.properties.numericType != nil || "-_./~:@%+=#?&\\".unicodeScalars.contains(letter)
        }
        let column = isSecondHalf(column) ? column - 1 : column
        guard belongs(column) else { return column...(column + 1 < cells.count && isSecondHalf(column + 1) ? column + 1 : column) }
        var low = column, high = column
        while low > 0, belongs(low - 1) { low -= 1 }
        while high + 1 < cells.count, belongs(high + 1) { high += 1 }
        // The point or colon at the end of a sentence is not a part of its last word.
        while high > low, ".:?".contains(cells[high]) { high -= 1 }
        return low...high
    }
}
