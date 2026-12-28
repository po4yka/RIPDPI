from __future__ import annotations

import fnmatch
import json
import os
import subprocess
import tempfile
import tomllib
import unittest
from pathlib import Path
from unittest.mock import patch

import yaml

from scripts.ci import check_harness_manifests as manifests


class DependabotCargoTest(unittest.TestCase):
    def test_workspace_path_dependencies_and_patches_are_visible(self) -> None:
        root = manifests.REPO_ROOT
        config = yaml.safe_load((root / ".github/dependabot.yml").read_text())
        (cargo,) = (job for job in config["updates"] if job["package-ecosystem"] == "cargo")
        self.assertEqual("/native/rust", cargo["directory"])
        manifest = tomllib.loads((root / "native/rust/Cargo.toml").read_text())
        tables = [manifest["workspace"]["dependencies"], *manifest["patch"].values()]
        required = {"network/Cargo.toml"}
        for table in tables:
            for dep in table.values():
                if isinstance(dep, dict) and "path" in dep:
                    required.add(f"{dep['path']}/Cargo.toml")
        for pattern in cargo.get("exclude-paths", []):
            excluded = [path for path in required if fnmatch.fnmatchcase(path, pattern)
                        or path.startswith(pattern.rstrip("/") + "/")]
            self.assertFalse(excluded, f"{pattern} hides Cargo manifests: {sorted(excluded)}")


class PullRequestTargetPolicyTest(unittest.TestCase):
    def test_only_trusted_metadata_workflows_can_use_pull_request_target(self) -> None:
        policy = json.loads((manifests.REPO_ROOT / "quality/pr-metadata-policy.json").read_text(encoding="utf-8"))
        trusted = {".github/workflows/cla.yml", ".github/workflows/labeler.yml"}
        self.assertEqual(policy["enforcement"], "active")
        paths = policy["conditions"]["workflow_path"]
        self.assertEqual(set(paths["include"]), trusted)
        self.assertEqual(paths["exclude"], [])
        self.assertEqual(
            policy["rules"],
            [{"type": "restrict_action_events", "parameters": {"allowed_events": ["pull_request_target"]}}],
        )
        workflows = set()
        for path in (manifests.REPO_ROOT / ".github/workflows").glob("*.y*ml"):
            triggers = yaml.load(path.read_text(encoding="utf-8"), Loader=yaml.BaseLoader)["on"]
            if isinstance(triggers, str):
                triggers = [triggers]
            if "pull_request_target" in triggers:
                workflows.add(path.relative_to(manifests.REPO_ROOT).as_posix())
        self.assertEqual(workflows, trusted)


class SkillMirrorTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.environment = {
            key: value for key, value in os.environ.items() if not key.startswith("GIT_")
        }
        self.environment.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull)
        self.git("init", "--initial-branch=main")
        self.canonical = self.root / ".agents/skills"
        (self.canonical / "shared").mkdir(parents=True)
        (self.canonical / "shared/SKILL.md").write_text("Shared\n", encoding="utf-8")
        self.mirrors = (self.root / ".claude/skills", self.root / ".github/skills")
        for mirror in self.mirrors:
            mirror.mkdir(parents=True)
            (mirror / "shared").symlink_to("../../.agents/skills/shared")
        for name, value in [
            ("REPO_ROOT", self.root), ("CANONICAL_SKILLS", self.canonical),
            ("SKILL_MIRRORS", self.mirrors),
        ]:
            replacement = patch.object(manifests, name, value)
            replacement.start()
            self.addCleanup(replacement.stop)
        self.ignore(".claude/skills/legal-check/\n")

    def git(self, *arguments: str) -> str:
        return subprocess.run(
            ["git", "-C", str(self.root), *arguments], env=self.environment,
            text=True, capture_output=True, check=True,
        ).stdout

    def ignore(self, contents: str) -> None:
        (self.root / ".gitignore").write_text(contents, encoding="utf-8")
        self.git("add", ".gitignore")

    def local_skill(self, name: str = "legal-check", mirror: int = 0) -> Path:
        directory = self.mirrors[mirror] / name
        directory.mkdir()
        (directory / "SKILL.md").write_text("Local\n", encoding="utf-8")
        return directory

    def test_declared_untracked_local_skill_does_not_change_mirror_contract(self) -> None:
        local = self.local_skill()
        before = (local / "SKILL.md").read_bytes()
        manifests.validate_mirrors({"shared"})
        self.assertEqual(before, (local / "SKILL.md").read_bytes())
        self.assertEqual("", self.git("ls-files", "--", str(local)))

    def test_exact_anchored_rule_can_declare_a_local_copilot_skill(self) -> None:
        self.ignore("/.github/skills/personal/\n")
        self.local_skill("personal", mirror=1)
        manifests.validate_mirrors({"shared"})

    def test_unknown_extra_skill_still_fails(self) -> None:
        self.local_skill("unexpected")
        with self.assertRaisesRegex(ValueError, "extra=.*unexpected"):
            manifests.validate_mirrors({"shared"})

    def test_broad_ignore_pattern_does_not_hide_unknown_skills(self) -> None:
        self.ignore(".claude/skills/*\n")
        self.local_skill("unexpected")
        with self.assertRaisesRegex(ValueError, "extra=.*unexpected"):
            manifests.validate_mirrors({"shared"})

    def test_glob_named_directory_does_not_make_a_broad_rule_exact(self) -> None:
        self.ignore(".claude/skills/personal*/\n")
        self.local_skill("personal*")
        with self.assertRaisesRegex(ValueError, "extra=.*personal"):
            manifests.validate_mirrors({"shared"})

    def test_info_exclude_does_not_declare_repository_policy(self) -> None:
        self.ignore("# No declared local skills\n")
        (self.root / ".git/info/exclude").write_text(".claude/skills/legal-check/\n", encoding="utf-8")
        self.local_skill()
        with self.assertRaisesRegex(ValueError, "extra=.*legal-check"):
            manifests.validate_mirrors({"shared"})

    def test_untracked_gitignore_cannot_declare_local_skills(self) -> None:
        self.git("rm", "--cached", ".gitignore")
        self.local_skill()
        with self.assertRaisesRegex(ValueError, "extra=.*legal-check"):
            manifests.validate_mirrors({"shared"})

    def test_tracked_files_in_local_directory_still_fail(self) -> None:
        local = self.local_skill()
        self.git("add", "--force", str(local / "SKILL.md"))
        with self.assertRaisesRegex(ValueError, "extra=.*legal-check"):
            manifests.validate_mirrors({"shared"})

    def test_local_skill_cannot_shadow_a_canonical_skill(self) -> None:
        (self.canonical / "legal-check").mkdir()
        self.local_skill()
        (self.mirrors[1] / "legal-check").symlink_to("../../.agents/skills/legal-check")
        with self.assertRaisesRegex(ValueError, "mirror entry must be a symlink"):
            manifests.validate_mirrors({"shared", "legal-check"})

    def test_local_skill_does_not_allow_missing_shared_mirror(self) -> None:
        self.local_skill()
        (self.mirrors[0] / "shared").unlink()
        with self.assertRaisesRegex(ValueError, "missing=.*shared"):
            manifests.validate_mirrors({"shared"})

    def test_shared_mirror_must_resolve_to_the_correct_skill(self) -> None:
        self.local_skill()
        (self.mirrors[0] / "shared").unlink()
        (self.mirrors[0] / "shared").symlink_to("../../.agents/skills/other")
        (self.canonical / "other").mkdir()
        with self.assertRaisesRegex(ValueError, "resolves to"):
            manifests.validate_mirrors({"shared"})



