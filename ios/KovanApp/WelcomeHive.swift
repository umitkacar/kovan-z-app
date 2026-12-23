import KovanKit
import SwiftUI

/// The scene on the pairing screen: the queen at her hive, and four workers who fly out and come home with honey.
/// It is an illustration: no Mac is paired yet, so nobody here stands for a real agent.
/// Everything is a function of time, so a frame never depends on the one before it.
struct WelcomeHive: View {
    var paused = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var phase
    @State private var lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled

    private var still: Bool { reduceMotion || lowPower }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30, paused: paused || still || phase != .active)) { timeline in
            WelcomeScene(time: still ? WelcomeScene.stillTime : timeline.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3600),
                         still: still)
        }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange)
            .receive(on: DispatchQueue.main)) { _ in
            lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
        .accessibilityHidden(true)
    }
}

/// One frame of it.
struct WelcomeScene: View {
    let time: Double
    var still = false
    /// The moment shown when nothing moves: three workers out, one leaving the gate.
    static let stillTime = 64.5

    /// One worker's round trip. The points are fractions of the scene; both ways start and end in the gate.
    private struct Trip {
        let kind: WorkerKind
        let out: CGPoint, far: CGPoint, home: CGPoint
        let period: Double, offset: Double
    }

    private static let trips = [
        Trip(kind: .scout, out: CGPoint(x: 0.44, y: 1.02), far: CGPoint(x: 0.40, y: 0.16), home: CGPoint(x: 0.62, y: 0.30), period: 9.0, offset: 0),
        Trip(kind: .rover, out: CGPoint(x: 0.98, y: 0.98), far: CGPoint(x: 0.90, y: 0.20), home: CGPoint(x: 0.96, y: 0.62), period: 10.4, offset: 3.1),
        Trip(kind: .builder, out: CGPoint(x: 0.56, y: 0.52), far: CGPoint(x: 0.41, y: 0.70), home: CGPoint(x: 0.50, y: 1.00), period: 8.2, offset: 5.2),
        Trip(kind: .veteran, out: CGPoint(x: 0.42, y: 0.72), far: CGPoint(x: 0.62, y: 0.17), home: CGPoint(x: 0.36, y: 0.52), period: 11.2, offset: 8.9)
    ]

    var body: some View {
        GeometryReader { geometry in
            let place = Place(size: geometry.size)
            let flying = Self.trips.map { flight($0, place) }
            ZStack(alignment: .topLeading) {
                light(place)
                Canvas { ctx, _ in flowers(&ctx, place) }
                hive(.back, place)
                Canvas { ctx, _ in
                    ctx.clip(to: Path(ellipseIn: place.gate))
                    workers(flying.filter(\.inGate), &ctx, place)
                }
                hive(.front, place)
                Canvas { ctx, _ in
                    queen(&ctx, place)
                    workers(flying.filter { !$0.inGate }, &ctx, place)
                }
            }
        }
    }

    private struct Place {
        let size: CGSize

        var hive: CGRect {
            let side = min(size.height * 0.84, size.width * 0.66)
            return CGRect(x: size.width * 0.70 - side / 2, y: size.height * 0.97 - side, width: side, height: side)
        }
        var gate: CGRect {
            CGRect(x: hive.minX + hive.width * HiveArt.gate.minX, y: hive.minY + hive.height * HiveArt.gate.minY,
                   width: hive.width * HiveArt.gate.width, height: hive.height * HiveArt.gate.height)
        }
        /// The queen's height with her crown.
        var queen: CGFloat { hive.height * 0.62 }
        /// A worker's body length.
        var worker: CGFloat { hive.height * 0.20 }

        func point(_ unit: CGPoint) -> CGPoint { CGPoint(x: unit.x * size.width, y: unit.y * size.height) }
    }

    private func hive(_ layer: HiveArt.Layer, _ place: Place) -> some View {
        HiveArt(layer: layer)
            .frame(width: place.hive.width, height: place.hive.height)
            .offset(x: place.hive.minX, y: place.hive.minY)
    }

    // MARK: The bees

    private struct Flying {
        let kind: WorkerKind
        let at: CGPoint, heading: Angle
        /// 0 deep in the gate, 1 outside.
        let outside: Double
        let honey: Bool
        let phase: Double

        var inGate: Bool { outside < 0.45 }
    }

    private func flight(_ trip: Trip, _ place: Place) -> Flying {
        let turn = (time + trip.offset) / trip.period
        let u = turn - turn.rounded(.down)
        let before = point(trip, max(0, u - 0.004), place), after = point(trip, min(1, u + 0.004), place)
        return Flying(kind: trip.kind, at: point(trip, u, place),
                      heading: .radians(atan2(after.y - before.y, after.x - before.x)),
                      outside: smooth(min(u, 1 - u) / 0.16), honey: u > 0.5, phase: time + trip.offset)
    }

    /// Out along one bend, home along another; slow at the far point, as over a flower.
    private func point(_ trip: Trip, _ u: Double, _ place: Place) -> CGPoint {
        let leaving = u < 0.5
        let s = smooth(leaving ? u * 2 : 2 - u * 2), r = 1 - s
        let gate = CGPoint(x: place.gate.midX, y: place.gate.midY)
        let bend = place.point(leaving ? trip.out : trip.home), far = place.point(trip.far)
        return CGPoint(x: r * r * gate.x + 2 * r * s * bend.x + s * s * far.x,
                       y: r * r * gate.y + 2 * r * s * bend.y + s * s * far.y)
    }

    private func workers(_ flying: [Flying], _ ctx: inout GraphicsContext, _ place: Place) {
        let pictures = Pictures()
        for one in flying {
            var bee = ctx
            bee.opacity = min(1, one.outside * 5)
            drawCharacter(one.honey ? .workerWithHoney : .worker, kind: one.kind, in: &bee, at: one.at,
                          size: place.worker * (0.55 + 0.45 * one.outside), heading: one.heading,
                          phase: one.phase, still: still, pictures: pictures)
        }
    }

    private func queen(_ ctx: inout GraphicsContext, _ place: Place) {
        var p = place.point(CGPoint(x: 0.235, y: 0.52))
        if !still { p.y += sin(1.5 * time) * place.queen * 0.025 }
        drawCharacter(.queen, in: &ctx, at: p, size: place.queen, phase: time, still: still, glow: Theme.accent.opacity(0.5))
    }

    // MARK: The place

    /// A view, not a part of a Canvas: it fades out beyond the scene instead of ending at its edge.
    private func light(_ place: Place) -> some View {
        let reach = place.hive.width * 0.95
        return Circle()
            .fill(RadialGradient(colors: [Theme.accent.opacity(0.32), Theme.accent.opacity(0)],
                                 center: .center, startRadius: 0, endRadius: reach))
            .frame(width: 2 * reach, height: 2 * reach)
            .position(x: place.hive.midX, y: place.hive.midY)
    }

    private func flowers(_ ctx: inout GraphicsContext, _ place: Place) {
        let side = place.hive.height * 0.17
        for (picture, x) in [(ArtPicture.violet, 0.335), (.daisy, 0.40), (.violet, 0.465), (.daisy, 0.945)] {
            drawPicture(picture, in: &ctx, rect: CGRect(x: place.size.width * x - side / 2, y: place.size.height * 0.955 - side,
                                                        width: side, height: side))
        }
    }

    private func smooth(_ x: Double) -> Double {
        let c = min(1, max(0, x))
        return c * c * (3 - 2 * c)
    }
}
