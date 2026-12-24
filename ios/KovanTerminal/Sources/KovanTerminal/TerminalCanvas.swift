#if canImport(UIKit)
import KovanKit
import SwiftUI
import UIKit

/// The live terminal on the glass. The letters keep a size that can be read; a pane that is wider than the phone is
/// moved under the finger. Two fingers make it larger or smaller, and the lines above the picture are looked back at
/// by pulling it down.
public struct TerminalCanvas: UIViewRepresentable {
    private let terminal: LiveTerminal
    private let ink, paper, cursor: Color
    @Binding private var letters: Double
    private let showsAllColumns: Bool
    private let copyTitle: String
    private let name: String
    private let openAddress: ((WebAddress) -> Void)?

    /// Below eleven points nobody reads a terminal at arm's length.
    public static let sizes = 11.0...22.0
    /// On its side the phone shows her whole width if it can. Smaller than this it would only be a pattern.
    static let smallestWhole = 8.0
    /// And a narrow pane is not blown up beyond this.
    static let largestWhole = 15.0

    public init(_ terminal: LiveTerminal, letters: Binding<Double>, showsAllColumns: Bool = false, name: String, copyTitle: String, openAddress: ((WebAddress) -> Void)? = nil,
                ink: Color, paper: Color, cursor: Color) {
        self.terminal = terminal
        self.showsAllColumns = showsAllColumns
        self.copyTitle = copyTitle
        self.name = name
        self.openAddress = openAddress
        _letters = letters
        self.ink = ink
        self.paper = paper
        self.cursor = cursor
    }

    public func makeUIView(context: Context) -> TerminalScroller {
        let view = TerminalScroller(terminal)
        view.paint(ink: UIColor(ink), paper: UIColor(paper), cursor: UIColor(cursor))
        view.letters = letters
        view.showsAllColumns = showsAllColumns
        return view
    }

    public func updateUIView(_ view: TerminalScroller, context: Context) {
        let letters = $letters
        view.lettersChanged = { letters.wrappedValue = $0 }
        view.marker?.copyTitle = copyTitle
        view.name = name
        view.marker?.openAddress = openAddress
        if view.showsAllColumns != showsAllColumns {
            view.showsAllColumns = showsAllColumns
            if !showsAllColumns { view.letters = letters.wrappedValue }
        }
        view.preferred = letters.wrappedValue
        view.pane = terminal.pane
    }
}

/// Moves the glass over the picture of the terminal and the lines above it.
public final class TerminalScroller: UIScrollView, UIScrollViewDelegate, UIGestureRecognizerDelegate {
    private let live: LiveTerminal
    private let engine: SwiftTermEngine?
    /// As large as everything that can be looked at. It is what two fingers scale; the engine's view travels in it.
    private let stage = UIView()
    /// The finger moved the picture: it stays there until the person types or comes back to the end.
    private var isHeld = false
    private var isPlacing = false
    private(set) var marker: TerminalMarker?
    /// What the two views were told last: their first line, and how many lines there were above the pane.
    private var shown = (0, 0), shownOlder = (0, -1)
    var lettersChanged: ((Double) -> Void)?
    /// As a voice calls the picture.
    var name: String? { didSet { engine?.name = name } }

    var pane: TerminalSize? { didSet { if pane != oldValue { fitted = nil; setNeedsLayout() } } }

    /// All columns at once, with the letters as large as that allows.
    var showsAllColumns = false {
        didSet {
            guard showsAllColumns != oldValue else { return }
            fitted = nil
            minimumZoomScale = (showsAllColumns ? TerminalCanvas.smallestWhole : TerminalCanvas.sizes.lowerBound) / SwiftTermEngine.letters
            setNeedsLayout()
        }
    }
    /// The width for which the letters were chosen: once for each, so that two fingers can still change them.
    private var fitted: CGFloat?

    private func fitColumns() {
        guard showsAllColumns, let pane, let cell = engine?.cell, cell.width > 0, fitted != bounds.width else { return }
        fitted = bounds.width
        let whole = bounds.width / (cell.width * CGFloat(pane.columns) + 0.5) * SwiftTermEngine.letters
        zoomScale = min(max(whole, TerminalCanvas.smallestWhole), TerminalCanvas.largestWhole) / SwiftTermEngine.letters
        sharpen()
    }

    /// How large the letters look, in points.
    var letters: Double {
        get { zoomScale * SwiftTermEngine.letters }
        set {
            zoomScale = min(max(newValue, TerminalCanvas.sizes.lowerBound), TerminalCanvas.sizes.upperBound) / SwiftTermEngine.letters
            setNeedsLayout()
        }
    }

