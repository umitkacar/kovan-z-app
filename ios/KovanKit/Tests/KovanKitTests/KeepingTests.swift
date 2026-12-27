@testable import KovanKit
import XCTest

/// A computer that keeps messages by the rules of the contract: each id once, in their order, nothing behind an uncertain one.
private actor Desk: AgentSource {
    struct Row { let id: UUID, text: String; var fate: KeptFate }
    private(set) var rows: [Row] = []
    private(set) var typed: [String] = []
    private(set) var keeps: [Keep] = []
    private(set) var asked = 0, listed = 0, plain = 0
    private var given: [UUID: KeptFate] = [:]
    private var items: [TalkItem] = []
    nonisolated let device: String
    init(as device: String = "phone-1") { self.device = device }
    private(set) var dropped: Set<UUID> = []
    private var losesDrops = 0
    func loseDrop() { losesDrops = 1 }
    private var saysUnknown = false, unknown: Set<UUID> = []
    private(set) var dropCalls = 0
    func sayUnknown() { saysUnknown = true }
    private var holdsDrops = false
    func holdDrops(_ on: Bool) { holdsDrops = on }
    private var isHeld = false
    func hold(_ on: Bool) { isHeld = on }
    private var refusesNow = false
    func refuseNow(_ on: Bool) { refusesNow = on }
    private var isFree = false, isOld = false, isSilent = false, losesAnswers = 0, namesSent = true, refusal: SayResult?
    let until = Date(timeIntervalSince1970: (Date.now.timeIntervalSince1970 + 7_200).rounded())

    func free(_ now: Bool) { isFree = now }
    func beOld() { isOld = true }
    func silent(_ now: Bool) { isSilent = now }
    /// Whether each message had an end, and whether it was one for this moment.
    private(set) var timed: [Bool] = [], asNow: [Bool] = []
    func lose(_ count: Int) { losesAnswers = count }
    func nameNothingSent() { namesSent = false }
    func refuse(_ result: SayResult?) { refusal = result }
    func add(_ text: String, at ms: Int64, who: TalkItem.Who = .agent, said: UUID? = nil) {
        items.append(TalkItem(id: "i\(items.count)", at: Date(timeIntervalSince1970: Double(ms) / 1000), who: who, body: .text(text, cut: false), said: said))
    }
    /// What the host does while no phone looks.
    func become(_ fate: KeptFate, _ id: UUID) {
        guard let place = rows.firstIndex(where: { $0.id == id }) else { return }
        if fate == .sent {
            typed.append(rows[place].text)
            given[id] = .sent
            rows.remove(at: place)
        } else { rows[place].fate = fate }
    }
    func forgetEverything() { (rows, given) = ([], [:]) }
    func given(_ id: UUID) { given[id] = .sent }

    func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
    func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage {
        if isSilent { throw KovanError.unreachable("") }
        if case .newer(let cursor) = part { return TalkPage(source: "r", cursor: "\(items.count)", items: Array(items.dropFirst(Int(cursor)!)), more: false) }
        return TalkPage(source: "r", cursor: "\(items.count)", items: items, more: false)
    }
    private var plainRefusal: SayResult?
    func refusePlain(_ result: SayResult?) { plainRefusal = result }
    func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult {
        plain += 1
        if let plainRefusal { return plainRefusal }
        typed.append(text)
        return .sent
    }
    func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID], keep: Keep, now: Bool) async -> SayResult {
        timed.append(TapTime.current.map { !$0.goesFirst } ?? false)
        asNow.append(now)
        asked += 1
        keeps.append(keep)
        while isHeld { try? await Task.sleep(for: .milliseconds(5)) }
        if isSilent { return .noAnswer }
        if let refusal { return refusal }
        if dropped.contains(id) { return .kept(.back(.dropped)) }
        if given[id] == nil, !rows.contains(where: { $0.id == id }) { rows.append(Row(id: id, text: text, fate: .waits(.working, until: until))) }
        if isFree || now && !refusesNow, rows.first?.id == id, case .waits = rows[0].fate { become(.sent, id) }
        if losesAnswers > 0 { losesAnswers -= 1; return .noAnswer }
        if given[id] == .sent { return .sent }
        let fate = rows.first { $0.id == id }!.fate
        return fate == .uncertain ? .uncertain : .kept(fate)
    }
    private var meanwhile: (@Sendable () async -> Void)?
    /// Happens while the next list is on its way to the phone.
    func whileListed(_ act: @escaping @Sendable () async -> Void) { meanwhile = act }
    func kept() async throws -> KeptList? {
        let list = try list()
        let act = meanwhile
        meanwhile = nil
        await act?()
        return list
    }
    private func list() throws -> KeptList? {
        listed += 1
        if isSilent { throw KovanError.unreachable("") }
        if isOld { return nil }
        let her = AgentID(pin: "1.2.3", process: "70.99")
        return KeptList(rows.map { .init(id: $0.id, fate: $0.fate, agent: her, name: "ada") } + (namesSent ? given.map { .init(id: $0, fate: $1, agent: her, name: "ada") } : []))
    }
    func dropKept(_ id: UUID) async -> DropResult {
        if isSilent { return .noAnswer }
        dropCalls += 1
        while holdsDrops { try? await Task.sleep(for: .milliseconds(5)) }
        if given[id] != nil || isOld { return .begun }
        // Of one that is uncertain it promises nothing, also when it is asked again.
        if unknown.contains(id) { return .begun }
        if rows.first(where: { $0.id == id })?.fate == .uncertain, saysUnknown {
            rows.removeAll { $0.id == id }
            unknown.insert(id)
            return .begun
        }
        rows.removeAll { $0.id == id }
        dropped.insert(id)
        if losesDrops > 0 { losesDrops -= 1; return .noAnswer }
        return .dropped
    }
    func fileLimits() async throws -> FileLimits? { FileLimits(limits: ["text": 1_000], withWords: 2) }
    func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw KovanError.notFound }
}

@MainActor
final class KeepingTests: XCTestCase {
    private let agent = AgentID(pin: "1.2.3", process: "70.99")
    private var folder: URL!
    private var desk: Desk!

    override func setUp() async throws {
        folder = FileManager.default.temporaryDirectory.appending(path: "keep-\(UUID().uuidString)", directoryHint: .isDirectory)
        desk = Desk()
    }

    override func tearDown() async throws { try? FileManager.default.removeItem(at: folder) }

    private final class Clock: @unchecked Sendable {
        private let lock = NSLock()
        private var ahead = 0.0
        func go(_ seconds: Double) { lock.withLock { ahead += seconds } }
        var now: Date { .now + lock.withLock { ahead } }
    }

    private func room(keeps: Bool = true, takesNow: Bool = false, state: PaneState = .working, clock: Clock = Clock()) -> TalkRoom {
        let room = TalkRoom(agent: agent, source: desk, memory: TalkMemory(folder: folder), now: { clock.now }) { _ in "[Written at 14:38, before your last words]" }
        room.update(reach: AgentReach(agent: agent, talk: true, takesNow: takesNow, keeps: keeps), state: state)
        return room
    }

    private func give(_ text: String, to room: TalkRoom) async {
        room.draft = text
        await room.send()
    }

    // MARK: the words of the contract

