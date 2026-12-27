import CryptoKit
import ImageIO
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

        try await until("she is ready for a file") { room.gate == .open && room.limits != nil }
        await room.attach(try XCTUnwrap(Self.picture()), name: "Garden.jpg", isPhoto: true)
        await room.attach(Data("Üç satır\n".utf8), name: "notlar.txt", isPhoto: false)
        XCTAssertEqual(room.files.map(\.state), [.there, .there])
        room.draft = "Look at these"
        let withFiles = ContinuousClock.now
        await room.send()
        try await until("the files stand in the talk") { mine().count == 2 && room.outgoing == nil }
        print("LIVE two files and their words in the talk after \(withFiles.duration(to: .now))")
        XCTAssertEqual(mine().last?.body, .text("Look at these", cut: false), "the line that names the files is not hers to read")
        XCTAssertEqual(mine().last?.files.map(\.name), ["Garden.jpg", "notlar.txt"])
        XCTAssertEqual(mine().last?.files.map(\.kind), [.jpeg, .text])

        try await until("she is ready again") { room.gate == .open }
        room.draft = "please ring"
        await room.send()
        try await until("she asks") { room.gate != .open && room.doing?.steps.isEmpty == false }
        let yes = await source.say("yes", to: agent, id: UUID())
        XCTAssertEqual(yes, .notReady(.question), "words never answer a question")
        XCTAssertEqual(mine().count, 3)
    }

    /// She works for a while on "Compare the three layouts …" in the window KOVAN_APP_E2E_KEEPS. One message is left at the computer and the
    /// phone goes away; another one is taken back. Behind her work she has read the first one once and the second one never.
    @MainActor
    func testAMessageWaitsAtTheComputerWithoutThePhone() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let window = env["KOVAN_APP_E2E_KEEPS"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_KEEPS not set: no live agent for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        func her() async throws -> Pane {
            let reading = try await source.read()
            return try XCTUnwrap(reading.sessions.flatMap(\.panes).first { $0.window.hasSuffix(window) })
        }
        let folder = FileManager.default.temporaryDirectory.appending(path: "live-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: folder) }
        let first = try await her(), reach = try XCTUnwrap(first.reach)
        XCTAssertTrue(reach.keeps, "this computer keeps messages")
        func newRoom() -> TalkRoom {
            TalkRoom(agent: reach.agent, source: source, memory: TalkMemory(folder: folder)) { _ in "[Written at 14:38, before your last words]" }
        }
        func until(_ room: TalkRoom, _ what: String, _ seconds: Double = 25, _ holds: () -> Bool) async throws {
            let end = Date() + seconds
            while Date() < end {
                let pane = try await her()
                room.update(reach: pane.reach, state: pane.state)
                await room.look()
                if holds() { return }
                try await Task.sleep(for: .milliseconds(300))
            }
            XCTFail("\(what): gate \(room.gate), fate \(String(describing: room.fate)), held \(room.held.map(\.fate)), items \(room.items.map(\.body))")
        }

        var room = newRoom()
        try await until(room, "she is ready") { room.gate == .open }
        room.draft = "Compare the three layouts for small screens"
        await room.send()
        try await until(room, "she works") { room.activity != nil && room.outgoing == nil && room.held.isEmpty }
        let given = ContinuousClock.now
        room.draft = "Which tests are there?"
        await room.send()
        print("LIVE the computer has it after \(given.duration(to: .now))")
        guard case .known(.waits(.working, let until1))? = room.held.first?.fate else { return XCTFail("it does not wait there: \(String(describing: room.fate)) \(room.held)") }
        XCTAssertEqual(until1.timeIntervalSinceNow, 7_200, accuracy: 60)
        room.draft = "Never read this"
        await room.send()
        XCTAssertEqual(room.held.count, 2)
        await room.takeBack(room.held[1])
        XCTAssertEqual(room.draft, "Never read this")
        XCTAssertEqual(room.held.map(\.text), ["Which tests are there?"])
        room.save()

        // The phone is away: nobody looks, nobody asks. The computer does it alone.
        room = newRoom()
        XCTAssertEqual(room.held.map(\.fate), [.asking])
        try await Task.sleep(for: .seconds(Double(env["KOVAN_APP_E2E_AWAY"] ?? "") ?? 45))
        await room.look()
        let mine = room.items.filter { $0.who == .me }
        XCTAssertEqual(mine.map(\.body), [.text("Compare the three layouts for small screens", cut: false), .text("Which tests are there?", cut: false)], "once, and without the line")
        XCTAssertNotNil(mine.last?.written, "she had spoken since, so she was told when it was written")
        XCTAssertTrue(room.held.isEmpty, "\(room.held)")
        XCTAssertEqual(room.items.last { $0.who == .agent }?.body, .text("Four: cups, spoons, grams, and an amount that is empty.", cut: false))
        print("LIVE read \(mine.last.map { $0.at.timeIntervalSince($0.written ?? $0.at) } ?? 0) s behind the tap, by the computer's clock")
    }

    /// A message waits for one who works in the window KOVAN_APP_E2E_KEEPS, and she is closed. Nobody opens her talk any more.
    @MainActor
    func testWhatDidNotReachHerIsFound() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let window = env["KOVAN_APP_E2E_KEEPS"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_KEEPS not set: no live agent for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        func her() async throws -> Pane? { try await source.read().sessions.flatMap(\.panes).first { $0.window.hasSuffix(window) } }
        let folder = FileManager.default.temporaryDirectory.appending(path: "live-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: folder) }
        let memory = TalkMemory(folder: folder), first = try await her(), agent = try XCTUnwrap(first?.reach?.agent)
        let room = TalkRoom(agent: agent, source: source, memory: memory) { _ in "[Written at 14:38, before your last words]" }
        room.update(reach: first?.reach, state: first?.state)
        await room.look()
        room.draft = "Compare the three layouts for small screens"
        await room.send()
        for _ in 0..<60 where room.activity == nil {
            let now = try await her()
            room.update(reach: now?.reach, state: now?.state)
            await room.look()
            try await Task.sleep(for: .milliseconds(200))
        }
        room.draft = "Which tests are there?"
        await room.send()
        guard case .known(.waits)? = room.held.first?.fate else { return XCTFail("it does not wait there: \(room.held)") }
        let back = CameBack(source, memory: memory)
        await back.look(now: true)
        XCTAssertEqual(back.rows, [])

        let now = try await her(), moment = try XCTUnwrap(now?.reach?.moment)
        let closed = await source.close(agent, seen: moment, id: UUID())
        print("LIVE closed: \(closed)")
        for _ in 0..<40 where back.rows.isEmpty {
            try await Task.sleep(for: .milliseconds(500))
            await back.look(now: true)
        }
        let row = try XCTUnwrap(back.rows.first)
        XCTAssertEqual(row.text, "Which tests are there?")
        XCTAssertEqual(row.why, .ended)
        XCTAssertFalse(row.name.isEmpty)
        print("LIVE it stands in the Inbox: \(row.name)")
        let gone = await back.putAway(row)
        XCTAssertEqual(gone, .gone)
        await back.look(now: true)
        XCTAssertEqual(back.rows, [])
    }

    private static func picture() -> Data? {
        let context = CGContext(data: nil, width: 640, height: 480, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(),
                                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
        let data = NSMutableData()
        guard let image = context?.makeImage(), let target = CGImageDestinationCreateWithData(data, "public.png" as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(target, image, nil)
        return CGImageDestinationFinalize(target) ? data as Data : nil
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

    /// Two real computers, and on each a real agent that asks for the same command. The person taps No on the card of one and changes
    /// to the other in that moment. Never allows. KOVAN_APP_E2E_LINK_B is the link of the second one.
    @MainActor
    func testATapAndAChangeOfTheComputer() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let first = env["KOVAN_APP_E2E_LINK2"], let second = env["KOVAN_APP_E2E_LINK_B"], let session = env["KOVAN_APP_E2E_QUESTION"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2, KOVAN_APP_E2E_LINK_B and KOVAN_APP_E2E_QUESTION not set: no two live computers for this run")
        }
        func pair(_ link: String) async throws -> (Pairing, ComputerSource) {
            let key = PhoneKey(P256.Signing.PrivateKey())
            let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                     every: .milliseconds(200), limit: .seconds(30))
            return (pairing, ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key))
        }
        let (pairA, a) = try await pair(first), (pairB, b) = try await pair(second)
        XCTAssertNotEqual(a.computer, b.computer)
        func call(on source: ComputerSource) async throws -> HiveCall? {
            HiveCall.next(after: nil, in: try await source.read().sessions.filter { $0.session == session })
        }
        func asking(on source: ComputerSource) async throws -> (Question, AgentID) {
            for _ in 0..<150 {
                if let call = try await call(on: source), let question = call.question, let agent = call.agent { return (question, agent) }
                try await Task.sleep(for: .milliseconds(200))
            }
            throw KovanError.badReply("nobody asks")
        }
        let (askedA, herA) = try await asking(on: a), (askedB, herB) = try await asking(on: b)
        // b is open. Of a the phone knows a number.
        let others = OtherComputers { $0.computer == pairA.computer ? a : b }
        await others.look(at: [pairA])
        XCTAssertEqual(others.glances, [pairA.computer: .answers(waiting: 1)])

        // a is open, and the thumb is on its card.
        let answering = Answering(), no = try XCTUnwrap(askedA.open.first { $0.role == .deny })
        answering.show(askedA, of: herA)
        try await Task.sleep(for: .seconds(Answering.settling))
        let start = ContinuousClock.now
        let tap = Task { await answering.answer(no.n, to: askedA.hash, from: a) }
        for _ in 0..<500 where answering.phase == .ready { try await Task.sleep(for: .milliseconds(1)) }
        XCTAssertEqual(answering.phase, .sending(no.n))
        answering.show(nil, of: nil)
        answering.show(askedB, of: herB)
        _ = await tap.value
        print("LIVE the answer came \(start.duration(to: .now)) after the tap, and b was open")
        XCTAssertEqual(answering.phase, .ready, "its word does not land on the card of b")
        XCTAssertEqual(answering.question?.hash, askedB.hash)

        for _ in 0..<50 where try await call(on: a)?.question != nil { try await Task.sleep(for: .milliseconds(200)) }
        let left = try await call(on: a)?.question, stands = try await call(on: b)?.question
        XCTAssertNil(left, "it went to a")
        XCTAssertEqual(stands?.hash, askedB.hash, "and b still asks")
        let foreign = await b.answer(no.n, to: askedA.hash, of: herA, id: UUID())
        XCTAssertNotEqual(foreign, .sent, "\(foreign)")
        await others.look(at: [pairB])
        XCTAssertEqual(others.glances, [pairB.computer: .answers(waiting: 1)], "now a is open, and b waits")
    }

    /// The whole way to a second computer without a QR code: a real host asks another real host over a real SSH, and the phone pairs
    /// there with a key of its own. Set KOVAN_APP_E2E_BRINGS to the name that the first one gives the second.
    @MainActor
    func testOneComputerBringsThePhoneToAnother() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let name = env["KOVAN_APP_E2E_BRINGS"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_BRINGS not set: no two live computers for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey()), second = PhoneKey(P256.Signing.PrivateKey())
        let first = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                               every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: first.firstAddress, fingerprint: first.fp, device: first.deviceID, key: key)
        let names = try await source.machines()
        XCTAssertEqual(names, [name])
        var kept: [Pairing] = [first]
        let room = IntroductionRoom(source, hands: .init(
            owner: { .isThere }, arrival: { offer in kept.contains { $0.computer == offer.fp } ? .known : .new },
            pair: { try await KovanClient.pair(offer: $0, deviceName: "My iPhone", key: (second, Data("test".utf8)), limit: .seconds(30), networkWait: .seconds(12), goesBack: false) },
            save: { kept.append($0); return true }))
        let start = ContinuousClock.now
        await room.begin(name)
        guard case .done(let there) = room.phase else { return XCTFail("\(room.phase)") }
        print("LIVE brought there in \(start.duration(to: .now)): \(there.name) \(Fingerprint.beginning(there.computer))")
        XCTAssertNotEqual(there.computer, first.computer)
        _ = try await ComputerSource(first: there.firstAddress, fingerprint: there.fp, device: there.deviceID, key: second).read()
        _ = try await source.read()
        await room.begin(name)
        XCTAssertEqual(room.phase, .failed(.known), "a second wish uses no second code")
        XCTAssertEqual(kept.count, 2)
        await room.begin("nobody")
        XCTAssertEqual(room.phase, .failed(.not(.noName)))
    }

    /// The two lists of the owner, read by a real host from real files. KOVAN_APP_E2E_BOARD is the state folder of that host: this
    /// test writes there what the owner's own program would write.
    @MainActor
    func testTheListsOfTheOwner() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let state = env["KOVAN_APP_E2E_BOARD"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_BOARD not set: no live computer for this run")
        }
        let folder = URL(fileURLWithPath: state), key = PhoneKey(P256.Signing.PrivateKey())
        func write(_ name: String, _ lines: [[String: Any]], mode: Int = 0o600) throws {
            var data = Data()
            for line in lines { data += try JSONSerialization.data(withJSONObject: line, options: .sortedKeys) + Data("\n".utf8) }
            let file = folder.appendingPathComponent(name)
            try data.write(to: file, options: .atomic)
            try FileManager.default.setAttributes([.posixPermissions: mode], ofItemAtPath: file.path)
        }
        func name(_ phones: [String]) throws {
            try write("boards.json", [["name": "Garden", "tasks": folder.path + "/tasks", "messages": folder.path + "/messages", "phones": phones]])
        }
        func task(_ id: Int, _ state: String) -> [String: Any] {
            ["id": "\(id)", "title": "Task \(id)", "state": state, "owner": "ada", "checker": NSNull(), "changed_ms": 1_797_801_000_000 + id]
        }
        func message(_ id: Int) -> [String: Any] {
            ["id": "m\(id)", "from": "ada", "to": "ben", "text": "Text \(id)", "sent_ms": 1_797_801_000_000 + id, "answers": id > 0 ? "m\(id - 1)" : NSNull(), "checked": id % 2 == 0, "reaches": NSNull()]
        }
        let pair = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)), every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pair.firstAddress, fingerprint: pair.fp, device: pair.deviceID, key: key), room = BoardRoom(source)
        await room.refresh()
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.none, .none], "nothing is named yet")

        let head: [String: Any] = ["count": 3, "written_ms": 1_797_801_000_500]
        try write("tasks", [head, task(1, "done"), task(2, "working"), task(3, "waiting")])
        try write("messages", (0..<70).map(message))
        try name(["somebody else"])
        await room.refresh()
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.none, .none], "it is named for another phone")
        try name([pair.deviceID])
        await room.refresh()
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.live, .live])
        XCTAssertEqual(room.board?.groups.map(\.state), [.working, .waiting, .done])
        XCTAssertEqual([room.messages.first?.id, room.messages.last?.id], ["m40", "m69"])
        XCTAssertEqual(room.messages.last.flatMap(room.answered)?.id, "m68")
        await room.readEarlier()
        await room.readEarlier()
        XCTAssertEqual(room.messages.map(\.id), (0..<70).map { "m\($0)" })
        XCTAssertFalse(room.hasEarlier)

        try write("messages", (0..<330).map(message))
        await room.refresh()
        XCTAssertEqual(room.messages.count, 330, "more than one answer holds")
        try write("tasks", [head, task(1, "done")])   // half a list
        await room.refresh()
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.live, .live])
        XCTAssertEqual(room.board?.rows.count, 3, "what is shown stays")
        try write("tasks", [head, task(1, "done"), task(2, "working"), task(3, "waiting")], mode: 0o666)
        try write("messages", [message(500)])
        await room.refresh()
        XCTAssertEqual(room.boardPhase, .unreadable, "others can write it")
        XCTAssertEqual(room.messages.map(\.id), ["m500"])
        XCTAssertTrue(room.hasGap, "the list was begun anew")
        try name([])
        await room.refresh()
        XCTAssertEqual([room.boardPhase, room.feedPhase], [.none, .none])
        XCTAssertEqual(room.messages, [])
    }

    /// The changes in the folder of a real agent, read by a real host from a real git. KOVAN_APP_E2E_FOLDER is that folder, with the
    /// files that the script beside this run has made; the test itself changes one while the page is open.
    @MainActor
    func testTheChangesInHerFolder() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let session = env["KOVAN_APP_E2E_CLAUDE"], let folder = env["KOVAN_APP_E2E_FOLDER"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2, KOVAN_APP_E2E_CLAUDE and KOVAN_APP_E2E_FOLDER not set: no live computer for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        let reading = try await source.read()
        let her = try XCTUnwrap(reading.sessions.first { $0.session == session }?.panes.first?.reach?.agent)
        let room = ChangesRoom(source, agent: her)
        let start = ContinuousClock.now
        await room.read()
        guard case .there(let list) = room.list else { return XCTFail("\(room.list)") }
        print("LIVE the list came in \(start.duration(to: .now)): \(list.folder) \(list.branch ?? "-") \(list.base?.title ?? "-") \(list.files.map { "\($0.state) \($0.name)" })")
        func file(_ name: String) throws -> ChangedFile { try XCTUnwrap(list.files.first { $0.name == name }, name) }
        XCTAssertEqual(list.base?.title, "The first bee flies")
        XCTAssertEqual(try [file("bee.py").state, file("çiçek.md").state, file("gone.txt").state, file("hive.py").state], [.changed, .new, .deleted, .renamed])
        XCTAssertEqual(try file("hive.py").was, "box.py")
        XCTAssertEqual(try [file(".env").isSecret, file("picture.bin").isBinary], [true, true])

        await room.open(try file("bee.py"))
        guard case .there(let change) = room.file else { return XCTFail("\(room.file)") }
        XCTAssertFalse(room.isNewer)
        let lines = change.pieces.flatMap { $0 }
        XCTAssertEqual(lines.filter { $0.mark == .added }.map(\.text), ["    bee.wings = 2", "    return bee.up()"])
        XCTAssertEqual(lines.filter { $0.mark == .gone }.map(\.text), ["    return bee"])
        XCTAssertEqual([change.file.added, change.file.removed], [2, 1])

        // Somebody goes on working while the person reads the list.
        let place = URL(fileURLWithPath: folder).appendingPathComponent("bee.py")
        try (String(contentsOf: place, encoding: .utf8) + "# landed\n").write(to: place, atomically: true, encoding: .utf8)
        await room.open(try file("bee.py"))
        XCTAssertTrue(room.isNewer)
        guard case .there(let now) = room.file, case .there(let anew) = room.list else { return XCTFail("\(room.file) \(room.list)") }
        XCTAssertEqual(now.pieces.flatMap { $0 }.last { $0.mark == .added }?.text, "# landed")
        XCTAssertEqual(anew.files.first { $0.name == "bee.py" }?.added, 3)
        // What the page never asks for the host does not hand over either.
        do {
            let secret = try await source.change(try file(".env").id, of: her)
            XCTAssertTrue(secret.pieces.isEmpty, "no line of it")
        } catch { XCTAssertNotNil(error as? ChangesError) }
    }

    /// Two real agents ask for the same command at the same moment. A no to one is a no to her alone. Never allows.
    @MainActor
    func testTwoQuestionsAtOnceAreTwoQuestions() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let names = env["KOVAN_APP_E2E_QUESTIONS"]?.split(separator: ",").map(String.init), names.count == 2 else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_QUESTIONS not set: no two asking agents for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        let answering = Answering()
        var call: HiveCall?
        func read(until holds: (HiveCall?) -> Bool) async throws {
            let end = Date() + 40
            while Date() < end {
                call = HiveCall.next(after: call, in: try await source.read().sessions.filter { names.contains($0.session) })
                answering.show(call?.question, of: call?.agent)
                if holds(call) { return }
                try await Task.sleep(for: .milliseconds(200))
            }
            XCTFail("the hive shows \(String(describing: call))")
        }
        func deny() async throws -> HiveCall {
            let one = try XCTUnwrap(call), question = try XCTUnwrap(one.question)
            let no = try XCTUnwrap(question.open.first { $0.role == .deny })
            try await Task.sleep(for: .seconds(Answering.settling))
            await answering.answer(no.n, to: question.hash, from: source)
            XCTAssertEqual(answering.phase, .sent(no.n))
            print("LIVE no to \(one.session): \(question.command ?? "-"), others that wait: \(one.others)")
            return one
        }
        try await read { $0?.question != nil && $0?.others == 1 }
        let first = try await deny()
        try await read { $0?.session != first.session }
        let second = try XCTUnwrap(call)
        // The end of a double tap: the second card has just come by itself, and this finger was meant for the first.
        let hers = try XCTUnwrap(second.question), no = try XCTUnwrap(hers.open.first { $0.role == .deny })
        let took = await answering.answer(no.n, to: hers.hash, from: source)
        XCTAssertFalse(took)
        print("LIVE the end of a double tap on the second card counts: \(took)")
        XCTAssertEqual(second.others, 0)
        XCTAssertNotEqual(second.agent, first.agent)
        XCTAssertEqual(second.question?.command, first.question?.command)
        XCTAssertEqual(answering.phase, .ready, "the no to the first one says nothing about the second one")
        print("LIVE the second one still waits; the same hash: \(second.question?.hash == first.question?.hash)")
        try await Task.sleep(for: .seconds(3))
        try await read { $0?.session == second.session && $0?.question == second.question }
        _ = try await deny()
        try await read { $0 == nil || $0?.question == nil }
    }

    /// The work of a real Claude Code, stopped from the phone; then she takes a message as before.
    @MainActor
    func testHerWorkIsStoppedFromThePhone() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let session = env["KOVAN_APP_E2E_STOP"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_STOP not set: no agent at work for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        func pane(until holds: (Pane) -> Bool) async throws -> Pane {
            let end = Date() + 40
            var last: Pane?
            while Date() < end {
                last = try await source.read().sessions.first { $0.session == session }?.panes.first { $0.reach != nil }
                if let last, holds(last) { return last }
                try await Task.sleep(for: .milliseconds(200))
            }
            throw KovanError.badReply("she is \(String(describing: last?.state)), turn \(last?.reach?.turn ?? "-")")
        }
        let works = try await pane { $0.reach?.turn != nil }
        let agent = try XCTUnwrap(works.reach?.agent), turn = try XCTUnwrap(works.reach?.turn)
        let stopping = Stopping()
        stopping.show(turn)
        let early = await stopping.stop(agent, from: source)
        XCTAssertFalse(early, "a finger on its way")
        try await Task.sleep(for: .seconds(Stopping.settling))
        let start = ContinuousClock.now
        await stopping.stop(agent, from: source)
        XCTAssertEqual(stopping.phase, .stopped)
        print("LIVE stopped in \(start.duration(to: .now))")
        let rests = try await pane { $0.reach?.turn == nil }
        print("LIVE her state after \(start.duration(to: .now)): \(rests.state)")
        let again = await source.stop(turn, of: agent, id: UUID())
        XCTAssertEqual(again, .over, "the turn is over, no second key")
        let said = await source.say("hello again", to: agent, id: UUID())
        print("LIVE a message after it: \(said)")
        XCTAssertTrue([.sent, .notReady(.draft)].contains(said), "\(said)")
    }

    /// A new Claude Code and her end, with the two rooms that the pages use. KOVAN_APP_E2E_NEW is the name of a folder that the
    /// computer lists, and in the session KOVAN_APP_E2E_CLAUDE somebody else works on.
    @MainActor
    func testANewAgentIsStartedAndClosedFromThePhone() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let folder = env["KOVAN_APP_E2E_NEW"], let other = env["KOVAN_APP_E2E_CLAUDE"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2, KOVAN_APP_E2E_NEW and KOVAN_APP_E2E_CLAUDE not set: no live computer for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        func panes() async throws -> [Pane] { try await source.read().sessions.flatMap(\.panes) }
        func others() async throws -> AgentReach {
            let reading = try await source.read()
            return try XCTUnwrap(reading.sessions.first { $0.session == other }?.panes.first?.reach)
        }
        let before = try await others()

        let beginning = Beginning(source, drafts: Beginnings(in: nil))
        await beginning.look(last: nil)
        beginning.choose(try XCTUnwrap(beginning.projects.first { $0.name == folder }, "\(beginning.projects.map(\.name))").id)
        print("LIVE she asks there: \(String(describing: beginning.target?.asks))")
        var start = ContinuousClock.now
        await beginning.start()
        if beginning.phase == .warns { await beginning.start() }
        guard case .began(let named) = beginning.phase else { return XCTFail("\(beginning.phase)") }
        let agent = try XCTUnwrap(named, "the computer names her").id
        print("LIVE started and named in \(start.duration(to: .now))")
        var her: Pane?
        while start.duration(to: .now) < .seconds(20), her == nil {
            her = try await panes().first { $0.reach?.agent == agent }
            if her == nil { try await Task.sleep(for: .milliseconds(200)) }
        }
        let reach = try XCTUnwrap(her?.reach)
        XCTAssertTrue(reach.closes)
        XCTAssertNil(reach.turn)
        // Until she has drawn her field nobody can tell what stands in it, and she stays.
        try await Task.sleep(for: .seconds(6))

        let another = await source.close(agent, seen: "0123456789abcdef", id: UUID())
        XCTAssertEqual(another, .movedOn, "she does not stand so now")
        let there = try await panes().contains { $0.reach?.agent == agent }
        XCTAssertTrue(there)

        let ending = Ending()
        let now = try await panes().first { $0.reach?.agent == agent }?.reach?.moment
        ending.ask(try XCTUnwrap(now))
        let early = await ending.end(agent, from: source)
        XCTAssertFalse(early, "a finger on its way")
        try await Task.sleep(for: .seconds(Ending.settling))
        start = .now
        await ending.end(agent, from: source)
        XCTAssertEqual(ending.phase, .over)
        print("LIVE closed in \(start.duration(to: .now))")
        let left = try await panes().contains { $0.reach?.agent == agent }
        XCTAssertFalse(left)
        let again = await source.close(agent, seen: "0123456789abcdef", id: UUID())
        XCTAssertTrue([.ended, .changed].contains(again), "\(again)")
        let after = try await others()
        XCTAssertEqual(after.agent, before.agent, "the other one in the same folder works on")
    }

    /// A task from the phone to a real agent and back, with the room that the page uses. KOVAN_APP_E2E_PROJECT is the name of
    /// a folder that the computer lists; whoever works there answers any sentence.
    @MainActor
    func testATaskGoesToARealAgentAndComesBackFinished() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let name = env["KOVAN_APP_E2E_PROJECT"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_PROJECT not set: no live computer for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let room = TaskRoom(ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key))
        await room.refresh()
        XCTAssertEqual(room.phase, .live)
        let project = try XCTUnwrap(room.projects.first { $0.name == name }, "\(room.projects.map(\.name))")
        // A photo and a text go along where the computer takes them. KOVAN_APP_E2E_WORD stands in the text.
        await room.askForFiles()
        if room.takesFiles {
            await room.attach(try ContractTwoVectorTests.photoWithAPlace("public.heic"), name: "Photo.jpg", isPhoto: true)
            await room.attach(Data("The word is \(env["KOVAN_APP_E2E_WORD"] ?? "none").\n".utf8), name: "word.txt", isPhoto: false)
            XCTAssertEqual(room.files.map(\.state), [.there, .there])
        }
        print("LIVE files with the task: \(room.files.map(\.name))")
        let start = ContinuousClock.now
        let isGiven = await room.give("Say in one short sentence that the test has passed. \(UUID())", in: project.id)
        XCTAssertTrue(isGiven, "\(room.giving)")
        let id = try XCTUnwrap(room.tasks.first?.id)
        var ways: [HiveTask.State] = []
        while start.duration(to: .now) < .seconds(90), ways.last != .done, ways.last != .unknown {
            await room.refresh()
            if let state = room.tasks.first(where: { $0.id == id })?.state, state != ways.last { ways.append(state) }
            try await Task.sleep(for: .milliseconds(300))
        }
        print("LIVE the task went \(ways.map(\.rawValue)) in \(start.duration(to: .now))")
        let task = try XCTUnwrap(room.tasks.first { $0.id == id })
        XCTAssertEqual(task.files.map(\.name), room.takesFiles ? ["Photo.jpg", "word.txt"] : [])
        // KOVAN_APP_E2E_GONE: whoever runs this takes the files out of the folder at the computer while the task waits.
        if env["KOVAN_APP_E2E_GONE"] == "1" {
            XCTAssertEqual([task.state == .unknown, task.why == .noFile, task.result == nil], [true, true, true], "\(task)")
            let trouble = await room.remove(task)
            return XCTAssertNil(trouble)
        }
        XCTAssertEqual(task.state, .done, "\(String(describing: task.why))")
        XCTAssertNotNil(task.agent?.process)
        XCTAssertFalse((task.result ?? "").isEmpty, "her answer comes with it")
        let trouble = await room.remove(task)
        XCTAssertNil(trouble)
        XCTAssertNil(room.tasks.first { $0.id == id })
    }

    /// The search on both sides, with a real Claude Code in the session KOVAN_APP_E2E_SEARCH that nobody has spoken to.
    /// KOVAN_APP_E2E_WHOLE_SCREEN=1 when she draws on the alternate screen and so keeps no older lines.
    @MainActor
    func testASearchInHerTalkAndInHerTerminal() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let session = env["KOVAN_APP_E2E_SEARCH"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_SEARCH not set: no live agent for this run")
        }
        let isWhole = env["KOVAN_APP_E2E_WHOLE_SCREEN"] == "1"
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        let reading = try await source.read()
        let agent = try XCTUnwrap(reading.sessions.first { $0.session == session }?.panes.first?.reach).agent
        for n in 0..<18 {   // more than one page of the talk
            let id = UUID(), end = Date() + 20
            var result = SayResult.noAnswer
            while Date() < end {
                result = await source.say("Işık \(n)\nikinci satır", to: agent, id: id)
                if result == .sent { break }
                try await Task.sleep(for: .milliseconds(200))
            }
            XCTAssertEqual(result, .sent)
        }
        try await Task.sleep(for: .seconds(1))

        var page = try await source.talk(with: agent, .latest)
        var items = page.items
        XCTAssertTrue(page.more, "one page is not all")
        while page.more, let first = items.first {
            page = try await source.talk(with: agent, .older(before: first.id))
            items = page.items + items
        }
        let talk = OldLines(talk: items, more: page.more) { $0.who == .me ? "me" : "she" }
        XCTAssertEqual(talk.places(of: "isik").flatMap(\.found).count, 18)
        XCTAssertEqual(talk.places(of: "ışık 17").flatMap(\.found).count, 1)

        let start = ContinuousClock.now
        let answer = try await source.oldLines(of: agent)
        let old = try XCTUnwrap(answer)
        print("LIVE \(old.lines.count) lines of the terminal in \(start.duration(to: .now)), whole screen \(old.isWholeScreen), light found \(old.places(of: "isik").flatMap(\.found).count)")
        XCTAssertEqual(old.isWholeScreen, isWhole)
        XCTAssertFalse(old.places(of: "ışık 17").isEmpty, "the last one is on the screen")
        XCTAssertEqual(old.places(of: "ışık 0").isEmpty, isWhole, "the first one has scrolled away")
    }

    /// Alerts against the real host, with a stand-in for Apple: whoever runs this writes each message that arrives there as one
    /// line into the file KOVAN_APP_E2E_APPLE, and lets an agent ask for a command as soon as the trial has come.
    @MainActor
    func testAnAlertIsSealedCarriedOpenedAndAnswered() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let apple = env["KOVAN_APP_E2E_APPLE"], let app = env["KOVAN_APP_E2E_APP"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2, KOVAN_APP_E2E_APPLE and KOVAN_APP_E2E_APP not set: no live computer for this run")
        }
        final class Phone: AlertPhone {
            func mayShow(asks: Bool) async -> Bool { true }
            func address() async -> Data? { Data(repeating: 0xAB, count: 32) }
            func giveBack() {}
        }
        final class Keys: AlertKeys, @unchecked Sendable {
            var one: AlertKey?
            func key(of computer: String) -> AlertKey? { one }
            func save(_ key: AlertKey, of computer: String) -> Bool { one = key; return true }
            func remove(of computer: String) { one = nil }
            var computers: [String] { one == nil ? [] : ["one"] }
        }
        let key = PhoneKey(P256.Signing.PrivateKey()), keys = Keys()
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        let other = AlertSwitch(source, phone: Phone(), keys: Keys(), computer: pairing.fp, app: "org.example.other")
        await other.turnOn()
        XCTAssertEqual(other.phase, .unavailable(.otherApp))
        let alerts = AlertSwitch(source, phone: Phone(), keys: keys, computer: pairing.fp, app: app)
        XCTAssertFalse(alerts.isOffered)
        await alerts.look()
        XCTAssertTrue(alerts.isOffered)
        await alerts.turnOn()
        XCTAssertEqual(alerts.phase, .on)
        let mine = try XCTUnwrap(keys.one)

        /// The n-th message, as the phone would get it from Apple.
        func arrives(_ n: Int) async throws -> HiveAlert {
            for _ in 0..<150 {
                let lines = ((try? String(contentsOfFile: apple, encoding: .utf8)) ?? "").split(separator: "\n")
                if lines.count > n {
                    let message = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(lines[n].utf8)) as? [String: Any])
                    XCTAssertFalse(lines[n].contains("swift test"), "Apple could read it")
                    return try XCTUnwrap(HiveAlert.open(message["kovan"], with: mine), "it does not open")
                }
                try await Task.sleep(for: .milliseconds(200))
            }
            throw KovanError.unreachable("message \(n) did not come")
        }
        let trial = await alerts.trial()
        XCTAssertEqual(trial, .sent)
        let hello = try await arrives(0)
        XCTAssertEqual(hello.kind, .hello)
        let start = ContinuousClock.now
        let asked = try await arrives(1)
        guard case .question(let question) = asked.kind, let allow = asked.buttons.allow, let agent = asked.agent else { return XCTFail("\(asked)") }
        XCTAssertEqual(question.command, "swift test")
        // Nothing but the alert is known here, as on a lock screen.
        let answer = await source.answer(allow, to: question.hash, of: agent, id: UUID())
        XCTAssertEqual(answer, .sent)
        let over = try await arrives(2)
        XCTAssertEqual([over.kind == .over, over.agent == agent], [true, true])
        print("LIVE \(asked.name) asked, was answered out of the alert, and it was over after \(start.duration(to: .now))")
        let isOff = await alerts.turnOff()
        XCTAssertTrue(isOff)
        let late = await alerts.trial()
        XCTAssertEqual(late, .notReady(.off))
    }

    /// Two real computers, one without a key: its alerts go by way of the other. KOVAN_APP_E2E_LINK2 is the one without, KOVAN_APP_E2E_LINK_KEY
    /// the one with it; the file and the agent are as above.
    @MainActor
    func testAlertsGoByWayOfAnotherRealComputer() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let linkOfTheOther = env["KOVAN_APP_E2E_LINK_KEY"], let apple = env["KOVAN_APP_E2E_APPLE"],
              let app = env["KOVAN_APP_E2E_APP"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2, _LINK_KEY, _APPLE and _APP not set: no live computers for this run")
        }
        final class Phone: AlertPhone {
            func mayShow(asks: Bool) async -> Bool { true }
            func address() async -> Data? { Data(repeating: 0xAB, count: 32) }
            func giveBack() {}
        }
        final class Keys: AlertKeys, @unchecked Sendable {
            var one: AlertKey?
            func key(of computer: String) -> AlertKey? { one }
            func save(_ key: AlertKey, of computer: String) -> Bool { one = key; return true }
            func remove(of computer: String) { one = nil }
            var computers: [String] { one == nil ? [] : ["one"] }
        }
        func paired(_ link: String) async throws -> (Pairing, ComputerSource) {
            let key = PhoneKey(P256.Signing.PrivateKey())
            let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                     every: .milliseconds(200), limit: .seconds(30))
            return (pairing, ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key))
        }
        let (here, source) = try await paired(link), (there, other) = try await paired(linkOfTheOther)
        let keys = Keys()
        func start() async -> AlertSwitch {
            let one = AlertSwitch(source, phone: Phone(), keys: keys, computer: here.fp, app: app)
            one.others = { [OtherSender(computer: there.fp, name: "studio", addresses: [there.firstAddress], source: other)] }
            one.name = { "garden-pc" }
            await one.look()
            await one.open()
            return one
        }
        let alerts = await start()
        XCTAssertEqual([alerts.isOffered, alerts.canCome, alerts.isWanted, alerts.helper == "studio"], [true, true, false, true])
        await alerts.turnOn()
        XCTAssertEqual(alerts.phase, .on)
        let mine = try XCTUnwrap(keys.one)

        func arrives(_ n: Int) async throws -> HiveAlert {
            for _ in 0..<150 {
                let lines = ((try? String(contentsOfFile: apple, encoding: .utf8)) ?? "").split(separator: "\n")
                if lines.count > n {
                    let message = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(lines[n].utf8)) as? [String: Any])
                    return try XCTUnwrap(HiveAlert.open(message["kovan"], with: mine), "it does not open")
                }
                try await Task.sleep(for: .milliseconds(200))
            }
            throw KovanError.unreachable("message \(n) did not come")
        }
        let trial = await alerts.trial()
        XCTAssertEqual(trial, .sent)
        let hello = try await arrives(0), asked = try await arrives(1)
        XCTAssertEqual(hello.kind, .hello)
        guard case .question(let question) = asked.kind, let allow = asked.buttons.allow, let agent = asked.agent else { return XCTFail("\(asked)") }
        // The answer goes to the computer that asks, and not to the one that has sent it on.
        let answer = await source.answer(allow, to: question.hash, of: agent, id: UUID())
        XCTAssertEqual(answer, .sent)
        let over = try await arrives(2)
        XCTAssertEqual(over.kind, .over)

        let all = await other.passesFor(), rows = try XCTUnwrap(all), row = try XCTUnwrap(rows.first)
        XCTAssertEqual([rows.count == 1, row.name == "garden-pc", row.isMine, row.usedAt != nil], [true, true, true, true])
        let hasEnded = await other.endPassing(row.id)
        XCTAssertTrue(hasEnded)
        let next = await start()
        XCTAssertEqual(next.phase, .unavailable(.noSlip), "a no of a person does not come back by itself")
        await next.turnOff()
        await next.turnOn()
        XCTAssertEqual(next.phase, .on)
        let isOff = await next.turnOff(), left = await other.passesFor()
        XCTAssertEqual([isOff, left?.isEmpty == true], [true, true])
        print("LIVE by way of another computer: hello, question, answer, over; ended by hand, and begun anew")
    }

    /// Both ends of the check: a real computer says how it is, and after its end only the phone has a word.
    func testTheConnectionCheckAgainstARealComputer() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let stop = env["KOVAN_APP_E2E_STOP"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_STOP not set: no live computer for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        let start = ContinuousClock.now, first = await source.checkConnection(), report = try XCTUnwrap(first)
        print("LIVE check in \(start.duration(to: .now)): \(report.ways.map { ($0.answers, $0.isUsed) }) \(report.word) -> \(report.troubles)")
        XCTAssertEqual(report.ways.first.map { [$0.answers, $0.isUsed] }, [true, true])
        XCTAssertEqual(report.state(of: .kovan), .ok)
        XCTAssertFalse(report.troubles.contains(.failed))
        FileManager.default.createFile(atPath: stop, contents: nil) // whoever watches this file ends the computer
        let gone = ContinuousClock.now
        var last = try XCTUnwrap(first)
        while last.word != .silent, gone.duration(to: .now) < .seconds(30) {
            try await Task.sleep(for: .milliseconds(200))
            let next = await source.checkConnection()
            last = try XCTUnwrap(next)
        }
        print("LIVE after its end: \(last.word), \(last.ways.map(\.answers))")
        XCTAssertEqual(last.troubles, [.silent])
        XCTAssertEqual(last.ways.map(\.isUsed).contains(true), false)
    }

    /// Her commands from a real Claude Code, and one of them sent as a person sends it. Whoever runs this puts the command
    /// "say-it" into the folder in which she works, and "mine" into the owner's.
    @MainActor
    func testHerCommandsComeFromTheRealComputerAndOneIsSent() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let link = env["KOVAN_APP_E2E_LINK2"], let who = env["KOVAN_APP_E2E_COMMANDS"] else {
            throw XCTSkip("KOVAN_APP_E2E_LINK2 and KOVAN_APP_E2E_COMMANDS not set: no live computer for this run")
        }
        let key = PhoneKey(P256.Signing.PrivateKey())
        let pairing = try await KovanClient.pair(offer: PairingOffer.parse(link), deviceName: "My iPhone", key: (key, Data("test".utf8)),
                                                 every: .milliseconds(200), limit: .seconds(30))
        let source = ComputerSource(first: pairing.firstAddress, fingerprint: pairing.fp, device: pairing.deviceID, key: key)
        let sessions = try await source.readParts().sessions.get()
        let agent = try XCTUnwrap(sessions.first { $0.session == who }?.panes.first?.reach?.agent)
        let answer = try await source.commands(of: agent), all = try XCTUnwrap(answer)
        let its = try XCTUnwrap(HerCommands.beginning(with: "/say", in: all).first), mine = try XCTUnwrap(all.first { $0.name == "mine" })
        XCTAssertEqual([its.origin, mine.origin], [.project, .owner])
        XCTAssertEqual([its.about, its.hint], ["Says one thing.", "[thing]"])
        let said = await source.say(its.draft + "green", to: agent, id: UUID())
        XCTAssertEqual(said, .sent)
        print("LIVE \(all.count) commands, sent \(its.draft)green")
    }
}
