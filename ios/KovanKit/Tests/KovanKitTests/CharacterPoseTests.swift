@testable import KovanKit
import XCTest

final class CharacterPoseTests: XCTestCase {
    private func pose(_ heading: Double, phase: Double = 1, still: Bool = false, turns: Bool = true) -> CharacterPose {
        CharacterPose(heading: heading, phase: phase, still: still, turns: turns)
    }

    func testFlyingRightIsThePictureItself() {
        XCTAssertFalse(pose(0).mirrored)
        XCTAssertEqual(pose(0).tilt, 0, accuracy: 1e-12)
    }

    func testFlyingLeftMirrorsAndStaysLevel() {
        XCTAssertTrue(pose(.pi).mirrored)
        XCTAssertEqual(pose(.pi).tilt, 0, accuracy: 1e-12)
        XCTAssertTrue(pose(-.pi).mirrored)
    }

    /// Down on the screen lowers the head on both sides; up raises it.
    func testTheHeadPointsWhereSheFlies() {
        XCTAssertGreaterThan(pose(0.5).tilt, 0.2)
        XCTAssertGreaterThan(pose(.pi - 0.5).tilt, 0.2)
        XCTAssertLessThan(pose(-0.5).tilt, -0.2)
        XCTAssertLessThan(pose(.pi + 0.5).tilt, -0.2)
    }

    func testNoDirectionTurnsHerOver() {
        for i in 0..<720 {
            let p = pose(Double(i) / 720 * 4 * .pi - 2 * .pi)
            XCTAssertLessThanOrEqual(p.tilt.magnitude, CharacterPose.steepest)
        }
        XCTAssertEqual(pose(.pi / 2).tilt, CharacterPose.steepest, accuracy: 1e-12)
        XCTAssertEqual(pose(-.pi / 2).tilt, -CharacterPose.steepest, accuracy: 1e-12)
    }

    func testAFacingCharacterNeitherMirrorsNorTilts() {
        let p = pose(.pi - 0.6, turns: false)
        XCTAssertFalse(p.mirrored)
        XCTAssertEqual(p.tilt, 0)
    }

    func testAFacingCharacterSwaysOnlyWhileSheMoves() {
        func sway(_ t: Double, still: Bool = false) -> Double {
            CharacterPose(heading: 2, phase: t, still: still, turns: false, rock: 0.1).tilt
        }
        let all = stride(from: 0.0, to: 1.5, by: 0.01).map { sway($0) }
        XCTAssertEqual(all.max()!, 0.1, accuracy: 0.001)
        XCTAssertEqual(all.min()!, -0.1, accuracy: 0.001)
        XCTAssertEqual(sway(0.375, still: true), 0)
        XCTAssertEqual(CharacterPose(heading: 0, phase: 0.375, still: false, turns: true, rock: 0.1).tilt, 0)
    }

    func testABeatShowsEveryPictureInOrder() {
        // From 1 s on, clear of a blink; 4.5 beats a second.
        let start = 9.0 / 4.5
        let seen = (0..<CharacterPose.beats).map { i in
            pose(0, phase: start + (Double(i) + 0.5) / (4.5 * Double(CharacterPose.beats))).picture
        }
        XCTAssertEqual(seen, (0..<CharacterPose.beats).map { .beat($0) })
    }

    func testStillMeansNoBeatAndNoBlink() {
        for t in stride(from: 0.0, to: 12, by: 0.01) {
            XCTAssertEqual(pose(0, phase: t, still: true).picture, .still)
        }
    }

    func testSheBlinksShortlyAndRarely() {
        let step = 1.0 / 60
        let closed = stride(from: 0.0, to: 120, by: step).filter { CharacterPose.blinks(at: $0) }.count
        let share = Double(closed) * step / 120
        XCTAssertGreaterThan(share, 0.02)
        XCTAssertLessThan(share, 0.06)
    }

    /// A bee may start before time zero (her own offset): the beat runs on in the same order.
    func testTheBeatRunsOnBeforeTimeZero() {
        XCTAssertEqual(CharacterPose.wrap(-0.25, 1), 0.75, accuracy: 1e-12)
        XCTAssertEqual(CharacterPose.wrap(-4.7, 4.7), 0, accuracy: 1e-12)
        XCTAssertEqual(pose(0, phase: -1.0 / 4.5 * 0.1).picture, .beat(CharacterPose.beats - 1))
    }

    func testAnyTimeGivesAPicture() {
        for t in [-1e9, -3.3, -0.0001, 0, 7.77, 1e9] {
            if case .beat(let i) = pose(0, phase: t).picture { XCTAssertTrue((0..<CharacterPose.beats).contains(i), "\(t)") }
        }
        XCTAssertEqual(pose(0, phase: .nan).picture, .still)
        XCTAssertEqual(pose(.nan).tilt, 0)
        XCTAssertFalse(pose(.infinity).mirrored)
    }

    /// Fixed values: a change here gives people other bees than the ones they know.
    func testANameKeepsItsWorker() {
        let known = ["planner", "builder", "reviewer", "tester", "docs", "helper"].map { WorkerKind(for: $0) }
        XCTAssertEqual(known, [.veteran, .rover, .scout, .veteran, .veteran, .builder])
        XCTAssertEqual(WorkerKind(for: "tester"), WorkerKind(for: "tester"))
    }

    func testTheWorkersAreSpreadOverTheNames() {
        var count: [WorkerKind: Int] = [:]
        for i in 0..<400 { count[WorkerKind(for: "agent-\(i)"), default: 0] += 1 }
        for kind in WorkerKind.allCases { XCTAssertGreaterThan(count[kind, default: 0], 60, "\(kind)") }
        XCTAssertNotNil(WorkerKind(for: ""))
    }
}
