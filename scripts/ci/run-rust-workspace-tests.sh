#!/usr/bin/env bash
set -euo pipefail

# Rust workspace tests and architecture contract checks.
# Split from run-rust-native-checks.sh for parallel CI execution.
#
# Usage:
#   run-rust-workspace-tests.sh                  checks, then build and run every workspace test
#   run-rust-workspace-tests.sh checks           architecture checks, AWG backend, socket-filter tests
#   run-rust-workspace-tests.sh archive FILE     build the test binaries into FILE and FILE with the suffix -network
#   run-rust-workspace-tests.sh shard FILE K/N   run slice K of N of the workspace tests from FILE

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")"/../.. && pwd)"
workspace_manifest="$repo_root/native/rust/Cargo.toml"
network_manifest="$repo_root/native/rust/network/Cargo.toml"
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$repo_root/native/rust/target}"
export RIPDPI_GOLDEN_ARTIFACT_DIR="${RIPDPI_GOLDEN_ARTIFACT_DIR:-$repo_root/native/rust/target/golden-diffs}"

NEXTEST_PROFILE="${CI:+ci}"
NEXTEST_ARGS=(${NEXTEST_PROFILE:+--profile "$NEXTEST_PROFILE"})

# Exclude integration test binaries that have their own CI steps
# (run-rust-network-e2e.sh, run-rust-turmoil-tests.sh) and platform tests
# needing CAP_NET_ADMIN.
NETWORK_FILTER='not (package(=ripdpi-dns-resolver) and test(turmoil_)) and not binary(network_e2e) and not binary(tun_e2e) and not (package(=ripdpi-tunnel-core) and test(turmoil_)) and not test(/^platform::linux::tests::bpf_/) and not (package(=ripdpi-privileged-ops) and test(/::bpf_/)) and not (package(=ripdpi-proxy-runtime) and test(=runtime::routing::connect::post_connect::tests::strip_timestamps_does_not_replace_the_drop_sack_filter)) and not test(/^platform::linux::tests::tcp_window_clamp/) and not test(/^runtime::tests::window_clamp/)'
SMOKE_FILTER='test(startup_latency_smoke)'

run_checks() {
  echo "==> verify root workspace membership"
  python3 - "$workspace_manifest" <<'PY'
import json
import subprocess
import sys

manifest = sys.argv[1]
result = subprocess.run(
    ["cargo", "metadata", "--locked", "--manifest-path", manifest, "--format-version", "1", "--no-deps"],
    check=True,
    capture_output=True,
    text=True,
)
workspace_members = json.loads(result.stdout)["workspace_members"]
third_party_members = [member for member in workspace_members if "/third_party/" in member]
if third_party_members:
    print("error: native/rust root workspace must stay first-party only", file=sys.stderr)
    for member in third_party_members:
        print(member, file=sys.stderr)
    sys.exit(1)
PY

  echo "==> native hotspot budgets"
  python3 "$repo_root/scripts/ci/check_native_hotspot_budgets.py"

  echo "==> native architecture checker tests"
  python3 "$repo_root/scripts/ci/test_native_architecture_contracts.py"
  python3 "$repo_root/native/rust/network/test_workspace.py"

  echo "==> native architecture contracts"
  python3 "$repo_root/scripts/ci/check_native_architecture_contracts.py"

  # This patched dependency has its own workspace, so the workspace-wide run skips it.
  echo "==> tests (AWG backend)"
  bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo test --locked \
    --manifest-path "$repo_root/native/rust/network/vendor/boringtun/Cargo.toml" --lib

  echo "==> tests (smoltcp IPv4 TCP)"
  bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo test --locked \
    --manifest-path "$repo_root/native/rust/network/vendor/smoltcp/Cargo.toml" --lib \
    --no-default-features --features std,medium-ip,proto-ipv4,socket-tcp socket::tcp::test

  echo "==> tests (smoltcp IPv6 TCP)"
  bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo test --locked \
    --manifest-path "$repo_root/native/rust/network/vendor/smoltcp/Cargo.toml" --lib \
    --no-default-features --features std,medium-ip,proto-ipv6,socket-tcp socket::tcp::test

  if [[ "$(uname -s)" == "Linux" ]]; then
    echo "==> socket-filter tests (runner UID with CAP_NET_ADMIN)"
    python3 "$repo_root/native/rust/network/ci/run-linux-bpf-tests.py"
    python3 "$repo_root/native/rust/network/ci/run-linux-bpf-tests.py" --suite proxy-runtime
  fi
}

case "${1:-all}" in
  all)
    run_checks
    echo "==> tests (workspace)"
    bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo nextest run --locked --manifest-path "$workspace_manifest" --workspace "${NEXTEST_ARGS[@]}"
    echo "==> tests (network workspace)"
    bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo nextest run --locked --manifest-path "$network_manifest" --workspace \
      -E "$NETWORK_FILTER" "${NEXTEST_ARGS[@]}"
    # Keep workspace feature unification so the smoke test reuses the same binaries.
    echo "==> tests (ignored / smoke)"
    bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo nextest run --locked --manifest-path "$network_manifest" --workspace \
      -E "$SMOKE_FILTER" --run-ignored ignored-only --no-capture "${NEXTEST_ARGS[@]}"
    ;;
  checks)
    run_checks
    ;;
  archive)
    echo "==> archive workspace test binaries"
    bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo nextest archive --locked --manifest-path "$workspace_manifest" --workspace \
      --archive-file "${2:?archive file required}"
    echo "==> archive network workspace test binaries"
    bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo nextest archive --locked --manifest-path "$network_manifest" --workspace \
      --archive-file "${2%.tar.zst}-network.tar.zst"
    ;;
  shard)
    archive_file="${2:?archive file required}"
    partition="${3:?partition K/N required}"
    # Tests read env!("CARGO_BIN_EXE_*") paths baked in by the archive job, so
    # extract to native/rust/target, where that job built them. CI-only: this
    # overwrites the local native/rust/target.
    extract_args=(--workspace-remap "$repo_root/native/rust" --extract-to "$repo_root/native/rust" --extract-overwrite)
    echo "==> tests (workspace, slice $partition)"
    bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo nextest run --archive-file "$archive_file" "${extract_args[@]}" \
      --partition "slice:$partition" "${NEXTEST_ARGS[@]}"
    network_archive="${archive_file%.tar.zst}-network.tar.zst"
    network_args=(--workspace-remap "$repo_root/native/rust/network"
      --extract-to "$repo_root/native/rust" --extract-overwrite)
    echo "==> tests (network workspace, slice $partition)"
    bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo nextest run --archive-file "$network_archive" "${network_args[@]}" \
      --partition "slice:$partition" -E "$NETWORK_FILTER" "${NEXTEST_ARGS[@]}"
    if [[ "${partition%%/*}" == 1 ]]; then
      echo "==> tests (ignored / smoke)"
      bash "$repo_root/scripts/ci/cargo-guarded.sh" cargo nextest run --archive-file "$network_archive" "${network_args[@]}" \
        -E "$SMOKE_FILTER" --run-ignored ignored-only --no-capture "${NEXTEST_ARGS[@]}"
    fi
    ;;
  *)
    echo "usage: $0 [all | checks | archive FILE | shard FILE K/N]" >&2
    exit 2
    ;;
esac
