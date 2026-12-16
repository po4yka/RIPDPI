#!/usr/bin/env python3
"""Validate coding-agent harness manifests, discovery roots, skill routing metadata, and agent parity."""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import tomllib
from pathlib import Path

import yaml


sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common import REPO_ROOT
CANONICAL_SKILLS = REPO_ROOT / ".agents" / "skills"
# Codex reads .agents/skills directly; Claude Code reads .claude/skills; GitHub Copilot reads .github/skills.
SKILL_MIRRORS = (
    REPO_ROOT / ".claude" / "skills",
    REPO_ROOT / ".github" / "skills",
)
ALLOWED_SANDBOX_MODES = {"read-only", "workspace-write", "danger-full-access"}
# Auditors and reviewers never modify files: read-only sandbox in Codex, no Write/Edit tools in Claude Code.
READ_ONLY_AGENTS = {"pr-reviewer"}
# Claude Code subagent `model:` values. Omitting the key inherits the session model (preferred).
CLAUDE_MODEL_ALIASES = {"inherit", "opus", "sonnet", "haiku", "fable"}
# Claude Code SKILL.md frontmatter keys; unknown keys are silently ignored by Claude Code, so a typo disables intent.
SKILL_FRONTMATTER_KEYS = {
    "name",
    "description",
    "when_to_use",
    "argument-hint",
    "arguments",
    "disable-model-invocation",
    "user-invocable",
    "allowed-tools",
    "disallowed-tools",
    "model",
    "effort",
    "context",
    "agent",
    "background",
    "hooks",
    "paths",
    "shell",
    "metadata",
    "license",
    "compatibility",
}
# Codex shortens skill descriptions to fit a small listing budget, so project skills keep them short.
MAX_LOCAL_SKILL_DESCRIPTION = 250


def frontmatter(path: Path) -> dict[str, object]:
    text = path.read_text(encoding="utf-8")
    if not text.startswith("---\n"):
        raise ValueError("missing YAML frontmatter")
    parts = text.split("---\n", 2)
    if len(parts) != 3:
        raise ValueError("unterminated YAML frontmatter")
    parsed = yaml.safe_load(parts[1])
    if not isinstance(parsed, dict):
        raise ValueError("frontmatter must be a mapping")
    return parsed


def skill_names() -> set[str]:
    names: set[str] = set()
    for path in sorted(CANONICAL_SKILLS.glob("*/SKILL.md")):
        metadata = frontmatter(path)
        relative = path.relative_to(REPO_ROOT)
        name = path.parent.name
        if metadata.get("name") != name:
            raise ValueError(f"{relative}: name must be {name!r}")
        description = metadata.get("description")
        if not isinstance(description, str) or not description.strip():
            raise ValueError(f"{relative}: non-empty description required")
        names.add(name)
        if path.parent.is_symlink():
            continue  # vendored upstream skill; content is owned upstream
        unknown = sorted(set(metadata) - SKILL_FRONTMATTER_KEYS)
        if unknown:
            raise ValueError(f"{relative}: unknown frontmatter keys {unknown}")
        if len(description) > MAX_LOCAL_SKILL_DESCRIPTION:
            raise ValueError(
                f"{relative}: description is {len(description)} chars; keep it under "
                f"{MAX_LOCAL_SKILL_DESCRIPTION} and move detail into the body"
            )
        validate_invocation_policy(path, metadata)
    if not names:
        raise ValueError("no canonical skills found under .agents/skills")
    return names


def validate_invocation_policy(path: Path, metadata: dict[str, object]) -> None:
    """Manual-only skills must be manual-only in both Claude Code and Codex."""
    manual_claude = metadata.get("disable-model-invocation") is True
    policy_path = path.parent / "agents" / "openai.yaml"
    manual_codex = False
    if policy_path.is_file():
        policy = yaml.safe_load(policy_path.read_text(encoding="utf-8")) or {}
        manual_codex = (policy.get("policy") or {}).get("allow_implicit_invocation") is False
    if manual_claude != manual_codex:
        raise ValueError(
            f"{path.parent.relative_to(REPO_ROOT)}: disable-model-invocation ({manual_claude}) must match "
            f"agents/openai.yaml policy.allow_implicit_invocation: false ({manual_codex})"
        )


def repository_git(*arguments: str, input_text: str | None = None) -> subprocess.CompletedProcess[str]:
    # Inspect this repository's policy/index even when invoked from a Git hook.
    environment = {key: value for key, value in os.environ.items() if not key.startswith("GIT_")}
    environment["GIT_OPTIONAL_LOCKS"] = "0"
    try:
        return subprocess.run(
            ["git", "-C", str(REPO_ROOT), *arguments], input=input_text,
            env=environment, text=True, capture_output=True, check=False, timeout=10,
        )
    except subprocess.TimeoutExpired as error:
        raise ValueError("timed out inspecting local skill policy") from error


