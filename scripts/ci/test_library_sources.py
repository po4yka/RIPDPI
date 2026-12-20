import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


class LibrarySourcesTest(unittest.TestCase):
    def git(self, repo, *args):
        return subprocess.check_output(["git", *args], cwd=repo, env=self.env, text=True).strip()

    def commit(self, repo):
        self.git(repo, "add", ".")
        self.git(repo, "commit", "-qm", "Update sources")
        return self.git(repo, "rev-parse", "HEAD")

    def cli(self, *args, error=None):
        result = subprocess.run(
            [sys.executable, "scripts/ci/library_sources.py", *args],
            cwd=self.app, env=self.env, capture_output=True, text=True,
        )
        if error is None:
            self.assertEqual(result.returncode, 0, result.stderr)
        else:
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(error, result.stderr)

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        self.env.update(GIT_ALLOW_PROTOCOL="file", GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
        self.app = root / "app"
        self.network = root / "ripdpi-network.git"
        android = root / "ripdpi-android-libraries.git"
        for repo in (self.app, self.network, android):
            repo.mkdir()
            self.git(repo, "init", "-q", "--initial-branch=main")
            self.git(repo, "config", "user.name", "Test")
            self.git(repo, "config", "user.email", "test@example.org")
        self.git(self.app, "config", f"url.{root.as_uri()}/.insteadOf", "https://github.com/po4yka/")
        script = self.app / "scripts/ci/library_sources.py"
        script.parent.mkdir(parents=True)
        shutil.copyfile(Path(__file__).with_name(script.name), script)
        self.lock = self.app / "gradle/library-sources.json"
        self.lock.parent.mkdir()
        self.snapshot = self.app / "native/rust/network"
        self.snapshot.mkdir(parents=True)
        (self.snapshot / "old").write_text("obsolete")
        (self.network / "Cargo.toml").write_text('[workspace.package]\nversion = "1.2.3"\n')
        (self.network / "data").write_bytes(b"\x00\xff")
        (android / "gradle.properties").write_text("version=2.3.4\n")
        for module in ("engine", "engine-api", "data/model", "data/catalog", "data/settings", "data/runtime-state"):
            path = android / "core" / module
            path.mkdir(parents=True)
            (path / "build.gradle.kts").write_text(f'group = "{path.name}"\n')
        shutil.copytree(android / "core", self.app / "core")
        self.commit(self.app)
        self.cli("update", "network", self.commit(self.network))
        self.cli("update", "android", self.commit(android))
        self.commit(self.app)

    def test_independent_updates_and_checkout(self):
        self.assertFalse((self.snapshot / "old").exists())
        self.assertEqual((self.snapshot / "data").read_bytes(), b"\x00\xff")
        (self.network / "Cargo.toml").write_text('[workspace.package]\nversion = "1.2.4"\n')
        (self.network / "data").write_bytes(b"\x00\xfe")
        revision = self.commit(self.network)
        self.cli("check", "--remote")
        self.cli("update", "network", revision)
        self.cli("check", "--remote")
        pins = json.loads(self.lock.read_text())
        self.assertEqual(pins["network"]["commit"], revision)
        self.assertEqual(pins["network"]["version"], "1.2.4")
        self.assertEqual(pins["android"]["version"], "2.3.4")
        self.assertEqual((self.snapshot / "data").read_bytes(), b"\x00\xfe")
        sdk = self.app.parent / "sdk"
        self.cli("checkout", "android", sdk)
        self.assertEqual((sdk / "gradle.properties").read_text(), "version=2.3.4\n")

    def test_local_edits_block_check_and_update(self):
        data = self.snapshot / "data"
        data.write_text("local edit")
        self.cli("check", error="Unstaged")
        self.git(self.app, "add", data)
        self.cli("check", error="source tree differs")
        self.cli("update", "network", self.git(self.network, "rev-parse", "HEAD"), error="local changes")
        self.assertEqual(data.read_text(), "local edit")

    def test_local_commit_with_the_same_tree_is_not_an_upstream_pin(self):
        pins = json.loads(self.lock.read_text())
        tree = pins["network"]["commit"] + "^{tree}"
        pins["network"]["commit"] = self.git(self.app, "commit-tree", tree, "-m", "Local copy")
        self.lock.write_text(json.dumps(pins))
        self.git(self.app, "add", self.lock)
        self.cli("check", "--remote", error="commit is not on upstream main")

    def test_incorrect_version_blocks_remote_check_and_checkout(self):
        pins = json.loads(self.lock.read_text())
        pins["android"]["version"] = "2.3.5"
        self.lock.write_text(json.dumps(pins))
        self.cli("check", error="Unstaged")
        self.cli("update", "android", pins["android"]["commit"], error="Unstaged")
        self.git(self.app, "add", self.lock)
        self.cli("check", "--remote", error="differs from the pinned upstream")
        sdk = self.app.parent / "sdk"
        self.cli("checkout", "android", sdk, error="differs from the pinned upstream")
        self.assertFalse(sdk.exists())


if __name__ == "__main__":
    unittest.main()
