import KovanKit
import SwiftUI

/// What I wrote, in honey, at the right.
struct MyWords: View {
    let text: String

    var body: some View {
        HStack {
            Spacer(minLength: 56)
            Text(verbatim: TalkText.clean(text))
                .font(.body)
                .foregroundStyle(Color(red: 0.16, green: 0.10, blue: 0.03))
                .lineSpacing(3)
                .textSelection(.enabled)
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(
                    LinearGradient(colors: [Color(red: 0.96, green: 0.65, blue: 0.14), Color(red: 0.87, green: 0.56, blue: 0.08)],
                                   startPoint: .top, endPoint: .bottom),
                    in: UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20, bottomTrailingRadius: 6,
                                               topTrailingRadius: 20, style: .continuous))
        }
    }
}

/// Her work in one line; a tap opens the steps.
struct WorkLine: View {
    let work: TalkWork
    @State private var open = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var textSize
    private var isLarge: Bool { textSize.isAccessibilitySize }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if work.steps.isEmpty {
                line
            } else {
                Button { withAnimation(reduceMotion ? nil : Theme.arrive) { open.toggle() } } label: { line }
                    .buttonStyle(.plain)
                    .accessibilityHint(open ? Text("Hides the steps") : Text("Shows the steps"))
            }
            if open {
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(Array(work.steps.enumerated()), id: \.offset) { _, step in
                        (isLarge ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 8))) {
                            if step.refused {
                                Image(systemName: "nosign").foregroundStyle(Theme.textSecondary).accessibilityLabel(Text("Denied, not run", comment: "One step of an agent that somebody said No to"))
                            }
                            if !step.refused, step.ok == false {
                                Image(systemName: "xmark").foregroundStyle(Theme.danger).accessibilityLabel(Text("failed"))
                            }
                            Text(verbatim: clean(step.tool)).fontWeight(.semibold)
                                .foregroundStyle(step.refused ? Theme.textSecondary : step.ok == false ? Theme.danger : Theme.textPrimary)
                            Text(verbatim: clean(step.title)).foregroundStyle(Theme.textSecondary).lineLimit(isLarge ? 8 : 3)
                        }
                        .font(.system(.footnote, design: .monospaced))
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityElement(children: .combine)
                    }
                }
                .padding(.leading, isLarge ? 16 : 46)
                .padding(.trailing, 16)
                .padding(.bottom, 14)
                .transition(.opacity)
            }
        }
        .background(Theme.cellFill, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.6)))
    }

    private var sign: some View {
        if work.failed > 0 { return Image(systemName: "exclamationmark").foregroundStyle(Theme.danger) }
        if work.refused > 0 { return Image(systemName: "nosign").foregroundStyle(Theme.textSecondary) }
        return Image(systemName: "checkmark").foregroundStyle(Theme.color(.leaf))
    }

    private var line: some View {
        HStack(spacing: 12) {
            sign
                .font(.subheadline.weight(.semibold))
                .dynamicTypeSize(...DynamicTypeSize.accessibility1) // the words need the room
                .frame(minWidth: 18)
                .accessibilityHidden(true)
            Text(verbatim: work.summary)
                .font(.subheadline)
                .foregroundStyle(Theme.textPrimary)
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
            if !work.steps.isEmpty {
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Theme.textSecondary)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    .rotationEffect(.degrees(open ? 90 : 0))
                    .accessibilityHidden(true)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }

}

