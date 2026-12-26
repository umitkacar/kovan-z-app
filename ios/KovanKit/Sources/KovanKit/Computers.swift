import Foundation

/// The computers that this phone is paired with. One of them is open at a time, and what belongs to one is kept apart from
/// the others: its pairing with its key, the drafts of its talks, the folder that was used last.
///
/// Who a computer is says its certificate, the same thing that the line trusts. A name can be given twice, an address can
/// change, and a certificate that was made anew is a new computer.
public struct Computers {
    public static let most = 8

    let service: String
    /// Where the drafts lie, below a folder for each computer.
    let folder: URL
    let defaults: UserDefaults
    /// Tests on macOS: adds and deletes fail for real.
    let refuses: Bool

    public init() { self.init(service: PairingKeychain.standard.service, folder: .applicationSupportDirectory, defaults: .standard) }

    init(service: String, folder: URL, defaults: UserDefaults, refuses: Bool = false) {
        (self.service, self.folder, self.defaults, self.refuses) = (service, folder, defaults, refuses)
    }

    /// The one item of the time when a phone knew one computer.
    private var old: PairingKeychain { shelf("default") }
    private func shelf(_ computer: String) -> PairingKeychain {
        PairingKeychain(service: service, account: computer, dataProtectionKeychain: refuses)
    }

    // MARK: who is there

    /// By name; two of the same name keep their order.
    public var all: [Pairing] {
        var found = PairingKeychain.accounts(of: service).filter { $0 != "default" }.compactMap { shelf($0).load() }
        // The old one, as long as it could not be moved: the phone is paired all the same.
        if let old = old.load(), !found.contains(where: { $0.computer == old.computer }) { found.append(old) }
        return found.sorted { ($0.name.lowercased(), $0.computer) < ($1.name.lowercased(), $1.computer) }
    }

    /// The same, or nil when it cannot be known now. A locked phone keeps its pairings to itself, and that looks like having none.
    public func read(isUnlocked: Bool) -> [Pairing]? {
        let all = all
        return all.isEmpty && (!isUnlocked || PairingKeychain.keepsBack(service)) ? nil : all
    }

    /// The one that was open last, else the first.
    public var open: Pairing? {
        let all = all, last = defaults.string(forKey: Self.openKey)
        return all.first { $0.computer == last } ?? all.first
    }
    static let openKey = "computer.open"

    public func choose(_ computer: String) { defaults.set(computer, forKey: Self.openKey) }

    /// A computer that is known already takes no new place.
    public func hasRoom(for computer: String) -> Bool {
        let all = all
        return all.count < Self.most || all.contains { $0.computer == computer.lowercased() }
    }

    // MARK: one computer

    /// Adds it, or takes the place of its own entry and of no other. False: nothing has changed.
    @discardableResult
    public func save(_ pairing: Pairing) -> Bool {
        guard hasRoom(for: pairing.computer), shelf(pairing.computer).save(pairing) else { return false }
        // An old entry of this computer that cannot move yet must not come back over this one at the next start.
        if old.load()?.computer == pairing.computer { old.save(pairing) }
        return true
    }

    /// Takes off this one: its pairing with its key, its drafts, its last folders, and how far the person has seen.
    public func remove(_ computer: String) -> (isGone: Bool, draftsAreGone: Bool) {
        var isGone = shelf(computer).clear()
        if old.load()?.computer == computer { isGone = old.clear() && isGone }
        for kind in Folder.allCases { defaults.removeObject(forKey: kind.key(computer)) }
        defaults.removeObject(forKey: SeenMark.key(computer))
        defaults.removeObject(forKey: SeenEnds.key(computer))
        defaults.removeObject(forKey: Beginnings.key(computer))
        rename(computer, to: "")
        if defaults.string(forKey: Self.openKey) == computer { defaults.removeObject(forKey: Self.openKey) }
        return (isGone, memory(of: computer).clear())
    }

    // MARK: names

    /// The name that the person gave it, on this phone alone. An empty one takes it back.
    public func rename(_ computer: String, to name: String) {
        let name = String(Display.clean(name).trimmingCharacters(in: .whitespacesAndNewlines).prefix(64))
        if name.isEmpty { defaults.removeObject(forKey: Self.nameKey(computer)) } else { defaults.set(name, forKey: Self.nameKey(computer)) }
    }
    static func nameKey(_ computer: String) -> String { "computer.name.\(computer)" }

    /// What each is called: never two the same. Where two would be, the address stands behind the name, and where that is not
    /// enough, the beginning of the certificate.
    public func names(of all: [Pairing]) -> [String: String] {
        let plain = Dictionary(uniqueKeysWithValues: all.map { ($0.computer, defaults.string(forKey: Self.nameKey($0.computer)) ?? Display.clean($0.name)) })
        func alike(_ names: [String: String], _ one: Pairing) -> Bool { all.count { names[$0.computer]?.lowercased() == names[one.computer]?.lowercased() } > 1 }
        var names = plain
        for one in all where alike(plain, one) { names[one.computer] = "\(plain[one.computer] ?? "") · \(one.address)" }
        let placed = names
        for one in all where alike(placed, one) { names[one.computer] = "\(placed[one.computer] ?? "") · \(one.computer.prefix(8))" }
        return names
    }

