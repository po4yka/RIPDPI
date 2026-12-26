#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
build="$root/build/ios"
cd "$build"
shasum -a 256 -c RipdpiKit.zip.sha256
stage=$(mktemp -d "$build/consumer.XXXXXX")
server=""
cleanup() {
    if [[ -n "$server" ]]; then kill "$server" 2>/dev/null || true; fi
    rm -rf "$stage"
}
trap cleanup EXIT
unzip -q RipdpiKit.zip -d "$stage"
cp -R "$root/apple/Acceptance" "$stage/"
cd "$stage"
xcodebuild -project Acceptance/Acceptance.xcodeproj -scheme Acceptance -configuration Release \
    -destination 'generic/platform=iOS' -derivedDataPath "$build/device" -jobs 4 \
    CODE_SIGNING_ALLOWED=NO build 2>&1 | tee "$build/device.log"
test -x "$build/device/Build/Products/Release-iphoneos/Acceptance.app/PlugIns/PacketTunnel.appex/PacketTunnel"

simulator="${RIPDPI_IOS_SIMULATOR:-}"
if [[ -z "$simulator" ]]; then
    simulator=$(xcrun simctl list devices available -j | python3 -c '
import json, sys
phones = [d for key, group in json.load(sys.stdin)["devices"].items()
          if ".iOS-" in key and int(key.split(".iOS-")[1].split("-")[0]) >= 17
          for d in group if d["name"].startswith("iPhone")]
if not phones:
    sys.exit("An iPhone simulator with iOS 17 or later is required")
print(min(phones, key=lambda d: d["state"] != "Booted")["udid"])')
fi

python3 "$root/scripts/native/ios-test-socks.py" >"$stage/port" &
server=$!
for _ in {1..100}; do
    if [[ -s "$stage/port" ]]; then break; fi
    sleep 0.1
done
read -r host port loopback_port failure_port <"$stage/port"
cd RipdpiKit
TEST_RUNNER_RIPDPI_TEST_SOCKS_HOST="$host" \
    TEST_RUNNER_RIPDPI_TEST_SOCKS_PORT="$port" \
    TEST_RUNNER_RIPDPI_TEST_FAILURE_PORT="$failure_port" \
    TEST_RUNNER_RIPDPI_TEST_LOOPBACK_PORT="$loopback_port" xcodebuild test -scheme RipdpiKit-Package \
    -destination "platform=iOS Simulator,id=$simulator" -derivedDataPath "$build/simulator" \
    -parallel-testing-enabled NO -jobs 4 2>&1 | tee "$build/simulator.log"
grep -Eq 'Executed [1-9][0-9]* tests?, with 0 failures' "$build/simulator.log"
wait "$server"
server=""
