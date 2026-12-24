import KovanKit
import SwiftUI

/// The place above the comb: the queen, the hive with its gate, and the workers that are out.
/// HiveStory says who is where and what changed; HiveFlight says where that is at a moment.
struct HiveHero: View {
    let bees: [HiveStory.Worker]
    let mood: HiveStory.Mood
    let tally: HiveStory.Tally
    let hasReading: Bool
    /// The name a person sees for a worker: the same name has the same bee on every screen.
    let name: (HiveStory.Worker) -> String

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var phase
    @State private var lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @State private var visible = false
    /// Everybody keeps her place in the air and at the queen while others come and go.
    @State private var places = HivePlaces()

    static let sceneHeight: CGFloat = 176

    private var still: Bool { reduceMotion || lowPower || mood == .asleep }

    var body: some View {
        let places = places.updated(for: bees)
        VStack(alignment: .leading, spacing: 0) {
            TimelineView(.animation(minimumInterval: 1.0 / 30, paused: still || !visible || phase != .active || MeasuringSwitch.stopsHeader)) { timeline in
                HiveScene(bees: bees, mood: mood, kinds: kinds, places: places, now: timeline.date, still: still)
            }
            .frame(height: Self.sceneHeight)
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: headline)
                    .font(.system(.title3, design: .rounded).weight(.bold))
                    .foregroundStyle(mood == .calling ? Theme.color(.coral) : Theme.textPrimary)
                Text(verbatim: detail)
                    .font(.subheadline)
                    .foregroundStyle(Theme.textSecondary)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.cellFill)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(Theme.cellStroke.opacity(0.45)))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: "\(headline). \(detail)"))
        .onChange(of: bees, initial: true) { _, now in self.places = self.places.updated(for: now) }
        .onAppear { visible = true }
        .onDisappear { visible = false }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange).receive(on: RunLoop.main)) { _ in
            lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
    }

    private var kinds: [String: WorkerKind] {
        Dictionary(bees.map { ($0.id, WorkerKind(for: name($0))) }, uniquingKeysWith: { first, _ in first })
    }

    var headline: String {
        switch mood {
        case .asleep: return String(localized: "The hive is out of reach")
        case .calling: return String(localized: "\(tally.waiting) agents need you")
        case .calm:
            if tally == HiveStory.Tally() { return String(localized: "The hive is empty") }
            if tally.working + tally.resting + tally.done == 0 { return String(localized: "The hive is quiet") }
            return tally.working > 0 ? String(localized: "The hive is busy") : String(localized: "The hive is resting")
        }
    }

    var detail: String {
        // While the computer does not answer these are old words, and the line says so.
        guard mood == .asleep else { return known ?? (mood == .calling ? String(localized: "Nobody else is at work") : String(localized: "No agents to show")) }
        guard hasReading else { return String(localized: "No reading yet") }
        return String(localized: "Last reading: \(known ?? String(localized: "no agents", comment: "Follows: Last reading:"))", comment: "The argument is a list like 3 working · 1 standby")
    }

    /// Who is there, in numbers. Nil: nobody.
    private var known: String? {
        let words = tally.parts(outOfReach: mood == .asleep).map { part in
            switch part {
            case .waiting(let n): String(localized: "\(n) agents need you")
            case .working(let n): String(localized: "\(n) working", comment: "How many agents work now")
            case .resting(let n): String(localized: "\(n) standby", comment: "How many agents are ready for new work")
            case .done(let n): String(localized: "\(n) done", comment: "How many agents have finished")
            case .unclear(let n): String(localized: "\(n) agents whose state is not known")
            case .down(let n): String(localized: "\(n) down", comment: "How many agents are not running")
            case .unread(let n): String(localized: "\(n) sessions that could not be read")
            }
        }
        return words.isEmpty ? nil : words.joined(separator: " · ")
    }
}

/// One frame of the place. A pure function of the story and the time.
struct HiveScene: View {
    let bees: [HiveStory.Worker]
    let mood: HiveStory.Mood
    let kinds: [String: WorkerKind]
    let places: HivePlaces
    let now: Date
    let still: Bool

    var body: some View {
        GeometryReader { geometry in
            let map = Map(size: geometry.size)
            let flying = spots(map)
            ZStack(alignment: .topLeading) {
                Canvas { context, _ in drawGround(in: context, map: map) }
                hive(.back, map)
                Canvas { context, _ in
                    var inside = context
                    inside.clip(to: Path(ellipseIn: map.opening))
                    drawBees(flying.filter(\.spot.inGate), in: inside, map: map)
                }
                hive(.front, map)
                Canvas { context, _ in
                    drawQueen(in: context, map: map)
                    drawBees(flying.filter { !$0.spot.inGate }, in: context, map: map)
                }
            }
            // The last reading of a Mac that does not answer: still there, clearly not live.
            .saturation(mood == .asleep ? 0.3 : 1)
            .opacity(mood == .asleep ? 0.7 : 1)
        }
        .accessibilityHidden(true)
    }

    private func hive(_ layer: HiveArt.Layer, _ map: Map) -> some View {
        HiveArt(layer: layer)
            .frame(width: map.hive.width, height: map.hive.height)
            .offset(x: map.hive.minX, y: map.hive.minY)
    }

    /// Where everything stands, for any width.
    struct Map {
        let size: CGSize

        var hive: CGRect {
            let side = size.height * 0.68
            return CGRect(x: size.width * 0.955 - side, y: size.height * 0.95 - side, width: side, height: side)
        }
        /// The see-through hole of the gate, in points.
        var opening: CGRect {
            CGRect(x: hive.minX + hive.width * HiveArt.gate.minX, y: hive.minY + hive.height * HiveArt.gate.minY,
                   width: hive.width * HiveArt.gate.width, height: hive.height * HiveArt.gate.height)
        }
        var gate: CGPoint { CGPoint(x: opening.midX / size.width, y: opening.midY / size.height) }
        var queen: CGPoint { CGPoint(x: 0.17, y: 0.57) }
        var queenSize: CGFloat { size.height * 0.56 }
    }

