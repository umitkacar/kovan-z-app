import Foundation

/// One command that the person can write to her with a "/" in front. The sentence is its author's: a claim, not a promise.
public struct HerCommand: Decodable, Equatable, Identifiable, Sendable {
    public enum Origin: String, Sendable, CaseIterable {
        /// It came with the folder in which she works. Whoever wrote the project wrote it.
        case project
        case owner
        /// With a plugin or with Claude Code. Also whatever a computer of tomorrow names.
        case other
    }

    public let name: String
    public let about: String
    /// What may stand behind the name, as "[version]".
    public let hint: String?
    public let origin: Origin
    public var id: String { name }

    /// What a tap puts into the field. It sends nothing.
    public var draft: String { "/\(name) " }

    enum CodingKeys: String, CodingKey { case name, about, hint, of }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        // It goes into the field as it is, so it is looked at here as well.
        guard Self.isName(name) else { throw DecodingError.dataCorruptedError(forKey: .name, in: c, debugDescription: "no name of a command") }
        about = String(Display.seen((try? c.decode(String.self, forKey: .about)) ?? "").prefix(200))
        hint = ((try? c.decode(String.self, forKey: .hint)).map { String(Display.seen($0).prefix(80)) }).flatMap { $0.isEmpty ? nil : $0 }
        origin = (try? c.decode(String.self, forKey: .of)).flatMap(Origin.init) ?? .other
    }

    static func isName(_ text: String) -> Bool {
        (1...100).contains(text.unicodeScalars.count) && text.unicodeScalars.allSatisfy {
            !Display.unsafe($0) && ($0.properties.isAlphabetic || $0.properties.numericType != nil || "-_:.".unicodeScalars.contains($0))
        }
    }
}

public enum HerCommands {
    static let most = 300

    /// One that this app cannot read hides none of the others.
    static func read(_ data: Data) throws -> [HerCommand] {
        struct Odd: Decodable {
            let command: HerCommand?
            init(from decoder: Decoder) throws { command = try? HerCommand(from: decoder) }
        }
        struct All: Decodable { let commands: [Odd] }
        var names: Set<String> = []
        return Array(try JSONDecoder().decode(All.self, from: data).commands.compactMap(\.command).filter { names.insert($0.name).inserted }.prefix(most))
    }

    /// In the order of the computer, those of the project first and apart from the others.
    public static func groups(_ all: [HerCommand]) -> [(origin: HerCommand.Origin, commands: [HerCommand])] {
        HerCommand.Origin.allCases.compactMap { origin in
            let its = all.filter { $0.origin == origin }
            return its.isEmpty ? nil : (origin, its)
        }
    }

    /// Whatever has these words in its name or in its sentence, as a person writes them.
    public static func search(_ text: String, in all: [HerCommand]) -> [HerCommand] {
        let words = text.split { $0.isWhitespace || $0 == "/" }.map { plain(String($0)) }
        return words.isEmpty ? all : all.filter { one in
            let its = plain(one.name + " " + one.about)
            return words.allSatisfy(its.contains)
        }
    }

    /// While the person writes the name itself: "/re" finds "review". Nothing as soon as a blank stands behind it, since no name has one.
    public static func beginning(with draft: String, in all: [HerCommand], most: Int = 4) -> [HerCommand] {
        guard draft.first == "/" else { return [] }
        let wanted = plain(String(draft.dropFirst()))
        // A command of a plugin is known by its last part too: "look-up" of "docs:look-up".
        return Array(all.filter { one in
            wanted.isEmpty || plain(one.name).hasPrefix(wanted) || one.name.split(separator: ":").contains { plain(String($0)).hasPrefix(wanted) }
        }.prefix(most))
    }

    /// The dotted and the dotless i are one here: a person looks for "listele" and "LİSTELE" alike.
    private static func plain(_ text: String) -> String {
        text.replacingOccurrences(of: "ı", with: "i").replacingOccurrences(of: "İ", with: "i")
            .folding(options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "en_US_POSIX"))
    }
}
