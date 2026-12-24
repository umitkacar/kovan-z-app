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
    /// Also when they were switched on and the computer has lost its key since: then the page says why nothing comes.
    public var isOffered: Bool { canSend || isWanted }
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
    public func look() async {
        switch await source.alerts() {
        case .state(.unavailable(.noKey)), .oldHost, .notAllowed: canSend = false
        case .state: canSend = true
        case .noAnswer: break
        }
    }

    /// The person switches them on. Each time with a new key: what was sealed before opens no more.
    public func turnOn() async {
        await alone {
            guard await phone.mayShow(asks: true) else { return phase = .notAllowedHere }
            guard let address = await phone.address() else { return phase = .failed }
            let key = AlertKey()
            // First on this phone: the computer may send the first one at once.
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
                told = nil
                return phase = .notAllowedHere
            }
            guard let address = await phone.address() else { return phase = .unsure }
            if phase == .on, told == address { return }
            await tell(address, key)
        }
    }

    private func tell(_ address: Data, _ key: AlertKey) async {
        switch await source.wantAlerts(at: address.map { String(format: "%02x", $0) }.joined(), app: app, key: key) {
        case .state(.on): (phase, told) = (.on, address)
        case .state(.unavailable(let why)): phase = .unavailable(why)
        // Said to somebody who has just asked for them: that is no yes.
        case .state(.off), .noAnswer: phase = .unsure
        case .oldHost: (phase, _) = (.oldHost, keys.remove(of: computer))
        case .notAllowed: (phase, _) = (.notAllowedThere, keys.remove(of: computer))
        }
    }

    /// The person switches them off, or takes this phone away from the computer. True when the computer has said that it
    /// knows the address no more. Else the phone gives its address back, or alerts without a name would come for ever;
    /// other computers get the new one at the next start.
    @discardableResult
    public func turnOff() async -> Bool {
        var isGone = true
        await alone {
            guard isWanted || phase != .off else { return }
            switch await source.alertsOff() {
            case .state(.on), .noAnswer: isGone = false
            // It has forgotten this phone, or never knew alerts: there is nothing that it could send.
            case .state, .oldHost, .notAllowed: break
            }
            told = nil
            if !isGone { phone.giveBack() }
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
