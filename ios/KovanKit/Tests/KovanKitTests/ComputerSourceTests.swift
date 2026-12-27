import CryptoKit
@testable import KovanKit
import XCTest

/// Against a real TLS server (Fixtures/computer_server.py) that answers with the shared examples of contract 2.
final class ComputerSourceTests: XCTestCase {
    private var servers: [Process] = []
    private let key = P256.Signing.PrivateKey()

    override func tearDown() {
        for server in servers {
            server.end()
        }
    }

    private func run(_ tool: String, _ arguments: [String]) throws {
        let p = Process()
        (p.executableURL, p.arguments) = (URL(fileURLWithPath: tool), arguments)
        (p.standardOutput, p.standardError) = (FileHandle.nullDevice, FileHandle.nullDevice)
        try p.run()
        p.waitUntilExit()
        XCTAssertEqual(p.terminationStatus, 0, tool)
    }

    private struct Computer { let port: Int, fp: String }

    private func computer(_ mode: String = "plain") throws -> Computer {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("computer-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let path = { (name: String) in dir.appendingPathComponent(name).path }
        try run("/usr/bin/openssl", ["req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-pkeyopt", "ec_param_enc:named_curve",
                                     "-nodes", "-days", "1", "-subj", "/CN=kovan-test", "-keyout", path("key.pem"), "-out", path("cert.pem")])
        try run("/usr/bin/openssl", ["x509", "-in", path("cert.pem"), "-outform", "der", "-out", path("cert.der")])
        let fp = Fingerprint.sha256Hex(try Data(contentsOf: URL(fileURLWithPath: path("cert.der"))))
        try key.publicKey.pemRepresentation.write(toFile: path("phone.pem"), atomically: true, encoding: .utf8)
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { root.deleteLastPathComponent() }
        let script = try XCTUnwrap(Bundle.module.url(forResource: "computer_server", withExtension: "py", subdirectory: "Fixtures"))
        let server = Process()
        server.executableURL = URL(fileURLWithPath: "/usr/bin/env")
        server.arguments = ["python3", "-I", script.path, path("cert.pem"), path("key.pem"), path("port"), path("phone.pem"), fp,
                            root.appendingPathComponent("tests/contract/v2").path, mode]
        try server.run()
        servers.append(server)
        let deadline = Date().addingTimeInterval(20)
        var port: Int?
        while port == nil, Date() < deadline {
            port = (try? String(contentsOfFile: path("port"), encoding: .utf8)).flatMap(Int.init)
            Thread.sleep(forTimeInterval: 0.02)
        }
        return Computer(port: try XCTUnwrap(port, "the server did not start"), fp: fp)
    }

    private func source(_ computer: Computer, key: P256.Signing.PrivateKey? = nil, patience: TimeInterval = 10) throws -> ComputerSource {
        ComputerSource(first: Address(host: "127.0.0.1", port: computer.port), fingerprint: computer.fp, device: "phone-1",
                       key: PhoneKey(key ?? self.key), patience: patience)
    }
    private func agent(_ pin: String = "a+b/1") -> AgentID { AgentID(pin: pin, process: "7.1") }

    /// Every three seconds, over mobile data as well: when nothing has happened, one line is enough.
    func testNothingNewIsOneLineAndTheReadingStays() async throws {
        func asked(_ source: ComputerSource) async throws -> [String] {
            struct Told: Decodable { let data: [String] }
            return try JSONDecoder().decode(Told.self, from: try await source.call("asked").body).data
        }
        func names(_ reading: AgentReading) -> [String] { reading.sessions.flatMap { group in group.panes.map { group.session + $0.id + $0.state.rawValue } } }
        let one = try source(try computer("same")), word = "c3RhdGUtb2YtYWxsLWl0AA"
        let whole = try await one.read(), same = try await one.read()
        XCTAssertFalse(names(whole).isEmpty)
        XCTAssertEqual(names(same), names(whole))
        XCTAssertEqual([whole.inbox?.capturedMS, same.inbox?.capturedMS], [1797801049288, 1797801052282], "it has looked anew, and the phone knows when")
        let new = try await one.read()
        XCTAssertEqual(names(new), names(whole))
        XCTAssertEqual(new.inbox?.capturedMS, 1797801049288, "a whole answer counts for itself")
        // 'The same' of a word that this phone has not sent: everything once more, and no empty hive.
        let again = try await one.read()
        XCTAssertEqual(names(again), names(whole))
        var words = try await asked(one)
        XCTAssertEqual(words, ["", word, word, word, ""])

        // Nobody looks any more: the names go, and the next one is whole.
        let left = try source(try computer("same"))
        _ = try await left.read()
        left.forgetReading()
        let anew = try await left.read()
        XCTAssertFalse(names(anew).isEmpty)
        words = try await asked(left)
        XCTAssertEqual(words, ["", ""])

        let strict = try source(try computer("strict"))
        _ = try await strict.read()
        do { _ = try await strict.read(); XCTFail("it takes no word") } catch {}
        let behind = try await strict.read()
        XCTAssertEqual(names(behind), names(whole), "the next one asks for everything")
        words = try await asked(strict)
        XCTAssertEqual(words, ["", word, ""])

        let older = try source(try computer("wordless"))
        for _ in 0..<2 { _ = try await older.read() }
        words = try await asked(older)
        XCTAssertEqual(words, ["", ""], "whoever knows no word is never asked with one")
    }

    func testTheConnectionIsLookedAtFromBothEnds() async throws {
        let first = try await source(try computer("trouble")).checkConnection(), good = try XCTUnwrap(first)
        XCTAssertEqual(good.ways.map(\.answers), [true])
        XCTAssertEqual(good.ways.map(\.isUsed), [true])
        XCTAssertEqual(good.state(of: .kovan), .old)
        let old = try await source(try computer("old")).checkConnection()
        XCTAssertEqual(old?.word, .oldHost, "an older computer answers, and says that it does not know the call")
        let gone = try computer(), silent = try source(gone)
        servers.last?.end()
        let nobody = await silent.checkConnection()
        XCTAssertEqual(nobody?.word, .silent)
        XCTAssertEqual(nobody?.ways.map(\.answers), [false])
        XCTAssertEqual(nobody?.ways.map(\.isUsed), [false])
    }

    /// A key that gives no signature is a trouble of the phone. The computer, which answers, is not blamed for it.
    func testAKeyThatDoesNotSignIsNoSilentComputer() async throws {
        struct Locked: Error {}
        let computer = try computer(), key = PhoneKey(self.key)
        func check(_ key: PhoneKey) async throws -> ConnectionReport {
            let report = await ComputerSource(first: Address(host: "127.0.0.1", port: computer.port), fingerprint: computer.fp, device: "phone-1", key: key).checkConnection()
            return try XCTUnwrap(report)
        }
        let locked = try await check(PhoneKey(publicKey: key.publicKey) { _ in throw Locked() })
        XCTAssertEqual(locked.troubles, [.unsigned])
        XCTAssertEqual(locked.ways.map(\.answers), [true], "it is there")
        XCTAssertEqual(locked.ways.map(\.isUsed), [false])
        let open = try await check(key)
        XCTAssertFalse(open.troubles.contains(.unsigned))
    }

    /// The computer is there, and yet nothing comes, or only what is small. Neither is a computer that sleeps.
    func testAnAnswerThatDoesNotComeThroughHasItsOwnWord() async throws {
        let mute = try await source(try computer("mute"), patience: 1).checkConnection()
        XCTAssertEqual(mute?.word, .stuck)
        XCTAssertEqual(mute?.troubles, [.stuck])
        XCTAssertEqual(mute?.ways.map(\.answers), [true])
        let narrow = try await source(try computer("narrow"), patience: 1).checkConnection()
        XCTAssertEqual(narrow?.large, false)
        XCTAssertEqual(narrow?.troubles.first, .cut)
        XCTAssertEqual(narrow?.state(of: .kovan), .ok, "the small answer arrived")
        let whole = try await source(try computer()).checkConnection()
        XCTAssertEqual(whole?.large, true)
        XCTAssertEqual(whole?.troubles.contains(.cut), false)
    }

    func testTheAgentsAndHowTheyAreReached() async throws {
        let computer = try computer(), source = try source(computer)
        let reading = try await source.read()
        let known = await source.addresses
        XCTAssertEqual(known.map(\.host), ["127.0.0.1", "192.168.0.20", "100.64.0.7"], "what the computer says about itself, without the open net")
        let panes = try XCTUnwrap(reading.sessions.first).panes
        XCTAssertEqual(panes.map(\.state), [.working, .blocked, .unknown])
        XCTAssertEqual(panes[0].reach?.agent, AgentID(pin: "4242.1797800000.0.0.0.4250", process: "4260.1797800100000000"))
        XCTAssertEqual(panes[1].reach?.question?.choices.map(\.role), [.allow, .deny])
        XCTAssertEqual(panes[2].reach?.canType, false)
        XCTAssertEqual(reading.inbox?.complete, true)
    }

    func testTheAppGetsBothPartsOrTheErrorOfEach() async throws {
        let good = await (try source(computer())).readParts()
        XCTAssertEqual(try good.sessions.get().count, 1)
        XCTAssertEqual(try good.inbox.get().complete, true)
        let stranger = await (try source(computer(), key: P256.Signing.PrivateKey())).readParts()
        XCTAssertThrowsError(try stranger.sessions.get()) { XCTAssertEqual($0 as? KovanError, .unauthorized) }
        XCTAssertThrowsError(try stranger.inbox.get()) { XCTAssertEqual($0 as? KovanError, .unauthorized) }
    }

    func testATalkIsReadFromAnyPlace() async throws {
        let source = try source(computer())
        for (part, query) in [(TalkPart.latest, ""), (.newer(after: "c+3"), "after=c%2B3&"), (.older(before: "i-1"), "before=i-1&")] {
            let page = try await source.talk(with: agent(), part)
            XCTAssertEqual(page.source, query + "pin=a%2Bb/1&process=7.1", "the server gives the query back as the source")
            XCTAssertEqual(page.items.map(\.id), ["i-1", "i-2", "i-3"])
            XCTAssertTrue(page.more)
        }
        for (pin, expected) in [("changed", TalkError.changed), ("agent-ended", .noTalk)] {
            do { _ = try await source.talk(with: agent(pin), .latest); XCTFail(pin) } catch { XCTAssertEqual(error as? TalkError, expected) }
        }
    }

    func testAFileOfHersIsLoadedWholeOrNotAtAll() async throws {
        let source = try source(computer())
        let page = try await source.talk(with: agent(), .latest)
        XCTAssertEqual(page.given?.map(\.name), ["Ders 2.pdf"])
        func file(_ sign: String, _ sha: String? = nil) -> (GivenFile, Data) {
            let id = String(repeating: sign, count: 32)
            var bytes = Data("%PDF-1.7 \(id)".utf8)
            for _ in 0..<9000 { bytes.append(contentsOf: UInt8.min...UInt8.max) }
            return (GivenFile(id: id, name: "a.pdf", kind: .pdf, size: bytes.count, sha256: sha ?? Fingerprint.sha256Hex(bytes), at: .now), bytes)
        }
        let (good, bytes) = file("a")
        let here = await source.given(good), other = await source.given(file("a", String(repeating: "0", count: 64)).0)
        XCTAssertEqual(here, .here(bytes))
        XCTAssertEqual(other, .broken, "other bytes than the computer has named are nobody's file")
        let gone = await source.given(file("4").0), busy = await source.given(file("5").0)
        XCTAssertEqual([gone, busy], [.gone, .busy])
        let stranger = await (try self.source(computer(), key: P256.Signing.PrivateKey())).given(good)
        XCTAssertEqual(stranger, .noAnswer)
        let isForgotten = await source.forgetGiven(good.id), isRefused = await source.forgetGiven(file("4").0.id)
        XCTAssertEqual([isForgotten, isRefused], [true, false])
    }

    func testHerCommandsAreReadAndAnOlderComputerHasNone() async throws {
        let source = try source(computer())
        let all = try await source.commands(of: AgentID(pin: "1", process: "2")), older = try await source.commands(of: AgentID(pin: "older", process: "2"))
        XCTAssertEqual(all?.map(\.name), ["release", "review", "docs:look-up"])
        XCTAssertNil(older)
        let nobody = try await source.commands(of: AgentID(pin: "1", process: nil))
        XCTAssertNil(nobody)
        do {
            _ = try await source.commands(of: AgentID(pin: "agent-ended", process: "2"))
            XCTFail("she has ended")
        } catch {}
    }

    func testTasksAreGivenTakenBackAndRead() async throws {
        let source = try source(computer())
        let projects = try await source.projects(), tasks = try await source.tasks()
        XCTAssertEqual(projects.map(\.name), ["garden", "letters"])
        XCTAssertEqual(tasks.count, 5)
        let id = UUID()
        guard case .given(let task) = await source.give("Günaydın, a/b", in: "p1", id: id) else { return XCTFail("not given") }
        XCTAssertEqual([task.id.uuidString, task.text, task.project], [id.uuidString, "Günaydın, a/b", "p1"])
        XCTAssertTrue(task.files.isEmpty)
        guard case .given(let whole) = await source.give("As in the photo", in: "p1", id: id, files: [UUID(), UUID()]) else { return XCTFail("not given") }
        XCTAssertEqual(whole.files.map(\.name), ["page.jpg", "notes.txt"])
        XCTAssertEqual(whole.files.map(\.kind), [.jpeg, .text])
        let gone = await source.give("x", in: "gone", id: id), without = await source.give("x", in: "no-file", id: id, files: [UUID()])
        XCTAssertEqual([gone, without], [.noProject, .noFile])
        let (free, begun) = (UUID(uuidString: "9B8C7D6E-5F40-4132-8A9B-0C1D2E3F4051")!, UUID(uuidString: "9B8C7D6E-5F40-4132-8A9B-0C1D2E3F4050")!)
        let answers = await [source.drop(free), source.drop(begun), source.forget(free)]
        XCTAssertEqual(answers, [.removed, .underway, .removed])
    }

    func testWhatHappenedIsAskedFromThePlaceOfThisPhone() async throws {
        let source = try source(computer())
        let first = try await source.happened(after: nil)
        XCTAssertEqual(first.happened.rows.count, 2)
        XCTAssertEqual(first.at, Date(timeIntervalSince1970: 1_797_801_049.282), "the computer's own clock")
        let next = try await source.happened(after: "5b0c9e2f7a1d4c38-1c2"), nothing = try await source.happened(after: "later")
        XCTAssertEqual([next.happened.rows.count, nothing.happened.rows.count], [2, 0])
        do { _ = try await source.happened(after: "x"); XCTFail("taken") } catch { XCTAssertEqual(error as? KovanError, .server(400, "bad_request")) }
        let old = try self.source(computer("old"))
        do { _ = try await old.happened(after: nil); XCTFail("told") } catch { XCTAssertEqual(error as? TasksError, .oldHost) }
    }

    func testAnAgentIsStartedAndClosed() async throws {
        let source = try source(computer())
        let began = await source.begin(in: "3f2a9c1e5b7d4860", id: UUID())
        XCTAssertEqual(began, .began(.init(name: "kovan-garden", pin: "4242.1797800000.7.7.9.4301", process: "4301.1797801050000000")))
        let nowhere = await source.begin(in: "gone", id: UUID())
        XCTAssertEqual(nowhere, .noProject)
        let closed = await source.close(agent(), seen: "1797801012345", id: UUID())
        XCTAssertEqual(closed, .closed)
        let other = await source.close(agent(), seen: "another", id: UUID())
        XCTAssertEqual(other, .movedOn, "what the person saw goes along")
        let nobody = await source.close(AgentID(pin: "a", process: nil), seen: "x", id: UUID())
        XCTAssertEqual(nobody, .notPossible)
    }

    func testTheChangesOfHerFolderAreRead() async throws {
        let source = try source(computer()), list = try await source.changes(of: agent())
        XCTAssertEqual(list.files.count, 6)
        let change = try await source.change(list.files[0].id, of: agent())
        XCTAssertEqual([change.file.id, change.file.stamp], [list.files[0].id, list.files[0].stamp])
        do { _ = try await source.change(list.files[1].id, of: agent()); XCTFail("it is not there") } catch { XCTAssertEqual(error as? ChangesError, .noChange) }
        do { _ = try await source.changes(of: AgentID(pin: "a", process: nil)); XCTFail("nobody is there") } catch { XCTAssertEqual(error as? ChangesError, .gone) }
    }

    func testAComputerBringsThePhoneToAnother() async throws {
        let source = try source(computer()), names = try await source.machines()
        XCTAssertEqual(names, ["studio", "garden-pc"])
        guard case .introduced(let offer) = await source.introduce(names[0], id: UUID()) else { return XCTFail("no offer") }
        XCTAssertEqual([offer.host, offer.name], ["100.64.0.9", "studio-mac"])
        let other = await source.introduce(names[1], id: UUID())
        XCTAssertEqual(other, .not(.noWay))
        let none = try await self.source(try computer("old")).machines()
        XCTAssertEqual(none, [], "an older computer brings nobody")
    }

    /// It read as a message that perhaps arrived, and nothing had left the phone.
    func testWhatThePhoneDidNotSignHasNeverLeftIt() async throws {
        struct Locked: Error {}
        let server = try computer()
        let locked = ComputerSource(first: Address(host: "127.0.0.1", port: server.port), fingerprint: server.fp, device: "phone-1",
                                    key: PhoneKey(publicKey: key.publicKey.x963Representation) { _ in throw Locked() })
        let her = agent(), id = UUID()
        let said = await locked.say("x", to: her, id: id), answered = await locked.answer(1, to: "ab", of: her, id: id), stopped = await locked.stop("t", of: her, id: id)
        XCTAssertEqual(said, .unsigned)
        XCTAssertEqual(answered, .unsigned)
        XCTAssertEqual(stopped, .unsigned)
        let given = await locked.give("x", in: "p", id: id), begun = await locked.begin(in: "p", id: id), closed = await locked.close(her, seen: "w", id: id)
        XCTAssertEqual(given, .unsigned)
        XCTAssertEqual(begun, .unsigned)
        XCTAssertEqual(closed, .unsigned)
        let sent = await (try source(server)).say("not-ready question", to: her, id: id)
        XCTAssertEqual(sent, .notReady(.question), "a phone that signs gets the word of the computer")
    }

    /// Found by a reader: the one sentence that invites a person to send again must not stand where the words may have arrived.
    func testACopyThatIsNotSignedAgainStaysADoubt() async throws {
        struct Locked: Error {}
        final class Once: @unchecked Sendable {
            private let lock = NSLock()
            private var signed = 0
            func next() -> Bool { lock.withLock { signed += 1; return signed == 1 } }
        }
        for (mode, wanted) in [("restarted", SayResult.noAnswer), ("skew", .unsigned)] {
            let server = try computer(mode), once = Once(), key = key
            let source = ComputerSource(first: Address(host: "127.0.0.1", port: server.port), fingerprint: server.fp, device: "phone-1",
                                        key: PhoneKey(publicKey: key.publicKey.x963Representation) { data in
                                            guard once.next() else { throw Locked() }
                                            return try key.signature(for: data).derRepresentation
                                        })
            let said = await source.say("x", to: agent(), id: UUID())
            XCTAssertEqual(said, wanted, mode)
        }
    }

    /// A phone falls asleep with a tap on its way. When it wakes nobody means that tap any more, whatever asks for another signature.
    func testATapThatIsTooOldIsNotSigned() async throws {
        final class Pen: @unchecked Sendable {
            private let lock = NSLock()
            private var signed = 0
            var count: Int { lock.withLock { signed } }
            func next() { lock.withLock { signed += 1 } }
        }
        func source(_ server: Computer, _ pen: Pen, first: Address? = nil) -> ComputerSource {
            let here = Address(host: "127.0.0.1", port: server.port), key = key
            return ComputerSource(first: first ?? here, learned: first == nil ? [] : [here], fingerprint: server.fp, device: "phone-1",
                                  key: PhoneKey(publicKey: key.publicKey.x963Representation) { data in
                                      pen.next()
                                      Thread.sleep(forTimeInterval: 1.6) // the tap grows old while the first one is on its way
                                      return try key.signature(for: data).derRepresentation
                                  }, accepts: { _ in true })
        }
        let her = agent(), id = UUID(), counts = Duration.milliseconds(1500)
        // The clock was wrong, so nothing was done. "Repeated", or a line that broke: nobody knows.
        for (mode, wanted) in [("skew", AnswerResult.late), ("restarted", .noAnswer)] {
            let pen = Pen(), source = source(try computer(mode), pen)
            let said = await TapTime.hold(TapTime(counts: counts)) { await source.answer(1, to: "ab", of: her, id: id) }
            XCTAssertEqual(said, wanted, mode)
            XCTAssertEqual(pen.count, 1, mode)
        }
        let server = try computer(), pen = Pen(), elsewhere = source(server, pen, first: Address(host: "127.0.0.2", port: server.port))
        let said = await TapTime.hold(TapTime(counts: counts)) { await elsewhere.answer(1, to: "ab", of: her, id: id) }
        XCTAssertEqual(said, .noAnswer, "the other address")
        XCTAssertEqual(pen.count, 1)

        let late = Pen(), old = source(server, late), over = TapTime(counts: .zero)
        let answered = await TapTime.hold(over) { await old.answer(1, to: "ab", of: her, id: id) }, stopped = await TapTime.hold(over) { await old.stop("t", of: her, id: id) }
        let begun = await TapTime.hold(over) { await old.begin(in: "p", id: id) }, closed = await TapTime.hold(over) { await old.close(her, seen: "w", id: id) }
        XCTAssertEqual(answered, .late)
        XCTAssertEqual(stopped, .late)
        let given = await TapTime.hold(over) { await old.give("x", in: "p", id: id) }
        XCTAssertEqual(begun, .late)
        XCTAssertEqual(closed, .late)
        XCTAssertEqual(given, .late)
        let message = await TapTime.hold(over) { await old.say("x", to: her, id: id) }
        XCTAssertEqual(message, .notReady(.unknown), "a \"now\" that is too old: the message waits like any other")
        XCTAssertEqual(late.count, 0, "nothing has left the phone")
    }

    /// Eight readings that hang must not hold a tap back on the phone: it is signed already, and the computer takes it for two seconds.
    func testATapDoesNotStandInLineBehindReadingsThatHang() async throws {
        let source = try source(try computer("narrow"))
        let readings = (0..<8).map { _ in Task { _ = try? await source.read() } }
        defer { readings.forEach { $0.cancel() } }
        try await Task.sleep(for: .milliseconds(700))
        let began = ContinuousClock.now
        let said = await source.stop("not-ready late", of: agent(), id: UUID())
        XCTAssertEqual(said, .late, "the word of this test's computer")
        XCTAssertLessThan(ContinuousClock.now - began, .seconds(2))
    }

    /// A call without a line is not signed yet, and whoever gives up in the line takes no place from the others.
    func testATapIsSignedWhenItHasALine() async throws {
        final class Pen: @unchecked Sendable {
            private let lock = NSLock()
            private var signed = 0
            var count: Int { lock.withLock { signed } }
            func next() { lock.withLock { signed += 1 } }
        }
        let server = try computer("narrow"), pen = Pen(), key = key
        let source = ComputerSource(first: Address(host: "127.0.0.1", port: server.port), fingerprint: server.fp, device: "phone-1",
                                    key: PhoneKey(publicKey: key.publicKey.x963Representation) { data in
                                        pen.next()
                                        return try key.signature(for: data).derRepresentation
                                    }, patience: 3, lines: (2, 1))
        let her = agent(), readings = (0..<2).map { _ in Task { _ = try? await source.read() } }
        defer { readings.forEach { $0.cancel() } }
        try await Task.sleep(for: .milliseconds(500))
        let givesUp = Task { await source.stop("t", of: her, id: UUID()) }
        let old = Task { await TapTime.hold(TapTime(counts: .seconds(1))) { await source.answer(1, to: "ab", of: her, id: UUID()) } }
        let stop = Task { await source.stop("not-ready question", of: her, id: UUID()) }
        try await Task.sleep(for: .milliseconds(500))
        XCTAssertEqual(pen.count, 2, "the two readings, and nothing that waits")
        givesUp.cancel()
        let gone = await givesUp.value
        XCTAssertEqual(gone, .noAnswer)
        let answered = await old.value, stopped = await stop.value
        XCTAssertEqual(answered, .late, "it grew old in the line")
        XCTAssertEqual(stopped, .question, "the word of the computer")
        XCTAssertEqual(pen.count, 3)
    }

    /// She works until it comes.
    func testAStopGoesBeforeAllThatWaitsForALine() async throws {
        actor Order { var names: [String] = []; func add(_ name: String) { names.append(name) } }
        let server = try computer("narrow"), order = Order(), her = agent()
        let source = ComputerSource(first: Address(host: "127.0.0.1", port: server.port), fingerprint: server.fp, device: "phone-1", key: PhoneKey(key), patience: 3, lines: (1, 1))
        let reading = Task { _ = try? await source.read() }
        try await Task.sleep(for: .milliseconds(400))
        var others: [Task<Void, Never>] = []
        for (name, first) in [("a", false), ("b", false), ("first", true), ("second", true)] {
            others.append(Task {
                _ = await TapTime.hold(first ? .withoutEnd : nil) { await source.stop("not-ready late", of: her, id: UUID()) }
                await order.add(name)
            })
            try await Task.sleep(for: .milliseconds(100))
        }
        for one in others { await one.value }
        await reading.value
        let names = await order.names
        XCTAssertEqual(names, ["first", "second", "a", "b"])
    }

    func testEachWordAboutAStartAndAnEndKeepsItsMeaning() {
        func answer(_ status: Int, _ body: String) -> ComputerSource.Answer { .init(status: status, body: Data(body.utf8)) }
        func no(_ status: Int, _ error: String, _ why: String? = nil) -> ComputerSource.Answer {
            answer(status, #"{"version": 2, "error": "\#(error)"\#(why.map { #", "why": "\#($0)""# } ?? "")}"#)
        }
        XCTAssertEqual(ComputerSource.began(answer(200, #"{"version": 2, "agent": null}"#)), .began(nil))
        XCTAssertEqual(ComputerSource.began(answer(200, #"{"version": 1, "agent": null}"#)), .noAnswer)
        XCTAssertEqual(ComputerSource.began(no(409, "too_many")), .tooMany)
        XCTAssertEqual(ComputerSource.began(no(409, "no_claude")), .noClaude)
        XCTAssertEqual(ComputerSource.given(no(409, "no_claude")), .noClaude)
        XCTAssertEqual(ComputerSource.began(no(502, "kovan_failed")), .kovanFailed)
        XCTAssertEqual(ComputerSource.began(no(409, "refused")), .notAllowed)
        XCTAssertEqual(ComputerSource.began(no(404, "not_found")), .oldHost)
        XCTAssertEqual(ComputerSource.began(no(401, "clock")), .clock)
        XCTAssertEqual(ComputerSource.began(no(503, "busy")), .noAnswer, "it may be starting at this moment")
        XCTAssertEqual(ComputerSource.closed(answer(200, #"{"version": 2, "result": "unknown"}"#)), .uncertain)
        XCTAssertEqual(ComputerSource.closed(answer(200, #"{"version": 1, "result": "closed"}"#)), .noAnswer)
        XCTAssertEqual(ComputerSource.closed(no(409, "agent_ended")), .ended)
        XCTAssertEqual(ComputerSource.closed(no(409, "changed")), .changed)
        XCTAssertEqual(ComputerSource.closed(no(409, "not_ready", "over")), .movedOn)
        XCTAssertEqual(ComputerSource.closed(no(409, "not_ready", "draft")), .draft)
        XCTAssertEqual(ComputerSource.closed(no(409, "not_ready", "scrolled")), .scrolled)
        XCTAssertEqual(ComputerSource.closed(no(409, "not_ready", "late")), .late)
        XCTAssertEqual(ComputerSource.stopped(no(409, "not_ready", "late")), .late)
        XCTAssertEqual(ComputerSource.stopped(no(409, "not_ready", "over")), .over)
        XCTAssertEqual(ComputerSource.stopped(no(409, "not_ready", "tomorrow")), .notPossible)
        XCTAssertEqual(ComputerSource.answered(no(409, "not_ready", "late")), .late)
        XCTAssertEqual(ComputerSource.answered(no(409, "not_ready", "tomorrow")), .notPossible, "nothing was sent")
        XCTAssertEqual([ComputerSource.began(no(409, "not_ready", "late")), ComputerSource.began(no(409, "not_ready", "over"))], [.late, .late], "the word of today and of the computers before")
        XCTAssertEqual(ComputerSource.began(no(409, "not_ready", "tomorrow")), .notAllowed)
        XCTAssertEqual(ComputerSource.closed(no(409, "not_ready", "unknown")), .unclear)
        XCTAssertEqual(ComputerSource.closed(no(409, "not_ready", "tomorrow")), .notPossible)
        XCTAssertEqual(ComputerSource.closed(no(409, "refused")), .notPossible)
        XCTAssertEqual(ComputerSource.closed(no(401, "clock")), .clock)
        XCTAssertEqual(ComputerSource.closed(no(500, "kovan_failed")), .noAnswer)
    }

    func testAComputerWithoutTasksSaysSo() async throws {
        let source = try source(computer("old"))
        do { _ = try await source.tasks(); XCTFail("tasks from an old computer") } catch { XCTAssertEqual(error as? TasksError, .oldHost) }
        let given = await source.give("x", in: "p", id: UUID())
        XCTAssertEqual(given, .notAllowed)
    }

    func testEachAnswerToAMessageKeepsItsMeaning() async throws {
        let source = try source(computer())
        let expected: [(String, SayResult)] = [
            ("Günaydın, a/b", .sent), ("unknown", .uncertain), ("agent-ended", .agentEnded), ("changed", .changed), ("bad-text", .badText),
            ("refused", .notReady(.unknown)), ("not-ready question", .notReady(.question)), ("not-ready working", .notReady(.working)),
            ("not-ready draft", .notReady(.draft)), ("not-ready scrolled", .notReady(.scrolled)), ("not-ready later", .notReady(.unknown)),
            ("broken", .noAnswer), ("garbage", .noAnswer),
        ]
        for (text, result) in expected {
            let got = await source.say(text, to: agent(), id: UUID())
            XCTAssertEqual(got, result, text)
        }
        let nobody = await source.say("x", to: AgentID(pin: "a", process: nil), id: UUID())
        XCTAssertEqual(nobody, .notReady(.unknown))
    }

    func testEachWordAboutAStopKeepsItsMeaning() async throws {
        let source = try source(computer())
        let expected: [(String, StopResult)] = [
            ("stop", .goesOn(with: 2)), ("older", .stopped), ("unknown", .uncertain), ("garbage", .noAnswer), ("not-ready over", .over), ("not-ready question", .question),
            ("not-ready scrolled", .notPossible), ("not-ready later", .notPossible), ("agent-ended", .over), ("changed", .notPossible),
            ("refused", .notPossible), ("not-found", .notPossible), ("busy", .noAnswer), ("kovan-failed", .noAnswer),
        ]
        for (turn, result) in expected {
            let got = await source.stop(turn, of: agent(), id: UUID())
            XCTAssertEqual(got, result, turn)
        }
        let nobody = await source.stop("stop", of: AgentID(pin: "a", process: nil), id: UUID())
        XCTAssertEqual(nobody, .notPossible)
    }

    func testEachWordAboutAnAnswerKeepsItsMeaning() {
        func said(_ status: Int, _ body: String) -> AnswerResult { ComputerSource.answered(.init(status: status, body: Data(body.utf8))) }
        let expected: [(Int, String, AnswerResult)] = [
            (200, #"{"version":2,"result":"sent"}"#, .sent), (200, #"{"version":2,"result":"unknown"}"#, .uncertain),
            (200, #"{"version":1,"result":"sent"}"#, .noAnswer), (409, #"{"error":"question_changed"}"#, .questionChanged),
            (409, #"{"error":"question_changed","by":"desk"}"#, .answeredThere),
            (409, #"{"error":"agent_ended"}"#, .agentEnded), (409, #"{"error":"changed"}"#, .changed), (409, #"{"error":"refused"}"#, .notPossible),
            (400, #"{"error":"bad_request"}"#, .notPossible), (404, #"{"error":"not_found"}"#, .notPossible), (401, #"{"error":"clock"}"#, .clock),
            (401, #"{"error":"unauthorized"}"#, .notPossible), (503, #"{"error":"busy"}"#, .noAnswer), (500, "", .noAnswer), (409, "{", .noAnswer),
        ]
        for (status, body, result) in expected { XCTAssertEqual(said(status, body), result, "\(status) \(body)") }
    }

    func testABrokenLineIsNoAnswer() async throws {
        let computer = try computer(), source = try source(computer)
        servers[0].end()
        let result = await source.say("x", to: agent(), id: UUID())
        XCTAssertEqual(result, .noAnswer)
    }

    /// Nobody listens on 127.0.0.2: the address of a Wi-Fi that this phone has left.
    func testADeadAddressIsLeftAndAMessageGoesOnce() async throws {
        let computer = try computer(), here = Address(host: "127.0.0.1", port: computer.port), gone = Address(host: "127.0.0.2", port: computer.port)
        let source = ComputerSource(first: gone, learned: [here], fingerprint: computer.fp, device: "phone-1", key: PhoneKey(key), accepts: { _ in true })
        let start = ContinuousClock.now
        let result = await source.say("hello", to: agent(), id: UUID())
        XCTAssertEqual(result, .sent)
        let address = await source.address
        XCTAssertEqual(address, here)
        let reading = try await source.read()
        XCTAssertEqual(reading.sessions.count, 1)
        XCTAssertLessThan(start.duration(to: .now), .seconds(5), "a person who opens the app outside does not wait for the Wi-Fi at home")
    }

    func testAnotherComputerAtALearnedAddressIsNotTaken() async throws {
        let mine = try computer(), other = try computer()
        let source = ComputerSource(first: Address(host: "127.0.0.2", port: other.port), learned: [Address(host: "127.0.0.1", port: other.port)],
                                    fingerprint: mine.fp, device: "phone-1", key: PhoneKey(key), accepts: { _ in true })
        let result = await source.say("hello", to: agent(), id: UUID())
        XCTAssertEqual(result, .noAnswer, "its certificate is another one")
    }

    func testAWrongClockIsRepairedWithoutAWord() async throws {
        let source = try source(computer("skew"))
        let result = await source.say("hello", to: agent(), id: UUID())
        XCTAssertEqual(result, .sent)
        let reading = try await source.read()
        XCTAssertEqual(reading.sessions.count, 1)
    }

    func testAComputerThatStartedAgainIsAskedOnceMore() async throws {
        let result = await (try source(computer("restarted"))).say("hello", to: agent(), id: UUID())
        XCTAssertEqual(result, .sent)
    }

    func testAnotherPhoneGetsNothing() async throws {
        let stranger = try source(computer(), key: P256.Signing.PrivateKey())
        do { _ = try await stranger.read(); XCTFail("a reading") } catch { XCTAssertEqual(error as? KovanError, .unauthorized) }
        let result = await stranger.say("x", to: agent(), id: UUID())
        XCTAssertEqual(result, .takenOff)
    }

    /// This server knows no terminal: the upgrade gets the 401 of its checks, or a 404.
    func testARefusedTerminalSaysWhyOnlyWhenTheComputerDoes() async throws {
        for (mode, key, end) in [("plain", P256.Signing.PrivateKey(), TerminalEnd.revoked), ("skew", self.key, .lost)] {
            let source = try source(computer(mode), key: key)
            var last: TerminalEvent?
            let terminal = try await source.terminal(of: agent(), size: .init(columns: 60, rows: 30))
            for await event in terminal.events { last = event }
            terminal.close()
            XCTAssertEqual(last, .ended(end), mode)
            if mode == "skew" {
                let after = await source.say("hello", to: agent(), id: UUID())
                XCTAssertEqual(after, .sent, "the clock is repaired")
            }
        }
    }

    // MARK: Pairing

    private func offer(_ computer: Computer) throws -> PairingOffer {
        try PairingOffer.parse("kovan://pair?v=1&host=127.0.0.1&port=\(computer.port)&fp=\(computer.fp)&code=\(String(repeating: "A", count: 43))&name=x")
    }

    func testAPhoneWithAKeyIsPairedWithoutAToken() async throws {
        let shown = expectation(description: "the number is shown once")
        let pairing = try await KovanClient.pair(offer: offer(computer()), deviceName: "My iPhone", key: (PhoneKey(key), Data("handle".utf8)),
                                                 every: .milliseconds(20)) { claim in
            XCTAssertEqual(claim.confirmCode, "482913")
            shown.fulfill()
        }
        await fulfillment(of: [shown])
        XCTAssertEqual(pairing.key, Data("handle".utf8))
        XCTAssertEqual(pairing.token, "")
        XCTAssertTrue(pairing.canType)
        XCTAssertEqual(pairing.deviceID, "0123456789abcdef")
        XCTAssertEqual(try JSONDecoder().decode(Pairing.self, from: JSONEncoder().encode(pairing)), pairing)
    }

    func testAnOlderComputerIsPairedAsBefore() async throws {
        let pairing = try await KovanClient.pair(offer: offer(computer("old")), deviceName: "My iPhone", key: (PhoneKey(key), Data("handle".utf8)),
                                                 every: .milliseconds(20))
        XCTAssertNil(pairing.key)
        XCTAssertEqual(pairing.token.count, 43)
        XCTAssertNil(ComputerSource(pairing: pairing))
        XCTAssertFalse(pairing.canType)
    }

    func testVersionOneWithoutATokenIsNoPairing() async throws {
        do {
            _ = try await KovanClient.pair(offer: offer(computer("tokenless")), deviceName: "My iPhone", every: .milliseconds(20))
            XCTFail("paired")
        } catch { XCTAssertEqual(error as? KovanError, .badReply("empty token")) }
    }

    func testAPairingOfTheVersionBeforeIsStillRead() throws {
        let old = #"{"host":"10.0.0.7","port":8765,"fp":"ab","token":"t","deviceID":"d","name":"n"}"#
        let pairing = try JSONDecoder().decode(Pairing.self, from: Data(old.utf8))
        XCTAssertEqual(pairing.token, "t")
        XCTAssertNil(pairing.key)
    }

    func testTheClaimIsTheOneOfTheExample() throws {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { root.deleteLastPathComponent() }
        let example = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: root.appendingPathComponent("tests/contract/v2/pair-claim.json"))) as? [String: Any])
        let request = try XCTUnwrap((example["request"] as? [String: Any])?["body"] as? [String: String])
        let raw = try XCTUnwrap(request["key"]).replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/") + "="
        let key = PhoneKey(publicKey: try XCTUnwrap(Data(base64Encoded: raw))) { $0 }
        let body = try KovanClient.claimBody(code: try XCTUnwrap(request["code"]), deviceName: "My iPhone", key: key)
        XCTAssertEqual(String(decoding: body, as: UTF8.self), (example["signed"] as? [String: String])?["body"])
    }
}
