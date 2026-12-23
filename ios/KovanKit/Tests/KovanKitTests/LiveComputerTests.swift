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
}