    private func example(_ path: String...) throws -> [String: Any] {
        var folder = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { folder.deleteLastPathComponent() }
        var now = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: folder.appendingPathComponent("tests/contract/v2/kept.json"))) as? [String: Any])
        for part in path { now = try XCTUnwrap(now[part] as? [String: Any], part) }
        return now
    }

    private func answer(_ path: String...) throws -> ComputerSource.Answer {
        var now = try example()
        for part in path { now = try XCTUnwrap(now[part] as? [String: Any], part) }
        return .init(status: try XCTUnwrap(now["status"] as? Int), body: try JSONSerialization.data(withJSONObject: XCTUnwrap(now["body"])))
    }

    func testTheExamplesOfTheContractAreUnderstood() throws {
        let until = Date(timeIntervalSince1970: 1_797_808_249.282)
        XCTAssertEqual(ComputerSource.result(try answer("reply")), .kept(.waits(.working, until: until)))
        XCTAssertEqual(ComputerSource.result(try answer("back")), .kept(.back(.ended)))
        XCTAssertEqual(ComputerSource.dropped(try answer("drop", "reply")), .dropped)
        XCTAssertEqual(ComputerSource.dropped(try answer("drop", "refused")), .begun)
        XCTAssertEqual(ComputerSource.dropped(try answer("drop", "unknown")), .begun, "no promise that she has not read it")
        XCTAssertEqual(ComputerSource.dropped(.init(status: 502, body: Data(#"{"version":2,"error":"kovan_failed"}"#.utf8))), .noAnswer)
        let list = try JSONDecoder().decode(KeptList.self, from: answer("list", "reply").body)
        XCTAssertEqual(list.fates[UUID(uuidString: "6F1C2D34-5B6A-4C7D-8E9F-0123456789AB")!], .waits(.working, until: until))
        XCTAssertEqual(list.fates[UUID(uuidString: "7A2D3E45-6C7B-4D8E-9FA0-123456789ABC")!], .back(.cleared))
        XCTAssertEqual(list.entries.last?.agent, AgentID(pin: "4242.1797800000.0.1.1.4251", process: "4271.1797800200000000"))
        XCTAssertEqual(list.entries.last?.name, "recipes")
        for why in try XCTUnwrap(example()["whys"] as? [String]) where why != "uncertain" { XCTAssertNotNil(KeptFate.Back(rawValue: why), why) }
    }

    func testTheMessageIsTheOneOfTheContract() throws {
        let body = try example("request", "body")
        let keep = try XCTUnwrap(Keep(line: "[Saat 14:38, son sözlerinizden önce yazıldı]", seenMS: 1_797_801_040_000, talk: (body["keep"] as? [String: Any])?["talk"] as? String))
        let mine = ComputerSource.message(body["text"] as! String, to: AgentID(pin: body["pin"] as! String, process: nil), process: body["process"] as! String,
                                          id: UUID(uuidString: body["id"] as! String)!, files: [], now: false, keep: keep)
        XCTAssertEqual(mine as NSDictionary, body as NSDictionary)
    }

    /// A word that this app does not know never says "nothing was typed".
    func testAnUnknownWordIsNoComfort() throws {
        XCTAssertEqual(KeptFate(result: "back", why: "a new reason", untilMS: nil), .uncertain)
        XCTAssertEqual(KeptFate(result: "back", why: "uncertain", untilMS: nil), .uncertain)
        XCTAssertNil(KeptFate(result: "waits", why: "working", untilMS: nil))
        let odd = Data(#"{"version":2,"kept":[{"id":"6F1C2D34-5B6A-4C7D-8E9F-0123456789AB","result":"new"}]}"#.utf8)
        XCTAssertEqual(Array(try JSONDecoder().decode(KeptList.self, from: odd).fates.values), [.uncertain])
        XCTAssertThrowsError(try JSONDecoder().decode(KeptList.self, from: Data(#"{"version":2,"kept":[{"id":"x","result":"waits"}]}"#.utf8)))
        XCTAssertNil(Keep(line: "Written at 14:38", seenMS: 0))
        XCTAssertNil(Keep(line: "[a]\n[b]", seenMS: 0))
    }

    /// The computer counts the two hours from the writing, and its clock is not the phone's: so each try says how old the words are.
    func testEveryTrySaysHowOldTheWordsAre() async throws {
        let clock = Clock(), taps = TapAges(), start = ContinuousClock.now
        var passed = 0.0
        taps.now = { start + .seconds(passed) }
        func open() async -> TalkRoom {
            let room = self.room(clock: clock)
            room.taps = taps
            await room.look()
            return room
        }
        func last() async -> Int64? { await desk.keeps.last?.oldMS }
        let room = await open()
        await desk.silent(true)
        await give("one", to: room)
        var age = await last()
        XCTAssertEqual(age, 0)
        passed = 600
        await room.look()
        age = await last()
        XCTAssertEqual(age, 600_000)
        for ahead in [-90_000.0, 180_000] { // the clock on the wall is set back, and far ahead
            clock.go(ahead)
            await room.look()
            age = await last()
            XCTAssertEqual(age, 600_000, "a clock that somebody can set says nothing while there is another")
        }
        clock.go(-90_000)
        room.save()
        // Her talk was left and is opened again: the same start of the app. The computer hears it, and each answer is lost.
        await desk.silent(false)
        await desk.lose(99)
        passed = 700
        _ = await open()
        age = await last()
        XCTAssertEqual(age, 700_000)
        // A new start: only the clock on the wall is left. It stands before the tap, so nobody can say the age.
        taps.now = { start }
        let fresh = TapAges()
        func again() async { let room = self.room(clock: clock); room.taps = fresh; await desk.forgetEverything(); await room.look() }
        clock.go(-900)
        var tries = await desk.keeps.count
        await again()
        var now = await desk.keeps.count
        XCTAssertEqual(now, tries + 1)
        age = await last()
        XCTAssertNil(age)
        clock.go(1_800)
        tries = now
        await again()
        now = await desk.keeps.count
        XCTAssertEqual(now, tries + 1)
        let wall = await last()
        XCTAssertEqual(Double(try XCTUnwrap(wall)), 900_000, accuracy: 5_000)
        let keep = try XCTUnwrap(Keep(line: "[x]", seenMS: 0)), sent = ComputerSource.message("x", to: agent, process: "1", id: UUID(), files: [], now: false, keep: keep)
        XCTAssertNil((sent["keep"] as? [String: Any])?["old_ms"])
        var old = keep
        old.oldMS = 12
        XCTAssertEqual((ComputerSource.message("x", to: agent, process: "1", id: UUID(), files: [], now: false, keep: old)["keep"] as? [String: Any])?["old_ms"] as? Int64, 12)
        XCTAssertEqual(try JSONDecoder().decode(Keep.self, from: JSONEncoder().encode(old)), keep, "it is never written down")
    }

    // MARK: giving it away

    func testItLeavesThePhoneWhileSheWorksAndTheFieldIsFree() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        XCTAssertNil(room.outgoing)
        XCTAssertNil(room.fate)
        XCTAssertEqual(room.held.map(\.text), ["one"])
        XCTAssertEqual(room.held[0].fate, .known(.waits(.working, until: desk.until)))
        XCTAssertFalse(room.isBlank)
        await give("two", to: room)
        XCTAssertEqual(room.held.map(\.text), ["one", "two"], "in their order")
    }

    func testAnOlderComputerGetsNothingNew() async {
        let room = room(keeps: false)
        await room.look()
        await give("one", to: room)
        XCTAssertEqual(room.fate, .waiting(.working))
        let (asked, listed) = (await desk.asked, await desk.listed)
        XCTAssertEqual([asked, listed], [0, 0])
        room.update(reach: AgentReach(agent: agent, talk: true), state: .idle)
        await room.look()
        let plain = await desk.plain
        XCTAssertEqual(plain, 1)
    }

    /// An old "yes" must not answer something new: the computer is told what the person has seen, not what was loaded.
    func testItSaysWhatThePersonHasSeen() async {
        await desk.add("first", at: 1_000)
        await desk.add("mine", at: 2_000, who: .me)
        await desk.add("Shall I delete it?", at: 3_123)
        let room = room()
        await room.look()
        await give("a", to: room)
        room.seen("i1")
        await give("b", to: room)
        room.seen("i2")
        await give("c", to: room)
        let seen = await desk.keeps.map(\.seenMS)
        XCTAssertEqual(seen, [0, 1_000, 3_123])
        let talks = await desk.keeps.map(\.talk)
        XCTAssertEqual(talks, ["r", "r", "r"], "an old yes is bound to the talk that stood before the person")
    }

    func testAFullComputerLeavesItOnThePhone() async {
        await desk.refuse(.notReady(.working))
        let room = room()
        await room.look()
        await give("one", to: room)
        XCTAssertEqual(room.fate, .waiting(.working))
        XCTAssertTrue(room.held.isEmpty)
        await desk.refuse(nil)
        await room.look()
        XCTAssertNil(room.outgoing)
        XCTAssertEqual(room.held.count, 1, "handed over as soon as there is room")
    }

    /// "Not now" can be said while the first try is still on its way. The words are free only when the computer has let go of the id.
    func testAfterANotNowTheComputerIsAskedToLetGo() async throws {
        await desk.refuse(.notReady(.working))
        let room = room()
        await room.look()
        await give("one", to: room)
        let id = try XCTUnwrap(room.outgoing?.id)
        await desk.silent(true)
        room.takeBack()
        for _ in 0..<200 where room.notTakenBack == nil { try await Task.sleep(for: .milliseconds(5)) }
        XCTAssertEqual(room.draft, "")
        XCTAssertEqual(room.held.map(\.id), [id])
        XCTAssertNil(room.outgoing)
        await desk.silent(false)
        await room.look() // the person wanted it back: the computer is asked for that again, and she never gets it
        XCTAssertEqual(room.draft, "one")
        XCTAssertTrue(room.held.isEmpty)
        let typed = await desk.typed
        XCTAssertEqual(typed, [])
        let dropped = await desk.dropped
        XCTAssertEqual(dropped, [id])
        let late = await desk.say("one", to: agent, id: id, files: [], keep: Keep(line: "[x]", seenMS: 0)!, now: false)
        XCTAssertEqual(late, .notReady(.working))
    }

    func testAfterANotNowARestartDoesNotTakeItForNew() async {
        await desk.refuse(.notReady(.working))
        let room = room()
        await room.look()
        await give("one", to: room)
        let next = self.room()
        XCTAssertEqual(next.draft, "")
        XCTAssertEqual(next.held.map(\.text), ["one"])
    }

    // MARK: what becomes of it

    func testItIsSentAndThenStandsInTheTalk() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        let id = room.held[0].id
        await desk.become(.sent, id)
        await room.look()
        XCTAssertEqual(room.held.map(\.fate), [.known(.sent)])
        await desk.add("one", at: 9_000, who: .me, said: id)
        await room.look()
        XCTAssertTrue(room.held.isEmpty)
        let typed = await desk.typed
        XCTAssertEqual(typed, ["one"])
    }

    /// The computer has said that it lies there, and names it no more, not even as typed: it has lost its book. She may have read it. The Inbox
    /// says so, and her talk says the same.
    func testABookThatIsLostHasOneAnswerOnBothPages() async {
        let first = room(), back = CameBack(desk, memory: TalkMemory(folder: folder))
        await first.look()
        await give("one", to: first)
        await desk.forgetEverything()
        await back.look(now: true, at: .now.addingTimeInterval(90))
        XCTAssertEqual(back.rows.map(\.waitsForHerTalk), [false])
        let asked = await desk.asked, later = room()
        await later.look()
        let now = await desk.asked
        XCTAssertEqual(now, asked, "with a lost book the same id is a new one")
        XCTAssertEqual(later.held.map(\.fate), [.known(.uncertain)])
        XCTAssertFalse(later.held.contains { later.goesByItself($0) })
    }

    /// Its answer was lost, and the Inbox alone has heard that it lies there. That word counts in her talk too, when the book is lost behind it.
    func testWhatTheInboxHeardIsNotForgotten() async {
        let first = room(), back = CameBack(desk, memory: TalkMemory(folder: folder))
        await first.look()
        await desk.lose(99)
        await give("one", to: first)
        first.save()
        await desk.lose(0)
        await back.look(now: true)
        XCTAssertNotNil(TalkMemory(folder: folder).allKept().first?.until)
        await desk.forgetEverything()
        let asked = await desk.asked, later = room()
        await later.look()
        let now = await desk.asked
        XCTAssertEqual(now, asked, "she may have read it")
        XCTAssertEqual(later.held.map(\.fate), [.known(.uncertain)])
    }

    /// An open talk that writes its note does not take that word away again.
    func testAnOpenTalkKeepsWhatTheInboxHeard() async {
        let open = room(), memory = TalkMemory(folder: folder), back = CameBack(desk, memory: memory)
        await open.look()
        await desk.lose(99)
        await give("one", to: open)
        open.save()
        XCTAssertNil(memory.allKept().first?.until)
        await desk.lose(0)
        await back.look(now: true)
        let heard = memory.allKept().first?.until
        XCTAssertNotNil(heard)
        open.draft = "next"
        open.save()
        XCTAssertEqual(memory.allKept().first?.until, heard)
    }

    /// Its answer was lost, so the computer has never said that it lies there. Not on the list is no proof then: the same id is asked for once more.
    func testAnAbsenceIsNoProof() async {
        await desk.nameNothingSent()
        await desk.lose(1)
        let room = room()
        await room.look()
        await give("one", to: room)
        let id = await desk.rows[0].id
        await desk.become(.sent, id)
        await room.look()
        XCTAssertEqual(room.fate, .sent)
        let (typed, asked) = (await desk.typed, await desk.asked)
        XCTAssertEqual(typed, ["one"])
        XCTAssertEqual(asked, 2)
    }

    /// The computer has lost its book, and the time is over: asking again would type it anew.
    func testWhatIsTooOldIsNotAskedFor() async {
        let id = UUID(), keep = Keep(line: "[x]", seenMS: 0)
        TalkMemory(folder: folder).save(.init(kept: [.init(id: id, text: "old", tried: true, keep: keep, until: .now - 60, device: "phone-1")]), for: "1.2.3\n70.99")
        await desk.free(true)
        let room = room(state: .idle)
        XCTAssertEqual(room.held.map(\.fate), [.asking])
        await room.look()
        XCTAssertEqual(room.held.map(\.fate), [.known(.uncertain)])
        let asked = await desk.asked
        XCTAssertEqual(asked, 0)
    }

    func testABrokenLineChangesNothing() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.silent(true)
        await room.look()
        XCTAssertEqual(room.held.map(\.fate), [.known(.waits(.working, until: desk.until))])
    }

    func testAnOlderComputerInItsPlaceIsADoubt() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.beOld()
        await room.look()
        XCTAssertEqual(room.held.map(\.fate), [.known(.uncertain)])
    }

    func testOneBehindADoubtSaysSo() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await give("two", to: room)
        XCTAssertFalse(room.isBehindUncertain(room.held[1]))
        XCTAssertEqual(room.held.map(room.isLater), [false, true])
        await desk.become(.uncertain, room.held[0].id)
        await room.look()
        XCTAssertTrue(room.isBehindUncertain(room.held[1]))
        XCTAssertFalse(room.isBehindUncertain(room.held[0]))
    }

    /// The computer says for a day only that it came back. The phone keeps that word and asks no more.
    func testWhatCameBackStaysBack() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.become(.back(.late), room.held[0].id)
        await room.look()
        await desk.forgetEverything()
        let before = await desk.listed
        await room.look()
        let after = await desk.listed
        XCTAssertEqual(before, after)
        let next = self.room()
        XCTAssertEqual(next.held.map(\.fate), [.known(.back(.late))])
        await next.look()
        XCTAssertEqual(next.held.map(\.fate), [.known(.back(.late))])
        let asked = await desk.asked
        XCTAssertEqual(asked, 1)
    }

    // MARK: a phone that goes away

    func testALostAnswerIsFoundOnTheListAfterARestart() async {
        await desk.lose(1)
        let room = room()
        await room.look()
        await give("one", to: room)
        XCTAssertEqual(room.fate, .unsure)
        let next = self.room()
        XCTAssertNil(next.outgoing)
        XCTAssertEqual(next.held.map(\.fate), [.asking])
        await next.look()
        XCTAssertEqual(next.held.map(\.fate), [.known(.waits(.working, until: desk.until))])
        let asked = await desk.asked
        XCTAssertEqual(asked, 1, "a restart gives nothing by itself")
    }

    func testAnAnswerThatNeverComesDoesNotCloseTheFieldForGood() async {
        let room = room()
        await room.look()
        await desk.silent(true)
        await give("one", to: room)
        for _ in 0...TalkRoom.patience { await room.look() }
        XCTAssertNil(room.outgoing)
        XCTAssertEqual(room.held.map(\.fate), [.asking])
        await desk.silent(false)
        await room.look()
        XCTAssertEqual(room.held.map(\.fate), [.known(.waits(.working, until: desk.until))], "written in a dead zone, and the computer has it now")
    }

    /// Written without a net and put away. The computer has never heard of it: with the same id it goes, for two hours from the tap.
    func testAMessageOfADeadZoneGoesAlsoAfterARestart() async throws {
        let clock = Clock()
        let room = room(clock: clock)
        await room.look()
        await desk.silent(true)
        await give("one", to: room)
        let id = try XCTUnwrap(room.outgoing?.id)
        await desk.silent(false)
        clock.go(7_100)
        let next = self.room(clock: clock)
        XCTAssertEqual(next.held.map(\.fate), [.asking])
        await next.look()
        XCTAssertEqual(next.held.map(\.id), [id], "the same one: it can be typed only once")
        XCTAssertEqual(next.held.map(\.fate), [.known(.waits(.working, until: desk.until))])
    }

    func testAfterTwoHoursItIsADoubtAndNeverSaid() async throws {
        let clock = Clock()
        let room = room(clock: clock)
        await room.look()
        await desk.silent(true)
        await give("one", to: room)
        await desk.silent(false)
        clock.go(7_201)
        let next = self.room(clock: clock), before = await desk.asked
        await next.look()
        XCTAssertEqual(next.held.map(\.fate), [.known(.uncertain)])
        let after = await desk.asked
        XCTAssertEqual(before, after)
    }

    /// Somebody sets the clock of the phone back. The two hours are over all the same.
    func testAClockThatIsSetBackMakesNoMessageYoung() async {
        for keeps in [true, false] {
            let clock = Clock(), taps = TapAges(), start = ContinuousClock.now, room = room(keeps: keeps, clock: clock)
            var passed = 0.0
            taps.now = { start + .seconds(passed) }
            room.taps = taps
            await room.look()
            await desk.silent(keeps)
            await give("one", to: room)
            // Its answer never comes, and then the list of the computer is asked and no longer the message itself.
            if keeps { for _ in 0...TalkRoom.patience { await room.look() } }
            await desk.silent(false)
            (passed, _) = (7_201, clock.go(-3_600))
            taps.given(UUID()) // another one, and the old one is not forgotten by it
            let before = await desk.asked
            room.update(reach: AgentReach(agent: agent, talk: true, keeps: keeps), state: .idle)
            await room.look()
            let after = await desk.asked, plain = await desk.plain
            XCTAssertEqual([before, 0], [after, plain])
            XCTAssertEqual(room.held.map(\.fate), keeps ? [.known(.uncertain)] : [])
            XCTAssertEqual(room.draft, keeps ? "" : "one")
            try? FileManager.default.removeItem(at: folder)
        }
    }

    /// The list was made before it came, so that it is not named there says nothing.
    func testOneThatGoesWhileTheListIsOnItsWayIsNoAbsentOne() async {
        let clock = Clock(), room = room(clock: clock), back = CameBack(desk, memory: TalkMemory(folder: folder))
        await room.look()
        await give("one", to: room)
        room.save()
        clock.go(-90)
        await desk.whileListed { @MainActor [desk = desk!] in
            await desk.lose(1) // the computer has it, and the phone does not know that yet
            room.draft = "two"
            await room.send()
            room.save()
        }
        await back.look(now: true)
        XCTAssertEqual(room.held.map(\.text), ["one"])
        XCTAssertEqual(room.outgoing?.text, "two")
        XCTAssertEqual(back.rows, [])
    }

    /// No page of her talk was ever read, so the message names no conversation: it could be typed into another one.
    func testWithoutAConversationNothingIsSaidAgain() async throws {
        await desk.silent(true)
        let room = room()
        await give("one", to: room)
        await desk.silent(false)
        let next = self.room(), before = await desk.asked
        await next.look()
        XCTAssertEqual(next.held.map(\.fate), [.known(.uncertain)])
        let after = await desk.asked
        XCTAssertEqual(before, after)
    }

    func testWhatWasWantedBackInADeadZoneNeverGoes() async throws {
        let room = room()
        await room.look()
        await desk.silent(true)
        await give("one", to: room)
        for _ in 0...TalkRoom.patience { await room.look() }
        let one = try XCTUnwrap(room.held.first)
        XCTAssertTrue(room.canTakeBack(one))
        await room.takeBack(one)
        XCTAssertEqual(room.notTakenBack, one.id)
        await desk.silent(false)
        await desk.free(true)
        let next = self.room(state: .idle) // also after a restart
        await next.look()
        XCTAssertEqual(next.draft, "one")
        XCTAssertTrue(next.held.isEmpty)
        let (typed, dropped) = (await desk.typed, await desk.dropped)
        XCTAssertEqual(typed, [])
        XCTAssertEqual(dropped, [one.id])
    }

    /// The computer has it already, and the wish did not arrive. It must not give it to her behind that.
    func testWhatTheComputerHasIsLetGoAsSoonAsItAnswers() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        let one = room.held[0]
        await desk.silent(true)
        await room.takeBack(one)
        XCTAssertFalse(room.goesByItself(room.held[0]), "the page must not say that it goes")
        await desk.silent(false)
        let next = self.room() // also after a restart
        XCTAssertTrue(next.held[0].isWantedBack)
        await next.look()
        XCTAssertEqual(next.draft, "one")
        XCTAssertTrue(next.held.isEmpty)
        let dropped = await desk.dropped
        XCTAssertEqual(dropped, [one.id])
    }

    /// The computer lets go of an uncertain one, does not say that it was unread, and does not name it any more. The words come back once.
    func testAnAnswerThatPromisesNothingEndsTheMatter() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.become(.uncertain, room.held[0].id)
        await desk.sayUnknown()
        await room.look()
        await room.takeBack(room.held[0])
        XCTAssertEqual(room.draft, "one")
        XCTAssertTrue(room.mayBeRead)
        XCTAssertTrue(room.held.isEmpty)
        let calls = await desk.dropCalls
        XCTAssertEqual(calls, 1)
    }

    /// She got it while the phone was away, and the computer does not name it any more. It has answered, so the phone stops asking.
    func testWhatWasWantedBackTooLateIsADoubtAndNoCircle() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        let id = room.held[0].id
        await desk.silent(true)
        await room.takeBack(room.held[0])
        await desk.silent(false)
        await desk.nameNothingSent()
        await desk.become(.sent, id)
        await room.look()
        XCTAssertEqual(room.held.map(\.fate), [.known(.uncertain)])
        XCTAssertEqual(room.draft, "", "she may have read it: the person decides")
        let (calls, asked) = (await desk.dropCalls, await desk.asked)
        await room.look()
        await room.look()
        let (then, thenAsked) = (await desk.dropCalls, await desk.asked)
        XCTAssertEqual([then, thenAsked], [calls, asked], "it is not asked for at every look")
        await room.takeBack(try XCTUnwrap(room.held.first))
        XCTAssertEqual(room.draft, "one")
        XCTAssertTrue(room.mayBeRead)
        XCTAssertTrue(room.held.isEmpty)
    }

    /// Two of them, wanted back too late: the look for the one must not begin the matter of the other anew.
    func testTwoWantedBackTooLateDoNotCallEachOther() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await give("two", to: room)
        let ids = room.held.map(\.id)
        XCTAssertEqual(ids.count, 2)
        await desk.silent(true)
        for id in ids { await room.takeBack(try XCTUnwrap(room.held.first { $0.id == id })) }
        await desk.silent(false)
        await desk.nameNothingSent()
        for id in ids { await desk.become(.sent, id) }
        let look = Task { await room.look() }
        for _ in 0..<200 { if await desk.dropCalls > 40 { break }; try await Task.sleep(for: .milliseconds(5)) }
        let calls = await desk.dropCalls
        XCTAssertLessThanOrEqual(calls, 4, "one look, and it asked \(calls) times")
        await desk.silent(true)
        await look.value
    }

    /// The computer is slow with the first one, and meanwhile the person takes the second one back.
    func testATapCountsAlsoWhileAnotherOneIsAskedFor() async throws {
        let room = room()
        await room.look()
        // Neither had an answer, so both are asked about by the phone.
        await desk.silent(true)
        await give("one", to: room)
        for _ in 0..<3 { await room.look() }
        await give("two", to: room)
        for _ in 0..<3 { await room.look() }
        XCTAssertEqual(room.held.map(\.fate), [.asking, .asking])
        await desk.silent(false)
        let before = await desk.asked
        await desk.hold(true)
        let look = Task { await room.look() }
        for _ in 0..<400 { if await desk.asked > before { break }; try await Task.sleep(for: .milliseconds(5)) }
        await room.takeBack(try XCTUnwrap(room.held.last))
        XCTAssertEqual(room.draft, "two")
        await desk.hold(false)
        await look.value
        let after = await desk.asked
        XCTAssertEqual(after, before + 1, "the second one is not said again")
        XCTAssertEqual(room.held.map(\.text), ["one"])
    }

    func testSendNowIsAChangeOfMind() async throws {
        let room = room(takesNow: true)
        await room.look()
        await give("one", to: room)
        await desk.silent(true)
        await room.takeBack(room.held[0])
        await desk.silent(false)
        await desk.refuseNow(true)
        await room.sendNow(room.held[0])
        await room.look()
        XCTAssertEqual(room.held.map(\.text), ["one"], "it waits, and is not taken away behind the person's back")
        XCTAssertFalse(try XCTUnwrap(room.held.first).isWantedBack)
        let dropped = await desk.dropped
        XCTAssertEqual(dropped, [])
    }

    /// With an older computer a message waits on the phone. Yesterday's words do not go by themselves this morning.
    func testWhatWaitsOnThePhoneGetsTooOld() async {
        let clock = Clock()
        let room = room(keeps: false, clock: clock)
        await room.look()
        await give("one", to: room)
        XCTAssertEqual(room.fate, .waiting(.working))
        clock.go(7_201)
        room.update(reach: AgentReach(agent: agent, talk: true), state: .idle)
        await room.look()
        XCTAssertEqual(room.draft, "one")
        XCTAssertNil(room.outgoing)
        let plain = await desk.plain
        XCTAssertEqual(plain, 0)
    }

    /// Two that came back can bring more files than one message takes. The computer would only call that a bad request.
    func testTooManyFilesDoNotGo() async {
        let files = (0..<3).map { SentFile(id: UUID(), name: "\($0).txt", kind: .text) }
        TalkMemory(folder: folder).save(.init(draft: "all of them", files: files), for: "1.2.3\n70.99")
        let room = room(state: .idle)
        await room.look()
        XCTAssertEqual(room.tooManyFor, 2)
        XCTAssertFalse(room.canSend)
        await room.detach(files[0].id)
        XCTAssertNil(room.tooManyFor)
        XCTAssertTrue(room.canSend)
    }

    /// The phone was paired with the same computer once more, and is a new one there. The message of the old one may still be typed.
    func testAMessageOfAnotherPairingIsNotSaidAgain() async throws {
        let first = room()
        await first.look()
        await give("one", to: first)
        await give("two", to: first)
        await desk.become(.back(.late), first.held[1].id)
        await first.look()
        let anew = Desk(as: "phone-2")
        let room = TalkRoom(agent: agent, source: anew, memory: TalkMemory(folder: folder)) { _ in "[x]" }
        room.update(reach: AgentReach(agent: agent, talk: true, takesNow: true, keeps: true), state: .working)
        XCTAssertEqual(room.held.map(\.fate), [.known(.uncertain), .known(.back(.late))], "what came back for certain stays certain")
        await room.look()
        let (asked, listed) = (await anew.asked, await anew.listed)
        XCTAssertEqual([asked, listed], [0, 0], "the computer would take it for a new one")
        await give("three", to: room)
        let third = try XCTUnwrap(room.held.last)
        XCTAssertEqual(third.text, "three")
        XCTAssertFalse(room.isBehindUncertain(third), "for the computer nothing stands before it")
        XCTAssertTrue(room.canSendNow(third))
        await room.takeBack(try XCTUnwrap(room.held.first))
        let dropped = await anew.dropped
        XCTAssertEqual(dropped, [], "its answer would be no promise")
        XCTAssertEqual(room.draft, "one")
        XCTAssertTrue(room.mayBeRead)
    }

    func testANoteOfAnOlderAppIsRead() throws {
        let old = Data(#"{"draft":"d","outgoing":{"id":"6F1C2D34-5B6A-4C7D-8E9F-0123456789AB","text":"t","tried":true}}"#.utf8)
        let note = try JSONDecoder().decode(TalkMemory.Note.self, from: old)
        XCTAssertNil(note.kept)
        XCTAssertNil(note.outgoing?.keep)
    }

    /// Three files as build 69 wrote them, by its own code: the version that people have before this one.
    func testWhatBuild69HasWrittenIsRead() async throws {
        let file = #""id":"7A2D3E45-6C7B-4D8E-9FA0-123456789ABC","kind":"pdf","name":"plan.pdf""#, id = "6F1C2D34-5B6A-4C7D-8E9F-0123456789AB"
        let draft = #"{"note":{"draft":"half a sentence","files":[{\#(file)}],"lastRead":"i3","source":"r"},"saved":820000000}"#
        let new = #"{"note":{"draft":"","outgoing":{"files":[{\#(file)}],"id":"\#(id)","text":"never left","tried":false},"source":"r"},"saved":820000000}"#
        let tried = #"{"note":{"draft":"next","outgoing":{"id":"\#(id)","text":"perhaps there","tried":true},"source":"r"},"saved":820000000}"#
        for (written, words, files, fate) in [(draft, "half a sentence", ["plan.pdf"], TalkRoom.Fate?.none), (new, "never left", ["plan.pdf"], nil), (tried, "next", [], .uncertain)] {
            let memory = TalkMemory(folder: folder)
            memory.save(.init(draft: "x"), for: TalkMemory.key(of: agent)) // its place and its name are those of today
            let place = try XCTUnwrap(FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil).first)
            try Data(written.utf8).write(to: place)
            let room = room()
            await room.look()
            XCTAssertEqual(room.draft, words)
            XCTAssertEqual(room.files.map(\.name), files, words)
            XCTAssertEqual(room.fate, fate, words)
            XCTAssertEqual(room.outgoing?.text, fate == nil ? nil : "perhaps there")
            XCTAssertEqual(room.held, [])
            let asked = await desk.asked, plain = await desk.plain
            XCTAssertEqual([asked, plain], [0, 0], "nothing goes by itself")
            _ = memory.clear()
        }
    }

    /// "She may have read these" belongs to the words, also when her page is opened anew.
    func testTheWarningStaysWithTheWords() async throws {
        let first = room()
        await first.look()
        await give("one", to: first)
        await desk.become(.uncertain, first.held[0].id)
        await first.look()
        await first.takeBack(first.held[0])
        XCTAssertTrue(first.mayBeRead)
        first.save()
        let later = room()
        await later.look()
        XCTAssertEqual([later.draft == "one", later.mayBeRead], [true, true])
        later.draft = ""
        later.save()
        let last = room()
        await last.look()
        last.draft = "two"
        XCTAssertFalse(last.mayBeRead, "other words")
    }

    /// Her talk is open in one tab, and the Inbox has heard meanwhile that she has it.
    func testAnOpenTalkDoesNotWriteBackWhatIsOver() async {
        let open = room(), memory = TalkMemory(folder: folder), back = CameBack(desk, memory: memory)
        await open.look()
        await give("one", to: open)
        open.save()
        await desk.become(.sent, open.held[0].id)
        await back.look(now: true)
        XCTAssertEqual(memory.allKept().count, 0)
        open.draft = "next"
        open.save()
        XCTAssertEqual(memory.allKept().count, 0)
        XCTAssertEqual(open.draft, "next")
        XCTAssertEqual(open.held, [])
    }

    // MARK: now, and back

    func testOnlyTheFirstOneGoesNowAndOneTapIsOneTry() async {
        let room = room(takesNow: true)
        await room.look()
        await give("one", to: room)
        await give("two", to: room)
        XCTAssertTrue(room.canSendNow(room.held[0]))
        XCTAssertFalse(room.canSendNow(room.held[1]))
        await desk.silent(true)
        await room.sendNow(room.held[0])
        XCTAssertEqual(room.noWord, room.held[0].id)
        await desk.silent(false)
        await room.look()
        XCTAssertNil(room.noWord)
        var typed = await desk.typed
        XCTAssertEqual(typed, [], "the lost try is not made again by itself")
        await room.sendNow(room.held[0])
        typed = await desk.typed
        XCTAssertEqual(typed, ["one"])
        XCTAssertEqual(room.held[0].fate, .known(.sent))
        let (timed, asNow) = await (desk.timed, desk.asNow)
        XCTAssertEqual(asNow, [false, false, true, true])
        XCTAssertEqual(timed, asNow, "\"now\" counts for half a minute, a message for as long as it waits")
    }

    /// The reason stands where the button would stand, and nowhere else.
    func testItSaysWhyItCannotGoNow() async {
        func reach(_ why: AgentReach.NowWhy?, keeps: Bool = true, takesNow: Bool = false) -> AgentReach { AgentReach(agent: agent, talk: true, takesNow: takesNow, keeps: keeps, nowWhy: why) }
        let room = room()
        await room.look()
        await give("one", to: room)
        await give("two", to: room)
        XCTAssertNil(room.whyNotNow(room.held[0]), "nobody has said a reason")
        room.update(reach: reach(.untried), state: .working)
        XCTAssertEqual(room.whyNotNow(room.held[0]), .untried)
        XCTAssertNil(room.whyNotNow(room.held[1]))
        room.update(reach: reach(.fails, takesNow: true), state: .working)
        XCTAssertNil(room.whyNotNow(room.held[0]), "the button stands there")
        room.update(reach: reach(.untried), state: .idle)
        XCTAssertNil(room.whyNotNow(room.held[0]))

        let older = self.room(keeps: false)
        older.update(reach: reach(.ownKeys, keeps: false), state: .working)
        await older.look()
        await give("/compact", to: older)
        XCTAssertNil(older.whyNotNow, "a command never goes now")
        older.takeBack()
        await give("three", to: older)
        XCTAssertEqual(older.whyNotNow, .ownKeys)
    }

    func testTheReasonIsRead() throws {
        func why(_ word: String) throws -> AgentReach.NowWhy? {
            try JSONDecoder().decode(AgentReach.self, from: Data(#"{"pin":"p","process":"1.1","talk":true,"now":false,"now_why":\#(word)}"#.utf8)).nowWhy
        }
        XCTAssertEqual(try why(#""untried""#), .untried)
        XCTAssertEqual(try why(#""fails""#), .fails)
        XCTAssertEqual(try why(#""own_keys""#), .ownKeys)
        XCTAssertNil(try why("null"))
        XCTAssertNil(try why(#""a word of tomorrow""#))
        XCTAssertNil(try why("7"))
    }

    /// Somebody at the computer has just written to her: the tap changes nothing, and the page has to say so.
    func testATapThatCameToNothingIsSaid() async throws {
        let room = room(takesNow: true)
        await room.look()
        await give("one", to: room)
        let id = room.held[0].id
        await desk.refuseNow(true)
        await room.sendNow(room.held[0])
        XCTAssertEqual(room.notNow, id)
        await room.look()
        XCTAssertEqual(room.notNow, id, "it stands as long as the message waits")
        await desk.refuseNow(false)
        await room.sendNow(room.held[0])
        XCTAssertNil(room.notNow)
        XCTAssertEqual(room.held.map(\.fate), [.known(.sent)])
    }

    /// The same with a computer that keeps nothing.
    func testATapThatCameToNothingIsSaidOfOneOnThePhoneToo() async {
        let room = room(keeps: false, takesNow: true)
        await room.look()
        await give("one", to: room)
        await desk.refusePlain(.notReady(.working))
        await room.sendNow()
        XCTAssertEqual(room.notNow, room.outgoing?.id)
        XCTAssertNotNil(room.notNow)
        await desk.refusePlain(nil)
        await room.sendNow()
        XCTAssertNil(room.notNow)
    }

    /// The phone has lost its way with a command, and the page is opened anew, to read. A message goes, for it is hers whenever she can read it.
    func testACommandOutOfTheNotesDoesNotGoByItself() async {
        for (text, goes) in [("/clear", false), ("one", true)] {
            let before = room()
            await before.look()
            await desk.silent(true)
            await give(text, to: before)
            before.save()
            await desk.silent(false)
            await desk.forgetEverything()
            let asked = await desk.asked, later = room()
            await later.look()
            let now = await desk.asked
            XCTAssertEqual(now, asked + (goes ? 1 : 0), text)
            if !goes {
                XCTAssertEqual(later.held.map(\.fate), [.known(.uncertain)], "nobody knows, and the person decides")
                XCTAssertFalse(later.goesByItself(later.held[0]))
            }
            await desk.forgetEverything()
            for one in later.held { await later.takeBack(one) }
            later.draft = ""
            later.save()
        }
    }

    /// The computer has a list to be asked for, so nobody waits forty seconds in front of a message without a button.
    func testAMessageWithoutAnAnswerCanBeHadBackAfterOneMoreTry() async throws {
        let room = room()
        await room.look()
        await desk.silent(true)
        await give("one", to: room)
        XCTAssertEqual(room.fate, .unsure)
        for _ in 0..<2 { await room.look() }
        XCTAssertNil(room.outgoing)
        XCTAssertEqual(room.held.map { room.canTakeBack($0) }, [true])
        await desk.silent(false)
        await room.takeBack(try XCTUnwrap(room.held.first))
        XCTAssertEqual(room.draft, "one")
        let typed = await desk.typed
        XCTAssertEqual(typed, [])
    }

    /// Her page has been open all the time, so the person still means it.
    func testACommandOfThisVisitGoesWhenTheLineIsBack() async {
        let room = room()
        await room.look()
        await desk.silent(true)
        await give("/compact", to: room)
        for _ in 0...TalkRoom.patience + 1 { await room.look() } // until it lies among those that the computer's list is asked for
        room.save()
        XCTAssertEqual(room.held.map(\.fate), [.asking])
        await desk.silent(false)
        await desk.forgetEverything()
        let asked = await desk.asked
        await room.look()
        let now = await desk.asked, rows = await desk.rows.map(\.text)
        XCTAssertEqual(now, asked + 1)
        XCTAssertEqual(rows, ["/compact"])
    }

    func testATapThatWasTooOldIsNoLostAnswer() async {
        let room = room(takesNow: true)
        await room.look()
        await give("one", to: room)
        for refusal in [SayResult.notReady(.unknown), .clock, .unsigned] {
            await desk.refuse(refusal)
            await room.sendNow(room.held[0])
            XCTAssertEqual(room.notNow, room.held[0].id)
            XCTAssertNil(room.noWord)
        }
    }

    func testACommandNeverGoesNow() async {
        let room = room(takesNow: true)
        await room.look()
        await give("/clear", to: room)
        XCTAssertFalse(room.canSendNow(room.held[0]))
    }

    func testItComesBackOnlyWhenTheComputerLetsGo() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.silent(true)
        await room.takeBack(room.held[0])
        XCTAssertEqual(room.draft, "")
        let still = try XCTUnwrap(room.held.first)
        XCTAssertEqual(room.notTakenBack, still.id)
        await desk.silent(false)
        await room.takeBack(still)
        XCTAssertEqual(room.draft, "one")
        XCTAssertTrue(room.held.isEmpty)
        XCTAssertNil(room.notTakenBack)
        let left = await desk.rows.count
        XCTAssertEqual(left, 0)
        XCTAssertEqual(self.room().draft, "one", "over a restart as well")
    }

    /// The computer has let go of it, and only its answer was lost.
    func testALostAnswerToTakingBackIsFoundOut() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.loseDrop()
        await room.takeBack(room.held[0])
        XCTAssertNotNil(room.notTakenBack)
        room.draft = "two"
        await room.look()
        XCTAssertEqual(room.draft, "one\ntwo")
        XCTAssertTrue(room.held.isEmpty)
        XCTAssertNil(room.notTakenBack)
    }

    func testWhatSheHasDoesNotComeBack() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.become(.sent, room.held[0].id)
        await room.takeBack(room.held[0])
        XCTAssertEqual(room.draft, "", "she has it: it would be there twice")
        await room.look()
        XCTAssertEqual(room.held.map(\.fate), [.known(.sent)])
    }

    /// It was uncertain at the last look, and she has it by now: in the field it would be there twice.
    func testAnUncertainOneThatSheHasByNowStays() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.become(.uncertain, room.held[0].id)
        await room.look()
        await desk.become(.sent, room.held[0].id)
        await room.takeBack(room.held[0])
        XCTAssertEqual(room.draft, "")
        XCTAssertEqual(room.held.map(\.fate), [.known(.sent)])
    }

    func testAnOlderComputerDoesNotHoldTheWords() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.beOld()
        await room.look()
        await room.takeBack(try XCTUnwrap(room.held.first))
        XCTAssertEqual(room.draft, "one")
        XCTAssertTrue(room.held.isEmpty)
    }

    /// The person has looked and decides. The computer lets go of it, or everything behind it would wait for ever.
    func testAnUncertainOneIsLetGo() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await give("two", to: room)
        await desk.become(.uncertain, room.held[0].id)
        await room.look()
        await room.takeBack(room.held[0])
        XCTAssertEqual(room.draft, "one")
        XCTAssertTrue(room.mayBeRead, "the page says so over the field")
        XCTAssertEqual(room.held.map(\.text), ["two"])
        room.draft = "one more"
        XCTAssertTrue(room.mayBeRead)
        await room.send()
        XCTAssertFalse(room.mayBeRead)
        await room.takeBack(room.held[1])
        XCTAssertEqual(room.draft, "one more")
        XCTAssertFalse(room.mayBeRead, "the computer has let go of it unread")
        let left = await desk.rows.map(\.text)
        XCTAssertEqual(left, ["two"])
    }

    // MARK: one that the computer never got

    /// Written in a lift, and her talk left. Nothing sends it from there, so the Inbox has to say so.
    func testAMessageThatNeverReachedTheComputerIsNamedSoon() async throws {
        let room = room()
        await room.look()
        await desk.silent(true)
        await give("one", to: room)
        room.save()
        let back = CameBack(desk, memory: TalkMemory(folder: folder)), start = Date.now
        await back.look(now: true, at: start.addingTimeInterval(90))
        XCTAssertEqual(back.rows, [], "a computer that does not answer has said nothing")
        await desk.silent(false)
        await desk.forgetEverything()
        await back.look(now: true, at: start.addingTimeInterval(20))
        XCTAssertEqual(back.rows, [], "it may be on its way right now")
        await back.look(now: true, at: start.addingTimeInterval(90))
        XCTAssertEqual(back.rows.map(\.text), ["one"])
        XCTAssertEqual(back.rows.map(\.waitsForHerTalk), [true])
        await back.look(now: true, at: start.addingTimeInterval(7_300))
        XCTAssertEqual(back.rows.map(\.waitsForHerTalk), [false], "two hours later nothing sends it any more")
        XCTAssertEqual(back.rows.map(\.why), [nil])
        // Her talk is opened: it goes, and the row with it.
        let again = self.room()
        await again.look()
        again.save()
        await back.look(now: true, at: start.addingTimeInterval(120))
        XCTAssertEqual(back.rows, [])
    }

    /// "Not ready" is no word that it lies there; and her page can close while the phone was still asking.
    func testOneThatWasRefusedForTheMomentIsNamedToo() async {
        for (name, change) in [("not ready", { await self.desk.refuse(.notReady(.unknown)) }), ("closed at once", {})] as [(String, () async -> Void)] {
            let room = room()
            await room.look()
            if name == "closed at once" { await desk.silent(true) }
            await change()
            await give("one", to: room)
            room.save()
            await desk.refuse(nil)
            await desk.silent(false)
            await desk.forgetEverything()
            let back = CameBack(desk, memory: TalkMemory(folder: folder))
            await back.look(now: true, at: .now.addingTimeInterval(90))
            XCTAssertEqual(back.rows.map(\.text), ["one"], name)
            XCTAssertEqual(back.rows.map(\.waitsForHerTalk), [true], name)
            for row in back.rows { _ = await back.putAway(row) }
        }
    }

    /// Its book was lost. "It has not reached your computer" would not be so.
    func testOneThatTheComputerHasHadStaysADoubt() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await room.look()
        room.save()
        await desk.forgetEverything()
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look(now: true, at: .now.addingTimeInterval(90))
        XCTAssertEqual(back.rows.map(\.text), ["one"])
        XCTAssertEqual(back.rows.map(\.waitsForHerTalk), [false])
        XCTAssertEqual(back.rows.map(\.why), [nil])
    }

    func testACommandThatNeverReachedTheComputerIsNoPromise() async {
        let room = room()
        await room.look()
        await desk.silent(true)
        await give("/clear", to: room)
        room.save()
        await desk.silent(false)
        await desk.forgetEverything()
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look(now: true, at: .now.addingTimeInterval(90))
        XCTAssertEqual(back.rows.map(\.text), ["/clear"])
        XCTAssertEqual(back.rows.map(\.waitsForHerTalk), [false])
    }

    // MARK: what the person was told stays true

    /// "Nothing was sent" is the last word: after a new start the words stand in the field, and nothing goes by itself.
    func testWhatWasRefusedForCertainDoesNotGoByItselfAfterANewStart() async {
        for refusal in [SayResult.clock, .unsigned, .changed, .badText] {
            let before = room()
            await before.look()
            await desk.refuse(refusal)
            await give("one", to: before)
            guard case .failed = before.fate else { return XCTFail("\(refusal): \(String(describing: before.fate))") }
            await desk.refuse(nil)
            let asked = await desk.asked, later = room()
            await later.look()
            let now = await desk.asked
            XCTAssertEqual(now, asked, "\(refusal)")
            XCTAssertEqual(later.draft, "one", "\(refusal)")
            later.draft = ""
            later.save()
        }
    }

    /// Her talk is open in one tab, and the person puts the message away in the other.
    func testWhatIsPutAwayInTheInboxDoesNotGoFromAnOpenTalk() async throws {
        let before = room()
        await before.look()
        await desk.silent(true)
        await give("one", to: before)
        before.save()
        await desk.forgetEverything()
        let open = room(), back = CameBack(desk, memory: TalkMemory(folder: folder))
        await open.look()
        XCTAssertEqual(open.held.map(\.text), ["one"])
        await desk.silent(false)
        await back.look(now: true, at: .now.addingTimeInterval(90))
        await desk.silent(true)
        let gone = await back.putAway(try XCTUnwrap(back.rows.first))
        XCTAssertEqual(gone, .noAnswer)
        await desk.silent(false)
        let asked = await desk.asked
        await open.look()
        let now = await desk.asked
        XCTAssertEqual(now, asked)
        XCTAssertEqual(open.held, [])
        XCTAssertEqual(TalkMemory(folder: folder).allKept().count, 0)
    }

    /// The same, with the list on its way to the open talk.
    func testWhatIsPutAwayWhileTheListIsOnItsWayDoesNotGo() async throws {
        let before = room()
        await before.look()
        await desk.silent(true)
        await give("one", to: before)
        before.save()
        await desk.silent(false)
        await desk.forgetEverything()
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look(now: true, at: .now.addingTimeInterval(90))
        let row = try XCTUnwrap(back.rows.first), open = room(), asked = await desk.asked, memory = TalkMemory(folder: folder)
        await desk.whileListed { memory.change(row.id, of: row.agent) { _ in false } }
        await open.look()
        let now = await desk.asked
        XCTAssertEqual(now, asked)
        XCTAssertEqual(open.held, [])
    }

    /// The look goes on to ask for the others, and the app can end there.
    func testAnAnswerIsWrittenDownBeforeTheNextCall() async {
        let room = room(), written = Written(), memory = TalkMemory(folder: folder)
        await room.look()
        await give("one", to: room)
        await desk.refuse(.notReady(.working))
        await give("two", to: room)
        XCTAssertEqual(memory.allKept().map(\.text).sorted(), ["one", "two"])
        await desk.refuse(.sent)
        await desk.whileListed { written.texts = memory.allKept().map(\.text) }
        await room.look()
        XCTAssertEqual(written.texts, ["one"])
    }
    private final class Written: @unchecked Sendable { var texts: [String]? }

    /// The button belongs to a moment in which it still waited.
    func testAnOldButtonDoesNotSendWhatIsUncertainByNow() async {
        let room = room(takesNow: true)
        await room.look()
        await give("one", to: room)
        let old = room.held[0]
        XCTAssertTrue(room.canSendNow(old))
        await desk.become(.uncertain, old.id)
        await room.look()
        let asked = await desk.asked
        await room.sendNow(old)
        let now = await desk.asked
        XCTAssertEqual(now, asked)
    }

    /// The app can end at any moment behind the tap.
    func testTheWishToHaveItBackIsWrittenDownWithTheTap() async throws {
        await desk.refuse(.notReady(.working))
        let before = room()
        await before.look()
        await give("one", to: before)
        // Nothing else of the app has run between the tap and this look at the disk.
        let task = before.takeBack(), written = TalkMemory(folder: folder).allKept()
        XCTAssertEqual(written.map(\.text), ["one"])
        XCTAssertEqual(written.map(\.isWantedBack), [true])
        await task?.value
        XCTAssertEqual(before.draft, "one")
    }

    /// The list had left the computer before the tap, and arrives behind its answer.
    func testAnOlderListSaysNothingAboutANewerTap() async {
        let room = room(takesNow: true)
        await room.look()
        await give("one", to: room)
        let message = room.held[0], desk = desk!
        await desk.whileListed {
            await desk.become(.uncertain, message.id)
            await room.sendNow(message)
        }
        await room.look()
        XCTAssertEqual(room.held.map(\.fate), [.known(.uncertain)])
    }

    /// One after the other: the first one's end would give the second one's buttons free while its answer is still on the way.
    func testASecondWishToHaveOneBackWaitsForTheFirst() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.refuse(.notReady(.working))
        await give("two", to: room)
        XCTAssertEqual(room.held.map(\.text), ["one"])
        await desk.refuse(nil)
        await desk.holdDrops(true)
        let first = room.held[0], a = Task { await room.takeBack(first) }
        while await desk.dropCalls == 0 { try await Task.sleep(for: .milliseconds(2)) }
        let b = room.takeBack()
        try await Task.sleep(for: .milliseconds(30))
        let calls = await desk.dropCalls
        XCTAssertEqual(calls, 1)
        XCTAssertTrue(room.isAsking(first))
        XCTAssertEqual(TalkMemory(folder: folder).allKept().filter { $0.isWantedBack == true }.count, 2, "both wishes are written down")
        await desk.holdDrops(false)
        await a.value
        await b?.value
        for _ in 0..<3 { await room.look() }
        XCTAssertEqual(room.held, [])
        XCTAssertEqual(Set(room.draft.split(separator: "\n")), ["one", "two"])
    }

    // MARK: one who has ended

    /// The tap met a silent computer, and the person went elsewhere. Nobody opens her talk again, and she must not get it.
    func testAWishIsAskedAgainWithoutHerTalk() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await give("two", to: room)
        let one = room.held[0]
        await desk.silent(true)
        await room.takeBack(one)
        await desk.silent(false)
        let back = CameBack(desk, memory: TalkMemory(folder: folder)), start = Date.now // also after a restart
        await back.look(at: start)
        var dropped = await desk.dropped
        XCTAssertEqual(dropped, [], "an open talk would ask by itself")
        await back.look(at: start + CameBack.pause + 1)
        dropped = await desk.dropped
        XCTAssertEqual(dropped, [one.id], "and nothing that nobody wanted back")
        XCTAssertEqual(back.rows.map(\.text), ["one"], "its words are not lost")
        XCTAssertEqual(back.rows.map(\.why), [.dropped])
        XCTAssertEqual(back.rows.map(\.name), ["ada"])
        await back.look(at: start + 2 * CameBack.pause + 2)
        let calls = await desk.dropCalls
        XCTAssertEqual(calls, 1)
        let later = self.room()
        XCTAssertEqual(later.held.first { $0.id == one.id }?.fate, .known(.back(.dropped)))
    }

    /// Whether the computer let go of it nobody knows then, so nobody says it.
    func testALostAnswerToAWishIsNoYes() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.silent(true)
        await room.takeBack(room.held[0])
        await desk.silent(false)
        let back = CameBack(desk, memory: TalkMemory(folder: folder)), start = Date.now
        await back.look(at: start)
        await desk.loseDrop()
        await back.look(at: start + CameBack.pause + 1)
        let calls = await desk.dropCalls
        XCTAssertEqual(calls, 1)
        XCTAssertEqual(back.rows, [])
    }

    func testAChangeOfMindIsHeardBeforeAWishIsAskedAgain() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        let one = room.held[0]
        await desk.silent(true)
        await room.takeBack(one)
        await desk.silent(false)
        let back = CameBack(desk, memory: TalkMemory(folder: folder)), start = Date.now
        await back.look(at: start)
        TalkMemory(folder: folder).change(one.id, of: one.agent ?? AgentID(pin: "1.2.3", process: "70.99")) { $0.isWantedBack = false; return true }
        await back.look(at: start + CameBack.pause + 1)
        let dropped = await desk.dropped
        XCTAssertEqual(dropped, [])
        XCTAssertEqual(back.rows, [])
    }

    /// "Sent" is said aloud and has a sound of its own. The field is empty in each of these cases.
    func testOnlyWhatSomebodyHasGotForCertainHasArrived() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        XCTAssertEqual(room.arrival, .init(id: room.held[0].id, what: .atTheComputer), "she has not got it yet")
        await desk.silent(true)
        await give("two", to: room)
        for _ in 0...TalkRoom.patience { await room.look() }
        XCTAssertNil(room.fate)
        XCTAssertEqual(room.held.count, 2)
        XCTAssertEqual(room.arrival?.id, room.held[0].id, "nobody has answered for the second one")
        await desk.silent(false)
        let free = Desk(), other = TalkRoom(agent: agent, source: free, memory: TalkMemory(folder: folder.appending(path: "other")), now: { .now })
        other.update(reach: AgentReach(agent: agent, talk: true), state: .idle)
        await other.look()
        await give("three", to: other)
        XCTAssertEqual(other.arrival?.what, .atHer)
    }

    /// It went while the question stood on the glass. Then nobody may believe that it was not sent.
    func testAMessageThatHadGoneWhenItWasToBeDroppedIsNamed() async throws {
        for hasGone in [false, true] {
            let room = room()
            await room.look()
            await desk.silent(true)
            await give("one", to: room)
            room.save()
            await desk.silent(false)
            let back = CameBack(desk, memory: TalkMemory(folder: folder))
            await back.look(now: true, at: .now.addingTimeInterval(90))
            let row = try XCTUnwrap(back.rows.first)
            XCTAssertTrue(row.waitsForHerTalk)
            if hasGone { await desk.given(row.id) }
            let isGone = await back.putAway(row)
            XCTAssertEqual(isGone, hasGone ? .tooLate : .gone)
            if hasGone {
                let warning = try XCTUnwrap(back.rows.first)
                XCTAssertEqual(warning.removal, .tooLate)
                let count = await desk.dropCalls
                let dismissed = await back.putAway(warning)
                XCTAssertEqual(dismissed, .gone)
                let after = await desk.dropCalls
                XCTAssertEqual(count, after)
            }
        }
    }

    /// Put away while the computer is silent, and an open talk was asking for it in that very moment: it arrives behind the word of the person.
    func testWhatArrivesBehindBeingPutAwayIsLetGo() async throws {
        for arrives in [true, false] {
            let room = room()
            await room.look()
            await desk.silent(true)
            await give("one", to: room)
            room.save()
            await desk.silent(false)
            let back = CameBack(desk, memory: TalkMemory(folder: folder)), start = Date.now.addingTimeInterval(90)
            await back.look(now: true, at: start)
            let row = try XCTUnwrap(back.rows.first)
            await desk.silent(true)
            let isGone = await back.putAway(row, at: start)
            XCTAssertEqual(isGone, .noAnswer)
            await desk.silent(false)
            if arrives { _ = await desk.say("one", to: agent, id: row.id, files: [], keep: try XCTUnwrap(Keep(line: "[Written at 14:38]", seenMS: 0)), now: false) }
            let (listed, dropped) = (await desk.listed, await desk.dropped)
            await back.look(now: true, at: start + 1)
            let now = await desk.dropped
            XCTAssertEqual(now.subtracting(dropped), [row.id])
            XCTAssertEqual(back.rows, [])
            await back.look(now: true, at: start + CameBack.underway + 2)
            await back.look(now: true, at: start + CameBack.underway + 3)
            let asked = await desk.listed
            XCTAssertEqual(asked - listed, 1, "nobody asks for ever")
        }
    }

    /// Nobody opens her talk any more, and the person believes that she has it.
    func testWhatCameBackIsFoundWithoutHerTalk() async throws {
        let room = room(), back = CameBack(desk, memory: TalkMemory(folder: folder))
        await room.look()
        await back.look(now: true)
        var listed = await desk.listed
        XCTAssertEqual(listed, 0, "nothing of this phone lies there, so nobody asks")
        await give("one", to: room)
        await give("two", to: room)
        await give("three", to: room)
        await back.look(now: true)
        XCTAssertEqual(back.rows, [], "what waits is no trouble")
        await desk.become(.back(.ended), room.held[0].id)
        await desk.become(.uncertain, room.held[1].id)
        await back.look()
        XCTAssertEqual(back.rows, [], "not at every turn")
        await back.look(at: .now + CameBack.pause + 1)
        XCTAssertEqual(back.rows.map(\.text), ["one", "two"])
        XCTAssertEqual(back.rows.map(\.why), [.ended, nil])
        XCTAssertEqual(back.rows.map(\.name), ["ada", "ada"])
        XCTAssertEqual(back.rows.first?.agent, agent)

        await desk.silent(true)
        await back.look(now: true)
        XCTAssertEqual(back.rows.count, 2, "a broken line says nothing")
        let stays = await back.putAway(try XCTUnwrap(back.rows.last))
        XCTAssertEqual(stays, .noAnswer, "the computer holds everything behind a doubt until it lets go of it")
        XCTAssertEqual(back.rows.count, 2)
        let gone = await back.putAway(try XCTUnwrap(back.rows.first))
        XCTAssertEqual(gone, .gone, "of one that came back nothing is left to be asked")
        XCTAssertEqual(back.rows.map(\.text), ["two"])
        await desk.silent(false)
        await back.look(now: true)
        XCTAssertEqual(back.rows.map(\.text), [], "the pending drop was confirmed")
        XCTAssertEqual(self.room().held.map(\.text), ["three"], "the phone keeps its words no more, and the others stay")
        listed = await desk.listed
        XCTAssertGreaterThan(listed, 0)
    }

    /// The computer says it for a day. Whoever opens the app on Sunday still has to hear of Friday.
    func testWhatCameBackStandsUntilThePersonPutsItAway() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.become(.back(.ended), room.held[0].id)
        await CameBack(desk, memory: TalkMemory(folder: folder)).look()
        await desk.forgetEverything()
        let later = CameBack(desk, memory: TalkMemory(folder: folder)), before = await desk.listed
        await later.look(at: .now + 3 * 86_400)
        XCTAssertEqual(later.rows.map(\.text), ["one"])
        XCTAssertEqual(later.rows.map(\.why), [.ended])
        XCTAssertEqual(later.rows.map(\.name), ["ada"])
        let after = await desk.listed
        XCTAssertEqual(before, after, "nothing is open any more, so nobody asks")
    }

    /// It came back while her talk was open: the talk knows why, and the Inbox has to say for whom it was.
    func testTheNameComesAlsoWhenTheOpenTalkHeardItFirst() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.become(.back(.cleared), room.held[0].id)
        await room.look()
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look()
        XCTAssertEqual(back.rows.map(\.name), ["ada"])
        XCTAssertEqual(back.rows.map(\.why), [.cleared])
        room.draft = "something else"
        room.save()
        await desk.forgetEverything()
        let later = CameBack(desk, memory: TalkMemory(folder: folder)), before = await desk.listed
        await later.look()
        XCTAssertEqual(later.rows.map(\.name), ["ada"], "the open talk has not written over it")
        let after = await desk.listed
        XCTAssertEqual(before, after, "nothing is left to be asked")
    }

    func testAPageKnowsThatSheGotAMessageOnIt() async {
        let room = room()
        await room.look()
        XCTAssertFalse(room.hasWritten)
        await give("one", to: room)
        XCTAssertTrue(room.hasWritten)
    }

    func testWhatSheHasReadIsOver() async {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.become(.sent, room.held[0].id)
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look(now: true)
        XCTAssertEqual(back.rows, [])
        let before = await desk.listed
        await back.look(now: true)
        let after = await desk.listed
        XCTAssertEqual(before, after)
    }

    /// The phone was away for three days, and nobody can say any more what became of it.
    func testWhatNobodyKnowsAnyMoreIsADoubt() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await desk.forgetEverything()
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look()
        XCTAssertEqual(back.rows, [], "not on the list yet, or not any more: too early to say")
        await back.look(at: .now + 7_300)
        XCTAssertEqual(back.rows.map(\.why), [nil], "nothing gives it to her any more, and the computer does not name it")
        await back.look(at: .now + 3 * 86_400)
        XCTAssertEqual(back.rows.map(\.text), ["one"])
        XCTAssertEqual(back.rows.map(\.why), [nil])
        await desk.silent(true)
        let gone = await back.putAway(try XCTUnwrap(back.rows.first), at: .now + 3 * 86_400)
        XCTAssertEqual(gone, .gone, "the computer has nothing to let go of")
    }

    /// An open talk holds the same messages and writes the same note.
    func testAnOpenTalkDoesNotBringBackWhatWasPutAway() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        await give("two", to: room)
        await desk.become(.back(.late), room.held[0].id)
        await room.look()
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look()
        let gone = await back.putAway(try XCTUnwrap(back.rows.first))
        XCTAssertEqual(gone, .gone)
        await desk.become(.back(.cleared), room.held[1].id)
        await back.look(now: true)
        room.draft = "something else"
        room.save()
        XCTAssertEqual(room.held.map(\.text), ["two"])
        XCTAssertEqual(room.held.map(\.fate), [.known(.back(.cleared))], "what the Inbox has heard holds here as well")
        let next = self.room()
        XCTAssertEqual(next.held.map(\.text), ["two"])
        XCTAssertEqual(next.held.map(\.name), ["ada"])
        XCTAssertEqual(next.draft, "something else")
    }

    /// Paired with the same computer once more: it would take a question for this message for one of a stranger, or for a new message.
    func testAMessageOfAnotherPairingIsADoubtAtOnce() async throws {
        let room = room()
        await room.look()
        await give("one", to: room)
        let anew = Desk(as: "phone-2"), back = CameBack(anew, memory: TalkMemory(folder: folder))
        await back.look()
        XCTAssertEqual(back.rows.map(\.text), ["one"])
        XCTAssertEqual(back.rows.map(\.why), [nil])
        let gone = await back.putAway(try XCTUnwrap(back.rows.first))
        XCTAssertEqual(gone, .gone)
        let (listed, dropped) = (await anew.listed, await anew.dropped)
        XCTAssertEqual(listed, 0)
        XCTAssertEqual(dropped, [])
    }

    func testAnOlderComputerIsSeldomAsked() async {
        TalkMemory(folder: folder).save(.init(kept: [.init(id: UUID(), text: "x", tried: true, keep: Keep(line: "[x]", seenMS: 0), until: .now, device: "phone-1", agent: agent, made: .now)]), for: TalkMemory.key(of: agent))
        await desk.beOld()
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look()
        await back.look(at: .now + CameBack.pause + 1)
        let listed = await desk.listed
        XCTAssertEqual(listed, 1)
    }
}

