@testable import KovanKit
import XCTest

/// The switch of the alerts against a small computer and a small phone that keep the rules of the real ones.
@MainActor final class AlertSwitchTests: XCTestCase {
    private actor Desk: AgentSource {
        private(set) var known: (address: String, app: String, key: AlertKey)?
        private(set) var heard: [String] = []
        private var answer: AlertAnswer?, isGone = false
        private(set) var underway = 0, most = 0
        func set(_ answer: AlertAnswer? = nil, isGone: Bool = false) { (self.answer, self.isGone) = (answer, isGone) }

        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }

        func wantAlerts(at address: String, app: String, key: AlertKey) async -> AlertAnswer {
            underway += 1
            most = max(most, underway)
            try? await Task.sleep(for: .milliseconds(20))
            underway -= 1
            guard !isGone else { return .noAnswer }
            heard.append("on")
            if let answer { return answer }
            known = (address, app, key)
            return .state(.on)
        }
        func alertsOff() async -> AlertAnswer {
            underway += 1
            most = max(most, underway)
            defer { underway -= 1 }
            guard !isGone else { return .noAnswer }
            heard.append("off")
            known = nil
            return answer ?? .state(.off)
        }
        private var stands: AlertAnswer = .state(.off)
        func stand(_ answer: AlertAnswer) { stands = answer }
        func alerts() async -> AlertAnswer { stands }
        func tryAlert() async -> AlertTrial { isGone ? .noAnswer : known == nil ? .notReady(.off) : .sent }
    }

    private final class Phone: AlertPhone {
        var allows = true, asked = 0, backs = 0
        var here: Data? = Data([0x0F, 0xA0, 0xFF])
        func mayShow(asks: Bool) async -> Bool {
            if asks { asked += 1 }
            return allows
        }
        private(set) var registered = 0
        func address() async -> Data? {
            registered += 1
            return here
        }
        func giveBack() { backs += 1 }
    }

    private final class Keys: AlertKeys, @unchecked Sendable {
        var all: [String: AlertKey] = [:], isFull = false
        func key(of computer: String) -> AlertKey? { all[computer] }
        func save(_ key: AlertKey, of computer: String) -> Bool {
            if !isFull { all[computer] = key }
            return !isFull
        }
        func remove(of computer: String) { all[computer] = nil }
        var computers: [String] { Array(all.keys) }
    }

    private let desk = Desk(), phone = Phone(), keys = Keys()
    private func alerts(_ computer: String = "home") -> AlertSwitch { AlertSwitch(desk, phone: phone, keys: keys, computer: computer, app: "org.example.hive") }

    func testNothingIsAskedBeforeThePersonWantsIt() async {
        let one = alerts()
        await one.start()
        let heard = await desk.heard
        XCTAssertEqual([one.phase == .off, one.isWanted, phone.asked == 0, heard.isEmpty], [true, false, true, true])
        await one.turnOn()
        XCTAssertEqual([one.phase == .on, one.isWanted, phone.asked == 1], [true, true, true])
        let known = await desk.known
        XCTAssertEqual([known?.address, known?.app], ["0fa0ff", "org.example.hive"])
        XCTAssertEqual(known?.key, keys.all["home"])
    }

    func testEachStartTellsTheAddressAnewWithTheSameKey() async {
        await alerts().turnOn()
        let key = keys.all["home"]
        phone.here = Data([1])
        let next = alerts()
        await next.start()
        let known = await desk.known
        XCTAssertEqual([known?.address == "01", known?.key == key, next.phase == .on, phone.asked == 1], [true, true, true, true])
        await next.turnOn()
        XCTAssertNotEqual(keys.all["home"], key, "switched on anew: a new key")
    }

    /// It threw the address away meanwhile, and the app has been running all the time. The page never says "on" to that.
    func testAComputerThatHasForgottenHearsOfItAgainWhenThePageOpens() async {
        let one = alerts()
        await one.turnOn()
        await desk.stand(.state(.on))
        await one.open()
        var heard = await desk.heard
        XCTAssertEqual(heard, ["on"], "it knows, so it is told nothing")
        await desk.stand(.state(.off))
        await one.open()
        heard = await desk.heard
        XCTAssertEqual(heard, ["on", "on"])
        XCTAssertEqual(one.phase, .on)
        await desk.set(.state(.unavailable(.refused)))
        await one.open()
        XCTAssertEqual(one.phase, .unavailable(.refused))
    }

    func testANoOnThePhoneSwitchesNothingOn() async {
        phone.allows = false
        let one = alerts()
        await one.turnOn()
        let heard = await desk.heard
        XCTAssertEqual([one.phase == .notAllowedHere, one.isWanted, heard.isEmpty], [true, false, true])
        phone.allows = true
        phone.here = nil
        await one.turnOn()
        XCTAssertEqual([one.phase == .failed, one.isWanted], [true, false])
        phone.here = Data([1])
        keys.isFull = true
        await one.turnOn()
        let late = await desk.heard
        XCTAssertEqual([one.phase == .failed, late.isEmpty], [true, true], "a key that this phone cannot keep opens nothing later")
    }

    /// Taken back in the settings of the phone: nothing is sent meanwhile, and it comes back with the permission.
    func testTheComputerIsAskedOnlyWhenItHasSomethingToHear() async {
        let one = alerts()
        await one.turnOn()
        await one.start()
        var heard = await desk.heard
        XCTAssertEqual(heard, ["on"], "the same address, and it is on")
        // Another computer was away when it was taken off, and the address was given back: iOS is asked again all the same.
        let asked = phone.registered
        await one.start()
        XCTAssertEqual(phone.registered, asked + 1)
        phone.here = Data([7])
        await one.start()
        heard = await desk.heard
        let known = await desk.known
        XCTAssertEqual([heard.count == 2, known?.address == "07"], [true, true], "a new address")
        await one.turnOff()
        await one.turnOn()
        heard = await desk.heard
        XCTAssertEqual(heard, ["on", "on", "off", "on"])
    }

    func testThePersonCanTakeItBackInTheSettingsOfThePhone() async {
        await alerts().turnOn()
        phone.allows = false
        let one = alerts()
        await one.start()
        var known = await desk.known
        XCTAssertEqual([one.phase == .notAllowedHere, one.isWanted, known == nil], [true, true, true])
        phone.allows = true
        await one.start()
        known = await desk.known
        XCTAssertEqual([one.phase == .on, known != nil, phone.asked == 1], [true, true, true])
    }

    func testOffIsOffAlsoWhenTheComputerIsAway() async {
        let one = alerts()
        await one.turnOn()
        let isGone = await one.turnOff()
        let known = await desk.known
        XCTAssertEqual([isGone, known == nil, one.isWanted, phone.backs == 0, one.phase == .off], [true, true, false, true, true])
        await one.turnOn()
        await desk.set(isGone: true)
        let isGoneToo = await one.turnOff()
        XCTAssertEqual([isGoneToo, one.isWanted, phone.backs == 1, one.phase == .off], [false, false, true, true], "then the phone gives its address back")
        // A computer that has no key of Apple's any more says so in place of "off". It has forgotten the address all the same.
        await desk.set()
        await one.turnOn()
        await desk.set(.state(.unavailable(.noKey)))
        let third = await one.turnOff()
        XCTAssertEqual([third, phone.backs == 1], [true, true])
        // Never on: nothing to switch off, and other computers keep the address.
        let other = alerts("work")
        await other.start()
        await desk.set(isGone: true)
        await other.turnOff()
        XCTAssertEqual(phone.backs, 1)
    }

    /// A busy computer that says "unauthorized" has forgotten nobody.
    func testAWordThatProvesNothingNeitherEndsThemNorLetsThemComeForEver() async throws {
        let unauthorized = ComputerSource.alerts(.init(status: 401, body: Data(#"{"version":2,"error":"unauthorized"}"#.utf8)))
        await alerts().turnOn()
        let key = keys.all["home"]
        await desk.set(unauthorized)
        let one = alerts()
        await one.start()
        XCTAssertEqual([one.phase == .unsure, keys.all["home"] == key], [true, true], "the next start asks again")
        let isGone = await one.turnOff()
        XCTAssertEqual([isGone, phone.backs == 1, one.isWanted], [false, true, false], "the address goes back")
    }

    /// The alert of one computer never goes to another, also when that one is open.
    func testAnAlertBelongsToTheComputerWhoseKeyItNames() async throws {
        await alerts("home").turnOn()
        await alerts("work").turnOn()
        for computer in ["home", "work"] {
            let key = try XCTUnwrap(keys.all[computer]), owner = try XCTUnwrap(keys.owner(of: key.id))
            XCTAssertEqual([owner.computer == computer, owner.key == key], [true, true])
        }
        XCTAssertNil(keys.owner(of: "nobody"))
        let (home, work) = (try XCTUnwrap(keys.all["home"]).id, try XCTUnwrap(keys.all["work"]).id)
        // The hive of home is on the glass: it says nothing about work, which tells each question only once.
        XCTAssertEqual([home, work, "nobody", nil].map { keys.isNews($0, open: "home") }, [false, true, false, false])
    }

    /// Two computers send to one address. One that is out of reach is switched off, and the address goes back: the other must not
    /// fall silent for that.
    func testTheOtherComputerHearsOfTheNewAddressAtOnce() async throws {
        let away = Desk(), near = Desk()
        let one = AlertSwitch(away, phone: phone, keys: keys, computer: "away", app: "x"), other = AlertSwitch(near, phone: phone, keys: keys, computer: "near", app: "x")
        await one.turnOn()
        await other.turnOn()
        var renewal: Task<Void, Never>?
        one.gaveBack = { [phone] in
            phone.here = Data([9]) // iOS gives another one
            renewal = Task { await other.start() }
        }
        await away.set(isGone: true)
        await one.turnOff()
        await renewal?.value
        XCTAssertNotNil(renewal, "somebody has to ask again")
        let known = await near.known
        XCTAssertEqual([known?.address == "09", other.phase == .on, phone.backs == 1], [true, true, true])
        // Switched off in the ordinary way nothing is given back, and nobody is asked.
        renewal = nil
        await away.set()
        await one.turnOn()
        await one.turnOff()
        XCTAssertNil(renewal)
    }

    /// The key belongs to the publisher of the app: without one there is no switch that could never work.
    func testNothingIsOfferedWhereTheComputerCannotSend() async {
        let one = alerts()
        XCTAssertFalse(one.isOffered, "nobody has said yet that it can")
        for (answer, isOffered) in [(AlertAnswer.state(.off), true), (.noAnswer, true), (.state(.unavailable(.noKey)), false), (.noAnswer, false),
                                    (.state(.unavailable(.refused)), true), (.oldHost, false), (.state(.on), true), (.notAllowed, false)] {
            await desk.stand(answer)
            await one.look()
            XCTAssertEqual(one.isOffered, isOffered, "\(answer)")
        }
        await one.turnOn()
        await desk.stand(.state(.unavailable(.noKey)))
        await one.look()
        XCTAssertTrue(one.isOffered, "it was on: the page says why nothing comes any more")
        let heard = await desk.heard
        XCTAssertEqual(heard, ["on"], "a look changes nothing")
    }

    /// The app was ended in the middle of an unpairing: a computer that nobody knows here goes on sending.
    func testAKeyOfAComputerThatIsGoneTakesTheAddressAlong() async {
        await alerts("home").turnOn()
        await alerts("work").turnOn()
        XCTAssertFalse(AlertSwitch.forgetStrangers(keys, known: ["home", "work"], phone: phone))
        XCTAssertEqual(phone.backs, 0)
        XCTAssertTrue(AlertSwitch.forgetStrangers(keys, known: ["home"], phone: phone))
        XCTAssertEqual([Array(keys.all.keys) == ["home"], phone.backs == 1], [true, true])
    }

    func testTheComputerSaysWhyNothingComes() async {
        let cases: [(AlertAnswer, AlertSwitch.Phase, Bool)] = [
            (.state(.unavailable(.noKey)), .unavailable(.noKey), true), (.state(.unavailable(.otherApp)), .unavailable(.otherApp), true),
            (.state(.off), .unsure, true), (.noAnswer, .unsure, true), (.oldHost, .oldHost, false), (.notAllowed, .notAllowedThere, false),
        ]
        for (answer, phase, isWanted) in cases {
            await desk.set(answer)
            let one = alerts()
            await one.turnOn()
            XCTAssertEqual(one.phase, phase)
            XCTAssertEqual(one.isWanted, isWanted, "\(answer)")
        }
    }

    func testOneWordAfterTheOther() async {
        let one = alerts()
        async let on: Void = one.turnOn(), again: Void = one.start(), off = one.turnOff()
        _ = await (on, again, off)
        let most = await desk.most
        XCTAssertEqual(most, 1)
        XCTAssertFalse(one.isBusy)
    }

    func testATrialSaysWhatItKnows() async {
        let one = alerts()
        var trial = await one.trial()
        XCTAssertEqual(trial, .notReady(.off))
        await one.turnOn()
        trial = await one.trial()
        XCTAssertEqual(trial, .sent)
        await desk.set(isGone: true)
        trial = await one.trial()
        XCTAssertEqual(trial, .noAnswer)
    }

    /// Read while the phone is locked, never taken along to another one, and found by the name that an alert carries.
    func testTheKeyLiesWhereALockedPhoneCanReadItAndNowhereElse() throws {
        let store = AlertKeychain(service: "test.alerts", group: "TEAM.shared"), key = AlertKey()
        let item = try XCTUnwrap(store.item(key, of: "home"))
        XCTAssertEqual(item[kSecAttrAccessible as String] as? String, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly as String)
        XCTAssertEqual([kSecAttrService, kSecAttrAccount, kSecAttrAccessGroup].map { item[$0 as String] as? String }, ["test.alerts", "home", "TEAM.shared"])
        XCTAssertNil(item[kSecAttrSynchronizable as String])
        XCTAssertEqual(try JSONDecoder().decode(AlertKey.self, from: XCTUnwrap(item[kSecValueData as String] as? Data)), key)
        XCTAssertNil(store.query(nil)[kSecAttrAccount as String], "the extension looks through all of them")
    }

    func testEveryAnswerHasItsMeaning() throws {
        let all = try ContractTwoVectorTests.vector("alerts")
        func answer(_ status: Int, _ body: [String: Any]) throws -> ComputerSource.Answer { .init(status: status, body: try JSONSerialization.data(withJSONObject: body)) }
        let states = try XCTUnwrap(all["states"] as? [[String: Any]]).map { ComputerSource.alerts(try! answer(200, ["version": 2, "alerts": $0])) }
        XCTAssertEqual(states, [.state(.on), .state(.off)] + [.noKey, .otherApp, .refused, .address, .noWay].map { .state(.unavailable($0)) })
        XCTAssertEqual(ComputerSource.alerts(try answer(200, ["version": 2, "alerts": ["state": "resting"]])), .state(.unavailable(.other)), "never taken for on")
        XCTAssertEqual(ComputerSource.alerts(try answer(200, ["version": 3, "alerts": ["state": "on"]])), .noAnswer)
        XCTAssertEqual(ComputerSource.alerts(try answer(404, ["error": "not_found"])), .oldHost)
        XCTAssertEqual(ComputerSource.alerts(try answer(401, ["error": "unauthorized"])), .noAnswer, "it may only have been too busy to check")
        XCTAssertEqual(ComputerSource.alerts(try answer(403, ["error": "refused"])), .notAllowed)
        XCTAssertEqual(ComputerSource.alerts(try answer(503, ["error": "busy"])), .noAnswer)
        XCTAssertEqual(ComputerSource.trial(try answer(200, ["version": 2, "result": "sent"])), .sent)
        XCTAssertEqual(ComputerSource.trial(try answer(200, ["version": 2, "result": "unknown"])), .unsure)
        XCTAssertEqual(ComputerSource.trial(try answer(503, ["error": "busy"])), .busy)
        XCTAssertEqual(ComputerSource.trial(try answer(409, ["version": 2, "error": "not_ready", "why": "off"])), .notReady(.off))
        XCTAssertEqual(ComputerSource.trial(try answer(409, ["version": 2, "error": "not_ready", "why": "refused"])), .notReady(.unavailable(.refused)))
    }
}
