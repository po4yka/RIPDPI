// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "RipdpiKit",
    platforms: [.iOS(.v17)],
    products: [
        .library(name: "RipdpiConfiguration", targets: ["RipdpiConfiguration"]),
        .library(name: "RipdpiKit", targets: ["RipdpiKit"])
    ],
    targets: [
        .binaryTarget(name: "CRipdpi", path: "build/CRipdpi.xcframework"),
        .target(name: "RipdpiConfiguration"),
        .target(name: "RipdpiKit", dependencies: ["RipdpiConfiguration", "CRipdpi"],
                linkerSettings: [.linkedLibrary("c++")]),
        .testTarget(name: "RipdpiKitTests", dependencies: ["RipdpiKit"])
    ]
)
