@testable import KovanKit
import XCTest

/// The page of the tasks against a small computer that keeps the rules of the real one.
@MainActor final class TaskRoomTests: XCTestCase {
    private actor Desk: AgentSource {
        private(set) var tasks: [UUID: HiveTask] = [:]
        private(set) var calls: [UUID] = []
        /// How many answers are lost on the way back, after the task was made.
        var lost = 0
        var isOld = false, isGone = false
        /// Nil: it takes no files at all.
        var limits: FileLimits? = FileLimits(limits: ["text": 1_000], withWords: 2, withTasks: true)
        private(set) var kept: Set<UUID> = [], forgotten: [UUID] = [], went: [[UUID]] = []
        private var holds = false
        private(set) var timed: [Bool] = []
        func set(limits: FileLimits?) { self.limits = limits }
        func hold(_ now: Bool) { holds = now }
        func loseFiles() { kept = [] }
        func fileLimits() async throws -> FileLimits? { try check(); return limits }
        func put(_ data: Data, name: String, id: UUID) async -> PutResult {
            while holds { try? await Task.sleep(for: .milliseconds(5)) }
            kept.insert(id)
            return .there(SentFile(id: id, name: name, kind: .text))
        }
        func forgetFile(_ id: UUID) async { forgotten.append(id); kept.remove(id) }
        func give(_ text: String, in project: String, id: UUID, files: [UUID]) async -> GiveResult {
            // As the real one: the same id is the same task, also when its files have gone meanwhile.
            guard tasks[id] != nil || files.allSatisfy(kept.contains) else { calls.append(id); return .noFile }
            went.append(files)
            timed.append(TapTime.current.map { !$0.goesFirst } ?? false)
            return await give(text, in: project, id: id)
        }
        private var refusal: GiveResult?
        func refuse(_ result: GiveResult?) { refusal = result }
        var folders = [Project(id: "p", name: "garden", place: "~/work/garden", agents: 1, last: nil, asks: true)]
        func set(_ folders: [String]) { self.folders = folders.map { Project(id: $0, name: $0, place: "~/\($0)", agents: 0, last: nil, asks: false) } }
        func set(lost: Int = 0, isOld: Bool = false, isGone: Bool = false) { (self.lost, self.isOld, self.isGone) = (lost, isOld, isGone) }
        func put(_ state: HiveTask.State, _ text: String, at second: Double) {
            let task = HiveTask(id: UUID(), project: "p", text: text, state: state, why: nil, agent: nil, made: .init(timeIntervalSince1970: second), since: .init(timeIntervalSince1970: second), result: nil)
            tasks[task.id] = task
        }

        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }

