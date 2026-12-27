import Foundation

extension InboxItem {
    /// It stands still until the person does something. An agent that is done or has ended does not.
    public var isWaiting: Bool {
        kind != "pane" || needsReview || state == PaneState.blocked.rawValue || state == Self.turnFailed
    }

    /// Beside the states of a pane the Inbox has two of its own (docs/json-api.md of KOVAN, "inbox --json").
    static let turnFailed = "turn failed", unsentInput = "unsent input"

    /// How she looks in a list. Her word is always the item's own `state`: a list never hides an agent because
    /// it does not know her state.
    public var look: PaneLook {
        switch state {
        case Self.turnFailed: return PaneLook(state: .unknown, attention: false, hasFailed: true)
        case Self.unsentInput: return PaneLook(state: .idle, attention: false)
        default: return PaneLook(state: PaneState(rawValue: state) ?? .unknown, attention: false)
        }
    }
}

extension InboxReport {
    /// Somebody has written to her at the computer and not sent it. She rests, and the computer closes nobody over such words.
    public func hasUnsentWords(in pane: String, of session: String) -> Bool {
        items.contains { $0.id == pane && $0.session == session && $0.kind == "pane" && $0.state == InboxItem.unsentInput }
    }

    /// How many things stand still until the person does something: the number on the tab. An agent that has
    /// finished is good news and not a call, so she is in the list and not in the number.
    public var waiting: Int {
        items.filter(\.isWaiting).count
    }

    public enum Notice: Equatable, Sendable { case empty, incomplete }

    public var notice: Notice? {
        // HTTP 200 can still be a partial scan. Only a complete, error-free scan can give an all-clear.
        guard complete, errors.isEmpty else { return .incomplete }
        return items.isEmpty ? .empty : nil
    }
}