extension KeepingTests {
    private func missingRow(_ text: String = "line") async throws -> (TalkRoom, CameBack, CameBack.Row) {
        let talk = room()
        await talk.look()
        await desk.silent(true)
        await give(text, to: talk)
        talk.save()
        await desk.silent(false)
        let back = CameBack(desk, memory: TalkMemory(folder: folder))
        await back.look(now: true, at: .now + 90)
        return (talk, back, try XCTUnwrap(back.rows.first { $0.text == text }))
    }

    func testRemovalSilentThenSent() async throws { try await removeThenSent(restart: false) }
    func testRemovalRestartThenSent() async throws { try await removeThenSent(restart: true) }

    private func removeThenSent(restart: Bool) async throws {
        let (_, back, row) = try await missingRow()
        await desk.silent(true)
        _ = await back.putAway(row)
        XCTAssertEqual(back.rows.map(\.id), [row.id])
        XCTAssertEqual(TalkMemory(folder: folder).allKept().first?.isWantedBack, true)
        await desk.silent(false)
        await desk.given(row.id)
        let next = restart ? CameBack(desk, memory: TalkMemory(folder: folder)) : back
        await next.look(now: true)
        XCTAssertEqual(next.rows.map(\.id), [row.id])
        XCTAssertFalse(next.rows.first?.waitsForHerTalk ?? true)
        XCTAssertEqual(next.rows.first?.removal, .tooLate)
    }