def is_declared_local_skill(path: Path) -> bool:
    relative = path.relative_to(REPO_ROOT).as_posix()
    # Only literal directory rules declare local skills; Git glob syntax is not a declaration.
    if not path.is_dir() or path.is_symlink() or any(character in relative for character in "*?[]\\"):
        return False
    ignored = repository_git("check-ignore", "--verbose", "-z", "--stdin", input_text=relative + "\0")
    if ignored.returncode == 1:
        return False
    if ignored.returncode:
        raise ValueError(f"cannot inspect local skill ignore policy: git exited {ignored.returncode}")
    fields = ignored.stdout.rstrip("\0").split("\0")
    if len(fields) != 4:
        raise ValueError("unexpected git check-ignore response for local skill policy")
    source, _, pattern, _ = fields
    if source != ".gitignore" or pattern not in {relative + "/", "/" + relative + "/"}:
        return False
    indexed = repository_git("--literal-pathspecs", "ls-files", "--cached", "-z", "--", ".gitignore", relative)
    if indexed.returncode:
        raise ValueError(f"cannot inspect local skill tracking: git exited {indexed.returncode}")
    return indexed.stdout == ".gitignore\0"


def validate_mirrors(names: set[str]) -> None:
    for mirror in SKILL_MIRRORS:
        entries = {
            path.name: path for path in mirror.iterdir()
            if not path.name.startswith(".")
            and not (path.name not in names and is_declared_local_skill(path))
        }
        missing = sorted(names - entries.keys())
        extra = sorted(entries.keys() - names)
        if missing or extra:
            raise ValueError(
                f"{mirror.relative_to(REPO_ROOT)}: missing={missing}, extra={extra}"
            )
        for name, path in entries.items():
            if not path.is_symlink():
                raise ValueError(f"{path.relative_to(REPO_ROOT)}: mirror entry must be a symlink")
            expected = (CANONICAL_SKILLS / name).resolve(strict=True)
            actual = path.resolve(strict=True)
            if actual != expected:
                raise ValueError(
                    f"{path.relative_to(REPO_ROOT)}: resolves to {actual}, expected {expected}"
                )


def validate_claude_agents(names: set[str]) -> None:
    for path in sorted((REPO_ROOT / ".claude" / "agents").glob("*.md")):
        metadata = frontmatter(path)
        if metadata.get("name") != path.stem:
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: name must match filename")
        if not isinstance(metadata.get("description"), str):
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: description required")
        model = metadata.get("model")
        if model is not None and not (
            isinstance(model, str) and (model in CLAUDE_MODEL_ALIASES or model.startswith("claude-"))
        ):
            raise ValueError(
                f"{path.relative_to(REPO_ROOT)}: model {model!r} is not a Claude Code model value; "
                "omit it to inherit the session model"
            )
        preloads = metadata.get("skills", [])
        if not isinstance(preloads, list) or not all(isinstance(item, str) for item in preloads):
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: skills must be a string list")
        missing = sorted(set(preloads) - names)
        if missing:
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: unknown skill preloads {missing}")
        tools = metadata.get("tools", "")
        tool_names = {item.strip() for item in tools.split(",")} if isinstance(tools, str) else set()
        # Claude Code adds Write and Edit to an agent that declares `memory`.
        mutating_tools = not tool_names.isdisjoint({"Write", "Edit"}) or "memory" in metadata
        if path.stem in READ_ONLY_AGENTS and mutating_tools:
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: read-only audit agent must not have Write/Edit tools")
        if mutating_tools and metadata.get("isolation") != "worktree":
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: write-capable agent requires worktree isolation")


def validate_codex_agents() -> None:
    for path in sorted((REPO_ROOT / ".codex" / "agents").glob("*.toml")):
        metadata = tomllib.loads(path.read_text(encoding="utf-8"))
        if metadata.get("name") != path.stem:
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: name must match filename")
        for key in ("description", "developer_instructions"):
            if not isinstance(metadata.get(key), str) or not metadata[key].strip():
                raise ValueError(f"{path.relative_to(REPO_ROOT)}: non-empty {key} required")
        sandbox = metadata.get("sandbox_mode")
        if sandbox not in ALLOWED_SANDBOX_MODES:
            raise ValueError(
                f"{path.relative_to(REPO_ROOT)}: declare sandbox_mode explicitly (got {sandbox!r})"
            )
        if path.stem in READ_ONLY_AGENTS and sandbox != "read-only":
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: read-only audit agent requires sandbox_mode = \"read-only\"")


