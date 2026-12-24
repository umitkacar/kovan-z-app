import Foundation

/// How a pane is shown: the one place that turns KOVAN's `state` and `attention` into a word,
/// a colour tone and a bee. The hive, its accessibility label and the list all read it.
///
/// KOVAN's `attention` is wider than "waiting for the person": it also marks a pane that is down
/// and an inactive agent that reported done. So the word always follows the state, and
/// `attention` only adds the `unseen` dot to a pane that is not blocked or down.
public struct PaneLook: Equatable, Sendable {
    public enum Tone: Sendable { case honey, coral, leaf, wax, dim, gray }
    public enum Bee: Sendable { case busy, calling, resting, landed, none }

    /// The state's name as an identifier, in KOVAN's English. The app shows it in the person's language.
    public let word: String
    public let tone: Tone
    public let bee: Bee
    public let unseen: Bool

    public init(state: PaneState, attention: Bool, background: Bool = false) {
        switch state {
        case .working: (word, tone, bee) = ("working", .honey, .busy)
        case .blocked: (word, tone, bee) = ("needs you", .coral, .calling)
        case .done: (word, tone, bee) = ("done", .leaf, .landed)
        case .idle where background: (word, tone, bee) = ("background", .wax, .resting)   // a program that she started runs on
        case .idle: (word, tone, bee) = ("standby", .wax, .resting)
        case .down: (word, tone, bee) = ("down", .dim, .none)
        case .unknown: (word, tone, bee) = ("unknown", .gray, .none)
        }
        unseen = attention && state != .blocked && state != .down
    }

    public var needsPerson: Bool { bee == .calling }
    public var dimmed: Bool { bee == .none }
}

public extension Pane {
    var look: PaneLook { PaneLook(state: needsPerson ? .blocked : state, attention: attention, background: background) }

    /// Nothing goes on here before the person answers. KOVAN says so when it has read it from her screen (`blocked`). A question that her
    /// hook has brought stands there all the same: seconds before KOVAN sees it, and also when an agent asks out of a command of hers
    /// and is at work for KOVAN the whole time. The hive, the queen, the comb and the Inbox ask this one place.
    var needsPerson: Bool { state == .blocked || reach?.asks == true }

    /// A program that she started runs on, and ends with her. Her own note says it, or KOVAN alone, when it reads it from her screen.
    var leavesAProgram: Bool { background || reach?.background == true }

    /// What this pane is called by itself, whatever the other panes are called.
    ///
    /// Without a name set by a person, KOVAN calls a pane "COMMAND %N", which says little when every
    /// pane runs the same agent. Such a pane takes its window's name instead ("10 docs" gives "docs").
    var ownName: String {
        guard hasAutomaticName else { return name }
        let title = Self.windowTitle(window)
        return title.isEmpty ? name : title
    }

    /// Which of the four workers she is, on every screen. It follows her own name and not the label:
    /// a label gains a pane id when a second pane gets the same name, and she must not change for that.
    var workerKind: WorkerKind { WorkerKind(for: ownName) }

    internal var hasAutomaticName: Bool { name == id || name.hasSuffix(" " + id) }

    /// `window` is "INDEX NAME": the name without its index.
    internal static func windowTitle(_ window: String) -> String {
        let parts = window.split(separator: " ", maxSplits: 1, omittingEmptySubsequences: false)
        guard parts.count == 2, !parts[0].isEmpty, parts[0].allSatisfy({ $0.isASCII && $0.isNumber }) else {
            return window.trimmingCharacters(in: .whitespaces)
        }
        return parts[1].trimmingCharacters(in: .whitespaces)
    }
}

public extension SessionGroup {
    /// The panes that run an agent: each has a cell in the hive.
    var agentPanes: [Pane] { panes.filter(\.isAgent) }
    /// Shells and other programs: no bee and no cell, only counted under the comb.
    var otherPaneCount: Int { panes.count - agentPanes.count }

    /// The name to show for each pane id: its own name, with the pane id added when two panes of the
    /// session would then read the same, also when a person gave two panes the same name. Compared as a person sees them:
    /// a sign that nobody sees must not make two agents of one name look like one.
    var paneLabels: [String: String] {
        let labels = panes.map { pane in
            let seen = Display.seen(pane.ownName)
            return (id: pane.id, text: seen.isEmpty ? pane.id : seen, automatic: pane.hasAutomaticName && pane.ownName != pane.name)
        }
        let uses = Dictionary(labels.map { ($0.text, 1) }, uniquingKeysWith: +)
        let given = Dictionary(labels.filter { !$0.automatic }.map { ($0.text, 1) }, uniquingKeysWith: +)
        var shown = Dictionary(labels.map { label in
            let shared = (label.automatic ? uses : given)[label.text, default: 0] > 1
            return (label.id, shared ? "\(label.text) \(label.id)" : label.text)
        }, uniquingKeysWith: { first, _ in first })
        // Somebody may be called "ada %2" already, by chance or on purpose. Whoever still reads like another one gets her
        // id once more. Ids differ, so it ends.
        for _ in panes.indices {
            let count = Dictionary(shown.values.map { ($0, 1) }, uniquingKeysWith: +)
            guard count.values.contains(where: { $0 > 1 }) else { break }
            for (id, label) in shown where count[label, default: 0] > 1 { shown[id] = "\(label) \(id)" }
        }
        return shown
    }
}
