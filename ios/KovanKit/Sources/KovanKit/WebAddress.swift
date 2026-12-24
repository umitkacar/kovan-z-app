import Foundation

/// The address of a page that stands in the words of an agent or in her terminal. It opens nothing by itself: the person sees all
/// of it first, as it would be opened.
public struct WebAddress: Equatable, Sendable, Identifiable {
    public let url: URL
    /// Whose page it is.
    public let host: String
    public var id: String { shown }
    /// Exactly what would be opened, with nothing left out.
    public var shown: String { url.absoluteString }
    /// Everybody on the way can read such a page and change it.
    public var isOpenToOthers: Bool { url.scheme?.lowercased() == "http" }

    /// An agent names it so on the computer. Opened on the phone it would lead to the phone itself.
    public var isOnTheComputer: Bool {
        let host = host.hasSuffix(".") ? String(host.dropLast()) : host
        if ["localhost", "::1", "[::1]", "0.0.0.0"].contains(host) || host.hasSuffix(".localhost") { return true }
        return host.hasPrefix("127.") && host.allSatisfy { $0 == "." || ("0"..."9").contains($0) }
    }

    static let longest = 2_048

    /// Nil: no page, or an address that is made to be taken for another one. `https://bank.example@other.example` leads to the
    /// second, and a host can be written with letters of another alphabet that look like ours.
    public init?(_ text: String) {
        guard text.count <= Self.longest, let scheme = Self.scheme(of: text[...]), text.unicodeScalars.allSatisfy(Self.belongs),
              Self.isPlain(Self.authority(of: text.dropFirst(scheme.count))),
              let url = URL(string: text), let host = url.host(percentEncoded: true), !host.isEmpty else { return nil }
        self.url = url
        self.host = host.lowercased()
    }

    private static let schemes = ["https://", "http://"]

    /// Letters and digits of every language, and the signs that an address is made of. No sign that nobody sees is among them.
    private static func belongs(_ sign: Unicode.Scalar) -> Bool {
        if sign.isASCII { return (0x21...0x7E).contains(sign.value) && !"<>\"'`{}|\\^".unicodeScalars.contains(sign) }
        return sign.properties.isAlphabetic || sign.properties.numericType != nil
    }

    /// All addresses that are written out in full, with where they stand. Each sign is read once.
    public static func all(in text: String) -> [(range: Range<String.Index>, address: WebAddress)] {
        var found: [(Range<String.Index>, WebAddress)] = []
        var from = text.startIndex
        // The signs of an address that hang together: where they end, and how many there are from `at` on.
        var run = (at: text.startIndex, end: text.startIndex, count: 0)
        while let start = text.range(of: "http", options: .caseInsensitive, range: from..<text.endIndex)?.lowerBound {
            from = text.index(start, offsetBy: 4)
            // In the middle of a word it is a part of something else.
            if start > text.startIndex, let before = text[..<start].last, before.isLetter || before.isNumber { continue }
            if start < run.end {
                run = (start, run.end, run.count - text.distance(from: run.at, to: start))
            } else {
                run = (start, start, 0)
                while run.end < text.endIndex, text[run.end].unicodeScalars.allSatisfy(belongs) { (run.end, run.count) = (text.index(after: run.end), run.count + 1) }
            }
            // Longer than any address. Another one can begin further on.
            guard run.count <= longest, let scheme = scheme(of: text[start..<run.end]) else { continue }
            let authority = authority(of: text[start..<run.end].dropFirst(scheme.count))
            guard isPlain(authority) else { continue }
            let end = withoutPunctuation(text[start..<run.end])
            guard start < end, let address = WebAddress(String(text[start..<end])) else { continue }
            found.append((start..<end, address))
            from = max(from, end)
        }
        return found
    }

    /// Where an address ends. The point behind a sentence is no part of it, and neither is the bracket that was opened before it. The
    /// brackets are counted once.
    private static func withoutPunctuation(_ text: Substring) -> String.Index {
        // So many more are closed than opened.
        var round = 0, square = 0
        for sign in text {
            switch sign {
            case ")": round += 1
            case "(": round -= 1
            case "]": square += 1
            case "[": square -= 1
            default: break
            }
        }
        var end = text.endIndex
        while end > text.startIndex {
            let last = text.index(before: end)
            switch text[last] {
            case ".", ",", ";", ":", "!", "?", "*", "_", "~": break
            case ")" where round > 0: round -= 1
            case "]" where square > 0: square -= 1
            default: return end
            }
            end = last
        }
        return end
    }

    private static func scheme(of text: Substring) -> String? {
        let beginning = text.prefix(8).lowercased()
        return schemes.first { beginning.hasPrefix($0) }
    }

    private static func authority(of rest: Substring) -> Substring { rest.prefix { !"/?#".contains($0) } }

    /// There is one way only to read whose page it is.
    private static func isPlain(_ authority: Substring) -> Bool { !authority.isEmpty && authority.allSatisfy { $0.isASCII && $0 != "@" && $0 != "%" } }
}
