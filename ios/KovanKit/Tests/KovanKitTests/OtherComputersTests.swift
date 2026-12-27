@testable import KovanKit
import XCTest

/// The computers that are not open: a count and no more, and never one that stands under the wrong name.
@MainActor
final class OtherComputersTests: XCTestCase {
    private final class Desk: AgentSource, @unchecked Sendable {
        let computer: String
        private let lock = NSLock()
        private var parts: ReadingParts
        private var calls = 0
        private var gate: AsyncStream<Void>?
        init(_ computer: String, _ parts: ReadingParts) { (self.computer, self.parts) = (computer, parts) }
        func set(_ parts: ReadingParts) { lock.withLock { self.parts = parts } }
        var asked: Int { lock.withLock { calls } }
        private var forgets = 0
        var forgotten: Int { lock.withLock { forgets } }
        func forgetReading() { lock.withLock { forgets += 1 } }
        /// Its answers wait until the returned one is finished.
        func hold() -> AsyncStream<Void>.Continuation {
            let (stream, out) = AsyncStream<Void>.makeStream()
            lock.withLock { gate = stream }
            return out
        }
        func readParts() async -> ReadingParts {
            let (now, gate) = lock.withLock { calls += 1; return (parts, self.gate) }
            // Ten seconds at most: a broken rule has to turn a test red and never to hold it.
            if let gate {
                await withTaskGroup(of: Void.self) { group in
                    group.addTask { for await _ in gate {} }
                    group.addTask { try? await Task.sleep(for: .seconds(10)) }
                    await group.next()
                    group.cancelAll()
                }
            }
            return now
        }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
    }

    private func pairing(_ letter: Character, device: String = "phone-1") -> Pairing {
        Pairing(offer: PairingOffer(host: "h", port: 1, fp: String(repeating: letter, count: 64), code: "", name: nil), token: "", deviceID: device, serverName: "\(letter)", key: Data())
    }
    private func inbox(waiting: Int, done: Int = 0) throws -> ReadingParts {
        func item(_ n: Int, _ state: String) -> [String: Any] {
            ["kind": "pane", "state": state, "session": "main", "id": "%\(n)", "name": "her", "window": "her", "task": "a secret task", "age_ms": 1]
        }
        let items = (0..<waiting).map { item($0, "blocked") } + (0..<done).map { item(100 + $0, "done") }
        let report: [String: Any] = ["captured_ms": 1, "items": items, "complete": true, "errors": [String](), "working": 0, "idle": 0, "unknown": 0]
        return (.success([]), .success(try JSONDecoder().decode(InboxReport.self, from: JSONSerialization.data(withJSONObject: report))))
    }
    private func failure(_ error: KovanError) -> ReadingParts { (.failure(error), .failure(error)) }
    private struct TooLong: Error {}
    private func until(_ holds: () -> Bool) async throws {
        for _ in 0..<500 where !holds() { try await Task.sleep(for: .milliseconds(10)) }
        if !holds() { throw TooLong() }
    }
    private var a: Pairing { pairing("a") }
    private var b: Pairing { pairing("b") }

    private func sessions(_ words: [ProjectWord?]) -> ReadingParts {
        let panes: [[String: Any]] = words.enumerated().map { n, word in
            var reach: [String: Any] = ["pin": "1.1.0.0.0.\(n)", "process": "\(n).1", "talk": true]
            if let word { reach["project"] = ["same": word.same, "branch": word.branch ?? NSNull(), "open": word.open ?? NSNull()] as [String: Any] }
            return ["id": "%\(n)", "name": "a secret name", "window": "w", "state": "idle", "active": true, "kind": "agent", "agent": "claude", "reach": reach]
        }
        let data = try! JSONSerialization.data(withJSONObject: [["session": "main", "id": "$1", "unavailable": false, "panes": panes]])
        return (.success(try! JSONDecoder().decode([SessionGroup].self, from: data)), .failure(.unreachable("")))
    }

