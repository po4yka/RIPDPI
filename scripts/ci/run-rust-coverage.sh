#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")"/../.. && pwd)"
app_manifest="$repo_root/native/rust/Cargo.toml"
network_manifest="$repo_root/native/rust/network/Cargo.toml"
workspace_manifest="$app_manifest"
target_dir="${RIPDPI_RUST_COVERAGE_DIR:-$repo_root/native/rust/target/coverage}"
metrics_env="$target_dir/metrics.env"
ignore_regex="${RIPDPI_RUST_COVERAGE_IGNORE_REGEX:-.*/third_party/.*}"
critical_file_list="${RIPDPI_RUST_COVERAGE_CRITICAL_FILES:-$repo_root/scripts/ci/rust-coverage-critical-files.txt}"
min_line="${RIPDPI_RUST_COVERAGE_MIN_LINE:-78}"
enforce="${RIPDPI_ENFORCE_COVERAGE_THRESHOLDS:-0}"
include_ignored="${RIPDPI_RUST_COVERAGE_INCLUDE_IGNORED:-0}"
default_report_package_specs=(
    ripdpi-ws-tunnel
    ripdpi-proxy-runtime
    ripdpi-monitor-proxy-runtime
    ripdpi-tunnel-core
    ripdpi-monitor-engine
    ripdpi-diagnostics-classification
    ripdpi-android
)
if [[ -n "${RIPDPI_RUST_COVERAGE_REPORT_PACKAGES+x}" ]]; then
    report_package_specs="$RIPDPI_RUST_COVERAGE_REPORT_PACKAGES"
else
    report_package_specs="${default_report_package_specs[*]}"
fi
if [[ -n "${RIPDPI_RUST_COVERAGE_TEST_PACKAGES+x}" ]]; then
    test_package_specs="$RIPDPI_RUST_COVERAGE_TEST_PACKAGES"
else
    test_package_specs="$report_package_specs"
fi

network_packages=" $(cargo metadata --locked --manifest-path "$network_manifest" --format-version 1 --no-deps | jq -r '[.packages[].name] | join(" ")') "

select_workspace_scope() {
    local manifest="$1"
    local package
    report_scope_args=()
    test_scope_args=()
    for package in $report_package_specs; do
        if package_in_workspace "$manifest" "$package"; then
            report_scope_args+=(--package "$package")
        fi
    done
    if [[ -z "${test_package_specs//[[:space:]]/}" ]]; then
        test_scope_args+=(--workspace)
        return
    fi
    for package in $test_package_specs; do
        if package_in_workspace "$manifest" "$package"; then
            test_scope_args+=(--package "$package")
        fi
    done
}

package_in_workspace() {
    local in_network=0
    [[ "$network_packages" == *" ${2%%@*} "* ]] && in_network=1
    if [[ "$1" == "$network_manifest" ]]; then
        [[ "$in_network" == 1 ]]
    else
        [[ "$in_network" == 0 ]]
    fi
}

mkdir -p "$target_dir"

if ! cargo llvm-cov --locked --version >/dev/null 2>&1; then
    echo "cargo-llvm-cov is required. Install it with: cargo install cargo-llvm-cov" >&2
    exit 1
fi

# Socket-filter tests run instrumented with CAP_NET_ADMIN below. Keep the
# ordinary coverage processes unprivileged; retain the existing clamp exclusions.
SKIP_PATTERNS=(
    --skip 'platform::linux::tests::bpf_'
    --skip 'linux::tests::socket_options::bpf_'
    --skip 'drop_sack_and_strip_timestamps_round_trip_succeeds'
    --skip 'strip_timestamps_does_not_replace_the_drop_sack_filter'
    --skip 'platform::linux::tests::tcp_window_clamp'
    --skip 'runtime::tests::window_clamp'
)

