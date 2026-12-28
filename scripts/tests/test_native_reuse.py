import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from scripts.ci import native_reuse

PINS = "".join(f'{name} = "1"\n' for name in native_reuse.CATALOG_PINS)


class NativeReuseTest(unittest.TestCase):
    def setUp(self) -> None:
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.git("init", "--quiet")
        for path in {path for paths in native_reuse.JOB_PATHS.values() for path in paths}:
            self.write(path if Path(path).suffix else f"{path}/input", "one")
        self.write("native/rust/lib.rs", "one")
        self.write("app/Main.kt", "one")
        self.write("gradle/libs.versions.toml", f'[versions]\ncoil = "1"\n{PINS}')
        self.write(
            ".github/workflows/ci.yml",
            "jobs:\n" + "".join(f"  {job}:\n    run: one\n" for job in native_reuse.JOB_PATHS),
        )

    def git(self, *arguments: str) -> None:
        subprocess.run(["git", *arguments], cwd=self.root, check=True)

    def write(self, path: str, text: str) -> None:
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)
        self.git("add", "--", path)

    def digests(self) -> dict[str, str]:
        return {job: native_reuse.input_digest(job, "all", self.root) for job in native_reuse.JOB_PATHS}

    def changed_by(self, path: str, text: str) -> set[str]:
        before = self.digests()
        self.write(path, text)
        after = self.digests()
        return {job for job in before if before[job] != after[job]}

    def test_only_native_inputs_change_the_digest(self) -> None:
        everything = set(native_reuse.JOB_PATHS)
        ios = {"rust-ios-network-check", "rust-ios-check"}
        android = everything - ios
        rust = android - {"xray-native"}
        self.assertEqual(set(), self.changed_by("app/Main.kt", "two"))
        self.assertEqual(
            set(), self.changed_by("gradle/libs.versions.toml", f'[versions]\ncoil = "2"\n{PINS}')
        )
        self.assertEqual(rust, self.changed_by("native/rust/lib.rs", "two"))
        self.assertEqual({"xray-native"} | rust, self.changed_by("native/xray/input", "two"))
        self.assertEqual(rust | ios, self.changed_by("native/rust/network/input", "two"))
        self.assertEqual(rust | {"rust-ios-check"}, self.changed_by("native/rust/crates/apple/input", "two"))
        self.assertEqual(rust | {"rust-ios-check"}, self.changed_by("native/rust/crates/tunnel/input", "two"))
        self.assertEqual({"rust-ios-check"}, self.changed_by("apple/input", "two"))
        self.assertEqual(android, self.changed_by("gradle.properties", "two"))
        self.assertEqual(
            everything,
            self.changed_by("gradle/libs.versions.toml", f'[versions]\ncoil = "2"\n{PINS.replace("1", "2")}'),
        )
        workflow = (self.root / ".github/workflows/ci.yml").read_text()
        recipe = workflow.replace("  xray-native:\n    run: one", "  xray-native:\n    run: two")
        self.assertEqual({"xray-native"}, self.changed_by(".github/workflows/ci.yml", recipe))

    def test_a_missing_input_path_is_an_error(self) -> None:
        self.git("rm", "--quiet", "-r", "--cached", "native/xray")
        with self.assertRaisesRegex(ValueError, "native/xray"):
            native_reuse.input_digest("xray-native", "all", self.root)

    def test_declared_inputs_exist_in_this_repository(self) -> None:
        for job in native_reuse.JOB_PATHS:
            with self.subTest(job=job):
                self.assertRegex(native_reuse.input_digest(job, "all"), r"^[0-9a-f]{64}$")

    def test_artifacts_are_trusted_only_from_main_or_the_same_branch(self) -> None:
        def artifact(run: int, branch: str, *, fork: bool = False, expired: bool = False) -> dict:
            return {
                "created_at": f"2026-01-{run:02}T00:00:00Z",
                "expired": expired,
                "workflow_run": {
                    "id": run,
                    "head_branch": branch,
                    "repository_id": 1,
                    "head_repository_id": 2 if fork else 1,
                },
            }

        untrusted = [
            artifact(9, "main", fork=True),
            artifact(8, "topic", fork=True),
            artifact(7, "other"),
            artifact(6, "main", expired=True),
            {**artifact(5, "main"), "workflow_run": None},
        ]
        self.assertIsNone(native_reuse.trusted_run(untrusted, "topic"))
        self.assertEqual(4, native_reuse.trusted_run([*untrusted, artifact(3, "main"), artifact(4, "topic")], "topic"))


