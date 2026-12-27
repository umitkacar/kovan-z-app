import KovanKit
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// What an agent asks, whole, and the answers she offers. The same card stands on the hive and in the talk.
///
/// A person allows only what can be read here: a command is never cut and never scrolls out to the side, and a yes counts only when its first
/// line has been on the glass.
struct QuestionCard: View {
    @Environment(\.scenePhase) private var scene
    /// False behind the door of the app.
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityVoiceOverEnabled) private var isReadOut
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var textSize
    /// Who asks, where the place does not say it already.
    var name: String?
    /// How many others wait too.
    var others = 0
    /// Whose question it is. Nil: with a computer that only shows.
    let agent: AgentID?
    let question: Question
    /// False while something else lies over the card and it is drawn all the same.
    var isFront = true
    @ObservedObject var answering: Answering
    let answer: (Question.Choice) -> Void
    let openTerminal: () -> Void
    /// To the head of this card, or to the first word of a command that begins with nothing to read. A yes that does not count yet leads there.
    let toHead: (Word?) -> Void
    enum Word: Hashable { case first }

    /// The question whose buttons count: a moment after it has come, and never for the next one in its place.
    @State private var settled: String?
    @State private var sight = CommandSight()
    /// What VoiceOver's frame stands on.
    @State private var framed: String?
    /// The questions whose first line stands in the part of the page that is on the glass. Two for a moment: a card that goes still speaks when
    /// the next one stands there already.
    @State private var linesInSight: Set<String> = []
    /// Where the reader's frame is asked to go. That it has come there only the system says.
    @AccessibilityFocusState private var frame: Beginning?
    private enum Beginning { case title, command }
    /// "For good" is asked once more, whatever else stands on the card. It belongs to its question: another one can take the place meanwhile.
    @State private var asksForGood: ForGood?

    private struct ForGood { let question: String, choice: Question.Choice }

    private var allow: Question.Choice? { question.choices.first { $0.role == .allow } }
    private var isReadable: Bool { question.canBeAllowed }
    private var deny: Question.Choice? { question.choices.first { $0.role == .deny } }
    private var always: Question.Choice? { question.choices.first { $0.role == .always } }
    /// Any other question shows its own words.
    private var isPermission: Bool { question.isPlainPermission }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            head
            if let command, !command.isEmpty {
                CommandText(text: TalkText.clean(command), marked: question.lookAlikes.known.map(\.written), runs: question.runs, name: beginningName, isInSight: firstLine)
                    .accessibilityFocused($frame, equals: .command)
            }
            // Named where the command stands, before her own words and before the buttons.
            if !question.lookAlikes.isEmpty { LookAlikeNotes(look: question.lookAlikes).foregroundStyle(Theme.warning) }
            // Hers, and she can write it over any command: under what will run, and smaller.
            if let detail = question.detail, !detail.isEmpty {
                OwnLines(Text("In her words: \(TalkText.clean(detail))")).font(.footnote).foregroundStyle(Theme.textSecondary)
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
        .onChange(of: answering.phase) { _, _ in if let outcome { Aloud.say(outcome) } }
        // Another question is another card: a finger that is down on the old one lets go.
        .id(card)
        // The moment begins when the card can be seen, and not under a window that is about to close: its last tap must not fall on a yes.
        // And anew when the buttons come back behind a tap that came too late: they rest then as well, and say so.
        .task(id: Rest(card: buttons, isOnGlass: isOpen, isBack: answering.phase == .failed(.late))) {
            settled = nil
            guard isOpen else { return }
            try? await Task.sleep(for: .seconds(Answering.settling))
            if !Task.isCancelled { settled = buttons }
        }
        .onChange(of: Seen(question: card, isOnGlass: linesInSight.contains(card) && isOpen), initial: true) { _, now in
            sight.shows(now.isOnGlass, of: now.question)
        }
        .hearsTheFrame { framed = $0 }
        // What the frame stands on behind another app or a window is not read to anybody.
        .onChange(of: Seen(question: card, isOnGlass: framed == beginningName && isOpen), initial: true) { _, now in
            sight.hears(now.isOnGlass, of: now.question)
        }
    }

    /// Two agents can ask the same words, and with an older computer both have one hash. What was seen of one is not seen of the other.
    private var card: String { [agent?.pin, agent?.process, question.hash].map { $0 ?? "-" }.joined(separator: " ") }

    private func askForGood(_ choice: Question.Choice) { asksForGood = ForGood(question: card, choice: choice) }

    /// Nothing lies over it.
    private var isOpen: Bool { isFront && isEnabled && scene == .active }

    /// By this the system names what has to be heard: the command, or the question itself when there is none. Another question has another name.
    private var beginningName: String { "question.beginning." + card }

    /// The buttons that stand there. The same question can get its yes later, in the place where the no was a moment ago.
    private var buttons: String { card + " " + question.open.map { "\($0.n)\($0.role)" }.joined(separator: ",") }

    private struct Rest: Equatable { let card: String, isOnGlass: Bool, isBack: Bool }
    private struct Seen: Equatable { let question: String, isOnGlass: Bool }

    private var command: String? { question.command(saying: Words.own) }
    private var hasCommand: Bool { command?.isEmpty == false }

    private var beginsEmpty: Bool { CommandSight.beginsEmpty(TalkText.clean(hasCommand ? command ?? "" : question.title)) }

    private var firstLine: (Bool) -> Void {
        { [hash = card] isThere in if isThere { linesInSight.insert(hash) } else { linesInSight.remove(hash) } }
    }

    /// Who does not see where the page stands hears what the touch will do.
    private func hint(_ choice: Question.Choice) -> Text {
        if sight.takes(choice.role, of: card, byEar: isReadOut) { return Text(verbatim: "") }
        return hasCommand ? Text("Shows where the command begins") : Text("Shows where the question begins")
    }

    /// Whatever lets her go on. No dead button: a touch that does not count yet shows what there is to read.
    private func choose(_ choice: Question.Choice, _ act: () -> Void) {
        if sight.takes(choice.role, of: card, byEar: isReadOut) { return act() }
        withAnimation(reduceMotion ? nil : Theme.arrive) { toHead(beginsEmpty ? .first : nil) }
        guard isReadOut else { return }
        // The page first: a frame does not go to what is not on the glass yet. And away from there before, or nothing would change.
        frame = nil
        Task {
            try? await Task.sleep(for: .milliseconds(500))
            frame = hasCommand ? .command : .title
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
            OwnLines(Text(verbatim: Words.question(TalkText.clean(question.title))))
                .font(.system(.title3, design: .rounded).weight(.semibold))
                .foregroundStyle(Theme.textPrimary)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier(hasCommand ? "" : beginningName)
                .accessibilityFocused($frame, equals: .title)
                // Without a command the question itself is what there is to read.
                .overlay(alignment: .topLeading) {
                    if !hasCommand {
                        FirstLine(text: Words.question(TalkText.clean(question.title)), style: .title3, tell: firstLine)
                            .font(.system(.title3, design: .rounded).weight(.semibold))
                    }
                }
        }
    }

    @ViewBuilder private var foot: some View {
        switch answering.phase {
        case .ready where !question.isAnswerable:
            word(Text("This question can only be answered in the terminal."), symbol: "info.circle")
            terminal(true)
        case .ready: choices
        case .sending: word(Text("Sending your answer…"), symbol: nil)
        case .sent(let n): word(Text(verbatim: done(n)), symbol: "checkmark.circle.fill", color: Theme.color(.leaf))
        case .failed(let why):
            word(Text(verbatim: sentence(why)), symbol: "arrow.uturn.backward.circle")
            if answering.isFree { choices } else { terminal(why == .notPossible) }
        case .unsure:
            word(Text(verbatim: outcome ?? ""), symbol: "questionmark.circle", color: Theme.warning)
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
                    if isReadable { Button { choose(allow) { answer(allow) } } label: { Text("Allow") }.buttonStyle(HoneyButtonStyle()).accessibilityHint(hint(allow)) }
                    if !textSize.isAccessibilitySize { no(deny) }
                    Button(action: openTerminal) { Image(systemName: "terminal") }
                        .buttonStyle(WaxButtonStyle(isNarrow: true))
                        .accessibilityLabel(Text("Answer in the terminal"))
                }
                if let always, isReadable {
                    Button { choose(always) { askForGood(always) } } label: {
                        Text(verbatim: TalkText.clean(always.label))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Theme.color(.honey))
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint(hint(always))
                }
            } else {
                ForEach(question.open) { choice in
                    Button { choose(choice) { if choice.asksOnceMore { askForGood(choice) } else { answer(choice) } } } label: {
                        // The computer writes "No" for a no: the person reads it in the own language. Two of them keep their words.
                        Text(verbatim: choice.role == .deny && question.choices.count { $0.role == .deny } == 1 ? String(localized: "Deny") : TalkText.clean(choice.label))
                            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .buttonStyle(WaxButtonStyle())
                    .accessibilityHint(hint(choice))
                }
                terminal(true)
            }
        }
        .disabled(settled != buttons)
        .confirmationDialog(Text(verbatim: TalkText.clean(asksForGood?.choice.label ?? "")),
                            isPresented: Binding { asksForGood?.question == card } set: { if !$0 { asksForGood = nil } },
                            titleVisibility: .visible, presenting: asksForGood) { asked in
            // Asked again behind the second question too: this tap is the one that counts.
            Button("Allow from now on") { if asked.question == card { choose(asked.choice) { answer(asked.choice) } } }
        } message: { _ in
            Text("She will not ask you again for this.")
        }
        .whenLeft { asksForGood = nil }
        .onChange(of: card) { _, _ in asksForGood = nil }
        if !isReadable {
            Label { question.isStoppedByASessionsName ? Text("A session on this computer has characters in its name that cannot be shown safely. Give it another name there, then you can allow this here.")
                        : question.isCut ? Text("This command is longer than what came here. You can allow it only in her terminal.")
                        : Text("This question has characters that cannot be shown safely here. You can allow it only in her terminal.") } icon: { Image(systemName: "eye.slash") }
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.warning)
        }
        // Not beside a yes that holds from now on.
        if !question.open.contains(where: { $0.role == .always }) {
            Label("Your answer goes only to this question.", systemImage: "lock")
                .font(.footnote)
                .foregroundStyle(Theme.textSecondary)
        }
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
            if let symbol { Image(systemName: symbol).foregroundStyle(color) } else { ProgressView().tint(Theme.color(.honey)) }
            text.font(.headline).foregroundStyle(Theme.textPrimary).fixedSize(horizontal: false, vertical: true)
        }
        .frame(minHeight: 44)
        .accessibilityElement(children: .combine)
    }

    /// What became of the answer. The card may go with the next reading, and the button that was touched is gone at once.
    private var outcome: String? {
        switch answering.phase {
        case .ready, .sending: nil
        case .sent(let n): done(n)
        case .failed(let why): sentence(why)
        case .unsure: String(localized: "It is not certain that your answer arrived. Look at the terminal.")
        }
    }

    private func done(_ n: Int) -> String {
        guard let choice = question.choices.first(where: { $0.n == n }) else { return String(localized: "Sent") }
        switch choice.role {
        case .allow: return String(localized: "Allowed")
        case .always: return String(localized: "Allowed from now on")
        case .deny: return String(localized: "Denied")
        case .other: return TalkText.clean(choice.label)
        }
    }

    private func sentence(_ why: AnswerResult) -> String {
        switch why {
        case .answeredThere: return String(localized: "Already answered on the computer.")
        case .questionChanged, .changed: return String(localized: "The question has changed. Nothing was sent.")
        case .late: return String(localized: "Too late to be sure, so nothing was sent. Try again.")
        case .agentEnded: return String(localized: "She has ended. Nothing was sent.")
        case .unsigned: return String(localized: "The phone could not use its key, so nothing was sent. That happens when it was locked at that moment. Try again. If it stays so, copy what you still need, then unpair in Settings and pair again.")
        case .clock: return String(localized: "The clocks of the phone and the computer are too far apart. Nothing was sent.")
        default: return String(localized: "This question can only be answered in the terminal.")
        }
    }
}