        private func check() throws {
            if isOld { throw TasksError.oldHost }
            if isGone { throw KovanError.unreachable("gone") }
        }
        func projects() async throws -> [Project] {
            try check()
            return folders
        }
        func tasks() async throws -> [HiveTask] { try check(); return Array(tasks.values) }
        func give(_ text: String, in project: String, id: UUID) async -> GiveResult {
            calls.append(id)
            if let refusal { return refusal }
            guard !isGone else { return .noAnswer }
            guard project == "p" else { return .noProject }
            let task = tasks[id] ?? HiveTask(id: id, project: project, text: text, state: .waiting, why: .starting, agent: nil, made: .init(), since: .init(), result: nil)
            tasks[id] = task
            if lost > 0 { lost -= 1; return .noAnswer }
            return .given(task)
        }
        func drop(_ task: UUID) async -> RemoveResult {
            guard let one = tasks[task], one.canBeDropped else { return .underway }
            tasks[task] = nil
            return .removed
        }
        func forget(_ task: UUID) async -> RemoveResult {
            guard let one = tasks[task], one.canBeForgotten else { return .underway }
            tasks[task] = nil
            return .removed
        }
    }

    func testTheGroupsStandInTheOrderInWhichAPersonNeedsThem() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        XCTAssertEqual(room.phase, .starting)
        for (n, state) in [HiveTask.State.done, .waiting, .unknown, .working, .needsYou].enumerated() { await desk.put(state, "\(n)", at: Double(n)) }
        await room.refresh()
        XCTAssertEqual(room.phase, .live)
        XCTAssertEqual(room.groups.map(\.state), [.needsYou, .working, .waiting, .done])
        XCTAssertEqual(room.groups.last?.tasks.map(\.text), ["2", "0"], "what nobody knows stands with what is over, the newest first")
        XCTAssertEqual(room.project(of: room.tasks[0])?.name, "garden")
    }

    func testALostAnswerNeverMakesTwoTasks() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        await desk.set(lost: 2)
        let isThere = await room.give("water the garden", in: "p")
        XCTAssertTrue(isThere)
        var (calls, count) = await (desk.calls, desk.tasks.count)
        XCTAssertEqual(calls.count, 3)
        XCTAssertEqual(Set(calls).count, 1)
        XCTAssertEqual(count, 1)

        // All three answers are lost, but the task stands on the list: it is given.
        await desk.set(lost: 3)
        let second = await room.give("cut the hedge", in: "p")
        XCTAssertTrue(second)
        XCTAssertEqual(room.giving, .ready)
        (calls, count) = await (desk.calls, desk.tasks.count)
        XCTAssertEqual(Set(calls).count, 2)
        XCTAssertEqual(count, 2)

        // Afterwards the same words are a new task: the person wants it done once more.
        await room.give("cut the hedge", in: "p")
        count = await desk.tasks.count
        XCTAssertEqual(count, 3)
        XCTAssertEqual(room.giving, .ready)
    }

    func testAfterABrokenLineTheSameTextIsStillTheSameTask() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        await desk.set(isGone: true)
        let first = await room.give("cut the hedge", in: "p")
        XCTAssertFalse(first)
        XCTAssertEqual(room.giving, .unsure)
        await desk.set()
        let second = await room.give("cut the hedge", in: "p")
        XCTAssertTrue(second)
        let calls = await desk.calls
        XCTAssertEqual(calls.count, 4)
        XCTAssertEqual(Set(calls).count, 1)
    }

    /// It names nobody, so it starts an agent.
    func testATaskCountsAsLongAsTheTapThatStartsAnAgent() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        await desk.refuse(.late)
        let isGiven = await room.give("cut the hedge", in: "p"), timed = await desk.timed
        XCTAssertFalse(isGiven)
        XCTAssertEqual(room.giving, .failed(.late))
        XCTAssertEqual(timed, [true])
    }

    func testAClockAfterALostAnswerIsStillADoubt() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        await desk.set(isGone: true)
        await room.give("cut the hedge", in: "p")
        XCTAssertEqual(room.giving, .unsure)
        for refusal in [GiveResult.clock, .late, .notAllowed, .unsigned] {
            await desk.refuse(refusal)
            await room.give("cut the hedge", in: "p")
            XCTAssertEqual(room.giving, .unsure, "it may have been made before")
        }
        let calls = await desk.calls
        XCTAssertEqual(Set(calls).count, 1)
    }

    func testTheMarkedProjectNeverMovesByItself() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        await desk.set(["garden", "shop"])
        await room.refresh()
        room.begin(with: nil)
        XCTAssertEqual(room.target?.id, "garden", "the one used last")
        // Somebody works in the shop: the computer lists it first now.
        await desk.set(["shop", "garden"])
        await room.refresh()
        XCTAssertEqual(room.target?.id, "garden")
        // The folder is gone while the person writes: no other one takes its place.
        await desk.set(["shop"])
        await room.refresh()
        XCTAssertNil(room.target)
        room.choose("shop")
        XCTAssertEqual(room.target?.id, "shop")
        room.begin(with: "garden")
        XCTAssertEqual(room.target?.id, "shop", "a new page begins with what is there")
        await desk.set([])
        await room.refresh()
        room.begin(with: "shop")
        XCTAssertNil(room.target)
    }

    func testARefusalIsSaidAndGoesWithTheNextWord() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        let isThere = await room.give("x", in: "elsewhere")
        XCTAssertFalse(isThere)
        XCTAssertEqual(room.giving, .failed(.noProject))
        room.forgetRefusal()
        XCTAssertEqual(room.giving, .ready)
        for empty in ["", " \n ", String(repeating: "a", count: HiveTask.longest + 1)] {
            let isTaken = await room.give(empty, in: "p")
            XCTAssertFalse(isTaken)
        }
        let calls = await desk.calls.count
        XCTAssertEqual(calls, 1, "an empty or endless text does not leave the phone")
    }

    func testOnlyWaitingAndFinishedTasksGo() async throws {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        for state in HiveTask.State.allCases { await desk.put(state, state.rawValue, at: 1) }
        await room.refresh()
        for task in room.tasks { await room.remove(task) }
        XCTAssertEqual(Set(room.tasks.map(\.state)), [.needsYou, .working], "what an agent works on is stopped, not deleted")
        XCTAssertTrue(room.leaving.isEmpty)
    }

    func testAnOldComputerAndABrokenLineAreTwoThings() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        await desk.put(.working, "a", at: 1)
        await room.refresh()
        await desk.set(isGone: true)
        await room.refresh()
        XCTAssertEqual(room.phase, .old)
        XCTAssertEqual(room.tasks.count, 1, "the last reading stays")
        await desk.set(isOld: true)
        await room.refresh()
        XCTAssertEqual(room.phase, .oldHost)
        XCTAssertTrue(room.tasks.isEmpty)
    }

    // MARK: files with a task

    private func roomWithFiles(_ names: String...) async -> (Desk, TaskRoom) {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        await room.askForFiles()
        for name in names { await room.attach(Data(name.utf8), name: name, isPhoto: false) }
        return (desk, room)
    }

    func testFilesGoWithTheTaskAndOnlyWithThisOne() async {
        let (desk, room) = await roomWithFiles("a.txt", "b.txt", "c.txt")
        XCTAssertEqual(room.files.map(\.name), ["a.txt", "b.txt"], "no more than the computer takes")
        let ids = room.files.map(\.id)
        let isThere = await room.give("build it", in: "p")
        XCTAssertTrue(isThere)
        XCTAssertTrue(room.files.isEmpty)
        await room.leave()
        await room.give("and now rest", in: "p")
        let (went, forgotten) = await (desk.went, desk.forgotten)
        XCTAssertEqual(went, [ids, []])
        XCTAssertEqual(forgotten, [], "an agent reads them now")
    }

    /// An older computer would start the task without its files and not say so.
    func testAComputerThatDoesNotSayItGetsNoFileWithATask() async {
        let desk = Desk(), room = TaskRoom(desk, pause: .zero)
        XCTAssertFalse(room.takesFiles, "nobody has said yet that files are taken")
        for limits in [FileLimits(limits: ["text": 1_000], withWords: 4), nil] {
            await desk.set(limits: limits)
            await room.askForFiles()
            XCTAssertFalse(room.takesFiles)
            await room.attach(Data("a".utf8), name: "a.txt", isPhoto: false)
            XCTAssertTrue(room.files.isEmpty)
        }
        await desk.set(limits: FileLimits(limits: ["text": 1_000], withWords: 4, withTasks: true))
        await room.askForFiles()
        XCTAssertTrue(room.takesFiles)
        await desk.set(isGone: true)
        await room.askForFiles()
        XCTAssertTrue(room.takesFiles, "a broken line has said nothing")
    }

    func testTheTaskWaitsForItsFiles() async throws {
        let (desk, room) = await roomWithFiles()
        await desk.hold(true)
        let way = Task { await room.attach(Data("a".utf8), name: "a.txt", isPhoto: false) }
        while room.files.isEmpty { try await Task.sleep(for: .milliseconds(5)) }
        XCTAssertFalse(room.canGive("build it"))
        let early = await room.give("build it", in: "p")
        XCTAssertFalse(early)
        let calls = await desk.calls
        XCTAssertTrue(calls.isEmpty, "it never goes without the photo")
        await desk.hold(false)
        await way.value
        XCTAssertTrue(room.canGive("build it"))
        XCTAssertFalse(room.canGive(" "), "a file without words is no task")
    }

    func testWhoeverLeavesTakesTheFilesAlong() async {
        let (desk, room) = await roomWithFiles("a.txt", "b.txt")
        let ids = room.files.map(\.id)
        await room.detach(ids[0])
        await room.leave()
        let forgotten = await desk.forgotten
        XCTAssertEqual(forgotten, ids)
        XCTAssertTrue(room.files.isEmpty)
    }

    /// The answer was lost: the task may be there, and an agent may be reading the file.
    func testAFileOfADoubtfulTaskIsNotThrownAway() async {
        let (desk, room) = await roomWithFiles("a.txt", "b.txt")
        let ids = room.files.map(\.id)
        await desk.set(isGone: true)
        let first = await room.give("build it", in: "p")
        XCTAssertFalse(first)
        XCTAssertEqual(room.giving, .unsure)
        await room.detach(ids[0])
        await room.leave()
        let forgotten = await desk.forgotten
        XCTAssertEqual(forgotten, [])
    }

    func testOtherFilesAreAnotherTask() async {
        let (desk, room) = await roomWithFiles("a.txt")
        await desk.set(isGone: true)
        await room.give("build it", in: "p")
        await room.give("build it", in: "p")
        await desk.set()
        await room.attach(Data("b".utf8), name: "b.txt", isPhoto: false)
        await room.give("build it", in: "p")
        let calls = await desk.calls
        XCTAssertEqual(calls.count, 7)
        XCTAssertEqual(Set(calls.prefix(6)).count, 1)
        XCTAssertNotEqual(calls[0], calls[6], "the computer refuses the same id with other files")
    }

    func testAFileThatIsGoneStartsNothingAndIsChosenAnew() async {
        let (desk, room) = await roomWithFiles("a.txt")
        await desk.loseFiles()
        let isThere = await room.give("build it", in: "p")
        XCTAssertFalse(isThere)
        XCTAssertEqual(room.giving, .failed(.noFile))
        XCTAssertEqual(room.files.map(\.state), [.lost])
        XCTAssertFalse(room.canGive("build it"), "never by accident without it")
        await room.detach(room.files[0].id)
        XCTAssertEqual(room.giving, .ready)
        await room.attach(Data("a".utf8), name: "a.txt", isPhoto: false)
        let again = await room.give("build it", in: "p")
        XCTAssertTrue(again)
    }
}
