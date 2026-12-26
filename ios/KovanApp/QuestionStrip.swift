import KovanKit
import SwiftUI

/// What the queen brings: who asks, and what. One tap leads to the place where it is answered.
struct QuestionStrip: View {
    let call: HiveCall
    let open: () -> Void

    private var words: Text {
        if call.hasFailed { return Text("She has stopped at an error and waits for you.") }
        return call.asks.map { Text(verbatim: Words.question($0)) } ?? Text("She waits for your answer.")
    }

    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 4) {
                (call.others == 0 ? Text("\(call.name) needs you") : Text("\(call.name) and \(call.others) more need you", comment: "An agent's name, and how many others wait"))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.color(.coral))
                ComputerLine()
                words
                    .font(.system(.title3, design: .rounded).weight(.semibold))
                    .foregroundStyle(Theme.textPrimary)
                    .lineLimit(3)
                    .fixedSize(horizontal: false, vertical: true)
                Group {
                    if call.hasFailed { Label("Open her page", systemImage: "arrow.right.circle.fill") } else { Label("Answer", systemImage: "text.bubble.fill") }
                }
                    .font(.headline)
                    .foregroundStyle(Color(red: 0.16, green: 0.10, blue: 0.03))
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background(Theme.accent.gradient, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .padding(.top, 8)
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.cellFill, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(Theme.color(.coral).opacity(0.75), lineWidth: 1.5)
            }
            .contentShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}
