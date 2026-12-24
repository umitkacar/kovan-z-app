import KovanKit
import SwiftUI

/// What an agent wrote: words to read, code that keeps its columns. No bubble, so that long answers get the
/// whole width; the person's own words are the ones in honey.
struct TalkBlocks: View {
    let blocks: [TalkText.Block]
    @State private var address: WebAddress?

    init(_ text: String) {
        blocks = TalkText.blocks(text)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                view(of: block)
            }
        }
        .font(.body)
        .foregroundStyle(Theme.textPrimary)
        .frame(maxWidth: .infinity, alignment: .leading)
        .textSelection(.enabled)
        // A tap on an address asks. Nothing in her words leads anywhere else.
        .environment(\.openURL, OpenURLAction { url in
            address = WebAddress(url.absoluteString)
            return .handled
        })
        .opens($address)
    }

    @ViewBuilder private func view(of block: TalkText.Block) -> some View {
        switch block {
        case .paragraph(let text):
            words(text)
        case .heading(let text):
            words(text).font(.headline).padding(.top, 4).accessibilityAddTraits(.isHeader)
        case .item(let mark, let level, let text):
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(verbatim: mark).monospacedDigit().foregroundStyle(Theme.color(.honey)) // the accent has 3.1:1 by day
                words(text)
            }
            .padding(.leading, CGFloat(level) * 16)
            .accessibilityElement(children: .combine)
        case .quote(let text):
            words(text)
                .foregroundStyle(Theme.textSecondary)
                .padding(.leading, 12)
                .overlay(alignment: .leading) { Capsule().fill(Theme.cellStroke).frame(width: 3) }
        case .code(_, let text):
            CodeCard(text: text)
        case .line:
            Rectangle().fill(Theme.cellStroke.opacity(0.5)).frame(height: 1).accessibilityHidden(true)
        }
    }

    private func words(_ text: String) -> some View {
        Text(Self.styled(text)).lineSpacing(3).fixedSize(horizontal: false, vertical: true)
    }

    /// Code inside a sentence stands on a cell, so that a file name reads as one thing.
    static func styled(_ text: String) -> AttributedString {
        var out = TalkText.inline(text)
        for run in out.runs where run.inlinePresentationIntent?.contains(.code) == true {
            out[run.range].font = .system(.callout, design: .monospaced)
            out[run.range].backgroundColor = Theme.cellFill
        }
        let words = String(out.characters)
        for (range, address) in WebAddress.all(in: words) {
            let start = out.characters.index(out.startIndex, offsetBy: words.distance(from: words.startIndex, to: range.lowerBound))
            let end = out.characters.index(start, offsetBy: words.distance(from: range.lowerBound, to: range.upperBound))
            out[start..<end].link = address.url
            out[start..<end].foregroundColor = Theme.color(.honey)
            out[start..<end].underlineStyle = .single
        }
        return out
    }
}

/// Code on dark ink in both themes, as in the terminal. It scrolls sideways and never wraps.
struct CodeCard: View {
    let text: String
    /// A command is shown with a prompt sign.
    var command = false

    private static let ink = Color(red: 0.055, green: 0.043, blue: 0.027)
    private static let letters = Color(red: 0.96, green: 0.92, blue: 0.84)

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                if command { Text(verbatim: "$").foregroundStyle(Color(red: 1, green: 0.76, blue: 0.28)).accessibilityHidden(true) }
                Text(verbatim: text).foregroundStyle(Self.letters).textSelection(.enabled)
            }
            .font(.system(.footnote, design: .monospaced))
            .fixedSize()
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Self.ink, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.5)))
    }
}
