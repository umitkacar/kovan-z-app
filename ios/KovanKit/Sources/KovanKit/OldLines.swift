import Foundation

/// What was said to her or stood in her terminal, oldest line first, to be searched on the phone. It lives as long as a
/// page shows it and is never written down.
public struct OldLines: Equatable, Sendable {
    /// Cleaned: a program can print anything.
    public let lines: [String]
    /// There were older ones, and only the computer has them.
    public let more: Bool
    /// Her program draws the whole screen by itself, and its older lines never reach the terminal.
    public let isWholeScreen: Bool
    /// The computer has shortened long messages, so their ends are not here.
    public let hasCutMessages: Bool
    /// The lines as they are searched, made once.
    private let folded: [String]

    public init(lines: [String], more: Bool, isWholeScreen: Bool = false, hasCutMessages: Bool = false) {
        self.lines = lines.flatMap { Self.pieces(of: Display.clean($0)) }
        (self.more, self.isWholeScreen, self.hasCutMessages) = (more, isWholeScreen, hasCutMessages)
        folded = self.lines.map(Self.fold)
    }

    /// A program can print a megabyte in one line, and no page draws that in one piece.
    static let longest = 1_000

    /// Broken after a blank where there is one, so that a word stays whole.
    static func pieces(of line: String) -> [String] {
        guard line.utf8.count > longest else { return [line] }
        var pieces: [String] = [], rest = line[...]
        while let end = rest.index(rest.startIndex, offsetBy: longest, limitedBy: rest.endIndex), end < rest.endIndex {
            let blank = rest[..<end].lastIndex(of: " ").map { rest.index(after: $0) }
            let cut = blank.flatMap { rest.distance(from: rest.startIndex, to: $0) > longest / 2 ? $0 : nil } ?? end
            pieces.append(String(rest[..<cut]))
            rest = rest[cut...]
        }
        return pieces + (rest.isEmpty ? [] : [String(rest)])
    }

    /// The words of a talk, each message under a line that says who and when. Of her work between them the steps are
    /// here: a file name or a command often stands nowhere else.
    public init(talk items: [TalkItem], more: Bool, head: (TalkItem) -> String) {
        var lines: [String] = [], hasCut = false
        for item in items {
            switch item.body {
            case .text(let text, let cut):
                if !lines.isEmpty { lines.append("") }
                lines.append(head(item))
                lines += text.split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
                hasCut = hasCut || cut
            case .work(let work): lines += work.steps.map { "› " + $0.title }
            case .other: break
            }
        }
        self.init(lines: lines, more: more, hasCutMessages: hasCut)
    }

    /// One place in the text: the lines that hold what was looked for, with a few around them.
    public struct Place: Equatable, Identifiable, Sendable {
        public let around: Range<Int>
        public let found: [Int]
        public var id: Int { around.lowerBound }

        /// The same place after so many lines came before the first one.
        public func moved(by count: Int) -> Place {
            Place(around: around.lowerBound + count..<around.upperBound + count, found: found.map { $0 + count })
        }
    }

    /// So many lines of one place are drawn together. A word of every line would else be one place of thousands.
    static let widest = 12

    /// Newest first: what a person looks for is seldom long ago. Places that touch are one, up to a height.
    public func places(of query: String, around count: Int = 2) -> [Place] {
        let query = Self.fold(query.trimmingCharacters(in: .whitespaces))
        guard !query.isEmpty else { return [] }
        var places: [Place] = []
        for (index, line) in folded.enumerated() where line.contains(query) {
            let around = max(0, index - count)..<min(lines.count, index + count + 1)
            guard let last = places.last, last.around.upperBound >= around.lowerBound else {
                places.append(Place(around: around, found: [index]))
                continue
            }
            if last.around.count < Self.widest {
                places[places.count - 1] = Place(around: last.around.lowerBound..<around.upperBound, found: last.found + [index])
            } else if last.around.contains(index) {
                places[places.count - 1] = Place(around: last.around, found: last.found + [index])
            } else {
                places.append(Place(around: last.around.upperBound..<around.upperBound, found: [index])) // no line stands twice
            }
        }
        return places.reversed()
    }

    /// Where it stands in a line, for the colour behind it.
    public static func ranges(of query: String, in line: String) -> [Range<String.Index>] {
        let query = Array(fold(query.trimmingCharacters(in: .whitespaces)))
        guard !query.isEmpty else { return [] }
        // Folding can make one letter into two, so each folded letter remembers whose it is.
        var letters: [Character] = [], owners: [String.Index] = []
        for index in line.indices {
            for letter in fold(String(line[index])) {
                letters.append(letter)
                owners.append(index)
            }
        }
        var found: [Range<String.Index>] = [], place = 0
        while place + query.count <= letters.count {
            if letters[place..<place + query.count].elementsEqual(query) {
                found.append(owners[place]..<line.index(after: owners[place + query.count - 1]))
                place += query.count
            } else {
                place += 1
            }
        }
        return found
    }

    /// As a person types on a phone: large and small letters are one, and so are ı, i, I and İ, ş and s, ü and u.
    static func fold(_ text: String) -> String {
        text.folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: nil).replacingOccurrences(of: "ı", with: "i")
    }
}

extension AgentSource {
    /// This page of a talk and all that came before it, up to `most` messages. A page that brings nothing new is the end: a
    /// computer that hands over the same one for ever would fill the search with the same lines. `more`: there is still
    /// something that was not read.
    public func everything(before page: TalkPage, with agent: AgentID, most: Int) async throws -> (items: [TalkItem], more: Bool) {
        var items = page.items, more = page.more, known = Set(items.map(\.id))
        while more, items.count < most, let first = items.first, !Task.isCancelled {
            let older = try await talk(with: agent, .older(before: first.id))
            guard older.source == page.source else { break }
            let new = older.items.filter { known.insert($0.id).inserted }
            guard !new.isEmpty else { break }
            (items, more) = (new + items, older.more)
        }
        return (items, more)
    }
}
