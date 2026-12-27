@testable import KovanKit
import ImageIO
import XCTest

/// One agent on a computer that keeps the rules of the contract: it types an id only once and remembers what
/// became of it. The tests decide how she is and when the line breaks.
private actor OneAgent: AgentSource {
    private(set) var typed: [String] = []
    private(set) var asked = 0
    private var results: [UUID: SayResult] = [:]
    private var items: [TalkItem] = []
    private var record = "r1"
    private var next: [SayResult] = []
    private var loseAnswers = 0
    private var error: Error?
    private var pageSize = 100
    private var doing: TalkWork?
    private var saysChanged = true
    private(set) var kept: [UUID: Data] = [:]
    private(set) var forgotten: [UUID] = []
    private(set) var went: [[UUID]] = []
    private(set) var askedForLimits = 0
    private(set) var now: [String] = []
    private(set) var nowIsTimed: [Bool] = []
    func sayNow(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult {
        nowIsTimed.append(TapTime.current.map { !$0.goesFirst } ?? false)
        now.append(text)
        return await say(text, to: agent, id: id, files: files)
    }
    private var takesFiles = true
    private var puts: [PutResult] = []

    private var holds = false
    private(set) var arriving: [UUID] = []

    func hold(_ now: Bool) { holds = now }
    func takeNoFiles() { takesFiles = false }
    func answerPuts(_ results: PutResult...) { puts = results }
    func loseFiles() { kept = [:] }
    func fileLimits() async throws -> FileLimits? {
        askedForLimits += 1
        return takesFiles ? FileLimits(limits: ["jpeg": 10_000_000, "png": 10_000_000, "pdf": 10_000_000, "text": 1_000], withWords: 2) : nil
    }
    func put(_ data: Data, name: String, id: UUID) async -> PutResult {
        arriving.append(id)
        while holds { try? await Task.sleep(for: .milliseconds(5)) }
        if !puts.isEmpty { return puts.removeFirst() }
        kept[id] = data
        return .there(SentFile(id: id, name: name, kind: FileForm.kind(of: data)!))
    }
    func forgetFile(_ id: UUID) async { forgotten.append(id); kept[id] = nil }
    func say(_ text: String, to agent: AgentID, id: UUID, files: [UUID]) async -> SayResult {
        guard files.allSatisfy({ kept[$0] != nil }) else { return .noFile }
        let result = await say(text, to: agent, id: id)
        if result == .sent { went.append(files) }
        return result
    }

    func add(_ text: String, who: TalkItem.Who = .agent, said: UUID? = nil) {
        items.append(TalkItem(id: "\(record)-\(items.count)", at: .now, who: who, body: .text(text, cut: false), said: said))
    }
    func does(_ work: TalkWork?) { doing = work }
    func newRecord(_ name: String) { record = name; items = [] }
    func refuseNext(_ result: SayResult) { next.append(result) }
    func loseNextAnswers(_ count: Int) { loseAnswers = count }
    func fail(_ error: Error?) { self.error = error }
    func changeQuietly() { saysChanged = false }
    func setPageSize(_ size: Int) { pageSize = size }

    func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }

    func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage {
        if let error { throw error }
        switch part {
        case .latest:
            return TalkPage(source: record, cursor: "\(record):\(items.count)", items: items.suffix(pageSize), more: items.count > pageSize, doing: doing)
        case .newer(let cursor):
            let place = cursor.split(separator: ":")
            guard place[0] == record else {
                if saysChanged { throw TalkError.changed }
                return TalkPage(source: record, cursor: "\(record):\(items.count)", items: items, more: false)
            }
            return TalkPage(source: record, cursor: "\(record):\(items.count)", items: Array(items.dropFirst(Int(place[1])!)), more: false, doing: doing)
        case .older(let id):
            let before = items.prefix { $0.id != id }
            return TalkPage(source: record, cursor: "", items: before.suffix(pageSize), more: before.count > pageSize)
        }
    }

    private var refusals: [SayResult] = []
    /// Said before the message is looked up, as the computer does it with a signature that it does not take.
    func refuseAnyNext(_ result: SayResult) { refusals.append(result) }

    func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult {
        asked += 1
        if !refusals.isEmpty { return refusals.removeFirst() }
        if results[id] == nil {
            if !next.isEmpty { return next.removeFirst() }
            typed.append(text)
            results[id] = .sent
        }
        if loseAnswers > 0 { loseAnswers -= 1; return .noAnswer }
        return results[id]!
    }

    func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw KovanError.notFound }
}

@MainActor
final class TalkRoomTests: XCTestCase {
    private let agent = AgentID(pin: "1.2.3", process: "70.99")
    private var folder: URL!
    private var her: OneAgent!

    override func setUp() async throws {
        folder = FileManager.default.temporaryDirectory.appending(path: "room-\(UUID().uuidString)", directoryHint: .isDirectory)
        her = OneAgent()
    }

    override func tearDown() async throws {
        try? FileManager.default.removeItem(at: folder)
    }

    private func room(_ state: PaneState = .idle) -> TalkRoom {
        let room = TalkRoom(agent: agent, source: her, memory: TalkMemory(folder: folder))
        room.update(reach: reach(), state: state)
        return room
    }

