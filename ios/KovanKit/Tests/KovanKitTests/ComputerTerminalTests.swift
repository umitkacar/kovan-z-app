import CryptoKit
@testable import KovanKit
import XCTest

/// Against a real TLS WebSocket server (Fixtures/terminal_server.py) that checks each signature with openssl.
final class ComputerTerminalTests: XCTestCase {
    private var server: Process!
    private var base: URL!
    private var fp = ""
    private let key = P256.Signing.PrivateKey()

    override func setUpWithError() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("terminal-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let path = { (name: String) in dir.appendingPathComponent(name).path }
        try run("/usr/bin/openssl", ["req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-pkeyopt", "ec_param_enc:named_curve",
                                     "-nodes", "-days", "1", "-subj", "/CN=kovan-test", "-keyout", path("key.pem"), "-out", path("cert.pem")])
        try run("/usr/bin/openssl", ["x509", "-in", path("cert.pem"), "-outform", "der", "-out", path("cert.der")])
        fp = Fingerprint.sha256Hex(try Data(contentsOf: URL(fileURLWithPath: path("cert.der"))))
        try key.publicKey.pemRepresentation.write(toFile: path("phone.pem"), atomically: true, encoding: .utf8)
        let script = try XCTUnwrap(Bundle.module.url(forResource: "terminal_server", withExtension: "py", subdirectory: "Fixtures"))
        server = Process()
        server.executableURL = URL(fileURLWithPath: "/usr/bin/env")
        server.arguments = ["python3", "-I", script.path, path("cert.pem"), path("key.pem"), path("port"), path("phone.pem"), fp]
        try server.run()
        let deadline = Date().addingTimeInterval(20)
        var port: Int?
        while port == nil, Date() < deadline {
            port = (try? String(contentsOfFile: path("port"), encoding: .utf8)).flatMap(Int.init)
            Thread.sleep(forTimeInterval: 0.02)
        }
        base = URL(string: "https://127.0.0.1:\(try XCTUnwrap(port, "the server did not start"))")
    }

    override func tearDown() {
        server?.terminate()
        server?.waitUntilExit()
    }

    private func run(_ tool: String, _ arguments: [String]) throws {
        let p = Process()
        (p.executableURL, p.arguments) = (URL(fileURLWithPath: tool), arguments)
        (p.standardOutput, p.standardError) = (FileHandle.nullDevice, FileHandle.nullDevice)
        try p.run()
        p.waitUntilExit()
        XCTAssertEqual(p.terminationStatus, 0, tool)
    }

    private func terminal(_ pin: String, process: String = "7.1", key: P256.Signing.PrivateKey? = nil, fingerprint: String? = nil,
                          size: TerminalSize? = TerminalSize(columns: 60, rows: 30), patience: ComputerTerminal.Patience = .init(),
                          isListed: Bool? = false) throws -> ComputerTerminal {
        let signer = RequestSigner(device: "phone-1", fingerprint: fingerprint ?? fp, key: PhoneKey(key ?? self.key))
        return try ComputerTerminal(base: base, signer: signer, agent: AgentID(pin: pin, process: process),
                                    size: size, patience: patience, isListed: { isListed })
    }

    /// All events until the terminal ends. A silent one is closed after 20 s, so a fault fails and does not hang.
    private func events(_ terminal: ComputerTerminal, _ on: (Int, TerminalEvent) async -> Void = { _, _ in }) async -> [TerminalEvent] {
        let limit = Task { try await Task.sleep(for: .seconds(20)); terminal.close() }
        defer { limit.cancel() }
        var seen: [TerminalEvent] = []
        for await event in terminal.events {
            seen.append(event)
            await on(seen.count, event)
        }
        return seen
    }

