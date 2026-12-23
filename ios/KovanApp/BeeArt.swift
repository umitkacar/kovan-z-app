import KovanKit
import os
import SwiftUI

/// The characters of the app. They are 3D renders (design/bees) shown as pictures: no 3D engine runs in the app.
enum BeeCharacter: Hashable {
    /// In flight, seen from the side; she turns to where she flies.
    case worker, workerWithHoney
    /// She faces the person and waves: this agent needs an answer.
    case workerCalling
    /// At home, eyes closed.
    case workerResting
    case queen, queenAsleep

    var isQueen: Bool { self == .queen || self == .queenAsleep }
    /// She looks at the person and does not turn with her flight.
    var faces: Bool { isQueen || self == .workerCalling }
    /// Side of her square picture for a size of 1 (a worker's body length, the queen's height with crown).
    var side: CGFloat { isQueen ? 1.25 : 1.40 }
    /// The middle of her body in the picture.
    var middle: UnitPoint {
        switch self {
        case .queen, .queenAsleep: UnitPoint(x: 0.52, y: 0.50)
        case .workerCalling: UnitPoint(x: 0.53, y: 0.60)
        default: UnitPoint(x: 0.51, y: 0.62)
        }
    }

    /// Her picture in Bees.xcassets.
    func picture(_ pose: CharacterPose.Picture, of kind: WorkerKind) -> String {
        let who: String
        switch self {
        case .queenAsleep: return "queen-asleep"
        case .workerResting: return "\(kind)-rest"
        case .queen: who = "queen"
        case .workerCalling: who = "\(kind)-call"
        case .worker, .workerWithHoney: who = "\(kind)"
        }
        switch pose {
        case .beat(let i): return "\(who)-\(i)"
        case .blink: return "\(who)-blink"
        case .still: return "\(who)-still"
        }
    }
}

/// The other pictures of the same set.
enum ArtPicture: String, CaseIterable {
    case hiveBack = "hive-back", hiveFront = "hive-front", gate
    case honeyCell = "cell", daisy = "flower-daisy", violet = "flower-violet"
    /// The drop a worker carries home, drawn in her own frame over any of the four.
    case load
}

/// Draws a character with the middle of her body at `p`.
/// - Parameters:
///   - kind: which of the four workers. Use `WorkerKind(for: name)`, then a person finds her own bee again.
///   - size: a worker's body length, or the queen's height with crown, in points.
///   - heading: direction of flight on the screen, 0 = right, positive = down. She mirrors and tilts by herself.
///   - phase: seconds, with an offset of her own for every bee; it drives wings and blinks.
///   - still: wings at rest (Reduce Motion, or the reading is old).
///   - pictures: pass one `Pictures` per Canvas frame, then each picture is resolved once for all bees.
func drawCharacter(
    _ c: BeeCharacter, kind: WorkerKind = .scout, in ctx: inout GraphicsContext, at p: CGPoint, size: CGFloat,
    heading: Angle = .zero, phase: Double, still: Bool = false, glow: Color? = nil, pictures: Pictures? = nil
) {
    let pose = CharacterPose(heading: heading.radians, phase: phase, still: still,
                             turns: !c.faces, beatsPerSecond: c.isQueen ? 2.4 : 4.5,
                             rock: c == .workerCalling ? 0.10 : c == .queen ? 0.02 : 0)
    if let glow {
        let r = size * 0.95
        ctx.fill(
            Path(ellipseIn: CGRect(x: p.x - r, y: p.y - r, width: 2 * r, height: 2 * r)),
            with: .radialGradient(
                Gradient(stops: [.init(color: glow.opacity(0.60), location: 0), .init(color: glow.opacity(0.25), location: 0.45),
                                 .init(color: glow.opacity(0), location: 1)]),
                center: p, startRadius: 0, endRadius: r))
    }
    var bee = ctx
    bee.translateBy(x: p.x, y: p.y)
    if pose.mirrored { bee.scaleBy(x: -1, y: 1) }
    bee.rotate(by: .radians(pose.tilt))
    let side = size * c.side
    let frame = CGRect(x: -c.middle.x * side, y: -c.middle.y * side, width: side, height: side)
    let pictures = pictures ?? Pictures()
    bee.draw(pictures.resolved(c.picture(pose.picture, of: kind), in: ctx), in: frame)
    if c == .workerWithHoney { bee.draw(pictures.resolved(ArtPicture.load.rawValue, in: ctx), in: frame) }
}

func drawPicture(_ picture: ArtPicture, in ctx: inout GraphicsContext, rect: CGRect, pictures: Pictures? = nil) {
    ctx.draw((pictures ?? Pictures()).resolved(picture.rawValue, in: ctx), in: rect)
}

/// The resolved pictures of one Canvas frame.
final class Pictures {
    private var known: [String: GraphicsContext.ResolvedImage] = [:]