private extension TalkWork {
    /// "1 failed · 12 files read · 2 edited"
    var summary: String {
        let work = self
        var parts: [String] = []
        // What went wrong is what somebody looks for who has ten of them.
        if work.failed > 0 { parts.append(String(localized: "\(work.failed) failed", comment: "Steps. What an agent did, in one line")) }
        if work.refused > 0 { parts.append(String(localized: "\(work.refused) denied, not run", comment: "Steps that somebody said No to, in one line")) }
        if work.read > 0 { parts.append(String(localized: "\(work.read) files read", comment: "What an agent did, in one line")) }
        if work.edited > 0 { parts.append(String(localized: "\(work.edited) edited", comment: "Files. What an agent did, in one line")) }
        if work.ran > 0 { parts.append(String(localized: "\(work.ran) commands run", comment: "What an agent did, in one line")) }
        if work.other > 0 { parts.append(String(localized: "\(work.other) other steps", comment: "What an agent did, in one line")) }
        return parts.isEmpty ? String(localized: "At work", comment: "An agent's work without numbers yet") : parts.joined(separator: " · ")
    }
}

/// What she does at this moment: the step that runs, and what she has done before it. It moves a little, because it
/// is alive; at the next reading it may be gone.
struct NowLine: View {
    let activity: TalkRoom.Activity
    @ObservedObject var stopping: Stopping
    let stop: () -> Void
    let openTerminal: () -> Void
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            now
            if let count = stopping.wentOnWith {
                Text("Stopped. She goes on with \(count) messages that waited in her terminal.")
                    .font(.footnote).foregroundStyle(Theme.textSecondary).fixedSize(horizontal: false, vertical: true).padding(.leading, 49)
            }
            if let outcome { word(Text(verbatim: outcome), toTerminal: ![.failed(.clock), .failed(.unsigned), .failed(.late)].contains(stopping.phase)) }
        }
        .sensoryFeedback(trigger: stopping.phase) { _, now in now == .stopped ? .success : [.unsure, .goesOn, .failed(.late)].contains(now) ? .warning : nil }
        .onChange(of: stopping.phase) { _, _ in if let outcome { Aloud.say(outcome) } }
    }

    /// Nil: over, or a question. The talk itself shows it.
    private var outcome: String? {
        switch stopping.phase {
        case .unsure: String(localized: "It is not certain that she stopped. Look at the terminal.")
        case .failed(.clock): String(localized: "The clocks of the phone and the computer are too far apart. Nothing was sent.")
        case .failed(.unsigned): String(localized: "The phone could not use its key, so nothing was sent. That happens when it was locked at that moment. Try again. If it stays so, copy what you still need, then unpair in Settings and pair again.")
        case .failed(.late): String(localized: "Too late to be sure, so nothing was pressed. Try again.")
        case .goesOn: String(localized: "She works on, so nothing was stopped. Try again.")
        case .failed(.notPossible): String(localized: "She can only be stopped in the terminal now.")
        default: nil
        }
    }

    private func word(_ text: Text, toTerminal: Bool = true) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            text.font(.footnote).foregroundStyle(Theme.warning).fixedSize(horizontal: false, vertical: true)
            if toTerminal {
                Button(action: openTerminal) { Label("Open the terminal", systemImage: "terminal").font(.footnote.weight(.semibold)).frame(minHeight: 44) }
            }
        }
        .padding(.leading, 49)
    }

    /// Only for the turn that stands here, and only once.
    @ViewBuilder private var button: some View {
        if stopping.phase == .sending {
            ProgressView().tint(Theme.color(.honey)).frame(width: 44, height: 44).accessibilityLabel(Text("Stopping…"))
        } else if stopping.isPossible {
            Button(action: stop) {
                Label("Stop", systemImage: "stop.fill")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Theme.textPrimary)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 34)
                    .background(Theme.cellLight, in: Capsule())
                    .overlay(Capsule().strokeBorder(Theme.cellStroke))
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(Text("Interrupts what she does now. You can write to her after it."))
        }
    }

    @ViewBuilder private var now: some View {
        HStack(alignment: .center, spacing: 12) {
            Pulse()
            VStack(alignment: .leading, spacing: 2) {
                switch activity {
                case .thinking:
                    Text("She is thinking").font(.subheadline.weight(.medium)).foregroundStyle(Theme.textPrimary)
                case .work(let work):
                    if let step = work.steps.last(where: { $0.ok == nil }) ?? work.steps.last {
                        Text(verbatim: "\(clean(step.tool))  \(clean(step.title))")
                            .font(.system(.footnote, design: .monospaced).weight(.medium))
                            .foregroundStyle(Theme.textPrimary)
                            // Two lines of the largest letters are the name of a program and nothing of what it does.
                            .lineLimit(textSize.isAccessibilitySize ? 6 : 2)
                    }
                    // One step alone is still running: "1 command run" would be too early.
                    if work.steps.count != 1 {
                        Text(verbatim: work.summary).font(.footnote).monospacedDigit().foregroundStyle(Theme.textSecondary)
                    }
                }
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.updatesFrequently)
            Spacer(minLength: 0)
            if !textSize.isAccessibilitySize { button }
        }
        .padding(.horizontal, 4)
        .frame(minHeight: 44)
        // Beside such letters it would have one of its own to a line.
        if textSize.isAccessibilitySize { button }
    }

    /// Three cells that light up one after the other, twice a second. Still under Reduce Motion and in Low Power Mode.
    private struct Pulse: View {
        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        var body: some View {
            let still = reduceMotion || ProcessInfo.processInfo.isLowPowerModeEnabled
            TimelineView(.periodic(from: .now, by: still ? 3600 : 0.5)) { time in
                let lit = still ? nil : Int(time.date.timeIntervalSinceReferenceDate * 2) % 3
                HStack(spacing: 3) {
                    ForEach(0..<3, id: \.self) { cell in
                        Hexagon().fill(Theme.accent.opacity(lit == nil || lit == cell ? 1 : 0.3)).frame(width: 9, height: 10.4)
                    }
                }
            }
            .accessibilityHidden(true)
        }
    }
}

