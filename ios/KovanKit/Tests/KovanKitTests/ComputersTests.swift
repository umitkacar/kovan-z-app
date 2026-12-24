@testable import KovanKit
import XCTest

/// Several computers on one phone. Nothing of one may ever stand under the name of another.
final class ComputersTests: XCTestCase {
    private let service = "dev.kovan.app.test.computers.\(UUID().uuidString)"
    private lazy var folder = FileManager.default.temporaryDirectory.appending(path: service, directoryHint: .isDirectory)
    private lazy var defaults = UserDefaults(suiteName: service)!
    private lazy var phone = Computers(service: service, folder: folder, defaults: defaults)
    private var old: PairingKeychain { PairingKeychain(service: service) }

    override func tearDown() {
        for account in PairingKeychain.accounts(of: service) { PairingKeychain(service: service, account: account).clear() }
        defaults.removePersistentDomain(forName: service)
        try? FileManager.default.removeItem(at: folder)
    }

    private func pairing(_ letter: Character, _ name: String, device: String = "phone-1", host: String = "192.168.0.20") -> Pairing {
        let offer = PairingOffer(host: host, port: 8765, fp: String(repeating: letter, count: 64), code: "", name: nil)
        return Pairing(offer: offer, token: "", deviceID: device, serverName: name, key: Data(device.utf8))
    }

    func testASecondComputerNoLongerTakesThePlaceOfTheFirst() {
        let a = pairing("a", "Studio"), b = pairing("b", "Laptop")
        XCTAssertNil(phone.open)
        XCTAssertTrue(phone.save(a))
        XCTAssertTrue(phone.save(b))
        XCTAssertEqual(phone.all, [b, a], "by name")
        phone.choose(a.computer)
        XCTAssertEqual(phone.open, a)
        // The same certificate, whatever its name and address: the same computer.
        let anew = pairing("a", "Studio 2", device: "phone-2", host: "100.64.0.7")
        XCTAssertTrue(phone.save(anew))
        XCTAssertEqual(phone.all, [b, anew])
        XCTAssertEqual(phone.open, anew)
        // Another certificate under the same name: another one, and the old entry stays.
        XCTAssertTrue(phone.save(pairing("c", "Studio 2")))
        XCTAssertEqual(phone.all.map(\.computer.first), ["b", "a", "c"])
    }

    /// A locked phone reads nothing, and that is no "paired with nobody".
    func testALockedPhoneDoesNotSayThatItIsPairedWithNobody() {
        XCTAssertNil(phone.read(isUnlocked: false))
        XCTAssertEqual(phone.read(isUnlocked: true), [])
        let a = pairing("a", "Studio")
        XCTAssertTrue(phone.save(a))
        XCTAssertEqual(phone.read(isUnlocked: true), [a])
        XCTAssertEqual(phone.read(isUnlocked: false), [a], "what can be read is known, whatever the phone says of itself")
    }