    init(_ live: LiveTerminal) {
        self.live = live
        engine = live.engine as? SwiftTermEngine
        super.init(frame: .zero)
        delegate = self
        bounces = false
        bouncesZoom = false
        isDirectionalLockEnabled = true
        contentInsetAdjustmentBehavior = .never
        minimumZoomScale = TerminalCanvas.sizes.lowerBound / SwiftTermEngine.letters
        maximumZoomScale = TerminalCanvas.sizes.upperBound / SwiftTermEngine.letters
        addSubview(stage)
        guard let engine else { return }
        // One scroll view for the finger. The engine's own is moved by this one.
        engine.terminal.isScrollEnabled = false
        engine.terminal.showsVerticalScrollIndicator = false
        engine.older.isScrollEnabled = false
        engine.older.showsVerticalScrollIndicator = false
        engine.older.isHidden = true
        let further = UIPanGestureRecognizer(target: self, action: #selector(goFurther))
        further.maximumNumberOfTouches = 1
        further.cancelsTouchesInView = false
        further.delegate = self
        addGestureRecognizer(further)
        stage.addSubview(engine.older)
        stage.addSubview(engine.terminal)
        engine.drawn = { [weak self] in self?.place(follow: true) }
        live.keyPressed = { [weak self] in
            self?.isHeld = false
            self?.marker?.clear()
            self?.place(follow: true)
        }
        marker = TerminalMarker(self, engine)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError("made in code") }

    func paint(ink: UIColor, paper: UIColor, cursor: UIColor) {
        backgroundColor = paper
        engine?.paint(ink: ink, paper: paper, cursor: cursor)
        marker?.paint(cursor, ink: paper)
    }

    /// In the size in which it is seen.
    private var plan: TerminalLayout {
        let cell = engine?.cell ?? .zero
        return .init(cell: .init(width: cell.width * zoomScale, height: cell.height * zoomScale), visible: bounds.size, pane: pane)
    }

    private var glass = CGSize.zero, placed: TerminalSize?

    public override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 0, bounds.height > 0 else { return }
        if pane == nil { live.fit(plan.grid) }
        measureGlass()
        fitColumns()
        let isNew = glass != bounds.size || placed != plan.grid
        (glass, placed) = (bounds.size, plan.grid)
        place(follow: isNew)
    }

    /// The letters that the person chose. On its side the ones on the glass can be others.
    var preferred: Double = SwiftTermEngine.letters { didSet { if preferred != oldValue { setNeedsLayout() } } }
    private var tallest = CGSize.zero

    /// The keyboard takes a part of the glass and gives it back. Her window does not change its size for that: for each
    /// width the largest height counts.
    private func measureGlass() {
        guard let cell = engine?.cell, cell.width > 0 else { return }
        tallest = tallest.width == bounds.width ? CGSize(width: bounds.width, height: max(tallest.height, bounds.height)) : bounds.size
        let size = min(max(preferred, TerminalCanvas.sizes.lowerBound), TerminalCanvas.sizes.upperBound) / SwiftTermEngine.letters
        live.glass(TerminalLayout(cell: .init(width: cell.width * size, height: cell.height * size), visible: tallest, pane: nil).grid)
    }

    /// The lines above the picture, in the engine's own points.
    private var above: CGFloat {
        guard let terminal = engine?.terminal else { return 0 }
        return max(0, terminal.contentSize.height - (engine?.cell.height ?? 0) * CGFloat(plan.grid.rows))
    }

    /// Puts the engine's view under the glass: at the end it stands still and the glass moves over it, above that it
    /// travels with the glass and shows older lines.
    private func place(follow: Bool) {
        guard let engine, !isPlacing, zoomScale > 0, engine.cell.width > 0 else { return }
        isPlacing = true
        defer { isPlacing = false }
        let plan = plan, cell = engine.cell, above = above
        // A hair more than the letters need: the engine counts them by dividing, and must not lose the last one.
        let size = CGSize(width: cell.width * CGFloat(plan.grid.columns) + 0.5, height: cell.height * CGFloat(plan.grid.rows) + 0.5)
        let all = CGSize(width: size.width, height: above + size.height)
        if stage.bounds.size != all {
            stage.bounds.size = all
            contentSize = CGSize(width: all.width * zoomScale, height: all.height * zoomScale)
            stage.center = CGPoint(x: contentSize.width / 2, y: contentSize.height / 2)
        }
        if follow, !isHeld, !isTracking, !isDecelerating, !isZooming {
            let top = above * zoomScale
            let now = CGPoint(x: contentOffset.x, y: max(0, contentOffset.y - top))
            var next = plan.offset(from: now, showing: engine.cursor.column, engine.cursor.row)
            // A glass that is taller than the pane shows older lines above it, and the last line stands on its foot.
            next.y = min(next.y + top, max(0, contentSize.height - bounds.height))
            if next != contentOffset { contentOffset = next }
        }
        lastTop = Int((above / cell.height).rounded())
        tile(engine, cell: cell, size: size, rows: plan.grid.rows, last: lastTop)
        marker?.place()
    }

    /// The first line of the picture, counted from the oldest one.
    private(set) var lastTop = 0
    var lineHeight: CGFloat { plan.cell.height }

