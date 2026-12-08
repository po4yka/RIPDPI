#!/usr/bin/env python3

from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_native_architecture_contracts as sut


class DependencyDirectionTests(unittest.TestCase):
    def test_compliant_dependency_direction_edges_pass(self) -> None:
        graph = {
            "ripdpi-diagnostics-contracts": {"ripdpi-proxy-config"},
            "ripdpi-proxy-runtime": {
                "ripdpi-geo",
                "ripdpi-io-uring",
                "ripdpi-proxy-runtime-adapter",
                "ripdpi-runtime-api",
            },
            "ripdpi-runtime-api": {"ripdpi-failure-classifier", "ripdpi-proxy-config"},
        }

        violations = sut.dependency_direction_violations(graph, self._manifest_paths(graph))

        self.assertEqual(violations, [])

    def test_entrypoint_and_android_direction_edges_fail(self) -> None:
        graph = {
            "ripdpi-android-proxy-adapter": {"ripdpi-android"},
            "ripdpi-runtime-services": {"ripdpi-android", "ripdpi-android-proxy-adapter", "ripdpi-proxy-runtime"},
        }

        violations = sut.dependency_direction_violations(graph, self._manifest_paths(graph))
        messages = [violation.message for violation in violations]

        self.assertTrue(any("entrypoint crates are dependency graph leaves" in message for message in messages))
        self.assertTrue(any("Android adapter/support crates must not leak" in message for message in messages))
        self.assertTrue(any("not the JNI root" in message for message in messages))
        self.assertTrue(any("runtime crates must not point upward" in message for message in messages))

    def test_runtime_monitor_and_diagnostics_direction_edges_fail(self) -> None:
        graph = {
            "ripdpi-diagnostics-contracts": {"ripdpi-diagnostics-http"},
            "ripdpi-diagnostics-http": {"ripdpi-monitor-engine"},
            "ripdpi-monitor-engine": {"ripdpi-diagnostics-dns", "ripdpi-proxy-runtime"},
            "ripdpi-proxy-runtime": {"ripdpi-runtime-services"},
            "ripdpi-runtime-api": {"ripdpi-runtime-services"},
        }

        violations = sut.dependency_direction_violations(graph, self._manifest_paths(graph))
        messages = [violation.message for violation in violations]

        self.assertTrue(any("diagnostics boundary crates" in message for message in messages))
        self.assertTrue(any("diagnostics crates must not point upward" in message for message in messages))
        self.assertTrue(any("monitor engine must depend through monitor adapters" in message for message in messages))
        self.assertTrue(any("proxy runtime must depend through its adapter" in message for message in messages))
        self.assertTrue(any("runtime boundary crates may expose ports" in message for message in messages))

    @staticmethod
    def _manifest_paths(graph: dict[str, set[str]]) -> dict[str, Path]:
        return {
            crate: Path(f"native/rust/crates/{crate}/Cargo.toml")
            for crate in graph
        }


GROUP_TABLE = """
[workspace.metadata.ripdpi.group-dependencies]
foundation = []
dns = ["foundation"]
diagnostics = ["foundation", "dns"]
dev = ["foundation", "dns", "diagnostics"]
"""