    func testTheSameProjectOnAnotherComputer() async throws {
        let garden = String(repeating: "g", count: 22), letters = String(repeating: "l", count: 22)
        let first = Desk("a", sessions([ProjectWord(same: garden, branch: "main", open: false), ProjectWord(same: letters, branch: "main", open: true), nil]))
        let second = Desk("b", sessions([ProjectWord(same: garden, branch: "bees", open: true), ProjectWord(same: garden, branch: "main", open: true)]))
        let others = OtherComputers { $0.computer == self.a.computer ? first : second }
        let mine = ProjectWord(same: garden, branch: "main", open: true)
        XCTAssertEqual(others.same(as: mine), [], "nobody was asked yet")
        await others.look(at: [a, b])
        let found = others.same(as: mine)
        XCTAssertEqual(found.map(\.computer), [b.computer, a.computer], "what matters most stands first")
        XCTAssertEqual(found.map(\.bothOpen), [true, false])
        XCTAssertEqual(found.map(\.isSameBranch), [true, true])
        XCTAssertEqual(others.same(as: ProjectWord(same: garden, branch: "third", open: true)).map(\.isSameBranch), [false, false])
        XCTAssertEqual(others.same(as: ProjectWord(same: garden, branch: nil, open: true)).map(\.isSameBranch), [false, false], "no branch is not the same branch")
        XCTAssertEqual(others.same(as: ProjectWord(same: garden, branch: "main", open: nil)).map(\.bothOpen), [false, false], "nobody can tell")
        XCTAssertEqual(others.same(as: nil), [])
        XCTAssertFalse("\(others.glances)".contains("secret"))

        XCTAssertEqual(others.same(as: mine, now: .now + .seconds(89)).count, 2)
        XCTAssertEqual(others.same(as: mine, now: .now + .seconds(91)), [], "an old word says nothing")
        second.set(failure(.unreachable("")))
        await others.look(at: [a, b])
        XCTAssertEqual(others.same(as: mine).count, 2, "silent for a moment")
        second.set(failure(.unauthorized))
        await others.look(at: [a, b])
        XCTAssertEqual(others.same(as: mine).map(\.computer), [a.computer], "it does not know this phone any more")
        first.set(sessions([ProjectWord(same: letters, branch: "main", open: true)]))
        await others.look(at: [a, b])
        XCTAssertEqual(others.same(as: mine), [], "she has gone there")
        first.set(sessions([mine]))
        await others.look(at: [a, b])
        XCTAssertEqual(others.same(as: mine).count, 1)
        await others.look(at: [b])
        XCTAssertEqual(others.same(as: mine), [], "taken off, and its words with it")
    }

