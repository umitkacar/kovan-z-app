import Foundation

/// What a computer says about alerts, and by whose way they go.
public struct AlertWord: Equatable, Sendable {
    public let answer: AlertAnswer
    /// It has a key and passes on for others. Nil: it does not know that there are ways.
    public let passes: Bool?
    /// The computer by whose way its alerts go.
    public let by: String?

    public init(_ answer: AlertAnswer, passes: Bool? = nil, by: String? = nil) { (self.answer, self.passes, self.by) = (answer, passes, by) }
}

/// Where a computer finds the one that passes its alerts on.
public struct AlertHelper: Encodable, Equatable, Sendable {
    let fingerprint: String, name: String, addresses: [Address], slip: String
}

/// Another computer of this phone, which may have a key.
public struct OtherSender: Sendable {
    public let computer: String
    /// What the person calls it.
    public let name: String
    let addresses: [Address]
    let source: any AgentSource

    public init(computer: String, name: String, addresses: [Address], source: any AgentSource) {
        (self.computer, self.name, self.source) = (computer, Display.seen(name), source)
        self.addresses = Array(addresses.prefix(4)) // more are none for the computer
    }
}

/// One for whom a computer passes alerts on.
public struct PassedOn: Equatable, Sendable, Identifiable, Decodable {
    public let id: String
    /// The computer whose alerts they are, and the phone that they wake.
    public let name: String, phone: String
    /// The fingerprint of that computer. Two may have one name.
    let computer: String?
    public let isMine: Bool
    public let usedAt: Date?

    enum CodingKeys: String, CodingKey { case id, name, phone, mine, used_ms, computer = "for" }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = Display.seen(try c.decode(String.self, forKey: .name))
        phone = Display.seen(try c.decode(String.self, forKey: .phone))
        computer = (try? c.decode(String.self, forKey: .computer)).flatMap { Fingerprint.isValid($0) ? $0 : nil }
        isMine = try c.decode(Bool.self, forKey: .mine)
        usedAt = try c.decodeIfPresent(Double.self, forKey: .used_ms).map { Date(timeIntervalSince1970: $0 / 1000) }
    }

    /// The beginning of its fingerprint, when another computer in the list has the same name: else nobody could tell whose alerts end.
    public func sign(among all: [PassedOn]) -> String? {
        guard let computer, all.contains(where: { $0.name == name && $0.computer != computer }) else { return nil }
        return Fingerprint.beginning(computer)
    }

    /// Its name for a question or a voice, with the sign where it needs one.
    public func called(among all: [PassedOn]) -> String { sign(among: all).map { "\(name) (\($0))" } ?? name }
}