class GroupEdgeTests(unittest.TestCase):
    def test_allowed_edges_pass(self) -> None:
        violations = self._violations(
            {
                "foundation/base": "",
                "dns/resolver": '[dependencies]\nbase = { workspace = true }\ncache = { workspace = true }\n',
                "dns/cache": "",
                "diagnostics/probe": '[dependencies]\nresolver = { workspace = true }\n[dev-dependencies]\nfixture = { workspace = true }\n',
                "dev/fixture": '[dependencies]\nprobe = { workspace = true }\n',
            }
        )

        self.assertEqual(violations, [])

    def test_forbidden_edge_fails_in_every_dependency_form(self) -> None:
        forms = {
            "plain": '[dependencies]\nprobe = { workspace = true }\n',
            "optional": '[dependencies]\nprobe = { workspace = true, optional = true }\n',
            "target-specific": "[target.'cfg(target_os = \"android\")'.dependencies]\nprobe = { workspace = true }\n",
            "build": '[build-dependencies]\nprobe = { workspace = true }\n',
            "target-specific build": "[target.'cfg(unix)'.build-dependencies]\nprobe = { workspace = true }\n",
            "path": '[dependencies]\nprobe = { path = "../../diagnostics/probe" }\n',
            "renamed": '[dependencies]\nalias = { path = "../../diagnostics/probe", package = "probe" }\n',
            "renamed in the workspace table": '[dependencies]\nprobe-alias = { workspace = true }\n',
        }
        for form, dependencies in forms.items():
            with self.subTest(form=form):
                violations = self._violations({"dns/resolver": dependencies, "diagnostics/probe": ""})

                self.assertEqual(
                    [(violation.path, violation.message) for violation in violations],
                    [
                        (
                            "native/rust/crates/dns/resolver/Cargo.toml",
                            "resolver (group `dns`) must not depend on probe (group `diagnostics`): "
                            "`dns` can depend only on: foundation",
                        )
                    ],
                )

    def test_dev_crate_is_a_dev_dependency_only(self) -> None:
        violations = self._violations(
            {
                "diagnostics/probe": '[dependencies]\nfixture = { workspace = true, optional = true }\n',
                "dev/fixture": "",
            }
        )

        self.assertEqual(
            [violation.message for violation in violations],
            [
                "probe (group `diagnostics`) must not depend on fixture (group `dev`): "
                "a `dev` crate can be a dev-dependency only"
            ],
        )

    def test_crate_directory_named_target_is_checked(self) -> None:
        violations = self._violations(
            {"dns/target": '[dependencies]\nprobe = { workspace = true }\n', "diagnostics/probe": ""}
        )

        self.assertEqual(
            [violation.message.split(":")[0] for violation in violations],
            ["target (group `dns`) must not depend on probe (group `diagnostics`)"],
        )

    def test_crate_outside_a_known_group_directory_fails(self) -> None:
        for location in ("flat", "unknown/demo", "dns/nested/demo"):
            with self.subTest(location=location):
                violations = self._violations({location: ""})

                self.assertEqual(len(violations), 1)
                self.assertEqual(violations[0].path, f"native/rust/crates/{location}/Cargo.toml")
                self.assertIn("must be at native/rust/crates/<group>/<crate>", violations[0].message)

    def test_workspace_member_outside_the_crates_directory_fails(self) -> None:
        violations = self._violations({"dns/resolver": ""}, members=["crates/dns/resolver", "vendor/paste", "tools/extra"])

        self.assertEqual(len(violations), 1)
        self.assertIn("workspace member `tools/extra` must be at", violations[0].message)

    def test_table_row_cannot_hold_dev_or_an_unknown_group(self) -> None:
        table = GROUP_TABLE.replace('dns = ["foundation"]', 'dns = ["foundation", "dev", "typo"]')

        violations = self._violations({"dns/resolver": ""}, table=table)

        self.assertEqual(
            [violation.message.split(":")[0] for violation in violations],
            [
                "group-dependencies row `dns` must not hold `dev`",
                "group-dependencies row `dns` must not hold `typo`",
            ],
        )

    def test_repository_table_keeps_the_edges_that_replaced_name_rules(self) -> None:
        table = sut.read_toml(sut.REPO_ROOT / sut.WORKSPACE_MANIFEST)["workspace"]["metadata"]["ripdpi"][
            "group-dependencies"
        ]
        forbidden = {
            "runtime": {"protocols", "relay", "helpers", "wireguard", "tunnel", "diagnostics", "android"},
            "platform": {"runtime", "relay", "wireguard", "tunnel", "diagnostics", "android"},
            "diagnostics": {"protocols", "android"},
        }

        network = {"foundation", "dns", "protocols", "wireguard", "relay"}

        for group, groups in forbidden.items():
            self.assertEqual(groups & set(table[group]), set(), group)
        for group in network:
            self.assertLessEqual(set(table[group]), network, group)
        self.assertEqual([group for group, row in table.items() if "dev" in row and group != "dev"], [])

    def _violations(
        self,
        crates: dict[str, str],
        members: list[str] | None = None,
        table: str = GROUP_TABLE,
    ) -> list[sut.Violation]:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            names = {location: location.rsplit("/", 1)[-1] for location in crates}
            member_list = members if members is not None else [f"crates/{location}" for location in crates]
            workspace_dependencies = "".join(
                f'{name} = {{ path = "crates/{location}" }}\n' for location, name in names.items()
            )
            if "probe" in names.values():
                workspace_dependencies += 'probe-alias = { path = "crates/diagnostics/probe", package = "probe" }\n'
            manifest = root / sut.WORKSPACE_MANIFEST
            manifest.parent.mkdir(parents=True)
            manifest.write_text(
                f"[workspace]\nmembers = {member_list!r}\n\n[workspace.dependencies]\n{workspace_dependencies}{table}",
                encoding="utf-8",
            )
            for location, dependencies in crates.items():
                path = root / sut.CRATES_ROOT / location / "Cargo.toml"
                path.parent.mkdir(parents=True)
                path.write_text(
                    f'[package]\nname = "{names[location]}"\nversion = "0.1.0"\n\n{dependencies}',
                    encoding="utf-8",
                )
            workspace = sut.read_toml(manifest)["workspace"]
            graph, _, manifest_paths = sut.production_dependency_graph(root, workspace["dependencies"])
            return sut.group_edge_violations(
                graph,
                manifest_paths,
                workspace["metadata"]["ripdpi"]["group-dependencies"],
                workspace["members"],
            )


