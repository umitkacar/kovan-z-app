@testable import KovanKit
import XCTest

/// Final triage I1-I5 (iOS). Each test fails on the code before the fix.
final class FinalTriageTests: ServerTestCase {
    // MARK: I1 - Cancel, or a newer link, stops a running pairing; a late approval saves nothing.

    @MainActor
    func testI1CancelledAttemptCannotSaveALateApproval() async throws {
        let port = try freePort()
        try startServer(port: port)
        let o = try offer(port: port)
        let attempts = PairingAttempts()
        let id = attempts.begin()
        // The person cancels while the Mac is still asking (after the claim, before the approval).
        let pairing = try await KovanClient.pair(offer: o, deviceName: "My iPhone", every: .milliseconds(50)) { _ in
            await MainActor.run { attempts.cancel() }
        }
        XCTAssertEqual(pairing.token, "tok-123", "the Mac approved after the cancel")
        var saved = false
        XCTAssertFalse(attempts.commit(id) { saved = true })
        XCTAssertFalse(saved, "a cancelled attempt must not save the late approval")
    }

    @MainActor
    func testI1ANewerLinkReplacesTheOlderAttempt() {
        let attempts = PairingAttempts()
        let older = attempts.begin()
        let newer = attempts.begin()
        var saved: [String] = []
        XCTAssertFalse(attempts.commit(older) { saved.append("older") })
        XCTAssertTrue(attempts.commit(newer) { saved.append("newer") })
        XCTAssertFalse(attempts.commit(newer) { saved.append("twice") }, "one attempt commits once")
        XCTAssertEqual(saved, ["newer"])
        let failed = attempts.begin()
        attempts.finish(failed)
        XCTAssertFalse(attempts.inProgress)
        let next = attempts.begin()
        attempts.finish(failed)
        XCTAssertTrue(attempts.isCurrent(next), "finishing an old attempt never ends a newer one")
    }

    @MainActor
    func testI1ANewAttemptClearsTheOldCodeAndNetworkWaitAtOnce() {
        let attempts = PairingAttempts()
        let a = attempts.begin()
        XCTAssertTrue(attempts.waitForNetwork(for: a))
        XCTAssertTrue(attempts.show(code: "482 913", for: a))
        XCTAssertEqual(attempts.shownCode, "482 913")
        let b = attempts.begin()
        XCTAssertNil(attempts.shownCode, "attempt A's code is gone the moment B begins")
        XCTAssertFalse(attempts.waitingForNetwork)
        XCTAssertFalse(attempts.show(code: "111 111", for: a), "A can no longer show a code")
        XCTAssertFalse(attempts.waitForNetwork(for: a))
        XCTAssertNil(attempts.shownCode)
        attempts.clearShown(for: a)   // A ending late must not touch B's screen
        XCTAssertTrue(attempts.show(code: "222 222", for: b))
        attempts.clearShown(for: a)
        XCTAssertEqual(attempts.shownCode, "222 222", "an old attempt ending never clears the newer one's code")
        attempts.cancel()
        XCTAssertNil(attempts.shownCode)
    }

    // MARK: I2 - a failed Keychain write keeps the old pairing; delete reports failure.

    func keychain(refusingAdds: Bool = false) -> PairingKeychain {
        PairingKeychain(service: "dev.kovan.app.test.\(name.hashValue)", dataProtectionKeychain: refusingAdds)
    }

    func pairing(_ token: String) throws -> Pairing {
        let o = try PairingOffer.parse("kovan://pair?v=1&host=100.64.0.1&port=8765&fp=\(String(repeating: "ab", count: 32))&code=\(String(repeating: "A", count: 43))")
        return Pairing(offer: o, token: token, deviceID: "d1", serverName: "my-mac")
    }

    func testI2AFailedReplacementKeepsTheOldPairing() throws {
        let store = keychain()
        defer { store.clear() }
        store.clear()
        XCTAssertTrue(store.save(try pairing("old")))
        // A writer whose add is refused for real (data protection keychain without the entitlement on macOS).
        // The old code deleted the item first and then failed to add, leaving nothing for the next launch.
        let refusing = keychain(refusingAdds: true)
        let fresh = PairingKeychain(service: "dev.kovan.app.test.fresh.\(name.hashValue)", dataProtectionKeychain: true)
        fresh.clear()
        XCTAssertFalse(fresh.save(try pairing("x")), "precondition: this writer's add really fails here")
        _ = refusing.save(try pairing("new"))
        let kept = try XCTUnwrap(store.load(), "a failed or partial write must never leave the phone unpaired")
        XCTAssertTrue(["old", "new"].contains(kept.token))
    }

    func testI2ClearReportsWhetherThePairingIsGone() throws {
        let store = keychain()
        store.clear()
        XCTAssertTrue(store.save(try pairing("t")))
        XCTAssertTrue(store.clear())
        XCTAssertNil(store.load())
        XCTAssertTrue(store.clear(), "nothing stored counts as cleared")
    }

    func testI2AFailedDeleteIsReportedAndThePairingStays() throws {
        let store = keychain()
        defer { store.clear() }
        store.clear()
        XCTAssertTrue(store.save(try pairing("kept")))
        // A delete the Keychain really refuses (data protection keychain without the entitlement on macOS).
        let refusing = keychain(refusingAdds: true)
        XCTAssertFalse(refusing.clear(), "a refused delete must be reported, so Unpair can say so")
        XCTAssertEqual(store.load()?.token, "kept", "the refused delete left the pairing on the phone")
    }

    // MARK: I3 - a slow session list does not hide a good Inbox.