# These tests are timing-sensitive under cargo-llvm-cov instrumentation and workspace load. They remain covered by the normal workspace test lane, where they run without coverage instrumentation.
COVERAGE_ONLY_SKIP_PATTERNS=(
    --skip 'runtime::udp::tests::udp_upstream_poll_returns_only_ready_flow_keys'
    --skip 'tests::monitor_session_full_matrix_strategy_probe_reports_audit_assessment'
    --skip 'quic_handshake_and_echo_round_trip_through_socks5_udp_relay'
)

# Nightly coverage includes ignored tests for additional low-cost coverage, but
# real TUN and SO_BINDTODEVICE E2E require privileged runner state and are
# covered by the dedicated Linux TUN lanes instead.
IGNORED_SKIP_PATTERNS=(
    --skip 'real_tun_'
    --skip 'so_bindtodevice_'
)

run_coverage() {
    RUST_TEST_THREADS=1 cargo llvm-cov --locked test \
        --manifest-path "$workspace_manifest" \
        "${test_scope_args[@]}" \
        --no-report \
        -- \
        --test-threads=1 \
        "${SKIP_PATTERNS[@]}" \
        "${COVERAGE_ONLY_SKIP_PATTERNS[@]}"

    if [[ "$include_ignored" == "1" ]]; then
        RUST_TEST_THREADS=1 cargo llvm-cov --locked test \
            --manifest-path "$workspace_manifest" \
            "${test_scope_args[@]}" \
            --no-report \
            -- \
            --ignored \
            --test-threads=1 \
            "${IGNORED_SKIP_PATTERNS[@]}"
    fi
}

# Match the selected test scope, not the report scope or transitive dependencies.
bpf_coverage_suites() {
    if [[ -z "${test_package_specs//[[:space:]]/}" ]]; then
        printf '%s\n' socket-options network-e2e proxy-runtime
        return
    fi
    local package
    for package in $test_package_specs; do
        case "${package%%@*}" in
            ripdpi-privileged-ops) printf '%s\n' socket-options ;;
            ripdpi-proxy-runtime) printf '%s\n' network-e2e proxy-runtime ;;
        esac
    done
}

run_bpf_coverage() {
    [[ "$(uname -s)" == "Linux" ]] || return 0
    local suites=()
    local suite
    while IFS= read -r suite; do
        suites+=("$suite")
    done < <(bpf_coverage_suites)
    [[ "${#suites[@]}" -gt 0 ]] || return 0
    local coverage_env
    coverage_env="$(cd "$target_dir" && pwd)/bpf-coverage-env.sh"
    (
        cd "$repo_root/native/rust/network"
        # cargo-llvm-cov's external-test protocol keeps the exact instrumented
        # target and profile pattern. Do not clean here: earlier profiles merge.
        cargo llvm-cov --locked show-env --sh > "$coverage_env"
        # shellcheck disable=SC1090
        source "$coverage_env"
        for suite in "${suites[@]}"; do
            python3 "$repo_root/native/rust/network/ci/run-linux-bpf-tests.py" --suite "$suite"
        done
    )
}

summary_jsons=()

