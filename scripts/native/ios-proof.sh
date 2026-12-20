#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
workspace="${repo_root}/native/rust"
crate="${workspace}/crates/apple/ripdpi-ios-proof"
package="${crate}/swift"
build="${package}/build"
target_dir="${CARGO_TARGET_DIR:-${workspace}/target}"
cargo=(bash "${repo_root}/scripts/ci/cargo-guarded.sh" cargo)
loopback_password=$(uuidgen)
export IPHONEOS_DEPLOYMENT_TARGET=17.0

simulator="${RIPDPI_IOS_SIMULATOR:-}"
if [ -z "${simulator}" ]; then
    simulator="$(xcrun simctl list devices available -j | python3 -c '
import json, sys
devices = [d for runtime, group in json.load(sys.stdin)["devices"].items() if "iOS" in runtime for d in group]
devices = [d for d in devices if d["name"].startswith("iPhone")]
devices.sort(key=lambda d: d["state"] != "Booted")
print(devices[0]["udid"] if devices else "")
')"
fi
if [ -z "${simulator}" ]; then
    echo "ios-proof: no available iPhone simulator; set RIPDPI_IOS_SIMULATOR to a simulator UDID" >&2
    exit 1
fi

mkdir -p "${build}"
cd "${workspace}"
"${cargo[@]}" build --locked -p ripdpi-ios-proof --lib --target aarch64-apple-ios-sim --target aarch64-apple-ios
"${cargo[@]}" build --locked -p ripdpi-ios-proof --example trojan_loopback

rm -rf "${build}/RipdpiIosProofFFI.xcframework"
xcodebuild -create-xcframework \
    -library "${target_dir}/aarch64-apple-ios-sim/debug/libripdpi_ios_proof.a" -headers "${crate}/include" \
    -library "${target_dir}/aarch64-apple-ios/debug/libripdpi_ios_proof.a" -headers "${crate}/include" \
    -output "${build}/RipdpiIosProofFFI.xcframework"

cd "${package}"
xcodebuild build-for-testing -scheme RipdpiIosProof -destination "generic/platform=iOS" \
    -derivedDataPath "${build}/DerivedData" CODE_SIGNING_ALLOWED=NO 2>&1 | tee "${build}/device-link.log"

pem="${build}/loopback-certificate.pem"
ready="${build}/loopback-ready.txt"
rm -f "${pem}" "${ready}"
server=""
trap '[ -z "${server}" ] || kill "${server}" 2>/dev/null || true' EXIT
"${target_dir}/debug/examples/trojan_loopback" "${loopback_password}" "${pem}" >"${ready}" &
server=$!
for _ in $(seq 1 100); do
    [ -s "${ready}" ] && break
    sleep 0.1
done
if [ ! -s "${ready}" ]; then
    echo "ios-proof: the Trojan loopback server did not start" >&2
    exit 1
fi
read -r port target_port server_name <"${ready}"

TEST_RUNNER_RIPDPI_PROOF_PORT="${port}" \
    TEST_RUNNER_RIPDPI_PROOF_TARGET_PORT="${target_port}" \
    TEST_RUNNER_RIPDPI_PROOF_SERVER_NAME="${server_name}" \
    TEST_RUNNER_RIPDPI_PROOF_PASSWORD=${loopback_password} \
    TEST_RUNNER_RIPDPI_PROOF_CERTIFICATE_PEM_PATH="${pem}" \
    xcodebuild test -scheme RipdpiIosProof -destination "platform=iOS Simulator,id=${simulator}" \
    -derivedDataPath "${build}/DerivedData" 2>&1 | tee "${build}/simulator-test.log"
if ! grep -q "Executed 2 tests, with 0 failures" "${build}/simulator-test.log"; then
    echo "ios-proof: the simulator run did not execute both tests" >&2
    exit 1
fi
echo "ios-proof: simulator test passed on ${simulator}; log: ${build}/simulator-test.log"
