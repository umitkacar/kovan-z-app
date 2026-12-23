// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "KovanKit",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "KovanKit", targets: ["KovanKit"])],
    targets: [
        .target(name: "KovanKit", resources: [.process("Resources")]),
        .testTarget(
            name: "KovanKitTests",
            dependencies: ["KovanKit"],
            resources: [.copy("Fixtures")]
        ),
    ]
)