    private func reach(refusal: AgentReach.Refusal? = nil, asks: Bool = false) -> AgentReach {
        AgentReach(agent: agent, talk: true, refusal: refusal, asks: asks)
    }

    private func atWork(_ takesNow: Bool = true, asks: Bool = false) -> AgentReach { AgentReach(agent: agent, talk: true, asks: asks, takesNow: takesNow) }

    func testAMessageGoesInTheMiddleOfHerWorkOnlyWhenThePersonSaysSo() async {
        let room = room(.working)
        await room.look()
        room.draft = "stop at the third"
        await room.send()
        XCTAssertEqual(room.fate, .waiting(.working))
        XCTAssertFalse(room.canSendNow, "this computer does not say that it can")
        room.update(reach: atWork(), state: .working)
        XCTAssertTrue(room.canSendNow)
        await room.look()
        var typed = await her.typed
        XCTAssertEqual(typed, [], "by itself it waits as before")
        await room.sendNow()
        XCTAssertEqual(room.fate, .sent)
        XCTAssertFalse(room.canSendNow)
        await room.sendNow()
        typed = await her.typed
        let now = await her.now
        XCTAssertEqual([typed, now], [["stop at the third"], ["stop at the third"]], "once")
        let isTimed = await her.nowIsTimed
        XCTAssertEqual(isTimed, [true], "it is about this moment, and does not go an hour later")
        await her.add("stop at the third", who: .me, said: room.outgoing?.id)
        await room.look()
        room.draft = "and then rest"
        await room.send()
        await room.look()
        XCTAssertEqual(room.fate, .waiting(.working), "the word was for the one message")
    }

    func testTheTapAndItsOwnTryAtTheSameMomentAreOneMessage() async {
        let room = room(.working)
        await room.look()
        room.draft = "the blue one"
        await room.send()
        room.update(reach: atWork(), state: .working)
        async let own: Void = room.look()
        async let tap: Void = room.sendNow()
        async let second: Void = room.sendNow()
        _ = await (own, tap, second)
        let asked = await her.asked, typed = await her.typed
        XCTAssertEqual([asked, typed.count], [1, 1])
        XCTAssertEqual(room.fate, .sent)
        XCTAssertFalse(room.canSendNow, "only while it waits")
    }

    func testACommandIsNoMessageForTheMiddleOfHerWork() async {
        let room = room(.working)
        await room.look()
        room.draft = "/clear"
        await room.send()
        room.update(reach: atWork(), state: .working)
        XCTAssertFalse(room.canSendNow)
        await room.sendNow()
        let typed = await her.typed
        XCTAssertEqual(typed, [])
        XCTAssertEqual(room.fate, .waiting(.working))
    }

    func testNowNeverAnswersAQuestion() async {
        let room = room(.working)
        await room.look()
        room.draft = "go on"
        await room.send()
        room.update(reach: atWork(asks: true), state: .blocked)
        XCTAssertFalse(room.canSendNow)
        await room.sendNow()
        room.update(reach: atWork(), state: .working)
        // The question comes up between the glass and the computer: it says no, and the word is used up.
        await her.refuseNext(.notReady(.question))
        await room.look()
        XCTAssertEqual(room.fate, .waiting(.working))
        await room.sendNow()
        XCTAssertEqual(room.fate, .waiting(.question))
        await room.look()
        let typed = await her.typed
        XCTAssertEqual(typed, [])
        XCTAssertEqual(room.fate, .waiting(.working), "she works on, and it waits for a new word")
        XCTAssertTrue(room.canSendNow)
    }

    /// Somebody else's words stand in her queue, or the tap came too late: the computer says 'working' to a now as well.
    func testWorkingIsAnAnswerToNowToo() async {
        let room = room(.working)
        await room.look()
        room.draft = "later, then"
        await room.send()
        room.update(reach: atWork(), state: .working)
        await her.refuseNext(.notReady(.working))
        await room.sendNow()
        XCTAssertEqual(room.fate, .waiting(.working))
        await room.look()
        var typed = await her.typed
        XCTAssertEqual(typed, [], "it goes on waiting and does not hurry by itself")
        XCTAssertTrue(room.canSendNow, "the person may say so once more")
        room.update(reach: reach(), state: .idle)
        await room.look()
        typed = await her.typed
        let now = await her.now
        XCTAssertEqual([typed.count, now.count], [1, 1], "at rest it goes as any other")
    }

    func testALostAnswerToNowIsAskedForWithTheSameId() async {
        let room = room(.working)
        await room.look()
        room.draft = "one more thing"
        await room.send()
        room.update(reach: atWork(), state: .working)
        await her.loseNextAnswers(1)
        await room.sendNow()
        XCTAssertEqual(room.fate, .unsure)
        await room.look()
        let typed = await her.typed, now = await her.now
        XCTAssertEqual(typed, ["one more thing"])
        XCTAssertEqual(now.count, 1, "the second try only asks what became of it")
        XCTAssertEqual(room.fate, .sent)
    }