/// A command as it will run: every sign of it, broken into lines instead of leading out of sight.
private struct CommandText: View {
    let text: String
    /// Words that are not what they seem: they stand out in the command itself.
    let marked: [String]
    let runs: Bool
    let name: String
    let isInSight: (Bool) -> Void

    private static let ink = Color(red: 0.055, green: 0.043, blue: 0.027), honey = Color(red: 1, green: 0.76, blue: 0.28)

    private var words: AttributedString {
        var words = AttributedString(text)
        words.mark(marked, ground: Self.honey, letters: Self.ink)
        return words
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            if runs { Text(verbatim: "$").foregroundStyle(Self.honey).accessibilityHidden(true) }
            OwnLines(Text(words))
                .foregroundStyle(Color(red: 0.96, green: 0.92, blue: 0.84))
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier(name)
                .overlay(alignment: .topLeading) { FirstLine(text: text, style: .footnote, tell: isInSight) }
        }
        .font(.system(.footnote, design: .monospaced))
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(Self.ink, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.5)))
    }
}

/// The same words once more, up to the first that can be read, and not drawn. So their last line is the one that has to stand on the glass,
/// wherever the lines break; and when that word itself breaks, the line of its first sign as well. It tells whether the middle of both stands
/// in the part of the page that can be seen.
private struct FirstLine: View {
    let word: String, sign: String
    let tell: (Bool) -> Void
    @State private var hasWord = false
    @State private var hasSign = false
    @ScaledMetric private var half: CGFloat

