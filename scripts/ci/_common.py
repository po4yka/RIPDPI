"""Helpers shared by the CI scripts in this directory.

Scripts import this module after putting their own directory on ``sys.path``,
so it resolves for direct runs from any working directory and for imports.
"""

from __future__ import annotations

import re
import subprocess
from pathlib import Path

REPO_ROOT: Path = Path(__file__).resolve().parents[2]

NETWORK_WORKSPACE: Path = Path("native/rust/network")
NETWORK_CONTRACT_FIXTURES: Path = NETWORK_WORKSPACE / "contract-fixtures"

_BLOCK_COMMENT_RE = re.compile(r"/\*.*?\*/", re.DOTALL)
_LINE_COMMENT_RE = re.compile(r"//[^\n]*")


def strip_comments(text: str) -> str:
    """Remove Rust-style block and line comments (not string-literal aware)."""
    text = _BLOCK_COMMENT_RE.sub("", text)
    return _LINE_COMMENT_RE.sub("", text)


def worktree_files(root: Path, *pathspecs: str) -> list[str]:
    """Return the files below `root` that git tracks or would add, as sorted relative paths.

    A new file counts before `git add`; a file that `.gitignore` excludes never does,
    so local build output cannot change a gate. On a clean checkout this is `git ls-files`.
    """
    listed = subprocess.run(
        ["git", "ls-files", "-co", "--exclude-standard", "-z", "--", *pathspecs],
        cwd=root,
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    return sorted(path for path in set(listed.split("\0")) if path and (root / path).is_file())


RUST_CRATES_ROOTS: tuple[Path, ...] = (
    REPO_ROOT / "native" / "rust" / "crates",
    REPO_ROOT / NETWORK_WORKSPACE / "crates",
)


def rust_crate_sources() -> list[Path]:
    """Return every `.rs` file under `src/` of a crate in the application or the network workspace."""
    return sorted(path for root in RUST_CRATES_ROOTS for path in root.glob("*/*/src/**/*.rs"))
