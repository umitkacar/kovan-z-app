import Foundation

/// Whether the computer sends alerts to this phone, in its own words.
public enum AlertState: Equatable, Sendable {
    case on, off
    case unavailable(Why)

    public enum Why: String, Sendable {
        /// The owner has given the computer no key of Apple's push service.
        case noKey = "no_key"
        /// The key is for another app, as for a build out of Xcode.
        case otherApp = "other_app"
        /// Apple does not take the key any more.
        case refused
        /// Apple does not know this phone's address any more. The next start sends a new one.
        case address
        /// The computer cannot speak with Apple, or did not reach it the last time.
        case noWay = "no_way"
        /// The computer that passes them on was not reached.
        case silent
        /// That one passes nothing on for this computer any more: a person has ended it there, or it has forgotten this phone.
        case noSlip = "no_slip"
        /// The owner of one of the two does not want alerts to go by way of another computer.
        case closed
        case other
    }
}

/// What came back when the phone asked for alerts, or for none.
public enum AlertAnswer: Equatable, Sendable {
    case state(AlertState)
    /// The program on the computer knows no alerts yet.
    case oldHost
    case notAllowed
    case noAnswer
}

/// What became of a trial.
public enum AlertTrial: Equatable, Sendable {
    /// Apple has taken it. Whether it arrives the person sees.
    case sent
    case unsure
    case notReady(AlertState)
    /// The last one is less than ten seconds old.
    case busy
    case noAnswer
}

/// What only the phone itself can do.
@MainActor
public protocol AlertPhone {
    /// Whether the person lets this app show alerts. `asks`: iOS may ask now.
    func mayShow(asks: Bool) async -> Bool
    /// The address that Apple gave this app on this phone.
    func address() async -> Data?
    /// Gives the address back, so that nothing arrives any more, from whomever it comes.
    func giveBack()
}

/// The switch of the alerts for one computer. A key in the Keychain means that the person wants them.
@MainActor
public final class AlertSwitch: ObservableObject {
    public enum Phase: Equatable, Sendable {
        /// Nobody has asked the computer yet.
        case unknown
        case off, on
        /// The person has not allowed it, or has taken it back in the settings of the phone.
        case notAllowedHere
        /// It is on for the phone, and the computer says why nothing comes.
        case unavailable(AlertState.Why)
        case oldHost
        /// This phone only watches.
        case notAllowedThere
        /// iOS gave no address, or the phone could not keep the key. Nothing was switched on.
        case failed
        /// The computer did not answer. It is asked again when the app starts the next time.
        case unsure
    }

    @Published public private(set) var phase = Phase.unknown
    @Published public private(set) var isBusy = false
    /// This computer can send alerts. The key for that belongs to whoever publishes the app, so most computers have none, and a person
    /// is not shown a switch that can never work.
    @Published private var canSend = false
    /// It has no key of its own and can hand them to another one.
    @Published private var knowsWays = false
    /// Another computer of this phone has said that it can pass them on. While that one is only silent, this stays.
    @Published private var couldPass = false
    /// Also when they were switched on and the computer has lost its key since: then the page says why nothing comes. Whoever has no
    /// computer with a key is told nothing of one.
    public var isOffered: Bool { canSend || isWanted || couldPass }
    /// What the person calls the computer by whose way they go, or would go. Nil: they come directly, or nobody can pass them on.
    @Published public private(set) var helper: String?
    /// One of the others has not answered whether it can. That is no no: nobody knows it now.
    @Published public private(set) var silent: String?
    /// The page has asked the others whether one can pass them on.
    @Published public private(set) var hasAsked = false
    /// Directly or by way of another one.
    public var canCome: Bool { canSend || helper != nil }
    /// For whom this computer passes alerts on.
    @Published public private(set) var passesFor: [PassedOn] = []
    /// The other computers of this phone, and what the person calls this one.
    public var others: () -> [OtherSender] = { [] }
    public var name: () -> String = { "" }
    private var found: OtherSender?
    /// Called when the address had to be given back. Another computer sends to the same one, so it has to be asked for again at once.
    public var gaveBack: () -> Void = {}
    public var isWanted: Bool { keys.key(of: computer) != nil }

    private let source: any AgentSource
    private let phone: any AlertPhone
    private let keys: any AlertKeys
    private let computer: String
    private let app: String
    /// The address that the computer knows, as far as it has said so to this very start of the app.
    private var told: Data?

    /// `computer`: the fingerprint of its certificate. `app`: the id of this very build.
    public init(_ source: any AgentSource, phone: any AlertPhone, keys: any AlertKeys, computer: String, app: String) {
        (self.source, self.phone, self.keys, self.computer, self.app) = (source, phone, keys, computer, app)
    }

