import KovanKit
import SwiftUI

/// Her cell of the comb at the start of a row: the same bee as in the hive, so a person finds her again in a list.
struct CellBee: View {
    let look: PaneLook
    let kind: WorkerKind
    @ScaledMetric(relativeTo: .body) private var grown: CGFloat = 48
    /// She grows with the letters, as long as she leaves them their room.
    private var width: CGFloat { min(grown, 72) }

    var body: some View {
        let tone = Theme.color(look.tone), cell = Hexagon(corner: 6)
        ZStack {
            cell.fill(LinearGradient(colors: [look.dimmed ? Theme.cellFill : Theme.cellLight, Theme.cellFill],
                                     startPoint: .top, endPoint: .bottom))
            cell.stroke(tone.opacity(look.needsPerson ? 1 : 0.55), lineWidth: look.needsPerson ? 2 : 1.2)
            if let character = look.character {
                BeeCharacterView(character: character, kind: kind, still: true)
                    .frame(width: width * 0.86, height: width * 0.86)
            } else {
                Image(systemName: "apple.terminal").font(.callout).foregroundStyle(tone)
            }
        }
        .frame(width: width, height: width * 2 / 3.0.squareRoot())
        .accessibilityHidden(true)
    }
}

/// One agent in a list: her bee, her name, how she is, and what she works on.
struct AgentRow: View {
    let look: PaneLook
    let kind: WorkerKind
    let name: String
    /// In place of the look's word, when the list has a word of its own: "turn failed".
    var word: String?
    /// In small letters behind the state: since when, or where she is.
    var note: String?
    var task: String?
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        // Beside her the largest letters have room for three in a line.
        (textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))) {
            CellBee(look: look, kind: kind)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(verbatim: name)
                        .font(.system(.body, design: .rounded).weight(.semibold))
                        .foregroundStyle(Theme.textPrimary)
                        .lineLimit(textSize.isAccessibilitySize ? 3 : 1)
                    if look.unseen {
                        Circle().fill(Theme.color(.honey)).frame(width: 7, height: 7).accessibilityLabel("Not seen yet")
                    }
                }
                Text(verbatim: Words.state(word ?? look.word)).fontWeight(.semibold)
                    .foregroundStyle(word.map(StateBadge.color(of:)) ?? Theme.color(look.tone))
                    + Text(verbatim: note.map { " · \($0)" } ?? "").foregroundStyle(Theme.textSecondary)
                if let task, !task.isEmpty {
                    Text(verbatim: clean(task)).foregroundStyle(Theme.textSecondary).lineLimit(2)
                }
            }
            .font(.subheadline)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }
}