    func testI3SessionsTimeoutDoesNotHideTheInbox() async throws {
        let port = try freePort()
        try startServer(port: port, mode: "slow-sessions")
        let o = try offer(port: port)
        let client = KovanClient(base: try XCTUnwrap(o.baseURL), fingerprint: fp, token: "tok-123", timeout: 1)
        let (sessions, inbox) = await client.readSessionsAndInbox()
        guard case .failure = sessions else { return XCTFail("sessions should time out") }
        guard case .success(let box) = inbox else { return XCTFail("the Inbox arrived and must be kept: \(inbox)") }
        XCTAssertEqual(box.data.items.first?.state, "blocked")
    }

    // MARK: I4 - failed/partial jobs never look successful; a missing items list is incomplete.

    func testI4MissingItemsIsIncompleteNeverAllClear() throws {
        for body in [#"{"captured_ms":1,"complete":true}"#, #"{"captured_ms":1,"complete":true,"items":null}"#] {
            let r = try JSONDecoder().decode(InboxReport.self, from: Data(body.utf8))
            XCTAssertFalse(r.complete, body)
            XCTAssertTrue(r.itemsMissing, body)
            XCTAssertEqual(r.notice, .incomplete, "never \"Nothing needs you\" without a list: \(body)")
        }
        let empty = try JSONDecoder().decode(InboxReport.self, from: Data(#"{"captured_ms":1,"complete":true,"items":[]}"#.utf8))
        XCTAssertTrue(empty.complete)
        XCTAssertFalse(empty.itemsMissing)
        XCTAssertEqual(empty.notice, .empty)
    }

    func testI4JobResultIsIndependentOfReviewState() throws {
        func job(_ state: String, _ outcome: String?) throws -> FlowJob {
            let o = outcome.map { ",\"outcome\":\"\($0)\"" } ?? ""
            return try JSONDecoder().decode(FlowJob.self, from: Data("{\"id\":\"t1\",\"state\":\"\(state)\"\(o)}".utf8))
        }
        XCTAssertEqual(try job("verified", "ok").result, .succeeded)
        XCTAssertEqual(try job("verified", "failed").result, .failed("failed"))
        XCTAssertEqual(try job("verified", "partial").result, .failed("partial"))
        XCTAssertEqual(try job("result", "something-new").result, .failed("something-new"))
        XCTAssertEqual(try job("verified", nil).result, .none)
        XCTAssertEqual(try job("verified", "").result, .none)
    }

    // MARK: #25 fix 1 - only applied results may change link and last reading.

    @MainActor
    func testFix1ALateOldSuccessCannotTurnANewerFailureIntoLive() {
        let order = ReadOrder()
        let a = order.ticket()   // A starts
        let b = order.ticket()   // B starts
        var shown = "old"
        let bResult = order.applied(b, Result<String, KovanError>.failure(.unreachable("timeout"))) { shown = $0 }
        XCTAssertEqual(RefreshVerdict.from(applied: [bResult].compactMap { $0 }), .failed(.unreachable("timeout")))
        let aResult = order.applied(a, Result<String, KovanError>.success("late A")) { shown = $0 }
        XCTAssertNil(aResult, "A was not applied")
        XCTAssertEqual(RefreshVerdict.from(applied: [aResult].compactMap { $0 }), .unchanged,
                       "a late old success must leave the newer failure in place")
        XCTAssertEqual(shown, "old")
        // The reverse: a newer success, then a late old failure.
        let c = order.ticket(), d = order.ticket()
        _ = order.applied(d, Result<String, KovanError>.success("D")) { shown = $0 }
        let late = order.applied(c, Result<String, KovanError>.failure(.server(500, ""))) { shown = $0 }
        XCTAssertEqual(RefreshVerdict.from(applied: [late].compactMap { $0 }), .unchanged)
        XCTAssertEqual(shown, "D")
        // Mixed applied results.
        XCTAssertEqual(RefreshVerdict.from(applied: [.success(()), .failure(.notFound)]), .partial(.notFound))
        XCTAssertEqual(RefreshVerdict.from(applied: [.success(()), .success(())]), .live)
    }

    // MARK: #25 fix 2 - the latest attempt's save failure is shown; superseded or cancelled errors are not.

    @MainActor
    func testFix2LatestAttemptMayReportAfterCommitOthersNever() {
        let attempts = PairingAttempts()
        let id = attempts.begin()
        XCTAssertTrue(attempts.commit(id) { /* the Keychain save fails inside */ })
        XCTAssertTrue(attempts.mayReport(id), "a failed save after the commit must be shown")
        let older = attempts.begin()
        let newer = attempts.begin()
        XCTAssertFalse(attempts.mayReport(older), "a superseded attempt shows nothing")
        XCTAssertTrue(attempts.mayReport(newer))
        attempts.cancel()
        XCTAssertFalse(attempts.mayReport(newer), "a cancelled attempt shows nothing")
    }

    // MARK: I5 - an older reply never overwrites a newer one.

    @MainActor
    func testI5OlderReplyCannotOverwriteANewerOne() {
        let order = ReadOrder()
        let first = order.ticket()
        let second = order.ticket()
        var shown = 0
        XCTAssertTrue(order.apply(second) { shown = 2 })
        XCTAssertFalse(order.apply(first) { shown = 1 }, "the older reply arrives last and is dropped")
        XCTAssertEqual(shown, 2)
        let third = order.ticket()
        XCTAssertTrue(order.apply(third) { shown = 3 })
        XCTAssertEqual(shown, 3)
    }
}