    // MARK: The bees

    private var time: Double { still ? 0 : now.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3600) }

    private struct Flying {
        let bee: HiveStory.Worker
        let spot: HiveFlight.Spot
        let heading: Angle
        let length: CGFloat
    }

    private func spots(_ map: Map) -> [Flying] {
        let flight = HiveFlight(gate: map.gate, queen: map.queen,
                                crowd: bees.filter { $0.place == .out }.count)
        return bees.compactMap { bee in
            func spot(_ date: Date) -> HiveFlight.Spot? {
                flight.spot(bee, seat: places[bee.id], now: date, still: still)
            }
            guard let here = spot(now) else { return nil }
            var heading = Angle.zero
            // One who waits looks at the person; the others look where they fly.
            if !still, let soon = spot(now.addingTimeInterval(0.05)) {
                let dx = (soon.x - here.x) * map.size.width, dy = (soon.y - here.y) * map.size.height
                if hypot(dx, dy) > 0.4, bee.place != .atQueen || abs(dx) > 0.4 { heading = .radians(atan2(dy, dx)) }
            }
            return Flying(bee: bee, spot: here, heading: heading, length: flight.length * map.size.height)
        }
    }

    private func drawBees(_ flying: [Flying], in context: GraphicsContext, map: Map) {
        let pictures = Pictures()
        for one in flying {
            var layer = context
            layer.opacity = min(1, one.spot.size * 4)
            let calls = one.bee.place == .atQueen
            // Small in the doorway, never a dot. The one who calls is as large as in a small group.
            let length = (calls ? max(one.length, map.size.height * 0.23) : one.length) * (0.45 + 0.55 * one.spot.size)
            drawCharacter(calls ? .workerCalling : one.bee.honey ? .workerWithHoney : .worker,
                          kind: kinds[one.bee.id] ?? .scout, in: &layer,
                          at: CGPoint(x: one.spot.x * map.size.width, y: one.spot.y * map.size.height),
                          size: length, heading: one.heading, phase: time + Double(places[one.bee.id].air) * 0.61, still: still,
                          glow: calls ? Theme.color(.coral) : nil, pictures: pictures)
        }
    }

    private func drawQueen(in context: GraphicsContext, map: Map) {
        var context = context
        var p = CGPoint(x: map.queen.x * map.size.width, y: map.queen.y * map.size.height)
        switch mood {
        case .calm:
            p.y += sin(1.5 * time) * map.size.height * 0.012
        case .calling:
            p.y -= still ? 0 : abs(sin(2.6 * time)) * map.size.height * 0.045
        case .asleep:
            break
        }
        let asleep = mood == .asleep
        let glow: Color = mood == .calling ? Theme.color(.coral) : Theme.accent.opacity(0.45)
        drawCharacter(asleep ? .queenAsleep : .queen, in: &context, at: p, size: map.queenSize, phase: time, still: still, glow: asleep ? nil : glow)
        if asleep {
            for (step, size) in [CGFloat(13), 17, 22].enumerated() {
                context.draw(Text(verbatim: "z").font(.system(size: size, weight: .bold, design: .rounded)).foregroundStyle(Theme.textSecondary),
                             at: CGPoint(x: p.x + map.queenSize * 0.42 + CGFloat(step) * 8,
                                         y: p.y - map.queenSize * 0.44 - CGFloat(step) * 12))
            }
        }
    }

    // MARK: The place

    private func drawGround(in context: GraphicsContext, map: Map) {
        let size = map.size
        let all = Path(CGRect(origin: .zero, size: size))
        context.fill(all, with: .linearGradient(
            Gradient(colors: [Theme.background, Theme.cellFill]), startPoint: .zero, endPoint: CGPoint(x: 0, y: size.height)))
        let light = CGPoint(x: map.hive.midX, y: map.hive.midY)
        context.fill(all, with: .radialGradient(
            Gradient(colors: [Theme.accent.opacity(mood == .asleep ? 0.08 : 0.34), Theme.accent.opacity(0)]),
            center: light, startRadius: 0, endRadius: size.width * 0.62))

        var hill = Path()
        hill.move(to: CGPoint(x: 0, y: size.height * 0.86))
        hill.addCurve(to: CGPoint(x: size.width, y: size.height * 0.84),
                      control1: CGPoint(x: size.width * 0.32, y: size.height * 0.74),
                      control2: CGPoint(x: size.width * 0.66, y: size.height * 0.95))
        hill.addLine(to: CGPoint(x: size.width, y: size.height))
        hill.addLine(to: CGPoint(x: 0, y: size.height))
        hill.closeSubpath()
        context.fill(hill, with: .linearGradient(
            Gradient(colors: [Theme.cellStroke.opacity(0.55), Theme.cellFill]),
            startPoint: CGPoint(x: 0, y: size.height * 0.78), endPoint: CGPoint(x: 0, y: size.height)))

        for (index, x) in [CGFloat(0.35), 0.425, 0.50, 0.575].enumerated() {
            let side = size.height * (index.isMultiple(of: 2) ? 0.27 : 0.21)
            var flower = context
            flower.translateBy(x: size.width * x, y: size.height * 0.95)
            flower.rotate(by: .radians(0.05 * sin(1.1 * time + Double(index) * 1.4)))
            drawPicture(index.isMultiple(of: 2) ? .daisy : .violet, in: &flower, rect: CGRect(x: -side / 2, y: -side, width: side, height: side))
        }
    }
}