    /// An entry that nobody can read any more must not close the app: the phone pairs anew.
    func testADamagedEntryIsNoLockedPhone() {
        let damaged: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                      kSecAttrAccount as String: String(repeating: "a", count: 64), kSecValueData as String: Data("{".utf8)]
        XCTAssertEqual(SecItemAdd(damaged as CFDictionary, nil), errSecSuccess)
        XCTAssertFalse(PairingKeychain.keepsBack(service))
        XCTAssertEqual(phone.read(isUnlocked: true), [])
    }

    func testAFingerprintIsOneHoweverItIsWritten() {
        let small = pairing("a", "Studio"), large = pairing("A", "Studio", device: "phone-2")
        XCTAssertTrue(phone.save(small) && phone.save(large))
        XCTAssertEqual(phone.all, [large])
        XCTAssertTrue(phone.hasRoom(for: large.fp))
    }

    func testEightAndNoNinth() {
        for (n, letter) in "01234567".enumerated() { XCTAssertTrue(phone.save(pairing(letter, "\(n)"))) }
        XCTAssertFalse(phone.hasRoom(for: pairing("8", "8").fp))
        XCTAssertFalse(phone.save(pairing("8", "8")))
        XCTAssertEqual(phone.all.count, Computers.most)
        XCTAssertTrue(phone.save(pairing("3", "anew")), "one that is known takes no new place")
        _ = phone.remove(pairing("0", "0").computer)
        XCTAssertTrue(phone.save(pairing("8", "8")))
    }

    func testTakingOneOffLeavesTheOther() throws {
        let a = pairing("a", "Studio"), b = pairing("b", "Laptop")
        for one in [a, b] {
            phone.save(one)
            XCTAssertTrue(phone.memory(of: one.computer).save(.init(draft: one.name), for: "the same pin 7.1"))
            for kind in Computers.Folder.allCases { defaults.set("3f2a9c1e5b7d4860", forKey: kind.key(one.computer)) }
            SeenMark(cursor: one.name, at: Date(timeIntervalSince1970: 1)).save(for: one.computer, in: defaults)
            SeenEnds().save(for: one.computer, in: defaults)
            defaults.set(Data("{}".utf8), forKey: Beginnings.key(one.computer))
        }
        XCTAssertEqual(try phone.memory(of: a.computer).load("the same pin 7.1").draft, "Studio", "the same agent id on both, and two drafts")
        phone.choose(a.computer)
        let writing = phone.memory(of: a.computer)
        let gone = phone.remove(a.computer)
        XCTAssertTrue(gone.isGone && gone.draftsAreGone)
        XCTAssertEqual(phone.all, [b])
        XCTAssertEqual(phone.open, b, "whoever is left opens")
        XCTAssertFalse(writing.save(.init(draft: "late"), for: "x"), "a page of it that is still open writes nothing back")
        XCTAssertEqual(try phone.memory(of: b.computer).load("the same pin 7.1").draft, "Laptop")
        for kind in Computers.Folder.allCases {
            XCTAssertNil(defaults.string(forKey: kind.key(a.computer)))
            XCTAssertNotNil(defaults.string(forKey: kind.key(b.computer)))
        }
        XCTAssertNil(SeenMark.load(of: a.computer, from: defaults))
        XCTAssertNil(defaults.data(forKey: SeenEnds.key(a.computer)))
        XCTAssertNotNil(defaults.data(forKey: SeenEnds.key(b.computer)))
        XCTAssertNil(defaults.data(forKey: Beginnings.key(a.computer)))
        XCTAssertNotNil(defaults.data(forKey: Beginnings.key(b.computer)))
        XCTAssertEqual(SeenMark.load(of: b.computer, from: defaults)?.cursor, "Laptop")
    }

    // MARK: names, and what a code would do

    func testNoTwoAreCalledTheSame() {
        let a = pairing("a", "Mac"), b = pairing("b", "mac", host: "100.64.0.7"), c = pairing("c", "Laptop")
        for one in [a, b, c] { phone.save(one) }
        XCTAssertEqual(phone.names(of: phone.all), [a.computer: "Mac · 192.168.0.20:8765", b.computer: "mac · 100.64.0.7:8765", c.computer: "Laptop"])
        phone.rename(b.computer, to: "  Garden\n ")
        XCTAssertEqual(phone.names(of: phone.all), [a.computer: "Mac", b.computer: "Garden", c.computer: "Laptop"])
        phone.rename(b.computer, to: "Laptop")
        XCTAssertEqual(phone.names(of: phone.all)[b.computer], "Laptop · 100.64.0.7:8765", "also when the person gives the same name")
        phone.rename(b.computer, to: " ")
        XCTAssertEqual(phone.names(of: [b]), [b.computer: "mac"], "an empty one takes it back")
        let twin = pairing("d", "Mac") // two behind one address, one after the other
        XCTAssertEqual(Set(phone.names(of: [a, twin]).values), ["Mac · 192.168.0.20:8765 · aaaaaaaa", "Mac · 192.168.0.20:8765 · dddddddd"])
        phone.rename(a.computer, to: "Studio")
        _ = phone.remove(a.computer)
        XCTAssertEqual(phone.names(of: [a]), [a.computer: "Mac"], "the name goes with it")
    }

    func testTheCardSaysWhatACodeWouldDo() {
        func offer(_ letter: Character, _ name: String?) -> PairingOffer {
            PairingOffer(host: "h", port: 1, fp: String(repeating: letter, count: 64), code: "", name: name)
        }
        XCTAssertEqual(phone.arrival(of: offer("a", "Mac")), .first)
        phone.save(pairing("a", "Mac"))
        XCTAssertEqual(phone.arrival(of: offer("A", "another name")), .known, "the certificate decides, not the name")
        XCTAssertEqual(phone.arrival(of: offer("b", "Laptop")), .new)
        XCTAssertEqual(phone.arrival(of: offer("b", nil)), .new)
        XCTAssertEqual(phone.arrival(of: offer("b", "MAC")), .newOfKnownName, "set up again, or somebody else")
        phone.rename(pairing("a", "Mac").computer, to: "Studio")
        for borrowed in ["Studio", "studio", " Studio ", "Stu\u{200B}dio", "Mac\u{00A0}", "\u{202E}Mac"] {
            XCTAssertEqual(phone.arrival(of: offer("b", borrowed)), .newOfKnownName, borrowed.debugDescription)
        }
        XCTAssertEqual(phone.arrival(of: offer("b", "Studio 2")), .new)
        XCTAssertEqual(phone.arrival(of: offer("b", " ")), .new)
        for letter in "1234567" { phone.save(pairing(letter, "\(letter)")) }
        XCTAssertEqual(phone.arrival(of: offer("b", "Mac")), .noRoom)
        XCTAssertEqual(phone.arrival(of: offer("a", "Mac")), .known, "with eight a known one can still be made anew")
    }

    // MARK: from the time of one computer

    private func leaveOld(_ pairing: Pairing, draft: String) {
        XCTAssertTrue(old.save(pairing))
        XCTAssertTrue(TalkMemory(folder: folder.appending(path: "talk", directoryHint: .isDirectory)).save(.init(draft: draft), for: "her"))
        defaults.set("3f2a9c1e5b7d4860", forKey: "tasks.project")
    }

    func testTheOldEntryMovesWithItsDrafts() throws {
        let a = pairing("a", "Studio")
        leaveOld(a, draft: "half a message")
        XCTAssertEqual(phone.all, [a], "paired before anything has moved")
        phone.moveOld()
        XCTAssertNil(old.load())
        XCTAssertEqual(phone.all, [a])
        XCTAssertEqual(phone.open, a)
        XCTAssertEqual(try phone.memory(of: a.computer).load("her").draft, "half a message")
        XCTAssertNil(defaults.string(forKey: "tasks.project"), "nobody knows any more whose folder that was")
        phone.moveOld()
        XCTAssertEqual(phone.all, [a], "a second time does nothing")
    }

    func testWhatCannotBeWrittenLeavesTheOldOne() {
        let a = pairing("a", "Studio")
        leaveOld(a, draft: "half a message")
        let refusing = Computers(service: service, folder: folder, defaults: defaults, refuses: true)
        refusing.moveOld()
        XCTAssertEqual(old.load(), a)
        XCTAssertEqual(refusing.all, [a], "the phone is still paired")
        XCTAssertTrue(FileManager.default.fileExists(atPath: folder.appending(path: "talk").path))
        phone.moveOld()
        XCTAssertNil(old.load(), "the next start does it")
        XCTAssertEqual(phone.all, [a])
    }

    func testDraftsThatCannotMoveHoldTheOldOneBack() throws {
        let a = pairing("a", "Studio")
        leaveOld(a, draft: "half a message")
        // A file lies where the folder has to be.
        try Data().write(to: folder.appending(path: "computers"))
        phone.moveOld()
        XCTAssertEqual(old.load(), a)
        XCTAssertEqual(phone.all, [a], "it stands there once")
        try FileManager.default.removeItem(at: folder.appending(path: "computers"))
        phone.moveOld()
        XCTAssertNil(old.load())
        XCTAssertEqual(try phone.memory(of: a.computer).load("her").draft, "half a message")
    }

    /// Found by a reader: the old entry stands still, the person pairs the same computer anew, and the next start put the old
    /// pairing over the new one.
    func testAPairingMadeAnewWhileTheOldOneStandsStillIsKept() throws {
        leaveOld(pairing("a", "Studio"), draft: "half a message")
        try Data().write(to: folder.appending(path: "computers"))
        phone.moveOld()
        let anew = pairing("a", "Studio", device: "phone-2")
        XCTAssertTrue(phone.save(anew))
        phone.moveOld()
        XCTAssertEqual(phone.all, [anew], "the drafts still cannot move")
        try FileManager.default.removeItem(at: folder.appending(path: "computers"))
        phone.moveOld()
        XCTAssertEqual(phone.all, [anew])
        XCTAssertNil(old.load())
        XCTAssertEqual(try phone.memory(of: anew.computer).load("her").draft, "half a message")
        // The old entry of one computer is no matter of another.
        leaveOld(pairing("c", "Old"), draft: "")
        phone.save(pairing("b", "Laptop"))
        XCTAssertEqual(old.load()?.computer, pairing("c", "Old").computer)
    }

    func testAMoveThatWasCutShortKeepsWhatIsNewer() throws {
        let a = pairing("a", "Studio")
        leaveOld(a, draft: "old")
        phone.save(a.knowing([Address(host: "100.64.0.7", port: 8765)])) // it was moved, and has learned since
        XCTAssertTrue(phone.memory(of: a.computer).save(.init(draft: "newer"), for: "her"))
        phone.moveOld()
        XCTAssertNil(old.load())
        XCTAssertEqual(phone.all.first?.learned?.count, 1)
        XCTAssertEqual(try phone.memory(of: a.computer).load("her").draft, "newer")
        // An app of before has paired the same computer once more: that pairing is the one that works.
        leaveOld(pairing("a", "Studio", device: "phone-2"), draft: "old")
        phone.moveOld()
        XCTAssertEqual(phone.all.map(\.deviceID), ["phone-2"])
    }

    func testTakingOffWhatHasNotMovedYet() {
        let a = pairing("a", "Studio")
        XCTAssertTrue(old.save(a))
        XCTAssertTrue(phone.remove(a.computer).isGone)
        XCTAssertTrue(phone.all.isEmpty)
        XCTAssertNil(old.load())
    }

    // MARK: pages, readings and taps

    func testAPageOfOneIsNeverFilledByAnother() {
        let pane = Pane(id: "%1", name: "her", window: "her", agent: "claude", state: .idle, attention: false, task: "")
        let sessions = [SessionGroup(session: "main", panes: [pane])]
        let page = HiveTarget(computer: "a", session: "main", pane: "%1", title: "her")
        XCTAssertEqual(page.pane(in: sessions, of: "a")?.id, "%1")
        XCTAssertNil(page.pane(in: sessions, of: "b"), "the same session and the same pane, on another computer")
        XCTAssertNil(page.pane(in: sessions, of: ""))
        XCTAssertNotEqual(page, HiveTarget(computer: "b", session: "main", pane: "%1", title: "her"))
    }

    func testAReadingOfTheOneBeforeCountsNoMore() {
        var open = OpenComputer()
        let first = open.pass
        XCTAssertTrue(open.holds(first))
        open.change()
        XCTAssertFalse(open.holds(first))
        let second = open.pass
        open.change() // and back again
        XCTAssertFalse(open.holds(first), "the same computer, and still an answer of before")
        XCTAssertFalse(open.holds(second))
        XCTAssertTrue(open.holds(open.pass))
    }

    /// At a load of 255 a computer called a good signature a wrong one, and the phone threw its key away.
    func testOneWrongWordTakesNobodyOff() {
        var phone = Acquaintance()
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        phone.refused(asked: start - 1, now: start)
        XCTAssertEqual(phone.state, .doubtful)
        for early in [-1, 0, 3, 4.9] {
            phone.refused(asked: start + early, now: start + 8)
            XCTAssertEqual(phone.state, .doubtful, "it left too soon after the first, however late the answer came")
        }
        phone.heard()
        XCTAssertEqual(phone.state, .known)
        phone.refused(asked: start + 9, now: start + 10)
        XCTAssertEqual(phone.state, .doubtful, "one good reading, and it begins anew")
        phone.refused(asked: start + 15, now: start + 16)
        XCTAssertEqual(phone.state, .off)
        phone.refused(asked: start + 30, now: start + 31)
        XCTAssertEqual(phone.state, .off)
        phone.heard()
        XCTAssertEqual(phone.state, .known, "the list was wrong, and the phone still has its key")
    }

    /// The same question hash and the same agent on both: a tap on the card of one goes there, and its word does not land on
    /// the card of the other.
    @MainActor
    func testATapGoesToTheComputerOnWhoseCardItWas() async throws {
        actor Desk: AgentSource {
            nonisolated let computer: String
            private(set) var taps = 0
            private var meanwhile: (@MainActor @Sendable () -> Void)?
            init(_ computer: String) { self.computer = computer }
            func before(_ act: @escaping @MainActor @Sendable () -> Void) { meanwhile = act }
            func answer(_ n: Int, to hash: String, of agent: AgentID, id: UUID) async -> AnswerResult {
                taps += 1
                await meanwhile?()
                return .sent
            }
            func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
            func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
            func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
            func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
        }
        let a = Desk("a"), b = Desk("b"), her = AgentID(pin: "1.2.3", process: "70.99")
        let question = Question(hash: "h", title: "May I?", command: "ls", choices: [.init(n: 1, label: "Yes", role: .allow), .init(n: 2, label: "No", role: .deny)])
        let answering = Answering()
        answering.show(question, of: her)
        try await Task.sleep(for: .seconds(Answering.settling + 0.05))
        await a.before {
            answering.show(nil, of: nil) // the person changes the computer
            answering.show(question, of: her)
        }
        await answering.answer(1, to: "h", from: a)
        XCTAssertEqual(answering.phase, .ready, "nobody has answered the one on b")
        let taps = await [a.taps, b.taps]
        XCTAssertEqual(taps, [1, 0])
        XCTAssertNotEqual(a.memory.folder, b.memory.folder)
    }
}