class AutomatedBlessTest(unittest.TestCase):
    def test_workflow_that_sets_bless_env_fails(self) -> None:
        text = "jobs:\n  t:\n    env:\n      RIPDPI_BLESS_GOLDENS: '1'\n"
        self.assertEqual(
            manifests.automated_bless_findings("ci.yml", text),
            ["ci.yml:4: automation must not bless golden fixtures"],
        )

    def test_workflow_that_records_roborazzi_fails(self) -> None:
        text = "run: ./gradlew :app:recordRoborazziGithubDebug\n"
        self.assertEqual(len(manifests.automated_bless_findings("ci.yml", text)), 1)

    def test_verify_task_and_comment_pass(self) -> None:
        text = "# never recordRoborazzi here\nrun: ./gradlew verifyRoborazziGithubDebug\nenv:\n  RIPDPI_BLESS_GOLDENS: '0'\n"
        self.assertEqual(manifests.automated_bless_findings("ci.yml", text), [])


class ReadOnlyAgentTest(unittest.TestCase):
    def validate(self, extra: str) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            agents = Path(temporary) / ".claude/agents"
            agents.mkdir(parents=True)
            (agents / "pr-reviewer.md").write_text(
                f"---\nname: pr-reviewer\ndescription: Review\ntools: Read, Grep\n{extra}---\nBody\n",
                encoding="utf-8",
            )
            with patch.object(manifests, "REPO_ROOT", Path(temporary)):
                manifests.validate_claude_agents(set())

    def test_read_only_agent_without_memory_passes(self) -> None:
        self.validate("")

    def test_memory_makes_a_read_only_agent_write_capable(self) -> None:
        with self.assertRaisesRegex(ValueError, "must not have Write/Edit"):
            self.validate("memory: project\n")


class ReviewChecklistTest(unittest.TestCase):
    def validate(self, named: str) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for directory in (".agents/review", ".claude/agents", ".codex/agents"):
                (root / directory).mkdir(parents=True)
            (root / ".agents/review/jni-bridge.md").write_text("Checklist\n", encoding="utf-8")
            for reviewer in (".claude/agents/pr-reviewer.md", ".codex/agents/pr-reviewer.toml"):
                (root / reviewer).write_text(f"Read `{named}`.\n", encoding="utf-8")
            with patch.object(manifests, "REPO_ROOT", root):
                manifests.validate_review_checklists()

    def test_reviewer_that_names_every_checklist_passes(self) -> None:
        self.validate(".agents/review/jni-bridge.md")

    def test_reviewer_that_names_a_missing_checklist_fails(self) -> None:
        with self.assertRaisesRegex(ValueError, "jni-bridge-x.md"):
            self.validate(".agents/review/jni-bridge-x.md")

    def test_checklist_that_the_reviewer_does_not_name_fails(self) -> None:
        with self.assertRaisesRegex(ValueError, r"\['\.agents/review/jni-bridge\.md'\]"):
            self.validate("no checklist")


if __name__ == "__main__":
    unittest.main()