    /// Found by the seats that carry the page over to Android: the call never arrived, and the talk is opened again much later.
    func testATapIsOneTryAndNotAWishForLater() async {
        let room = room(.working)
        await room.look()
        room.draft = "stop"
        await room.send()
        room.update(reach: atWork(), state: .working)
        await her.refuseNext(.noAnswer)   // it was lost on the way there: nothing was typed
        await room.sendNow()
        XCTAssertEqual(room.fate, .unsure)
        await her.refuseNext(.notReady(.working))
        await room.look()
        let now = await her.now, typed = await her.typed
        XCTAssertEqual([now.count, typed.count], [1, 0], "nobody has tapped for the work of now")
        XCTAssertEqual(room.fate, .waiting(.working))
        XCTAssertTrue(room.canSendNow)
        await room.sendNow()
        XCTAssertEqual(room.fate, .sent)
    }

    func testTheCallSaysNowAndNothingElseIsNew() throws {
        let id = UUID(), plain = ComputerSource.message("a", to: agent, process: "70.99", id: id, files: [], now: false)
        var now = ComputerSource.message("a", to: agent, process: "70.99", id: id, files: [], now: true)
        XCTAssertNil(plain["now"], "an older computer hears what it has always heard")
        XCTAssertEqual(now.removeValue(forKey: "now") as? Bool, true)
        XCTAssertEqual(now as NSDictionary, plain as NSDictionary)
        func reach(_ word: String) throws -> AgentReach { try JSONDecoder().decode(AgentReach.self, from: Data(#"{"pin":"1.2.3","process":"70.99","talk":true\#(word)}"#.utf8)) }
        XCTAssertEqual(try [reach(#","now":true"#), reach(#","now":false"#), reach(#","now":1"#), reach(#","now":null"#), reach("")].map(\.takesNow), [true, false, false, false, false])
    }

    func testAFileGoesWithTheWordsAndNeverAlone() async throws {
        let room = room()
        XCTAssertEqual(room.placesLeft, 0, "nobody has said yet that files are taken")
        await room.look()
        await room.attach(Data("notes".utf8), name: "notes.txt", isPhoto: false)
        XCTAssertEqual(room.files.map(\.state), [.there])
        XCTAssertFalse(room.canSend, "a file without words")
        room.draft = "Read it"
        XCTAssertTrue(room.canSend)
        let id = room.files[0].id
        await room.send()
        let went = await her.went
        XCTAssertEqual(went, [[id]])
        XCTAssertEqual([room.files.isEmpty, room.outgoing?.files?.map(\.name) == ["notes.txt"]], [true, true])
    }

    func testTheWordsWaitForWhatWasChosenAndIsNotReadYet() async throws {
        let room = room()
        await room.look()
        room.draft = "Read it"
        let ids = room.expect(["a.txt", "b.txt", "c.txt"], isPhoto: false)
        XCTAssertEqual(ids.count, 2, "no more than the computer takes with one message")
        XCTAssertEqual(room.files.map(\.state), [.coming, .coming])
        XCTAssertEqual(room.placesLeft, 0)
        XCTAssertFalse(room.canSend, "the words would go without them, and nobody would say so")
        await room.send()
        XCTAssertNil(room.outgoing)

        await room.attach(Data("b".utf8), as: ids[1], isPhoto: false)
        XCTAssertEqual(room.files.map(\.state), [.coming, .there])
        XCTAssertFalse(room.canSend, "one of the two is still being read")
        await room.attach(Data("a".utf8), as: ids[0], isPhoto: false)
        XCTAssertTrue(room.canSend)
        await room.send()
        let went = await her.went
        XCTAssertEqual(went, [ids], "both, in the order of the choice")
    }

    func testWhatCannotBeReadOrWasTakenAwayGivesItsPlaceBack() async throws {
        let room = room()
        await room.look()
        room.draft = "Read it"
        let ids = room.expect(["a.txt", "b.txt"], isPhoto: false)
        await room.attach(nil, as: ids[0], isPhoto: false)
        XCTAssertEqual(room.files.map(\.id), [ids[1]])
        await room.detach(ids[1])
        await room.attach(Data("b".utf8), as: ids[1], isPhoto: false)
        XCTAssertEqual(room.files.count, 0, "the person took it away before it was read")
        XCTAssertTrue(room.canSend)
        let kept = await her.kept
        XCTAssertTrue(kept.isEmpty, "and it never left the phone")
    }

    func testWhatNoComputerTakesNeverLeavesThePhone() async throws {
        let room = room()
        await room.look()
        await room.attach(Data(repeating: 65, count: 1_001), name: "long.txt", isPhoto: false)
        await room.attach(Data([0, 1, 2]), name: "x.bin", isPhoto: false)
        XCTAssertEqual(room.files.map(\.state), [.failed(.tooLong), .failed(.wrongKind)])
        let kept = await her.kept
        XCTAssertTrue(kept.isEmpty)
        XCTAssertFalse(room.canRetry(room.files[0].id))
        room.draft = "Read it"
        XCTAssertFalse(room.canSend, "words never go without a file that the person still sees there")
        await room.attach(Data("a".utf8), name: "a.txt", isPhoto: false)
        XCTAssertEqual(room.files.count, 2, "no more than the computer takes with one message")
    }

    func testABrokenLineSendsTheSameFileAgain() async throws {
        let room = room()
        await room.look()
        await her.answerPuts(.noAnswer)
        await room.attach(Data("a".utf8), name: "a.txt", isPhoto: false)
        XCTAssertEqual(room.files.map(\.state), [.there])
        await her.answerPuts(.noRoom)
        await room.attach(Data("b".utf8), name: "b.txt", isPhoto: false)
        XCTAssertEqual(room.files.map(\.state), [.there, .failed(.noRoom)])
        XCTAssertTrue(room.canRetry(room.files[1].id), "the person can make room at the computer")
        await room.retry(room.files[1].id)
        XCTAssertEqual(room.files.map(\.state), [.there, .there])
        await her.answerPuts(.wrongKind)
        await room.detach(room.files[1].id)
        await room.attach(Data("c".utf8), name: "c.txt", isPhoto: false)
        XCTAssertFalse(room.canRetry(room.files[1].id), "the same file can never pass")
        let first = room.files[0].id
        await room.detach(first)
        let forgotten = await her.forgotten
        XCTAssertEqual(forgotten.last, first, "the computer throws it away at once")
    }

    func testAPictureLosesItsPlaceWhereverItWasChosen() async throws {
        let room = room()
        await room.look()
        await room.attach(try ContractTwoVectorTests.photoWithAPlace("public.jpeg"), name: "a.jpg", isPhoto: false)
        await room.attach(try ContractTwoVectorTests.photoWithAPlace("public.heic"), name: "b.heic", isPhoto: false)
        XCTAssertEqual(room.files.map(\.state), [.there, .there], "what an iPhone writes is a photo too")
        XCTAssertEqual(room.files.map(\.kind), [.jpeg, .jpeg])
        let kept = await her.kept
        XCTAssertEqual(kept.count, 2)
        for data in kept.values { XCTAssertNil(try ContractTwoVectorTests.facts(data)[kCGImagePropertyGPSDictionary]) }
    }

    func testAFileTakenAwayUnderWayIsTakenAwayThereToo() async throws {
        let room = room()
        await room.look()
        await her.hold(true)
        let first = Task { await room.attach(Data("a".utf8), name: "a.txt", isPhoto: false) }
        while await her.arriving.isEmpty { try await Task.sleep(for: .milliseconds(5)) }
        let second = Task { await room.attach(Data("b".utf8), name: "b.txt", isPhoto: false) }
        while room.files.count < 2 { try await Task.sleep(for: .milliseconds(5)) }
        try await Task.sleep(for: .milliseconds(100))
        let under = await her.arriving
        XCTAssertEqual(under, [room.files[0].id], "one after the other")
        let (one, two) = (room.files[0].id, room.files[1].id)
        await room.detach(two) // it has not left the phone
        await room.detach(one)
        await her.hold(false)
        await first.value
        await second.value
        let forgotten = await her.forgotten, all = await her.arriving
        XCTAssertEqual([forgotten, all], [[one], [one]])
        XCTAssertTrue(room.files.isEmpty)
    }

    func testAFileTakenAwayAfterALostAnswerIsTakenAwayThereToo() async throws {
        let room = room()
        await room.look()
        await her.answerPuts(.noAnswer)
        let way = Task { await room.attach(Data("a".utf8), name: "a.txt", isPhoto: false) }
        while await her.arriving.isEmpty { try await Task.sleep(for: .milliseconds(5)) }
        try await Task.sleep(for: .milliseconds(100)) // it waits for its second try
        let id = room.files[0].id
        await room.detach(id)
        await way.value
        let forgotten = await her.forgotten
        XCTAssertEqual(forgotten, [id], "it may have arrived")
    }

    /// Every try is over, and the file stands there as one that failed. It may lie at the computer all the same, and the person takes it away.
    func testAFailedFileThatMayHaveArrivedIsForgottenThereToo() async throws {
        for (result, isAsked) in [(PutResult.noAnswer, true), (.clock, true), (.tooLong, false), (.notAllowed, false)] {
            let room = room(), before = await her.forgotten.count
            await room.look()
            await her.answerPuts(result, result, result, result)
            await room.attach(Data("a".utf8), name: "a.txt", isPhoto: false)
            await her.answerPuts()
            let file = try XCTUnwrap(room.files.last)
            XCTAssertEqual(file.state, .failed(result))
            await room.detach(file.id)
            let forgotten = await her.forgotten.dropFirst(before)
            XCTAssertEqual(Array(forgotten), isAsked ? [file.id] : [], "\(result)")
        }
    }

    func testFilesStayWithTheDraftAndComeBackWithTheWords() async throws {
        let one = room(.working)
        await one.look()
        await one.attach(Data("a".utf8), name: "a.txt", isPhoto: false)
        let id = one.files[0].id
        let two = room(.working) // the app was ended in between
        XCTAssertEqual(two.files.map(\.id), [id])
        await two.look()
        two.draft = "Read it"
        await two.send()
        XCTAssertTrue(two.files.isEmpty, "they wait with the words")
        two.takeBack()
        XCTAssertEqual([two.files.map(\.id) == [id], two.draft == "Read it"], [true, true])
        await her.loseFiles()
        two.update(reach: reach(), state: .idle)
        await two.send()
        XCTAssertEqual(two.fate, .failed(.noFile))
        two.takeBack()
        XCTAssertEqual([two.files.isEmpty, two.draft == "Read it"], [true, true])
    }

    func testAnOlderComputerIsAskedOnce() async throws {
        await her.takeNoFiles()
        let room = room()
        await room.look()
        await room.look()
        let asked = await her.askedForLimits
        XCTAssertEqual([asked == 1, room.limits == nil, room.placesLeft == 0], [true, true, true])
    }

    func testWhatGoesOnIsShownOnlyWhenItIsCertain() async throws {
        let work = TalkWork(ran: 1, steps: [.init(tool: "Bash", title: "swift build")])
        await her.add("one")
        await her.does(work)
        let room = room(.working)
        XCTAssertNil(room.activity, "nothing was read yet")
        await room.look()
        XCTAssertEqual(room.activity, .work(work))
        await her.does(nil)
        await room.look()
        XCTAssertEqual(room.activity, .thinking)
        await her.does(work)
        await room.look()
        room.update(reach: reach(), state: .idle) // stopped in the middle: the record still ends with it
        XCTAssertNil(room.activity)
        room.update(reach: reach(asks: true), state: .working)
        XCTAssertNil(room.activity, "she waits for an answer")
        room.update(reach: nil, state: nil)
        XCTAssertNil(room.activity)
        room.update(reach: reach(), state: .working)
        await her.fail(KovanError.unreachable("no route"))
        await room.look()
        XCTAssertNil(room.activity, "an old reading is not now")
        XCTAssertEqual(room.doing, work)
    }

    /// On the sample hive: her work is seen while it goes on, and is gone when it has become an item.
    func testWhatSheDoesNowIsSeenAndGoesAway() async throws {
        final class Watch: @unchecked Sendable { var now = Date(timeIntervalSince1970: 1_800_000_000) }
        let watch = Watch(), agent = AgentID(pin: "sample.ios-builder", process: "sample.1")
        let source = try SampleSource(.bundled(), language: .en) { watch.now }
        let room = TalkRoom(agent: agent, source: source, memory: TalkMemory(folder: folder))
        await room.look()
        XCTAssertEqual(room.doing?.steps.map(\.title), ["xcodebuild test"])
        let before = room.items.count
        watch.now += 25
        await room.look()
        XCTAssertNil(room.doing)
        XCTAssertEqual(room.items.count, before + 2)
    }

    // MARK: writing

    func testAMessageGoesToAReadyAgentAndDisappearsWhenItIsInTheTalk() async {
        let room = room()
        await room.look()
        room.draft = "  Şu işi bitir, İzmir'i de ekle \n"
        await room.send()
        XCTAssertEqual(room.fate, .sent)
        XCTAssertEqual(room.draft, "")
        let id = room.outgoing!.id
        await her.add("Şu işi bitir, İzmir'i de ekle", who: .me, said: id)
        await room.look()
        XCTAssertNil(room.outgoing)
        XCTAssertNil(room.fate)
        let typed = await her.typed
        XCTAssertEqual(typed, ["Şu işi bitir, İzmir'i de ekle"])
    }

    func testWhileSheWorksTheMessageWaitsAndThenGoesOnce() async {
        let room = room(.working)
        room.draft = "later"
        await room.send()
        XCTAssertEqual(room.fate, .waiting(.working))
        await room.look()
        var asked = await her.asked
        XCTAssertEqual(asked, 0, "nothing is even tried while she works")
        room.update(reach: reach(), state: .idle)
        await room.look()
        XCTAssertEqual(room.fate, .sent)
        await room.look()
        asked = await her.asked
        XCTAssertEqual(asked, 1)
    }

    func testAQuestionClosesTheFieldAndHoldsAWaitingMessage() async {
        let room = room(.working)
        room.draft = "please wait, do not publish yet"
        await room.send()
        for (reach, state) in [(reach(asks: true), PaneState.idle), (reach(), .blocked)] {
            room.update(reach: reach, state: state)
            XCTAssertEqual(room.gate, .question)
            await room.look()
            XCTAssertEqual(room.fate, .waiting(.question))
            room.draft = "more"
            XCTAssertFalse(room.canSend)
        }
        let asked = await her.asked
        XCTAssertEqual(asked, 0)
    }

    func testTheComputerCanSayNotNowAndNothingIsLost() async {
        let room = room()
        await her.refuseNext(.notReady(.draft))
        room.draft = "hello"
        await room.send()
        XCTAssertEqual(room.fate, .waiting(.draft))
        XCTAssertTrue(room.canTakeBack)
        await room.look()
        XCTAssertEqual(room.fate, .sent)
        let typed = await her.typed
        XCTAssertEqual(typed, ["hello"])
    }

    func testALostAnswerIsAskedForAgainAndNeverTypedTwice() async {
        let room = room()
        await her.loseNextAnswers(3)
        room.draft = "once"
        await room.send()
        XCTAssertEqual(room.fate, .unsure)
        XCTAssertFalse(room.canTakeBack, "it may have arrived")
        for _ in 0..<3 { await room.look() }
        XCTAssertEqual(room.fate, .sent)
        let typed = await her.typed, asked = await her.asked
        XCTAssertEqual(typed, ["once"])
        XCTAssertEqual(asked, 4)
    }

    /// The computer says these two before it looks the message up: about the first try they say nothing.
    func testADoubtStaysADoubtWhenTheComputerRefusesTheSecondTry() async {
        for refusal in [SayResult.clock, .takenOff, .unsigned] {
            let room = room()
            await her.loseNextAnswers(1)
            room.draft = "once"
            await room.send()
            XCTAssertEqual(room.fate, .unsure)
            await her.refuseAnyNext(refusal)
            await room.look()
            XCTAssertEqual(room.fate, .unsure, "\(refusal)")
            XCTAssertFalse(room.canTakeBack, "it was typed: a second send would type it twice")
            XCTAssertEqual(self.room().fate, .uncertain, "over a restart as well")
            await room.look()
            XCTAssertEqual(room.fate, .sent)
            await her.add("once", who: .me, said: room.outgoing!.id)
            await room.look()
        }
        let typed = await her.typed
        XCTAssertEqual(typed, ["once", "once", "once"], "once for each of the two rooms")
    }

    func testAFirstTryThatTheComputerDoesNotKnowWaits() async {
        let room = room()
        await her.refuseNext(.takenOff)
        room.draft = "hello"
        await room.send()
        XCTAssertEqual(room.fate, .waiting(.unknown))
        XCTAssertEqual(self.room().draft, "hello", "nothing was typed, so it is a draft after a restart")
    }

    func testAfterEnoughTriesThePersonLooks() async {
        let room = room()
        await her.loseNextAnswers(1000)
        room.draft = "x"
        await room.send()
        for _ in 0..<(TalkRoom.patience + 5) { await room.look() }
        XCTAssertEqual(room.fate, .uncertain)
        let asked = await her.asked
        XCTAssertEqual(asked, TalkRoom.patience + 1)
        room.takeBack()
        XCTAssertEqual(room.draft, "x")
        XCTAssertTrue(room.mayBeRead, "she may have them already")
    }

    /// The app ends right behind the answer, before the talk has shown the words.
    func testWhatTheComputerHasConfirmedIsNoDoubtAfterARestart() async {
        let room = room()
        room.draft = "x"
        await room.send()
        XCTAssertEqual(room.fate, .sent)
        let next = self.room()
        XCTAssertNil(next.outgoing)
        XCTAssertNil(next.fate)
        XCTAssertEqual(next.draft, "")
    }

    func testARefusalKeepsTheText() async {
        for (result, failure) in [(SayResult.agentEnded, TalkRoom.Failure.ended), (.changed, .changed), (.badText, .badText), (.clock, .clock), (.unsigned, .unsigned)] {
            let room = room()
            await her.refuseNext(result)
            room.draft = "my text"
            await room.send()
            XCTAssertEqual(room.fate, .failed(failure))
            await room.look()
            XCTAssertEqual(room.fate, .failed(failure), "no second try by itself")
            room.draft = "and more"
            room.takeBack()
            XCTAssertEqual(room.draft, "my text\nand more")
            XCTAssertNil(room.outgoing)
            room.draft = ""
            room.save()
        }
        let typed = await her.typed
        XCTAssertEqual(typed, [])
    }

    func testARoomThatKnowsNothingYetIsClosed() async {
        let room = TalkRoom(agent: agent, source: her, memory: TalkMemory(folder: folder))
        room.draft = "too early"
        XCTAssertFalse(room.canSend)
        await room.send()
        let asked = await her.asked
        XCTAssertEqual(asked, 0)
        XCTAssertEqual(room.draft, "too early")
    }

    func testAMessageThatCannotBeNotedIsNotSent() async throws {
        let room = room()
        await room.look()
        try Data().write(to: folder) // a file stands where the folder should be: nothing can be saved
        room.draft = "typed, and forgotten after a restart"
        await room.send()
        XCTAssertEqual(room.fate, .failed(.notKept))
        await room.look()
        var asked = await her.asked
        XCTAssertEqual(asked, 0)
        try FileManager.default.removeItem(at: folder)
        room.takeBack()
        XCTAssertEqual(room.draft, "typed, and forgotten after a restart")
        await room.send()
        XCTAssertEqual(room.fate, .sent)
        asked = await her.asked
        XCTAssertEqual(asked, 1)
    }

    func testWhenSheIsGoneNothingIsSent() async {
        let room = room(.working)
        room.draft = "too late"
        await room.send()
        room.update(reach: nil, state: nil)
        XCTAssertEqual(room.gate, .ended)
        await room.look()
        XCTAssertEqual(room.fate, .failed(.ended))
        room.update(reach: reach(refusal: .split), state: .idle)
        XCTAssertEqual(room.gate, .readOnly(.split))
        room.update(reach: AgentReach(agent: .init(pin: "1.2.3", process: nil), talk: true), state: .idle)
        XCTAssertEqual(room.gate, .readOnly(.noProcess))
        let asked = await her.asked
        XCTAssertEqual(asked, 0)
    }

    // MARK: after a restart

    func testTheDraftIsThereAfterARestart() async {
        let first = room()
        first.draft = "half a sen"
        first.save()
        XCTAssertEqual(room().draft, "half a sen")
    }

    func testAMessageThatNeverLeftComesBackAsADraft() async {
        let first = room(.working)
        first.draft = "yesterday"
        await first.send()
        let second = room()
        XCTAssertEqual(second.draft, "yesterday")
        XCTAssertNil(second.outgoing)
        await second.look()
        let asked = await her.asked
        XCTAssertEqual(asked, 0, "it does not go by itself on another day")
    }

    func testAMessageWithAnOpenFateIsNotSentAgainAfterARestart() async {
        let first = room()
        await her.loseNextAnswers(1)
        first.draft = "once"
        await first.send()
        XCTAssertEqual(first.fate, .unsure)
        let second = room()
        XCTAssertEqual(second.fate, .uncertain)
        await second.look()
        let asked = await her.asked
        XCTAssertEqual(asked, 1)
        await her.add("once", who: .me, said: second.outgoing!.id)
        await second.look()
        XCTAssertNil(second.outgoing, "the talk shows that it arrived")
        XCTAssertNil(room().outgoing)
    }

    func testAnotherRunHasItsOwnDraft() async {
        let first = room()
        first.draft = "for her"
        first.save()
        let other = TalkRoom(agent: .init(pin: "1.2.3", process: "71.5"), source: her, memory: TalkMemory(folder: folder))
        XCTAssertEqual(other.draft, "")
    }

    /// The rights of the file stand for the locked phone.
    func testALockedPhoneLosesNothing() async throws {
        let first = room()
        first.draft = "first"
        first.save()
        let file = folder.appending(path: try FileManager.default.contentsOfDirectory(atPath: folder.path)[0]).path
        try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: file)
        let second = room()
        second.draft = "second"
        await second.look()
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file)
        await second.look()
        XCTAssertEqual(second.draft, "first\nsecond")
        XCTAssertEqual(room().draft, "first\nsecond")
    }

    func testWordsBesideANoteThatCannotBeReadAreSaidToBeUnsaved() async throws {
        let first = room()
        first.draft = "first"
        first.save()
        let file = folder.appending(path: try FileManager.default.contentsOfDirectory(atPath: folder.path)[0]).path
        try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: file)
        let second = room()
        second.draft = "second"
        second.save()
        XCTAssertTrue(second.notSaved)
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file)
        second.save()
        XCTAssertFalse(second.notSaved)
    }

    /// The hive keeps her page in one tab, and the Inbox opens her in another.
    func testTwoPagesOfOneAgentHaveOneRoom() async {
        let memory = TalkMemory(folder: folder), another = AgentID(pin: "1.2.3", process: "71.5")
        var older: TalkRoom? = .of(agent, source: her, memory: memory)
        older?.draft = "words"
        let newer = TalkRoom.of(agent, source: her, memory: TalkMemory(folder: folder))
        XCTAssertTrue(older === newer)
        XCTAssertFalse(newer === TalkRoom.of(another, source: her, memory: memory))
        XCTAssertFalse(newer === TalkRoom.of(agent, source: her, memory: TalkMemory(folder: folder.appending(path: "another computer"))))
        // When no page holds it any more it is gone, and the next one reads the note.
        newer.save()
        older = nil
        weak var last: TalkRoom?
        do { let room = TalkRoom.of(another, source: her, memory: memory); last = room }
        XCTAssertNil(last)
    }

    /// The computer was opened anew meanwhile: the way of the older page may lead nowhere.
    func testANewerPageBringsItsOwnWayToTheComputer() async {
        let memory = TalkMemory(folder: folder), gone = OneAgent()
        await gone.fail(KovanError.unreachable(""))
        let older = TalkRoom.of(agent, source: gone, memory: memory)
        await older.look()
        XCTAssertNotEqual(older.phase, .ready)
        let newer = TalkRoom.of(agent, source: her, memory: memory)
        newer.update(reach: reach(), state: .idle)
        await newer.look()
        XCTAssertEqual(newer.phase, .ready)
        newer.draft = "x"
        await newer.send()
        let typed = await her.typed, lost = await gone.typed
        XCTAssertEqual([typed, lost], [["x"], []])
    }

    /// A command that waited is not meant any more by whoever opens her page anew, also when another tab still holds the first one.
    func testACommandOfTheOlderPageDoesNotGoForTheNewerOne() async {
        let memory = TalkMemory(folder: folder), older = TalkRoom.of(agent, source: her, memory: memory)
        older.update(reach: atWork(), state: .working)
        await older.look()
        older.draft = "/clear"
        await older.send()
        XCTAssertEqual(older.fate, .waiting(.working))
        let newer = TalkRoom.of(agent, source: her, memory: memory)
        newer.update(reach: reach(), state: .idle)
        await newer.look()
        let typed = await her.typed
        XCTAssertEqual(typed, [])
        XCTAssertEqual(newer.draft, "/clear", "the person decides")
        withExtendedLifetime(older) {}
    }

    /// Whoever leaves her page while it reads sends nothing by that.
    func testAPageThatWentAwaySendsNothing() async {
        let room = room(.working)
        await room.look()
        room.draft = "x"
        await room.send()
        room.update(reach: reach(), state: .idle)
        let look = Task { await room.look() }
        look.cancel()
        await look.value
        var asked = await her.asked
        XCTAssertEqual(asked, 0)
        XCTAssertEqual(room.outgoing?.tried, false)
        await room.look()
        asked = await her.asked
        XCTAssertEqual(asked, 1)
    }

    /// Loaded behind the lock, unlocked, and saved before the next look: the open message must survive.
    func testASaveRightAfterTheUnlockKeepsTheOldNote() async throws {
        let first = room()
        await her.loseNextAnswers(1)
        first.draft = "on its way"
        await first.send()
        let file = folder.appending(path: try FileManager.default.contentsOfDirectory(atPath: folder.path)[0]).path
        try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: file)
        let second = room()
        second.draft = "second"
        XCTAssertFalse(second.canSend, "an older message may stand in the note")
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file)
        second.save()
        let third = room()
        XCTAssertEqual(third.outgoing?.id, first.outgoing?.id)
        XCTAssertEqual(third.fate, .uncertain)
        XCTAssertEqual(third.draft, "second")
    }