    func testRemovalOpenTalkCannotOverwriteMarkOrRetry() async throws {
        let (talk, back, row) = try await missingRow()
        await desk.silent(true)
        _ = await back.putAway(row)
        talk.draft = "new draft"
        talk.save()
        XCTAssertEqual(TalkMemory(folder: folder).allKept().first?.isWantedBack, true)
        let requests = await desk.asked
        await desk.silent(false)
        await talk.look()
        let after = await desk.asked
        XCTAssertEqual(after, requests)
        XCTAssertEqual(talk.draft, "new draft")
        XCTAssertTrue(talk.held.isEmpty)
    }

    func testRemovalBegunStaysUntilDismissed() async throws {
        let (_, back, row) = try await missingRow()
        await desk.given(row.id)
        _ = await back.putAway(row)
        XCTAssertEqual(back.rows.map(\.id), [row.id])
        let next = CameBack(desk, memory: TalkMemory(folder: folder))
        await next.look(now: true)
        XCTAssertEqual(next.rows.map(\.id), [row.id])
    }
}

extension KeepingTests {
    func testRemovalWaitsThenDropped() async throws { try await removedWaits(restart: false, begun: false) }
    func testRemovalWaitsThenBegun() async throws { try await removedWaits(restart: false, begun: true) }
    func testRemovalRestartWaitsThenDropped() async throws { try await removedWaits(restart: true, begun: false) }
    func testRemovalRestartWaitsThenBegun() async throws { try await removedWaits(restart: true, begun: true) }

