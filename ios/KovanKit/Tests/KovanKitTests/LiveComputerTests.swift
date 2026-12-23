import CryptoKit
@testable import KovanKit
import XCTest

/// Contract 2 end to end: this client, a real `kovan-app serve` and a real KOVAN. Set KOVAN_APP_E2E_LINK2 to a fresh
/// pairing link (the person at the computer allows the phone) and KOVAN_APP_E2E_AGENT to the session of a pane that
/// printed READY and echoes what is typed. Skipped explicitly without them.
final class LiveComputerTests: XCTestCase {
    func testPairByKeyThenTypeIntoTheRealTerminal() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let who = env["KOVAN_APP_E2E_AGENT"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_AGENT not set: no live computer for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        XCTAssertNotNil(pairing.key, "paired by version 2")
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)

        let asked = ContinuousClock.now
        let parts = await source.readParts()
        let reach = try XCTUnwrap(parts.sessions.get().first { $0.session == who }?.panes.first?.reach)
        XCTAssertTrue(reach.canType, "\(String(describing: reach.refusal))")
        XCTAssertNoThrow(try parts.inbox.get())
        print("LIVE the agents were read in \(asked.duration(to: .now))")
        let agent = reach.agent

        let start = ContinuousClock.now
        let terminal = try await source.terminal(of: agent, size: TerminalSize(columns: 60, rows: 30))
        let limit = Task { try await Task.sleep(for: .seconds(40)); terminal.close() }
        defer { limit.cancel() }
        var screen = "", first: Duration?, times: [Duration] = [], sent = ContinuousClock.now, words = 0, seen: [TerminalEvent] = []
        for await event in terminal.events {
            guard case .bytes(let bytes) = event else {
                seen.append(event)
                continue
            }
            screen += String(decoding: bytes, as: UTF8.self)
            if first == nil, screen.contains("READY") { first = start.duration(to: .now) } else if first == nil { continue }
            if words > 0, screen.contains("ğı\(words)ş") { times.append(sent.duration(to: .now)) } else if words > 0 { continue }
            if words == 20 {
                // A key that waited too long: the computer types nothing and says so.
                await terminal.type(Data("LATE".utf8), at: Date() - 3)
                words = 99
                continue
            }
            words += 1
            screen = ""
            sent = .now
            await terminal.type(Data("ğı\(words)ş\r".utf8))
        }
        print("LIVE first picture \(first.map(String.init(describing:)) ?? "none"), key to echo median \(times.sorted()[times.count / 2]), max \(times.max()!), \(times.count) words")
        XCTAssertEqual(times.count, 20)
        XCTAssertEqual(seen.first, .opened)
        guard case .size? = seen.dropFirst().first else { return XCTFail("no size: \(seen)") }
        XCTAssertEqual(seen.last, .ended(.other("late")))
        XCTAssertFalse(screen.contains("LATE"))
    }

    /// The talk, with the room that the screen uses, and a real Claude Code in the session KOVAN_APP_E2E_CLAUDE. Its answers
    /// are "Three tests pass."; to "please ring" it asks for a command.
    @MainActor
    func testATalkWithARealClaudeCode() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let session = env["KOVAN_APP_E2E_CLAUDE"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_CLAUDE not set: no live agent for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        func her() async throws -> Pane {
            let reading = try await source.read()
            return try XCTUnwrap(reading.sessions.first { $0.session == session }?.panes.first)
        }
        let first = try await her()
        let agent = try XCTUnwrap(first.reach).agent
        let folder = FileManager.default.temporaryDirectory.appending(path: "live-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: folder) }
        let room = TalkRoom(agent: agent, source: source, memory: TalkMemory(folder: folder))
        /// As the screen does it: a reading of the agents, then a look at the talk, until the condition holds.
        func until(_ what: String, _ holds: () -> Bool) async throws {
            let end = Date() + 25
            while Date() < end {
                let pane = try await her()
                room.update(reach: pane.reach, state: pane.state)
                await room.look()
                if holds() { return }
                try await Task.sleep(for: .milliseconds(200))
            }
            XCTFail("\(what): phase \(room.phase), gate \(room.gate), fate \(String(describing: room.fate)), items \(room.items.map(\.body))")
        }
        func mine() -> [TalkItem] { room.items.filter { $0.who == .me } }

        try await until("she is ready") { room.phase == .ready && room.gate == .open }
        XCTAssertEqual(room.items, [], "nobody has spoken to her")
        let text = "Günaydın, şğüİı 🐝\nikinci satır"
        let start = ContinuousClock.now
        room.draft = text
        await room.send()
        XCTAssertEqual(room.fate, .sent)
        print("LIVE said in \(start.duration(to: .now))")
        try await until("she has answered") { room.items.contains { $0.body == .text("Three tests pass.", cut: false) } }
        print("LIVE answer on the phone after \(start.duration(to: .now))")
        XCTAssertEqual(mine().map(\.body), [.text(text, cut: false)], "once, letter by letter")
        XCTAssertNotNil(mine().first?.said)
        XCTAssertNil(room.outgoing, "the message in the talk is the end of the bubble")

        try await until("she is ready again") { room.gate == .open }
        room.draft = "please ring"
        await room.send()
        try await until("she asks") { room.gate != .open && room.doing?.steps.isEmpty == false }
        let yes = await source.say("yes", to: agent, id: UUID())
        XCTAssertEqual(yes, .notReady(.question), "words never answer a question")
        XCTAssertEqual(mine().count, 2)
    }

    /// Two real addresses of one computer: paired over the Wi-Fi, then the Wi-Fi is gone. Only the session name of a pane
    /// that printed READY and echoes is needed (KOVAN_APP_E2E_TWO_WAYS).
    func testPairedAtHomeThenFoundOverTailscale() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let session = env["KOVAN_APP_E2E_TWO_WAYS"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_TWO_WAYS not set: no live computer for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let home = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        _ = try await home.read()
        let known = await home.addresses
        XCTAssertEqual(known.map(\.kind), [.wifi, .tailscale], "\(known)")
        let tail = try XCTUnwrap(known.last)

        // The address of the Wi-Fi at home, asked from somewhere else: nobody answers there.
        let gone = Address(host: "127.0.0.2", port: tail.port)
        let outside = ComputerSource(first: gone, learned: known.filter { $0.kind == .tailscale }, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        let start = ContinuousClock.now
        let reading = try await outside.read()
        print("LIVE outside: agents after \(start.duration(to: .now))")
        let way = await outside.address
        XCTAssertEqual(way, tail)
        let agent = try XCTUnwrap(reading.sessions.first { $0.session == session }?.panes.first?.reach).agent
        let terminal = try await outside.terminal(of: agent, size: TerminalSize(columns: 60, rows: 30))
        let limit = Task { try await Task.sleep(for: .seconds(20)); terminal.close() }
        defer { limit.cancel() }
        var screen = "", typed = false
        for await event in terminal.events {
            guard case .bytes(let bytes) = event else { continue }
            screen += String(decoding: bytes, as: UTF8.self)
            if !typed, screen.contains("READY") { typed = true; await terminal.type(Data("dışarıdan\r".utf8)) }
            if screen.contains("dışarıdan") { terminal.close() }
        }
        XCTAssertTrue(screen.contains("dışarıdan"))
        print("LIVE outside: typed and seen after \(start.duration(to: .now))")
    }

    /// A question of a real Claude Code, denied from the phone. This test never allows: the first yes is a person's tap.
    @MainActor
    func testAQuestionIsDeniedFromThePhone() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let session = env["KOVAN_APP_E2E_QUESTION"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_QUESTION not set: no asking agent for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        var call: HiveCall?
        func read(until holds: (HiveCall?) -> Bool) async throws {
            let end = Date() + 40
            while Date() < end {
                call = HiveCall.next(after: call, in: try await source.read().sessions.filter { $0.session == session })
                if holds(call) { return }
                try await Task.sleep(for: .milliseconds(200))
            }
            XCTFail("the hive shows \(String(describing: call))")
        }
        try await read { $0?.question != nil }
        let question = try XCTUnwrap(call?.question), agent = try XCTUnwrap(call?.agent)
        print("LIVE question: \(question.title) | \(question.command ?? "-") | her words: \(question.detail ?? "-") | \(question.choices.map(\.role))")
        XCTAssertTrue(question.isAnswerable && question.canBeAllowed)
        XCTAssertEqual(question.open.map(\.role), [.allow, .deny])

        let answering = Answering(), no = try XCTUnwrap(question.open.first { $0.role == .deny })
        answering.show(question, of: agent)
        try await Task.sleep(for: .seconds(Answering.settling))
        let start = ContinuousClock.now
        await answering.answer(no.n, to: question.hash, from: source)
        XCTAssertEqual(answering.phase, .sent(no.n))
        print("LIVE denied in \(start.duration(to: .now))")
        try await read { $0?.question == nil }
        print("LIVE the card is gone after \(start.duration(to: .now))")
        let again = await source.answer(no.n, to: question.hash, of: agent, id: UUID())
        XCTAssertTrue([.questionChanged, .answeredThere].contains(again), "\(again)")
    }
}
