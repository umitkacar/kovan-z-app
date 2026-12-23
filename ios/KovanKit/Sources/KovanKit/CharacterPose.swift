import Foundation

/// How a character looks at one moment: which picture of the wing beat, mirrored or not, how far tilted.
/// Pure functions of time and direction, so the same bee looks the same on every screen.
public struct CharacterPose: Equatable, Sendable {
    public enum Picture: Equatable, Sendable { case beat(Int), blink, still }

    public let picture: Picture
    /// She flies to the left: the picture is mirrored, never turned over.
    public let mirrored: Bool
    /// Radians, applied inside the mirrored picture: positive lowers the head.
    public let tilt: Double

    /// Pictures in one wing beat.
    public static let beats = 4
    /// The steepest tilt. A bee that flies straight up still does not stand on her tail.
    public static let steepest = 0.42

    /// - Parameters:
    ///   - heading: direction of flight on the screen in radians; 0 = right, positive = down.
    ///   - phase: seconds. Give every bee her own offset, then wings and blinks do not run in step.
    ///   - turns: false for a character who faces the person: the direction neither mirrors nor tilts her.
    ///   - rock: how far a facing character sways from side to side, in radians.
    public init(heading: Double, phase: Double, still: Bool, turns: Bool, beatsPerSecond: Double = 4.5, rock: Double = 0) {
        picture = Self.picture(phase: phase, still: still, beatsPerSecond: beatsPerSecond)
        guard turns, heading.isFinite else {
            mirrored = false
            tilt = turns || still || !phase.isFinite ? 0 : rock * sin(2 * .pi * Self.wrap(phase, 1.5) / 1.5)
            return
        }
        mirrored = cos(heading) < -1e-9
        // The climb or dive against the horizon, softened and limited.
        tilt = max(-Self.steepest, min(Self.steepest, asin(sin(heading)) * 0.55))
    }

    static func picture(phase: Double, still: Bool, beatsPerSecond: Double) -> Picture {
        guard !still, phase.isFinite else { return .still }
        if blinks(at: phase) { return .blink }
        return .beat(Int(wrap(phase * beatsPerSecond, 1) * Double(beats)) % beats)
    }

    /// Eyes close for about an eighth of a second, a little irregularly.
    static func blinks(at phase: Double) -> Bool {
        wrap(phase, 4.7) < 0.13 || (wrap(phase, 11.9) - 6.1).magnitude < 0.065
    }

    /// A remainder that is never negative, also for times before zero.
    static func wrap(_ x: Double, _ period: Double) -> Double {
        let r = x.truncatingRemainder(dividingBy: period)
        return r < 0 ? r + period : r
    }
}

/// The four workers. Each is a person of her own, with a mark that reads at a small size.
public enum WorkerKind: Int, CaseIterable, Sendable {
    /// Goggles on the forehead.
    case scout
    /// A scarf in the wind.
    case rover
    /// A strap and a pouch.
    case builder
    /// A nick in the wing, a bandaged leg.
    case veteran

    /// The same name always gets the same worker, on every phone and after every start.
    /// Use the name a person sees (the window or the name they gave), not the pane id, which changes.
    public init(for name: String) {
        // Swift's own hash changes from launch to launch. This is FNV-1a with the finish of MurmurHash3, so that names
        // which differ in one letter still get different bees. The number was picked so that common agent names spread
        // evenly over the four. Never change it: everybody would lose the bee they know.
        var h: UInt64 = 0xcbf2_9ce4_8422_2325 ^ 17917
        for byte in name.utf8 { h = (h ^ UInt64(byte)) &* 0x100_0000_01b3 }
        h = (h ^ (h >> 33)) &* 0xff51_afd7_ed55_8ccd
        h = (h ^ (h >> 33)) &* 0xc4ce_b9fe_1a85_ec53
        h ^= h >> 33
        self = Self.allCases[Int(h % UInt64(Self.allCases.count))]
    }
}
