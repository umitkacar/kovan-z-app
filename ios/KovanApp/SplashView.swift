import KovanKit
import SwiftUI

/// The opening, once per cold launch: the hive springs up, workers leave it and come home with honey, the queen
/// comes out, the name appears, and the camera flies in through the entrance: the app opens inside the hive.
/// A tap flies in at once and faster. Reduce Motion and VoiceOver go straight in; Low Power Mode shows one still picture.
struct SplashView: View {
    var onFinish: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.scenePhase) private var phase
    @State private var start = Date()
    /// When the flight through the entrance begins; a tap moves it to now.
    @State private var entry = HiveOpening.entry
    @State private var entryLength = HiveOpening.entryLength
    @State private var finished = false

    private var still: Bool { reduceMotion || ProcessInfo.processInfo.isLowPowerModeEnabled }

    var body: some View {
        Group {
            if still {
                canvas(time: HiveOpening.still, entry: .infinity)
            } else {
                TimelineView(.animation(minimumInterval: 1.0 / 30)) { timeline in
                    canvas(time: timeline.date.timeIntervalSince(start), entry: entry)
                }
            }
        }
        .ignoresSafeArea()
        .contentShape(Rectangle())
        .onTapGesture(perform: skip)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: HiveOpening.name))
        .accessibilityAddTraits(.isButton)
        .accessibilityHint("Skips the opening")
        .accessibilityAction { finish() }
        .onChange(of: phase, initial: true) { _, now in
            // Without the scene there is no sound of it either.
            guard now != .background, !still, !voiceOver else { return }
            Sounds.shared.open(since: start) { !finished && Date().timeIntervalSince(start) < 1.5 }
        }
        .task(id: [voiceOver || reduceMotion ? 1 : 0, still ? 1 : 0, entry]) {
            let end = voiceOver || reduceMotion ? 0 : still ? 0.9 : entry + entryLength - Date().timeIntervalSince(start)
            do {
                try await Task.sleep(for: .seconds(max(0, end)))
                finish()
            } catch {
                // A tap, VoiceOver or a change of the motion setting restarts this timer.
            }
        }
    }

    private func canvas(time: Double, entry: Double) -> some View {
        Canvas { context, size in
            HiveOpening(size: size).draw(context, time: time, entry: entry, entryLength: entryLength)
        }
        .accessibilityHidden(true)
    }

    private func skip() {
        guard !still else { return finish() }
        let now = Date().timeIntervalSince(start)
        guard now < entry else { return }   // already on the way in
        Sounds.shared.leaveOpening()
        entryLength = HiveOpening.tapLength
        entry = now
    }

    private func finish() {
        guard !finished else { return }
        finished = true
        onFinish()
    }
}

/// The whole opening as a function of time: no frame depends on the one before it. The hive, the workers and the queen
/// are the app's own characters (BeeArt).
struct HiveOpening {
    static let entry = 2.4
    static let entryLength = 0.55
    /// After a tap the person wants the app, not the flight.
    static let tapLength = 0.35
    /// The name of the app in the language on the screen: Hive-Z, in Turkish Kovan-Z. Always spelled exactly so.
    static var name: String { String(localized: "app.name", defaultValue: "Hive-Z", comment: "The name of the app. The program on the computer is KOVAN in every language") }
    /// The finished picture, before the camera moves.
    static let still = 2.35

    let size: CGSize

    private var unit: CGFloat { min(size.width / 390, size.height / 760) }
    private var floor: CGPoint { CGPoint(x: size.width / 2, y: size.height * 0.6) }

    // MARK: easing

    static func ramp(_ t: Double, _ a: Double, _ b: Double) -> Double { min(1, max(0, (t - a) / (b - a))) }
    static func smooth(_ p: Double) -> Double { p * p * (3 - 2 * p) }
    /// Reaches 1, passes it a little and settles.
    static func spring(_ p: Double) -> Double {
        p <= 0 ? 0 : (p >= 1 ? 1 : 1 - pow(2, -9 * p) * cos(p * 3.1 * .pi) * (1 - p * 0.2))
    }

    // MARK: the hive's place

    /// The hive's square picture at rest; its landing board stands on the floor.
    private var hiveRect: CGRect {
        let side = 262 * unit
        return CGRect(x: floor.x - side / 2, y: floor.y - 0.94 * side, width: side, height: side)
    }

