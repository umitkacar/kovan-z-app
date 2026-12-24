@testable import KovanKit
import XCTest

/// One computer brings the phone to another one: the owner is asked first, one wish is one code, and no code is used for a
/// computer that is here already or whose name is borrowed.
@MainActor
final class IntroductionTests: XCTestCase {
    private final class First: AgentSource, @unchecked Sendable {
        let computer = String(repeating: "a", count: 64)
        private let lock = NSLock()
        private var answers: [IntroduceResult]
        private var asked: [UUID] = []
        init(_ answers: [IntroduceResult]) { self.answers = answers }
        var ids: [UUID] { lock.withLock { asked } }
        func introduce(_ name: String, id: UUID) async -> IntroduceResult {
            lock.withLock { asked.append(id); return answers.count > 1 ? answers.removeFirst() : answers[0] }
        }
        func read() async throws -> AgentReading { AgentReading(sessions: [], inbox: nil) }
        func talk(with agent: AgentID, _ part: TalkPart) async throws -> TalkPage { throw TalkError.noTalk }
        func say(_ text: String, to agent: AgentID, id: UUID) async -> SayResult { .noAnswer }
        func terminal(of agent: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink { throw TalkError.noTalk }
    }
    private final class Log { var paired: [PairingOffer] = [], saved: [Pairing] = [], order: [String] = [] }

    private func offer(_ letter: Character = "b") throws -> PairingOffer {
        try XCTUnwrap(PairingOffer(introduced: "100.64.0.9", port: 8765, fingerprint: String(repeating: letter, count: 64), code: String(repeating: "A", count: 43), name: "studio"))
    }
    private func room(_ first: First, _ log: Log, owner: @escaping @MainActor @Sendable () async -> IntroductionRoom.Owner = { .isThere }, arrival: Computers.Arrival = .new,
                      fails: KovanError? = nil, saves: Bool = true) -> IntroductionRoom {
        IntroductionRoom(first, hands: .init(
            owner: { log.order.append("owner"); return await owner() }, arrival: { _ in arrival },
            pair: { offer in
                log.paired.append(offer)
                if let fails { throw fails }
                return Pairing(offer: offer, token: "", deviceID: "phone", serverName: "studio", key: Data([1]))
            },
            save: { log.saved.append($0); return saves }), pause: .milliseconds(1))
    }

    func testOneWishIsOneComputer() async throws {
        let first = First([.busy, .introduced(try offer())]), log = Log(), room = room(first, log)
        await room.begin("studio")
        guard case .done(let pairing) = room.phase else { return XCTFail("\(room.phase)") }
        XCTAssertEqual([pairing.computer], [try offer().fp])
        XCTAssertEqual([log.paired.count, log.saved.count, log.order.count], [1, 1, 1])
        XCTAssertEqual(first.ids.count, 2)
        XCTAssertEqual(Set(first.ids).count, 1, "asked again with the same id: never a second code")
        await room.begin("studio")
        XCTAssertEqual(Set(first.ids).count, 2, "another wish is another id")
    }

    func testWithoutItsOwnerThePhoneAsksNobody() async throws {
        for (owner, failure) in [(IntroductionRoom.Owner.isNot, IntroductionRoom.Failure.notYou), (.hasNoPasscode, .noPasscode)] {
            let first = First([.introduced(try offer())]), log = Log(), room = room(first, log, owner: { owner })
            await room.begin("studio")
            XCTAssertEqual(room.phase, .failed(failure))
            XCTAssertTrue(first.ids.isEmpty && log.paired.isEmpty)
        }
    }

    func testNoCodeIsUsedForAComputerThatIsHereOrHasNoPlace() async throws {
        for (arrival, failure) in [(Computers.Arrival.known, IntroductionRoom.Failure.known), (.noRoom, .noRoom)] {
            let log = Log(), room = room(First([.introduced(try offer())]), log, arrival: arrival)
            await room.begin("studio")
            XCTAssertEqual(room.phase, .failed(failure))
            XCTAssertTrue(log.paired.isEmpty)
        }
        let log = Log(), itself = room(First([.introduced(try offer("a"))]), log)
        await itself.begin("studio")
        XCTAssertEqual(itself.phase, .failed(.not(.itself)))
        XCTAssertTrue(log.paired.isEmpty)
    }

