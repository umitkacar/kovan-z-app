import KovanKit

/// The address under a finger. A long one goes on in the next line: the terminal has broken it at its edge, and the last cell of
/// one line and the first of the next are both full.
/// - Parameter cells: one text for each column of a line; the second column of a wide letter is empty.
func address(at place: TextPlace, cells: (Int) -> [String]) -> WebAddress? {
    func letters(_ line: Int) -> [String] {
        let row = cells(line)
        return row.indices.map { i in
            if row[i].isEmpty { return i > 0 && row[i - 1].unicodeScalars.first.map { $0.value > 0x2E7F } == true ? "" : " " }
            return row[i].unicodeScalars.first?.value == 0 ? " " : row[i]
        }
    }
    func isFull(_ letter: String?) -> Bool { letter.map { $0 != " " } ?? false }
    let own = letters(place.line)
    guard own.indices.contains(place.column) else { return nil }
    var before: [[String]] = [], after: [[String]] = []
    var edge = own
    while before.count < mostLines, isFull(edge.first), place.line - before.count > 0 {
        let row = letters(place.line - before.count - 1)
        guard isFull(row.last) else { break }
        before.insert(row, at: 0)
        edge = row
    }
    edge = own
    while after.count < mostLines, isFull(edge.last) {
        let row = letters(place.line + after.count + 1)
        guard isFull(row.first) else { break }
        after.append(row)
        edge = row
    }
    let all = before.joined() + own + after.joined()
    let finger = before.joined().count + place.column
    let text = all.joined()
    // How many letters stand before the finger.
    let under = text.index(text.startIndex, offsetBy: min(all[..<finger].joined().count, max(0, text.count - 1)))
    return WebAddress.all(in: text).first { $0.range.contains(under) }?.address
}

/// So many lines are looked at in each direction.
private let mostLines = 12
