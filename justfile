# justfile -- RIPDPI project task runner
# Usage: just --list          Show all recipes
#        just --list --groups Show recipes by category
#        just <recipe>        Run a recipe

set shell := ["bash", "-euo", "pipefail", "-c"]
set dotenv-load

rust_dir := "native/rust"

# Show available recipes
[group('help')]
default:
    @just --list --unsorted

# ─── Setup ────────────────────────────────────────────────────────

# Discover the invoking directory's actual Git checkout and agent prerequisites
[group('setup')]
checkout-doctor:
    python3 scripts/checkout_doctor.py {{quote(invocation_directory())}}

# Prepare a checkout or new worktree: library dependencies and Git hooks
[group('setup')]
setup:
    git submodule update --init --checkout
    python3 scripts/ci/library_sources.py check
    lefthook install --force

# ─── Build ────────────────────────────────────────────────────────

# Fetch and verify the digest-pinned upstream NaiveProxy client; APK builds need it once
[group('build')]
fetch-naive-upstream:
    python3 scripts/ci/fetch-naive-upstream.py

# Build the representative GitHub full debug APK (includes native code)
[group('build')]
build:
    ./gradlew :app:assembleGithubDebug

# Build release APK
[group('build')]
build-release:
    ./gradlew :app:assembleRelease

# Build Rust native .so libraries for Android
[group('build')]
build-native:
    ./gradlew :core:engine-native:buildRustNativeLibs

# Build desktop CLI proxy binary
[group('build')]
build-cli:
    cargo build --manifest-path {{rust_dir}}/Cargo.toml -p ripdpi-cli

# ─── Test ─────────────────────────────────────────────────────────

# Check live Kotlin relay serialization against the native JNI session decoder.
[group('test')]
test-relay-config-contract:
    python3 scripts/tests/run-relay-config-contract.py

# Run all Kotlin unit tests (library modules and the flavored :app module)
[group('test')]
test:
    ./gradlew testDebugUnitTest testStandardDebugUnitTest testExtendedDebugUnitTest :app:testGithubDebugUnitTest -Pripdpi.skipNativeBuild=true

# Run unit tests for a single module (e.g., just test-module core:engine)
[group('test')]
test-module mod:
    ./gradlew :{{mod}}:{{ if mod == "app" { "testGithubDebugUnitTest" } else if mod =~ "^core:(service|engine|data:model|diagnostics)$" { "testExtendedDebugUnitTest" } else { "testDebugUnitTest" } }} -Pripdpi.skipNativeBuild=true

# Run a single test class (e.g., just test-class core:engine RipDpiProxyPreferencesTest)
[group('test')]
test-class mod class:
    ./gradlew :{{mod}}:{{ if mod == "app" { "testGithubDebugUnitTest" } else if mod =~ "^core:(service|engine|data:model|diagnostics)$" { "testExtendedDebugUnitTest" } else { "testDebugUnitTest" } }} --tests "{{class}}" -Pripdpi.skipNativeBuild=true

# Run all Rust workspace tests
[group('test')]
test-rust:
    bash scripts/ci/cargo-guarded.sh cargo nextest run --manifest-path {{rust_dir}}/Cargo.toml --workspace
    bash scripts/ci/cargo-guarded.sh cargo nextest run --manifest-path {{rust_dir}}/network/Cargo.toml --workspace

# Run Rust native load/stress tests (smoke profile)
[group('test')]
test-rust-load:
    RIPDPI_SOAK_PROFILE=smoke bash scripts/ci/run-rust-native-load.sh

# Run Rust deterministic network tests (turmoil)
[group('test')]
test-rust-turmoil:
    bash scripts/ci/run-rust-turmoil-tests.sh