    private func removedWaits(restart: Bool, begun: Bool) async throws {
        let (_, back, row) = try await missingRow()
        await desk.silent(true)
        let result = await back.putAway(row)
        XCTAssertEqual(result, .noAnswer)
        await desk.silent(false)
        let keep = try XCTUnwrap(Keep(line: "[Written at 14:38]", seenMS: 0))
        _ = await desk.say(row.text, to: agent, id: row.id, files: [], keep: keep, now: false)
        let next = restart ? CameBack(desk, memory: TalkMemory(folder: folder)) : back
        if begun { await desk.whileListed { [desk] in await desk?.given(row.id) } }
        await next.look(now: true)
        XCTAssertEqual(next.rows.map(\.id), begun ? [row.id] : [])
        let calls = await desk.dropCalls
        XCTAssertEqual(calls, 1)
        await next.look(now: true)
        let later = await desk.dropCalls
        XCTAssertEqual(later, calls)
    }

    func testRemovalUntriedHasNoInboxRow() async throws {
        let memory = TalkMemory(folder: folder)
        let message = TalkMemory.Outgoing(text: "draft", keep: Keep(line: "line", seenMS: 0), device: desk.device, agent: agent)
        XCTAssertTrue(memory.save(.init(outgoing: message), for: TalkMemory.key(of: agent)))
        await desk.silent(true)
        let back = CameBack(desk, memory: memory)
        await back.look(now: true)
        XCTAssertTrue(back.rows.isEmpty)
    }