def validate_agent_parity() -> None:
    """Every Claude agent has a Codex counterpart that names the skills Claude preloads."""
    for path in sorted((REPO_ROOT / ".claude" / "agents").glob("*.md")):
        counterpart = REPO_ROOT / ".codex" / "agents" / f"{path.stem}.toml"
        if not counterpart.is_file():
            raise ValueError(f"{counterpart.relative_to(REPO_ROOT)}: missing Codex counterpart")
        instructions = tomllib.loads(counterpart.read_text(encoding="utf-8"))["developer_instructions"]
        # Codex cannot preload skills, so the counterpart must tell the agent which skills to read.
        unnamed = sorted(
            skill
            for skill in frontmatter(path).get("skills", [])
            if not re.search(rf"(?<![\w-]){re.escape(skill)}(?![\w-])", instructions)
        )
        if unnamed:
            raise ValueError(
                f"{counterpart.relative_to(REPO_ROOT)}: developer_instructions must name preloaded skills {unnamed}"
            )


def validate_review_checklists() -> None:
    """pr-reviewer names every checklist in .agents/review, and every path it names exists."""
    checklists = {
        path.relative_to(REPO_ROOT).as_posix() for path in (REPO_ROOT / ".agents" / "review").glob("*.md")
    }
    if not checklists:
        raise ValueError(".agents/review: no review checklists found")
    for reviewer in (".claude/agents/pr-reviewer.md", ".codex/agents/pr-reviewer.toml"):
        named = set(re.findall(r"\.agents/review/[\w-]+\.md", (REPO_ROOT / reviewer).read_text(encoding="utf-8")))
        if named != checklists:
            raise ValueError(
                f"{reviewer}: review checklists differ from .agents/review: {sorted(named ^ checklists)}"
            )


def validate_rules() -> None:
    for path in sorted((REPO_ROOT / ".claude" / "rules").glob("*.md")):
        metadata = frontmatter(path)
        paths = metadata.get("paths")
        if not isinstance(paths, list) or not paths or not all(isinstance(item, str) for item in paths):
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: non-empty paths list required")
        # Claude Code reads only `paths` from rule frontmatter; anything else is silently ignored.
        if set(metadata) != {"paths"}:
            raise ValueError(f"{path.relative_to(REPO_ROOT)}: rule frontmatter may only contain paths")


def validate_instruction_entrypoints() -> None:
    agents = REPO_ROOT / "AGENTS.md"
    claude = REPO_ROOT / "CLAUDE.md"
    if len(agents.read_bytes()) >= 32 * 1024:
        raise ValueError("AGENTS.md exceeds the default 32 KiB Codex instruction limit")
    if not claude.read_text(encoding="utf-8").startswith("@AGENTS.md\n"):
        raise ValueError("CLAUDE.md must import AGENTS.md with @AGENTS.md")


def validate_worktree_integration_contract() -> None:
    instructions = (REPO_ROOT / "AGENTS.md").read_text(encoding="utf-8")
    required = (
        "In the job worktree, run `git fetch origin` and `git rebase origin/main`.",
        "In the main checkout, run `git merge --ff-only <job-branch>`.",
    )
    for statement in required:
        if statement not in instructions:
            raise ValueError(f"AGENTS.md missing worktree integration contract: {statement}")
    if re.search(r"git rebase\s+origin/main\s+\S+", instructions):
        raise ValueError("AGENTS.md must not rebase a branch that is checked out in another worktree")


def validate_specialist_ground_truth() -> None:
    jni_review = REPO_ROOT / ".agents" / "review" / "jni-bridge.md"
    surfaces = {
        (jni_review,): (
            "ripdpi-amneziawg-android",
            "core/engine/src/main/kotlin",
        ),
        (
            REPO_ROOT / ".claude" / "agents" / "android-test-runner.md",
            REPO_ROOT / ".codex" / "agents" / "android-test-runner.toml",
        ): (
            "connectedGithubDebugAndroidTest",
            "ripdpi.localNativeAbisDefault=host",
            "app-github-universal-debug.apk",
        ),
    }
    forbidden = (
        "across 3 adapter crates",
        "connectedDebugAndroidTest",
        "createDebugAndroidTestCoverageReport",
        "ripdpi.localNativeAbisDefault=arm64-v8a",
        "40-crate",
        "--package ripdpi-runtime ",
    )
    for paths, required in surfaces.items():
        for path in paths:
            content = path.read_text(encoding="utf-8")
            for value in required:
                if value not in content:
                    raise ValueError(
                        f"{path.relative_to(REPO_ROOT)}: missing current specialist surface {value!r}"
                    )
            for value in forbidden:
                if value in content:
                    raise ValueError(
                        f"{path.relative_to(REPO_ROOT)}: stale specialist surface {value!r}"
                    )
    if "app/src/main/kotlin" in jni_review.read_text(encoding="utf-8"):
        raise ValueError(f"{jni_review.relative_to(REPO_ROOT)}: JNI declarations live under core/engine")


