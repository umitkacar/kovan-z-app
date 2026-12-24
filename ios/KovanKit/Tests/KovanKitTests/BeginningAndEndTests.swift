@testable import KovanKit
import XCTest

/// The two pages that start and end an agent, against a computer whose words are written down before.
@MainActor
final class BeginningAndEndTests: XCTestCase {
    private actor Desk: AgentSource {
        struct Closed: Equatable { let seen: String, id: UUID }
        var folders: [Project]
        var isSilent = false, isOld = false, isLocked = false
        var starts: [BeginResult] = [], ends: [CloseResult] = []
        private(set) var began: [(project: String, id: UUID)] = []
        private(set) var closed: [Closed] = []
        init(asks: Bool? = true) { folders = [Desk.folder("garden", asks), Desk.folder("shelf", true)] }
        static func folder(_ name: String, _ asks: Bool?) -> Project { Project(id: name, name: name, place: "~/" + name, agents: 0, last: nil, asks: asks) }
        func set(asks: Bool?) { folders[0] = Desk.folder("garden", asks) }
        func remove(_ name: String) { folders.removeAll { $0.id == name } }
        func set(silent: Bool) { isSilent = silent }
        func set(old: Bool) { isOld = old }
        func set(locked: Bool) { isLocked = locked }
        func say(_ starts: [BeginResult]) { self.starts = starts }
        func say(_ ends: [CloseResult]) { self.ends = ends }

        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
        func projects() async throws -> [Project] {
            if isOld { throw TasksError.oldHost }
            if isLocked { throw TasksError.unsigned }
            if isSilent { throw KovanError.unreachable("gone") }
            return folders
        }
        func begin(in project: String, id: UUID) async -> BeginResult {
            began.append((project, id))
            return starts.isEmpty ? .noAnswer : starts.removeFirst()
        }
        func close(_ agent: AgentID, seen: String, id: UUID) async -> CloseResult {
            closed.append(Closed(seen: seen, id: id))
            return ends.isEmpty ? .noAnswer : ends.removeFirst()
        }
    }

    private let her = HiveTask.Agent(name: "kovan-garden", pin: "1.2.3", process: "70.99")

    // MARK: A new one

