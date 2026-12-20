import unittest

import check_ios_crates


class NetworkWorkspaceTests(unittest.TestCase):
    def test_ios_coverage_follows_network_groups_and_excludes_tools(self) -> None:
        metadata = {
            "workspace_root": "/network",
            "metadata": {"ripdpi": {"group-dependencies": {"relay": [], "new": ["relay"]}}},
            "packages": [
                {"name": name, "manifest_path": f"/network/{path}/{name}/Cargo.toml"}
                for name, path in [
                    ("session", "crates/relay"), ("new-engine", "crates/new"),
                    ("test-tools", "crates/dev"), ("events", "crates/host"), ("fork", "vendor/relay"),
                ]
            ],
        }
        self.assertEqual(check_ios_crates.network_crates(metadata), {"session", "new-engine"})

    def test_boring_build_does_not_watch_disposable_output(self) -> None:
        script = check_ios_crates.WORKSPACE / "vendor/boring-sys/build/main.rs"
        self.assertNotIn('cargo:rerun-if-changed={}", bssl_dir.display()', script.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