    /// What a pairing code would do here. The person reads it before anything happens.
    public enum Arrival: Equatable, Sendable {
        case first
        /// Beside those that are there.
        case new
        /// Its own entry is made anew.
        case known
        /// A name that is there already, and another certificate: set up again, or somebody else.
        case newOfKnownName
        case noRoom
    }
    public func arrival(of offer: PairingOffer) -> Arrival {
        let all = all, computer = offer.fp.lowercased()
        if all.contains(where: { $0.computer == computer }) { return .known }
        guard all.count < Self.most else { return .noRoom }
        // As the person sees it: without blanks and hidden signs, in small letters. Both the name that the computer
        // gave itself and the one that the person gave it here can be borrowed by a stranger.
        func plain(_ name: String) -> String { Display.seen(name).filter { !$0.isWhitespace }.lowercased() }
        if let name = offer.name.map(plain), !name.isEmpty,
           all.contains(where: { plain($0.name) == name || defaults.string(forKey: Self.nameKey($0.computer)).map(plain) == name }) { return .newOfKnownName }
        return all.isEmpty ? .first : .new
    }

    /// The folder that was used last. Its id is made from the path alone, so it can be the same on two computers.
    public enum Folder: String, CaseIterable, Sendable {
        case tasks, agents
        public func key(_ computer: String) -> String { "\(rawValue).project.\(computer)" }
    }

    func memory(of computer: String) -> TalkMemory { TalkMemory(folder: Self.talk(of: computer, in: folder)) }
    static func talk(of computer: String, in folder: URL) -> URL {
        folder.appending(path: "computers/\(computer.isEmpty ? "none" : computer)/talk", directoryHint: .isDirectory)
    }

    public func prune() { for one in all { memory(of: one.computer).prune() } }

    // MARK: from the time of one computer

    /// Moves the one old entry to its own place, and its drafts with it. The old one goes last, when the new one was read back
    /// and the drafts have moved; whatever fails before that is tried again at the next start.
    public func moveOld() {
        guard let pairing = old.load() else { return }
        let new = shelf(pairing.computer)
        // Another pairing of the same computer in the old place: an app of before has made it since.
        if new.load()?.deviceID != pairing.deviceID, !new.save(pairing) { return }
        guard let back = new.load(), back.deviceID == pairing.deviceID, back.key == pairing.key, back.token == pairing.token else { return }
        guard moveDrafts(to: Self.talk(of: pairing.computer, in: folder)) else { return }
        if defaults.string(forKey: Self.openKey) == nil { choose(pairing.computer) }
        for kind in Folder.allCases { defaults.removeObject(forKey: "\(kind.rawValue).project") }
        old.clear()
    }

    private func moveDrafts(to new: URL) -> Bool {
        let files = FileManager.default, drafts = folder.appending(path: "talk", directoryHint: .isDirectory)
        guard files.fileExists(atPath: drafts.path) else { return true }
        do {
            try files.createDirectory(at: new.deletingLastPathComponent(), withIntermediateDirectories: true)
            guard files.fileExists(atPath: new.path) else {
                try files.moveItem(at: drafts, to: new)
                return true
            }
            for file in try files.contentsOfDirectory(at: drafts, includingPropertiesForKeys: nil) {
                let place = new.appending(path: file.lastPathComponent)
                if !files.fileExists(atPath: place.path) { try files.moveItem(at: file, to: place) }
            }
            try files.removeItem(at: drafts)
            return true
        } catch {
            return false
        }
    }
}

extension Pairing {
    /// Which computer this is: the fingerprint of its certificate.
    public var computer: String { fp.lowercased() }
}

/// The page of one pane. It names its computer: the same session and the same pane exist on another one too.
public struct HiveTarget: Hashable, Sendable {
    public let computer: String, session: String, pane: String, title: String
    /// The person comes for her question, and its card stands in the talk. Another target than the one without it, so a page of hers that is
    /// open already becomes a new one at the card.
    public let atQuestion: Bool

    public init(computer: String, session: String, pane: String, title: String, atQuestion: Bool = false) {
        (self.computer, self.session, self.pane, self.title, self.atQuestion) = (computer, session, pane, title, atQuestion)
    }

    /// The same agent, wherever on her page the person wants to go.
    public func leads(to other: HiveTarget) -> Bool { (computer, session, pane) == (other.computer, other.session, other.pane) }

    /// Whoever is there now. Nobody, when these are the sessions of another computer.
    public func pane(in sessions: [SessionGroup], of computer: String) -> Pane? {
        guard computer == self.computer else { return nil }
        return sessions.first { $0.session == session }?.panes.first { $0.id == pane }
    }
}

/// Which computer is open. Whatever is asked of one carries a pass, and an answer counts only while its pass holds: not after
/// a change, and also not when the person has come back to the same one meanwhile.
public struct OpenComputer {
    public struct Pass: Equatable, Sendable { fileprivate let number: Int }
    private var number = 0

    public init() {}
    public var pass: Pass { Pass(number: number) }
    public mutating func change() { number += 1 }
    public func holds(_ pass: Pass) -> Bool { pass.number == number }
}

/// Whether the open computer still knows this phone. One "unauthorized" is not enough: a computer under a heavy load has said it
/// about a good signature. It takes a second one, to a reading that left the phone some seconds after the first, and even then
/// nothing is thrown away here: the key and the drafts go when the person says so.
public struct Acquaintance {
    public enum State: Equatable, Sendable { case known, doubtful, off }
    static let patience: TimeInterval = 5

    public private(set) var state = State.known
    private var first = Date.distantPast

    public init() {}

    public mutating func heard() { self = Acquaintance() }

    /// `asked`: when the reading left that was refused.
    public mutating func refused(asked: Date, now: Date = Date()) {
        switch state {
        case .known: (state, first) = (.doubtful, now)
        case .doubtful: if asked.timeIntervalSince(first) >= Self.patience { state = .off }
        case .off: break
        }
    }
}