class JniContainmentTests(unittest.TestCase):
    def test_only_the_android_group_can_pull_jni(self) -> None:
        dependencies = {"bridge": {"jni"}, "resolver": {"renamed-jni", "ndk-sys"}, "probe": {"android-support"}}
        manifest_paths = {
            "bridge": Path("native/rust/crates/android/bridge/Cargo.toml"),
            "resolver": Path("native/rust/crates/dns/resolver/Cargo.toml"),
            "probe": Path("native/rust/crates/diagnostics/probe/Cargo.toml"),
        }

        violations = sut.jni_containment_violations(dependencies, manifest_paths)

        self.assertEqual(
            [(violation.path, violation.message.split(":")[0]) for violation in violations],
            [
                ("native/rust/crates/diagnostics/probe/Cargo.toml", "probe must not depend on `android-support`"),
                ("native/rust/crates/dns/resolver/Cargo.toml", "resolver must not depend on `ndk-sys`"),
            ],
        )

    def test_renamed_jni_dependency_counts_under_its_package_name(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            manifest = Path(temp_dir) / "Cargo.toml"
            manifest.write_text(
                '[package]\nname = "resolver"\n\n[dependencies]\nbridge = { version = "1", package = "jni" }\n',
                encoding="utf-8",
            )

            self.assertEqual(sut.manifest_production_dependencies(manifest, {}), {"jni"})


class AdapterContractTests(unittest.TestCase):
    def test_compliant_adapter_file_passes(self) -> None:
        source = """
mod lifecycle;

use jni::JNIEnv;

pub(crate) fn proxy_start_entry(mut env: JNIEnv) {}
"""
        violations = sut.adapter_contract_violations(Path("native/rust/crates/android/ripdpi-android/src/proxy.rs"), source)
        self.assertEqual(violations, [])

    def test_helper_function_in_adapter_fails(self) -> None:
        source = """
pub(crate) fn proxy_start_entry() {}
fn helper() {}
"""
        violations = sut.adapter_contract_violations(Path("native/rust/crates/android/ripdpi-android/src/proxy.rs"), source)
        self.assertEqual(len(violations), 1)
        self.assertIn("non-entry function `helper`", violations[0].message)

    def test_static_in_adapter_fails(self) -> None:
        source = """
pub(crate) static SESSIONS: usize = 1;
pub(crate) fn diagnostics_create_entry() {}
"""
        violations = sut.adapter_contract_violations(
            Path("native/rust/crates/android/ripdpi-android/src/diagnostics.rs"),
            source,
        )
        self.assertEqual(len(violations), 1)
        self.assertIn("forbidden top-level static item", violations[0].message)


class ConfigOwnershipTests(unittest.TestCase):
    def test_model_with_parse_function_fails(self) -> None:
        source = """
pub fn parse_something() {}
"""
        violations = sut.config_ownership_violations(Path("native/rust/crates/dpi/ripdpi-config/src/model.rs"), source)
        self.assertEqual(len(violations), 1)
        self.assertIn("parse-owned function `parse_something`", violations[0].message)

    def test_startup_env_outside_parse_fails(self) -> None:
        source = """
pub struct StartupEnv;

impl StartupEnv {}
"""
        violations = sut.config_ownership_violations(Path("native/rust/crates/dpi/ripdpi-config/src/model.rs"), source)
        self.assertEqual(len(violations), 1)
        self.assertIn("`StartupEnv` must live under", violations[0].message)

    def test_parse_owned_symbols_under_parse_pass(self) -> None:
        source = """
pub struct StartupEnv;

impl StartupEnv {}

pub fn parse_cli() {}
pub fn normalize_quic_fake_host() {}
pub fn data_from_str() {}
"""
        violations = sut.config_ownership_violations(
            Path("native/rust/crates/dpi/ripdpi-config/src/parse/startup_env.rs"),
            source,
        )
        self.assertEqual(violations, [])


class RuntimeDecisionPortsTests(unittest.TestCase):
    def test_explicit_port_exports_pass(self) -> None:
        source = """
pub use ripdpi_runtime_adaptive::{AdaptiveContextPort, AdaptiveFeedbackPort, AdaptiveHintPort};
pub use ripdpi_runtime_policy::{
    ConnectionRoute, DirectPathLearningObserver, DirectPathLearningPort, PolicyPort,
};
"""
        violations = sut.runtime_decision_ports_violations(sut.RUNTIME_DECISION_PORTS_PATH, source)
        self.assertEqual(violations, [])

    def test_broad_module_shortcuts_fail(self) -> None:
        source = """
pub mod adaptive {
    pub use ripdpi_runtime_adaptive::strategy_context;
}
pub mod policy {
    pub use ripdpi_runtime_policy::runtime_policy::*;
}
"""
        violations = sut.runtime_decision_ports_violations(sut.RUNTIME_DECISION_PORTS_PATH, source)
        messages = [violation.message for violation in violations]
        self.assertTrue(any("broad module `adaptive`" in message for message in messages))
        self.assertTrue(any("broad module `policy`" in message for message in messages))

    def test_engine_state_exports_fail(self) -> None:
        source = """
pub use ripdpi_runtime_policy::{DirectPathLearningState, RuntimePolicy};
"""
        violations = sut.runtime_decision_ports_violations(sut.RUNTIME_DECISION_PORTS_PATH, source)
        messages = [violation.message for violation in violations]
        self.assertTrue(any("runtime policy engine type export" in message for message in messages))
        self.assertTrue(any("direct-path learning state export" in message for message in messages))

    def test_policy_and_adaptive_helper_exports_fail(self) -> None:
        source = """
pub use ripdpi_runtime_adaptive::strategy_context::{
    direct_path_capability_for_route, merge_udp_hints_with_capability, network_scope_key,
};
pub use ripdpi_runtime_policy::{extract_host, route_matches_payload};

pub fn apply_udp_morph_policy_to_hints() {}
"""
        violations = sut.runtime_decision_ports_violations(sut.RUNTIME_DECISION_PORTS_PATH, source)
        messages = [violation.message for violation in violations]
        self.assertTrue(any("policy/adaptive helper export" in message for message in messages))

    def test_concrete_engine_dependencies_fail(self) -> None:
        source = """
[dependencies]
ripdpi-proxy-config = { workspace = true }
ripdpi-runtime-adaptive = { workspace = true }
ripdpi-runtime-policy = { workspace = true }
"""
        violations = sut.runtime_decision_ports_dependency_violations(sut.RUNTIME_DECISION_PORTS_CARGO_PATH, source)
        messages = [violation.message for violation in violations]
        self.assertEqual(len(violations), 2)
        self.assertTrue(any("ripdpi-runtime-adaptive" in message for message in messages))
        self.assertTrue(any("ripdpi-runtime-policy" in message for message in messages))


class DiagnosticsLaneContractTests(unittest.TestCase):
    def test_explicit_diagnostics_adapter_exports_pass(self) -> None:
        source = """
pub(crate) mod dns {
    pub use ripdpi_diagnostics_dns::dns::{resolve_via_udp_with_raw, resolve_via_encrypted_dns};
}
"""
        violations = sut.diagnostics_lane_adapter_violations(
            Path("native/rust/crates/diagnostics/ripdpi-diagnostics-runner/src/connectivity/adapters.rs"),
            source,
        )
        self.assertEqual(violations, [])

    def test_broad_diagnostics_adapter_exports_fail(self) -> None:
        source = """
pub(crate) mod dns {
    pub use ripdpi_diagnostics_dns::dns::*;
}
use crate::connectivity::adapters::dns::*;
"""
        violations = sut.diagnostics_lane_adapter_violations(
            Path("native/rust/crates/diagnostics/ripdpi-diagnostics-runner/src/connectivity/adapters.rs"),
            source,
        )
        messages = [violation.message for violation in violations]
        self.assertTrue(any("explicit symbols" in message for message in messages))
        self.assertTrue(any("broad lane adapter globs" in message for message in messages))

    def test_monitor_engine_concrete_lane_dependency_fails(self) -> None:
        source = """
[dependencies]
ripdpi-diagnostics-contracts = { workspace = true }
ripdpi-diagnostics-dns = { workspace = true }
"""
        violations = sut.monitor_engine_dependency_violations(sut.MONITOR_ENGINE_CARGO_PATH, source)
        self.assertEqual(len(violations), 1)
        self.assertIn("ripdpi-diagnostics-dns", violations[0].message)


class RepoCollectionTests(unittest.TestCase):
    def test_collect_violations_reads_repo_layout(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            repo_root = Path(temp_dir)
            self._write(
                repo_root / "native/rust/Cargo.toml",
                '[workspace]\nmembers = ["crates/*/*"]\n\n'
                '[workspace.metadata.ripdpi.group-dependencies]\n'
                'runtime = ["dpi"]\ndiagnostics = ["dpi"]\ndpi = []\n',
            )
            self._write(
                repo_root / "native/rust/crates/dpi/ripdpi-proxy-config/Cargo.toml",
                self._manifest("ripdpi-proxy-config", set()),
            )
            self._write(
                repo_root / "native/rust/crates/android/ripdpi-android-proxy-adapter/src/lib.rs",
                "pub(crate) fn proxy_start_entry() {}\n",
            )
            self._write(
                repo_root / "native/rust/crates/android/ripdpi-android-diagnostics-adapter/src/lib.rs",
                "pub(crate) fn diagnostics_create_entry() {}\n",
            )
            self._write(
                repo_root / "native/rust/crates/android/ripdpi-tunnel-android/src/session.rs",
                "pub(crate) fn tunnel_start_entry() {}\n",
            )
            self._write(
                repo_root / "native/rust/crates/dpi/ripdpi-config/src/model.rs",
                "pub fn model_helper() {}\n",
            )
            self._write(
                repo_root / "native/rust/crates/dpi/ripdpi-config/src/parse/startup_env.rs",
                "pub struct StartupEnv;\nimpl StartupEnv {}\n",
            )
            self._write(
                repo_root / "native/rust/crates/runtime/ripdpi-runtime-decision-ports/src/lib.rs",
                "pub use ripdpi_runtime_policy::{ConnectionRoute, PolicyPort};\n",
            )
            self._write(
                repo_root / "native/rust/crates/runtime/ripdpi-runtime-decision-ports/Cargo.toml",
                self._manifest("ripdpi-runtime-decision-ports", {"ripdpi-proxy-config"}),
            )
            self._write(
                repo_root / "native/rust/crates/diagnostics/ripdpi-diagnostics-runner/src/connectivity/adapters.rs",
                "pub(crate) mod dns { pub use ripdpi_diagnostics_dns::dns::resolve_via_udp_with_raw; }\n",
            )
            self._write(
                repo_root / "native/rust/crates/diagnostics/ripdpi-diagnostics-runner/src/strategy/adapters.rs",
                "pub(crate) mod dns { pub use ripdpi_diagnostics_dns::dns::resolve_via_encrypted_dns; }\n",
            )
            self._write(
                repo_root / "native/rust/crates/diagnostics/ripdpi-monitor-engine/Cargo.toml",
                self._manifest("ripdpi-monitor-engine", {"ripdpi-diagnostics-contracts"}),
            )
            self._write(repo_root / "native/rust/rust-toolchain.toml", '[toolchain]\nchannel = "1.100.0"\n')
            self._write(repo_root / "native/rust/clippy.toml", 'msrv = "1.100.0"\n')

            violations = sut.collect_violations(repo_root)
            self.assertEqual(violations, [])

            self._write(
                repo_root / "native/rust/crates/dpi/ripdpi-proxy-config/Cargo.toml",
                self._manifest("ripdpi-proxy-config", {"jni", "ripdpi-monitor-engine"}),
            )

            self.assertEqual(
                [violation.message.split(":")[0] for violation in sut.collect_violations(repo_root)],
                [
                    "ripdpi-proxy-config (group `dpi`) must not depend on ripdpi-monitor-engine (group `diagnostics`)",
                    "ripdpi-proxy-config must not depend on `jni`",
                ],
            )

    @staticmethod
    def _write(path: Path, text: str) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    @staticmethod
    def _manifest(crate: str, dependencies: set[str]) -> str:
        dependency_lines = "\n".join(
            f'{dependency} = {{ workspace = true }}'
            for dependency in sorted(dependencies)
        )
        return f"""
[package]
name = "{crate}"
version = "0.1.0"

[dependencies]
{dependency_lines}
"""


class ToolchainAndProtectTests(unittest.TestCase):
    TOOLCHAIN = '[toolchain]\nchannel = "1.100.0"\n'

    def test_msrv_matching_the_channel_passes(self) -> None:
        self.assertEqual(sut.toolchain_msrv_violations(self.TOOLCHAIN, 'msrv = "1.100.0"\n'), [])

    def test_msrv_behind_the_channel_fails(self) -> None:
        violations = sut.toolchain_msrv_violations(self.TOOLCHAIN, 'msrv = "1.98.0"\n')
        self.assertEqual(len(violations), 1)
        self.assertIn("1.98.0", violations[0].message)

    def test_missing_msrv_fails(self) -> None:
        self.assertEqual(len(sut.toolchain_msrv_violations(self.TOOLCHAIN, "")), 1)

    def test_protect_from_vpn_reference_fails(self) -> None:
        source = 'extern "C" { fn protectFromVpn(fd: i32) -> i32; }'
        violations = sut.protect_from_vpn_violations(Path("x/src/lib.rs"), source)
        self.assertEqual([v.path for v in violations], ["x/src/lib.rs"])

    def test_supported_protect_paths_pass(self) -> None:
        self.assertEqual(sut.protect_from_vpn_violations(Path("a.kt"), "vpnService.protect(fd)"), [])


if __name__ == "__main__":
    unittest.main()
