import KovanKit
import SwiftUI

/// What an agent asks, whole, and the answers she offers. The same card stands on the hive and in the talk.
///
/// A person allows only what can be read here: a command is never cut and never scrolls out to the side.
struct QuestionCard: View {
    @Environment(\.dynamicTypeSize) private var textSize
    /// Who asks, where the place does not say it already.
    var name: String?
    /// How many others wait too.
    var others = 0
    let question: Question
    @ObservedObject var answering: Answering
    let answer: (Question.Choice) -> Void
    let openTerminal: () -> Void

    /// The buttons begin to count a moment after the question has come.
    @State private var isSettled = false
    /// "For good" is asked once more, whatever else stands on the card.
    @State private var asksForGood: Question.Choice?

    private var allow: Question.Choice? { question.choices.first { $0.role == .allow } }
    private var isReadable: Bool { question.canBeAllowed }
    private var deny: Question.Choice? { question.choices.first { $0.role == .deny } }
    private var always: Question.Choice? { question.choices.first { $0.role == .always } }
    /// Any other question shows its own words.
    private var isPermission: Bool { question.isPlainPermission }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            head
            if let command = question.command, !command.isEmpty {
                CommandText(text: TalkText.clean(command), marked: question.lookAlikes.known.map(\.written))
            }
            // Named where the command stands, before her own words and before the buttons.
            if !question.lookAlikes.isEmpty { LookAlikeNotes(look: question.lookAlikes).foregroundStyle(Theme.warning) }
            // Hers, and she can write it over any command: under what will run, and smaller.
            if let detail = question.detail, !detail.isEmpty {
                Text("In her words: \(TalkText.clean(detail))").font(.footnote).foregroundStyle(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            foot
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        // A breath of coral: at 0.05 and more the coral words fall under 4.5:1 by day.
        .background(Theme.color(.coral).opacity(0.04), in: shape)
        .background(Theme.cellFill, in: shape)
        .overlay(shape.strokeBorder(Theme.color(.coral).opacity(0.75), lineWidth: 1.5))
        .animation(Theme.arrive, value: answering.phase)
        .sensoryFeedback(trigger: answering.phase) { _, now in
            switch now {
            case .sent: return .success
            case .failed, .unsure: return .warning
            default: return nil
            }
        }
        .sounds(answering.phase)
        // Another question is another card: a finger that is down on the old one lets go.
        .id(question.hash)
        .task(id: question.hash) {
            isSettled = false
            try? await Task.sleep(for: .seconds(Answering.settling))
            isSettled = !Task.isCancelled
        }
    }

    private var shape: RoundedRectangle { RoundedRectangle(cornerRadius: 22, style: .continuous) }

    private var head: some View {
        VStack(alignment: .leading, spacing: 4) {
            Group {
                if let name {
                    others == 0 ? Text("\(name) needs you") : Text("\(name) and \(others) more need you", comment: "An agent's name, and how many others wait")
                } else {
                    isPermission ? Text("Asks for permission") : Text("Asks you")
                }
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Theme.color(.coral))
            if name != nil { ComputerLine() } // on her page it stands above already
            Text(verbatim: Words.question(TalkText.clean(question.title)))
                .font(.system(.title3, design: .rounded).weight(.semibold))
                .foregroundStyle(Theme.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
        }
    }

    @ViewBuilder private var foot: some View {
        switch answering.phase {
        case .ready where !question.isAnswerable:
            word(Text("This question can only be answered in the terminal."), symbol: "info.circle")
            terminal(true)
        case .ready: choices
        case .sending: word(Text("Sending your answer…"), symbol: nil)
        case .sent(let n): word(done(n), symbol: "checkmark.circle.fill", color: Theme.color(.leaf))
        case .failed(let why):
            word(sentence(why), symbol: "arrow.uturn.backward.circle")
            if answering.isFree { choices } else { terminal(why == .notPossible) }
        case .unsure:
            word(Text("It is not certain that your answer arrived. Look at the terminal."), symbol: "questionmark.circle", color: Theme.warning)
            terminal(false)
        }
    }

    @ViewBuilder private var choices: some View {
        Group {
            if isPermission, let allow, let deny {
                // Beside each other the words of the largest letters would stand one letter to a line.
                (textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 10)) : AnyLayout(HStackLayout(spacing: 10))) {
                    // One below the other, the lower one can lie under the edge of the glass: whoever sees one button sees the harmless one.
                    if textSize.isAccessibilitySize { no(deny) }
                    if isReadable { Button { answer(allow) } label: { Text("Allow") }.buttonStyle(HoneyButtonStyle()) }
                    if !textSize.isAccessibilitySize { no(deny) }
                    Button(action: openTerminal) { Image(systemName: "terminal") }
                        .buttonStyle(WaxButtonStyle(isNarrow: true))
                        .accessibilityLabel(Text("Answer in the terminal"))
                }
                if let always, isReadable {
                    Button { asksForGood = always } label: {
                        Text(verbatim: TalkText.clean(always.label))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Theme.color(.honey))
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            } else {
                ForEach(question.open) { choice in
                    Button { if choice.asksOnceMore { asksForGood = choice } else { answer(choice) } } label: {
                        // The computer writes "No" for a no: the person reads it in the own language. Two of them keep their words.
                        Text(verbatim: choice.role == .deny && question.choices.count { $0.role == .deny } == 1 ? String(localized: "Deny") : TalkText.clean(choice.label))
                            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .buttonStyle(WaxButtonStyle())
                }
                terminal(true)
            }
        }
        .disabled(!isSettled)
        .confirmationDialog(Text(verbatim: TalkText.clean(asksForGood?.label ?? "")), isPresented: Binding { asksForGood != nil } set: { if !$0 { asksForGood = nil } },
                            titleVisibility: .visible, presenting: asksForGood) { choice in
            Button("Allow from now on") { answer(choice) }
        } message: { _ in
            Text("She will not ask you again for this.")
        }
        .whenLeft { asksForGood = nil }
        if !isReadable {
            Label { question.isCut ? Text("This command is longer than what came here. It can be allowed only at the computer.")
                        : Text("This question has hidden characters. It can be allowed only at the computer.") } icon: { Image(systemName: "eye.slash") }
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.warning)
        }
        Label("Your answer goes only to this question.", systemImage: "lock")
            .font(.footnote)
            .foregroundStyle(Theme.textSecondary)
    }

    private func no(_ deny: Question.Choice) -> some View { Button { answer(deny) } label: { Text("Deny") }.buttonStyle(WaxButtonStyle()) }

    /// To answer there, or only to look when nothing waits for an answer any more.
    private func terminal(_ toAnswer: Bool) -> some View {
        Button(action: openTerminal) {
            Label { toAnswer ? Text("Answer in the terminal") : Text("Open the terminal") } icon: { Image(systemName: "terminal") }
        }
        .buttonStyle(WaxButtonStyle())
    }

    private func word(_ text: Text, symbol: String?, color: Color = Theme.textSecondary) -> some View {
        HStack(spacing: 10) {
            if let symbol { Image(systemName: symbol).foregroundStyle(color) } else { ProgressView().tint(Theme.accent) }
            text.font(.headline).foregroundStyle(Theme.textPrimary).fixedSize(horizontal: false, vertical: true)
        }
        .frame(minHeight: 44)
        .accessibilityElement(children: .combine)
    }

    private func done(_ n: Int) -> Text {
        guard let choice = question.choices.first(where: { $0.n == n }) else { return Text("Sent") }
        switch choice.role {
        case .allow, .always: return Text("Allowed")
        case .deny: return Text("Denied")
        case .other: return Text(verbatim: TalkText.clean(choice.label))
        }
    }

    private func sentence(_ why: AnswerResult) -> Text {
        switch why {
        case .answeredThere: return Text("Already answered on the computer.")
        case .questionChanged, .changed: return Text("The question has changed. Nothing was sent.")
        case .late: return Text("Too late to be sure, so nothing was sent. Try again.")
        case .agentEnded: return Text("She has ended. Nothing was sent.")
        case .unsigned: return Text("The phone could not sign, so nothing was sent. Unlock it and try again. If it stays so, unpair in Settings and pair again.")
        case .clock: return Text("The clocks of the phone and the computer are too far apart. Nothing was sent.")
        default: return Text("This question can only be answered in the terminal.")
        }
    }
}

/// A command as it will run: every sign of it, broken into lines instead of leading out of sight.
private struct CommandText: View {
    let text: String
    /// Words that are not what they seem: they stand out in the command itself.
    let marked: [String]

    private static let ink = Color(red: 0.055, green: 0.043, blue: 0.027), honey = Color(red: 1, green: 0.76, blue: 0.28)

    private var words: AttributedString {
        var words = AttributedString(text)
        words.mark(marked, ground: Self.honey, letters: Self.ink)
        return words
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(verbatim: "$").foregroundStyle(Self.honey).accessibilityHidden(true)
            Text(words)
                .foregroundStyle(Color(red: 0.96, green: 0.92, blue: 0.84))
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .font(.system(.footnote, design: .monospaced))
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(Self.ink, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.5)))
    }
}

/// The quiet button beside the honey one.
struct WaxButtonStyle: ButtonStyle {
    var isNarrow = false
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .foregroundStyle(Theme.textPrimary)
            .frame(maxWidth: isNarrow ? nil : .infinity, minHeight: 30)
            .padding(.vertical, 12)
            .padding(.horizontal, 16)
            .background(Theme.cellLight, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(Theme.cellStroke))
            .opacity(enabled ? (configuration.isPressed ? 0.7 : 1) : 0.45)
            .onChange(of: configuration.isPressed) { _, isDown in if isDown { Sounds.shared.touch() } }
    }
}
