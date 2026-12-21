// Decode every QR code in a PNG with macOS CoreImage and print the payloads, one per line.
import CoreImage
import Foundation

let url = URL(fileURLWithPath: CommandLine.arguments[1])
guard let image = CIImage(contentsOf: url) else { FileHandle.standardError.write("cannot read image\n".data(using: .utf8)!); exit(2) }
let detector = CIDetector(ofType: CIDetectorTypeQRCode, context: nil, options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])!
let found = detector.features(in: image).compactMap { ($0 as? CIQRCodeFeature)?.messageString }
if found.isEmpty { exit(1) }
for message in found { print(message) }