/// Everything below this line is new to me.
struct UnreadMark: View {
    var body: some View {
        HStack(spacing: 10) {
            line
            Text("New").font(.caption.weight(.semibold)).foregroundStyle(Theme.color(.honey))
            line
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("New from here")
        .accessibilityAddTraits(.isHeader)
    }

    private var line: some View { Rectangle().fill(Theme.accent.opacity(0.5)).frame(height: 1) }
}

struct TimeMark: View {
    let date: Date

    var body: some View {
        Text(date, format: Calendar.current.isDateInToday(date) ? .dateTime.hour().minute() : .dateTime.day().month().hour().minute())
            .font(.footnote)
            .monospacedDigit()
            .foregroundStyle(Theme.textSecondary)
            .frame(maxWidth: .infinity)
    }
}

/// She stands still until somebody answers, and the app cannot do it from here: nobody could name the question, or the
/// reading is old. It shows what is known and leads to the terminal.
struct WaitingCard: View {
    let question: Question?
    /// The last lines of her screen, for a question that nobody could name.
    let screen: [String]
    /// The talk is read for the first time, and then the question can be answered here.
    var isReading = false
    let openTerminal: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(verbatim: question.map { TalkText.clean($0.title) } ?? String(localized: "She waits for your answer."))
                .font(.system(.title3, design: .rounded).weight(.semibold))
                .foregroundStyle(Theme.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            if let detail = question?.detail, !detail.isEmpty {
                Text(verbatim: TalkText.clean(detail)).font(.subheadline).foregroundStyle(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let command = question?.command(saying: Words.own), !command.isEmpty {
                CodeCard(text: TalkText.clean(command), command: question?.runs ?? true)
            } else if question == nil, !screen.isEmpty {
                CodeCard(text: screen.map(clean).joined(separator: "\n"))
            }
            if isReading {
                ProgressView { Text("Reading the talk") }.frame(maxWidth: .infinity, minHeight: 48).foregroundStyle(Theme.textSecondary)
            } else {
                Button(action: openTerminal) { Text("Answer in the terminal") }.buttonStyle(HoneyButtonStyle())
            }
        }
        .padding(16)
        .background(Theme.color(.coral).opacity(0.16), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .background(Theme.cellFill, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(Theme.color(.coral), lineWidth: 1.5))
    }
}

/// My message between the phone and the agent. It says "sent" only when the computer said so.
struct OutgoingWords: View {
    let text: String
    var files: [SentFile] = []
    let fate: TalkRoom.Fate
    /// Nil: she takes nothing in the middle of her work, or it does not wait for that.
    var sendNow: (() -> Void)?
    var whyNotNow: AgentReach.NowWhy?
    /// The tap on "Send now" came to nothing.
    var couldNotGo = false
    let takeBack: () -> Void
    let openTerminal: () -> Void

    var body: some View {
        VStack(alignment: .trailing, spacing: 6) {
            MyWords(text: text).opacity(fate == .sending ? 0.75 : 1)
            if !files.isEmpty { SentFiles(files: files.map { .init(name: $0.name, kind: $0.kind) }) }
            Label { Text(verbatim: fate.words).multilineTextAlignment(.trailing) } icon: { Image(systemName: symbol) }
                .font(.footnote)
                .foregroundStyle(failed ? Theme.danger : Theme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            if case .waiting = fate {
                // It waits on the phone and not at the computer: whoever leaves the talk would wait for nothing.
                Text("Keep this talk open until then.").font(.footnote).foregroundStyle(Theme.textSecondary)
                    .multilineTextAlignment(.trailing).fixedSize(horizontal: false, vertical: true)
            }
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 20) { actions }
                VStack(alignment: .trailing, spacing: 0) { actions }
            }
            .padding(.top, -6)
            if couldNotGo {
                Text("It could not be sent just now. It goes on waiting.").font(.footnote).foregroundStyle(Theme.textSecondary)
                    .multilineTextAlignment(.trailing).fixedSize(horizontal: false, vertical: true)
            }
            if let whyNotNow { WhyNotNow(why: whyNotNow) }
            if sendNow != nil {
                // Measured with Claude Code: a sentence of hers is cut, a command goes on behind her.
                Text("She breaks off her sentence and reads your message. A command that runs goes on in the background.").font(.footnote).foregroundStyle(Theme.textSecondary)
                    .multilineTextAlignment(.trailing).fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
    }

    @ViewBuilder private var actions: some View {
        if fate == .uncertain { action(Text("Open the terminal"), openTerminal) }
        switch fate {
        case .waiting:
            action(Text("Take back"), takeBack)
            if let sendNow { action(Text("Send now", comment: "Button under my message that waits until she has finished: she gets it in the middle of her work"), sendNow) }
        case .failed, .uncertain: action(Text("Back to the text field"), takeBack)
        case .sending, .unsure, .sent: EmptyView()
        }
    }

    private func action(_ title: Text, _ run: @escaping () -> Void) -> some View { LineButton(title: title, run: run) }

    private var failed: Bool { if case .failed = fate { return true } else { return false } }

    private var symbol: String {
        switch fate {
        case .waiting: return "clock"
        case .sending: return "arrow.up"
        case .sent: return "checkmark"
        case .unsure, .uncertain: return "questionmark.circle"
        case .failed: return "exclamationmark.triangle.fill"
        }
    }
}

/// My message at the computer. It needs the phone no more, and the page says so only when the computer has said that it lies there.
struct HeldWords: View {
    let message: HeldMessage
    /// Nobody knows whether she has the one before it, and nothing goes behind that.
    let isBehind: Bool
    /// Another one of mine goes before it, so the whole sentence stands there already.
    let isLater: Bool
    let isAsking: Bool
    /// Nobody answers at the moment, and it goes by itself when somebody does.
    var goesLater = false
    /// Nor when it was to go now.
    let noWord: Bool
    var sendNow: (() -> Void)?
    var whyNotNow: AgentReach.NowWhy?
    /// The tap on "Send now" came to nothing.
    var couldNotGo = false
    /// Nil: not at this moment.
    let takeBack: (() -> Void)?
    let openTerminal: () -> Void

    var body: some View {
        VStack(alignment: .trailing, spacing: 6) {
            MyWords(text: message.text)
            if !message.files.isEmpty { SentFiles(files: message.files.map { .init(name: $0.name, kind: $0.kind) }) }
            Label { Text(verbatim: words).multilineTextAlignment(.trailing) } icon: { Image(systemName: symbol) }
                .font(.footnote)
                .foregroundStyle(isBack ? Theme.danger : Theme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            if let until, !isLater, !message.isWantedBack, words != lies(until) { small(Text(verbatim: lies(until))) }
            if message.isWantedBack, !isAsking, message.fate == .asking || until != nil {
                small(Text("You asked for it back. The computer has not answered, so she may still get it. The phone asks again by itself."))
            }
            if noWord { small(Text("No answer came. She may have this message already, or it is still waiting.")) }
            if hasActions {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 20) { actions }
                    VStack(alignment: .trailing, spacing: 0) { actions }
                }
                .padding(.top, -6)
            }
            if couldNotGo {
                Text("It could not be sent just now. It goes on waiting.").font(.footnote).foregroundStyle(Theme.textSecondary)
                    .multilineTextAlignment(.trailing).fixedSize(horizontal: false, vertical: true)
            }
            if let whyNotNow { WhyNotNow(why: whyNotNow) }
            if sendNow != nil {
                small(Text("She breaks off her sentence and reads your message. A command that runs goes on in the background."))
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
    }

    @ViewBuilder private var actions: some View {
        if message.fate == .known(.uncertain) { LineButton(title: Text("Open the terminal"), run: openTerminal) }
        LineButton(title: isAsking ? Text("Asking the computer") : until == nil && message.fate != .asking ? Text("Back to the text field") : Text("Take back"), run: { takeBack?() })
            .disabled(takeBack == nil)
        if let sendNow { LineButton(title: Text("Send now", comment: "Button under my message that waits until she has finished: she gets it in the middle of her work"), run: sendNow) }
    }

    private func small(_ words: Text) -> some View {
        words.font(.footnote).foregroundStyle(Theme.textSecondary).multilineTextAlignment(.trailing).fixedSize(horizontal: false, vertical: true)
    }

    private var until: Date? { if case .known(.waits(_, let until)) = message.fate { return until } else { return nil } }
    private func lies(_ until: Date) -> String {
        String(localized: "Your message is on your computer. She gets it when she is ready. It waits until \(until.momentText(.shortened)). If she has not got it by then, it comes back. You can lock the phone.")
    }
    private var isBack: Bool { if case .known(.back) = message.fate { return true } else { return false } }
    private var hasActions: Bool { message.fate != .known(.sent) }

    private var symbol: String {
        switch message.fate {
        case .asking, .known(.uncertain): return "questionmark.circle"
        case .known(.waits): return "clock"
        case .known(.sent): return "checkmark"
        case .known(.back): return "arrow.uturn.backward"
        }
    }

    private var words: String {
        switch message.fate {
        case .asking where goesLater: return String(localized: "No connection. Keep this talk open: it goes when the phone reaches your computer again.")
        case .asking: return String(localized: "Not sure yet whether it arrived")
        case .known(.sent): return String(localized: "Sent")
        case .known(.uncertain): return String(localized: "It may have arrived. Look at the terminal before you send it again.")
        // The others say when she gets it, and the person has just taken it back.
        case .known(.waits) where message.isWantedBack: return String(localized: "Still on your computer")
        case .known(.waits) where isBehind: return String(localized: "Waits until it is certain what became of the message before it.")
        case .known(.waits(_, let until)) where isLater: return String(localized: "It goes after that one and waits until \(until.momentText(.shortened)).", comment: "Under the second and third of my messages that wait at the computer")
        case .known(.waits(.question, _)): return String(localized: "Goes when her question is answered")
        case .known(.waits(.draft, _)): return String(localized: "Waits: somebody is writing at the computer")
        case .known(.waits(.scrolled, _)): return String(localized: "Waits: somebody is looking back at the computer")
        case .known(.waits(_, let until)): return lies(until)
        case .known(.back(let why)): return why.words
        }
    }
}

extension KeptFate.Back {
    var words: String {
        switch self {
        case .late: return String(localized: "It came back: it could not be given to her within two hours.")
        case .spoken: return String(localized: "It came back: she said something new while the command waited.")
        case .cleared: return String(localized: "It came back: her conversation was begun anew.")
        case .refused: return String(localized: "It came back: nobody can type to her from here now.")
        case .dropped: return String(localized: "You took it back. Nothing was sent to her.")
        case .ended: return String(localized: "Nothing was sent. This agent has ended.")
        case .noFile: return String(localized: "Nothing was sent. The file is not on the computer any more. Add it again.")
        }
    }
}

/// The button "Send now" is not there, and that has a reason which the person can do something about.
private struct WhyNotNow: View {
    let why: AgentReach.NowWhy

    var body: some View {
        words.font(.footnote).foregroundStyle(Theme.textSecondary).multilineTextAlignment(.trailing).fixedSize(horizontal: false, vertical: true)
    }

    private var words: Text {
        switch why {
        case .untried: Text("Send now is off: kovan-app does not know this version of Claude Code yet. At the computer, 'kovan-app check --try' tries it. If that command is not there, update kovan-app.")
        case .fails: Text("Send now is off: it does not work with this version of Claude Code.")
        case .ownKeys: Text("Send now is off: you have set Ctrl+X or Ctrl+S yourself in Claude Code.")
        }
    }
}

/// A word under a message that can be tapped.
private struct LineButton: View {
    let title: Text
    let run: () -> Void
    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        Button(action: run) {
            title.font(.footnote.weight(.semibold)).foregroundStyle(isEnabled ? Theme.color(.honey) : Theme.textSecondary)
                .multilineTextAlignment(.trailing).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(Still())
    }

    /// The plain style dims a word that rests until it cannot be read any more.
    private struct Still: ButtonStyle {
        func makeBody(configuration: Configuration) -> some View { configuration.label.opacity(configuration.isPressed ? 0.6 : 1) }
    }
}

/// The field at the bottom. Closed, it says why; the draft stays.
struct TalkField: View {
    @Binding var draft: String
    let gate: TalkRoom.Gate
    /// Another message is still on its way: one after the other.
    let ready: Bool
    var focus: FocusState<Bool>.Binding
    /// This computer takes files.
    var takesFiles = false
    /// How many more go with these words.
    var places = 0
    /// Files wait for words: alone they cannot go.
    var hasFiles = false
    var choosePhotos: () -> Void = {}
    var chooseFiles: () -> Void = {}
    var ear = TalkEar.Phase.off
    var speak: () -> Void = {}
    /// Her commands can be listed. Nil: this computer has none to show.
    var openCommands: (() -> Void)?
    let send: () -> Void

    var body: some View {
        Group {
            if gate == .open {
                HStack(alignment: .bottom, spacing: takesFiles ? 0 : 8) {
                    if takesFiles {
                        AddFile(photos: choosePhotos, documents: chooseFiles) {
                            Image(systemName: "paperclip")
                                .font(.headline)
                                .foregroundStyle(Theme.textSecondary)
                                .frame(width: 48, height: 48)
                                .contentShape(Rectangle())
                        }
                        .disabled(places == 0)
                        .opacity(places == 0 ? 0.4 : 1)
                        .accessibilityLabel("Add a photo or a file")
                        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                    }
                    TextField(hasFiles ? String(localized: "Write one sentence to go with it") : String(localized: "Write to her"), text: $draft, axis: .vertical)
                        .lineLimit(1...6)
                        .font(.body)
                        .foregroundStyle(Theme.textPrimary)
                        .textFieldStyle(.plain)
                        .focused(focus)
                        // What stands in the empty field is gone with the first letter, and it is no name for whoever does not see it.
                        .accessibilityLabel(Text("Your message to her"))
                        .padding(.leading, takesFiles ? 0 : 18)
                        .padding(.vertical, 13)
                    // Whoever means to send does not begin to speak, and the other way round.
                    EarButton(phase: ear, tap: speak).padding(.trailing, takesFiles ? 8 : 0).dynamicTypeSize(...DynamicTypeSize.xxxLarge) // the places of these pictures do not grow
                    // Nothing can be sent yet, so its place is free.
                    if let openCommands, draft.isEmpty, !hasFiles {
                        Button(action: openCommands) {
                            Text(verbatim: "/")
                                .font(.system(.title3, design: .monospaced).weight(.bold))
                                .foregroundStyle(Theme.textSecondary)
                                .frame(width: 48, height: 48)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Her commands")
                        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                    } else {
                        Button(action: send) {
                            Image(systemName: "arrow.up")
                                .font(.headline.weight(.bold))
                                .foregroundStyle(Color(red: 0.16, green: 0.10, blue: 0.03))
                                .frame(width: 38, height: 38)
                                .background(Theme.accent.gradient, in: Circle())
                                .frame(width: 48, height: 48)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(!ready)
                        .opacity(ready ? 1 : 0.4)
                        .accessibilityLabel("Send")
                        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                    }
                }
            } else {
                Label { Text(verbatim: words).fixedSize(horizontal: false, vertical: true) } icon: { Image(systemName: symbol) }
                    .font(.subheadline)
                    .foregroundStyle(Theme.textSecondary)
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 2)
                    // It speaks of a card, and must not take the glass from it.
                    .dynamicTypeSize(...DynamicTypeSize.accessibility2)
                    // Its words alone: the sign was read aloud as "Block", also when it was hidden by itself.
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(Text(verbatim: words))
            }
        }
        .background(Theme.cellFill, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.7)))
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(Theme.background)
    }

    private var symbol: String { gate == .question ? "hand.raised.fill" : "eye" }

    private var words: String {
        switch gate {
        case .open: return ""
        case .question: return String(localized: "Answer the question first")
        case .ended: return String(localized: "This agent has ended. You can still read.")
        case .readOnly(.split): return String(localized: "Reading only: her window is split, and keys could reach another pane.")
        case .readOnly(.managed): return String(localized: "Reading only: this computer lets nobody type from outside.")
        case .readOnly(.oldCore): return String(localized: "Reading only: KOVAN on the computer is too old.")
        case .readOnly: return String(localized: "Reading only: it is not certain which program runs there.")
        }
    }
}

extension TalkRoom.Fate {
    var words: String {
        switch self {
        case .waiting(.question): return String(localized: "Goes when her question is answered")
        case .waiting(.draft): return String(localized: "Waits: somebody is writing at the computer")
        case .waiting(.scrolled): return String(localized: "Waits: somebody is looking back at the computer")
        case .waiting: return String(localized: "Goes when she is ready")
        case .sending: return String(localized: "On its way", comment: "My message is being handed over")
        case .sent: return String(localized: "Sent")
        case .unsure: return String(localized: "Not sure yet whether it arrived")
        case .uncertain: return String(localized: "It may have arrived. Look at the terminal before you send it again.")
        case .failed(.ended): return String(localized: "Nothing was sent. This agent has ended.")
        case .failed(.changed): return String(localized: "Nothing was sent. Something else runs there now.")
        case .failed(.badText): return String(localized: "Nothing was sent. The text is too long or holds signs that cannot be typed.")
        case .failed(.noFile): return String(localized: "Nothing was sent. The file is not on the computer any more. Add it again.")
        case .failed(.notKept): return String(localized: "Nothing was sent. The phone could not save the message first.")
        case .failed(.unsigned): return String(localized: "The phone could not use its key, so nothing was sent. That happens when it was locked at that moment. Try again. If it stays so, copy what you still need, then unpair in Settings and pair again.")
        case .failed(.clock): return String(localized: "Nothing was sent. The clocks of the phone and the computer are too far apart.")
        }
    }
}