# Produce and validate exact-source loopback PMTUD evidence locally.
# With no argument, writes to a fresh temporary directory.
[group('test')]
test-pmtud-local-evidence output_dir="":
    #!/usr/bin/env bash
    set -euo pipefail
    output_dir="{{output_dir}}"
    if [[ -z "$output_dir" ]]; then
      output_dir="$(mktemp -d "${TMPDIR:-/tmp}/ripdpi-pmtud-evidence.XXXXXX")"
    fi
    bash scripts/ci/run-pmtud-local-evidence.sh --output-dir "$output_dir"
    echo "PMTUD evidence: $output_dir/manifest.json"

# Validate the task backlog in docs/tasks/issues
[group('test')]
task-check:
    python3 scripts/ci/check_backlog.py

# List tasks without blockers, highest priority first
[group('run')]
task-ready:
    python3 scripts/ci/check_backlog.py --ready

# Print a new task ID for an area (for example: just task-new ui)
[group('run')]
task-new area:
    python3 scripts/ci/check_backlog.py --new-id {{area}}

# Verify Roborazzi screenshot baselines
[group('test')]
test-screenshots:
    ./gradlew verifyScreenshots

# Run monkey against an installed app; distinguishes monkey's own self-exit
# from a real app crash by scraping logcat for FATAL EXCEPTION / ANR markers.
# Defaults: package com.poyka.ripdpi, 500 events, whichever device adb picks.
[group('test')]
test-monkey events="500":
    bash scripts/test-monkey.sh -c {{events}}

# End-to-end smoke against the sibling ripdpi-vpn-deploy stack: brings up the
# published-ports molecule scenario, installs the debug APK on the connected
# device/emulator, imports a VLESS REALITY deep-link built from the molecule
# test-secrets fixture, and asserts proxy import via logcat.
# Requires: a built debug APK (run `just build` first), a ready AVD/device, and
# the sibling repo at $HOME/GitHub/ripdpi-vpn-deploy (override via RIPDPI_VPN_DEPLOY_DIR).
[group('test')]
e2e-vpn-deploy:
    bash scripts/e2e-vpn-deploy.sh

# Record new Roborazzi screenshot baselines
[group('test')]
[confirm("This overwrites existing screenshot baselines. Continue?")]
record-screenshots:
    ./gradlew recordScreenshots

# Verify protocol crate SPEC_VERSION.md pins and SPEC.md presence
[group('test')]
verify-spec-versions:
    python3 scripts/ci/verify_spec_versions.py
    bash scripts/ci/verify_spec_md_present.sh

# Run :app instrumented tests on all CI managed devices (GMD)
[group('test')]
test-instrumented:
    ./gradlew :app:ciDevicesGroupGithubDebugAndroidTest

# Install supplied APKs and mutate LAN grants only on an explicitly disposable API-37 device.
[group('test')]
test-target37-lan serial peer apk test_apk:
    python3 scripts/ci/run_target37_network_smoke.py --serial '{{serial}}' --peer '{{peer}}' --apk '{{apk}}' --test-apk '{{test_apk}}' --evidence-dir build/target37-lan --allow-disposable-device

# ─── Lint ─────────────────────────────────────────────────────────

# Run full Kotlin quality suite (detekt + ktlint + lint)
[group('lint')]
lint:
    ./gradlew staticAnalysis -Pripdpi.skipNativeBuild=true

# Run full Rust quality suite (fmt + clippy + cargo-deny)
[group('lint')]
lint-rust:
    bash scripts/ci/run-rust-native-checks.sh

# Auto-format all Kotlin and Rust code
[group('lint')]
fmt:
    #!/usr/bin/env bash
    set -euo pipefail
    echo "Formatting Kotlin..."
    ktlint --format "**/*.kt" "**/*.kts" || true
    echo "Formatting Rust..."
    # No --all: it also formats path dependencies, which include vendored upstream sources.
    (cd {{rust_dir}} && cargo fmt)
    (cd {{rust_dir}}/network && cargo fmt)

# Check formatting without modifying files
[group('lint')]
fmt-check:
    #!/usr/bin/env bash
    set -euo pipefail
    echo "Checking Kotlin formatting..."
    ktlint "**/*.kt" "**/*.kts"
    echo "Checking Rust formatting..."
    # No --all: it also formats path dependencies, which include vendored upstream sources.
    (cd {{rust_dir}} && cargo fmt --check)
    (cd {{rust_dir}}/network && cargo fmt --check)