    // MARK: reading

    func testItOpensAtTheFirstThingIHaveNotRead() async {
        await her.add("one")
        let first = room()
        await first.look()
        XCTAssertNil(first.firstUnread, "a first visit has no mark")
        first.seen("r1-0")
        first.save()
        await her.add("mine", who: .me)
        await her.add("two")
        await her.add("three")
        let second = room()
        await second.look()
        XCTAssertEqual(second.firstUnread, "r1-2", "my own words are not news to me")
        second.seen("r1-3")
        second.seen("r1-1")
        second.save()
        await her.add("four")
        await second.look()
        XCTAssertEqual(second.firstUnread, "r1-2", "the mark keeps its place while the talk is open")
        let third = room()
        await third.look()
        XCTAssertEqual(third.firstUnread, "r1-4", "scrolling back does not make read things new")
    }

    func testTwoTalksAreNeverJoined() async {
        await her.add("old")
        let room = room()
        await room.look()
        room.seen("r1-0")
        await her.newRecord("r2")
        await her.add("new")
        await room.look()
        XCTAssertEqual(room.items.map(\.id), ["r2-0"])
        XCTAssertNil(room.firstUnread)
        await her.changeQuietly() // a page of another record, without the error
        await her.newRecord("r3")
        await her.add("newest")
        await room.look()
        XCTAssertEqual(room.items.map(\.id), ["r3-0"])
    }

