from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import tempfile
import textwrap
import tomllib
import unittest
from pathlib import Path

from scripts.ci.resolve_change_routing import (
    ROUTE_ANDROID,
    ROUTE_DOCUMENTATION,
    ROUTE_FIXTURES,
    ROUTE_FULL,
    ROUTE_RELEASE_BUILD_LOGIC,
    ROUTE_RUST_NATIVE,
    ROUTE_WORKFLOW,
    classify_change_paths,
    is_documentation_only,
    routing_outputs,
)
from scripts.ci.rust_lint_gate import changed_paths, lint_needed


ROOT = Path(__file__).resolve().parents[2]
CI_WORKFLOW = ROOT / ".github/workflows/ci.yml"


def ci_job_source(name: str) -> str:
    source = CI_WORKFLOW.read_text(encoding="utf-8")
    match = re.search(rf"(?ms)^  {re.escape(name)}:\n.*?(?=^  [\w-]+:\n|\Z)", source)
    if match is None:
        raise AssertionError(f"missing {name} CI job")
    return match.group(0)


class ResolveChangeRoutingTest(unittest.TestCase):
    def test_network_paths_require_device_evidence(self) -> None:
        for path in (
            "native/rust/network", "external/android-libraries", "gradle/library-sources.json",
            "native/rust/crates/android/ripdpi-tunnel-android/src/lib.rs",
            "core/service/src/main/kotlin/com/poyka/ripdpi/service/runtime/vpn/Start.kt",
            "core/data/src/main/kotlin/com/poyka/ripdpi/data/rules/RuleDao.kt",
            "app/src/main/kotlin/com/poyka/ripdpi/ui/screens/settings/routes/RoutesScreen.kt",
            "app/src/androidTest/kotlin/com/poyka/ripdpi/e2e/NetworkPathE2ETest.kt",
        ):
            with self.subTest(path=path):
                self.assertEqual("true", routing_outputs([path, "docs/testing.md"])["run_network_e2e"])
        self.assertEqual("false", routing_outputs(["docs/testing.md"])["run_network_e2e"])
        self.assertEqual("true", routing_outputs([])["run_network_e2e"])

    def test_docs_and_readmes_use_fast_route(self) -> None:
        self.assertTrue(
            is_documentation_only(
                ["docs/contributor/build-performance.md", "README-ru.md"]
            )
        )
        self.assertEqual(
            ROUTE_DOCUMENTATION,
            classify_change_paths(
                ["docs/contributor/build-performance.md", "README-ru.md"]
            ),
        )

    def test_any_executable_or_ci_path_uses_full_route(self) -> None:
        self.assertFalse(
            is_documentation_only(["docs/guide.md", ".github/workflows/ci.yml"])
        )

    def test_empty_change_set_uses_full_route(self) -> None:
        self.assertFalse(is_documentation_only([]))
        self.assertEqual(ROUTE_FULL, classify_change_paths([]))

    def test_known_single_domain_changes_use_their_targeted_route(self) -> None:
        cases = {
            ROUTE_ANDROID: [
                "app/src/main/kotlin/com/poyka/ripdpi/MainActivity.kt",
                "core/service/src/main/kotlin/com/poyka/ripdpi/services/VpnService.kt",
                "test-lab/scripts/android-device-session.py",
                "scripts/tests/test_android_device_session.py",
            ],
            ROUTE_RUST_NATIVE: ["native/rust/network/crates/foundation/ripdpi-packets/src/lib.rs"],
            ROUTE_RELEASE_BUILD_LOGIC: ["build-logic/convention/build.gradle.kts"],
            ROUTE_FIXTURES: [
                "contract-fixtures/phase16_lab_matrix.json",
                "test-lab/chaos/netem/clear.sh",
                "scripts/tests/test_netem_transaction.py",
            ],
            ROUTE_WORKFLOW: [".github/workflows/codeql.yml"],
        }
        for expected, paths in cases.items():
            with self.subTest(route=expected):
                self.assertEqual(expected, classify_change_paths(paths))

    def test_release_workflows_are_release_build_logic_not_workflow_only(self) -> None:
        for path in (
            ".github/workflows/release.yml",
            "scripts/ci/resolve_change_routing.py",
        ):
            with self.subTest(path=path):
                self.assertEqual(
                    ROUTE_RELEASE_BUILD_LOGIC, classify_change_paths([path])
                )

    def test_fixture_workflows_use_fixture_contract_route(self) -> None:
        for path in (
            ".github/workflows/fleet-fixtures.yml",
            ".github/workflows/phase16-matrix.yml",
        ):
            with self.subTest(path=path):
                self.assertEqual(ROUTE_FIXTURES, classify_change_paths([path]))
                outputs = routing_outputs([path])
                self.assertEqual("false", outputs["run_full_ci"])
                self.assertEqual("true", outputs["run_fixtures_ci"])

    def test_unclassified_workflows_fail_closed_to_full_ci(self) -> None:
        for path in (
            ".github/workflows/fuzz-nightly.yml",
            ".github/dependabot.yml",
            ".github/labeler.yml",
        ):
            with self.subTest(path=path):
                outputs = routing_outputs([path])
                self.assertEqual("true", outputs["run_full_ci"])
                self.assertEqual("false", outputs["run_fixtures_ci"])

    def test_unowned_fixture_and_golden_trees_fail_closed_to_full_ci(self) -> None:
        for path in (
            "contract-fixtures/tunnel_config_fields.json",
            "native/rust/network/contract-fixtures/hysteria2/v2/handshake.bin",
            "native/rust/network/contract-fixtures/vless/v1.260206.0/mux/yamux/frame.bin",
            "core/diagnostics/src/test/resources/golden/report.json",
            "native/rust/crates/dpi/ripdpi-desync/tests/goldens/packet.bin",
            "app/src/androidTest/assets/fixtures/device.json",
        ):
            with self.subTest(path=path):
                outputs = routing_outputs([path])
                self.assertEqual("true", outputs["run_full_ci"])
                self.assertEqual("false", outputs["run_fixtures_ci"])

    def test_android_build_contract_and_proto_changes_use_full_ci_route(self) -> None:
        for path in (
            ".gitmodules",
            "external/android-libraries",
            "native/rust/network",
            "native/rust/.cargo/config.toml",
            "core/engine-native/build.gradle.kts",
            "app/build.gradle.kts",
            "app/src/main/AndroidManifest.xml",
            "external/android-libraries/core/data/model/src/main/proto/app_settings.proto",
        ):
            with self.subTest(path=path):
                self.assertEqual(
                    ROUTE_RELEASE_BUILD_LOGIC, classify_change_paths([path])
                )

    def test_unknown_mixed_and_unsafe_paths_fail_closed_to_full_ci(self) -> None:
        cases = (
            ["scripts/ci/unclassified_new_check.py"],
            ["app/src/main/AndroidManifest.xml", "native/rust/Cargo.toml"],
            ["docs/guide.md", "scripts/ci/unclassified_new_check.py"],
            ["../outside-repository-file"],
            ["/tmp/outside-repository-file"],
        )
        for paths in cases:
            with self.subTest(paths=paths):
                self.assertEqual(ROUTE_FULL, classify_change_paths(paths))

    def test_docs_do_not_widen_a_code_route(self) -> None:
        cases = {
            ROUTE_ANDROID: [
                "app/src/main/kotlin/com/poyka/ripdpi/MainActivity.kt",
                "docs/tasks/issues/example.md",
                "docs/specs/example.md",
            ],
            ROUTE_RUST_NATIVE: [
                "native/rust/network/crates/foundation/ripdpi-packets/src/lib.rs",
                "README.md",
            ],
            ROUTE_RELEASE_BUILD_LOGIC: [
                "docs/contributor/build-performance.md",
                ".github/workflows/ci.yml",
            ],
            ROUTE_DOCUMENTATION: [
                "docs/specs/example.md",
                "docs/guide.md",
            ],
        }
        for expected, paths in cases.items():
            with self.subTest(route=expected):
                self.assertEqual(expected, classify_change_paths(paths))

    def test_output_switches_preserve_full_ci_for_release_and_unknown_routes(
        self,
    ) -> None:
        for paths in (
            ["build.gradle.kts"],
            ["scripts/ci/unclassified_new_check.py"],
        ):
            with self.subTest(paths=paths):
                self.assertEqual("true", routing_outputs(paths)["run_full_ci"])

    def test_workflow_and_fixture_routes_skip_full_ci_for_dedicated_gates(self) -> None:
        cases = (
            (".github/workflows/codeql.yml", "run_workflow_ci"),
            ("contract-fixtures/phase16_lab_matrix.json", "run_fixtures_ci"),
        )
        for path, gate in cases:
            with self.subTest(path=path):
                outputs = routing_outputs([path])
                self.assertEqual("false", outputs["run_full_ci"])
                self.assertEqual("true", outputs[gate])

    def test_semantic_structure_runs_on_network_pins_and_scope_changes(self) -> None:
        self.assertEqual("true", routing_outputs([])["run_semantic_structure"])
        for path in ("native/rust/network", "config/static/semantic-enforced-scopes.txt"):
            with self.subTest(path=path):
                outputs = routing_outputs([path, "docs/testing.md"])
                self.assertEqual("true", outputs["run_semantic_structure"])
        for path in ("README.md", "native/rust/Cargo.toml", "native/rust/network-notes"):
            with self.subTest(path=path):
                self.assertEqual("false", routing_outputs([path])["run_semantic_structure"])

    def test_targeted_switches_are_exclusive(self) -> None:
        outputs = routing_outputs(["native/rust/Cargo.toml"])
        self.assertEqual("true", outputs["run_rust_native_ci"])
        self.assertEqual("false", outputs["run_full_ci"])
        self.assertEqual("false", outputs["run_android_ci"])

        android = routing_outputs(
            ["app/src/main/kotlin/com/poyka/ripdpi/MainActivity.kt"]
        )
        self.assertEqual("false", android["run_full_ci"])
        self.assertEqual("true", android["run_android_ci"])
        self.assertEqual("false", android["run_rust_native_ci"])

    def test_coverage_switches_follow_source_ownership(self) -> None:
        cases = {
            "app/src/main/kotlin/com/poyka/ripdpi/MainActivity.kt": ("true", "false"),
            "native/rust/network/crates/foundation/ripdpi-packets/src/lib.rs": ("false", "true"),
            "build-logic/convention/build.gradle.kts": ("true", "true"),
            "scripts/ci/unclassified_new_check.py": ("true", "true"),
            "contract-fixtures/tunnel_config_fields.json": ("true", "true"),
        }
        for path, expected in cases.items():
            with self.subTest(path=path):
                outputs = routing_outputs([path])
                self.assertEqual(expected[0], outputs["run_kotlin_coverage"])
                self.assertEqual(expected[1], outputs["run_rust_coverage"])

    def test_pr_labels_trigger_opt_in_heavy_lanes(self) -> None:
        source = CI_WORKFLOW.read_text(encoding="utf-8")
        self.assertIn("types: [opened, synchronize, reopened, labeled]", source)

    def test_manual_dispatch_stays_within_github_input_limit(self) -> None:
        source = CI_WORKFLOW.read_text(encoding="utf-8")
        dispatch = re.search(
            r"(?ms)^  workflow_dispatch:\n    inputs:\n(.*?)(?=^  schedule:)", source
        )
        self.assertIsNotNone(dispatch)
        assert dispatch is not None
        input_names = re.findall(r"(?m)^      ([a-z0-9_]+):$", dispatch.group(1))

        self.assertLessEqual(len(input_names), 10)
        self.assertIn("specialized_lanes", input_names)
        for lane in (
            "criterion_baseline",
            "phase0_baseline",
            "android_journeys",
            "android_relay_smoke",
        ):
            self.assertIn(
                f"contains(github.event.inputs.specialized_lanes, '{lane}')",
                source,
            )

    def test_workflow_collects_push_paths_and_wires_targeted_gates(self) -> None:
        source = CI_WORKFLOW.read_text(encoding="utf-8")
        self.assertIn("PUSH_BEFORE_SHA: ${{ github.event.before }}", source)
        self.assertIn(
            'merge_base="$(git merge-base "$PR_BASE_SHA" "$PR_HEAD_SHA")"', source
        )
        self.assertIn('git diff --name-only "$merge_base" "$PR_HEAD_SHA"', source)
        self.assertIn(
            'git diff --name-only "$PUSH_BEFORE_SHA" "$PUSH_HEAD_SHA"', source
        )
        self.assertIn("workflow-only-contracts:", source)
        self.assertIn("task-contracts:", source)
        self.assertIn("python3 scripts/ci/check_backlog.py", source)
        self.assertIn(
            'python3 scripts/ci/check_spec_impact.py --range "$base..HEAD"', source
        )
        self.assertIn("fixture-contracts:", source)
        self.assertIn("actionlint .github/workflows/*.yml", source)
        self.assertIn("pinact run --fix=false --no-api", source)
        self.assertIn("scripts.tests.test_release_p1_contracts", source)
        self.assertIn("scripts.tests.test_android_device_session", source)
        self.assertIn("scripts.tests.test_netem_transaction", source)
        self.assertIn(
            "scripts.tests.test_release_p1_contracts",
            ci_job_source("release-gates"),
        )
        self.assertIn(
            "run_android_ci: ${{ steps.resolve.outputs.run_android_ci }}", source
        )
        self.assertIn(
            "run_rust_native_ci: ${{ steps.resolve.outputs.run_rust_native_ci }}",
            source,
        )
        self.assertIn(
            "run_kotlin_coverage: ${{ steps.resolve.outputs.run_kotlin_coverage }}",
            source,
        )
        self.assertIn(
            "run_rust_coverage: ${{ steps.resolve.outputs.run_rust_coverage }}", source
        )

    def test_ci_required_aggregates_every_check_before_cache_maintenance(self) -> None:
        source = CI_WORKFLOW.read_text(encoding="utf-8")
        aggregate = ci_job_source("ci-required")
        all_jobs = set(
            re.findall(r"(?m)^  ([\w-]+):\n", source.split("\njobs:\n", 1)[1])
        )
        aggregate_needs = set(re.findall(r"(?m)^      - ([\w-]+)$", aggregate))

        maintenance = ci_job_source("cache-headroom")
        self.assertIn("needs: ci-required", maintenance)
        self.assertIn("!cancelled() && needs.ci-required.result == 'success' &&", maintenance)
        self.assertIn("github.event_name == 'push' && github.ref == 'refs/heads/main'", maintenance)
        self.assertIn("actions: write", maintenance)
        self.assertEqual(1, source.count("actions: write"))
        self.assertEqual(all_jobs - {"ci-required", "cache-headroom"}, aggregate_needs)
        self.assertIn("if: always()", aggregate)
        self.assertIn('allowed_results = {"success", "skipped"}', aggregate)
        self.assertIn("Accepted routed/skipped jobs", aggregate)
        self.assertIn("required_success", aggregate)
        self.assertIn("RUN_FULL_CI", aggregate)
        self.assertIn('required_success.add("runtime-api-snapshot")', aggregate)
        self.assertIn("RUN_KOTLIN_COVERAGE", aggregate)
        self.assertIn("RUN_RUST_COVERAGE", aggregate)
        self.assertIn("RUN_NIGHTLY_COVERAGE", aggregate)
        self.assertIn(
            'elif event_name != "schedule" and (run_full_ci or run_android_ci or run_rust_native_ci):',
            aggregate,
        )

    def test_relay_config_contract_job_runs_the_live_boundary_gate(self) -> None:
        job = ci_job_source("relay-config-contract")
        reference = ci_job_source("owned-stack-tls-fingerprint")
        condition = r"(?ms)^    if: >-\n(.*?)(?=^    needs:)"
        self.assertEqual(re.search(condition, reference)[1], re.search(condition, job)[1])
        for setting in (
            "needs: [change-routing, ci-preflight]",
            "runs-on: ubuntu-24.04",
            "timeout-minutes: 30",
            'java-version: "21"',
            'rust-targets: ""',
            'setup-android-ndk: "false"',
            'rust-cache-save: "false"',
            'gradle-cache-read-only: "true"',
        ):
            self.assertIn(setting, job)
        self.assertRegex(
            job,
            r"(?m)^        run: python3 scripts/tests/run-relay-config-contract\.py$",
        )
        self.assertIn("if: always()", job)
        for artifact in (
            "external/android-libraries/core/engine/build/reports/relay-native-wire.json",
            "external/android-libraries/core/engine/build/test-results/testExtendedDebugUnitTest/",
            "external/android-libraries/core/engine/build/reports/tests/testExtendedDebugUnitTest/",
        ):
            self.assertIn(artifact, job)
        self.assertNotIn("secrets.", job)

    def test_relay_config_contract_is_required_on_each_owning_route(self) -> None:
        aggregate = ci_job_source("ci-required")
        needs = {
            job: {"result": "success"}
            for job in re.findall(r"(?m)^      - ([\w-]+)$", aggregate)
        }
        self.assertIn("relay-config-contract", needs)
        script = textwrap.dedent(aggregate.split("python3 - <<'PY'\n", 1)[1])
        script = script.rsplit("\nPY", 1)[0]
        env = {name: "false" for name in re.findall(r"RUN_[A-Z_]+", aggregate)}
        for event, route, flag in (
            ("pull_request", "full", "RUN_FULL_CI"),
            ("push", "android", "RUN_ANDROID_CI"),
            ("workflow_dispatch", "rust-native", "RUN_RUST_NATIVE_CI"),
            ("schedule", "full", "RUN_FULL_CI"),
            ("pull_request", "documentation", None),
            ("pull_request", "workflow", None),
        ):
            results_to_check = (
                ("success", "failure", "skipped", "cancelled", "missing")
                if event != "schedule" and flag is not None else ("skipped",)
            )
            for result in results_to_check:
                with self.subTest(event=event, route=route, result=result):
                    results = dict(needs)
                    if result == "missing":
                        del results["relay-config-contract"]
                    else:
                        results["relay-config-contract"] = {"result": result}
                    route_env = {flag: "true"} if flag is not None else {}
                    completed = subprocess.run(
                        [sys.executable, "-c", script],
                        env={
                            **env, **route_env, "ROUTE": route, "EVENT_NAME": event,
                            "NEEDS_JSON": json.dumps(results),
                        },
                        capture_output=True,
                        text=True,
                        check=False,
                    )
                    expected = 0 if result == "success" or event == "schedule" or flag is None else 1
                    self.assertEqual(expected, completed.returncode, completed.stdout + completed.stderr)
                    if expected != 0:
                        self.assertIn("relay-config-contract", completed.stdout)

    def test_targeted_routes_drive_owned_and_cross_toolchain_jobs(self) -> None:
        android_job = ci_job_source("build-android-debug")
        self.assertIn("run_android_ci == 'true'", android_job)
        self.assertNotIn("run_rust_native_ci == 'true'", android_job)

        rust_job = ci_job_source("rust-workspace-tests")
        self.assertIn("run_rust_native_ci == 'true'", rust_job)
        self.assertNotIn("run_android_ci == 'true'", rust_job)

        cross_job = ci_job_source("release-verification")
        self.assertIn("run_android_ci == 'true'", cross_job)
        self.assertIn("run_rust_native_ci == 'true'", cross_job)

        pt_job = ci_job_source("pluggable-transport-assets")
        trusted_main = "github.event_name == 'push' && github.ref == 'refs/heads/main'"
        self.assertIn(f"rust-cache-save: ${{{{ {trusted_main} }}}}", pt_job)
        self.assertIn("gradle-cache-read-only: ${{ github.event_name != 'push'", pt_job)

    def test_full_android_jobs_run_past_skipped_routing_ancestors(self) -> None:
        for job in (
            "build-android-debug",
            "release-verification",
            "android-instrumented-tests",
        ):
            with self.subTest(job=job):
                source = ci_job_source(job)
                self.assertRegex(
                    source,
                    r"(?ms)^    if: >-\n      !cancelled\(\) &&",
                )

    def test_gradle_lint_runs_independently_but_remains_required(self) -> None:
        self.assertNotIn("gradle-static-analysis", ci_job_source("ci-preflight"))
        self.assertIn("needs: change-routing\n", ci_job_source("gradle-static-analysis"))
        aggregate = ci_job_source("ci-required")
        needs = {
            job: {"result": "success"}
            for job in re.findall(r"(?m)^      - ([\w-]+)$", aggregate)
        }
        self.assertIn("gradle-static-analysis", needs)
        script = textwrap.dedent(aggregate.split("python3 - <<'PY'\n", 1)[1])
        script = script.rsplit("\nPY", 1)[0]
        env = {name: "false" for name in re.findall(r"RUN_[A-Z_]+", aggregate)}
        env["EVENT_NAME"] = "pull_request"
        for route, flag in (("full", "RUN_FULL_CI"), ("android", "RUN_ANDROID_CI")):
            for result in ("success", "failure", "skipped", "cancelled", "missing"):
                with self.subTest(route=route, lint_result=result):
                    results = dict(needs)
                    if result == "missing":
                        del results["gradle-static-analysis"]
                    else:
                        results["gradle-static-analysis"] = {"result": result}
                    completed = subprocess.run(
                        [sys.executable, "-c", script],
                        env={
                            **env,
                            "ROUTE": route,
                            flag: "true",
                            "NEEDS_JSON": json.dumps(results),
                        },
                        capture_output=True,
                        text=True,
                        check=False,
                    )
                    self.assertEqual(
                        0 if result == "success" else 1,
                        completed.returncode,
                        completed.stdout + completed.stderr,
                    )
                    if result != "success":
                        self.assertIn("gradle-static-analysis", completed.stdout)

    def test_preflight_barrier_blocks_compile_heavy_roots(self) -> None:
        preflight = ci_job_source("ci-preflight")
        self.assertIn("if: always()", preflight)
        for required_gate in (
            "change-routing",
            "docs-only-gate",
            "workflow-only-contracts",
            "fixture-contracts",
            "android-e2e-result-contracts",
            "design-md-lint",
            "architecture-health",
            "release-gates",
            "cargo-deny",
        ):
            self.assertIn(f"      - {required_gate}\n", preflight)
        self.assertIn("python3 scripts/ci/check_ci_preflight.py", preflight)

        for job in (
            "build-android-tests",
            "verify-roborazzi",
            "owned-stack-tls-fingerprint",
            "relay-config-contract",
            "native-bloat",
            "rust-miri",
            "rust-lint",
            "rust-cross-check",
            "rust-ios-network-check",
            "rust-ios-check",
            "rust-workspace-tests",
            "rust-fuzz-smoke",
            "runtime-api-snapshot",
            "relay-interoperability",
            "cli-packet-smoke",
            "kotlin-coverage",
            "kotlin-edition-tests",
            "rust-coverage",
            "rust-criterion-bench",
            "rust-loom",
            "rust-native-soak",
            "rust-native-load",
            "nightly-kotlin-coverage",
            "nightly-rust-coverage",
            "linux-tun-e2e",
            "so-bindtodevice-e2e",
            "linux-tun-soak",
        ):
            with self.subTest(job=job):
                source = ci_job_source(job)
                self.assertRegex(source, r"needs: \[change-routing, ci-preflight[],]")
                self.assertIn("needs.ci-preflight.result == 'success' &&", source)
                self.assertRegex(
                    source,
                    r"(?ms)^    if: >-\n      !cancelled\(\) &&",
                )

        for job in (
            "rust-native-packaging",
            "rust-native-x86_64",
            "pluggable-transport-assets",
            "xray-native",
        ):
            with self.subTest(job=job):
                source = ci_job_source(job)
                self.assertIn("    needs: change-routing\n", source)
                self.assertIn("needs.change-routing.result == 'success' &&", source)
                self.assertIn(f"          job: {job}\n", source)
                for step in re.split(r"(?m)^      - ", source)[1:]:
                    if "./gradlew" in step or "setup-android-rust" in step or "build-xray" in step:
                        self.assertIn("steps.reuse.outputs.hit != 'true'", step)

        aggregate = ci_job_source("ci-required")
        self.assertIn("      - ci-preflight\n", aggregate)
        self.assertIn('"ci-preflight",', aggregate)
        self.assertIn('required_success.add("kotlin-coverage")', aggregate)
        self.assertIn('required_success.add("kotlin-edition-tests")', aggregate)
        self.assertIn('required_success.add("rust-coverage")', aggregate)
        self.assertIn('"nightly-kotlin-coverage", "nightly-rust-coverage"', aggregate)


