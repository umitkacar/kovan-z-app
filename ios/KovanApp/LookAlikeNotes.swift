import KovanKit
import SwiftUI

/// Says in words which word is not what it seems. It forbids nothing: nobody can tell from here what was meant.
struct LookAlikeNotes: View {
    let look: LookAlikes

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(look.known.indices, id: \.self) { index in
                let one = look.known[index]
                Label {
                    // Both spellings look the same on the glass, so the letters themselves are named, each apart.
                    one.script == .other
                        ? Text("“\(one.reads)” is not what it seems. These signs only look alike: \(apart(one.letters))", comment: "What a person reads, and the signs in it that are others")
                        : Text("“\(one.reads)” is not what it seems. These letters come from another alphabet: \(apart(one.letters))", comment: "What a person reads, and the letters in it that are others")
                } icon: { Image(systemName: "exclamationmark.triangle.fill") }
            }
            if look.hasUnreadable {
                Label { Text("A word here reads as something else than it is. Look at it at the computer.") } icon: { Image(systemName: "exclamationmark.triangle.fill") }
            }
        }
        .font(.footnote.weight(.semibold))
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityElement(children: .combine)
    }

    private func apart(_ letters: String) -> String { letters.map(String.init).joined(separator: " ") }
}