    func testBytesAndWordsGoBothWaysInOrder() async throws {
        // Signs that a query could change on its way: the signature is over what is sent.
        let terminal = try terminal("S+1/2 ş&=", process: "7.1+0")
        let seen = await events(terminal) { count, _ in
            switch count {
            case 3:
                await terminal.type(Data([0x1B, 0x5B, 0x41, 0x00, 0xFF]))
                await terminal.type(Data())
                await terminal.resize(TerminalSize(columns: 40, rows: 20))
                await terminal.show(false)
                await terminal.drawn(123_456)
            case 7: terminal.close()
            default: break
            }
        }
        XCTAssertEqual(seen, [
            .opened, .size(TerminalSize(columns: 120, rows: 40)),
            .bytes(Data(#"{"columns": "60", "pin": "S+1/2 \u015f&=", "process": "7.1+0", "rows": "30"}"#.utf8)),
            .bytes(Data("keys 5 ".utf8) + Data([0x1B, 0x5B, 0x41, 0x00, 0xFF])),
            .bytes(Data(#"text {"columns":40,"rows":20,"t":"size"}"#.utf8)),
            .bytes(Data(#"text {"seen":false,"t":"seen"}"#.utf8)),
            .bytes(Data(#"text {"bytes":123456,"t":"drawn"}"#.utf8)),
        ], "closing by the person is no end that needs a sentence")
    }

    func testAPictureAsLargeAsThePaneNeedsNoSize() async throws {
        let terminal = try terminal("echo", size: nil)
        let seen = await events(terminal) { count, _ in if count == 3 { terminal.close() } }
        XCTAssertEqual(seen.last, .bytes(Data(#"{"pin": "echo", "process": "7.1"}"#.utf8)))
    }

    func testTheSizeOfHerPaneComesBeforeItsBytes() async throws {
        let seen = await events(try terminal("sizes"))
        XCTAssertEqual(seen, [.opened, .size(TerminalSize(columns: 120, rows: 40)), .size(TerminalSize(columns: 200, rows: 50)), .bytes(Data("wide".utf8)),
                              .size(TerminalSize(columns: 90, rows: 20)), .ended(.agentEnded)], "half a size and a size of nothing are left out")
    }

    func testTheComputerSaysThatItIsAShell() async throws {
        let seen = await events(try terminal("shell"))
        XCTAssertEqual(seen.dropFirst(2), [.opened, .shell, .size(TerminalSize(columns: 80, rows: 24)), .fit(.possible), .opened, .ended(.agentEnded)])
    }

    func testThePictureOfNowIsToldWithItsCount() async throws {
        let seen = await events(try terminal("present"))
        XCTAssertEqual(seen.dropFirst(2), [.present(bytes: 120), .ended(.agentEnded)], "a word without a count is passed over")
    }

    func testTheWordsAboutHerWindowAreKnown() async throws {
        let seen = await events(try terminal("fits"))
        XCTAssertEqual(seen.filter { if case .fit = $0 { true } else { false } },
                       [.fit(.possible), .fit(.on), .fit(.off(nil)), .fit(.off(.changed)), .fit(.off(.unseen)), .fit(.off(.refused))],
                       "a word without on or off is passed over, a reason of tomorrow is a refusal")
    }

    func testTheWishForAnotherWindowIsSentWithinTheLimits() async throws {
        let terminal = try terminal("echo")
        let seen = await events(terminal) { count, _ in
            if count == 3 {
                await terminal.fit(.init(columns: 54, rows: 46))
                await terminal.fit(.init(columns: 7, rows: 900))
                await terminal.fit(nil)
            }
            if count == 6 { terminal.close() }
        }
        XCTAssertEqual(seen.suffix(3), [
            .bytes(Data(#"text {"columns":54,"rows":46,"t":"fit"}"#.utf8)),
            .bytes(Data(#"text {"columns":40,"rows":200,"t":"fit"}"#.utf8)),
            .bytes(Data(#"text {"t":"fit"}"#.utf8)),
        ])
    }

    func testALongPasteGoesInPiecesTheComputerTakes() async throws {
        let terminal = try terminal("echo")
        let paste = Data(repeating: 0x61, count: 2 * (ComputerTerminal.largest - 8) + 1), start = String(repeating: "a", count: 64)
        let seen = await events(terminal) { count, _ in
            if count == 3 { await terminal.type(paste) }
            if count == 6 { terminal.close() }
        }
        XCTAssertEqual(seen.dropFirst(3), [.bytes(Data("keys 65528 \(start)".utf8)), .bytes(Data("keys 65528 \(start)".utf8)), .bytes(Data("keys 1 a".utf8))])
    }

    func testEachEndKeepsItsReason() async throws {
        let wide = TerminalEvent.size(TerminalSize(columns: 120, rows: 40))
        let ended = await events(try terminal("ended"))
        XCTAssertEqual(ended, [.opened, wide, .bytes(Data("last line".utf8)), .ended(.agentEnded)])
        let refused = await events(try terminal("refused"))
        XCTAssertEqual(refused, [.ended(.refused(.split))])
        let dropped = await events(try terminal("drop"))
        // The last bytes before a broken line may be lost with it: a new terminal begins with the present picture.
        XCTAssertEqual(dropped.filter { $0 != .bytes(Data("half".utf8)) }, [.opened, wide, .ended(.lost)])
        let stranger = await events(try terminal("stranger"))
        XCTAssertEqual(stranger, [.ended(.revoked)])
    }

    func testATerminalLeavesADeadWayAtOnce() async throws {
        let here = Address(host: "127.0.0.1", port: 1), other = Address(host: "10.0.0.7", port: 1), (deaths, out) = AsyncStream<Address>.makeStream()
        let signer = RequestSigner(device: "phone-1", fingerprint: fp, key: PhoneKey(key))
        let terminal = try ComputerTerminal(base: base, signer: signer, agent: AgentID(pin: "echo", process: "7.1"), address: here, deaths: deaths) { nil }
        let start = ContinuousClock.now
        let seen = await events(terminal) { count, _ in
            if count == 3 { out.yield(other); out.yield(here) }
        }
        XCTAssertEqual(seen.last, .ended(.lost))
        XCTAssertLessThan(start.duration(to: .now), .seconds(5))
    }

    func testOnlyTheComputerSaysThatAPhoneIsOffItsList() async throws {
        for (listed, end) in [(false, TerminalEnd.revoked), (true, .lost), (nil, .lost)] as [(Bool?, TerminalEnd)] {
            let seen = await events(try terminal("stranger", isListed: listed))
            XCTAssertEqual(seen, [.ended(end)], "\(String(describing: listed))")
        }
    }

    func testAKeyIsAsOldAsItsPress() async throws {
        let terminal = try terminal("echo")
        let seen = await events(terminal) { count, _ in
            if count == 3 {
                await terminal.type(Data("a".utf8), at: Date() - 1)
                await terminal.type(Data("b".utf8), at: Date() - 3)
                await terminal.type(Data("c".utf8), at: Date() + 60)
            }
            if count == 6 { terminal.close() }
        }
        XCTAssertEqual(seen.dropFirst(3), [.bytes(Data("keys 1 a".utf8)), .bytes(Data("late 1 b".utf8)), .bytes(Data("keys 1 c".utf8))])
    }

    func testAnotherKeyOrAnotherComputerOpensNothing() async throws {
        let key = await events(try terminal("echo", key: P256.Signing.PrivateKey()))
        XCTAssertEqual(key, [.ended(.revoked)])
        let computer = await events(try terminal("echo", fingerprint: String(repeating: "0", count: 64)))
        XCTAssertEqual(computer, [.ended(.lost)], "the certificate is not the paired one: nothing is sent")
    }

    func testALineThatDiesQuietlyIsNoticed() async throws {
        let patience = ComputerTerminal.Patience(ping: .milliseconds(100), silence: .milliseconds(600))
        let start = ContinuousClock.now
        let seen = await events(try terminal("silent", patience: patience))
        XCTAssertEqual(seen, [.ended(.lost)])
        // The server keeps the line open for two minutes: only the rule can end it this early.
        XCTAssertLessThan(start.duration(to: .now), .seconds(10))
    }

    func testAQuietTerminalStaysOpenWhileTheComputerAnswers() async throws {
        let terminal = try terminal("echo", patience: .init(ping: .milliseconds(100), silence: .milliseconds(1500)))
        let later = Task { try await Task.sleep(for: .seconds(4)); await terminal.type(Data("x".utf8)) }
        let seen = await events(terminal) { count, _ in if count == 4 { terminal.close() } }
        later.cancel()
        XCTAssertEqual(seen.last, .bytes(Data("keys 1 x".utf8)))
    }

    func testNoTerminalWithoutACertainProcess() {
        let signer = RequestSigner(device: "phone-1", fingerprint: fp, key: PhoneKey(key))
        XCTAssertThrowsError(try ComputerTerminal(base: base, signer: signer, agent: AgentID(pin: "a", process: nil), isListed: { nil }))
    }
}

/// The examples both sides share: tests/contract/v2.
final class WireV2VectorTests: XCTestCase {
    private func vector(_ name: String) throws -> [String: Any] {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { root.deleteLastPathComponent() }
        let file = root.appendingPathComponent("tests/contract/v2/\(name).json")
        return try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any])
    }

    /// The signer of the example. It gives the text back instead of a signature: a signature is never the same twice.
    private func signer(_ example: [String: Any], text: @escaping @Sendable (String) -> Void) throws -> RequestSigner {
        let ms = try XCTUnwrap(example["now_ms"] as? Double)
        var signer = RequestSigner(device: try XCTUnwrap(example["device"] as? String), fingerprint: try XCTUnwrap(example["fingerprint"] as? String),
                                   key: PhoneKey(publicKey: Data()) { text(String(decoding: $0, as: UTF8.self)); return $0 })
        signer.now = { Date(timeIntervalSince1970: ms / 1000) }
        signer.word = { Data(0..<16) }
        return signer
    }

    private final class Box: @unchecked Sendable { var text = "" }

    func testTheSignedTextIsTheOneTheComputerBuilds() throws {
        let example = try vector("signature"), box = Box(), signer = try signer(example) { box.text = $0 }
        XCTAssertEqual(RequestSigner.base64url(Data(0..<16)), example["nonce"] as? String)
        for one in try XCTUnwrap(example["requests"] as? [[String: String]]) {
            let query = one["query"].flatMap { $0.isEmpty ? nil : "?" + $0 } ?? ""
            var request = URLRequest(url: try XCTUnwrap(URL(string: "https://10.0.0.7:8765" + (one["path"] ?? "") + query)))
            request.httpMethod = one["method"]
            request.httpBody = one["body"].map { Data($0.utf8) }
            try signer.sign(&request)
            XCTAssertEqual(box.text, one["text"])
        }
    }

    func testATerminalIsAskedForAsInTheExample() throws {
        let example = try vector("terminal"), signer = try signer(vector("signature")) { _ in }
        let agent = AgentID(pin: "4242.1797800000.0.0.0.4250", process: "4260.1797800100000000"), base = try XCTUnwrap(URL(string: "https://10.0.0.7:8765"))
        let whole = try ComputerTerminal.request(base: base, signer: signer, agent: agent, size: nil).url
        XCTAssertEqual(whole?.query, (example["request"] as? [String: String])?["query"])
        XCTAssertEqual(whole?.path, "/v2/terminal")
        let sized = try ComputerTerminal.request(base: base, signer: signer, agent: agent, size: .init(columns: 60, rows: 30)).url
        XCTAssertEqual(sized?.query, (example["with_size"] as? [String: String])?["query"])
        let shell = AgentID(pin: agent.pin, process: "4250.1797800000500000")
        XCTAssertEqual(try ComputerTerminal.request(base: base, signer: signer, agent: shell, size: nil, asShell: true).url?.query, (example["shell_again"] as? [String: String])?["query"])
        let open = try JSONDecoder().decode(ComputerTerminal.Word.self, from: JSONSerialization.data(withJSONObject: try XCTUnwrap(example["shell_open"])))
        XCTAssertEqual([open.t == "open", open.shell], [true, true])
    }

    func testLimitsAreThoseOfTheComputer() throws {
        let limits = try XCTUnwrap(vector("terminal")["limits"] as? [String: Any])
        XCTAssertEqual(ComputerTerminal.largest, limits["message_bytes"] as? Int)
        let columns = try XCTUnwrap(limits["columns"] as? [Int]), rows = try XCTUnwrap(limits["rows"] as? [Int])
        XCTAssertEqual(ComputerTerminal.taken(.init(columns: 1, rows: 1)), .init(columns: columns[0], rows: rows[0]))
        XCTAssertEqual(ComputerTerminal.taken(.init(columns: 9999, rows: 9999)), .init(columns: columns[1], rows: rows[1]))
        XCTAssertEqual(ComputerTerminal.Patience().ping, .seconds(try XCTUnwrap(limits["ping_s"] as? Int)))
        XCTAssertEqual(ComputerTerminal.Patience().silence, .seconds(try XCTUnwrap(limits["silent_s"] as? Int)))
    }

    func testKeysCarryTheirTime() throws {
        let keys = try XCTUnwrap(vector("terminal")["keys"] as? [String: Any]), at = try XCTUnwrap(keys["at_ms"] as? Double)
        let message = ComputerTerminal.messages(Data("ls\r".utf8), at: Date(timeIntervalSince1970: at / 1000))
        XCTAssertEqual(message.map { $0.map { String(format: "%02x", $0) }.joined() }, [keys["message_hex"] as? String])
    }

    func testEveryEndOfTheExampleIsKnown() throws {
        let ends = try XCTUnwrap(vector("terminal")["host_to_phone"] as? [[String: Any]]).filter { $0["t"] as? String == "end" }
        let read = try ends.map { ComputerTerminal.reason(try JSONDecoder().decode(ComputerTerminal.Word.self, from: JSONSerialization.data(withJSONObject: $0))) }
        XCTAssertEqual(read, [.agentEnded, .refused(.managed), .other("late")])
    }
}

final class RequestSignerTests: XCTestCase {
    private let key = P256.Signing.PrivateKey()

    func testTheSignatureCoversEveryPartAsItIsSent() throws {
        let fp = String(repeating: "ab", count: 32)
        var signer = RequestSigner(device: "phone-1", fingerprint: fp, key: PhoneKey(key))
        signer.now = { Date(timeIntervalSince1970: 1_800_000_000.123) }
        signer.word = { Data(repeating: 0xFF, count: 16) }
        var request = URLRequest(url: try XCTUnwrap(URL(string: "https://10.0.0.7:8765/v2/say?a=%2B1&b=%25")))
        request.httpMethod = "POST"
        request.httpBody = Data("{}".utf8)
        try signer.sign(&request)
        let text = "kovan-app-v2\n\(fp)\nPOST\n/v2/say\na=%2B1&b=%25\n1800000000123\n_____________________w\n"
            + "44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a"
        XCTAssertEqual(request.value(forHTTPHeaderField: "Kovan-Device"), "phone-1")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Kovan-Time"), "1800000000123")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Kovan-Nonce"), "_____________________w")
        var sent = try XCTUnwrap(request.value(forHTTPHeaderField: "Kovan-Signature")).replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        sent += String(repeating: "=", count: (4 - sent.count % 4) % 4)
        let signature = try P256.Signing.ECDSASignature(derRepresentation: try XCTUnwrap(Data(base64Encoded: sent)))
        XCTAssertTrue(key.publicKey.isValidSignature(signature, for: Data(text.utf8)))
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
    }

    func testNoTwoCallsAreTheSame() throws {
        let signer = RequestSigner(device: "phone-1", fingerprint: "", key: PhoneKey(key))
        var words = Set<String>()
        for _ in 0..<50 {
            var request = URLRequest(url: try XCTUnwrap(URL(string: "https://10.0.0.7/v2/agents")))
            try signer.sign(&request)
            words.insert(try XCTUnwrap(request.value(forHTTPHeaderField: "Kovan-Nonce")))
        }
        XCTAssertEqual(words.count, 50)
    }

    func testAKeyInTheSecureEnclaveSignsAndComesBack() throws {
        guard SecureEnclave.isAvailable, let made = try? PhoneKey.inSecureEnclave() else {
            throw XCTSkip("no Secure Enclave for this process")
        }
        let again = try PhoneKey.inSecureEnclave(made.stored).key
        XCTAssertEqual(again.publicKey, made.key.publicKey)
        XCTAssertEqual(again.publicKey.count, 65)
        let text = Data("x".utf8)
        let signature = try P256.Signing.ECDSASignature(derRepresentation: again.sign(text))
        XCTAssertTrue(try P256.Signing.PublicKey(x963Representation: made.key.publicKey).isValidSignature(signature, for: text))
    }
}