    private static func part(_ unitRect: CGRect, of r: CGRect) -> CGRect {
        CGRect(x: r.minX + unitRect.minX * r.width, y: r.minY + unitRect.minY * r.height,
               width: unitRect.width * r.width, height: unitRect.height * r.height)
    }

    private var gate: CGRect { Self.part(HiveArt.gate, of: hiveRect) }
    private var door: CGPoint { CGPoint(x: gate.midX, y: gate.midY) }

    /// Springs up from the floor, then breathes a little while bees go through the gate.
    /// An early tap starts the flight while it still springs: it settles on the way in, so the camera meets the gate.
    private func hiveRect(at t: Double, flight: Double) -> CGRect {
        let r = hiveRect, grow = CGFloat(Self.spring(Self.ramp(t, 0, 0.7)))
        let breath = CGFloat(0.01 * sin(t * 9) * Self.ramp(t, 0.5, 0.8) * (1 - Self.ramp(t, 1.9, 2.3)))
        let w = r.width * ((2 - grow) * (0.55 + 0.45 * grow) + breath), h = r.height * max(0.01, grow - breath)
        let settled = CGFloat(Self.smooth(Self.ramp(flight, 0, 0.6)))
        let width = w + (r.width - w) * settled, height = h + (r.height - h) * settled
        return CGRect(x: floor.x - width / 2, y: floor.y - 0.94 * height, width: width, height: height)
    }

    /// The zoom at which the gate, an ellipse in the middle of the screen, holds all four corners.
    private var fullZoom: CGFloat { 1.08 * hypot(size.width / gate.width, size.height / gate.height) }

    // MARK: drawing

