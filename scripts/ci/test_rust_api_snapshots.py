#!/usr/bin/env python3

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import check_rust_api_snapshots as sut


def package(
    name: str,
    manifest_path: Path,
    dependencies: list[dict[str, object]] | None = None,
) -> dict[str, object]:
    return {
        "id": f"path+file:///{name}#0.1.0",
        "name": name,
        "manifest_path": str(manifest_path),
        "dependencies": dependencies or [],
    }


def dependency(name: str, kind: str | None = None) -> dict[str, object]:
    return {"name": name, "kind": kind}


class RustApiSnapshotTests(unittest.TestCase):
    def test_consumer_owns_missing_network_snapshot_and_checks_drift(self) -> None:
        with tempfile.TemporaryDirectory() as tmp, patch.object(sut, "REPO_ROOT", Path(tmp)), patch.object(
            sut, "RUST_ROOT", Path(tmp) / "rust"
        ), patch.object(sut, "cargo_public_api", return_value="pub fn example()\n"):
            folder = sut.RUST_ROOT / "network" / "crates" / "resolver"
            folder.mkdir(parents=True)
            crate = sut.WorkspaceCrate("resolver", folder / "Cargo.toml")
            target = sut.SnapshotTarget(crate, 10, "high indegree")
            self.assertTrue(sut.check_snapshot(target, update=False))
            self.assertFalse(sut.check_snapshot(target, update=True))
            self.assertFalse(sut.check_snapshot(target, update=False))
            snapshot = sut.RUST_ROOT / "api-snapshots" / "resolver.txt"
            snapshot.write_text("old\n", encoding="utf-8")
            self.assertTrue(sut.check_snapshot(target, update=False))
            upstream = folder / "api-snapshot.txt"
            upstream.write_text("pub fn example()\n", encoding="utf-8")
            self.assertEqual(sut.snapshot_path(crate), upstream)
            self.assertFalse(sut.check_snapshot(target, update=False))

    def test_runtime_platform_snapshot_is_checked_only_on_linux(self) -> None:
        target = sut.SnapshotTarget(
            crate=sut.WorkspaceCrate("ripdpi-runtime-platform", Path("crates/runtime/Cargo.toml")),
            indegree=11,
            reason="high indegree",
        )

        self.assertFalse(sut.should_check_snapshot_on_host(target, platform="darwin"))
        self.assertTrue(sut.should_check_snapshot_on_host(target, platform="linux"))

    def test_workspace_crates_from_metadata_keeps_only_crates_root_members(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            crates_root = root / "crates"
            main_crate = package("ripdpi-main", crates_root / "ripdpi-main" / "Cargo.toml")
            tool_crate = package("ripdpi-tool", root / "tools" / "ripdpi-tool" / "Cargo.toml")
            metadata = {
                "workspace_members": [main_crate["id"], tool_crate["id"]],
                "packages": [main_crate, tool_crate],
            }

            crates = sut.workspace_crates_from_metadata(metadata, crates_roots=(crates_root,))

            self.assertEqual(set(crates), {"ripdpi-main"})

    def test_reverse_dependencies_count_internal_production_dependencies_only(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            crates_root = root / "crates"
            shared = package("ripdpi-shared", crates_root / "ripdpi-shared" / "Cargo.toml")
            consumer = package(
                "ripdpi-consumer",
                crates_root / "ripdpi-consumer" / "Cargo.toml",
                dependencies=[dependency("ripdpi-shared"), dependency("ripdpi-test-support", "dev")],
            )
            test_support = package(
                "ripdpi-test-support",
                crates_root / "ripdpi-test-support" / "Cargo.toml",
                dependencies=[dependency("ripdpi-shared", "dev")],
            )
            metadata = {
                "workspace_members": [shared["id"], consumer["id"], test_support["id"]],
                "packages": [shared, consumer, test_support],
            }
            crates = sut.workspace_crates_from_metadata(metadata, crates_roots=(crates_root,))

            reverse_dependencies = sut.internal_production_reverse_dependencies(metadata, crates)

            self.assertEqual(reverse_dependencies["ripdpi-shared"], {"ripdpi-consumer"})
            self.assertEqual(reverse_dependencies["ripdpi-test-support"], set())

    def test_snapshot_targets_include_high_indegree_and_explicit_boundary_crates(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            crates_root = root / "crates"
            shared = package("ripdpi-shared", crates_root / "ripdpi-shared" / "Cargo.toml")
            runtime_api = package("ripdpi-runtime-api", crates_root / "ripdpi-runtime-api" / "Cargo.toml")
            ws_transport_port = package(
                "ripdpi-ws-transport-port",
                crates_root / "ripdpi-ws-transport-port" / "Cargo.toml",
            )
            consumers = [
                package(
                    f"ripdpi-consumer-{index}",
                    crates_root / f"ripdpi-consumer-{index}" / "Cargo.toml",
                    dependencies=[dependency("ripdpi-shared")],
                )
                for index in range(3)
            ]
            metadata = {
                "workspace_members": [
                    shared["id"],
                    runtime_api["id"],
                    ws_transport_port["id"],
                    *[consumer["id"] for consumer in consumers],
                ],
                "packages": [shared, runtime_api, ws_transport_port, *consumers],
            }

            targets = sut.snapshot_targets(
                metadata,
                threshold=3,
                explicit_snapshot_crates=frozenset({"ripdpi-runtime-api", "ripdpi-ws-transport-port"}),
                crates_roots=(crates_root,),
            )

            reasons = {target.crate.name: target.reason for target in targets}
            self.assertEqual(
                set(reasons),
                {"ripdpi-shared", "ripdpi-runtime-api", "ripdpi-ws-transport-port"},
            )
            self.assertIn("indegree 3 >= 3", reasons["ripdpi-shared"])
            self.assertEqual(reasons["ripdpi-runtime-api"], "explicit API boundary")
            self.assertEqual(reasons["ripdpi-ws-transport-port"], "explicit API boundary")

    def test_cargo_public_api_omits_generated_impl_noise(self) -> None:
        crate = sut.WorkspaceCrate(
            name="ripdpi-example",
            manifest_path=sut.RUST_ROOT / "crates" / "ripdpi-example" / "Cargo.toml",
        )
        with patch.object(sut.subprocess, "run") as run:
            run.return_value = SimpleNamespace(returncode=0, stdout="pub struct ripdpi_example::Example\n", stderr="")

            output = sut.cargo_public_api(crate)

            command = run.call_args.args[0]
            self.assertEqual(output, "pub struct ripdpi_example::Example\n")
            self.assertIn("-sss", command)
            self.assertNotIn("--all-features", command)

            sut.cargo_public_api(
                sut.WorkspaceCrate(
                    name="ripdpi-tls-profiles",
                    manifest_path=sut.RUST_ROOT / "network" / "crates" / "foundation" / "ripdpi-tls-profiles" / "Cargo.toml",
                )
            )
            self.assertIn("--all-features", run.call_args.args[0])

    def test_normalize_public_api_canonicalizes_rustdoc_path_aliases(self) -> None:
        output = sut.normalize_public_api(
            "pub fn ripdpi_example::f(kind: core::io::error::ErrorKind)\n"
        )

        self.assertEqual(output, "pub fn ripdpi_example::f(kind: std::io::error::ErrorKind)\n")

    def test_arc_path_alias_matches_snapshot_but_api_changes_do_not(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            crate = sut.WorkspaceCrate("ripdpi-example", root / "Cargo.toml")
            target = sut.SnapshotTarget(crate, indegree=10, reason="high indegree")
            expected = "pub fn ripdpi_example::f(value: alloc::sync::Arc<u16>)\n"
            sut.snapshot_path(crate).write_text(expected, encoding="utf-8")
            outputs = (
                (expected, False),
                (expected.replace("alloc::sync::Arc", "alloc::rcs::arc::Arc"), False),
                (expected.replace("alloc::sync::Arc<u16>", "alloc::rcs::arc::Arc<u32>"), True),
                (expected + "pub ripdpi_example::Dissect::tcp_mss: core::option::Option<u16>\n", True),
            )
            with patch.object(sut, "REPO_ROOT", root), patch.object(sut, "RUST_ROOT", root):
                for output, has_drift in outputs:
                    with self.subTest(output=output), patch.object(sut.subprocess, "run") as run:
                        run.return_value = SimpleNamespace(returncode=0, stdout=output, stderr="")
                        violations = sut.check_snapshot(target, update=False)
                        self.assertEqual(bool(violations), has_drift)
                        if has_drift:
                            self.assertIn("public API snapshot drifted", violations[0].message)
                        self.assertEqual(sut.snapshot_path(crate).read_text(encoding="utf-8"), expected)


if __name__ == "__main__":
    unittest.main()
