from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import textwrap
import tomllib
import unittest
from pathlib import Path

from scripts.ci.resolve_change_routing import routing_outputs


ROOT = Path(__file__).resolve().parents[2]
CI_WORKFLOW = ROOT / ".github/workflows/ci.yml"


def job_source(name: str) -> str:
    source = CI_WORKFLOW.read_text(encoding="utf-8")
    match = re.search(rf"(?ms)^  {re.escape(name)}:\n.*?(?=^  [\w-]+:\n|\Z)", source)
    if match is None:
        raise AssertionError(f"missing {name} CI job")
    return match.group(0)


class NativeDependencyGraphTest(unittest.TestCase):
    def test_only_the_runtime_aar_packages_native_code(self) -> None:
        builds = {
            path.parent.relative_to(ROOT).as_posix(): path.read_text(encoding="utf-8")
            for path in [ROOT / "app/build.gradle.kts", *(ROOT / "core").glob("**/build.gradle.kts"),
                         *(ROOT / "external/android-libraries/core").glob("**/build.gradle.kts")]
        }
        owners = {name for name, build in builds.items() if 'id("ripdpi.android.rust-native")' in build}
        self.assertEqual(owners, {"core/engine-native"})
        consumers = {
            (name, configuration)
            for name, build in builds.items()
            for configuration in re.findall(r'(\w+)\(project\(":core:engine-native"\)\)', build)
        }
        self.assertEqual(consumers, {("external/android-libraries/core/engine", "runtimeOnly")})

    def test_artifact_consumers_require_successful_producers(self) -> None:
        for name in ("xray-linked-unit-tests", "build-android-debug", "release-verification",
                     "android-instrumentation-apks", "android-instrumented-tests",
                     "android-macrobenchmark", "android-network-e2e"):
            source = job_source(name)
            dependencies = re.search(r"needs: \[([^\]]+)\]", source)[1].split(", ")
            condition = source.split("    runs-on:", 1)[0]
            for dependency in dependencies:
                if dependency != "change-routing":
                    self.assertIn(f"needs.{dependency}.result == 'success'", condition, name)

    def test_rust_test_lanes_keep_one_owner_for_unit_tests(self) -> None:
        scripts = ROOT / "scripts/ci"
        workspace = (scripts / "run-rust-workspace-tests.sh").read_text()
        self.assertEqual(3, workspace.count("cargo nextest run --locked"))
        self.assertIn("--run-ignored ignored-only", workspace)
        self.assertIn("test(startup_latency_smoke)", workspace)
        self.assertIn("not (package(=ripdpi-tunnel-core) and test(turmoil_))", workspace)
        self.assertIn("not (package(=ripdpi-dns-resolver) and test(turmoil_))", workspace)
        turmoil = (scripts / "run-rust-turmoil-tests.sh").read_text()
        self.assertEqual(2, turmoil.count("-p ripdpi-dns-resolver"))
        self.assertEqual(5, turmoil.count('--manifest-path "$network_manifest"'))
        self.assertNotIn("-p ripdpi-tunnel-core -p ripdpi-dns-resolver", turmoil)
        self.assertIn("binary(=tun_e2e) or test(turmoil_)", turmoil)
        self.assertIn("--lib turmoil_", turmoil)
        self.assertIn("--test tun_e2e", turmoil)
        for name in ("run-rust-relay-interoperability.sh", "run-rust-network-e2e.sh"):
            source = (scripts / name).read_text()
            self.assertNotIn("-p local-network-fixture", source)
            self.assertEqual(2, source.count("-p ripdpi-proxy-runtime --test network_e2e"))
            self.assertNotIn("-p ripdpi-relay-core", source)
            self.assertNotIn("-p ripdpi-masque", source)
        relay = (scripts / "run-rust-relay-interoperability.sh").read_text()
        self.assertIn("--run-ignored ignored-only", relay)
        self.assertIn("-- --ignored --nocapture", relay)
        network_tests = (ROOT / "native/rust/network/crates/runtime/ripdpi-proxy-runtime/tests/network_e2e.rs").read_text()
        self.assertEqual(6, network_tests.count('#[ignore = "run by the relay interoperability lane"]'))
        self.assertNotIn("nested_proxy_e2e_enabled", network_tests)
        combined = (scripts / "run-rust-native-checks.sh").read_text()
        self.assertIn('bash "$repo_root/scripts/ci/run-rust-workspace-tests.sh"', combined)
        self.assertIn('bash "$repo_root/scripts/ci/run-rust-turmoil-tests.sh"', combined)
        self.assertNotIn("-p local-network-fixture", combined)

    def test_workspace_shards_split_one_archive_without_rebuilding(self) -> None:
        script = ROOT / "scripts/ci/run-rust-workspace-tests.sh"
        with tempfile.TemporaryDirectory() as tmp:
            log = Path(tmp) / "cargo.log"
            fake_cargo = Path(tmp) / "cargo"
            fake_cargo.write_text('#!/bin/sh\nprintf "%s\\037" "$@" >> "$CARGO_LOG"\necho >> "$CARGO_LOG"\n')
            fake_cargo.chmod(0o755)
            env = {
                **os.environ,
                "PATH": f"{tmp}{os.pathsep}{os.environ['PATH']}",
                "CARGO_LOG": str(log),
                "BUILD_GATE_DISABLED": "1",
                "CI": "true",
            }

            def calls(*args: str) -> list[list[str]]:
                log.write_text("")
                subprocess.run(["bash", str(script), *args], env=env, check=True, capture_output=True)
                return [line.rstrip("\x1f").split("\x1f") for line in log.read_text().splitlines()]

            archive = calls("archive", "a.tar.zst")
            self.assertEqual([["nextest", "archive", "--locked"]] * 2, [call[:3] for call in archive])
            self.assertIn("--workspace", archive[0])
            self.assertEqual(
                [str(ROOT / "native/rust/Cargo.toml"), str(ROOT / "native/rust/network/Cargo.toml")],
                [call[call.index("--manifest-path") + 1] for call in archive],
            )
            self.assertEqual(
                ["a.tar.zst", "a-network.tar.zst"], [call[call.index("--archive-file") + 1] for call in archive]
            )

            first, second = calls("shard", "a.tar.zst", "1/2"), calls("shard", "a.tar.zst", "2/2")
        extract_to = str(ROOT / "native/rust")
        slices = [first[0], second[0]]
        for partition, call in zip(("slice:1/2", "slice:2/2"), slices):
            with self.subTest(partition=partition):
                self.assertEqual(["nextest", "run", "--archive-file", "a.tar.zst"], call[:4])
                self.assertEqual(extract_to, call[call.index("--extract-to") + 1])
                self.assertEqual(partition, call[call.index("--partition") + 1])
                self.assertNotIn("-E", call)
                self.assertNotIn("--locked", call)
        # The ignored startup smoke test runs once, in the first slice only.
        self.assertEqual(3, len(first))
        self.assertEqual(2, len(second))
        for call in (first[1], second[1]):
            self.assertEqual(["nextest", "run", "--archive-file", "a-network.tar.zst"], call[:4])
            self.assertEqual(str(ROOT / "native/rust/network"), call[call.index("--workspace-remap") + 1])
            self.assertEqual(extract_to, call[call.index("--extract-to") + 1])
            self.assertIn("not binary(network_e2e)", call[call.index("-E") + 1])
        self.assertEqual(first[1][first[1].index("-E") + 1], second[1][second[1].index("-E") + 1])
        self.assertEqual("a-network.tar.zst", first[2][first[2].index("--archive-file") + 1])
        self.assertEqual(str(ROOT / "native/rust/network"), first[2][first[2].index("--workspace-remap") + 1])
        self.assertIn("--run-ignored", first[2])
        self.assertNotIn("--partition", first[2])

    def test_jni_symbol_guard_builds_only_the_consumed_abi(self) -> None:
        source = (ROOT / ".github/workflows/jni-symbol-diff.yml").read_text()
        self.assertIn("rust-targets: aarch64-linux-android", source)
        self.assertIn(
            ":core:engine-native:buildRustNativeLibs -Pripdpi.nativeAbisOverride=arm64-v8a", source
        )

    def test_android_setup_selects_the_declared_minor_platform(self) -> None:
        source = (ROOT / ".github/actions/setup-android-rust/action.yml").read_text()
        step = source.split("    - name: Read native toolchain policy\n", 1)[1].split("    # Cache", 1)[0]
        script = textwrap.dedent(step.split("      run: |\n", 1)[1])
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            output = root / "output"
            for minor, expected in (("1", "37.1"), ("0", "37"), (None, "37")):
                with self.subTest(minor=minor):
                    properties = "ripdpi.compileSdk=37\nripdpi.nativeNdkVersion=29\nripdpi.nativeCmakeVersion=3\n"
                    if minor is not None:
                        properties += f"ripdpi.compileSdkMinor={minor}\n"
                    (root / "gradle.properties").write_text(properties)
                    output.write_text("")
                    result = subprocess.run(
                        ["/bin/bash", "-e", "-o", "pipefail", "-c", script],
                        cwd=root, env={**os.environ, "GITHUB_OUTPUT": str(output)},
                        capture_output=True, text=True, timeout=10,
                    )
                    self.assertEqual(0, result.returncode, result.stderr)
                    values = dict(line.split("=", 1) for line in output.read_text().splitlines())
                    self.assertEqual(expected, values["compile-sdk"])

    def test_android_setup_publishes_platform_tools_for_later_steps(self) -> None:
        source = (ROOT / ".github/actions/setup-android-rust/action.yml").read_text()
        step = source.split("    - name: Install Android SDK baseline via android CLI\n", 1)[1].split("    - uses:", 1)[0]
        script = textwrap.dedent(step.split("      run: |\n", 1)[1])
        script = script.replace("${{ steps.native-toolchain.outputs.compile-sdk }}", "37")
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            scripts = root / "scripts/ci"
            scripts.mkdir(parents=True)
            (scripts / "android-sdk-install.sh").write_text("exit 0\n")
            shutil.copyfile(ROOT / "scripts/ci/android-emulator-helpers.sh", scripts / "android-emulator-helpers.sh")
            sdk = root / "SDK with spaces"
            (sdk / "emulator").mkdir(parents=True)
            (sdk / "emulator/emulator").write_text("#!/bin/sh\nexit 0\n")
            (sdk / "emulator/emulator").chmod(0o755)
            (sdk / "platform-tools").mkdir()
            adb = sdk / "platform-tools/adb"
            published = root / "github-path"
            env = {**os.environ, "PATH": "/bin", "ANDROID_SDK_ROOT": str(sdk),
                   "ANDROID_HOME": str(sdk), "GITHUB_PATH": str(published)}
            for present in (True, False):
                with self.subTest(adb_present=present):
                    published.write_text("")
                    if present:
                        adb.write_text("#!/bin/sh\necho fixture-adb\n")
                        adb.chmod(0o755)
                    else:
                        adb.unlink()
                    result = subprocess.run(["/bin/bash", "-e", "-o", "pipefail", "-c", script],
                                            cwd=root, env=env, capture_output=True, text=True, timeout=10)
                    if not present:
                        self.assertNotEqual(0, result.returncode)
                        continue
                    self.assertEqual(0, result.returncode, result.stderr)
                    consumer_env = {**env, "PATH": ":".join(published.read_text().splitlines()) + ":/bin"}
                    consumer = subprocess.run(["/bin/bash", "-c", "adb"], env=consumer_env,
                                              capture_output=True, text=True, timeout=10)
                    self.assertEqual(0, consumer.returncode, consumer.stderr)
                    self.assertEqual("fixture-adb\n", consumer.stdout)

    def test_instrumentation_consumers_use_one_verified_apk_bundle(self) -> None:
        source = job_source("android-instrumented-tests")
        self.assertNotIn("./gradlew", source)
        self.assertIn('setup-java: "false"', source)
        self.assertIn('setup-gradle: "false"', source)
        self.assertIn("needs: [change-routing, android-instrumentation-apks]", source)
        self.assertIn("needs.android-instrumentation-apks.result == 'success'", source)
        self.assertIn("name: android-instrumentation-apks", source)
        self.assertEqual(5, source.count("prebuilt_android_instrumentation.py run"))
        self.assertIn("--variant consumerDebug", source)
        self.assertEqual(5, source.count('--sha "$GITHUB_SHA"'))
        journeys = job_source("android-ui-journeys")
        self.assertNotIn("./gradlew", journeys)
        self.assertIn("needs: [change-routing, android-instrumentation-apks]", journeys)
        self.assertEqual(1, journeys.count('--sha "$GITHUB_SHA"'))
        self.assertIn(
            "include: ${{ fromJSON(needs.change-routing.outputs.instrumented_devices) }}",
            source,
        )
        routing = job_source("change-routing")
        for api, pull_request in ((27, "true"), (33, "false"), (35, "true"), (36, "false"), (37, "true")):
            self.assertRegex(
                routing,
                rf'"api": {api}, "system-image": "[\w]+", "pull_request": {pull_request}\}}',
            )
        self.assertRegex(routing, r'"lane": "provider", "api": 35, "system-image": "google_apis", "pull_request": true\}')
        producer = job_source("android-instrumentation-apks")
        self.assertNotIn("matrix:", producer)
        self.assertEqual(1, producer.count(":app:stageCiInstrumentationApks"))
        self.assertIn("-Pripdpi.enableAbiSplits=false", producer)
        self.assertIn("prebuilt_android_instrumentation.py seal", producer)
        required = job_source("ci-required")
        self.assertIn("      - android-instrumentation-apks\n", required)
        self.assertIn('"android-instrumentation-apks",', required)

    def baseline_guard(self) -> str:
        source = job_source("gradle-static-analysis")
        guard = re.search(
            r"(?ms)^      - name: Fail if baseline files modified\n.*?^        run: \|\n"
            r"((?:^          [^\n]*\n|^\n)+)", source,
        )
        self.assertIsNotNone(guard)
        return textwrap.dedent(guard[1])

    @staticmethod
    def run_git(directory: Path, *args: str) -> str:
        return subprocess.run(
            ["git", "-c", "user.name=CI Test", "-c", "user.email=ci@example.invalid",
             "-c", "commit.gpgsign=false", *args],
            cwd=directory, check=True, capture_output=True, text=True, timeout=10,
        ).stdout.strip()

    def merge_pull_request(self, directory: Path, base: str) -> None:
        merge = self.run_git(directory, "commit-tree", "HEAD^{tree}", "-p", base, "-p", "HEAD", "-m", "Merge")
        self.run_git(directory, "reset", "--hard", merge)

    def run_baseline_guard(self, directory: Path) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            ["bash", "-e", "-o", "pipefail", "-c", self.baseline_guard()],
            cwd=directory, capture_output=True, text=True, timeout=20,
        )

    def test_baseline_guard_allows_only_registered_inventories_and_benchmark_code(self) -> None:
        inventories = sorted(ROOT.glob("native/rust/crates/android/*/jni-symbols.baseline"))
        self.assertEqual(5, len(inventories))
        cases = [(str(path.relative_to(ROOT)), 0) for path in inventories]
        benchmark_source = (
            "baselineprofile/src/benchmark/kotlin/com/poyka/ripdpi/performance/"
            "ComposeStylesBenchmark.kt"
        )
        cases.extend((path, 0) for path in (
            "baselineprofile/build.gradle.kts", benchmark_source,
        ))
        cases.extend((path, 1) for path in (
            "app/detekt-baseline.xml", "app/lint-baseline.xml",
            "config/file-loc-baseline.json", "config/architecture-health-baseline.json",
            "native/rust/crates/android/unknown/jni-symbols.baseline",
            "native/rust/crates/android/ripdpi-relay-android/jni-symbols.baseline.backup",
            "other/native/rust/crates/android/ripdpi-relay-android/jni-symbols.baseline",
            "baselineprofile/baseline.json", "baselineprofile/lint-baseline.xml",
            "baselineprofile/src/benchmark/performance.baseline",
            "baselineprofile/build.gradle.kts.backup", f"{benchmark_source}.backup",
            f"other/{benchmark_source}",
        ))
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            self.run_git(directory, "init", "-b", "base")
            self.run_git(directory, "commit", "--allow-empty", "-m", "Seed")
            for path, expected in cases:
                with self.subTest(path=path):
                    base = self.run_git(directory, "rev-parse", "HEAD")
                    target = directory / path
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_text("Changed inventory or baseline\n")
                    self.run_git(directory, "add", path)
                    self.run_git(directory, "commit", "-m", "Exercise baseline policy")
                    self.merge_pull_request(directory, base)
                    result = self.run_baseline_guard(directory)
                    self.assertEqual(expected, result.returncode, result.stdout + result.stderr)
            self.run_git(directory, "commit", "--allow-empty", "-m", "Not a merge")
            self.assertNotEqual(0, self.run_baseline_guard(directory).returncode, "A non-merge HEAD must fail closed")

    def test_baseline_guard_ignores_baselines_that_only_the_base_changed(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            baseline = directory / "detekt-baseline.xml"
            self.run_git(directory, "init", "-b", "main")
            baseline.write_text("old\n")
            self.run_git(directory, "add", ".")
            self.run_git(directory, "commit", "-m", "Seed")
            self.run_git(directory, "switch", "-c", "pull")
            (directory / "code.txt").write_text("change\n")
            self.run_git(directory, "add", ".")
            self.run_git(directory, "commit", "-m", "Pull request")
            self.run_git(directory, "switch", "main")
            baseline.write_text("new\n")
            self.run_git(directory, "commit", "-am", "Base moves")
            self.run_git(directory, "merge", "--no-ff", "-m", "Merge", "pull")
            result = self.run_baseline_guard(directory)
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_baseline_guard_rejects_a_baseline_renamed_away(self) -> None:
        for path in ("config/comments/comment-ratchet-baseline.json", "detekt-baseline.xml"):
            with self.subTest(path), tempfile.TemporaryDirectory() as temporary:
                directory = Path(temporary)
                (directory / path).parent.mkdir(parents=True, exist_ok=True)
                (directory / path).write_text("content\n")
                self.run_git(directory, "init", "-b", "main")
                self.run_git(directory, "add", ".")
                self.run_git(directory, "commit", "-m", "Seed")
                base = self.run_git(directory, "rev-parse", "HEAD")
                self.run_git(directory, "mv", path, "renamed.txt")
                self.run_git(directory, "commit", "-m", "Pull request")
                self.merge_pull_request(directory, base)
                self.assertNotEqual(0, self.run_baseline_guard(directory).returncode)

    def test_baseline_guard_accepts_only_a_lowered_comment_baseline(self) -> None:
        ratchet = "config/comments/comment-ratchet-baseline.json"
        cases = (
            ("lowered", {"a.py": 5}, {"a.py": 4}, None, 0),
            ("removed entry", {"a.py": 5}, {}, None, 0),
            ("raised", {"a.py": 5}, {"a.py": 6}, None, 1),
            ("new entry", {"a.py": 5}, {"a.py": 5, "b.py": 1}, None, 1),
            ("lower total hides a raise", {"a.py": 5, "b.py": 1}, {"a.py": 1, "b.py": 2}, None, 1),
            ("not a number", {"a.py": 5}, {"a.py": float("nan")}, None, 1),
            ("negative", {"a.py": 5}, {"a.py": -5}, None, 1),
            ("deleted", {"a.py": 5}, None, None, 1),
            ("empty", {"a.py": 5}, "", None, 1),
            ("missing at the base", None, {"a.py": 5}, None, 1),
            ("lowered with another baseline", {"a.py": 5}, {"a.py": 4}, "app/lint-baseline.xml", 1),
        )
        for name, old, new, extra, expected in cases:
            with self.subTest(name), tempfile.TemporaryDirectory() as temporary:
                directory = Path(temporary)
                target = directory / ratchet

                def write(files: dict[str, float] | str | None) -> None:
                    if files is None:
                        target.unlink(missing_ok=True)
                    elif isinstance(files, str):
                        target.write_text(files)
                    else:
                        target.write_text(json.dumps({"total": sum(files.values()), "files": files}))

                target.parent.mkdir(parents=True)
                (directory / "scripts/ci").mkdir(parents=True)
                for script in ("check_comment_ratchet.py", "_common.py", "library_sources.py"):
                    shutil.copy(ROOT / "scripts/ci" / script, directory / "scripts/ci" / script)
                self.run_git(directory, "init", "-b", "main")
                write(old)
                self.run_git(directory, "add", ".")
                self.run_git(directory, "commit", "-m", "Seed")
                base = self.run_git(directory, "rev-parse", "HEAD")
                target.parent.mkdir(parents=True, exist_ok=True)
                write(new)
                if extra:
                    (directory / extra).parent.mkdir(parents=True)
                    (directory / extra).write_text("changed\n")
                self.run_git(directory, "add", "-A")
                self.run_git(directory, "commit", "-m", "Pull request")
                self.merge_pull_request(directory, base)
                result = self.run_baseline_guard(directory)
                self.assertEqual(expected, min(result.returncode, 1), result.stdout + result.stderr)

    def test_jni_inventories_are_checked_before_required_native_upload(self) -> None:
        source = job_source("rust-native-packaging")
        start = source.index("      - name: Check packaged JNI export inventories\n")
        end = source.index("      - name: Upload native artifacts", start)
        step = source[start:end]
        self.assertNotIn("if:", step)
        self.assertNotIn("continue-on-error", step)
        self.assertIn("bash .github/scripts/check-jni-symbols.sh", step)
        self.assertIn("$RUNNER_TEMP/native-shard/jniLibs-${{ matrix.abi.name }}", step)
        for library, crate in (
            ("ripdpi", "ripdpi-android"), ("ripdpi-tunnel", "ripdpi-tunnel-android"),
            ("ripdpi-relay", "ripdpi-relay-android"), ("ripdpi-warp", "ripdpi-warp-android"),
            ("ripdpi-amneziawg", "ripdpi-amneziawg-android"),
        ):
            self.assertIn(f"{library} {crate}\n", step)
            outputs = routing_outputs([f"native/rust/crates/android/{crate}/jni-symbols.baseline"])
            self.assertEqual("true", outputs["run_rust_native_ci"])
        required = job_source("ci-required")
        self.assertIn("      - rust-native-packaging\n", required)
        self.assertIn('"rust-native-packaging",', required)

    def test_xray_bootstrap_preserves_installed_tool_pins(self) -> None:
        action = (ROOT / ".github/actions/build-xray/action.yml").read_text()
        bootstrap = re.search(
            r"(?ms)^    - name: Install pinned Go mobile toolchain\n.*?^      run: \|\n"
            r"((?:^        [^\n]*\n|^\n)+)", action,
        )
        self.assertIsNotNone(bootstrap)
        versions = tomllib.loads((ROOT / "gradle/libs.versions.toml").read_text())["versions"]
        with tempfile.TemporaryDirectory(prefix="xray bootstrap ") as temporary:
            directory = Path(temporary)
            tools = directory / "tools"
            tools.mkdir()
            for name in ("bash", "sed", "python3"):
                executable = shutil.which(name)
                self.assertIsNotNone(executable, name)
                (tools / name).symlink_to(executable)
            # Executable bootstrap fixture: upstream init installs gobind@latest.
            # Actual Go/Android compilation is covered by the native producer.
            fake_go = tools / "go"
            fake_go.write_text(f"#!{sys.executable}\n" + textwrap.dedent('''\
                import os
                from pathlib import Path
                import sys

                if len(sys.argv) != 3 or sys.argv[1] != "install":
                    sys.exit(90)
                package, version = sys.argv[2].rsplit("@", 1)
                name = {
                    "golang.org/x/mobile/cmd/gomobile": "gomobile",
                    "golang.org/x/mobile/cmd/gobind": "gobind",
                    "github.com/google/go-licenses/v2": "go-licenses",
                }.get(package)
                if name is None:
                    sys.exit(91)
                destination = Path(os.environ["GOBIN"])
                destination.mkdir(parents=True, exist_ok=True)
                (destination / (name + ".version")).write_text(version)
                executable = destination / name
                executable.write_text(
                    "#!/usr/bin/env bash\\nset -euo pipefail\\n"
                    'test "$1" = init\\n'
                    "go install golang.org/x/mobile/cmd/gobind@latest\\n"
                )
                executable.chmod(0o755)
                '''))
            fake_go.chmod(0o755)
            environment = dict(os.environ, PATH=str(tools),
                               RUNNER_TEMP=str(directory), ANDROID_SDK_ROOT=str(directory / "sdk"),
                               GITHUB_PATH=str(directory / "github-path"),
                               GITHUB_ENV=str(directory / "github-env"),
                               GOTOOLCHAIN="go1.27.2", GOSUMDB="sum.golang.org",
                               GOPROXY="https://proxy.golang.org,direct")
            result = subprocess.run(["bash", "--noprofile", "--norc", "-c", textwrap.dedent(bootstrap[1])],
                                    cwd=ROOT, env=environment, capture_output=True, text=True, timeout=30)
            self.assertEqual(0, result.returncode, result.stderr)
            for tool, version_key in (("gomobile", "gomobile"), ("gobind", "gomobile"), ("go-licenses", "go-licenses")):
                installed_version = (directory / "xray-go-bin" / (tool + ".version")).read_text()
                self.assertEqual("v" + versions[version_key], installed_version, tool)
            self.assertEqual(f"{directory / 'xray-go-bin'}\n", (directory / "github-path").read_text())

    def test_xray_sources_and_recipe_trigger_full_ci(self) -> None:
        for path in ("native/xray/patches/libxray-managed-runtime.patch",
                     "scripts/native/build-libxray.sh", ".github/actions/build-xray/action.yml"):
            with self.subTest(path=path):
                outputs = routing_outputs([path])
                self.assertEqual("true", outputs["run_full_ci"])

    def test_xray_producer_and_linked_lane_are_required(self) -> None:
        producer = job_source("xray-native")
        self.assertIn("uses: ./.github/actions/build-xray", producer)
        self.assertIn("name: xray-native", producer)
        linked = job_source("xray-linked-unit-tests")
        self.assertIn("xray-native]", linked)
        self.assertIn("native/xray/artifacts", linked)
        self.assertIn(":core:engine:testExtendedDebugUnitTest", linked)
        self.assertIn(":core:service:testStandardDebugUnitTest", linked)
        self.assertIn(":core:service:testExtendedDebugUnitTest", linked)
        required = job_source("ci-required")
        for job in ("xray-native", "xray-linked-unit-tests"):
            self.assertIn(f"      - {job}\n", required)
            self.assertIn(f'"{job}",', required)

    def test_every_apk_consumer_downloads_verified_xray(self) -> None:
        for name in ("build-android-debug", "release-verification", "android-instrumentation-apks",
                     "phase0-baseline", "android-macrobenchmark", "android-network-e2e",
                     "android-journeys", "android-relay-emulator-smoke"):
            with self.subTest(job=name):
                source = job_source(name)
                self.assertIn("xray-native]", source)
                self.assertIn("name: xray-native", source)
                self.assertIn("path: native/xray/artifacts", source)
                self.assertIn("verify-libxray-artifacts.sh --release", source)
        candidate = (ROOT / ".github/workflows/release-candidate.yml").read_text()
        self.assertIn("needs: [pluggable-transport-assets, xray-native]", candidate)
        self.assertIn("uses: ./.github/actions/build-xray", candidate)
        self.assertIn("path: native/xray/artifacts", candidate)
        self.assertIn("verify-libxray-artifacts.sh --release", candidate)

    def test_xray_action_builds_pinned_sources_without_checksum_bypass(self) -> None:
        action = (ROOT / ".github/actions/build-xray/action.yml").read_text()
        self.assertIn('json.load(open("native/xray/patches/manifest.json"))["goVersion"]', action)
        self.assertIn('export GOTOOLCHAIN=', action)
        self.assertIn("GOSUMDB: sum.golang.org", action)
        self.assertIn("gradle/libs.versions.toml", action)
        self.assertIn("ripdpi.nativeNdkVersion", action)
        self.assertIn("bash scripts/native/build-libxray.sh", action)
        self.assertIn("verify-libxray-artifacts.sh --release", action)
        self.assertIn("scripts.tests.test_libxray_artifacts", action)
        self.assertNotIn("GOSUMDB=off", action)

    def test_native_producers_share_registry_but_only_emulator_caches_targets(self) -> None:
        packaging = job_source("rust-native-packaging")
        x86_64 = job_source("rust-native-x86_64")
        for producer in (packaging, x86_64):
            self.assertIn(":core:engine-native:buildRustNativeLibs ", producer)
            self.assertIn(":core:engine-native:buildPlayRustNativeLibs ", producer)
        self.assertEqual(
            ["arm64-v8a", "armeabi-v7a", "x86"],
            re.findall(r"- \{ name: ([\w-]+),", packaging),
        )
        self.assertIn("rust-cache-shared-key: rust-registry", packaging)
        self.assertIn('rust-cache-targets: "false"', packaging)
        self.assertIn('rust-cache-save: "false"', packaging)
        self.assertNotIn("rust-cache-workspaces:", packaging)

        for target_dir in ("rust-native-libs", "rust-play-native-libs"):
            self.assertIn(f"native/rust -> ../../core/engine-native/build/intermediates/{target_dir}", x86_64)
        self.assertNotIn('rust-cache-targets: "false"', x86_64)
        self.assertIn("rust-cache-shared-key: rust-android-x86_64", x86_64)
        self.assertIn(
            "rust-cache-save: ${{ github.ref == 'refs/heads/main' }}",
            x86_64,
        )

        self.assertNotIn(
            "rust-cache-workspaces:",
            job_source("rust-cross-check"),
        )

    def test_instrumented_tests_wait_for_x86_64_and_verified_pt_assets(self) -> None:
        self.assertIn(
            "needs: [change-routing, rust-native-x86_64, pluggable-transport-assets, xray-native]",
            job_source("android-instrumentation-apks"),
        )

    def test_packaging_consumers_wait_for_complete_abi_set(self) -> None:
        expected_needs = (
            "needs: [change-routing, rust-native-packaging, rust-native-x86_64, "
            "pluggable-transport-assets, xray-native]"
        )
        self.assertIn(expected_needs, job_source("build-android-debug"))
        self.assertIn(
            "needs: [change-routing, rust-native-packaging, rust-native-x86_64, "
            "owned-stack-tls-fingerprint, pluggable-transport-assets, xray-native]",
            job_source("release-verification"),
        )

    def test_debug_apks_build_in_independent_distribution_shards(self) -> None:
        source = job_source("build-android-debug")

        for shard_id, task in (
            ("github", ":app:assembleGithubDebug"),
            ("fdroid", ":app:assembleFdroidDebug"),
            ("play", ":app:assemblePlayDebug"),
        ):
            self.assertIn(f"id: {shard_id}, task: '{task}'", source)
        self.assertIn('./gradlew "${{ matrix.shard.task }}"', source)
        self.assertIn(
            "name: native-size-report-debug-${{ matrix.shard.id }}",
            source,
        )
        self.assertIn('setup-rust: "false"', source)
        self.assertNotIn("./gradlew \\\n+            :app:assembleGithubDebug", source)

    def test_pull_requests_skip_store_flavor_apk_shards(self) -> None:
        # A drifted exclude entry matches no shard and silently restores the
        # full matrix, so each entry must equal a declared shard exactly.
        for job, kept in (
            ("build-android-debug", {"github"}),
            ("release-verification", {"github"}),
        ):
            with self.subTest(job=job):
                source = job_source(job)
                shards = [
                    {key: value.strip("'") for key, value in re.findall(r"(\w+): ('[^']*'|[\w-]+)", entry)}
                    for entry in re.findall(r"(?m)^\s+- \{ (id: .+) \}$", source)
                ]
                exclude = re.search(
                    r"(?m)^        exclude: \$\{\{ github\.event_name == 'pull_request' && "
                    r"fromJSON\('(\[.+\])'\) \|\| fromJSON\('\[\]'\) \}\}$",
                    source,
                )
                self.assertIsNotNone(exclude)
                excluded = [entry["shard"] for entry in json.loads(exclude[1])]
                for shard in excluded:
                    self.assertIn(shard, shards)
                self.assertEqual(kept, {shard["id"] for shard in shards if shard not in excluded})

        compile_step = job_source("build-android-tests")
        self.assertIn(":app:compilePlayDebugKotlin", compile_step)
        self.assertIn(":app:compileFdroidDebugKotlin", compile_step)

    def test_packaging_matrix_excludes_x86_64(self) -> None:
        packaging = job_source("rust-native-packaging")
        self.assertNotIn("x86_64-linux-android", packaging)
        self.assertIn("rust-native-x86_64", CI_WORKFLOW.read_text(encoding="utf-8"))

    def test_each_native_shard_merges_all_helper_asset_outputs(self) -> None:
        expected_assets = (
            ("rootHelperAssets", "ripdpi-root-helper"),
            ("naiveProxyAssets", "ripdpi-naiveproxy"),
            ("cloudflareOriginAssets", "ripdpi-cloudflare-origin"),
        )

        for job_name, abi in (
            ("rust-native-packaging", "${{ matrix.abi.name }}"),
            ("rust-native-x86_64", "x86_64"),
        ):
            with self.subTest(job=job_name):
                source = job_source(job_name)
                for output_dir, executable in expected_assets:
                    expected_call = (
                        "stage_asset \\\n"
                        f'            "core/engine-native/build/generated/{output_dir}/bin/{abi}" \\\n'
                        f'            "{executable}" "$assets_dir"'
                    )
                    self.assertIn(expected_call, source)
                self.assertIn('[ ! -f "$source_dir/$executable" ]', source)
                self.assertIn('cp -a "$source_dir/." "$destination_dir/"', source)
                self.assertIn('chmod 0755 "$destination_dir/$executable"', source)
                self.assertIn('[ ! -x "$destination_dir/$executable" ]', source)

    def test_packaging_consumers_read_each_helper_from_merged_assets(self) -> None:
        expected_properties = (
            "ripdpi.prebuiltRootHelperDir",
            "ripdpi.prebuiltNaiveProxyDir",
            "ripdpi.prebuiltCloudflareOriginDir",
        )

        for job_name, assets_dir in (
            ("build-android-debug", "$RUNNER_TEMP/prebuilt/assetsBin"),
            ("release-verification", "$RUNNER_TEMP/prebuilt-release/assetsBin"),
            (
                "android-instrumentation-apks",
                "$RUNNER_TEMP/prebuilt-integration/assetsBin",
            ),
        ):
            with self.subTest(job=job_name):
                source = job_source(job_name)
                for property_name in expected_properties:
                    self.assertIn(f'-P{property_name}="{assets_dir}"', source)

    def test_prebuilt_native_consumers_skip_unused_rust_setup(self) -> None:
        for job_name in ("build-android-debug", "android-instrumented-tests"):
            with self.subTest(job=job_name):
                source = job_source(job_name)
                self.assertIn('setup-rust: "false"', source)
                self.assertIn('setup-android-ndk: "false"', source)

        release = job_source("release-verification")
        self.assertIn('setup-rust: "false"', release)
        self.assertIn("setup-android-ndk: ${{ matrix.shard.id == 'github' }}", release)

    def test_pt_producer_is_source_only_and_consumers_bind_manifest_digest(self) -> None:
        producer = job_source("pluggable-transport-assets")
        self.assertIn(":core:engine-native:buildPluggableTransportAssets", producer)
        self.assertIn("-Pripdpi.pluggableTransportAssetsMode=source", producer)
        self.assertIn("-Pripdpi.pluggableTransportAssetsStrictFailures=true", producer)
        self.assertIn("github.event.schedule == '11 4 * * 4'", producer)
        self.assertIn("github.event.schedule == '27 4 * * 5'", producer)
        self.assertIn("manifest_sha256", producer)
        self.assertIn("name: pluggable-transport-assets", producer)
        self.assertIn("pluggable-transport-assets.tar.gz", producer)

        for job_name in (
            "build-android-debug",
            "release-verification",
            "android-instrumentation-apks",
        ):
            with self.subTest(job=job_name):
                source = job_source(job_name)
                self.assertIn("name: pluggable-transport-assets", source)
                self.assertIn("ripdpi.prebuiltPluggableTransportAssetsDir", source)
                self.assertIn(
                    "ripdpi.prebuiltPluggableTransportAssetsManifestSha256",
                    source,
                )
                self.assertIn(
                    "needs.pluggable-transport-assets.outputs.manifest_sha256",
                    source,
                )
                self.assertIn("Extract verified pluggable transport assets", source)
                self.assertIn("pluggable-transport-assets.tar.gz", source)

    def test_startup_benchmark_reuses_the_x86_64_native_shard(self) -> None:
        producer = job_source("rust-native-x86_64")
        benchmark = job_source("android-macrobenchmark")
        self.assertIn("github.event.schedule == '11 4 * * 4'", producer)
        self.assertIn('setup-rust: "false"', benchmark)
        self.assertIn("name: native-shard-x86_64", benchmark)
        self.assertIn('-Pripdpi.prebuiltJniLibsDir="$RUNNER_TEMP/prebuilt-benchmark/jniLibs"', benchmark)

    def test_network_emulator_reuses_helpers_but_builds_raw_tls_from_source(self) -> None:
        job = job_source("android-network-e2e")
        self.assertIn("name: native-shard-x86_64", job)
        self.assertLess(job.index("native_shard.py verify"), job.index("Provision network E2E emulator"))
        for script in ("run-android-e2e-emulator.sh", "run-android-raw-https-e2e.sh"):
            step = job.split(script, 1)[1].split("\n      - name:", 1)[0]
            if script == "run-android-raw-https-e2e.sh":
                self.assertNotIn("ripdpi.prebuiltJniLibsDir", step)
                self.assertNotIn("ripdpi.skipNativeBuild", step)
            else:
                self.assertIn("-Pripdpi.prebuiltJniLibsDir=", step)
            for artifact in ("RustNotices", "RootHelper", "NaiveProxy", "CloudflareOrigin"):
                self.assertIn(f"-Pripdpi.prebuilt{artifact}Dir=", step, script)

    def test_every_android_asset_consumer_uses_the_pt_producer(self) -> None:
        workflow_consumers = {
            "phase0-baseline": "needs: [change-routing, pluggable-transport-assets, xray-native]",
            "android-macrobenchmark": "needs: [rust-native-x86_64, pluggable-transport-assets, xray-native]",
            "android-network-e2e": "needs: [change-routing, rust-native-x86_64, pluggable-transport-assets, xray-native]",
            "android-journeys": "needs: [change-routing, pluggable-transport-assets, xray-native]",
            "android-relay-emulator-smoke": "needs: [change-routing, pluggable-transport-assets, xray-native]",
        }
        for job_name, expected_needs in workflow_consumers.items():
            with self.subTest(job=job_name):
                source = job_source(job_name)
                self.assertIn(expected_needs, source)
                self.assertIn("Download verified pluggable transport assets", source)
                self.assertIn("Extract verified pluggable transport assets", source)
                self.assertIn(
                    "needs.pluggable-transport-assets.outputs.manifest_sha256",
                    source,
                )


if __name__ == "__main__":
    unittest.main()