    func testOlderItemsComeBeforeWithoutRepeats() async {
        await her.setPageSize(2)
        for text in ["1", "2", "3", "4", "5"] { await her.add(text) }
        let room = room()
        await room.look()
        XCTAssertEqual(room.items.map(\.id), ["r1-3", "r1-4"])
        XCTAssertTrue(room.more)
        await room.readOlder()
        await room.readOlder()
        XCTAssertEqual(room.items.map(\.id), ["r1-0", "r1-1", "r1-2", "r1-3", "r1-4"])
        XCTAssertFalse(room.more)
    }

    func testABrokenLineKeepsWhatWasReadWithItsTime() async {
        await her.add("one")
        let room = room()
        await room.look()
        let time = room.readAt
        await her.fail(KovanError.unreachable("no route"))
        await room.look()
        guard case .broken = room.phase else { return XCTFail("\(room.phase)") }
        XCTAssertEqual(room.items.count, 1)
        XCTAssertEqual(room.readAt, time)
        await her.fail(nil)
        await room.look()
        XCTAssertEqual(room.phase, .ready)
        await her.fail(TalkError.noTalk)
        await room.look()
        XCTAssertEqual(room.phase, .noTalk)
    }

    /// The computer fell silent before her talk was read. The field is empty as soon as I send: my words must stand somewhere.
    func testMyWordsStandThereThoughTheTalkWasNeverRead() async {
        let room = room()
        XCTAssertTrue(room.isBlank)
        await her.fail(KovanError.unreachable("silent"))
        await room.look()
        XCTAssertTrue(room.isBlank, "nothing of anybody: the page says why")
        await her.loseNextAnswers(1)
        room.draft = "are you there"
        await room.send()
        XCTAssertEqual(room.fate, .unsure)
        XCTAssertFalse(room.isBlank)
    }

