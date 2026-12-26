import Foundation

/// Who calls the person and what she asks: the one thing the home screen says before anything else.
public struct HiveCall: Equatable, Sendable {
    public let session: String
    public let pane: String
    public let name: String
    /// What she asks, in her own words. Nil when nobody could read it; the terminal shows it.
    public let asks: String?
    public let question: Question?
    /// Nil with a computer that only shows.
    public let agent: AgentID?
    /// How many others wait too.
    public let others: Int
    /// She asks nothing: her last turn ended in an error, and she waits for a person.
    public let hasFailed: Bool

    /// The call to show for a reading. Whoever is shown stays until she no longer waits, so that a question never
    /// changes under the thumb because another agent began to wait as well. Whoever asks comes before one who has stopped at an
    /// error, also when that one is shown: there is nothing to answer on her card.
    public static func next(after shown: HiveCall?, in sessions: [SessionGroup]) -> HiveCall? {
        var waiting: [(session: String, pane: Pane, name: String)] = []
        for group in sessions where !group.unavailable {
            let labels = group.paneLabels
            waiting += group.agentPanes.filter(\.needsPerson)
                .map { (group.session, $0, Display.clean(labels[$0.id] ?? $0.name)) }
        }
        let asking = waiting.filter { !$0.pane.hasFailed }, first = asking.isEmpty ? waiting : asking
        let stays = first.first { one in
            one.session == shown?.session && one.pane.id == shown?.pane
        }
        guard let one = stays ?? first.first else { return nil }
        let reach = one.pane.hasFailed ? nil : one.pane.reach   // no line of her screen is taken for a question
        return HiveCall(session: one.session, pane: one.pane.id, name: one.name,
                        asks: reach?.question.map { Display.clean($0.title) } ?? lastQuestion(in: reach?.screen ?? []),
                        question: reach?.question, agent: one.pane.reach?.agent, others: waiting.count - 1, hasFailed: one.pane.hasFailed)
    }

    /// The last line of her screen that asks something. A guess would put words in her mouth, so without a question
    /// mark there is none.
    static func lastQuestion(in screen: [String]) -> String? {
        for line in screen.reversed() {
            let text = Display.clean(line).trimmingCharacters(in: decoration)
            if text.hasSuffix("?"), text.count > 1 { return text }
        }
        return nil
    }

    /// Blanks and the frames that agents draw around a question.
    private static let decoration = CharacterSet.whitespacesAndNewlines
        .union(CharacterSet(charactersIn: "\u{2500}"..."\u{257F}")).union(CharacterSet(charactersIn: "|>❯●*"))
}