    func draw(_ context: GraphicsContext, time t: Double, entry: Double, entryLength: Double = Self.entryLength) {
        let pictures = Pictures()
        let flight = Self.ramp(t, entry, entry + entryLength)
        // Zoom grows evenly to the eye when its logarithm moves.
        let zoom = CGFloat(exp(log(Double(fullZoom)) * pow(flight, 1.6)))
        let calm = 1 - Self.ramp(flight, 0, 0.35)   // the words and lights leave first

        context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Theme.background))

        var scene = context
        let glide = CGFloat(Self.smooth(flight))
        scene.translateBy(x: door.x + (size.width / 2 - door.x) * glide, y: door.y + (size.height / 2 - door.y) * glide)
        scene.scaleBy(x: zoom, y: zoom)
        scene.translateBy(x: -door.x, y: -door.y)

        lights(scene, t: t, strength: calm)
        comb(scene, t: t, strength: calm)

        let bees = crew(t)
        for bee in bees where bee.place == .behind { draw(bee, in: scene, t: t, pictures) }
        hive(scene, bees: bees, t: t, flight: flight, pictures)
        ring(scene, t: t, strength: calm)
        // After an early tap somebody may still be in front of the gate: she fades before the camera is there.
        var near = scene
        near.opacity = 1 - Self.ramp(flight, 0.4, 0.75)
        for bee in bees where bee.place == .front { draw(bee, in: near, t: t, pictures) }
        if t >= Self.queenLeaves { queen(near, t: t, pictures) }
        words(scene, t: t, strength: calm)
    }

    /// The lit inside, whoever is in the gate, then the front with its see-through hole over them.
    private func hive(_ ctx: GraphicsContext, bees: [Worker], t: Double, flight: Double, _ pictures: Pictures) {
        guard t > 0 else { return }
        let rect = hiveRect(at: t, flight: flight)
        var c = ctx
        c.opacity = max(Self.ramp(t, 0, 0.12), Self.ramp(flight, 0, 0.2))
        glow(c, at: CGPoint(x: floor.x, y: floor.y), radius: 120 * unit, squash: 0.1, color: .black, opacity: 0.45)
        drawPicture(.hiveBack, in: &c, rect: rect, pictures: pictures)
        for bee in bees where bee.place == .gate { draw(bee, in: c, t: t, pictures) }
        if t < Self.queenLeaves { queen(c, t: t, pictures) }
        if flight > 0 {
            // The gate becomes a window: the app is behind it. Cut before the front is drawn, so its rim stays whole.
            var hole = ctx
            hole.blendMode = .destinationOut
            hole.fill(Path(ellipseIn: Self.part(HiveArt.gate, of: rect).insetBy(dx: -unit * 0.5, dy: -unit * 0.5)),
                      with: .color(.black.opacity(Self.ramp(flight, 0.12, 0.5))))
        }
        drawPicture(.hiveFront, in: &c, rect: rect, pictures: pictures)
        if flight > 0 { drawPicture(.gate, in: &c, rect: Self.part(HiveArt.closeUp, of: rect), pictures: pictures) }
    }

    /// A soft light without a blur filter: the camera comes very close, a filter would cost frames there.
    private func glow(_ ctx: GraphicsContext, at p: CGPoint, radius: CGFloat, squash: CGFloat = 1, color: Color, opacity: Double) {
        guard opacity > 0.003, radius > 0.5 else { return }
        var c = ctx
        c.translateBy(x: p.x, y: p.y)
        c.scaleBy(x: 1, y: squash)
        c.fill(Path(ellipseIn: CGRect(x: -radius, y: -radius, width: 2 * radius, height: 2 * radius)),
               with: .radialGradient(Gradient(colors: [color.opacity(opacity), color.opacity(opacity * 0.38), color.opacity(0)]),
                                     center: .zero, startRadius: 0, endRadius: radius))
    }

    private static let honey = Color(red: 1, green: 0.71, blue: 0.18)
    private static let light = Color(red: 1, green: 0.88, blue: 0.54)
    private static let amber = Color(red: 1, green: 0.54, blue: 0.12)
    private static let rose = Color(red: 0.91, green: 0.47, blue: 0.55)

    private func lights(_ ctx: GraphicsContext, t: Double, strength: Double) {
        let on = Self.smooth(Self.ramp(t, 0.9, 1.7)) * strength
        let c = CGPoint(x: floor.x, y: floor.y - 110 * unit)
        glow(ctx, at: c, radius: 250 * unit, color: Self.honey, opacity: 0.16 * Self.ramp(t, 0, 0.5) * strength + 0.2 * on)
        glow(ctx, at: CGPoint(x: c.x - 150 * unit, y: c.y + 60 * unit), radius: 190 * unit, color: Self.amber, opacity: 0.26 * on)
        glow(ctx, at: CGPoint(x: c.x + 150 * unit, y: c.y + 40 * unit), radius: 190 * unit, color: Self.rose, opacity: 0.22 * on)
        glow(ctx, at: CGPoint(x: c.x, y: c.y - 170 * unit), radius: 170 * unit, color: Self.light, opacity: 0.2 * on)
    }

    /// A faint honeycomb that lights up outward from the hive.
    private func comb(_ ctx: GraphicsContext, t: Double, strength: Double) {
        guard unit > 0 else { return }   // before the first layout: the number of columns would be 0/0
        let r = 34 * unit, w = r * CGFloat(3.0.squareRoot())
        let c = CGPoint(x: floor.x, y: floor.y - 100 * unit)
        // As far as the farthest corner, so that it does not end in the middle of a phone on its side.
        let reach = max(520 * unit, 1.15 * hypot(size.width / 2, max(c.y, size.height - c.y)))
        let columns = Int((size.width / 2 / w).rounded(.up)), above = Int((c.y / (r * 1.5)).rounded(.up)), below = Int(((size.height - c.y) / (r * 1.5)).rounded(.up))
        for row in -above...below {
            for column in -columns...columns {
                let p = CGPoint(x: c.x + (CGFloat(column) + (row % 2 == 0 ? 0 : 0.5)) * w, y: c.y + CGFloat(row) * r * 1.5)
                let d = Double(hypot(p.x - c.x, p.y - c.y) / (0.75 * reach))
                let wave = Self.ramp(t, 0.15 + d * 0.9, 0.55 + d * 0.9)
                let opacity = (0.1 * wave + 0.3 * sin(wave * .pi)) * max(0, 1 - d * 0.75) * strength
                guard opacity > 0.01 else { continue }
                let cell = Hexagon().path(in: CGRect(x: p.x - w / 2 + 2, y: p.y - r + 2, width: w - 4, height: 2 * r - 4))
                ctx.stroke(cell, with: .color(Theme.accent.opacity(opacity)), lineWidth: 1.2 * unit)
            }
        }
    }

    private func ring(_ ctx: GraphicsContext, t: Double, strength: Double) {
        for delay in [1.62, 1.84] {
            let p = Self.ramp(t, delay, delay + 0.75)
            guard p > 0, p < 1 else { continue }
            let r = (40 + 145 * CGFloat(1 - pow(1 - p, 3))) * unit, c = queenSeat
            let hexagon = Hexagon().path(in: CGRect(x: c.x - r * 0.866, y: c.y - r, width: r * 1.732, height: 2 * r))
            ctx.stroke(hexagon, with: .color(Self.light.opacity(0.55 * (1 - p) * strength)), lineWidth: 2 * unit)
        }
    }

    // MARK: the workers

    private struct Worker {
        enum Place { case behind, gate, front }
        var kind: WorkerKind
        var p: CGPoint
        var size: CGFloat
        var heading: Angle
        var place: Place
        var honey: Bool
        var phase: Double
    }

    /// Where each worker is around the hive when the picture is finished: degrees from the front (0), + to the right,
    /// and her height above the floor. Beyond 90 degrees she is behind the hive; every one is out before she gets there.
    private static let rounds: [(kind: WorkerKind, turn: Double, level: Double)] = [
        (.rover, -236, -176), (.builder, -100, -96), (.scout, 84, -112), (.veteran, 40, -26), (.rover, -38, -206)
    ]
    /// They come home before and after the queen, so that the gate is hers when she shows herself.
    private static let homes: [(kind: WorkerKind, from: CGPoint, bend: CGPoint, leave: Double)] = [
        (.builder, CGPoint(x: -0.15, y: 0.24), CGPoint(x: 0.12, y: 0.62), 0),
        (.scout, CGPoint(x: 1.15, y: 0.3), CGPoint(x: 0.86, y: 0.66), 0.92),
        (.veteran, CGPoint(x: -0.15, y: 0.74), CGPoint(x: 0.2, y: 0.72), 1.28)
    ]
    private var bodyLength: CGFloat { 50 * unit }
    /// A bee this small fits in the gate.
    private var gateLength: CGFloat { gate.width * 0.5 }

    /// Workers that leave through the gate and circle the hive, passing behind it, and workers that come home with honey.
    private func crew(_ t: Double) -> [Worker] {
        var all: [Worker] = []
        for (i, round) in Self.rounds.enumerated() {
            let leave = 0.34 + Double(i) * 0.1
            guard t > leave else { continue }
            let here = outbound(i, t, leave), next = outbound(i, t + 0.02, leave), p = here.out
            all.append(Worker(kind: round.kind, p: here.p,
                              size: (gateLength + (bodyLength - gateLength) * CGFloat(p)) * (1 + 0.16 * here.depth * CGFloat(p)),
                              heading: heading(here.p, next.p), place: p < 0.12 ? .gate : here.depth >= 0 ? .front : .behind,
                              honey: false, phase: t + Double(i) * 1.37 + 0.6))
        }
        for (i, home) in Self.homes.enumerated() {
            let p = Self.ramp(t, home.leave, home.leave + 0.9)
            guard p > 0, p < 1 else { continue }
            let here = inbound(home.from, home.bend, p), next = inbound(home.from, home.bend, min(1, p + 0.02))
            let near = CGFloat(Self.smooth(Self.ramp(p, 0.62, 0.95)))
            all.append(Worker(kind: home.kind, p: here, size: bodyLength * 1.1 + (gateLength * 0.8 - bodyLength * 1.1) * near,
                              heading: heading(here, next), place: p > 0.93 ? .gate : .front, honey: true, phase: t + Double(i) * 0.83 + 1))
        }
        return all
    }

    private func outbound(_ i: Int, _ t: Double, _ leave: Double) -> (p: CGPoint, depth: CGFloat, out: Double) {
        let p = Self.smooth(Self.ramp(t, leave, leave + 0.75)), round = Self.rounds[i]
        let angle = round.turn * .pi / 180 * (t - leave) / (Self.still - leave)
        let orbit = CGPoint(x: floor.x + CGFloat(152 * sin(angle)) * unit,
                            y: floor.y + CGFloat(round.level + 22 * cos(angle) + 4 * sin(t * 4 + Double(i))) * unit)
        return (CGPoint(x: door.x + (orbit.x - door.x) * CGFloat(p), y: door.y + (orbit.y - door.y) * CGFloat(p)), CGFloat(cos(angle)), p)
    }

    private func inbound(_ from: CGPoint, _ bend: CGPoint, _ p: Double) -> CGPoint {
        let s = CGFloat(1 - pow(1 - p, 1.7)), r = 1 - s
        let a = CGPoint(x: from.x * size.width, y: from.y * size.height), b = CGPoint(x: bend.x * size.width, y: bend.y * size.height)
        return CGPoint(x: r * r * a.x + 2 * r * s * b.x + s * s * door.x, y: r * r * a.y + 2 * r * s * b.y + s * s * door.y)
    }

    private func heading(_ a: CGPoint, _ b: CGPoint) -> Angle { .radians(atan2(Double(b.y - a.y), Double(b.x - a.x))) }

    private func draw(_ bee: Worker, in ctx: GraphicsContext, t: Double, _ pictures: Pictures) {
        var c = ctx
        drawCharacter(bee.honey ? .workerWithHoney : .worker, kind: bee.kind, in: &c, at: bee.p, size: bee.size,
                      heading: bee.heading, phase: bee.phase, pictures: pictures)
    }

    // MARK: the queen and the name

    private static let queenLeaves = 1.12
    private var queenSeat: CGPoint { CGPoint(x: floor.x, y: floor.y - 296 * unit) }

    /// She shows herself in the gate, then flies past the front of the hive to her place above it.
    private func queen(_ ctx: GraphicsContext, t: Double, _ pictures: Pictures) {
        let show = Self.smooth(Self.ramp(t, 0.85, Self.queenLeaves)), p = Self.ramp(t, Self.queenLeaves, 1.8)
        guard show > 0 else { return }
        let s = CGFloat(Self.smooth(p)), q = p - 1
        let rise = CGFloat(Self.smooth(p) * (1 + 1.4 * q * q * p))
        let seat = queenSeat, small = gate.height * 0.8, tall = 132 * unit
        let hover = CGFloat(4 * sin(t * 3.2) * Self.ramp(t, 1.7, 2)) * unit
        // In the gate she comes up from below its rim.
        let at = CGPoint(x: door.x + (seat.x - door.x) * s + CGFloat(sin(Double(s) * .pi)) * 62 * unit,
                         y: door.y + gate.height * 0.55 * CGFloat(1 - show) + (seat.y - door.y) * rise + hover)
        glow(ctx, at: at, radius: 104 * unit * s, color: Self.light, opacity: 0.4 * Double(s))
        var c = ctx
        if t < Self.queenLeaves { c.clip(to: Path(ellipseIn: gate)) }
        drawCharacter(.queen, in: &c, at: at, size: small + (tall - small) * s, phase: t + 1, pictures: pictures)
    }

    private func words(_ ctx: GraphicsContext, t: Double, strength: Double) {
        guard t > 1.55, strength > 0.01 else { return }
        let letters = Self.name.map { ctx.resolve(Text(verbatim: String($0)).font(.system(size: 58 * unit, weight: .black, design: .rounded)).foregroundStyle(Theme.textPrimary)) }
        let widths = letters.map { $0.measure(in: size).width }
        let gap = 3 * unit
        var x = size.width / 2 - (widths.reduce(0, +) + gap * CGFloat(widths.count - 1)) / 2
        let y = floor.y + 74 * unit
        for (i, letter) in letters.enumerated() {
            let p = Self.ramp(t, 1.55 + Double(i) * 0.055, 2.0 + Double(i) * 0.055)
            var c = ctx
            c.opacity = Self.ramp(p, 0, 0.35) * strength
            c.translateBy(x: x + widths[i] / 2, y: y + 30 * unit * CGFloat(1 - Self.spring(p)))
            c.draw(letter, at: .zero, anchor: .center)
            x += widths[i] + gap
        }
        let p = Self.smooth(Self.ramp(t, 1.65, 2))
        var c = ctx
        c.opacity = p * strength
        c.draw(Text("Your agents, one hive").font(.system(size: 17 * unit, weight: .medium, design: .rounded)).foregroundStyle(Theme.textSecondary),
               at: CGPoint(x: size.width / 2, y: y + (50 + 8 * CGFloat(1 - p)) * unit), anchor: .center)
    }
}