class RustLintGateTest(unittest.TestCase):
    def test_lint_runs_for_every_route_on_which_ci_runs_rust_lint(self) -> None:
        self.assertTrue(lint_needed(["native/rust/crates/host/demo/src/lib.rs"]))
        self.assertTrue(lint_needed(["scripts/ci/check_ffi_headers.py"]))
        self.assertTrue(lint_needed(["app/src/main/kotlin/A.kt", "native/rust/Cargo.toml"]))
        self.assertTrue(lint_needed([]))
        self.assertFalse(lint_needed(["app/src/main/kotlin/A.kt"]))
        self.assertFalse(lint_needed(["docs/README.md"]))

    def test_changed_paths_cover_commits_edits_and_new_files_since_origin_main(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            def git(*args: str) -> None:
                subprocess.run(["git", *args], cwd=root, check=True, capture_output=True)

            git("init", "-q")
            git("config", "user.email", "gate@example.invalid")
            git("config", "user.name", "gate")
            (root / ".gitignore").write_text("build/\n")
            for name in ("committed.rs", "edited.rs", "same.rs"):
                (root / name).write_text("fn a() {}\n")
            git("add", ".")
            git("commit", "-q", "-m", "base")
            without_base = changed_paths(root)
            git("update-ref", "refs/remotes/origin/main", "HEAD")
            (root / "committed.rs").write_text("fn b() {}\n")
            git("commit", "-q", "-am", "change")
            (root / "edited.rs").write_text("fn c() {}\n")
            (root / "new.rs").write_text("fn d() {}\n")
            (root / "build").mkdir()
            (root / "build" / "out.rs").write_text("fn e() {}\n")

            paths = changed_paths(root)

        self.assertEqual(without_base, [])
        self.assertEqual(sorted(paths), ["committed.rs", "edited.rs", "new.rs"])

    def test_lint_script_takes_the_toolchain_from_the_repository_pin(self) -> None:
        pin = tomllib.loads((ROOT / "native/rust/rust-toolchain.toml").read_text(encoding="utf-8"))["toolchain"]["channel"]
        with tempfile.TemporaryDirectory() as tmp:
            cargo = Path(tmp) / "cargo"
            cargo.write_text('#!/bin/sh\necho "toolchain=$RUSTUP_TOOLCHAIN" >&2\nexit 1\n')
            cargo.chmod(0o755)
            env = {k: v for k, v in os.environ.items() if k != "RUSTUP_TOOLCHAIN"}
            env["PATH"] = f"{tmp}{os.pathsep}{env['PATH']}"
            run = subprocess.run(
                ["bash", str(ROOT / "scripts/ci/run-rust-lint.sh")], env=env, capture_output=True, text=True
            )

        self.assertEqual(run.returncode, 1)
        self.assertIn(f"toolchain={pin}\n", run.stderr)


if __name__ == "__main__":
    unittest.main()