coverage_pass() {
    workspace_manifest="$1"
    local out_dir="$2"
    local html_dir="$out_dir/html"
    local lcov_path="$out_dir/lcov.info"
    local summary_txt="$out_dir/summary.txt"
    local summary_json="$out_dir/summary.json"
    select_workspace_scope "$workspace_manifest"
    if [[ "${#test_scope_args[@]}" -eq 0 ]]; then
        return 0
    fi
    mkdir -p "$out_dir"
    echo "==> rust coverage clean"
    cargo llvm-cov --locked clean --manifest-path "$workspace_manifest" --workspace

    echo "==> rust coverage run"
    run_coverage

    if [[ "$workspace_manifest" == "$network_manifest" ]]; then
        echo "==> instrumented socket-filter coverage"
        run_bpf_coverage
    fi

    echo "==> rust coverage reports"
    cargo llvm-cov --locked report \
        --manifest-path "$workspace_manifest" \
        "${report_scope_args[@]}" \
        --ignore-filename-regex "$ignore_regex" \
        --html \
        --output-dir "$html_dir"

    cargo llvm-cov --locked report \
        --manifest-path "$workspace_manifest" \
        "${report_scope_args[@]}" \
        --ignore-filename-regex "$ignore_regex" \
        --lcov \
        --output-path "$lcov_path"

    cargo llvm-cov --locked report \
        --manifest-path "$workspace_manifest" \
        "${report_scope_args[@]}" \
        --ignore-filename-regex "$ignore_regex" \
        --summary-only >"$summary_txt"
    grep -q TOTAL "$summary_txt" || { echo "Unable to find TOTAL coverage line in $summary_txt" >&2; exit 1; }

    cargo llvm-cov --locked report \
        --manifest-path "$workspace_manifest" \
        "${report_scope_args[@]}" \
        --ignore-filename-regex "$ignore_regex" \
        --json \
        --summary-only \
        --output-path "$summary_json"
    summary_jsons+=("$summary_json")
    echo "Reports for $workspace_manifest:"
    echo "  HTML: $html_dir"
    echo "  LCOV: $lcov_path"
    echo "  Summary: $summary_txt"
    echo "  JSON: $summary_json"
}

coverage_pass "$app_manifest" "$target_dir"
coverage_pass "$network_manifest" "$target_dir/network"
if [[ "${#summary_jsons[@]}" -eq 0 ]]; then
    echo "No workspace owns the selected coverage packages" >&2
    exit 1
fi

python3 - "$metrics_env" "$min_line" "$enforce" "$repo_root" "$critical_file_list" "${summary_jsons[@]}" <<'PY'
import json
import sys
from pathlib import Path

metrics_path = Path(sys.argv[1])
min_line = float(sys.argv[2])
enforce = sys.argv[3] == "1"
repo_root = Path(sys.argv[4]).resolve()
critical_list_path = Path(sys.argv[5]).resolve()

line_count = 0
line_covered = 0
file_summaries = {}
for summary_json_path in map(Path, sys.argv[6:]):
    data = json.loads(summary_json_path.read_text()).get("data") or []
    if not data:
        raise SystemExit(f"Rust coverage JSON report {summary_json_path} did not contain any data")
    line_totals = data[0].get("totals", {}).get("lines")
    if not isinstance(line_totals, dict):
        raise SystemExit(f"Rust coverage JSON report {summary_json_path} is missing line totals")
    line_count += int(line_totals["count"])
    line_covered += int(line_totals["covered"])
    for entry in data[0].get("files", []):
        file_summaries[Path(entry["filename"]).resolve()] = float(entry["summary"]["lines"]["percent"])
if line_count == 0:
    raise SystemExit("Rust coverage reports measured no lines")
line_coverage = 100.0 * line_covered / line_count

critical_paths = []
for raw_line in critical_list_path.read_text().splitlines():
    line = raw_line.strip()
    if not line or line.startswith("#"):
        continue
    critical_paths.append((repo_root / line).resolve())

zero_critical = [path for path in critical_paths if file_summaries.get(path, 0.0) == 0.0]
metrics_path.write_text(
    "\n".join(
        [
            f"RUST_LINE_COVERAGE={line_coverage:.2f}",
            f"RUST_ZERO_CRITICAL_COUNT={len(zero_critical)}",
            "RUST_ZERO_CRITICAL_FILES=" + "|".join(str(path) for path in zero_critical),
        ]
    )
    + "\n"
)
print(f"Rust line coverage: {line_coverage:.2f}%")
if zero_critical:
    print("Critical files without Rust coverage:")
    for path in zero_critical:
        print(f"  - {path}")

if enforce and line_coverage < min_line:
    raise SystemExit(f"Rust line coverage {line_coverage:.2f}% is below required {min_line:.2f}%")
if enforce and zero_critical:
    raise SystemExit(
        "Critical Rust network files must not remain at 0% coverage:\n"
        + "\n".join(str(path) for path in zero_critical)
    )
PY