    func testABorrowedNameIsReadFirst() async throws {
        let log = Log(), room = room(First([.introduced(try offer())]), log, arrival: .newOfKnownName)
        await room.begin("studio")
        XCTAssertEqual(room.phase, .sameName(try offer()))
        XCTAssertTrue(log.paired.isEmpty)
        await room.goOn()
        XCTAssertEqual(log.saved.count, 1)
        await room.goOn()
        XCTAssertEqual(log.paired.count, 1, "nothing stands open any more")
    }

    func testWhoeverLeavesTakesTheWishBack() async throws {
        let first = First([.introduced(try offer())]), log = Log()
        let (stream, out) = AsyncStream<Void>.makeStream()
        let room = room(first, log, owner: { for await _ in stream {}; return .isThere })
        let begins = Task { await room.begin("studio") }
        for _ in 0..<500 where room.phase != .asksOwner { try await Task.sleep(for: .milliseconds(5)) }
        room.close()
        out.finish()
        await begins.value
        XCTAssertEqual(room.phase, .idle)
        XCTAssertTrue(first.ids.isEmpty && log.paired.isEmpty, "the face came after the page had gone")
    }

    func testWhatWentWrongIsSaid() async throws {
        for (error, failure) in [(KovanError.networkRefused("x"), IntroductionRoom.Failure.outOfReach(mayBeListed: false)), (.unreachable("x"), .outOfReach(mayBeListed: true)), (.pairingRefused, .refused), (.notFound, .refused)] {
            let log = Log(), room = room(First([.introduced(try offer())]), log, fails: error)
            await room.begin("studio")
            XCTAssertEqual(room.phase, .failed(failure))
            XCTAssertTrue(log.saved.isEmpty)
        }
        let unsaved = room(First([.introduced(try offer())]), Log(), saves: false)
        await unsaved.begin("studio")
        XCTAssertEqual(unsaved.phase, .failed(.notSaved))
        for (answer, failure) in [(IntroduceResult.not(.noWay), IntroductionRoom.Failure.not(.noWay)), (.busy, .busy), (.noAnswer, .noAnswer), (.notAllowed, .notAllowed)] {
            let room = room(First([answer]), Log())
            await room.begin("studio")
            XCTAssertEqual(room.phase, .failed(failure))
        }
    }

    func testOnlyAnAddressOfTheHomeOrTheTailnetIsTaken() {
        func made(_ host: String = "192.168.0.5", port: Int = 8765, fp: String = String(repeating: "b", count: 64), code: String = String(repeating: "A", count: 43)) -> PairingOffer? {
            PairingOffer(introduced: host, port: port, fingerprint: fp, code: code, name: nil)
        }
        for near in ["192.168.0.5", "10.0.0.7", "172.16.0.1", "100.64.0.9"] { XCTAssertNotNil(made(near), near) }
        for strange in ["8.8.8.8", "studio.example", "127.0.0.1", "0.0.0.0", "167772161", "172.32.0.1", ""] { XCTAssertNil(made(strange), strange) }
        XCTAssertNil(made(port: 0)); XCTAssertNil(made(port: 65536)); XCTAssertNil(made(fp: "ab")); XCTAssertNil(made(code: "A"))
    }

    func testEachWordOfTheComputerKeepsItsMeaning() {
        func answer(_ status: Int, _ body: String) -> IntroduceResult { ComputerSource.introduced(.init(status: status, body: Data(body.utf8))) }
        for why in IntroduceResult.Why.allCases { XCTAssertEqual(answer(409, #"{"version": 2, "error": "not_introduced", "why": "\#(why.rawValue)"}"#), .not(why)) }
        XCTAssertEqual(answer(409, #"{"version": 2, "error": "not_introduced", "why": "new"}"#), .not(.noHost))
        XCTAssertEqual(answer(503, #"{"version": 2, "error": "busy"}"#), .busy)
        XCTAssertEqual(answer(400, #"{"version": 2, "error": "bad_request"}"#), .notAllowed)
        XCTAssertEqual(answer(200, #"{"version": 2, "introduced": {"host": "8.8.8.8", "port": 1, "fingerprint": "", "code": ""}}"#), .not(.noHost))
        XCTAssertEqual(answer(500, ""), .noAnswer)
        XCTAssertEqual(Fingerprint.beginning("0123456789abcdef9999"), "0123 4567 89ab cdef")
    }
}
