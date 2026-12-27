import Foundation

/// What a person types to find an agent. It stays on the phone.
public struct Finding: Equatable, Sendable {
    private let words: [String]

    public init(_ query: String) { words = Self.plain(query).split(whereSeparator: \.isWhitespace).map(String.init) }

    /// Nobody looks for anything.
    public var isEmpty: Bool { words.isEmpty }

    /// Each word stands in one of them, wherever and in any order.
    public func finds(_ texts: [String?]) -> Bool {
        let there = texts.compactMap { $0 }.map(Self.plain)
        return words.allSatisfy { word in there.contains { $0.contains(word) } }
    }

    /// Whoever types with one thumb leaves out marks and capitals. The two letters i of Turkish are one here: a capital of one is that of the
    /// other in the next language.
    private static func plain(_ text: String) -> String {
        text.replacingOccurrences(of: "ı", with: "i").folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: Locale(identifier: "en"))
    }
}
