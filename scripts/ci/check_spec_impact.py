#!/usr/bin/env python3
"""Warn when behavior code changes without a docs/specs update.

    check_spec_impact.py --commit-msg FILE   staged changes plus the message being written
    check_spec_impact.py --range BASE..HEAD  every commit in the range (CI annotations)

A commit that changes no behavior says so with a `Spec-Impact: none` trailer.
The check only warns: it replaces the old OpenSpec archive step as a reminder,
not as a gate. It also flags commits that change code, its test, and its spec
together, so a reviewer reads the spec diff first.
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

# Every production source set (main, flavors, editions) of app and every core module;
# resources and Rust dev crates do not carry specified behavior.
CODE = re.compile(r"^(app|core/.+?)/src/(?!test|androidTest)[^/]+/(?!res/)|^native/rust/crates/(?!dev/).+/src/")
TEST = re.compile(r"/src/(test|androidTest)[^/]*/|^native/rust/crates/.+/tests/|_tests?\.rs$|/tests?\.rs$")
SPEC = re.compile(r"^docs/specs/.+\.md$")
TRAILER = re.compile(r"^Spec-Impact:\s*none\s*$", re.MULTILINE | re.IGNORECASE)


def git(*args: str) -> str:
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def warnings(files: list[str], message: str) -> list[str]:
    code = [f for f in files if CODE.search(f) and not TEST.search(f)]
    tests = [f for f in files if TEST.search(f)]
    specs = [f for f in files if SPEC.search(f)]
    found = []
    if code and not specs and not TRAILER.search(message):
        found.append(
            f"behavior code changed ({code[0]}{' and more' if len(code) > 1 else ''}) without a docs/specs update; "
            "update the spec or add a 'Spec-Impact: none' trailer"
        )
    if code and tests and specs:
        found.append("code, tests, and specs change together; review the docs/specs diff on its own first")
    return found


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[0] == "--commit-msg":
        files = git("diff", "--cached", "--name-only").split()
        for warning in warnings(files, Path(argv[1]).read_text(encoding="utf-8")):
            print(f"spec-impact: {warning}", file=sys.stderr)
        return 0
    if len(argv) == 2 and argv[0] == "--range":
        base = argv[1].split("..")[0]
        if subprocess.run(["git", "cat-file", "-e", f"{base}^{{commit}}"], capture_output=True, check=False).returncode:
            print(f"::warning title=Spec impact::base {base} is not in this clone (force push?); check skipped")
            return 0
        for sha in git("rev-list", "--no-merges", argv[1]).split():
            files = git("diff-tree", "--no-commit-id", "--name-only", "-r", sha).split()
            for warning in warnings(files, git("log", "-1", "--format=%B", sha)):
                print(f"::warning title=Spec impact {sha[:10]}::{warning}")
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
