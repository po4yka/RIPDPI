"""Helpers shared by the CI scripts in this directory.

Scripts import this module after putting their own directory on ``sys.path``,
so it resolves for direct runs from any working directory and for imports.
"""

from __future__ import annotations

import re
import subprocess
from pathlib import Path

REPO_ROOT: Path = Path(__file__).resolve().parents[2]

ANDROID_LIBRARIES = Path("external/android-libraries")
ANDROID_CORE = (ANDROID_LIBRARIES / "core").as_posix()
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
    def listed(*options: str) -> set[str]:
        files = subprocess.check_output(
            ["git", "ls-files", *options, "-z", "--", *pathspecs], cwd=root, text=True
        )
        return set(files.split("\0"))

    tracked = listed("--cached", "--recurse-submodules")
    untracked = listed("--others", "--exclude-standard")
    return sorted(
        path for path in tracked | untracked
        if path and (not path.startswith(f"{ANDROID_LIBRARIES}/") or path.startswith(f"{ANDROID_CORE}/"))
        and (root / path).is_file()
    )


RUST_CRATES_ROOTS: tuple[Path, ...] = (
    REPO_ROOT / "native" / "rust" / "crates",
    REPO_ROOT / NETWORK_WORKSPACE / "crates",
)


def rust_crate_sources() -> list[Path]:
    """Return every `.rs` file under `src/` of a crate in the application or the network workspace."""
    return sorted(path for root in RUST_CRATES_ROOTS for path in root.glob("*/*/src/**/*.rs"))
