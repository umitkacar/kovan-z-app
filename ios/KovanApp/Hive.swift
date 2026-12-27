import KovanKit
import SwiftUI

/// Where a tapped cell leads: the existing pane preview.
/// Pointy-top honeycomb in offset rows. Pure geometry, shared by the cell layout and the bee layer.
struct Honeycomb {
    let columns: Int
    let width: CGFloat

    var cellWidth: CGFloat { width / (CGFloat(columns) + 0.5) }
    var cellHeight: CGFloat { cellWidth * 2 / 3.0.squareRoot() }
    var rowStep: CGFloat { cellHeight * 0.75 }

    func center(_ index: Int) -> CGPoint {
        let row = index / columns, column = index % columns
        let shift = row % 2 == 1 ? cellWidth / 2 : 0
        return CGPoint(x: cellWidth * (CGFloat(column) + 0.5) + shift,
                       y: cellHeight / 2 + CGFloat(row) * rowStep)
    }

    func height(count: Int) -> CGFloat {
        count == 0 ? 0 : cellHeight + CGFloat((count - 1) / columns) * rowStep
    }

    /// The spot in a cell where its bee lives: the upper part, above the text.
    func nest(_ index: Int) -> CGPoint {
        let c = center(index)
        return CGPoint(x: c.x, y: c.y - cellHeight * 0.26)
    }
}

/// Places its subviews as honeycomb cells and takes the height the rows need.
struct HoneycombLayout: Layout {
    var columns = 3

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? 360
        return CGSize(width: width, height: Honeycomb(columns: columns, width: width).height(count: subviews.count))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let comb = Honeycomb(columns: columns, width: bounds.width)
        let size = ProposedViewSize(width: comb.cellWidth * 0.95, height: comb.cellHeight * 0.95)
        for (index, view) in subviews.enumerated() {
            let c = comb.center(index)
            view.place(at: CGPoint(x: bounds.minX + c.x, y: bounds.minY + c.y), anchor: .center, proposal: size)
        }
    }
}

/// One session as a comb: a cell per agent, with her own bee inside.
struct HiveCluster: View {
    /// Whose hive this is.
    let computer: String
    let group: SessionGroup
    /// False while the Mac is not answering: the bees rest, because nothing on screen is news.
    var live = true
    /// What the story knows of these agents: who has just changed.
    var workers: [HiveStory.Worker] = []
    let open: (HiveTarget) -> Void
    var columns = 3
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled

    // Three layers: the cells (buttons, accessibility), the bees, then the words on top,
    // so a passing bee never hides a pane's name.
    var body: some View {
        let panes = group.agentPanes
        let labels = group.paneLabels
        HoneycombLayout(columns: columns) {
            ForEach(panes) { pane in
                let name = clean(labels[pane.id] ?? pane.name)
                Button {
                    open(HiveTarget(computer: computer, session: group.session, pane: pane.id, title: name))
                } label: {
                    HiveCell(pane: pane, name: name)
                }
                .buttonStyle(.plain)
            }
        }
        .overlay {
            GeometryReader { geo in
                BeeLayer(panes: panes, workers: Dictionary(workers.filter { $0.session == group.id }.map { ($0.pane, $0) }, uniquingKeysWith: { first, _ in first }),
                         comb: Honeycomb(columns: columns, width: geo.size.width), still: reduceMotion || lowPower || !live)
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
        .overlay {
            HoneycombLayout(columns: columns) {
                ForEach(panes) { HiveCellLabel(pane: $0, name: clean(labels[$0.id] ?? $0.name)) }
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange).receive(on: RunLoop.main)) { _ in
            lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
    }
}

struct HiveCell: View {
    let pane: Pane
    let name: String
    @EnvironmentObject private var model: AppModel

    var body: some View {
        let look = model.seenEnds.look(pane)
        let tone = Theme.color(look.tone)
        let cell = Hexagon(corner: 10)
        // Wax lit from above. The light ends where the words begin: they need the plain cell colour.
        let light = LinearGradient(stops: [.init(color: Theme.cellLight, location: 0),
                                           .init(color: Theme.cellFill, location: 0.42)],
                                   startPoint: .top, endPoint: .bottom)
        ZStack {
            if look.dimmed {
                cell.fill(Theme.cellFill)
            } else {
                cell.fill(light).shadow(color: Theme.cellShadow.opacity(0.35), radius: 4, y: 2)
                if look.needsPerson {
                    // Coral light from above, for this one state; it too ends where the words begin.
                    cell.fill(LinearGradient(stops: [.init(color: tone.opacity(0.45), location: 0),
                                                     .init(color: tone.opacity(0), location: 0.42)],
                                             startPoint: .top, endPoint: .bottom))
                }
            }
            cell.stroke(tone.opacity(look.needsPerson ? 1 : 0.55), lineWidth: look.needsPerson ? 2.5 : 1.2)
        }
        .opacity(look.dimmed ? 0.5 : 1)
        .contentShape(Hexagon())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityAddTraits(.isButton)
    }

    var label: String {
        var parts = [name, Words.spoken(model.seenEnds.look(pane))]
        if let task = pane.task, !task.isEmpty { parts.append(clean(task)) }
        return parts.joined(separator: ", ")
    }
}

/// The words of a cell, drawn above the bees. Same size and place as its HiveCell.
struct HiveCellLabel: View {
    let pane: Pane
    let name: String
    @EnvironmentObject private var model: AppModel

    var body: some View {
        let look = model.seenEnds.look(pane)
        let plate = WordPlate(fill: look.dimmed ? .clear : Theme.cellFill)
        GeometryReader { geo in
            VStack(spacing: 0) {
                // The name sits where the hexagon is at its full width, so it may use nearly all of it.
                Text(name)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(look.dimmed ? Theme.textSecondary : Theme.textPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .modifier(plate)
                    .padding(.horizontal, geo.size.width * 0.03)
                HStack(spacing: 4) {
                    if look.unseen { Circle().fill(Theme.color(.honey)).frame(width: 6, height: 6) }
                    Text(verbatim: Words.stateInCell(look.word))
                        .font(.caption2.weight(.semibold).monospaced())
                        .foregroundStyle(Theme.color(look.tone))
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
                .modifier(plate)
                .padding(.horizontal, geo.size.width * 0.08)
                if let task = pane.task, !task.isEmpty {
                    Text(clean(task))
                        .font(.caption2)
                        .foregroundStyle(Theme.textSecondary)
                        .lineLimit(1)
                        .modifier(plate)
                        .padding(.horizontal, geo.size.width * 0.16)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .padding(.bottom, geo.size.height * 0.2)
        }
    }
}

/// Cell colour right behind a word: a dark bee under dark words is unreadable in light mode, so a bee
/// passes behind this plate. It is only as wide as the word and never touches the hexagon's edge.
struct WordPlate: ViewModifier {
    let fill: Color

    func body(content: Content) -> some View {
        content.padding(.horizontal, 2).padding(.vertical, 1).background(fill)
    }
}

/// The bees: one per live pane, behaving by its state.
/// Everything is a function of time, so a frame never depends on the one before it.
struct BeeLayer: View {
    let panes: [Pane]
    var workers: [String: HiveStory.Worker] = [:]
    let comb: Honeycomb
    let still: Bool
    @Environment(\.scenePhase) private var phase
    @State private var visible = true

    var body: some View {
        // Nothing is drawn for nobody: the clock stops off screen and in the background.
        bees
            .onAppear { visible = true }
            .onDisappear { visible = false }
    }

    /// Room around the comb: who takes off from the first row, and a firework there, is not cut at its edge.
    private var margin: CGFloat { comb.cellWidth * 0.45 }

    @ViewBuilder private var bees: some View {
        let choreography = BeeChoreography(panes: panes, workers: workers, comb: comb)
        if still {
            Canvas { ctx, _ in
                ctx.translateBy(x: margin, y: margin)
                choreography.draw(&ctx, time: 0, still: true)
            }
            .padding(-margin)
        } else {
            TimelineView(.animation(minimumInterval: 1.0 / 30, paused: !visible || phase != .active || MeasuringSwitch.stopsComb)) { timeline in
                Canvas { ctx, _ in
                    ctx.translateBy(x: margin, y: margin)
                    choreography.draw(&ctx, time: timeline.date.timeIntervalSinceReferenceDate, still: false)
                }
                .padding(-margin)
            }
        }
    }
}

struct BeeChoreography {
    let panes: [Pane]
    var workers: [String: HiveStory.Worker] = [:]
    let comb: Honeycomb

    /// Honey, violet and teal: the colours of the fireworks in the dance.
    private static let tones = [Color(red: 1, green: 0.68, blue: 0.16), Color(red: 0.66, green: 0.55, blue: 0.98), Color(red: 0.18, green: 0.77, blue: 0.75)]

    /// Her body length: as large as the room above the words allows.
    var size: CGFloat { comb.cellWidth * 0.34 }

    func draw(_ ctx: inout GraphicsContext, time t: Double, still: Bool) {
        let pictures = Pictures()
        for (index, pane) in panes.enumerated() {
            let look = pane.look
            guard var character = look.character else { continue } // down, unknown: an empty, dimmed cell
            // Her own rhythm, so that no two bees move in step.
            let time = t + Double(index) * 1.7
            var p = comb.nest(index)
            var heading = Angle.zero, scale = 1.0, resting = still
            if !still, let worker = workers[pane.id], let moment = BeeMoment(of: worker, now: Date(timeIntervalSinceReferenceDate: t)) {
                // Her state has just changed: this first, on the wing, then her usual way.
                character = moment.kind == .celebrates ? .workerWithHoney : .worker
                let nest = p
                p.x += moment.offset.x * comb.cellWidth
                p.y += moment.offset.y * comb.cellWidth
                heading = moment.looksBack ? .radians(.pi) : .zero
                scale = moment.scale
                for spark in moment.sparks {
                    let at = CGPoint(x: nest.x + spark.x * comb.cellWidth, y: nest.y + spark.y * comb.cellWidth), r = spark.size * comb.cellWidth
                    let tone = Self.tones[spark.tone]
                    ctx.fill(Path(ellipseIn: CGRect(x: at.x - 2.4 * r, y: at.y - 2.4 * r, width: 4.8 * r, height: 4.8 * r)),
                             with: .radialGradient(Gradient(colors: [tone.opacity(0.55 * spark.light), tone.opacity(0)]), center: at, startRadius: 0, endRadius: 2.4 * r))
                    ctx.fill(Path(ellipseIn: CGRect(x: at.x - r, y: at.y - r, width: 2 * r, height: 2 * r)), with: .color(tone.opacity(spark.light)))
                }
            } else if !still {
                switch look.bee {
                case .busy:
                    // Hovering over her work, from one side of the cell to the other and back.
                    p.x += sin(0.9 * time) * comb.cellWidth * 0.10
                    p.y += sin(2.3 * time) * comb.cellHeight * 0.015
                    heading = cos(0.9 * time) < 0 ? .radians(.pi) : .zero
                case .calling:
                    p.y -= abs(sin(3 * time)) * comb.cellHeight * 0.04
                case .resting:
                    scale = 1 + 0.02 * sin(1.3 * time)
                case .landed:
                    resting = true // home with her honey, wings folded
                case .none:
                    break
                }
            }
            drawCharacter(character, kind: pane.workerKind, in: &ctx, at: p, size: size * scale, heading: heading,
                          phase: time, still: resting, pictures: pictures)
        }
    }
}
