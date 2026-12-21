// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "RipdpiKit",
    platforms: [.iOS(.v17)],
    products: [.library(name: "RipdpiKit", targets: ["RipdpiKit"])],
    targets: [
        .binaryTarget(name: "CRipdpi", path: "build/CRipdpi.xcframework"),
        .target(name: "RipdpiKit", dependencies: ["CRipdpi"], linkerSettings: [.linkedLibrary("c++")]),
        .testTarget(name: "RipdpiKitTests", dependencies: ["RipdpiKit"])
    ]
)
