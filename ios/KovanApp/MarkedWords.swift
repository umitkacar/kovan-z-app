import SwiftUI

extension AttributedString {
    /// Lets these words stand out wherever they stand, each letter of them on its own ground.
    mutating func mark(_ words: [String], ground: Color, letters: Color) {
        for word in words where !word.isEmpty {
            var rest = startIndex..<endIndex
            while let place = self[rest].range(of: word) {
                self[place].backgroundColor = ground
                self[place].foregroundColor = letters
                rest = place.upperBound..<endIndex
            }
        }
    }
}
