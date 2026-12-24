import Foundation
import XCTest

extension Process {
    /// Ends a server of a test and comes back when it is gone. Not by waitUntilExit: that waits for word from a run loop, for
    /// ever if it has to, and once it hung for eight minutes behind a server that had long ended. A server that does not go
    /// within the time is a failure that says so.
    func end(within seconds: TimeInterval = 10, file: StaticString = #filePath, line: UInt = #line) {
        let id = processIdentifier, limit = Date().addingTimeInterval(seconds)
        if isRunning { terminate() }
        while isRunning, kill(id, 0) == 0 {
            if Date() > limit {
                kill(id, SIGKILL)
                return XCTFail("the server \(id) did not end within \(seconds) s", file: file, line: line)
            }
            Thread.sleep(forTimeInterval: 0.005)
        }
    }
}

final class ServerEndTests: XCTestCase {
    private func start(_ script: String) throws -> Process {
        let p = Process(), ready = Pipe()
        (p.executableURL, p.arguments, p.standardOutput) = (URL(fileURLWithPath: "/bin/sh"), ["-c", script], ready)
        try p.run()
        _ = ready.fileHandleForReading.readData(ofLength: 1) // it stands
        return p
    }

    func testAServerIsGoneAfterItsEnd() async throws {
        let p = try start("echo; exec sleep 30")
        p.end()
        XCTAssertNotEqual(kill(p.processIdentifier, 0), 0)
        p.end() // a second end is none
    }

    func testAServerThatWillNotGoIsNamedAndTakenAway() throws {
        let p = try start("trap '' TERM; echo; while :; do sleep 0.1; done")
        XCTExpectFailure("it will not go") { p.end(within: 0.3) }
        let limit = Date().addingTimeInterval(5)
        while kill(p.processIdentifier, 0) == 0, Date() < limit { Thread.sleep(forTimeInterval: 0.01) }
        XCTAssertNotEqual(kill(p.processIdentifier, 0), 0)
    }
}
