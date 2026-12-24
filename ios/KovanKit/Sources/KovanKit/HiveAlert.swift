import CryptoKit
import Foundation

/// The key that opens alerts and does nothing else. The phone makes it, the computer seals with it, Apple never sees it.
public struct AlertKey: Codable, Equatable, Sendable {
    /// Names the key in the open, so that an alert of an older one is known at once.
    public let id: String
    public let key: Data
    /// Nil: they come directly from the computer that seals them. An app that knows no ways reads the rest all the same.
    public internal(set) var way: AlertWay?

    public init() {
        id = Base64URL.written(SymmetricKey(size: .bits128).withUnsafeBytes { Data($0) })
        key = SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) }
    }
    init(id: String, key: Data, way: AlertWay? = nil) { (self.id, self.key, self.way) = (id, key, way) }

    /// As the computer wants to have it.
    public var written: String { Base64URL.written(key) }
}

/// The way of the alerts of a computer that has no key of Apple's push service: another computer of this phone has one, and passes
/// them on, sealed. The slip is this phone's word to both. Whoever brings it can wake this phone and read nothing.
public struct AlertWay: Codable, Equatable, Sendable {
    /// The computer that passes them on, by its certificate.
    public let computer: String
    public let slip: String
    /// The address of this phone with which it has taken the slip. Nil: it has not said so yet.
    var address: String?

    init(by computer: String) {
        self.computer = computer
        slip = Base64URL.written(SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) })
    }
}

/// What the computer had to say while nobody was at it. An alert proves nothing and permits nothing: an answer goes to the
/// computer, signed, and there the question is looked at again.
public struct HiveAlert: Equatable, Sendable {
    public enum Kind: Equatable, Sendable {
        case question(Question)
        /// She waits at something that only the terminal can answer.
        case waiting
        /// An error has ended her turn, and nothing goes on before the person does something. `count`: how many have stopped at once.
        /// Then it is one alert without a name.
        case stopped(count: Int)
        /// Somebody has answered meanwhile.
        case over
        /// The person tries whether alerts arrive.
        case hello
    }

    public let kind: Kind
    /// The agent's name; empty for a trial.
    public let name: String
    public let agent: AgentID?
    public let at: Date

    /// `sealed` is what stands under `kovan` in the message that Apple carried. Nil: sealed with another key, changed on the
    /// way, or of a kind that this app does not know. Then the phone shows the words in the open, and no button.
    public static func open(_ sealed: Any?, with key: AlertKey) -> HiveAlert? {
        guard let sealed = sealed as? [String: Any], sealed["v"] as? Int == 1, sealed["k"] as? String == key.id,
              let nonce = (sealed["n"] as? String).flatMap(Base64URL.read), nonce.count == 12,
              let closed = (sealed["s"] as? String).flatMap(Base64URL.read), closed.count > 16,
              let box = try? ChaChaPoly.SealedBox(nonce: .init(data: nonce), ciphertext: closed.dropLast(16), tag: closed.suffix(16)),
              let text = try? ChaChaPoly.open(box, using: SymmetricKey(data: key.key), authenticating: Data("kovan-app-alert-1\n\(key.id)".utf8)),
              let said = try? JSONDecoder().decode(Said.self, from: text), said.v == 1 else { return nil }
        return HiveAlert(said)
    }

    private struct Said: Decodable {
        let v: Int, kind: String, agent: String?, pin: String?, process: String?, at_ms: Double, question: Question?, count: Int?
    }

    private init?(_ said: Said) {
        switch said.kind {
        case "question":
            guard let question = said.question else { return nil }
            kind = .question(question)
        case "waiting": kind = .waiting
        case "stopped":
            guard said.count.map({ $0 > 1 && said.pin == nil }) ?? true else { return nil }
            kind = .stopped(count: said.count ?? 1)
        case "over": kind = .over
        case "hello": kind = .hello
        default: return nil
        }
        name = Display.seen(said.agent ?? "")
        agent = said.pin.map { AgentID(pin: $0, process: said.process) }
        // About an agent that has no name or no place nobody can be told anything.
        if !Self.namesNobody(kind), name.isEmpty || agent == nil { return nil }
        at = Date(timeIntervalSince1970: said.at_ms / 1000)
    }

    private static func namesNobody(_ kind: Kind) -> Bool {
        switch kind {
        case .hello: true
        case .stopped(let count): count > 1
        default: false
        }
    }

    // MARK: the buttons on the lock screen

    /// So much of a command stands whole on a lock screen. To be seen on a phone before it is raised.
    static let most = (signs: 120, lines: 3, blanks: 3)

    /// What can be answered without opening the app. Each is the number of a choice of the computer.
    public struct Buttons: Equatable, Sendable {
        public let allow: Int?, deny: Int?
        public static let none = Buttons(allow: nil, deny: nil)
    }

    /// Allow only for a plain yes or no about a command that can be read whole, sign for sign, where it stands. For
    /// everything else there is a no, where the computer takes one, and the way into the app.
    public var buttons: Buttons {
        guard case .question(let question) = kind, question.isAnswerable, question.isPlainPermission, agent?.process != nil else { return .none }
        func number(_ role: Question.Choice.Role) -> Int? { question.choices.first { $0.role == role }?.n }
        return Buttons(allow: question.canBeAllowed && Self.standsWhole(question.command) ? number(.allow) : nil, deny: number(.deny))
    }

    /// By this name the app tells iOS which buttons an alert has.
    public enum Category: String, CaseIterable, Sendable { case both = "kovan.allow-deny", deny = "kovan.deny-only", none = "kovan.no-button" }
    var category: String {
        let its: Category = buttons.allow != nil && buttons.deny != nil ? .both : buttons.deny != nil ? .deny : .none
        return its.rawValue
    }

    static func standsWhole(_ command: String?) -> Bool {
        guard let command, !command.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
        // Signs and not letters: a letter can carry a thousand marks. And no wide gap, behind which the rest falls out of sight.
        let signs = command.unicodeScalars
        guard signs.count <= most.signs, command.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline).count <= most.lines else { return false }
        var blanks = 0
        for sign in signs {
            let isBlank = sign.properties.isWhitespace && !Character(sign).isNewline
            blanks = isBlank ? blanks + 1 : 0
            if blanks > most.blanks { return false }
        }
        return true
    }
}
