import Foundation

/// What an agent wrote, split into the blocks a phone can draw. Agents write Markdown; this reads the part of
/// it that they use and shows everything else as it was written. It never fails and never drops a word.
public enum TalkText {
    public enum Block: Equatable, Sendable {
        case paragraph(String)
        case heading(String)
        /// `mark` is the bullet or the number as written; `level` counts the indentation from 0.
        case item(mark: String, level: Int, String)
        case quote(String)
        /// Code, and tables too: both need their columns, so they scroll sideways and never wrap.
        case code(language: String?, String)
        case line
    }

    public static func blocks(_ raw: String) -> [Block] {
        var out: [Block] = []
        var words: [String] = []     // the lines of the open paragraph
        var table: [String] = []
        var fence: (mark: String, indent: Int, language: String?, lines: [String])?

        func closeParagraph() {
            if !words.isEmpty { out.append(.paragraph(words.joined(separator: "\n"))) }
            words = []
        }
        func closeTable() {
            // One line with a bar in it is a sentence, not a table.
            if table.count > 1 {
                closeParagraph()
                out.append(.code(language: nil, table.joined(separator: "\n")))
            } else {
                words += table
            }
            table = []
        }

        for written in lines(raw) {
            let line = clean(written)
            let indent = line.prefix { $0 == " " }.count
            let text = line.trimmingCharacters(in: .whitespaces)

            if var open = fence {
                if text.hasPrefix(open.mark), text.allSatisfy({ $0 == open.mark.first }) {
                    out.append(.code(language: open.language, open.lines.joined(separator: "\n")))
                    fence = nil
                } else {
                    // Her tabs stay in a box of code: it is copied to be run. The glass draws them as blanks.
                    open.lines.append(String(written.dropFirst(min(written.prefix { $0 == " " }.count, open.indent))))
                    fence = open
                }
                continue
            }

            if text.hasPrefix("|") {
                table.append(text)
                continue
            }
            closeTable()

            if let mark = fenceMark(text) {
                closeParagraph()
                let language = text.dropFirst(mark.count).trimmingCharacters(in: .whitespaces)
                fence = (mark, indent, language.isEmpty ? nil : language, [])
            } else if text.isEmpty {
                closeParagraph()
            } else if isLine(text) {
                closeParagraph()
                out.append(.line)
            } else if let heading = heading(text) {
                closeParagraph()
                out.append(.heading(heading))
            } else if text.hasPrefix(">") {
                closeParagraph()
                let quoted = text.dropFirst().trimmingCharacters(in: .whitespaces)
                if case .quote(let before)? = out.last {
                    out[out.count - 1] = .quote(before + "\n" + quoted)
                } else {
                    out.append(.quote(quoted))
                }
            } else if let (mark, rest) = item(text) {
                closeParagraph()
                out.append(.item(mark: mark, level: min(indent / 2, 4), rest))
            } else if words.isEmpty, indent > 0, case .item(let mark, let level, let before)? = out.last {
                out[out.count - 1] = .item(mark: mark, level: level, before + "\n" + text)
            } else {
                words.append(text)
            }
        }
        closeTable()
        // An answer that is still being written, or was cut, can end inside a code block.
        if let open = fence { out.append(.code(language: open.language, open.lines.joined(separator: "\n"))) }
        closeParagraph()
        return out
    }

    /// Bold, italic and code inside one block. A link becomes its words and its address, both readable and
    /// neither one a button here: the app marks the address alone, and asks before it opens (WebAddress).
    ///
    /// Markdown can also hide words: a link without words, a link definition, a title, an entity such as
    /// `&#x202E;`. When one letter or digit of the source would be missing, the text is shown as it was written.
    public static func inline(_ raw: String) -> AttributedString {
        let text = clean(raw)
        let options = AttributedString.MarkdownParsingOptions(
            interpretedSyntax: .inlineOnlyPreservingWhitespace, failurePolicy: .returnPartiallyParsedIfPossible)
        guard let parsed = try? AttributedString(markdown: signsInNames(text), options: options) else { return AttributedString(text) }
        var out = AttributedString()
        for run in parsed.runs {
            let address = (run.link ?? run.imageURL).map { bare($0.absoluteString) }
            let shown = String(parsed[run.range].characters)
            let words = address == nil ? shown : bare(shown)
            if words == "\u{FFFC}" { return AttributedString(text) } // a picture without words
            var piece = AttributedString(clean(words))
            piece.inlinePresentationIntent = run.inlinePresentationIntent
            out += piece
            if let address, String(piece.characters) != address {
                out += AttributedString(" (\(clean(address)))")
            }
        }
        return keeps(String(out.characters), everyWordOf: text) ? out : AttributedString(text)
    }

    /// The parser takes the marks of `signsInNames` for a part of an address; they are not.
    private static func bare(_ address: String) -> String {
        ["\\", "%5C"].reduce(address) { $0.replacingOccurrences(of: $1 + "_", with: "_").replacingOccurrences(of: $1 + "*", with: "*") }
    }

