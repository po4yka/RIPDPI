#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$root/native/rust"
export IPHONEOS_DEPLOYMENT_TARGET=17.0
target="${CARGO_TARGET_DIR:-$PWD/target}"
headers="$PWD/crates/apple/ripdpi-ios/include"
package="$root/apple/RipdpiKit"
mkdir -p "$package/build" "$root/build/ios"
stage=$(mktemp -d "$package/build/stage.XXXXXX")
trap 'rm -rf "$stage"' EXIT

for language in c objective-c; do
    printf '#include "ripdpi.h"\n' | xcrun --sdk iphoneos clang -target arm64-apple-ios17.0 -fsyntax-only -Werror -I "$headers" -x "$language" -
done
bash "$root/scripts/ci/cargo-guarded.sh" cargo build --locked --profile ios-release --jobs 2 -p ripdpi-ios \
    --target aarch64-apple-ios --target aarch64-apple-ios-sim
args=()
for triple in aarch64-apple-ios aarch64-apple-ios-sim; do
    archive="$target/$triple/ios-release/libripdpi_ios.a"
    xcrun lipo "$archive" -verify_arch arm64
    xcrun nm --no-llvm-bc -arch arm64 -gU "$archive" >"$stage/symbols"
    for symbol in ripdpi_start ripdpi_start_trojan ripdpi_start_secure ripdpi_stop ripdpi_read ripdpi_write ripdpi_queue_drops ripdpi_udp_failure; do
        grep -Eq " T _${symbol}$" "$stage/symbols"
    done
    args+=(-library "$archive" -headers "$headers")
done
framework=CRipdpi.xcframework
xcodebuild -create-xcframework "${args[@]}" -output "$stage/$framework"
cd "$package"
if [[ -d "build/$framework" ]]; then mv "build/$framework" "$stage/previous"; fi
mv "$stage/$framework" build/
cd ..
zip -qr "$stage/RipdpiKit.zip" RipdpiKit/{Package.swift,Sources,Tests,build/CRipdpi.xcframework}
mv "$stage/RipdpiKit.zip" "$root/build/ios/"
cd "$root/build/ios"
shasum -a 256 RipdpiKit.zip | tee RipdpiKit.zip.sha256
