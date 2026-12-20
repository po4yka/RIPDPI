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
            cwd=self.app, env={**self.env, "GIT_DIR": str(self.app / ".git"),
                               "GIT_INDEX_FILE": str(self.app / ".git/index")}, capture_output=True, text=True,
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
        self.env.update(GIT_ALLOW_PROTOCOL="file", GIT_CONFIG_GLOBAL=str(root / "gitconfig"), GIT_CONFIG_NOSYSTEM="1")
        self.git(root, "config", "--global", f"url.{root.as_uri()}/.insteadOf", "https://github.com/po4yka/")
        self.git(root, "config", "--global", "user.name", "Test")
        self.git(root, "config", "--global", "user.email", "test@example.org")
        self.app = root / "app"
        self.network = root / "ripdpi-network.git"
        android = root / "ripdpi-android-libraries.git"
        for repo in (self.app, self.network, android):
            repo.mkdir()
            self.git(repo, "init", "-q", "--initial-branch=main")
        script = self.app / "scripts/ci/library_sources.py"
        script.parent.mkdir(parents=True)
        shutil.copyfile(Path(__file__).with_name(script.name), script)
        self.lock = self.app / "gradle/library-sources.json"
        self.lock.parent.mkdir()
        self.snapshot = self.app / "native/rust/network"
        (self.network / "Cargo.toml").write_text('[workspace.package]\nversion = "1.2.3"\n')
        (self.network / "data").write_bytes(b"\x00\xff")
        (android / "gradle.properties").write_text("version=2.3.4\n")
        pins = {}
        for name, repo, path, version in (
            ("network", self.network, "native/rust/network", "1.2.3"),
            ("android", android, "external/android-libraries", "2.3.4"),
        ):
            pins[name] = {"commit": self.commit(repo), "version": version}
            self.git(repo, "tag", "-a", f"v{version}", "-m", version)
            self.git(self.app, "submodule", "add", "-q", "--name", name, f"https://github.com/po4yka/{repo.name}", path)
        self.lock.write_text(json.dumps(pins))
        self.commit(self.app)

    def test_independent_updates_and_checkout(self):
        (self.network / "data").write_bytes(b"\x00\xfe")
        (self.network / "Cargo.toml").write_text('[workspace.package]\nversion = "1.2.4"\n')
        revision = self.commit(self.network)
        self.git(self.network, "tag", "-a", "v1.2.4", "-m", "Release")
        self.cli("check", "--remote")
        self.cli("update", "network", "1.2.4")
        self.cli("check", "--remote")
        pins = json.loads(self.lock.read_text())
        self.assertEqual(pins["network"], {"commit": revision, "version": "1.2.4"})
        self.assertEqual(pins["android"]["version"], "2.3.4")
        self.assertEqual(self.git(self.app, "ls-files", "--stage", "native/rust/network"),
                         f"160000 {revision} 0\tnative/rust/network")
        self.assertEqual((self.snapshot / "data").read_bytes(), b"\x00\xfe")
        sdk = self.app.parent / "sdk"
        self.cli("checkout", "android", sdk)
        self.assertEqual((sdk / "gradle.properties").read_text(), "version=2.3.4\n")
        self.assertFalse((sdk / ".git").exists())

    def test_local_edits_block_check_and_update(self):
        data = self.snapshot / "data"
        data.write_text("local edit")
        self.cli("check", error="local changes")
        self.git(self.snapshot, "add", data)
        self.cli("update", "network", "1.2.3", error="local changes")
        self.assertEqual(data.read_text(), "local edit")

    def test_unrelated_commit_and_mislabelled_tag_are_rejected(self):
        revision = self.git(self.network, "commit-tree", "HEAD^{tree}", "-m", "Unrelated")
        self.git(self.network, "tag", "v1.2.5", revision)
        self.cli("update", "network", "1.2.5", error="commit is not on upstream main")
        self.git(self.network, "tag", "v1.2.6")
        self.cli("update", "network", "1.2.6", error="manifest version differs")
        self.assertEqual(self.git(self.app, "status", "--porcelain"), "")

    def test_incorrect_version_or_index_blocks_checkout(self):
        pins = json.loads(self.lock.read_text())
        pins["android"]["version"] = "2.3.5"
        self.lock.write_text(json.dumps(pins))
        self.cli("check", error="Unstaged")
        self.git(self.app, "add", self.lock)
        self.cli("check", "--remote", error="differs from the manifest")
        sdk = self.app.parent / "sdk"
        self.cli("checkout", "android", sdk, error="differs from the manifest")
        self.assertFalse(sdk.exists())
        self.git(self.app, "update-index", "--cacheinfo", "160000," + pins["network"]["commit"] + ",external/android-libraries")
        self.cli("check", error="Git index differs")

    def test_uninitialized_submodule_has_setup_instructions(self):
        self.git(self.app, "submodule", "deinit", "-q", "native/rust/network")
        self.cli("check", error="Run just setup")


if __name__ == "__main__":
    unittest.main()