    func testTheWordOfAProjectAsAComputerSendsIt() throws {
        func word(_ text: String) -> ProjectWord? {
            let reach = #"{"pin":"1.1","process":"2.1","talk":true,"project":"# + text + "}"
            return try! JSONDecoder().decode(AgentReach.self, from: Data(reach.utf8)).project
        }
        XCTAssertEqual(word(#"{"same":"TTNCqQHpNMHIhg7HbzFdgg","branch":"main","open":true}"#), ProjectWord(same: "TTNCqQHpNMHIhg7HbzFdgg", branch: "main", open: true))
        XCTAssertEqual(word(#"{"same":"TTNCqQHpNMHIhg7HbzFdgg","branch":null,"open":null}"#), ProjectWord(same: "TTNCqQHpNMHIhg7HbzFdgg"))
        for none in ["null", "5", "{}", #"{"same":"short"}"#, #"{"same":"TTNCqQHpNMHIhg7HbzFdg!"}"#, #"{"same":"TTNCqQHpNMHIhg7HbzFdgş"}"#] { XCTAssertNil(word(none), none) }
    }

    func testOnlyTheCountIsKept() async throws {
        let desk = Desk("a", try inbox(waiting: 2, done: 3)), others = OtherComputers { _ in desk }
        XCTAssertFalse(others.somebodyWaits)
        await others.look(at: [a])
        XCTAssertEqual(others.glances, [a.computer: .answers(waiting: 2)], "whoever is done does not wait")
        XCTAssertTrue(others.somebodyWaits)
        XCTAssertFalse("\(others.glances)".contains("secret"))
        desk.set(try inbox(waiting: 0, done: 3))
        await others.look(at: [a])
        XCTAssertEqual(others.glances, [a.computer: .answers(waiting: 0)])
        XCTAssertFalse(others.somebodyWaits)
    }

    /// In the pocket nobody needs the names, and the count is still true for a while.
    func testInThePocketTheNamesGoAndTheCountStays() async throws {
        let one = Desk("a", try inbox(waiting: 2)), two = Desk("b", try inbox(waiting: 0))
        let others = OtherComputers { $0.computer == self.a.computer ? one : two }
        await others.look(at: [a, b])
        XCTAssertEqual([one.forgotten, two.forgotten], [0, 0], "in front it stays, or every look would cost a whole list")
        others.leave()
        XCTAssertEqual([one.forgotten, two.forgotten], [1, 1])
        XCTAssertEqual(others.glances[a.computer], .answers(waiting: 2))
    }

    func testEachAnswerKeepsItsMeaning() throws {
        XCTAssertEqual(OtherComputers.glance(failure(.unreachable("x"))), .silent)
        XCTAssertEqual(OtherComputers.glance(failure(.networkRefused("x"))), .silent)
        XCTAssertEqual(OtherComputers.glance(failure(.unauthorized)), .unclear, "it does answer, and nothing is thrown away for it")
        XCTAssertEqual(OtherComputers.glance(failure(.server(502, "x"))), .unclear)
        XCTAssertEqual(OtherComputers.glance((.success([]), .failure(.badReply("inbox")))), .answers(waiting: nil))
        XCTAssertEqual(OtherComputers.glance((.failure(.unreachable("x")), try inbox(waiting: 1).inbox)), .answers(waiting: 1))
    }

    func testOneThatWasOpenedOrTakenOffIsForgottenAtOnce() async throws {
        let one = Desk("a", try inbox(waiting: 1)), two = Desk("b", try inbox(waiting: 1)), first = a.computer
        let others = OtherComputers { $0.computer == first ? one : two }
        await others.look(at: [a, b])
        XCTAssertEqual(others.glances.count, 2)
        let gate = two.hold()
        let look = Task { await others.look(at: [b]) }
        try await until { two.asked == 2 }
        XCTAssertEqual(Set(others.glances.keys), [b.computer], "before any answer has come")
        // Now b is opened, and its answer comes too late.
        await others.look(at: [])
        XCTAssertTrue(others.glances.isEmpty)
        gate.finish()
        await look.value
        XCTAssertTrue(others.glances.isEmpty, "nobody shows it any more")
        XCTAssertFalse(others.somebodyWaits)
    }

    func testAPairingMadeAnewIsAskedWithItsOwnKey() async throws {
        let old = Desk("a", failure(.unauthorized)), new = Desk("a", try inbox(waiting: 1))
        let others = OtherComputers { $0.deviceID == "phone-1" ? old : new }
        await others.look(at: [a])
        XCTAssertEqual(others.glances[a.computer], .unclear)
        await others.look(at: [pairing("a", device: "phone-2")])
        XCTAssertEqual(others.glances[a.computer], .answers(waiting: 1))
        XCTAssertEqual([old.asked, new.asked], [1, 1])
    }

    func testASlowOneIsNotAskedTwiceAndHoldsUpNobody() async throws {
        let slow = Desk("a", try inbox(waiting: 1)), quick = Desk("b", try inbox(waiting: 1)), first = a.computer
        let others = OtherComputers { $0.computer == first ? slow : quick }
        let gate = slow.hold()
        let look = Task { await others.look(at: [a, b]) }
        try await until { others.glances[b.computer] != nil }
        XCTAssertNil(others.glances[a.computer])
        await others.look(at: [a, b])
        XCTAssertEqual([slow.asked, quick.asked], [1, 2])
        gate.finish()
        await look.value
        XCTAssertEqual(others.glances[a.computer], .answers(waiting: 1))
    }

    func testAKeyThatCannotBeUsedSaysNothing() async {
        let others = OtherComputers { _ in nil }
        await others.look(at: [a])
        XCTAssertEqual(others.glances, [a.computer: .unclear])
        XCTAssertFalse(others.somebodyWaits)
    }
}
