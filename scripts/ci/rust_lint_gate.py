#!/usr/bin/env python3
"""Run scripts/ci/run-rust-lint.sh when CI would run its rust-lint job.

The changed paths are the difference between the merge base with origin/main and
the working tree, plus the new files that git would add. The route comes from
resolve_change_routing.py, which CI uses. An unknown base or an empty change set
runs the lint.
"""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common import REPO_ROOT
from resolve_change_routing import routing_outputs


def changed_paths(root: Path) -> list[str]:
    def git(*args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(["git", *args], cwd=root, capture_output=True, text=True)

    base = git("merge-base", "origin/main", "HEAD")
    if base.returncode != 0:
        return []
    changed = git("diff", "--name-only", base.stdout.strip()).stdout
    added = git("ls-files", "--others", "--exclude-standard").stdout
    return (changed + added).splitlines()


def lint_needed(paths: list[str]) -> bool:
    outputs = routing_outputs(paths)
    return "true" in (outputs["run_full_ci"], outputs["run_rust_native_ci"])


def main() -> int:
    paths = changed_paths(REPO_ROOT)
    if not lint_needed(paths):
        print(f"Rust lint skipped: CI does not run rust-lint for these {len(paths)} changed files.")
        return 0
    return subprocess.run(["bash", str(REPO_ROOT / "scripts/ci/run-rust-lint.sh")]).returncode


if __name__ == "__main__":
    sys.exit(main())