    func testOneTapStartsHerWhereSheAsks() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await desk.say([BeginResult.began(her)])
        await page.look(last: "gone long ago")
        XCTAssertEqual([page.phase == .ready, page.chosen == "garden"], [true, true], "the folder of the last time is gone: the first one")
        await page.start()
        XCTAssertEqual(page.phase, .began(her))
        await page.start()
        page.choose("shelf")
        let calls = await desk.began
        XCTAssertEqual(calls.map(\.project), ["garden"], "a second tap starts nobody")
        XCTAssertEqual(page.phase, .began(her))
    }

    func testWhereSheWouldNotAskTheFirstTapOnlySaysSo() async {
        for asks in [false, nil] as [Bool?] {
            let desk = Desk(asks: asks), page = Beginning(desk, pause: .zero)
            await desk.say([BeginResult.began(her)])
            await page.look(last: nil)
            await page.start()
            XCTAssertEqual(page.phase, .warns)
            var calls = await desk.began.count
            XCTAssertEqual(calls, 0)
            await page.start()
            XCTAssertEqual(page.phase, .began(her))
            calls = await desk.began.count
            XCTAssertEqual(calls, 1)
        }
    }

    func testAYesCountsForTheWordThatStoodThere() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await desk.set(asks: nil)
        await page.start()
        XCTAssertEqual(page.phase, .warns, "the glass said that she asks, the computer says it no more")
        XCTAssertEqual(page.target?.asks, .some(nil))
        await desk.set(asks: false)
        await page.start()
        XCTAssertEqual(page.phase, .warns, "the yes was for another word")
        page.choose("shelf")
        page.choose("garden")
        XCTAssertEqual(page.phase, .ready, "another choice takes the yes back")
        await page.start()
        XCTAssertEqual(page.phase, .warns)
        let calls = await desk.began.count
        XCTAssertEqual(calls, 0)
    }

    /// Found by the seats that carry the page over to Android: the first call is signed as well, and the page blamed the computer.
    func testWhatThePhoneCannotSignIsNotTheComputersSilence() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await desk.set(locked: true)
        await page.look(last: nil)
        XCTAssertEqual(page.phase, .failed(.unsigned))
        await desk.set(locked: false)
        await page.look(last: nil)
        XCTAssertEqual(page.phase, .ready)
        await desk.set(locked: true)
        await page.start()
        XCTAssertEqual(page.phase, .failed(.unsigned), "nothing was sent, and the page can say so for certain")
        await desk.set(locked: false)
        await page.start()   // the word is lost: now she may run
        XCTAssertEqual(page.phase, .unsure)
        await desk.set(locked: true)
        await page.start()
        XCTAssertEqual(page.phase, .unsure, "about the start before it says nothing")
    }

    func testADoubtOutlivesAPull() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await page.start()
        XCTAssertEqual(page.phase, .unsure)
        await page.look(last: page.chosen)
        XCTAssertEqual(page.phase, .unsure, "the folders were read anew, and nobody knows more of her")
        await desk.set(silent: true)
        await page.look(last: page.chosen)
        XCTAssertEqual(page.phase, .unsure)
        await desk.set(silent: false)
        page.choose("shelf")
        XCTAssertEqual(page.phase, .ready, "there nothing was started")
        page.choose("garden")
        XCTAssertEqual(page.phase, .unsure)
        await desk.say([BeginResult.began(her)])
        await page.start()
        XCTAssertEqual(page.phase, .began(her))
        let ids = await Set(desk.began.map(\.id))
        XCTAssertEqual(ids.count, 1, "one wish, one agent")
    }

    /// Found by the reader: the computer had said that nobody was started, and a pull made a doubt of it again.
    func testACertainNoEndsTheDoubt() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await desk.say([BeginResult.noAnswer, .tooMany, .clock])
        await page.look(last: nil)
        await page.start()
        XCTAssertEqual(page.phase, .failed(.tooMany))
        await page.look(last: page.chosen)
        XCTAssertEqual(page.phase, .ready)
        await page.start()
        XCTAssertEqual(page.phase, .failed(.clock), "about this try alone, and there is no other one in doubt")
    }

    func testEachFolderHasADoubtOfItsOwn() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await page.start()   // garden: nobody knows
        page.choose("shelf")
        await desk.say([BeginResult.tooMany])
        await page.start()
        XCTAssertEqual(page.phase, .failed(.tooMany))
        page.choose("garden")
        XCTAssertEqual(page.phase, .unsure, "what the shelf said is not about the garden")
        await desk.say([BeginResult.began(her)])
        await page.start()
        let ids = await Set(desk.began.filter { $0.project == "garden" }.map(\.id))
        XCTAssertEqual(ids.count, 1, "a new id could have started a second one there")
    }

    /// Found by the seats that carry the page over to Android: the doubt went with the page.
    func testADoubtOutlivesThePage() async {
        let desk = Desk(), drafts = Beginnings(in: nil)
        let page = Beginning(desk, drafts: drafts, pause: .zero)
        await page.look(last: nil)
        await page.start()
        XCTAssertEqual(page.phase, .unsure)
        let again = Beginning(desk, drafts: drafts, pause: .zero)
        await again.look(last: nil)
        XCTAssertEqual(again.phase, .unsure)
        await desk.say([BeginResult.began(her)])
        await again.start()
        XCTAssertEqual(again.phase, .began(her))
        let ids = await Set(desk.began.map(\.id))
        XCTAssertEqual(ids.count, 1, "one wish, one agent")
        let next = Beginning(desk, drafts: drafts, pause: .zero)
        await next.look(last: nil)
        XCTAssertEqual(next.phase, .ready, "she has begun: the next one is another wish")
    }

    /// The computer gives the same agent for the same id. Hours later that is one who has ended, not a new one.
    func testAnOldDoubtIsNotForTheNextPage() async {
        let start = Date.now
        var passed: TimeInterval = 0
        let desk = Desk(), drafts = Beginnings(in: nil, now: { start + passed })
        let page = Beginning(desk, drafts: drafts, pause: .zero)
        await page.look(last: nil)
        await page.start()
        passed = Beginnings.doubt
        await page.look(last: nil)
        XCTAssertEqual(page.phase, .unsure, "under an open page the id stays")
        let later = Beginning(desk, drafts: drafts, pause: .zero)
        await later.look(last: nil)
        XCTAssertEqual(later.phase, .ready)
        await later.start()
        let ids = await Set(desk.began.map(\.id))
        XCTAssertEqual(ids.count, 2)
    }

    func testWhoClosesThePageWhileItIsSentFindsTheDoubt() async {
        let desk = Desk(), drafts = Beginnings(in: nil)
        let page = Beginning(desk, drafts: drafts, pause: .milliseconds(200))
        await page.look(last: nil)
        let sending = Task { await page.start() }
        while await desk.began.isEmpty { await Task.yield() }
        let again = Beginning(desk, drafts: drafts, pause: .zero)
        await again.look(last: nil)
        XCTAssertEqual(again.phase, .unsure, "it is on its way, and nobody has the word yet")
        await sending.value
    }

    /// Found by the reader: the closed page ends last, without a word, and wrote the doubt back.
    func testAClosedPageDoesNotBringTheDoubtBack() async {
        let desk = Desk(), drafts = Beginnings(in: nil)
        await desk.say([BeginResult.noAnswer, .began(her)])
        let closed = Beginning(desk, drafts: drafts, pause: .milliseconds(200))
        await closed.look(last: nil)
        let sending = Task { await closed.start() }
        while await desk.began.isEmpty { await Task.yield() }
        let again = Beginning(desk, drafts: drafts, pause: .zero)
        await again.look(last: nil)
        await again.start()
        XCTAssertEqual(again.phase, .began(her))
        await sending.value
        XCTAssertEqual(closed.phase, .unsure, "its own tries had no answer")
        let next = Beginning(desk, drafts: drafts, pause: .zero)
        await next.look(last: nil)
        XCTAssertEqual(next.phase, .ready)
    }

    /// Found by the seats that carry the page over to Android: iOS may end the app while the person looks for her in the hive.
    func testADoubtOutlivesTheApp() async throws {
        let name = "begins.\(UUID())", disk = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { disk.removePersistentDomain(forName: name) }
        let start = Date.now, desk = Desk(asks: false)
        let page = Beginning(desk, drafts: Beginnings(in: disk, now: { start }), pause: .zero)
        await page.look(last: nil)
        await page.start()
        XCTAssertEqual(page.phase, .warns)
        await page.start()
        XCTAssertEqual(page.phase, .unsure)
        let again = Beginning(desk, drafts: Beginnings(in: disk, now: { start + 599 }), pause: .zero)
        await again.look(last: nil)
        XCTAssertEqual(again.phase, .unsure, "the app was begun anew")
        await desk.say([BeginResult.began(her)])
        await again.start()
        XCTAssertEqual(again.phase, .began(her), "the yes to the same word counts as well")
        let ids = await Set(desk.began.map(\.id))
        XCTAssertEqual(ids.count, 1)
        XCTAssertNil(disk.object(forKey: Beginnings.key(desk.computer)), "nothing is left of it")
    }

    func testADoubtStandsOnTheDiskBeforeTheFirstTryHasItsWord() async throws {
        let name = "begins.\(UUID())", disk = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { disk.removePersistentDomain(forName: name) }
        let desk = Desk(), page = Beginning(desk, drafts: Beginnings(in: disk), pause: .milliseconds(200))
        await page.look(last: nil)
        let sending = Task { await page.start() }
        while await desk.began.isEmpty { await Task.yield() }
        let again = Beginning(desk, drafts: Beginnings(in: disk), pause: .zero)
        await again.look(last: nil)
        XCTAssertEqual(again.phase, .unsure)
        await sending.value
    }

    func testAClockThatWasTurnedBackTellsNoAge() async throws {
        let name = "begins.\(UUID())", disk = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { disk.removePersistentDomain(forName: name) }
        let start = Date.now, desk = Desk()
        let page = Beginning(desk, drafts: Beginnings(in: disk, now: { start }), pause: .zero)
        await page.look(last: nil)
        await page.start()
        let later = Beginning(desk, drafts: Beginnings(in: disk, now: { start - 3600 }), pause: .zero)
        await later.look(last: nil)
        XCTAssertEqual(later.phase, .ready)
    }

    func testADoubtIsNoYesForAnotherWord() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await page.start()
        XCTAssertEqual(page.phase, .unsure)
        let before = await desk.began.count
        await desk.set(asks: false)
        await page.look(last: page.chosen)   // now the glass says that she would not ask, and nobody has said yes to that
        await page.start()
        XCTAssertEqual(page.phase, .warns)
        let after = await desk.began.count
        XCTAssertEqual(after, before)
        await desk.say([BeginResult.began(her)])
        await page.start()
        XCTAssertEqual(page.phase, .began(her))
        let ids = await Set(desk.began.map(\.id))
        XCTAssertEqual(ids.count, 1, "the first one may run already: a new id would start a second")
    }

    func testAFolderThatHasGoneStartsNobodyElsewhere() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await desk.remove("garden")
        await page.start()
        XCTAssertEqual(page.phase, .failed(.noProject))
        XCTAssertNil(page.target)
        let calls = await desk.began.count
        XCTAssertEqual(calls, 0)
    }

    func testALostAnswerNeverStartsTwo() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await desk.say([BeginResult.noAnswer, .noAnswer, .unsigned, .notAllowed, .clock, .began(her)])
        await page.start()
        XCTAssertEqual(page.phase, .unsure)
        await page.start()
        XCTAssertEqual(page.phase, .began(her), "a refusal at the door says nothing about the try before")
        let ids = await Set(desk.began.map(\.id)), count = await desk.began.count
        XCTAssertEqual([ids.count, count], [1, 6])
    }

    /// The computer had answered each time, and the page said that it was not there.
    func testAComputerWhoseKovanFailsIsNotCalledSilent() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await desk.say([BeginResult.kovanFailed, .kovanFailed, .kovanFailed, .kovanFailed, .noAnswer, .noAnswer, .noClaude])
        await page.start()
        XCTAssertEqual(page.phase, .unsure, "it may have been too slow only")
        XCTAssertTrue(page.kovanFailed)
        await page.start()
        XCTAssertEqual(page.phase, .unsure)
        XCTAssertFalse(page.kovanFailed, "the last word was none at all")
        await page.start()
        XCTAssertEqual(page.phase, .failed(.noClaude))
        XCTAssertFalse(page.kovanFailed)
        let ids = await Set(desk.began.map(\.id)), count = await desk.began.count
        XCTAssertEqual([ids.count, count], [1, 7], "all of it is one start")
        await desk.say([BeginResult.kovanFailed, .began(her)])
        await page.start()
        XCTAssertEqual(page.phase, .began(her))
        XCTAssertFalse(page.kovanFailed)
    }

    func testWhoeverCouldNotBeNamedIsAskedForWithTheSameId() async {
        for (words, end) in [([.began(nil), .began(her)], .began(her)), ([.began(nil), .noAnswer, .noAnswer], .began(nil)),
                             ([.began(nil), .began(nil), .began(nil)], .began(nil))] as [([BeginResult], Beginning.Phase)] {
            let desk = Desk(), page = Beginning(desk, pause: .zero)
            await page.look(last: nil)
            await desk.say(words)
            await page.start()
            XCTAssertEqual(page.phase, end, "she runs, and that is not taken back")
            let ids = await Set(desk.began.map(\.id)), count = await desk.began.count
            XCTAssertEqual([ids.count, count], [1, words.count])
        }
    }

    func testAnotherFolderIsAnotherStart() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await desk.say([BeginResult.tooMany, .began(her)])
        await page.start()
        XCTAssertEqual(page.phase, .failed(.tooMany))
        page.choose("shelf")
        await page.start()
        let calls = await desk.began
        XCTAssertEqual(calls.map(\.project), ["garden", "shelf"])
        XCTAssertNotEqual(calls[0].id, calls[1].id)
    }

    func testAComputerThatIsOldOrSilentSaysSo() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await desk.set(old: true)
        await page.look(last: nil)
        XCTAssertEqual(page.phase, .oldHost)
        await desk.set(old: false)
        await desk.set(silent: true)
        await page.look(last: nil)
        XCTAssertEqual(page.phase, .silent)
        await desk.set(silent: false)
        await page.look(last: nil)
        await desk.set(silent: true)
        await page.start()
        XCTAssertEqual(page.phase, .failed(.noAnswer), "nothing was started: the folder could not be read anew")
        let calls = await desk.began.count
        XCTAssertEqual(calls, 0)
    }

    // MARK: Her end

    private final class Watch: @unchecked Sendable {
        private let lock = NSLock()
        private var date = Date(timeIntervalSince1970: 1_800_000_000)
        var now: Date { lock.withLock { date } }
        func pass(_ seconds: TimeInterval) { lock.withLock { date += seconds } }
    }
    private let watch = Watch()
    private func card(_ seen: String = "rests") -> Ending {
        let card = Ending(now: { [watch] in watch.now }, pause: .zero)
        card.ask(seen)
        watch.pass(Ending.settling)
        return card
    }

    func testSheIsClosedAsThePersonSawHer() async {
        let desk = Desk(), card = card("rests at 7")
        await desk.say([CloseResult.closed])
        card.show("rests at 7")
        let took = await card.end(her.id, from: desk)
        XCTAssertTrue(took)
        XCTAssertEqual(card.phase, .over)
        let again = await card.end(her.id, from: desk)
        XCTAssertFalse(again)
        let seen = await desk.closed.map(\.seen)
        XCTAssertEqual(seen, ["rests at 7"])
    }

    /// Rest looks like rest: a question, a program behind her, and work that is over again have each another word.
    func testWhenSomethingHappensTheButtonGoes() async {
        for now in ["asks at 8", "rests with a program at 8", "works at 8", "rests at 9", nil] as [String?] {
            let desk = Desk(), card = card("rests at 7")
            card.show(now)
            XCTAssertEqual(card.phase, .movedOn)
            let took = await card.end(her.id, from: desk)
            XCTAssertFalse(took)
            card.show("rests at 7")
            XCTAssertEqual(card.phase, .movedOn, "it does not come back under the finger")
            card.ask("rests at 9")
            XCTAssertEqual(card.phase, .asks(seen: "rests at 9"))
            let count = await desk.closed.count
            XCTAssertEqual(count, 0)
        }
        let desk = Desk(), card = card()
        await desk.say([CloseResult.movedOn])
        await card.end(her.id, from: desk)
        XCTAssertEqual(card.phase, .movedOn, "the computer saw it first")
    }

    func testNoWordCountsMoreThanWhatIsSeenAfterIt() async {
        for (word, phase) in [(CloseResult.closed, Ending.Phase.over), (.ended, .over), (.movedOn, .movedOn)] {
            let desk = Desk(), card = card("rests at 7"), before = watch.now
            await desk.say([word])
            watch.pass(1)
            await card.end(her.id, from: desk)
            card.show("rests at 7", asked: before)
            XCTAssertEqual(card.phase, phase, "that reading was under way before the word came")
            watch.pass(2)
            card.show("rests at 7", asked: watch.now)
            XCTAssertEqual(card.phase, .failed(word == .movedOn ? .late : .uncertain), "she stands there as she stood")
        }
        let desk = Desk(), card = card("rests at 7")
        await desk.say([CloseResult.movedOn])
        await card.end(her.id, from: desk)
        watch.pass(2)
        card.show("asks at 8", asked: watch.now)
        XCTAssertEqual(card.phase, .movedOn, "she did begin something else")
        card.ask("asks at 8")
        XCTAssertEqual(card.phase, .asks(seen: "asks at 8"))
    }

    func testTooLateMeansThatNothingWasDone() async {
        let desk = Desk(), page = Beginning(desk, pause: .zero)
        await page.look(last: nil)
        await desk.say([BeginResult.late, .began(her)])
        await page.start()
        XCTAssertEqual(page.phase, .failed(.late))
        await page.start()
        XCTAssertEqual(page.phase, .began(her))
        let ids = await Set(desk.began.map(\.id))
        XCTAssertEqual(ids.count, 1, "nothing was started under it, so it may be used again")
        await desk.say([CloseResult.late, .closed])
        let card = card()
        await card.end(her.id, from: desk)
        XCTAssertEqual(card.phase, .failed(.late))
        let again = await card.end(her.id, from: desk)
        XCTAssertFalse(again, "first the person looks again")
        card.ask("rests")
        watch.pass(Ending.settling)
        await card.end(her.id, from: desk)
        XCTAssertEqual(card.phase, .over)
        await desk.say([BeginResult.noAnswer, .late, .late])
        let doubt = Beginning(desk, pause: .zero)
        await doubt.look(last: nil)
        await doubt.start()
        XCTAssertEqual(doubt.phase, .unsure, "it is said about the second try, and the first may have started her")
    }

    func testAFingerOnItsWayDoesNotClose() async {
        let desk = Desk(), card = Ending(now: { [watch] in watch.now }, pause: .zero)
        let closed = await card.end(her.id, from: desk)
        XCTAssertFalse(closed, "nobody has asked")
        card.ask("rests")
        watch.pass(Ending.settling - 0.1)
        let early = await card.end(her.id, from: desk)
        XCTAssertFalse(early)
        card.keep()
        watch.pass(5)
        let kept = await card.end(her.id, from: desk)
        XCTAssertFalse(kept)
        let count = await desk.closed.count
        XCTAssertEqual(count, 0)
    }

    func testALostAnswerIsAskedForWithTheSameId() async {
        let desk = Desk(), card = card("t1")
        await desk.say([CloseResult.noAnswer, .notPossible, .closed])
        await card.end(her.id, from: desk)
        XCTAssertEqual(card.phase, .over)
        let ids = await Set(desk.closed.map(\.id)), count = await desk.closed.count
        XCTAssertEqual([ids.count, count], [1, 3])
    }

    func testNobodyEndsHerASecondTimeByForce() async {
        for word in [CloseResult.uncertain, .draft, .scrolled, .unclear, .changed, .clock, .notPossible, .unsigned] {
            let desk = Desk(), card = card()
            await desk.say([word])
            await card.end(her.id, from: desk)
            XCTAssertEqual(card.phase, .failed(word))
            watch.pass(5)
            let again = await card.end(her.id, from: desk)
            XCTAssertFalse(again)
            let count = await desk.closed.count
            XCTAssertEqual(count, 1)
        }
    }
}
