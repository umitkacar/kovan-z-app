import KovanKit
import SwiftUI

/// The way through everybody who needs the person. Not with one: the hive leads to her by itself.
struct GoThrough: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        let many = Round.waiting(in: model.reading).count
        if model.link == .live, model.canBegin, many >= Round.from {
            Button { model.beginRound() } label: {
                HStack {
                    Label("Go through \(many)", systemImage: "hand.raised").font(.system(.body, design: .rounded).weight(.semibold))
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.forward").font(.footnote.weight(.semibold)).accessibilityHidden(true)
                }
                .foregroundStyle(Theme.color(.honey))
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
    }
}

/// Over the field of the one whose turn it is: who comes behind her, and the way there. Nothing goes on by itself, and nothing is sent by it.
struct RoundRow: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.scenePhase) private var scene
    let round: Round
    /// Something of the person's may not have arrived here.
    let isInDoubt: Bool
    /// The computer has taken the answer, and the next reading will say what she does now.
    let isAnswered: Bool
    /// She got a message on this page.
    let hasWritten: Bool
    /// Words or files stand in her field.
    let hasWords: Bool
    /// One place for both words and for every name: a thumb that was on its way to the one before must not meet the new one.
    /// And so it is the way that has stood and not a yes: the row is drawn with the new name before anything can close the button.
    @State private var stood: Way?

    private struct Way: Equatable { let next: AgentID?, isLater: Bool }

    var body: some View {
        // A reading grows old while nothing else changes on the page.
        TimelineView(.periodic(from: .now, by: 3)) { _ in row }
    }

    private var row: some View {
        let reading = model.reading, coming = model.link == .live ? round.coming(in: reading) : []
        let next = coming.first, isLater = isInDoubt || round.isAsked && !isAnswered
        let isOver = next == nil && !isLater && scene != .background && round.isLast(in: reading)
        let way = Way(next: next?.agent, isLater: isLater)
        let line = words(next.map { clean($0.group.paneLabels[$0.pane.id] ?? $0.pane.name) }, isOver: isOver, isLast: isLater && model.link == .live, unopened: Round.unopened(in: reading))
        let notes = notes(isOver: isOver), more = notes + more(next?.pane, behind: coming.count - 1)
        // In the largest letters the card above needs the place: what is good to know is only said there, what the person has to know is shown.
        let hasStood = stood == way
        let shown = (textSize.isAccessibilitySize ? notes : more).joined(separator: " · ")
        return HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 1) {
                // Two long names can differ at their ends alone.
                line.font(.subheadline.weight(.semibold)).foregroundStyle(Theme.textPrimary).truncationMode(.middle)
                if !shown.isEmpty { Text(verbatim: shown).font(.footnote).foregroundStyle(Theme.textSecondary) }
            }
            .lineLimit(2)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(line)
            .accessibilityValue(Text(verbatim: more.joined(separator: ", ")))
            if let next {
                Button { model.goOn(to: next.agent, isInDoubt: isInDoubt, isAnswered: isAnswered, hasWritten: hasWritten) } label: {
                    Group { if isLater { Text("Later", comment: "Button: this agent comes once more behind the others") } else { Text("Next", comment: "Button: to the next agent who needs the person") } }
                        .font(.body.weight(.semibold)).frame(minWidth: 64, minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .foregroundStyle(hasStood ? Theme.color(.honey) : Theme.textSecondary)
                .disabled(!hasStood)
            } else if model.others.somebodyWaits {
                // It says that somebody waits there, so it leads there.
                NavigationLink { ComputersPage(others: model.others) } label: {
                    Text("Computers").font(.body.weight(.semibold)).foregroundStyle(Theme.color(.honey)).frame(minWidth: 64, minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
        .padding(.horizontal, 18)
        .padding(.vertical, 6)
        .background(Theme.background)
        .task(id: way) {
            try? await Task.sleep(for: .seconds(Answering.settling))
            if !Task.isCancelled { stood = way }
        }
    }

    private func words(_ name: String?, isOver: Bool, isLast: Bool, unopened: Int) -> Text {
        if let name { return Text("Next: \(name)", comment: "The argument is the name of an agent") }
        if isOver { return Text("You have seen them all.") }
        if unopened > 0 { return Text("\(unopened) agents need you") }
        return isLast ? Text("She is the last one.") : Text("Somebody may still be waiting.")
    }

    /// What the person has to know. It stands first: the line can be cut.
    private func notes(isOver: Bool) -> [String] {
        [isOver && model.others.somebodyWaits ? String(localized: "An agent waits on another computer.") : nil,
         hasWords ? String(localized: "What you wrote stays here") : nil].compactMap { $0 }
    }

    private func more(_ next: Pane?, behind: Int) -> [String] {
        [next.map { Words.state($0.look.word) },
         behind > 0 ? String(localized: "\(behind) more", comment: "So many agents come behind the one who is named") : nil].compactMap { $0 }
    }
}
