import Foundation

/// Spoken words on their way into a field: what stood there stays, and what was heard comes behind it.
public struct SpokenWords: Equatable, Sendable {
    private let before: String
    private var said = ""
    private var now = ""

    public init(after draft: String) { before = draft }

    /// The recogniser says again and again what it has heard so far. After a pause it either goes on with the whole or
    /// begins anew: both are taken, and nothing that was said gets lost or stands there twice.
    public mutating func hear(_ text: String, pause: Bool = false) {
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        if !said.isEmpty, text == said || text.hasPrefix(said + " ") {
            now = String(text.dropFirst(said.count)).trimmingCharacters(in: .whitespaces)
        } else {
            now = text
        }
        if pause {
            said = Self.joined(said, now)
            now = ""
        }
    }

    public var hasWords: Bool { !said.isEmpty || !now.isEmpty }

    /// What stands in the field now.
    public var draft: String { hasWords ? Self.joined(before, Self.joined(said, now)) : before }

    private static func joined(_ a: String, _ b: String) -> String {
        if a.isEmpty || b.isEmpty { return a + b }
        return a.last!.isWhitespace ? a + b : a + " " + b
    }
}
