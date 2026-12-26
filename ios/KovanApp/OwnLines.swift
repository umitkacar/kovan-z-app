import SwiftUI

/// Words that somebody else has written, each line drawn within its own edges. A letter can bear marks without end, and some letters are higher
/// than their line: drawn as usual they lie over the lines above and below, and over whatever stands there.
struct OwnLines: View {
    let words: Text
    /// One picture of many lines would be larger than a phone can draw.
    private static let together = 12

    init(_ words: Text) { self.words = words }

    var body: some View {
        words
            .fixedSize(horizontal: false, vertical: true)
            .hidden()
            .overlayPreferenceValue(Text.LayoutKey.self) { layouts in
                // Without a word about the lines they are drawn as any text: never an empty field with an answer beside it.
                if layouts.allSatisfy({ $0.layout.isEmpty }) { words.fixedSize(horizontal: false, vertical: true) }
                GeometryReader { place in
                    let lines = layouts.flatMap { one in one.layout.map { (line: $0, at: place[one.origin]) } }
                    ForEach(Array(stride(from: 0, to: lines.count, by: Self.together)), id: \.self) { first in
                        let some = lines[first..<min(first + Self.together, lines.count)]
                        let box = some.reduce(CGRect.null) { $0.union(Self.box($1.line, at: $1.at)) }
                        Canvas { context, _ in
                            for one in some {
                                var own = context
                                own.translateBy(x: one.at.x - box.minX, y: one.at.y - box.minY)
                                own.clip(to: Path(one.line.typographicBounds.rect))
                                own.draw(one.line)
                            }
                        }
                        .frame(width: box.width, height: box.height)
                        .offset(x: box.minX, y: box.minY)
                    }
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(words)
            .accessibilityAddTraits(.isStaticText)
    }

    private static func box(_ line: Text.Layout.Line, at: CGPoint) -> CGRect { line.typographicBounds.rect.offsetBy(dx: at.x, dy: at.y) }
}