    func testRemovalConcurrentAnswersRemainSeparate() async throws {
        let (_, _, first) = try await missingRow()
        let (_, back, second) = try await missingRow("another")
        await desk.given(first.id)
        await desk.holdDrops(true)
        let pending = Task { await back.putAway(first) }
        for _ in 0..<100 where await desk.dropCalls == 0 { try await Task.sleep(for: .milliseconds(3)) }
        XCTAssertTrue(TalkMemory(folder: folder).allKept().contains { $0.id == first.id && $0.isWantedBack == true })
        await desk.holdDrops(false)
        let other = await back.putAway(second)
        let late = await pending.value
        XCTAssertEqual(late, .tooLate)
        XCTAssertEqual(other, .gone)
    }

    func testRemovalComputerChangeKeepsOutcomeInOldRoom() async throws {
        let (_, old, row) = try await missingRow()
        await desk.given(row.id)
        await desk.holdDrops(true)
        let pending = Task { await old.putAway(row) }
        for _ in 0..<100 where await desk.dropCalls == 0 { try await Task.sleep(for: .milliseconds(3)) }
        let current = CameBack(Desk(), memory: TalkMemory(folder: folder.appending(path: "second")))
        await desk.holdDrops(false)
        _ = await pending.value
        XCTAssertTrue(current.rows.isEmpty)
        XCTAssertEqual(old.rows.map(\.id), [row.id])
    }

