// swift-tools-version: 6.0
import PackageDescription

// The terminal of an agent on the phone. SwiftTerm stands behind TerminalEngine in one file, and its version is
// pinned exactly: 1.99 is the preview of its 2.0 API, so every update is read before it comes in.
let package = Package(
    name: "KovanTerminal",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "KovanTerminal", targets: ["KovanTerminal"])],
    dependencies: [.package(path: "../KovanKit"), .package(url: "https://github.com/migueldeicaza/SwiftTerm.git", revision: "2ac12e98beadedc67cd56e622285a38f369075b8")],
    targets: [
        .target(name: "KovanTerminal", dependencies: ["KovanKit", "SwiftTerm"]),
        .testTarget(name: "KovanTerminalTests", dependencies: ["KovanTerminal"], resources: [.copy("Fixtures")]),
    ]
)
