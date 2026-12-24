@testable import KovanKit
import XCTest

final class ConnectionCheckTests: XCTestCase {
    private let home = Address(host: "192.168.0.20", port: 8765), tail = Address(host: "100.64.0.7", port: 8765)

    private func word(_ status: Int, _ body: Any) throws -> ConnectionReport.Word {
        ComputerSource.checked(.init(status: status, body: try JSONSerialization.data(withJSONObject: body)))
    }

    private func example(_ name: String) throws -> ConnectionReport.Word {
        let part = try XCTUnwrap(ContractTwoVectorTests.vector("check")[name] as? [String: Any])
        return try word(200, XCTUnwrap(part["body"]))
    }

    /// `heard`: which addresses answer the phone. The first of them is the way that is used.
    private func report(_ word: ConnectionReport.Word, heard: [Address]? = nil) -> ConnectionReport {
        let heard = heard ?? [home, tail]
        return ConnectionReport(ways: [home, tail].map { .init($0, answers: heard.contains($0), isUsed: $0 == heard.first) }, word: word)
    }

    private func with(_ subject: ComputerCheck.Subject, _ state: ComputerCheck.State) -> ConnectionReport.Word {
        .checks(ComputerCheck.Subject.allCases.map { ComputerCheck($0, $0 == subject ? state : .ok) }, kovan: nil)
    }

    /// Cut at eighty signs, a version with its commit and its day had lost its end.
    func testAVersionWithItsCommitAndItsDayIsWhole() throws {
        let whole = "kovan 0.9.0-alpha.5 (" + String(repeating: "0123456789", count: 4) + ", build 2026.12.23-1)"
        XCTAssertEqual(whole.count, 82)
        let word = try JSONSerialization.data(withJSONObject: ["version": 2, "captured_ms": 1, "data": ["checks": [Any](), "kovan_version": whole]])
        guard case .checks(_, let kovan) = ComputerSource.checked(.init(status: 200, body: word)) else { return XCTFail("no checks") }
        XCTAssertEqual(kovan, whole)
    }

    func testTheExamplesOfTheContract() throws {
        XCTAssertEqual(report(try example("reply")).troubles, [])
        XCTAssertEqual(report(try example("trouble"), heard: [home]).troubles, [.kovanOld, .noQuestions, .gone(.tailscale)])
        XCTAssertEqual(report(try example("unknown")).troubles, [.notKnown(.questions)], "a way that the owner does not serve is no trouble")
        guard case .checks(_, let kovan) = try example("reply") else { return XCTFail("no checks") }
        XCTAssertEqual(kovan, "kovan 0.9.0-alpha.5")
    }

    func testAWordThatNobodyKnowsIsNeverGood() throws {
        let body: [String: Any] = ["version": 2, "captured_ms": 1, "data": ["checks": [["id": "kovan", "state": "splendid"], ["id": "moon", "state": "ok"]], "kovan_version": "a\u{202E}b\nc"]]
        let report = report(try word(200, body))
        XCTAssertEqual(report.state(of: .kovan), .unknown)
        XCTAssertEqual(report.troubles, ComputerCheck.Subject.allCases.map { .notKnown($0) }, "what was left out is not known either")
        guard case .checks(_, let kovan) = report.word else { return XCTFail("no checks") }
        XCTAssertEqual(kovan, "a b c")
    }

    func testEachWordOfTheComputer() throws {
        XCTAssertEqual(try word(404, ["version": 2, "error": "not_found"]), .oldHost)
        XCTAssertEqual(try word(401, ["version": 2, "error": "clock", "now_ms": 1]), .clock)
        XCTAssertEqual(try word(401, ["version": 2, "error": "unauthorized"]), .stranger)
        XCTAssertEqual(try word(503, ["version": 2, "error": "busy"]), .failed)
        XCTAssertEqual(try word(200, ["version": 1, "data": ["checks": []]]), .failed)
        for (word, trouble) in [(ConnectionReport.Word.silent, ConnectionReport.Trouble.silent), (.stranger, .stranger), (.clock, .clock), (.oldHost, .oldHost), (.failed, .failed), (.stuck, .stuck), (.unsigned, .unsigned)] {
            XCTAssertEqual(report(word, heard: []).troubles, [trouble])
        }
    }

    func testEachStateIsItsOwnTrouble() {
        XCTAssertEqual(report(with(.kovan, .off)).troubles, [.kovanOff])
        XCTAssertEqual(report(with(.kovan, .old)).troubles, [.kovanOld])
        XCTAssertEqual(report(with(.claude, .off)).troubles, [.noClaude])
        XCTAssertEqual(report(with(.questions, .off)).troubles, [.noQuestions])
        XCTAssertEqual(report(with(.wifi, .off)).troubles, [.gone(.wifi)])
        XCTAssertEqual(report(with(.tailscale, .unused)).troubles, [])
        XCTAssertEqual(report(with(.claude, .old)).troubles, [.notKnown(.claude)], "a state that makes no sense there")
    }

    /// The computer sees both ways open; only the phone can say which one reaches it.
    func testTailscaleThatIsOffInThePhone() {
        XCTAssertEqual(report(with(.kovan, .ok), heard: [home]).troubles, [.tailscaleNotHere])
        XCTAssertEqual(report(with(.kovan, .ok), heard: [tail]).troubles, [], "outside the Wi-Fi of the house is silent, and that is right")
    }

    func testARoundLooksAtEveryWayAndChangesNone() async {
        let home = home, tail = tail
        let ways = Ways(first: home, learned: [home, tail]) { address, _ in address == tail }
        let round = await ways.round(), current = await ways.current
        XCTAssertEqual(round.map(\.0), [home, tail])
        XCTAssertEqual(round.map(\.1), [false, true])
        XCTAssertEqual(current, home, "looking is not choosing")
    }
}
