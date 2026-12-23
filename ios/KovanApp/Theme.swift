import KovanKit
import SwiftUI
#if canImport(UIKit)
import UIKit
#else
import AppKit
#endif

enum Theme {
    static let accent = adaptive(light: 0xC77D00, dark: 0xF5A623)
    static let background = adaptive(light: 0xFBF6EC, dark: 0x15110A)
    static let cellFill = adaptive(light: 0xF3E3C4, dark: 0x2B2112)
    /// The lit upper part of a cell; words always sit on cellFill.
    static let cellLight = adaptive(light: 0xFFF6E0, dark: 0x4A3818)
    static let cellShadow = adaptive(light: 0xB48C4A, dark: 0x000000)
    static let cellStroke = adaptive(light: 0xC5A36B, dark: 0x765827)
    static let textPrimary = adaptive(light: 0x2C2113, dark: 0xFFF2DA)
    static let textSecondary = adaptive(light: 0x6B573C, dark: 0xCBB997)

    /// Light values keep at least 4.5:1 on cellFill and background (state words are text).
    static func color(_ tone: PaneLook.Tone) -> Color {
        switch tone {
        case .honey: return honey
        case .coral: return coral
        case .leaf: return leaf
        case .wax: return wax
        case .dim: return dimGray
        case .gray: return gray
        }
    }

    private static let honey = adaptive(light: 0x8A5200, dark: 0xFFC247)
    private static let coral = adaptive(light: 0xB03A1E, dark: 0xFF7A59)
    private static let leaf = adaptive(light: 0x2F6B33, dark: 0x6FBF73)
    private static let wax = adaptive(light: 0x6B573C, dark: 0xCBB997)
    private static let dimGray = adaptive(light: 0x5E5B55, dark: 0x8F8B84)
    private static let gray = adaptive(light: 0x5A5853, dark: 0x98958F)

    private static func adaptive(light: UInt32, dark: UInt32) -> Color {
        func rgb(_ hex: UInt32) -> (CGFloat, CGFloat, CGFloat) {
            (CGFloat((hex >> 16) & 0xFF) / 255, CGFloat((hex >> 8) & 0xFF) / 255, CGFloat(hex & 0xFF) / 255)
        }
        #if canImport(UIKit)
        return Color(uiColor: UIColor { traits in
            let (r, g, b) = rgb(traits.userInterfaceStyle == .dark ? dark : light)
            return UIColor(red: r, green: g, blue: b, alpha: 1)
        })
        #else
        // The app is iOS; this branch lets the same file render the design stills in docs/ui on macOS.
        return Color(nsColor: NSColor(name: nil) { appearance in
            let isDark = appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
            let (r, g, b) = rgb(isDark ? dark : light)
            return NSColor(srgbRed: r, green: g, blue: b, alpha: 1)
        })
        #endif
    }
}

struct Hexagon: Shape {
    var corner: CGFloat = 0

    func path(in rect: CGRect) -> Path {
        let points = [
            CGPoint(x: rect.midX, y: rect.minY),
            CGPoint(x: rect.maxX, y: rect.minY + rect.height * 0.25),
            CGPoint(x: rect.maxX, y: rect.minY + rect.height * 0.75),
            CGPoint(x: rect.midX, y: rect.maxY),
            CGPoint(x: rect.minX, y: rect.minY + rect.height * 0.75),
            CGPoint(x: rect.minX, y: rect.minY + rect.height * 0.25),
        ]
        var path = Path()
        // From the middle of the last edge, so that every point can be rounded the same way.
        path.move(to: CGPoint(x: (points[5].x + points[0].x) / 2, y: (points[5].y + points[0].y) / 2))
        for (index, point) in points.enumerated() {
            path.addArc(tangent1End: point, tangent2End: points[(index + 1) % 6], radius: corner)
        }
        path.closeSubpath()
        return path
    }
}
