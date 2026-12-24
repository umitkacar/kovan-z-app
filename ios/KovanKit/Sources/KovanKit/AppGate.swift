import Foundation

/// The door of the app on a phone that may type. It opens for its owner once and closes when the app leaves the front.
/// Only the rules are here: who asks and what is shown is the app's part.
public struct AppGate: Equatable, Sendable {
    public private(set) var isOpen: Bool
    /// The question that is on the glass now. An answer to any other one opens nothing.
    private var asking: UUID?
    /// The door asks by itself once. After a "no" the person asks: else the question would come back for ever.
    private var hasAsked = false

    /// A phone that only watches, or whose owner switched it off, has no door.
    public init(isNeeded: Bool) { isOpen = !isNeeded }

    /// The app has left the front. Not for the moment in which the question itself, a call or the control centre lies
    /// over the app: that would close the door behind everybody who has just opened it.
    public mutating func leave(isNeeded: Bool) {
        isOpen = !isNeeded
        asking = nil
        hasAsked = false
    }

    /// The id of a new question, or nil when none is to be asked.
    public mutating func ask(byItself: Bool) -> UUID? {
        guard !isOpen, asking == nil, !byItself || !hasAsked else { return nil }
        hasAsked = true
        let id = UUID()
        asking = id
        return id
    }

    /// True when this answer opened the door.
    @discardableResult
    public mutating func answer(_ id: UUID, isOwner: Bool) -> Bool {
        guard asking == id else { return false }
        asking = nil
        isOpen = isOwner
        return isOwner
    }

    public var isAsking: Bool { asking != nil }

    /// Closed as long as nobody knows whether this phone may type; then as the door says, and where none hangs yet, when one is needed.
    public static func isClosed(_ gate: AppGate?, isRead: Bool, isNeeded: Bool) -> Bool { !isRead || !(gate?.isOpen ?? !isNeeded) }

    /// Switched off in Settings, or unpaired: nothing is left to guard.
    public mutating func remove() {
        isOpen = true
        asking = nil
    }
}

/// What stands over the whole app, whatever a page has opened over itself.
public enum AppCover: Equatable, Sendable {
    case none
    /// The app is not in front, so nobody reads it in the app switcher.
    case cover
    /// Only its owner comes in.
    case door

    /// `isFilm`: the opening film. It shows nothing of anybody, and the question for the owner lies over it for a moment.
    public static func now(isClosed: Bool, isFront: Bool, isFilm: Bool) -> AppCover {
        if isFilm { return .none }
        return isClosed ? .door : isFront ? .none : .cover
    }
}
