import Foundation

/// Whether the person can have read what a yes would let run. A command can be longer than the glass, and a card comes with its buttons: then
/// they stand there and the beginning of the command does not.
///
/// Whatever lets her go on counts only when the first line of this very command has stood on the glass since its question is there. For whoever
/// hears the screen the glass says nothing: there the reader has to have come to the command. A no counts always.
public struct CommandSight: Equatable, Sendable {
    /// A line that only passes by while the page moves was not seen.
    public static let settling = Duration.milliseconds(600)

    private var question: String?
    private var since: ContinuousClock.Instant?
    private var wasSeen = false
    private var heardSince: ContinuousClock.Instant?
    private var wasHeard = false

    public init() {}

    /// Everything up to the first thing that can be read, and its first signs. A command can begin with lines that are empty, or with spaces
    /// that fill the glass: whoever has seen those has seen nothing of it.
    public static func beginning(of text: String) -> String {
        guard let first = text.firstIndex(where: { !looksEmpty($0) }) else { return text }
        return String(text[..<first]) + text[first...].prefix(12).prefix { !$0.isWhitespace }
    }

    /// The same up to its first sign alone. In large letters on a narrow glass the first word can break, and then its last line is not the first.
    public static func firstSign(of text: String) -> String {
        guard let first = text.firstIndex(where: { !looksEmpty($0) }) else { return text }
        return String(text[...first])
    }

    /// The way to its head shows nothing of it.
    public static func beginsEmpty(_ text: String) -> Bool { text.first.map(looksEmpty) ?? false }

    /// Some letters are drawn as nothing, and no space to the computer.
    private static func looksEmpty(_ sign: Character) -> Bool {
        sign.isWhitespace || sign.unicodeScalars.allSatisfy {
            [0x2800, 0x3164, 0xFFA0, 0x115F, 0x1160].contains($0.value) || $0.properties.isDefaultIgnorableCodePoint || $0.properties.generalCategory == .control
        }
    }

    /// The first line that has something to read stands on the glass now, or it does not. Another question begins unseen.
    public mutating func shows(_ isOnGlass: Bool, of question: String, now: ContinuousClock.Instant = .now) {
        begin(question)
        if isOnGlass { since = since ?? now } else {
            if let since, now - since >= Self.settling { wasSeen = true }
            since = nil
        }
    }

    /// The screen reader stands on the command now, or on something else. As the system tells it, and not as somebody has asked for it.
    public mutating func hears(_ isOnCommand: Bool, of question: String, now: ContinuousClock.Instant = .now) {
        begin(question)
        if isOnCommand { heardSince = heardSince ?? now } else {
            if let heardSince, now - heardSince >= Self.settling { wasHeard = true }
            heardSince = nil
        }
    }

    /// Whoever sees the line and the button at the same time waits for nothing. `byEar`: the screen is read out.
    /// A card that has long been there can bring its beginning onto the glass at this very moment, under a finger that is on its way.
    public func takes(_ role: Question.Choice.Role, of question: String, byEar: Bool = false, now: ContinuousClock.Instant = .now) -> Bool {
        role == .deny || question == self.question && (wasHeard || !byEar && (wasSeen || since.map { now - $0 >= Self.settling } == true))
    }

    private mutating func begin(_ question: String) {
        if question != self.question { (self.question, since, wasSeen, heardSince, wasHeard) = (question, nil, false, nil, false) }
    }
}
