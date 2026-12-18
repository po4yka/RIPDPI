"""Helpers shared by the CI scripts in this directory.

Scripts import this module after putting their own directory on ``sys.path``,
so it resolves for direct runs from any working directory and for imports.
"""

from __future__ import annotations

import re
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


RUST_CRATES_ROOTS: tuple[Path, ...] = (
    REPO_ROOT / "native" / "rust" / "crates",
    REPO_ROOT / NETWORK_WORKSPACE / "crates",
)


def rust_crate_sources() -> list[Path]:
    """Return every `.rs` file under `src/` of a crate in the application or the network workspace."""
    return sorted(path for root in RUST_CRATES_ROOTS for path in root.glob("*/*/src/**/*.rs"))