# Validate agent harness files (AGENTS.md, CLAUDE.md, .agents/, .claude/, .codex/); mirrors the harness-checks workflow
[group('lint')]
harness-check:
    #!/usr/bin/env bash
    set -euo pipefail
    # The manifest check needs PyYAML. CI installs it; uv supplies it where python3 has none.
    yaml_python=(python3)
    python3 -c 'import yaml' 2>/dev/null || yaml_python=(uv run --no-project --with PyYAML==6.0.3 python3)
    "${yaml_python[@]}" scripts/ci/check_harness_manifests.py
    python3 scripts/ci/check_harness_links.py --strict
    python3 scripts/ci/check_release_contract.py
    python3 scripts/ci/check_harness_policy.py
    python3 scripts/ci/check_harness_cargo_locked.py
    python3 scripts/tests/test_agent_hooks.py
    "${yaml_python[@]}" -m unittest scripts.tests.test_check_harness_cargo_locked scripts.tests.test_check_harness_links scripts.tests.test_check_harness_manifests scripts.tests.test_checkout_doctor scripts.tests.test_cargo_guarded scripts.tests.test_staged_rust_crates

# Regenerate the module dependency graph (docs/architecture/MODULE_GRAPH.md)
[group('lint')]
module-graph:
    ./gradlew createModuleGraph -Pripdpi.skipNativeBuild=true

# ─── Run ──────────────────────────────────────────────────────────

# Run desktop CLI proxy (e.g., just run-cli, just run-cli 8080 2)
[group('run')]
run-cli port="1080" log="1":
    cargo run --manifest-path {{rust_dir}}/Cargo.toml -p ripdpi-cli -- -p {{port}} -x {{log}}

# Run CLI with debug logging
[group('run')]
run-cli-debug port="1080":
    RUST_LOG=debug cargo run --manifest-path {{rust_dir}}/Cargo.toml -p ripdpi-cli -- -p {{port}}

# ─── Coverage ─────────────────────────────────────────────────────

# Generate Kotlin JaCoCo coverage report
[group('coverage')]
coverage:
    ./gradlew coverageReport -Pripdpi.skipNativeBuild=true

# Generate the CI-scoped Rust LLVM coverage report
[group('coverage')]
coverage-rust:
    bash scripts/ci/run-rust-coverage.sh

# ─── Bench ───────────────────────────────────────────────────

# Run Rust criterion benchmarks locally
[group('bench')]
bench-rust:
    cargo bench --manifest-path {{rust_dir}}/Cargo.toml --package ripdpi-bench

# Run Rust criterion benchmarks and save as local baseline
[group('bench')]
bench-rust-save:
    cargo bench --manifest-path {{rust_dir}}/Cargo.toml --package ripdpi-bench -- --save-baseline local

# Compare Rust benchmarks against saved local baseline
[group('bench')]
bench-rust-compare:
    cargo bench --manifest-path {{rust_dir}}/Cargo.toml --package ripdpi-bench -- --baseline local

# Bless new Rust benchmark baselines for CI
[group('bench')]
bench-rust-bless:
    python3 scripts/ci/check-criterion-regressions.py \
      --criterion-dir {{rust_dir}}/target/criterion \
      --dump-current > scripts/ci/rust-bench-baseline.json

# Run Android macrobenchmarks (requires connected device/emulator)
[group('bench')]
bench-android:
    ./gradlew :baselineprofile:connectedBenchmarkAndroidTest \
      -Pripdpi.startupBenchmark=true \
      -Pandroid.testInstrumentationRunnerArguments.class=com.poyka.ripdpi.baselineprofile.StartupBenchmark