    /// `__init__.py` and `2*3*4` are names and sums here, not bold and italic. Code spans stay untouched.
    private static func signsInNames(_ text: String) -> String {
        let chars = Array(text)
        func run(_ sign: Character, at start: Int) -> Int { chars[start...].prefix { $0 == sign }.count }
        func word(_ index: Int) -> Bool { chars.indices.contains(index) && (chars[index].isLetter || chars[index].isNumber) }
        var out = ""
        var i = 0
        while i < chars.count {
            if chars[i] == "`" {
                let ticks = run("`", at: i)
                var end = i + ticks
                var closed = false
                while end < chars.count, !closed {
                    let next = chars[end] == "`" ? run("`", at: end) : 0
                    end += max(next, 1)
                    closed = next == ticks
                }
                let stop = closed ? end : i + ticks // a mark that never closes is only a sign
                out += String(chars[i..<stop])
                i = stop
            } else if chars[i] == "_", run("_", at: i) > 1 {
                let count = run("_", at: i)
                out += String(repeating: "\\_", count: count)
                i += count
            } else if chars[i] == "*", run("*", at: i) == 1, word(i - 1), word(i + 1) {
                out += "\\*"
                i += 1
            } else {
                out.append(chars[i])
                i += 1
            }
        }
        return out
    }

    /// True when the letters and digits of `source` are all in `shown`, in the same order.
    private static func keeps(_ shown: String, everyWordOf source: String) -> Bool {
        var rest = shown.unicodeScalars.makeIterator()
        for wanted in source.unicodeScalars where wanted.properties.isAlphabetic || wanted.properties.numericType != nil {
            var found = false
            while !found, let next = rest.next() { found = next == wanted }
            guard found else { return false }
        }
        return true
    }

    /// The same text for the ear. Nobody wants to hear code letter by letter, or an address to its end.
    public enum Spoken: Equatable, Sendable {
        case words(String)
        /// Something to look at stands here.
        case code
    }

    public static func spoken(_ raw: String) -> [Spoken] {
        var out: [Spoken] = []
        for block in blocks(raw) {
            switch block {
            case .paragraph(let text), .heading(let text), .quote(let text), .item(_, _, let text):
                let words = String(inline(text).characters)
                    .replacingOccurrences(of: #"\((?:https?|mailto|tel):[^)]*\)"#, with: "", options: .regularExpression) // the words before it say where it leads
                    .replacingOccurrences(of: #"https?://(?:www\.)?([^\s/)]+)[^\s)]*"#, with: "$1", options: .regularExpression)
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if words.contains(where: { $0.isLetter || $0.isNumber }) { out.append(.words(words)) }
            case .code:
                if out.last != .code { out.append(.code) }
            case .line:
                break
            }
        }
        return out
    }

    /// For the clipboard: what the person has read, without a sign that cannot be seen. A tab stays one, since code can need it.
    public static func copied(_ text: String) -> String {
        let plain = text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        return plain.split(separator: "\t", omittingEmptySubsequences: false).map { clean(String($0)) }.joined(separator: "\t")
    }

    /// `Display.clean` for text of many lines: line breaks stay, a tab becomes spaces, and the two joiners
    /// that belong to an emoji stay with it.
    public static func clean(_ text: String) -> String {
        var out = String.UnicodeScalarView()
        var before: Unicode.Scalar?
        for s in text.unicodeScalars {
            if s == "\n" {
                out.append(s)
            } else if s == "\t" {
                out.append(contentsOf: "    ".unicodeScalars)
            } else if s.value == 0xFE0F || s.value == 0x200D, let b = before,
                      b.value == 0xFE0F || (b.value > 0xFF && b.properties.isEmoji) || b.properties.isEmojiModifier {
                out.append(s)
            } else {
                out.append(Display.unsafe(s) ? " " : s)
            }
            before = s
        }
        return String(out)
    }

    private static func lines(_ raw: String) -> [String] {
        copied(raw).split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
    }

    private static func fenceMark(_ text: String) -> String? {
        for sign in ["`", "~"] {
            let mark = text.prefix { String($0) == sign }
            // Three signs open a block; more signs on the same line mean code inside a sentence.
            if mark.count >= 3, !text.dropFirst(mark.count).contains(sign) { return String(mark) }
        }
        return nil
    }

    private static func isLine(_ text: String) -> Bool {
        let signs = text.filter { $0 != " " }
        return signs.count >= 3 && ["-", "*", "_"].contains { sign in signs.allSatisfy { String($0) == sign } }
    }

    private static func heading(_ text: String) -> String? {
        let level = text.prefix { $0 == "#" }.count
        guard (1...6).contains(level), text.dropFirst(level).first == " " else { return nil }
        return text.dropFirst(level).trimmingCharacters(in: .whitespaces)
    }

    private static func item(_ text: String) -> (String, String)? {
        if let sign = text.first, "-*+•".contains(sign), text.dropFirst().first == " " {
            return ("•", text.dropFirst(2).trimmingCharacters(in: .whitespaces))
        }
        let digits = text.prefix { ("0"..."9").contains($0) }
        let rest = text.dropFirst(digits.count)
        guard (1...3).contains(digits.count), let dot = rest.first, ".)".contains(dot), rest.dropFirst().first == " " else { return nil }
        return ("\(digits)\(dot)", rest.dropFirst(2).trimmingCharacters(in: .whitespaces))
    }
}