    func testRemovalWriteFailureBeforeDrop() async throws {
        let (_, back, row) = try await missingRow()
        let memory = TalkMemory(folder: folder)
        let note = try memory.load(TalkMemory.key(of: agent))
        XCTAssertTrue(memory.clear())
        XCTAssertTrue(TalkMemory(folder: folder).save(note, for: TalkMemory.key(of: agent)))
        let answer = await back.putAway(row)
        XCTAssertEqual(answer, .notWritten)
        let calls = await desk.dropCalls
        XCTAssertEqual(calls, 0)
    }

    func testRemovalChangedDuringConfirmation() async throws {
        let (_, back, row) = try await missingRow()
        let memory = TalkMemory(folder: folder)
        XCTAssertTrue(memory.change(row.id, of: agent) { _ in false })
        let answer = await back.putAway(row)
        XCTAssertEqual(answer, .changed)
        XCTAssertTrue(memory.allKept().isEmpty)
    }

    func testRemovalReopenTalkNoResendNoDraft() async throws {
        let (_, back, row) = try await missingRow()
        await desk.silent(true)
        _ = await back.putAway(row)
        let reopened = room()
        reopened.draft = "keep me"
        await desk.silent(false)
        let requests = await desk.asked
        await reopened.look()
        let after = await desk.asked, dropped = await desk.dropped
        XCTAssertEqual(after, requests)
        XCTAssertTrue(dropped.contains(row.id))
        XCTAssertTrue(reopened.held.isEmpty)
        XCTAssertEqual(reopened.draft, "keep me")
    }
}

