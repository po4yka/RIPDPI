// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "RipdpiIosProof",
    platforms: [.iOS(.v17)],
    products: [
        .library(name: "RipdpiIosProof", targets: ["RipdpiIosProof"]),
    ],
    targets: [
        .binaryTarget(name: "RipdpiIosProofFFI", path: "build/RipdpiIosProofFFI.xcframework"),
        .target(
            name: "RipdpiIosProof",
            dependencies: ["RipdpiIosProofFFI"],
            linkerSettings: [.linkedLibrary("c++")]
        ),
        .testTarget(name: "RipdpiIosProofTests", dependencies: ["RipdpiIosProof", "RipdpiIosProofFFI"]),
    ]
)
