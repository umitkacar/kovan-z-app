#if canImport(UIKit)
import KovanKit
import UIKit

/// Marking and copying: a long press marks the word, two handles move the ends, "Copy" stands above it.
@MainActor
final class TerminalMarker: NSObject, @preconcurrency UIEditMenuInteractionDelegate, UIGestureRecognizerDelegate {
    private unowned let scroller: TerminalScroller
    private let engine: SwiftTermEngine
    private let first = Handle(.first), last = Handle(.last)
    private var menu: UIEditMenuInteraction!
    /// The word on the button comes from the app, which knows the language.
    var copyTitle = "Copy"
    /// For the tests: they do not touch what a person has copied on this machine.
    var copy: (String) -> Void = { UIPasteboard.general.string = $0 }

    /// The person has tapped an address. Without a taker an address is text like any other.
    var openAddress: ((WebAddress) -> Void)?
    private let addressTap = UITapGestureRecognizer()

    private(set) var marked: Marked? {
        didSet {
            guard marked != oldValue else { return }
            engine.mark(marked)
            // While something is marked a tap lets it go, and does not open the keyboard.
            engine.terminal.isUserInteractionEnabled = marked == nil
            place()
        }
    }

    init(_ scroller: TerminalScroller, _ engine: SwiftTermEngine) {
        self.scroller = scroller
        self.engine = engine
        super.init()
        engine.leaveSelectingToTheCanvas()
        scroller.addGestureRecognizer(UILongPressGestureRecognizer(target: self, action: #selector(press)))
        scroller.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(tap)))
        addressTap.addTarget(self, action: #selector(tapAddress))
        addressTap.delegate = self
        scroller.addGestureRecognizer(addressTap)
        // On an address a tap asks for the page, and does not open the keyboard. Elsewhere this one gives up at once.
        engine.letTapsWait(for: addressTap)
        menu = UIEditMenuInteraction(delegate: self)
        scroller.addInteraction(menu)
        for handle in [first, last] {
            handle.isHidden = true
            let pan = UIPanGestureRecognizer(target: self, action: #selector(drag))
            handle.addGestureRecognizer(pan)
            scroller.panGestureRecognizer.require(toFail: pan)
            scroller.addSubview(handle)
        }
    }

    func paint(_ colour: UIColor, ink: UIColor) {
        engine.paintMark(colour, ink: ink)
        first.tintColor = colour
        last.tintColor = colour
    }

    // MARK: By finger

    @objc private func press(_ finger: UILongPressGestureRecognizer) {
        let point = finger.location(in: scroller)
        switch finger.state {
        case .began:
            begin(at: point)
            UISelectionFeedbackGenerator().selectionChanged()
        case .changed: extend(to: point)
        case .ended: showMenu()
        default: break
        }
    }

    @objc private func tap() { clear() }

    func gestureRecognizerShouldBegin(_ finger: UIGestureRecognizer) -> Bool {
        finger !== addressTap || address(at: finger.location(in: scroller)) != nil
    }

    @objc private func tapAddress() {
        if let address = address(at: addressTap.location(in: scroller)) { openAddress?(address) }
    }

    func address(at point: CGPoint) -> WebAddress? {
        guard openAddress != nil, marked == nil, let place = scroller.place(at: point) else { return nil }
        let last = scroller.lastTop
        return KovanTerminal.address(at: place) { [engine] in engine.cells(of: $0, last: last) }
    }

    @objc private func drag(_ finger: UIPanGestureRecognizer) {
        guard let handle = finger.view as? Handle else { return }
        // The finger covers the letter under it, so it holds the handle a line below.
        let point = finger.location(in: scroller)
        move(handle, to: CGPoint(x: point.x, y: point.y - handle.reach))
        if finger.state == .ended || finger.state == .cancelled { showMenu() }
    }

    // MARK: What they do

    func begin(at point: CGPoint) {
        guard let place = scroller.place(at: point) else { return }
        let word = Marked.word(in: engine.cells(of: place.line, last: scroller.lastTop), at: place.column)
        marked = Marked(.init(line: place.line, column: word.lowerBound), .init(line: place.line, column: word.upperBound))
    }

    /// The finger is still down after the long press: it takes more with it.
    private func extend(to point: CGPoint) {
        guard let place = scroller.place(at: point), let now = marked, place < now.first || now.last < place else { return }
        marked = place < now.first ? Marked(place, now.last) : Marked(now.first, place)
    }

    func move(_ handle: Handle, to point: CGPoint) {
        guard let place = scroller.place(at: point), var now = marked else { return }
        let end = now.move(handle.end, to: place)
        if end != handle.end {
            handle.end = end
            (handle === first ? last : first).end = end == .first ? .last : .first
        }
        marked = now
    }

    func handle(_ end: Marked.End) -> Handle { first.end == end ? first : last }

    func clear() {
        menu.dismissMenu()
        marked = nil
    }

    /// The letters have moved on the glass, or the engine has forgotten what was marked.
    func place() {
        guard let marked else { return [first, last].forEach { $0.isHidden = true } }
        if engine.hasForgottenMark { engine.mark(marked) }
        for handle in [first, last] {
            let place = handle.end == .first ? marked.first : marked.last
            handle.isHidden = false
            handle.center = scroller.foot(of: place, after: handle.end == .last).applying(.init(translationX: 0, y: handle.reach))
            scroller.bringSubviewToFront(handle)
        }
    }

    // MARK: The menu

    func showMenu() {
        guard let marked else { return }
        let top = scroller.foot(of: marked.first, after: false)
        let inside = CGPoint(x: max(top.x, scroller.bounds.minX + 40), y: max(top.y - scroller.lineHeight, scroller.bounds.minY + 8))
        menu.presentEditMenu(with: .init(identifier: nil, sourcePoint: inside))
    }

    func copyMarked() {
        if let text = engine.markedText, !text.isEmpty { copy(text) }
        clear()
    }

    func editMenuInteraction(_ interaction: UIEditMenuInteraction, menuFor configuration: UIEditMenuConfiguration,
                             suggestedActions: [UIMenuElement]) -> UIMenu? {
        UIMenu(children: [UIAction(title: copyTitle, image: UIImage(systemName: "doc.on.doc")) { [weak self] _ in self?.copyMarked() }])
    }

    /// A place of 44 points for the finger around a small drop.
    final class Handle: UIView {
        var end: Marked.End
        let reach: CGFloat = 12
        private let drop = UIView(frame: .init(x: 15, y: 12, width: 14, height: 14))

        init(_ end: Marked.End) {
            self.end = end
            super.init(frame: .init(x: 0, y: 0, width: 44, height: 44))
            drop.layer.cornerRadius = 7
            drop.isUserInteractionEnabled = false
            addSubview(drop)
        }

        @available(*, unavailable) required init?(coder: NSCoder) { fatalError("made in code") }

        override func tintColorDidChange() { drop.backgroundColor = tintColor }
    }
}
#endif
