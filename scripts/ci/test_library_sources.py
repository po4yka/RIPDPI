import json
import os
import shutil
import subprocess
import sys
import tempfile
import tomllib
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
        self.env.update(PYTHONPATH=str(Path(__file__).resolve().parent), GIT_ALLOW_PROTOCOL="file",
                        GIT_CONFIG_GLOBAL=str(root / "gitconfig"), GIT_CONFIG_NOSYSTEM="1")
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
        (self.network / "channel/src").mkdir(parents=True)
        (self.network / "channel/src/lib.rs").write_text("")
        (self.network / "channel/Cargo.toml").write_text('[package]\nname = "channel"\nversion = "1.2.3"\n')
        (self.network / "Cargo.toml").write_text(
            '[workspace]\nmembers = ["channel"]\n[workspace.package]\nversion = "1.2.3"\n'
        )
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

    def lock_cargo(self, root):
        subprocess.run(["cargo", "generate-lockfile", "--offline"], cwd=root, env=self.env, capture_output=True, check=True)

    def setup_cargo(self):
        for workspace, prefix in (("native/rust", "network"), ("native/rust/fuzz", "../network")):
            directory = self.app / workspace
            (directory / "src").mkdir(parents=True)
            (directory / "src/lib.rs").write_text("")
            (directory / "Cargo.toml").write_text(
                '[workspace]\nexclude = ["network", "fuzz"]\n'
                '[package]\nname = "consumer"\nversion = "0.1.0"\n'
                '[workspace.package]\nversion = "0.1.0"\n[workspace.dependencies]\n'
                f'channel = {{ path = "{prefix}/channel", default-features = false }}\n'
                '[dependencies]\nchannel.workspace = true\n'
            )
            self.lock_cargo(directory)
        self.commit(self.app)
        for crate in ("channel", "local-queue", "unused"):
            folder = self.network / crate
            (folder / "src").mkdir(parents=True, exist_ok=True)
            (folder / "src/lib.rs").write_text("")
            manifest = f'[package]\nname = "{crate}"\nversion = "1.2.4"\n'
            if crate == "channel":
                manifest += '[dependencies]\nlocal-queue = "=1.2.4"\n'
            (folder / "Cargo.toml").write_text(manifest)
        (self.network / "Cargo.toml").write_text(
            '[workspace]\nmembers = ["channel", "local-queue", "unused"]\n'
            '[workspace.package]\nversion = "1.2.4"\n'
            '[workspace.dependencies]\nchannel = { path = "channel" }\n'
            'tokio = { version = "1", default-features = false }\n'
            '[patch.crates-io]\nlocal-queue = { path = "local-queue" }\nunused = { path = "unused" }\n'
        )
        self.lock_cargo(self.network)
        (self.network / "data").write_bytes(b"\x00\xfe")
        revision = self.commit(self.network)
        self.git(self.network, "tag", "-a", "v1.2.4", "-m", "Release")
        return revision

    def test_independent_updates_and_checkout(self):
        revision = self.setup_cargo()
        self.cli("check", "--remote")
        self.cli("update", "network", "1.2.4")
        for root, prefix in (("native/rust", "network"), ("native/rust/fuzz", "../network")):
            manifest = tomllib.loads(self.git(self.app, "show", f":{root}/Cargo.toml"))
            self.assertEqual(manifest["workspace"]["dependencies"]["channel"], {"path": f"{prefix}/channel"})
            self.assertEqual(manifest["patch"]["crates-io"], {"local-queue": {"path": f"{prefix}/local-queue"}})
            packages = tomllib.loads(self.git(self.app, "show", f":{root}/Cargo.lock"))["package"]
            self.assertIn(("local-queue", "1.2.4"), [(p["name"], p["version"]) for p in packages])
            self.assertEqual(self.git(self.app, "diff", "--", root), "")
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

    def test_invalid_fuzz_dependency_rolls_back_entire_update(self):
        self.setup_cargo()
        with (self.app / "native/rust/fuzz/Cargo.toml").open("a") as manifest:
            manifest.write('absent = { path = "missing" }\n')
        self.commit(self.app)
        before = self.git(self.snapshot, "rev-parse", "HEAD")
        self.cli("update", "network", "1.2.4", error="missing")
        self.assertEqual(self.git(self.snapshot, "rev-parse", "HEAD"), before)
        self.assertEqual(self.git(self.app, "status", "--porcelain"), "")

    def test_external_consumer_keeps_its_features_and_gets_only_reachable_patches(self):
        self.setup_cargo()
        consumer = self.app.parent / "client"
        consumer.mkdir()
        self.git(consumer, "init", "-q", "--initial-branch=main")
        (consumer / "src").mkdir()
        (consumer / "src/lib.rs").write_text("")
        manifest = consumer / "Cargo.toml"
        manifest.write_text(
            '[package]\nname = "client"\nversion = "0.1.0"\n'
            '[workspace.dependencies]\n'
            'tokio = { version = "1.54", features = ["rt-multi-thread", "macros"] }\n'
            'channel = { path = "../ripdpi-network.git/previous", default-features = false }\n'
            '[dependencies]\nchannel.workspace = true\n'
        )
        self.commit(consumer)
        subprocess.run([sys.executable, Path(__file__).with_name("sync_cargo_consumer.py"), self.network, consumer],
                       env=self.env, capture_output=True, check=True)
        updated = tomllib.loads(manifest.read_text())
        self.assertEqual(updated["workspace"]["dependencies"]["tokio"],
                         {"version": "1.54", "features": ["rt-multi-thread", "macros"]})
        self.assertEqual(updated["workspace"]["dependencies"]["channel"],
                         {"path": "../ripdpi-network.git/channel", "default-features": False})
        self.assertEqual(updated["patch"]["crates-io"],
                         {"local-queue": {"path": "../ripdpi-network.git/local-queue"}})
        subprocess.run(["cargo", "metadata", "--locked", "--offline", "--format-version", "1"],
                       cwd=consumer, env=self.env, capture_output=True, check=True)

    def test_nested_crate_cannot_update_parent_workspace(self):
        self.setup_cargo()
        root = self.app / "native/rust"
        member = root / "client"
        (member / "src").mkdir(parents=True)
        (member / "src/lib.rs").write_text("")
        (member / "Cargo.toml").write_text('[package]\nname = "client"\nversion = "1.0.0"\n')
        manifest = root / "Cargo.toml"
        manifest.write_text(manifest.read_text().replace("[workspace]", '[workspace]\nmembers = ["client"]'))
        self.commit(self.app)
        result = subprocess.run([sys.executable, Path(__file__).with_name("sync_cargo_consumer.py"), self.network, member],
                                env=self.env, capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("workspace root", result.stderr)
        self.assertEqual(self.git(self.app, "status", "--porcelain"), "")

    def test_workspace_edits_prevent_an_update(self):
        self.setup_cargo()
        lock = self.app / "native/rust/Cargo.lock"
        lock.write_text("local change")
        self.cli("update", "network", "1.2.4", error="local changes")
        self.git(self.app, "add", lock)
        self.cli("update", "network", "1.2.4", error="local changes")
        self.assertEqual(lock.read_text(), "local change")
        self.assertEqual(self.git(self.app, "diff", "--cached", "--name-only"), "native/rust/Cargo.lock")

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
