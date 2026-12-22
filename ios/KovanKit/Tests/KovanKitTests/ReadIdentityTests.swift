import KovanKit
import XCTest

@MainActor
final class ReadIdentityTests: XCTestCase {
    private func client() -> KovanClient {
        KovanClient(base: URL(string: "https://127.0.0.1")!,
                    fingerprint: String(repeating: "ab", count: 32), token: nil)
    }

    func testOldSuccessAfterRepairCannotPublishEvenForSameAddress() async {
        let old = client()
        var current: KovanClient? = old
        var displayed = "original"
        current = nil
        await Task.yield()
        old.applyRead(ifCurrent: current) { displayed = "stale while unpaired" }
        XCTAssertEqual(displayed, "original")
        let replacement = client()
        current = replacement
        await Task.yield()
        old.applyRead(ifCurrent: current) { displayed = "stale" }
        XCTAssertEqual(displayed, "original")
        replacement.applyRead(ifCurrent: current) { displayed = "new" }
        XCTAssertEqual(displayed, "new")
    }

    func testOldUnauthorizedCannotUnpairReplacement() async {
        let old = client()
        var current: KovanClient? = old
        let replacement = client()
        current = replacement
        await Task.yield()
        func handle(_ error: KovanError) {
            if case .unauthorized = error { current = nil }
        }
        old.applyRead(ifCurrent: current) { handle(.unauthorized) }
        XCTAssertTrue(current === replacement)
        replacement.applyRead(ifCurrent: current) { handle(.unauthorized) }
        XCTAssertNil(current)
    }

    /// A read whose task was cancelled (the view left, a refresh replaced it) must not
    /// publish, even for the current client. Without the cancellation check this test fails.
    func testCancelledReadCannotPublishEvenForCurrentClient() async {
        final class Shown { var value = "original" }
        let current = client()
        let shown = Shown()
        let task = Task { @MainActor in
            while !Task.isCancelled { await Task.yield() }
            current.applyRead(ifCurrent: current) { shown.value = "late" }
        }
        task.cancel()
        await task.value
        XCTAssertEqual(shown.value, "original", "a cancelled read must not publish")

        await Task { @MainActor in
            current.applyRead(ifCurrent: current) { shown.value = "fresh" }
        }.value
        XCTAssertEqual(shown.value, "fresh", "control: the same read in a live task publishes")
    }
}
