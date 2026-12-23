// Draws the KOVAN app icon: the queen before one honey cell.
// Run on a Mac from the repository root: swift design/icon/render-icon.swift
// Her picture is queen-portrait.heic beside this file; design/bees/bees.py renders it (--only portrait).
// Writes the three 1024 px images of ios/Assets.xcassets/AppIcon.appiconset.
import AppKit
import SwiftUI
import UniformTypeIdentifiers

enum Look: String, CaseIterable { case light, dark, tinted }

func color(_ hex: UInt32, _ opacity: Double = 1) -> Color {
    Color(.sRGB, red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255,
          blue: Double(hex & 0xFF) / 255, opacity: opacity)
}

/// Pointy-top hexagon with rounded corners.
func cell(_ c: CGPoint, _ radius: CGFloat, corner: CGFloat) -> Path {
    let points = (0..<6).map { i -> CGPoint in
        let a = CGFloat(i) * .pi / 3 - .pi / 2
        return CGPoint(x: c.x + radius * cos(a), y: c.y + radius * sin(a))
    }
    var path = Path()
    let last = points[5]
    path.move(to: CGPoint(x: (last.x + points[0].x) / 2, y: (last.y + points[0].y) / 2))
    for i in 0..<6 {
        path.addArc(tangent1End: points[i], tangent2End: points[(i + 1) % 6], radius: corner)
    }
    path.closeSubpath()
    return path
}

struct Icon: View {
    let look: Look
    let queen: Image

    var body: some View {
        ZStack(alignment: .topLeading) {
            Canvas { ctx, size in cells(&ctx, size) }
            // Her picture ends at its left and lower edge: both lie outside the icon.
            queen.resizable()
                .frame(width: 1180, height: 1180)
                .shadow(color: .black.opacity(0.45), radius: 34, x: 0, y: 14)
                .offset(x: -138, y: -14)
        }
        .frame(width: 1024, height: 1024, alignment: .topLeading)
        .clipped()
        // Tinted icons are greyscale: the system colours them.
        .grayscale(look == .tinted ? 1 : 0)
        .contrast(look == .tinted ? 1.1 : 1)
    }

    private func cells(_ ctx: inout GraphicsContext, _ size: CGSize) {
        let center = CGPoint(x: 540, y: 520)
        let ground: [Color] = look == .light ? [color(0x6B3F0C), color(0x2A1A08)]
            : look == .dark ? [color(0x2A1D0C), color(0x0B0805)] : [color(0x1C1C1C), .black]
        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .linearGradient(
            Gradient(colors: ground), startPoint: .zero, endPoint: CGPoint(x: 0, y: size.height)))

        // Neighbour cells, cut by the edge.
        let radius: CGFloat = 404, step = radius * 3.0.squareRoot() + 26
        for i in 0..<6 {
            let a = CGFloat(i) * .pi / 3
            let wax = cell(CGPoint(x: center.x + step * cos(a), y: center.y + step * sin(a)), radius, corner: 62)
            ctx.fill(wax, with: .color(color(0xF5A623, 0.10)))
            ctx.stroke(wax, with: .color(color(0xF5A623, 0.38)), lineWidth: 7)
        }

        // The honey cell: pale in the middle, so that her head stands out from it.
        let honey = cell(center, radius, corner: 62)
        ctx.drawLayer { layer in
            layer.addFilter(.blur(radius: 60))
            layer.fill(honey, with: .color(color(0xFFB02E, 0.55)))
        }
        ctx.fill(honey, with: .radialGradient(
            Gradient(colors: look == .dark ? [color(0xFFE7A6), color(0xF0A21E), color(0xB86A05)]
                     : [color(0xFFF6D6), color(0xFFD257), color(0xEE9A12)]),
            center: CGPoint(x: 540, y: 470), startRadius: 60, endRadius: 470))
        ctx.stroke(cell(center, radius - 9, corner: 56), with: .linearGradient(
            Gradient(colors: [color(0xFFFBEA, 0.95), color(0xFFFBEA, 0)]),
            startPoint: CGPoint(x: 512, y: 110), endPoint: CGPoint(x: 512, y: 640)), lineWidth: 14)
    }
}

@MainActor func write(_ look: Look, queen: Image, to folder: URL) throws {
    let renderer = ImageRenderer(content: Icon(look: look, queen: queen))
    renderer.scale = 1
    guard let drawn = renderer.cgImage else { throw CocoaError(.fileWriteUnknown) }
    // The store refuses an icon with an alpha channel, so it is copied into an opaque bitmap.
    guard let space = CGColorSpace(name: CGColorSpace.sRGB),
          let bitmap = CGContext(data: nil, width: 1024, height: 1024, bitsPerComponent: 8, bytesPerRow: 0,
                                 space: space, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
    else { throw CocoaError(.fileWriteUnknown) }
    bitmap.draw(drawn, in: CGRect(x: 0, y: 0, width: 1024, height: 1024))
    let file = folder.appendingPathComponent("icon-\(look.rawValue).png")
    guard let image = bitmap.makeImage(),
          let out = CGImageDestinationCreateWithURL(file as CFURL, UTType.png.identifier as CFString, 1, nil)
    else { throw CocoaError(.fileWriteUnknown) }
    CGImageDestinationAddImage(out, image, nil)
    guard CGImageDestinationFinalize(out) else { throw CocoaError(.fileWriteUnknown) }
    print(file.path)
}

let folder = URL(fileURLWithPath: "ios/Assets.xcassets/AppIcon.appiconset", isDirectory: true)
guard let portrait = NSImage(contentsOfFile: "design/icon/queen-portrait.heic") else {
    fatalError("run this from the repository root: design/icon/queen-portrait.heic is missing")
}
try MainActor.assumeIsolated {
    for look in Look.allCases { try write(look, queen: Image(nsImage: portrait), to: folder) }
}
