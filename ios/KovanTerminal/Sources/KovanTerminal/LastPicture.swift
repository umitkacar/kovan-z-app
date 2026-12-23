import Foundation

/// Keeps the last picture when KOVAN's view closes.
///
/// A view that goes puts back the screen that was there before it, which is an empty one, and the sentence "this is her
/// last picture" would stand over nothing. What comes from that word on is not drawn. A pane cannot say the word: KOVAN
/// sends its cells and not what the program printed.
struct LastPicture {
    private static let leaves = Array("\u{1B}[?1049l".utf8)

    private var isClosed = false
    /// The beginning of the word at the end of a piece. An engine could do nothing with it alone either.
    private var held: [UInt8] = []

    /// What of these bytes is to be drawn.
    mutating func take(_ bytes: Data) -> Data {
        guard !isClosed else { return Data() }
        let all = held + Array(bytes), word = Self.leaves
        held = []
        var from = 0
        while let start = all[from...].firstIndex(of: 0x1B) {
            let piece = all[start..<min(start + word.count, all.count)]
            if piece.elementsEqual(word) {
                isClosed = true
                return Data(all[..<start])
            }
            if start + piece.count == all.count, word.starts(with: piece) {
                held = Array(piece)
                return Data(all[..<start])
            }
            from = start + 1
        }
        return Data(all)
    }
}
