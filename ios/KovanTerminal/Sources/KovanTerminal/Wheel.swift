import CoreGraphics
import Foundation

/// A finger that goes on where the picture ends looks back in the pane on the computer. KOVAN's view takes the reports
/// of a mouse wheel for that, three lines each, and never types them.
struct Wheel {
    /// The way of the finger that the glass did not follow, down is positive.
    private var rest: CGFloat = 0

    mutating func begin() { rest = 0 }

    /// - Parameters:
    ///   - finger: how far the finger went since the last call, down is positive.
    ///   - glass: how far the glass went with it.
    ///   - line: the height of a line as it is seen.
    /// - Returns: steps to older lines; negative ones lead to newer lines.
    mutating func move(finger: CGFloat, glass: CGFloat, line: CGFloat) -> Int {
        guard line > 0 else { return 0 }
        rest += finger - glass
        let steps = Int(rest / (3 * line))
        rest -= CGFloat(steps) * 3 * line
        // One jump of a finger is not the whole history.
        return min(max(steps, -20), 20)
    }

    static func report(steps: Int, column: Int, row: Int) -> Data {
        let one = "\u{1B}[<\(steps > 0 ? 64 : 65);\(max(1, column));\(max(1, row))M"
        return Data(String(repeating: one, count: abs(steps)).utf8)
    }
}
