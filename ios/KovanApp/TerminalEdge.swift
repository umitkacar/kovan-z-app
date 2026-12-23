import KovanKit
import SwiftUI

/// A phone on its side keeps a strip free beside its camera. The way back and the agent live there, above and below
/// the camera, so the terminal has every row and every column of the rest.
struct TerminalEdge<Content: View>: View {
    let isOn: Bool
    let name: String
    let pane: Pane?
    let back: () -> Void
    @ViewBuilder let content: Content

    /// A phone without that strip gives a narrow one.
    private static var narrowest: CGFloat { 48 }

    var body: some View {
        GeometryReader { room in
            let free = room.safeAreaInsets.leading, width = max(free, Self.narrowest)
            content
                .padding(.leading, isOn ? width - free : 0)
                .overlay(alignment: .topLeading) {
                    if isOn { strip.frame(width: width, height: room.size.height).offset(x: -free) }
                }
        }
        .background((isOn ? Ink.paper : Theme.background).ignoresSafeArea())
    }

    private var strip: some View {
        let look = pane?.look
        return VStack(spacing: 2) {
            Button(action: back) {
                Image(systemName: "chevron.left")
                    .font(.body.weight(.bold))
                    .foregroundStyle(Ink.text)
                    .frame(width: 34, height: 34)
                    .background(Ink.key, in: .circle)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(Text("Back"))
            Spacer()
            VStack(spacing: 2) {
                if let character = look?.character {
                    BeeCharacterView(character: character, kind: pane?.workerKind ?? WorkerKind(for: name), still: true)
                        .frame(width: 32, height: 32)
                }
                Circle().fill(Theme.color(look?.tone ?? .gray)).frame(width: 7, height: 7)
                Text(verbatim: name)
                    .font(.system(size: 9, weight: .bold, design: .rounded))
                    .foregroundStyle(Ink.text)
                    .lineLimit(2)
                    .multilineTextAlignment(.center)
                    .minimumScaleFactor(0.8)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text(verbatim: name))
            .accessibilityValue(Text(verbatim: look.map { Words.state($0.word) } ?? ""))
        }
        .padding(.top, 12)
        .padding(.bottom, 6)
    }
}
