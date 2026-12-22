#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")"/../.. && pwd)"
workspace_manifest="$repo_root/native/rust/network/Cargo.toml"
artifact_dir="${1:-$repo_root/build/native-soak-artifacts}"

mkdir -p "$artifact_dir"

export RIPDPI_RUN_SOAK="${RIPDPI_RUN_SOAK:-1}"
export RIPDPI_SOAK_PROFILE="${RIPDPI_SOAK_PROFILE:-smoke}"
export RIPDPI_SOAK_ARTIFACT_DIR="$artifact_dir"

echo "==> ripdpi-proxy-runtime soak"
cargo test --locked --manifest-path "$workspace_manifest" -p ripdpi-proxy-runtime --test network_soak -- --ignored --nocapture --test-threads=1

echo "==> ripdpi-monitor-engine soak"
cargo test --locked --manifest-path "$workspace_manifest" -p ripdpi-monitor-engine --test soak -- --ignored --nocapture --test-threads=1
