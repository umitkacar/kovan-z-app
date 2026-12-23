/// What a page may do with the pane that it was opened on, after each reading.
///
/// The page of an agent belongs to her program. That of a plain shell belongs to the pane: `ls` in front is no end of it.
public struct OpenedPane: Sendable {
    /// The pane while the opened program is still in it. A reading without a certain program is a doubt and not an end:
    /// she stays, and nothing can be typed. Messages, answers and stops go by this one alone.
    public let hers: Pane?
    /// What the head of the page shows.
    public let shown: Pane?
    /// Who may type in the terminal. Nil: it closes.
    public let terminal: AgentReach?

    public init(_ opened: AgentID, in pane: Pane?, isShell: Bool) {
        let place = pane?.reach?.agent.pin == opened.pin ? pane : nil
        let process = place?.reach?.agent.process
        hers = process == nil || process == opened.process ? place : nil
        terminal = (isShell ? place : hers)?.reach
        guard isShell, hers == nil, let place, place.isAgent else {
            shown = isShell ? place : hers
            return
        }
        // An agent began in this shell. The page stays that of the shell and does not take her face.
        shown = Pane(id: place.id, name: place.name, window: place.window, agent: nil, state: .unknown)
    }
}

public extension Pane {
    /// Shells and other programs are none.
    var isAgent: Bool { !(agent ?? "").isEmpty }
}