    /// The letter under a point of the content. Beside the text it is the nearest one.
    func place(at point: CGPoint) -> TextPlace? {
        let cell = plan.cell, grid = plan.grid
        guard cell.width > 0, cell.height > 0 else { return nil }
        return TextPlace(line: min(max(0, Int(point.y / cell.height)), lastTop + grid.rows - 1),
                         column: min(max(0, Int(point.x / cell.width)), grid.columns - 1))
    }

    /// Where a handle hangs: under the letter, before it or behind it.
    func foot(of place: TextPlace, after: Bool) -> CGPoint {
        CGPoint(x: CGFloat(place.column + (after ? 1 : 0)) * plan.cell.width, y: CGFloat(place.line + 1) * plan.cell.height)
    }

    /// Two views of the same terminal, each as high as the pane: one ends at the foot of the glass, the other stands
    /// right above it. The engine draws whole lines, the rest of the way is the glass's.
    private func tile(_ engine: SwiftTermEngine, cell: CGSize, size: CGSize, rows: Int, last: Int) {
        let foot = Int((((contentOffset.y + bounds.height) / zoomScale) / cell.height - 0.001).rounded(.up))
        let line = min(max(0, foot - rows), last), olderLine = max(0, line - rows)
        engine.older.isHidden = line == 0 || CGFloat(line) * cell.height <= contentOffset.y / zoomScale
        put(engine.terminal, at: line, cell, size)
        if (line, last) != shown || strays(engine.terminal, from: line, cell) {
            shown = (line, last)
            engine.show(line: line)
        }
        guard !engine.older.isHidden else { return }
        put(engine.older, at: olderLine, cell, size)
        if (olderLine, last) != shownOlder || strays(engine.older, from: olderLine, cell) {
            shownOlder = (olderLine, last)
            engine.showOlder(line: olderLine)
        }
    }

    /// A view of the engine goes back to the end by itself when its frame or its number of lines changes. What it was
    /// told once is no proof: then the last lines stood on the glass twice, and the older ones not at all.
    private func strays(_ view: UIScrollView, from line: Int, _ cell: CGSize) -> Bool {
        abs(view.contentOffset.y - CGFloat(line) * cell.height) > cell.height * 0.75
    }

    private func put(_ view: UIView, at line: Int, _ cell: CGSize, _ size: CGSize) {
        let frame = CGRect(origin: .init(x: 0, y: CGFloat(line) * cell.height), size: size)
        if view.frame != frame { view.frame = frame }
    }

    public func scrollViewWillBeginDragging(_ scrollView: UIScrollView) { isHeld = true }

    private var wheel = Wheel(), fingerWas: CGFloat = 0, glassWas: CGFloat = 0

    /// It goes along with the finger that moves the glass, and takes only what the glass has left of the way.
    public func gestureRecognizer(_ one: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }

    @objc private func goFurther(_ finger: UIPanGestureRecognizer) {
        // Seen from the window: the view itself moves under the finger.
        go(to: finger.translation(in: window).y, at: finger.location(in: engine?.terminal), begins: finger.state == .began)
    }

    func go(to finger: CGFloat, at place: CGPoint, begins: Bool) {
        defer { (fingerWas, glassWas) = (finger, contentOffset.y) }
        // The finger that marks text turns no wheel: nothing of marking leaves the phone.
        guard !begins, marker?.marked == nil else { return wheel.begin() }
        // The engine has older lines of its own while a computer of version 1 sends them: then there is no wheel.
        guard let cell = engine?.cell, cell.height > 0, above == 0 else { return }
        let steps = wheel.move(finger: finger - fingerWas, glass: glassWas - contentOffset.y, line: cell.height * zoomScale)
        if steps != 0 { live.turn(steps: steps, column: Int(place.x / cell.width) + 1, row: Int(place.y / cell.height) + 1) }
    }

    public func scrollViewDidScroll(_ scrollView: UIScrollView) {
        if isTracking || isDecelerating {
            // Back at the end: the picture may follow the cursor again.
            isHeld = contentOffset.y + bounds.height < contentSize.height - 1 || contentOffset.x > 0
        }
        place(follow: false)
    }

    public func viewForZooming(in scrollView: UIScrollView) -> UIView? { stage }

    public func scrollViewWillBeginZooming(_ scrollView: UIScrollView, with view: UIView?) { isHeld = true }

    public func scrollViewDidEndZooming(_ scrollView: UIScrollView, with view: UIView?, atScale scale: CGFloat) {
        sharpen()
        // The size chosen on its side belongs to that side, the one that is kept to the upright phone.
        if !showsAllColumns { lettersChanged?(letters) }
        setNeedsLayout()
    }

    /// Letters are drawn again for their new size, so they are sharp and not a stretched picture.
    private func sharpen() {
        let scale = (window?.screen.scale ?? traitCollection.displayScale) * min(max(zoomScale, 1), 1.5)
        engine?.terminal.contentScaleFactor = scale
        engine?.older.contentScaleFactor = scale
    }
}
#endif
