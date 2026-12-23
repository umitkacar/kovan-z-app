import CoreGraphics
import KovanKit

/// How large a picture the phone asks for, and which part of it is on the glass.
struct TerminalLayout: Equatable {
    /// One letter at the present size.
    var cell: CGSize
    /// The glass.
    var visible: CGSize
    /// Her pane on the computer, when it is known.
    var pane: TerminalSize?

    /// Exactly her pane: the bytes are made for that size, and in another one the lines would land elsewhere. The
    /// letters keep their size; a wide pane is moved under the finger and not made small. As long as nobody told the
    /// size, it is what the glass can show.
    var grid: TerminalSize {
        guard cell.width > 0, cell.height > 0 else { return .init(columns: 80, rows: 24) }
        let columns = pane?.columns ?? Int(visible.width / cell.width)
        let rows = pane?.rows ?? Int(visible.height / cell.height)
        return .init(columns: min(max(columns, 2), 500), rows: min(max(rows, 1), 300))
    }

    var content: CGSize { .init(width: CGFloat(grid.columns) * cell.width, height: CGFloat(grid.rows) * cell.height) }

    /// The smallest move after which the cursor can be seen, with a little room around it.
    func offset(from now: CGPoint, showing column: Int, _ row: Int) -> CGPoint {
        CGPoint(
            x: along(now.x, at: CGFloat(column) * cell.width, cell: cell.width, room: 3 * cell.width, glass: visible.width, all: content.width),
            y: along(now.y, at: CGFloat(row) * cell.height, cell: cell.height, room: 2 * cell.height, glass: visible.height, all: content.height))
    }

    private func along(_ now: CGFloat, at place: CGFloat, cell: CGFloat, room: CGFloat, glass: CGFloat, all: CGFloat) -> CGFloat {
        let end = max(0, all - glass)
        guard end > 0 else { return 0 }
        // The beginning of the lines is what a person reads: stay there whenever the cursor fits.
        if place + cell + room <= glass { return 0 }
        var next = now
        if place - room < next { next = place - room }
        if place + cell + room > next + glass { next = place + cell + room - glass }
        return min(max(0, next), end)
    }
}
