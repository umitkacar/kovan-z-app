@testable import KovanKit
import XCTest

/// Seen by reading: a tap on an alert only brought the app to the front, and with two computers that could be the hive of the other.
final class AlertVisitTests: XCTestCase {
    private struct Ring: AlertKeys {
        let all: [String: AlertKey]
        func key(of computer: String) -> AlertKey? { all[computer] }
        func save(_ key: AlertKey, of computer: String) -> Bool { false }
        func remove(of computer: String) {}
        var computers: [String] { all.keys.sorted() }
    }
    private let a = String(repeating: "a", count: 64), b = String(repeating: "b", count: 64)
    private let her = AgentID(pin: "4242.1.0.0.0.4250", process: "4260.18"), t0 = Date(timeIntervalSince1970: 1_800_000_000)

    private func sessions(_ process: String? = "4260.18", unavailable: Bool = false) throws -> [SessionGroup] {
        let panes = process.map { [Pane(id: "%1", name: "garden", window: "0 w", agent: "claude", state: .idle, attention: false, task: "",
                                        reach: AgentReach(agent: AgentID(pin: her.pin, process: $0), talk: true))] } ?? []
        let unread = #"{"session":"other","id":"$2","panes":[],"unavailable":true}"#
        return [SessionGroup(session: "main", panes: panes)] + (unavailable ? [try JSONDecoder().decode(SessionGroup.self, from: Data(unread.utf8))] : [])
    }

    func testTheComputerIsTheOneThatHasSealedIt() throws {
        let ring = Ring(all: [a: AlertKey(), b: AlertKey()])
        var sealed = try HiveAlertTests.sealed(["v": 1, "kind": "waiting", "agent": "garden", "pin": her.pin, "process": her.process ?? "", "at_ms": 1], with: try XCTUnwrap(ring.all[b]))
        sealed["computer"] = a
        let visit = try XCTUnwrap(AlertVisit(sealed, keys: ring))
        XCTAssertEqual([visit.computer, visit.name], [b, "garden"], "what stands on it in the open is not asked")
        XCTAssertEqual(visit.agent, her)
        let many = try HiveAlertTests.sealed(["v": 1, "kind": "stopped", "count": 3, "at_ms": 1], with: try XCTUnwrap(ring.all[a]))
        XCTAssertEqual(AlertVisit(many, keys: ring)?.computer, a)
        XCTAssertNil(try XCTUnwrap(AlertVisit(many, keys: ring)).agent)
        XCTAssertNil(AlertVisit(try HiveAlertTests.sealed(["v": 1, "kind": "hello", "at_ms": 1], with: AlertKey()), keys: ring), "a stranger's")
        sealed["s"] = "AAAA"
        XCTAssertNil(AlertVisit(sealed, keys: ring))
        XCTAssertNil(AlertVisit(nil, keys: ring))
    }

    func testHerPageIsHersAloneAndAsSheIsNow() throws {
        let visit = AlertVisit(computer: b, agent: her, name: "garden")
        func place(_ sessions: [SessionGroup], of computer: String? = nil, asked: TimeInterval = 1) -> AlertVisit.Place {
            visit.place(in: sessions, of: computer ?? b, asked: t0 + asked, since: t0)
        }
        XCTAssertEqual(place(try sessions()), .hers(her))
        XCTAssertEqual(place(try sessions(), of: a), .unknown, "the hive of another computer")
        XCTAssertEqual(place(try sessions(), asked: -1), .unknown, "a reading from before")
        XCTAssertEqual(place(try sessions("999.18")), .gone, "another one in her pane is not she")
        XCTAssertEqual(place(try sessions(nil)), .gone)
        XCTAssertEqual(place([]), .gone)
        XCTAssertEqual(place(try sessions(nil, unavailable: true)), .unknown, "she may be in the session that could not be read")
        XCTAssertEqual(AlertVisit(computer: b, agent: nil, name: "").place(in: [], of: b, asked: t0 - 9, since: t0), .hive)
    }
}