    /// Whether there is anything to offer. A broken line has said nothing.
    public func look() async { hear(await source.alertWord()) }

    private func hear(_ word: AlertWord) {
        switch word.answer {
        case .state(.unavailable(.noKey)), .oldHost, .notAllowed: canSend = false
        case .state: canSend = word.by == nil
        case .noAnswer: return
        }
        knowsWays = !canSend && word.passes != nil
    }

    /// The settings are open: here, and not at each start of the app, the others are asked whether there is anything to offer.
    public func offer() async {
        await alone {
            guard !canSend, !isWanted else { return }
            if !knowsWays { hear(await source.alertWord()) }
            if knowsWays { await find() }
            // Taken back here alone: the page hangs on this row, and would go from under the person who reads on it why nothing comes.
            if found == nil, silent == nil { couldPass = false }
        }
    }

    /// The page is open. The others are asked once more, and the computer says how it stands now: one
    /// whose alerts go by way of another asks that one first.
    public func open() async {
        await start()
        if phase == .on, keys.key(of: computer)?.way == nil, case let word = await source.alertWord(), word.by == nil, word.answer == .state(.off) {
            told = nil // it threw the address away while the app was running, and has to hear it again
            await start()
        }
        await alone {
            let word = await source.alertWord()
            hear(word)
            if let way = keys.key(of: computer)?.way {
                helper = others().first { $0.computer == way.computer }?.name
                if word.by == way.computer {
                    switch word.answer {
                    case .state(.on): phase = .on
                    case .state(.unavailable(let why)): phase = .unavailable(why)
                    default: break
                    }
                }
            } else if canSend {
                (helper, found, silent) = (nil, nil, nil)
            } else if knowsWays {
                await find()
            }
            passesFor = word.passes == true ? await source.passesFor() ?? [] : []
        }
        hasAsked = true
    }

    /// The first of the others, in the order of the person, that has a key and passes on.
    private func find() async {
        let all = others()
        let words = await withTaskGroup(of: (String, AlertWord).self) { group in
            for one in all { group.addTask { (one.computer, await one.source.alertWord()) } }
            var words: [String: AlertWord] = [:]
            for await (computer, word) in group { words[computer] = word }
            return words
        }
        found = all.first { words[$0.computer]?.passes == true }
        helper = found?.name
        silent = found == nil ? all.first { words[$0.computer]?.answer == .noAnswer }?.name : nil
        if found != nil { couldPass = true }
    }

    /// The person ends what this computer does for another one.
    public func end(_ row: PassedOn.ID) async {
        await alone {
            _ = await source.endPassing(row)
            if let now = await source.passesFor() { passesFor = now }
        }
    }

    /// The person switches them on. Each time with a new key: what was sealed before opens no more.
    public func turnOn() async {
        await alone {
            guard await phone.mayShow(asks: true) else { return phase = .notAllowedHere }
            guard let address = await phone.address() else { return phase = .failed }
            var key = AlertKey()
            if !canSend, knowsWays, found == nil { await find() } // switched off a moment ago, for example
            if !canSend, let found { key.way = AlertWay(by: found.computer) }
            // First on this phone: the computer may send the first one at once. And no slip goes out that this phone could not take back.
            guard keys.save(key, of: computer) else { return phase = .failed }
            await tell(address, key)
        }
    }

    /// At each start of the app and each time that the person comes back: iOS may have given another address, the person may have
    /// changed their mind in its settings, and the address may have been given back because of another computer. iOS is asked
    /// each time, the computer only when it has something to hear.
    public func start() async {
        await alone {
            guard let key = keys.key(of: computer) else { return phase = .off }
            guard await phone.mayShow(asks: false) else {
                // The key stays: when the person allows it again, the next start brings them back.
                _ = await source.alertsOff()
                _ = await endWay(key)
                told = nil
                return phase = .notAllowedHere
            }
            guard let address = await phone.address() else { return phase = .unsure }
            if phase == .on, told == address { return }
            await tell(address, key)
        }
    }