FAKE_GH = """#!{python}
import json, os, pathlib, sys
root = pathlib.Path(os.environ["FAKE_GH_ROOT"])
with (root / "calls").open("a") as calls:
    calls.write(" ".join(sys.argv[1:]) + "\\n")
if sys.argv[1] == "api":
    print((root / "response.json").read_text())
else:
    name, directory = sys.argv[sys.argv.index("--name") + 1], sys.argv[sys.argv.index("--dir") + 1]
    if name == os.environ.get("FAKE_GH_FAIL"):
        sys.exit(1)
    pathlib.Path(directory, name).write_text("artifact")
"""


class RestoreTest(unittest.TestCase):
    def setUp(self) -> None:
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        gh = self.root / "gh"
        gh.write_text(FAKE_GH.format(python=sys.executable))
        gh.chmod(0o755)

    def reuse(
        self, *, event: str = "pull_request", found: bool = True, fail: str = "",
        job: str = "xray-native", ref: str = "refs/heads/main", passed_on: str = "main",
    ) -> dict[str, str]:
        run = {"id": 7, "head_branch": passed_on, "repository_id": 1, "head_repository_id": 1}
        artifact = {"created_at": "2026-01-01T00:00:00Z", "expired": False, "workflow_run": run}
        (self.root / "response.json").write_text(json.dumps({"artifacts": [artifact] if found else []}))
        output = self.root / "output"
        subprocess.run(
            [sys.executable, native_reuse.__file__, job, *(
                () if job in native_reuse.MAIN_REUSE_JOBS else
                ("--download", f"first={self.root / 'one'}", "--download", f"second={self.root / 'two'}")
            )],
            check=True, capture_output=True,
            env={**os.environ, "PATH": f"{self.root}{os.pathsep}{os.environ['PATH']}",
                 "FAKE_GH_ROOT": str(self.root), "FAKE_GH_FAIL": fail, "GITHUB_EVENT_NAME": event,
                 "GITHUB_HEAD_REF": "topic" if event == "pull_request" else "", "GITHUB_REF": ref,
                 "GITHUB_REPOSITORY": "owner/name", "GITHUB_OUTPUT": str(output)},
        )
        return dict(line.split("=", 1) for line in output.read_text().splitlines())

    def test_a_pull_request_restores_every_artifact(self) -> None:
        self.assertEqual("true", self.reuse()["hit"])
        self.assertEqual("artifact", (self.root / "one/first").read_text())
        self.assertEqual("artifact", (self.root / "two/second").read_text())

    def test_a_push_builds_without_asking_for_artifacts(self) -> None:
        self.assertEqual("false", self.reuse(event="push")["hit"])
        self.assertFalse((self.root / "calls").exists())

    def test_main_skips_an_ios_check_only_after_a_pass_on_main(self) -> None:
        for job in native_reuse.MAIN_REUSE_JOBS:
            with self.subTest(job=job):
                self.assertEqual("true", self.reuse(event="push", job=job)["hit"])
                self.assertEqual("false", self.reuse(event="push", job=job, passed_on="topic")["hit"])
                self.assertEqual("false", self.reuse(event="push", job=job, ref="refs/heads/other")["hit"])
                self.assertEqual("false", self.reuse(event="workflow_dispatch", job=job)["hit"])

    def test_unknown_inputs_build(self) -> None:
        self.assertEqual("false", self.reuse(found=False)["hit"])

    def test_a_partial_download_leaves_nothing_behind(self) -> None:
        self.assertEqual("false", self.reuse(fail="second")["hit"])
        self.assertFalse((self.root / "one").exists())
        self.assertFalse((self.root / "two").exists())


if __name__ == "__main__":
    unittest.main()
