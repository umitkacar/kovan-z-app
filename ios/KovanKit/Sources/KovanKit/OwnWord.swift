import Foundation

/// A few words that the computer puts into a command itself. It says where, for she can write the same words.
public struct OwnWord: Decodable, Equatable, Sendable {
    public enum Code: String, Decodable, Sendable, CaseIterable { case everywhere, several }

    let code: Code, line: Int, text: String

    /// Of another kind than this app knows: nil, and nothing else is lost.
    struct Read: Decodable {
        let word: OwnWord?
        init(from decoder: Decoder) throws { word = try? OwnWord(from: decoder) }
    }
}

extension Question {
    /// The command as a person reads it: the computer's own words in the person's language, each at the very place that the computer names, and
    /// every other sign as it came.
    public func command(saying words: (OwnWord.Code) -> String) -> String? {
        guard let command, !ownWords.isEmpty else { return command }
        var lines = command.split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
        for own in ownWords where lines.indices.contains(own.line) && !own.text.isEmpty && lines[own.line].hasSuffix(own.text) {
            lines[own.line] = lines[own.line].dropLast(own.text.count) + words(own.code)
        }
        return lines.joined(separator: "\n")
    }
}
