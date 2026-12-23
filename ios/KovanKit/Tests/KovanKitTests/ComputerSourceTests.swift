import CryptoKit
@testable import KovanKit
import XCTest

/// Against a real TLS server (Fixtures/computer_server.py) that answers with the shared examples of contract 2.
final class ComputerSourceTests: XCTestCase {
    private var servers: [Process] = []
    private let key = P256.Signing.PrivateKey()

    override func tearDown() {
        for server in servers {
            server.terminate()
            server.waitUntilExit()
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

    private func source(_ computer: Computer, key: P256.Signing.PrivateKey? = nil) throws -> ComputerSource {
        ComputerSource(first: Address(host: "127.0.0.1", port: computer.port), fingerprint: computer.fp, device: "phone-1",
                       key: PhoneKey(key ?? self.key))
    }
    private func agent(_ pin: String = "a+b/1") -> AgentID { AgentID(pin: pin, process: "7.1") }

    func testTheAgentsAndHowTheyAreReached() async throws {
        let computer = try computer(), source = try source(computer)
        let reading = try await source.read()
        let known = await source.addresses
        XCTAssertEqual(known.map(\.host), ["127.0.0.1", "192.168.1.20", "100.64.0.7"], "what the computer says about itself, without the open net")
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

    func testTasksAreGivenTakenBackAndRead() async throws {
        let source = try source(computer())
        let projects = try await source.projects(), tasks = try await source.tasks()
        XCTAssertEqual(projects.map(\.name), ["garden", "letters"])
        XCTAssertEqual(tasks.count, 5)
        let id = UUID()
        guard case .given(let task) = await source.give("Günaydın, a/b", in: "p1", id: id) else { return XCTFail("not given") }
        XCTAssertEqual([task.id.uuidString, task.text, task.project], [id.uuidString, "Günaydın, a/b", "p1"])
        let gone = await source.give("x", in: "gone", id: id)
        XCTAssertEqual(gone, .noProject)
        let (free, begun) = (UUID(uuidString: "9B8C7D6E-5F40-4132-8A9B-0C1D2E3F4051")!, UUID(uuidString: "9B8C7D6E-5F40-4132-8A9B-0C1D2E3F4050")!)
        let answers = await [source.drop(free), source.drop(begun), source.forget(free)]
        XCTAssertEqual(answers, [.removed, .underway, .removed])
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
            ("stop", .stopped), ("unknown", .uncertain), ("garbage", .noAnswer), ("not-ready over", .over), ("not-ready question", .question),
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
        servers[0].terminate()
        servers[0].waitUntilExit()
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
        XCTAssertEqual(result, .notReady(.unknown))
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
