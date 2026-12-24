@testable import KovanKit
import XCTest

/// The alerts of a computer without a key, by way of one that has it. Two small computers that keep the rules of the real host.
@MainActor final class AlertWayTests: XCTestCase {
    /// What both have been told, in the order in which it came.
    private actor Diary {
        private(set) var lines: [String] = []
        func write(_ line: String) { lines.append(line) }
        func clear() { lines = [] }
    }

    private actor Desk: AgentSource {
        let name: String, diary: Diary
        var hasKey: Bool, isOld = false, isAway = false, isClosed = false
        /// The computer by whose way this one goes, as far as it has heard; and the slips that this one has been given.
        private(set) var by: AlertHelper?, isOn = false, address: String?
        private(set) var slips: [String: (slip: String, address: String)] = [:]
        private(set) var ended: Set<String> = [], asked = 0
        /// The other computer, which this one asks before it says that they come.
        private var other: Desk?

        init(_ name: String, hasKey: Bool, _ diary: Diary) { (self.name, self.hasKey, self.diary) = (name, hasKey, diary) }
        func set(isOld: Bool? = nil, isAway: Bool? = nil, isClosed: Bool? = nil, hasKey: Bool? = nil) {
            self.isOld = isOld ?? self.isOld
            self.isAway = isAway ?? self.isAway
            self.isClosed = isClosed ?? self.isClosed
            self.hasKey = hasKey ?? self.hasKey
        }
        func reaches(_ other: Desk) { self.other = other }
        func endByHand(_ computer: String) { if let one = slips.removeValue(forKey: computer) { ended.insert(one.slip) } }
        func knows(_ slip: String) -> Bool { !isAway && slips.values.contains { $0.slip == slip } }

        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }

        func alerts() async -> AlertAnswer { await alertWord().answer }
        func alertWord() async -> AlertWord {
            asked += 1
            if isAway { return AlertWord(.noAnswer) }
            if isOld { return AlertWord(.state(hasKey ? (isOn ? .on : .off) : .unavailable(.noKey))) }
            if let by {
                let why: AlertState.Why? = await other?.isAway == true ? .silent : await other?.knows(by.slip) == true ? nil : .noSlip
                return AlertWord(.state(why.map(AlertState.unavailable) ?? .on), passes: false, by: by.fingerprint)
            }
            return AlertWord(.state(hasKey ? (isOn ? .on : .off) : .unavailable(.noKey)), passes: hasKey && !isClosed)
        }
        func wantAlerts(at address: String, app: String, key: AlertKey) async -> AlertAnswer { await wantAlerts(at: address, app: app, key: key, by: nil).answer }
        func wantAlerts(at address: String, app: String, key: AlertKey, by: AlertHelper?) async -> AlertWord {
            guard !isAway else { return AlertWord(.noAnswer) }
            await diary.write("\(name) on\(by == nil ? "" : " by")")
            (isOn, self.address, self.by) = (hasKey, address, hasKey || isOld ? nil : by)
            return await alertWord()
        }
        func alertsOff() async -> AlertAnswer {
            guard !isAway else { return .noAnswer }
            await diary.write("\(name) off")
            (isOn, by) = (false, nil)
            return .state(hasKey ? .off : .unavailable(.noKey))
        }
        func giveSlip(_ slip: String, for computer: String, name: String, address: String, app: String) async -> AlertAnswer {
            guard !isAway else { return .noAnswer }
            guard !isOld else { return .oldHost }
            await diary.write("\(self.name) slip \(address)")
            guard hasKey, !isClosed else { return .state(.unavailable(isClosed ? .closed : .noKey)) }
            guard !ended.contains(slip) else { return .state(.unavailable(.noSlip)) }
            slips[computer] = (slip, address)
            return .state(.on)
        }
        func endSlip(for computer: String) async -> Bool {
            guard !isAway else { return false }
            await diary.write("\(name) end")
            slips[computer] = nil
            return true
        }
        func tryAlert() async -> AlertTrial { .sent }
    }

    private final class Phone: AlertPhone {
        var here = Data([1]), backs = 0
        func mayShow(asks: Bool) async -> Bool { true }
        func address() async -> Data? { here }
        func giveBack() { (backs, here) = (backs + 1, here + [9]) }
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

    private let diary = Diary(), phone = Phone(), keys = Keys()
    private lazy var b = Desk("b", hasKey: false, diary)
    private lazy var k = Desk("k", hasKey: true, diary)
    private var paired: [OtherSender] = []

    override func setUp() async throws {
        paired = [sender("k", k)]
        await b.reaches(k)
    }

    private func sender(_ computer: String, _ desk: Desk) -> OtherSender {
        OtherSender(computer: computer, name: "studio", addresses: [Address(host: "192.168.0.7", port: 8787)], source: desk)
    }
    /// A new start of the app: only the Keychain is as it was.
    private func start() -> AlertSwitch {
        let one = AlertSwitch(b, phone: phone, keys: keys, computer: "b", app: "org.example.hive")
        one.others = { [weak self] in self?.paired ?? [] }
        one.name = { "garden-pc" }
        return one
    }
    private func switchedOn() async -> AlertSwitch {
        let one = start()
        await one.look()
        await one.open()
        await one.turnOn()
        return one
    }

    func testTheOneWithTheKeyHearsOfItFirst() async throws {
        let one = start()
        await one.look()
        let before = await k.asked
        XCTAssertEqual([one.isOffered, one.helper == nil, before == 0], [false, true, true], "at the start of the app nobody else is asked")
        await one.offer()
        XCTAssertTrue(one.isOffered, "the settings are open, and the other one can")
        await one.open()
        XCTAssertEqual([one.helper, one.canCome ? "can" : ""], ["studio", "can"])
        XCTAssertFalse(one.isWanted, "and nothing is switched on by that")
        await one.turnOn()
        let lines = await diary.lines, slips = await k.slips, by = await b.by, key = try XCTUnwrap(keys.all["b"])
        XCTAssertEqual(lines, ["k slip 01", "b on by"])
        XCTAssertEqual([slips["b"]?.slip, by?.slip, by?.fingerprint, by?.name], [key.way?.slip, key.way?.slip, "k", "studio"])
        XCTAssertEqual([one.phase == .on, one.helper == "studio"], [true, true])
        XCTAssertEqual(Base64URL.read(try XCTUnwrap(key.way?.slip))?.count, 32)
    }

    func testANewAddressGoesToTheOneThatSendsBeforeAnybodyRings() async {
        _ = await switchedOn()
        let slip = keys.all["b"]?.way?.slip
        await diary.clear()
        phone.here = Data([7])
        let next = start()
        await next.start()
        let lines = await diary.lines, slips = await k.slips
        XCTAssertEqual(lines, ["k slip 07", "b on by"])
        XCTAssertEqual([slips["b"]?.slip, slips["b"]?.address], [slip, "07"], "the same slip")
        // It is away, and has another address of this phone than the one of now: nothing can come, whatever the other one believes.
        await k.set(isAway: true)
        phone.here = Data([8])
        let third = start()
        await third.start()
        XCTAssertEqual(third.phase, .unavailable(.silent))
        // With the address that it knows the computer itself says how it stands.
        phone.here = Data([7])
        await diary.clear()
        let fourth = start()
        await fourth.start()
        let later = await diary.lines
        XCTAssertEqual(later, ["b on by"])
        XCTAssertEqual(fourth.phase, .unavailable(.silent))
        await k.set(isAway: false)
        await fourth.open()
        XCTAssertEqual(fourth.phase, .on, "the page asks again")
    }

    func testNoHalfStateStaysBehind() async {
        // The computer is an older one: it takes no way, and nobody needs the slip.
        await b.set(isOld: true)
        let one = start()
        await one.look()
        XCTAssertFalse(one.isOffered)
        keys.all["b"] = AlertKey(id: "x", key: Data(count: 32), way: AlertWay(by: "k"))
        await one.start()
        var slips = await k.slips
        XCTAssertEqual([slips.isEmpty, one.phase == .unavailable(.noKey), keys.all["b"]?.way == nil, one.helper == nil], [true, true, true, true])
        // This phone cannot keep the slip: then nobody hears of one.
        await b.set(isOld: false)
        await diary.clear()
        keys.all = [:]
        keys.isFull = true
        let two = await switchedOn()
        let lines = await diary.lines
        slips = await k.slips
        XCTAssertEqual([two.phase == .failed, lines.isEmpty, slips.isEmpty], [true, true, true])
    }

    func testAKeyOfItsOwnEndsTheWay() async {
        _ = await switchedOn()
        await b.set(hasKey: true)
        let next = start()
        await next.start()
        let slips = await k.slips
        XCTAssertEqual([next.phase == .on, slips.isEmpty, keys.all["b"]?.way == nil, next.helper == nil], [true, true, true, true])
    }

    func testOffAtOneOfTheTwoIsOff() async {
        for (isAwayB, isAwayK, backs) in [(false, false, 0), (true, false, 0), (false, true, 0), (true, true, 1)] {
            for desk in [b, k] { await desk.set(isAway: false) }
            phone.backs = 0
            let one = await switchedOn()
            await b.set(isAway: isAwayB)
            await k.set(isAway: isAwayK)
            let isGone = await one.turnOff()
            XCTAssertEqual([isGone, phone.backs == backs, one.phase == .off, one.isWanted], [backs == 0, true, true, false], "\(isAwayB) \(isAwayK)")
        }
        for desk in [b, k] { await desk.set(isAway: false) }
        let one = await switchedOn()
        await one.turnOff()
        await one.turnOn()
        XCTAssertEqual([one.phase == .on, keys.all["b"]?.way != nil], [true, true], "and on again")
    }

    func testWhatAPersonHasEndedThereDoesNotComeBackByItself() async {
        _ = await switchedOn()
        await k.endByHand("b")
        for _ in 0..<2 {
            let next = start()
            await next.start()
            await next.open()
            XCTAssertEqual(next.phase, .unavailable(.noSlip))
        }
        let one = start()
        await one.look()
        await one.open()
        await one.turnOff()
        await one.turnOn()
        XCTAssertEqual(one.phase, .on, "the person wants them again")
    }

    func testTheOneThatSendsIsTakenOffThisPhone() async {
        let one = await switchedOn(), gone = sender("k", k)
        paired = []
        await one.loses(gone)
        var slips = await k.slips
        let by = await b.by
        XCTAssertEqual([slips.isEmpty, by == nil, one.phase == .unavailable(.noKey), one.helper == nil, one.isWanted, phone.backs == 0], [true, true, true, true, true, true])
        // Another one has a key as well: it takes over.
        paired = [sender("k", k)]
        let two = await switchedOn(), third = Desk("l", hasKey: true, diary)
        await b.reaches(third)
        paired = [sender("l", third)]
        await two.loses(gone)
        slips = await third.slips
        XCTAssertEqual([slips["b"]?.slip == keys.all["b"]?.way?.slip, two.phase == .on, keys.all["b"]?.way?.computer == "l"], [true, true, true])
        // Neither answers: the slip leads to this phone as long as it has this address.
        var renewed = 0
        two.gaveBack = { renewed += 1 }
        for desk in [b, third] { await desk.set(isAway: true) }
        let last = sender("l", third)
        paired = []
        await two.loses(last)
        XCTAssertEqual([phone.backs, renewed], [1, 1])
    }

    func testNobodyCanPassThemOn() async {
        for word in ["old", "closed", "no key", "away"] {
            await k.set(isOld: word == "old", isAway: word == "away", isClosed: word == "closed", hasKey: word != "no key")
            let one = start()
            await one.look()
            await one.offer()
            XCTAssertFalse(one.isOffered, "\(word): a stranger with two computers is told of no key")
            await one.open()
            XCTAssertEqual([one.canCome, one.hasAsked, one.helper == nil], [false, true, true], word)
            XCTAssertEqual(one.silent, word == "away" ? "studio" : nil, "\(word): silence is no no")
        }
        // It is there again when the page is opened the next time.
        await k.set(isOld: false, isAway: true, isClosed: false, hasKey: true)
        let one = start()
        await one.look()
        await one.open()
        await k.set(isAway: false)
        await one.open()
        XCTAssertEqual([one.canCome, one.silent == nil, one.helper == "studio"], [true, true, true])
        // It has said yes before: silence takes the row away from nobody, and a no does.
        await k.set(isAway: true)
        await one.offer()
        XCTAssertEqual([one.isOffered, one.silent == "studio"], [true, true])
        await k.set(isAway: false, hasKey: false)
        await one.open()
        XCTAssertTrue(one.isOffered, "the page does not go from under whoever reads there why")
        await one.offer()
        XCTAssertFalse(one.isOffered)
        // Wanted before, and the key is gone: the row stays, and the page says why nothing comes.
        await k.set(hasKey: true)
        let wanted = await switchedOn()
        await k.set(isAway: true)
        let next = start()
        await next.look()
        XCTAssertTrue(next.isOffered)
        await k.set(isAway: false)
        await next.turnOff()
        XCTAssertEqual([next.isWanted, next.isOffered, wanted.isOffered], [false, true, true], "switched off, and still there to be switched on")
        paired = []
        let alone = start()
        await alone.look()
        XCTAssertFalse(alone.isOffered, "one computer, and it has no key: as before")
    }

    /// Of today's app and of this one: each reads what the other has kept.
    func testAnEntryOfBeforeAndTheWayBack() throws {
        struct Before: Codable, Equatable { let id: String, key: Data }
        let old = Before(id: "AAECAwQFBgcICQoLDA0ODw", key: Data(repeating: 7, count: 32))
        let read = try JSONDecoder().decode(AlertKey.self, from: JSONEncoder().encode(old))
        XCTAssertEqual([read.id == old.id, read.key == old.key, read.way == nil], [true, true, true])
        let new = AlertKey(id: old.id, key: old.key, way: AlertWay(by: "k"))
        XCTAssertEqual(try JSONDecoder().decode(Before.self, from: JSONEncoder().encode(new)), old)
        XCTAssertEqual(try JSONDecoder().decode(AlertKey.self, from: JSONEncoder().encode(new)), new)
    }

    func testTheExamplesOfTheContract() throws {
        let all = try ContractTwoVectorTests.vector("pass")
        func reply(_ part: String) throws -> ComputerSource.Answer {
            let its = try XCTUnwrap((all[part] as? [String: Any])?["reply"] as? [String: Any])
            return .init(status: try XCTUnwrap(its["status"] as? Int), body: try JSONSerialization.data(withJSONObject: try XCTUnwrap(its["body"])))
        }
        let word = ComputerSource.alertWord(try reply("by"))
        XCTAssertEqual(word, AlertWord(.state(.on), passes: false, by: String(repeating: "a1", count: 32)))
        XCTAssertEqual(ComputerSource.passing(try reply("slip")), .state(.on))
        let whys = try XCTUnwrap((all["by"] as? [String: Any])?["why"] as? [String])
        XCTAssertEqual(whys.filter { AlertState.Why(rawValue: $0) == nil }, [], "a word that this app does not know")
        let body = try XCTUnwrap(((all["by"] as? [String: Any])?["request"] as? [String: Any])?["body"] as? [String: Any])
        let by = try XCTUnwrap(body["by"] as? [String: Any]), helper = AlertHelper(fingerprint: "", name: "", addresses: [Address(host: "a", port: 1)], slip: "")
        let ours = try XCTUnwrap(JSONSerialization.jsonObject(with: JSONEncoder().encode(helper)) as? [String: Any])
        XCTAssertEqual(Set(ours.keys), Set(by.keys))
        XCTAssertEqual((ours["addresses"] as? [[String: Any]])?.first.map { Set($0.keys) }, (by["addresses"] as? [[String: Any]])?.first.map { Set($0.keys) })
        struct List: Decodable { let passes_for: [PassedOn] }
        let row = try XCTUnwrap(JSONDecoder().decode(List.self, from: reply("list").body).passes_for.first)
        XCTAssertEqual([row.name, row.phone, row.isMine ? "mine" : ""], ["garden-pc", "My iPhone", "mine"])
        XCTAssertNil(row.usedAt)
        XCTAssertNotNil(row.computer, "the contract names the computer")
        let older = ComputerSource.alertWord(.init(status: 200, body: Data(#"{"version":2,"alerts":{"state":"off","why":null}}"#.utf8)))
        XCTAssertEqual(older, AlertWord(.state(.off)))
    }

    func testTwoComputersOfOneNameCanBeToldApart() throws {
        func row(_ id: String, _ name: String, _ sign: String, _ phone: String = "iPhone") -> String {
            #"{"id":"\#(id)","name":"\#(name)","for":"\#(String(repeating: sign, count: 32))","phone":"\#(phone)","mine":true,"since_ms":1,"used_ms":null}"#
        }
        let all = try JSONDecoder().decode([PassedOn].self, from: Data("[\([row("1", "office", "a1"), row("2", "office", "b2"), row("3", "garden", "c3"), row("4", "garden", "c3", "iPad")].joined(separator: ","))]".utf8))
        XCTAssertEqual(all.map { $0.sign(among: all) }, ["a1a1 a1a1 a1a1 a1a1", "b2b2 b2b2 b2b2 b2b2", nil, nil], "one computer for two phones is one name")
        XCTAssertEqual(all.map { $0.called(among: all) }, ["office (a1a1 a1a1 a1a1 a1a1)", "office (b2b2 b2b2 b2b2 b2b2)", "garden", "garden"])
    }
}
