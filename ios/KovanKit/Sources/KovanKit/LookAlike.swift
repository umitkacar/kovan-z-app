import Foundation

/// A word that reads as something else than it is: "раypal" with two Cyrillic letters, or a sign that only looks like a slash.
public struct LookAlike: Decodable, Equatable, Sendable {
    public enum Script: String, Sendable { case cyrillic = "Cyrillic", greek = "Greek", armenian = "Armenian", cherokee = "Cherokee", other }

    /// As it is really written.
    public let written: String
    /// Those of its letters that are not what they seem.
    public let letters: String
    public let script: Script
    /// What a person reads there.
    public let reads: String

    enum CodingKeys: String, CodingKey { case written = "word", letters, script, reads }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        written = Display.clean(try c.decode(String.self, forKey: .written))
        letters = Display.clean(try c.decode(String.self, forKey: .letters))
        script = Script(rawValue: try c.decode(String.self, forKey: .script)) ?? .other
        reads = Display.clean(try c.decode(String.self, forKey: .reads))
    }
}

/// All of one text. A warning is never lost: one that this app cannot read hides neither the others nor the text, and it still
/// says that there is something.
public struct LookAlikes: Decodable, Equatable, Sendable {
    public let known: [LookAlike]
    public let hasUnreadable: Bool

    public static let none = LookAlikes(known: [], hasUnreadable: false)
    public var isEmpty: Bool { known.isEmpty && !hasUnreadable }

    init(known: [LookAlike], hasUnreadable: Bool) { (self.known, self.hasUnreadable) = (known, hasUnreadable) }

    private struct One: Decodable {
        let value: LookAlike?
        init(from decoder: Decoder) { value = try? LookAlike(from: decoder) }
    }

    public init(from decoder: Decoder) throws {
        guard let all = try? decoder.singleValueContainer().decode([One].self) else {
            self.init(known: [], hasUnreadable: true)
            return
        }
        self.init(known: all.compactMap(\.value), hasUnreadable: all.contains { $0.value == nil })
    }
}

extension KeyedDecodingContainer {
    /// A computer of before does not send it: then there is nothing to say.
    func lookAlikes(_ key: Key) -> LookAlikes {
        guard contains(key), (try? decodeNil(forKey: key)) != true else { return .none }
        return (try? decode(LookAlikes.self, forKey: key)) ?? LookAlikes(known: [], hasUnreadable: true)
    }
}