def validate_factual_ground_truth() -> None:
    instructions = (REPO_ROOT / "AGENTS.md").read_text(encoding="utf-8")
    if "`ripdpi.compileSdk`" not in instructions or "`ripdpi.nativeNdkVersion`" not in instructions:
        raise ValueError("AGENTS.md must derive compileSdk and the NDK version from gradle.properties")
    if "libripdpi-" in instructions:
        raise ValueError("AGENTS.md must point to the ARCHITECTURE.md artifact table, not copy it")

    factual_paths = (
        REPO_ROOT / ".agents" / "review" / "async-cancel-safety.md",
        REPO_ROOT / ".agents" / "review" / "jni-bridge.md",
    )
    factual_content = "\n".join(path.read_text(encoding="utf-8") for path in factual_paths)
    for stale in (
        "compileSdk = 36",
        "Gradle 9.4",
        "14 constructor params",
        "71+ Hilt modules",
        "~548 lines",
        "2 crates currently use anyhow",
        "io_loop.rs:122",
        "session.rs:88",
    ):
        if stale in factual_content:
            raise ValueError(f"harness contains stale factual snapshot {stale!r}")
    if re.search(r"(?:MainActivity\.kt|RipDpiNavHost\.kt|libs\.versions\.toml):\d+", factual_content):
        raise ValueError("harness contains brittle Android source line anchors")
    if re.search(
        r"(?:native/rust|app/src)/[^`\s]+\.(?:rs|kt|kts):\d+(?:-\d+)?",
        factual_content,
    ):
        raise ValueError("harness contains brittle project source line anchors")

    lifecycle = (REPO_ROOT / ".claude" / "rules" / "android-vpn-lifecycle.md").read_text(encoding="utf-8")
    for required in (
        "inherits the creating thread's signal mask",
        "process-wide disposition",
        "android_support::ignore_sigpipe()",
        "it is not a Rust panic",
    ):
        if required not in lifecycle:
            raise ValueError(f"android-vpn-lifecycle.md missing SIGPIPE contract {required!r}")
    for stale in ("do NOT inherit the mask", "panic that originates from an unhandled SIGPIPE"):
        if stale in lifecycle:
            raise ValueError(f"android-vpn-lifecycle.md contains stale SIGPIPE claim {stale!r}")


AUTOMATED_BLESS_PATTERN = re.compile(r"RIPDPI_BLESS_GOLDENS\s*[:=]\s*[\"']?(?:1|true)\b|recordRoborazzi", re.IGNORECASE)


def automated_bless_findings(relative_path: str, text: str) -> list[str]:
    """Return one finding for each line that blesses goldens from automation."""
    return [
        f"{relative_path}:{number}: automation must not bless golden fixtures"
        for number, line in enumerate(text.splitlines(), start=1)
        if AUTOMATED_BLESS_PATTERN.search(line) and not line.lstrip().startswith("#")
    ]


def validate_no_automated_bless() -> None:
    sources = [REPO_ROOT / "lefthook.yml", *sorted((REPO_ROOT / ".github" / "workflows").glob("*.y*ml"))]
    findings = [
        finding
        for path in sources
        if path.is_file()
        for finding in automated_bless_findings(str(path.relative_to(REPO_ROOT)), path.read_text(encoding="utf-8"))
    ]
    if findings:
        raise ValueError("; ".join(findings))


def main() -> int:
    try:
        names = skill_names()
        validate_mirrors(names)
        validate_claude_agents(names)
        validate_codex_agents()
        validate_agent_parity()
        validate_review_checklists()
        validate_rules()
        validate_instruction_entrypoints()
        validate_worktree_integration_contract()
        validate_specialist_ground_truth()
        validate_factual_ground_truth()
        validate_no_automated_bless()
    except (OSError, ValueError, KeyError, json.JSONDecodeError, tomllib.TOMLDecodeError, yaml.YAMLError) as exc:
        print(f"HARNESS MANIFEST ERROR: {exc}", file=sys.stderr)
        return 1
    print(
        "HARNESS MANIFESTS CLEAN -- "
        f"{len(names)} skills, "
        f"{len(list((REPO_ROOT / '.claude/agents').glob('*.md')))} Claude agents, "
        f"{len(list((REPO_ROOT / '.codex/agents').glob('*.toml')))} Codex agents"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