extension KeepingTests {
    private func mark(_ id: UUID) -> TalkMemory.Outgoing.Removed? { TalkMemory(folder: folder).allKept().first { $0.id == id }?.removed }

    /// The button stood there before the message was removed on another page.
    func testRemovalIsNotUndoneBySendNow() async throws {
        let talk = room(takesNow: true)
        await talk.look()
        await give("one", to: talk)
        let old = try XCTUnwrap(talk.held.first)
        XCTAssertTrue(talk.canSendNow(old))
        XCTAssertTrue(TalkMemory(folder: folder).change(old.id, of: agent) { ($0.isWantedBack, $0.removed) = (true, .init(isTooLate: false)); return true })
        let before = await desk.asked
        await talk.sendNow(old)
        let after = await desk.asked, typed = await desk.typed
        XCTAssertEqual(after, before)
        XCTAssertEqual(typed, [])
        XCTAssertEqual(mark(old.id), .init(isTooLate: false))
    }

    /// Her page shows the message before any list has named it. The row in the Inbox goes on saying that she has it.
    func testRemovalIsToldWhenHerPageShowsTheMessage() async throws {
        let (talk, back, row) = try await missingRow()
        await desk.silent(true)
        let answer = await back.putAway(row)
        XCTAssertEqual(answer, .noAnswer)
        talk.save()
        await desk.silent(false)
        await desk.given(row.id)
        await desk.add(row.text, at: 9_000, who: .me, said: row.id)
        await talk.look()
        XCTAssertEqual(mark(row.id), .init(isTooLate: true))
        await back.look(now: true)
        XCTAssertEqual(back.rows.map(\.removal), [.tooLate])
    }

    /// The computer has let go of it, so nothing of it is on the disk any more. Her open talk still held it as one without an answer.
    func testRemovalThatIsOverIsNotSaidByAnOpenTalk() async throws {
        let (talk, back, row) = try await missingRow()
        XCTAssertEqual(talk.outgoing?.id, row.id)
        let answer = await back.putAway(row)
        XCTAssertEqual(answer, .gone)
        let before = await desk.asked
        await talk.look()
        let after = await desk.asked
        XCTAssertEqual(after, before)
        XCTAssertNil(talk.outgoing)
        XCTAssertEqual(talk.held, [])
        XCTAssertEqual(talk.draft, "")
    }
}