    func resolved(_ name: String, in ctx: GraphicsContext) -> GraphicsContext.ResolvedImage {
        if let hit = known[name] { return hit }
        let new = ctx.resolve(Art.image(name))
        known[name] = new
        return new
    }
}

/// One character in a layout, for example the queen on the welcome screen.
struct BeeCharacterView: View {
    let character: BeeCharacter
    var kind = WorkerKind.scout
    var still = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        let rests = still || reduceMotion
        TimelineView(.animation(minimumInterval: 1.0 / 30, paused: rests || scenePhase != .active)) { time in
            Canvas { ctx, size in
                let side = min(size.width, size.height)
                let p = CGPoint(x: (size.width - side) / 2 + character.middle.x * side,
                                y: (size.height - side) / 2 + character.middle.y * side)
                drawCharacter(character, kind: kind, in: &ctx, at: p, size: side / character.side,
                              phase: time.date.timeIntervalSinceReferenceDate, still: rests)
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityHidden(true)
    }
}

/// The hive, in two layers so that a bee can pass behind the frame of its gate:
/// `.back` (the lit inside), then the bee clipped to `gate`, then `.front` (see-through at the gate).
struct HiveArt: View {
    enum Layer { case whole, back, front }
    var layer = Layer.whole

    /// The see-through hole, an ellipse, in the unit space of the square picture.
    static let gate = CGRect(x: 0.4055, y: 0.6531, width: 0.1889, height: 0.2016)
    /// Where `GateArt` lies on the hive's picture: laid there it covers the same pixels, only sharper.
    static let closeUp = CGRect(x: 0.2857, y: 0.5400, width: 0.4286, height: 0.4286)

    var body: some View {
        ZStack {
            if layer != .front { Art.image(ArtPicture.hiveBack.rawValue).resizable() }
            if layer != .back { Art.image(ArtPicture.hiveFront.rawValue).resizable() }
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityHidden(true)
    }
}

/// The gate from close by, for the flight into the hive.
struct GateArt: View {
    /// The see-through hole in this picture's own unit space.
    static let gate = CGRect(x: 0.2798, y: 0.2637, width: 0.4405, height: 0.4707)

    var body: some View { PictureView(picture: .gate) }
}

struct FlowerArt: View {
    enum Kind { case daisy, violet }
    var kind = Kind.daisy

    var body: some View { PictureView(picture: kind == .daisy ? .daisy : .violet) }
}

struct HoneyCellArt: View {
    var body: some View { PictureView(picture: .honeyCell) }
}

private struct PictureView: View {
    let picture: ArtPicture

    var body: some View {
        Art.image(picture.rawValue).resizable().aspectRatio(1, contentMode: .fit).accessibilityHidden(true)
    }
}

/// Loads each picture once and keeps it decoded, so that no frame waits for the decoder.
enum Art {
    private static let store = OSAllocatedUnfairLock<[String: Image]>(initialState: [:])

    static func image(_ name: String) -> Image {
        if let ready = store.withLock({ $0[name] }) { return ready }
        let made = load(name)
        store.withLock { $0[name] = made }
        return made
    }

    /// Every picture name the app can ask for.
    static var names: [String] {
        let poses = (0..<CharacterPose.beats).map { CharacterPose.Picture.beat($0) } + [.blink, .still]
        let all: [BeeCharacter] = [.worker, .workerCalling, .workerResting, .queen, .queenAsleep]
        let bees = all.flatMap { c in WorkerKind.allCases.flatMap { k in poses.map { c.picture($0, of: k) } } }
        return Array(Set(bees)).sorted() + ArtPicture.allCases.map(\.rawValue)
    }

    /// Call at launch: the opening then finds its pictures decoded.
    static func prepare() {
        DispatchQueue.global(qos: .userInitiated).async { names.forEach { _ = image($0) } }
    }

    #if canImport(UIKit)
    private static func load(_ name: String) -> Image {
        guard let picture = UIImage(named: name) else {
            assertionFailure("no picture named \(name) in Bees.xcassets")
            return Image(systemName: "hexagon.fill")
        }
        return Image(uiImage: picture.preparingForDisplay() ?? picture)
    }
    #else
    // The stills are drawn on a Mac without an app bundle: the same pictures, from the catalog's folder.
    private static func load(_ name: String) -> Image {
        let folder = ProcessInfo.processInfo.environment["KOVAN_PICTURES"] ?? "ios/KovanApp/Bees.xcassets"
        guard let picture = NSImage(contentsOfFile: "\(folder)/\(name).imageset/\(name).heic") else {
            fatalError("no picture \(name) in \(folder); set KOVAN_PICTURES")
        }
        return Image(nsImage: picture)
    }
    #endif
}
