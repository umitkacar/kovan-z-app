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