    func testTheFirstWordsToSomebodyNewStandThereWhileTheyWait() async {
        let room = room()
        await room.look()
        XCTAssertTrue(room.isBlank)
        await her.refuseNext(.notReady(.draft))
        room.draft = "hello"
        await room.send()
        XCTAssertEqual(room.fate, .waiting(.draft))
        XCTAssertFalse(room.isBlank)
    }

    /// A message of before, whose fate nobody knows, does not come before the talk: the page would open at the wrong place.
    func testAnOldMessageWaitsForTheTalk() async {
        let first = room()
        await her.loseNextAnswers(1)
        first.draft = "old"
        await first.send()
        let again = room()
        XCTAssertEqual(again.fate, .uncertain)
        XCTAssertTrue(again.isBlank)
        await her.fail(KovanError.unreachable("silent"))
        await again.look()
        XCTAssertFalse(again.isBlank, "the talk does not come now")
    }

    /// Her pane is another one's now. The computer has just said so: it is not silent.
    func testAnAgentThatIsGoneIsNoSilentComputer() async {
        await her.add("one")
        let room = room()
        await room.look()
        await her.fail(TalkError.changed)
        await room.look()
        XCTAssertEqual(room.phase, .noTalk)
        XCTAssertEqual(room.items.count, 1, "what was read stays")
    }

    func testTwoLooksNeverRunAtOnceAndASendWaitsForThem() async {
        let room = room()
        room.draft = "one"
        async let a: Void = room.look()
        async let b: Void = room.look()
        async let c: Void = room.send()
        _ = await (a, b, c)
        await room.look()
        let typed = await her.typed
        XCTAssertEqual(typed, ["one"])
        XCTAssertEqual(room.fate, .sent)
    }
}
