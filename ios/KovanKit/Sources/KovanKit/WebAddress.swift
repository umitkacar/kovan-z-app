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
        guard text.count <= Self.longest, let start = Self.schemes.first(where: { text.lowercased().hasPrefix($0) }),
              text.unicodeScalars.allSatisfy(Self.belongs) else { return nil }
        let authority = text.dropFirst(start.count).prefix { !"/?#".contains($0) }
        guard !authority.isEmpty, authority.allSatisfy(\.isASCII), !authority.contains(where: { "@%".contains($0) }),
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

    /// All addresses that are written out in full, with where they stand.
    public static func all(in text: String) -> [(range: Range<String.Index>, address: WebAddress)] {
        var found: [(Range<String.Index>, WebAddress)] = []
        var from = text.startIndex
        while let start = text.range(of: "http", options: .caseInsensitive, range: from..<text.endIndex)?.lowerBound {
            from = text.index(start, offsetBy: 4)
            // In the middle of a word it is a part of something else.
            if start > text.startIndex, let before = text[..<start].last, before.isLetter || before.isNumber { continue }
            var end = text[start...].firstIndex { !$0.unicodeScalars.allSatisfy(belongs) } ?? text.endIndex
            while end > start, isPunctuation(at: text.index(before: end), of: text[start..<end]) { end = text.index(before: end) }
            guard start < end, let address = WebAddress(String(text[start..<end])) else { continue }
            found.append((start..<end, address))
            from = max(from, end)
        }
        return found
    }

    /// The point behind a sentence is no part of the address in it, and neither is the bracket that was opened before it.
    private static func isPunctuation(at last: String.Index, of text: Substring) -> Bool {
        switch text[last] {
        case ".", ",", ";", ":", "!", "?", "*", "_", "~": true
        case ")": text.count { $0 == ")" } > text.count { $0 == "(" }
        case "]": text.count { $0 == "]" } > text.count { $0 == "[" }
        default: false
        }
    }
}