    private func tell(_ address: Data, _ key: AlertKey) async {
        let written = address.map { String(format: "%02x", $0) }.joined()
        var key = key, by: AlertHelper?
        if var way = key.way {
            if let other = others().first(where: { $0.computer == way.computer }) {
                helper = other.name
                // The one that passes them on hears of the address first: else this computer would send to where nobody is.
                switch await other.source.giveSlip(way.slip, for: computer, name: name(), address: written, app: app) {
                case .state(.on), .state(.unavailable(.noWay)): way.address = written
                case .state(.unavailable(let why)): return phase = .unavailable(why)
                // It has the slip, with this very address. Whether the two reach each other this computer says itself.
                case .noAnswer where way.address == written: break
                case .noAnswer, .state(.off): return phase = .unavailable(.silent)
                case .oldHost, .notAllowed: return phase = .unavailable(.noSlip)
                }
                key.way = way
                _ = keys.save(key, of: computer)
                by = AlertHelper(fingerprint: other.computer, name: other.name, addresses: other.addresses, slip: way.slip)
            } else { // taken off this phone meanwhile
                (key.way, helper) = (nil, nil)
                _ = keys.save(key, of: computer)
            }
        }
        let word = await source.wantAlerts(at: written, app: app, key: key, by: by)
        switch word.answer {
        case .state(.on): (phase, told) = (.on, address)
        case .state(.unavailable(let why)): phase = .unavailable(why)
        // Said to somebody who has just asked for them: that is no yes.
        case .state(.off), .noAnswer: return phase = .unsure
        case .oldHost: (phase, _) = (.oldHost, keys.remove(of: computer))
        case .notAllowed: (phase, _) = (.notAllowedThere, keys.remove(of: computer))
        }
        // It has a key of its own by now, or cannot do this: then nobody needs the slip, and it does not stay behind.
        if by != nil, word.by == nil {
            _ = await endWay(key)
            helper = nil
            key.way = nil
            if isWanted { _ = keys.save(key, of: computer) }
        }
    }

    /// True when the computer that passes them on has said that it does so no more.
    private func endWay(_ key: AlertKey?) async -> Bool {
        guard let way = key?.way, let other = others().first(where: { $0.computer == way.computer }) else { return false }
        return await other.source.endSlip(for: computer)
    }

    /// The computer that passes them on is taken off this phone. Another one takes its place, or this one hears that there is none.
    public func loses(_ other: OtherSender) async {
        var isGone = true
        await alone {
            guard var key = keys.key(of: computer), key.way?.computer == other.computer else { return }
            isGone = await other.source.endSlip(for: computer)
            (told, helper) = (nil, nil)
            await find()
            key.way = found.map { AlertWay(by: $0.computer) }
            _ = keys.save(key, of: computer)
            guard let address = await phone.address() else { return phase = .unsure }
            await tell(address, key)
            // This computer has let go of the old slip when it has answered.
            if phase != .unsure { isGone = true }
            if !isGone { phone.giveBack() }
        }
        if !isGone { gaveBack() }
    }

    /// The person switches them off, or takes this phone away from the computer. True when the computer has said that it
    /// knows the address no more. Else the phone gives its address back, or alerts without a name would come for ever;
    /// other computers get the new one at the next start.
    @discardableResult
    public func turnOff() async -> Bool {
        var isGone = true
        await alone {
            guard isWanted || phase != .off else { return }
            async let hasEnded = endWay(keys.key(of: computer))
            switch await source.alertsOff() {
            case .state(.on), .noAnswer: isGone = false
            // It has forgotten this phone, or never knew alerts: there is nothing that it could send.
            case .state, .oldHost, .notAllowed: break
            }
            if await hasEnded { isGone = true } // without the slip nothing of it comes through
            told = nil
            if !isGone { phone.giveBack() }
            if keys.key(of: computer)?.way != nil { couldPass = true } // the row, and the page behind it, stay for the way back
            keys.remove(of: computer)
            phase = .off
        }
        if !isGone { gaveBack() }
        return isGone
    }

    /// Keys of computers that this phone does not know any more: the app was ended before the computer had heard of it. It may go on
    /// sending, so the address goes back; whoever is still known gets the new one from `start`. True when there were some.
    @discardableResult
    public static func forgetStrangers(_ keys: some AlertKeys, known: Set<String>, phone: any AlertPhone) -> Bool {
        let strangers = Set(keys.computers).subtracting(known)
        guard !strangers.isEmpty else { return false }
        strangers.forEach(keys.remove(of:))
        phone.giveBack()
        return true
    }

    public func trial() async -> AlertTrial {
        var result = AlertTrial.noAnswer
        await alone { result = await source.tryAlert() }
        if case .notReady(.unavailable(let why)) = result { phase = .unavailable(why) }
        return result
    }

    /// One after the other: a word to the computer never overtakes the one before it.
    private func alone(_ work: () async -> Void) async {
        while isBusy { try? await Task.sleep(for: .milliseconds(20)) }
        isBusy = true
        await work()
        isBusy = false
    }
}