    init(text: String, style: Font.TextStyle, tell: @escaping (Bool) -> Void) {
        (word, sign, self.tell) = (CommandSight.beginning(of: text), CommandSight.firstSign(of: text), tell)
        _half = ScaledMetric(wrappedValue: style == .title3 ? 12 : 8, relativeTo: style)
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            lastLine(of: word) { hasWord = $0 }
            lastLine(of: sign) { hasSign = $0 }
        }
        .onChange(of: hasWord && hasSign) { _, now in tell(now) }
        .onDisappear { tell(false) }
        // The way here ends with some of the command below its first word, and not with the word at the very edge.
        .padding(.bottom, 140)
        .id(QuestionCard.Word.first)
    }

    private func lastLine(of text: String, isThere: @escaping (Bool) -> Void) -> some View {
        Text(verbatim: text)
            .fixedSize(horizontal: false, vertical: true)
            .hidden()
            .accessibilityHidden(true)
            .modifier(OnTheGlass(tell: isThere) { [half] place in
                guard let glass = place.bounds(of: .scrollView(axis: .vertical)) else { return false }
                let middle = place.size.height - min(half, place.size.height / 2)
                return glass.minY <= middle && middle <= glass.maxY
            })
    }
}

private extension View {
    /// The name of whatever VoiceOver's frame has come to, each time that it moves.
    func hearsTheFrame(_ tell: @escaping (String?) -> Void) -> some View {
#if canImport(UIKit)
        onReceive(NotificationCenter.default.publisher(for: UIAccessibility.elementFocusedNotification)) { note in
            let there = note.userInfo?[UIAccessibility.focusedElementUserInfoKey] as? NSObject
            let name = #selector(getter: UIAccessibilityIdentification.accessibilityIdentifier)
            tell(there?.responds(to: name) == true ? there?.perform(name)?.takeUnretainedValue() as? String : nil)
        }
#else
        self
#endif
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