# Print a reference from the connected device benchmark results.
[group('bench')]
bench-android-reference:
    python3 scripts/ci/check-macrobenchmark-regressions.py \
      --results-dir baselineprofile/build/outputs/connected_android_test_additional_output/benchmarkAndroidTest \
      --dump-current

# ─── CI ───────────────────────────────────────────────────────────

# Run the full secret-free local release readiness mirror. The receipt records
# that this host-ABI check is not signing or hosted exact-SHA CI evidence.
[group('release')]
release-preflight tag window_start started_at:
    python3 scripts/ci/release_preflight.py \
      --release-tag "{{tag}}" \
      --window-start-sha "{{window_start}}" \
      --window-started-at "{{started_at}}" \
      --report build/reports/release/preflight.json

# Run full local CI mirror (lint + test for both Kotlin and Rust)
[group('ci')]
ci: task-check lint lint-rust test test-rust ci-gates

# Run the offline source gates that CI runs but lefthook does not (about 3 minutes;
# the Rust API snapshot check takes most of it), then the CI Rust lint script when
# CI would run its rust-lint job for the changes since origin/main.
# verify_jni_readiness_mapping.py stays CI-only because it needs a release R8 mapping.
[group('ci')]
ci-gates:
    python3 scripts/ci/library_sources.py check
    python3 scripts/ci/test_library_sources.py
    python3 scripts/ci/check_architecture_health.py --check
    python3 scripts/ci/check_shipped_asset_secrets.py
    python3 scripts/ci/check_file_loc_limits.py
    python3 scripts/ci/check_comment_ratchet.py
    python3 scripts/ci/check_structure.py --check
    python3 scripts/ci/check_structure_boundary.py --check
    python3 scripts/ci/check_native_hotspot_budgets.py
    python3 scripts/ci/check_cross_language_runtime_contracts.py
    python3 scripts/ci/check_runtime_fixtures.py
    python3 scripts/ci/check_vendored_deploy_contracts.py
    python3 scripts/ci/verify_diagnostics_boundary.py
    python3 scripts/ci/kaspresso_route_coverage.py
    python3 scripts/ci/check_localized_settings_options.py
    bash scripts/ci/check-locale-parity.sh
    bash scripts/ci/check-translation-export.sh
    python3 scripts/ci/check_rust_api_snapshots.py
    python3 scripts/ci/rust_lint_gate.py

# Check the network profiles and the portable tunnel on device and simulator.
# Needs macOS with Xcode and `rustup target add aarch64-apple-ios aarch64-apple-ios-sim`.
[group('ci')]
check-ios:
    python3 native/rust/network/check_ios_crates.py
    python3 scripts/ci/check_ios_tunnel.py

[group('ci')]
ios-package:
    bash scripts/native/ios-package.sh

[group('ci')]
ios-test: ios-package
    bash scripts/native/ios-test.sh

# Link the network crates for iOS and run a Trojan TLS round trip on an iOS simulator
# (ripdpi-ios-proof). Needs macOS with Xcode, an existing iPhone simulator, and
# `rustup target add aarch64-apple-ios aarch64-apple-ios-sim`. Not a CI job.
[group('ci')]
ios-proof:
    bash scripts/native/ios-proof.sh

# Check tangles, shallow modules, and field leaks of the Rust workspace, as the
# nightly CI job does. Builds a rust-analyzer index outside the repository (about
# 5 minutes and 7 GB of memory).
[group('ci')]
structure-semantic:
    python3 scripts/ci/check_structure_semantic.py --check

# Run GitHub Actions locally via act
[group('ci')]
ci-local:
    bash scripts/ci/act-local.sh

# Validate the executable local acceptance catalog and strict evidence contracts.
[group('test')]
acceptance-check:
    python3 test-lab/acceptance/generate_manifest.py --check
    python3 test-lab/acceptance/lab.py validate
    python3 -m unittest discover -s test-lab/acceptance/tests -v

# List the mandatory rows before selecting runtime acceptance.
[group('test')]
acceptance-list profile="core":
    python3 test-lab/acceptance/lab.py list --profile {{quote(profile)}}
