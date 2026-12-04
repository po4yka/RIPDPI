"""Tests of the boundary checks on a fixture workspace in a temporary git repository."""

from __future__ import annotations

import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci"))

import check_structure as structure
import check_structure_boundary as sut

CRATES = "native/rust/crates"
WORKSPACE = """\
[workspace]
members = []

[workspace.dependencies]
libc = "0.2"
os = { package = "nix", version = "0.30" }
"""


def manifest(name: str, body: str = "") -> str:
    return f'[package]\nname = "{name}"\nversion = "0.1.0"\n\n{body}'


FILES = {
    "native/rust/Cargo.toml": WORKSPACE,
    f"{CRATES}/dpi/plain/Cargo.toml": manifest(
        "plain", '[dependencies]\nlibc = "0.2"\n'
    ),
    f"{CRATES}/dpi/plain/src/lib.rs": "",
    f"{CRATES}/runtime/renamed/Cargo.toml": manifest(
        "renamed", '[dependencies]\nsys = { package = "libc", version = "0.2" }\n'
    ),
    f"{CRATES}/runtime/renamed/src/lib.rs": "",
    f"{CRATES}/tunnel/inherited/Cargo.toml": manifest(
        "inherited", "[dependencies]\nos = { workspace = true }\n"
    ),
    f"{CRATES}/tunnel/inherited/src/lib.rs": "",
    f"{CRATES}/diagnostics/targeted/Cargo.toml": manifest(
        "targeted", "[target.'cfg(unix)'.dependencies]\nlibc = \"0.2\"\n"
    ),
    f"{CRATES}/diagnostics/targeted/src/lib.rs": "",
    f"{CRATES}/dpi/dev-only/Cargo.toml": manifest(
        "dev-only",
        '[dev-dependencies]\nlibc = "0.2"\n\n[build-dependencies]\nnix = "0.30"\n',
    ),
    f"{CRATES}/dpi/dev-only/src/lib.rs": "",
    f"{CRATES}/platform/port/Cargo.toml": manifest(
        "port", '[dependencies]\nlibc = "0.2"\n'
    ),
    f"{CRATES}/platform/port/src/lib.rs": "",
    f"{CRATES}/android/support/Cargo.toml": manifest("support"),
    f"{CRATES}/android/support/src/lib.rs": "pub trait Bridge {\n    fn call(&self);\n}\n",
    f"{CRATES}/android/adapter/Cargo.toml": manifest("adapter"),
    f"{CRATES}/android/adapter/src/lib.rs": """\
mod entry;
mod types;
mod moved;
mod local_trait;
mod android_trait;
mod reexport;
mod statics;
""",
    f"{CRATES}/android/adapter/src/entry.rs": """\
use jni::JNIEnv;

pub fn start(env: JNIEnv) -> u64 {
    helper(1)
}

fn helper(n: u64) -> u64 {
    n + 1
}
""",
    f"{CRATES}/android/adapter/src/types.rs": """\
use std::fmt;

#[derive(Debug, Clone)]
pub(crate) struct Handle(u64);

pub enum Kind {
    A,
    B,
}

pub const LIMIT: usize = 4;

impl fmt::Display for Handle {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}", self.0)
    }
}

impl From<u64> for Handle {
    fn from(value: u64) -> Self {
        Self(value)
    }
}

impl<T: Into<u64>> serde::Serialize for Wrapper<T> {
    fn serialize(&self) {}
}

#[cfg(test)]
mod tests {
    fn only_in_tests() {}
}
""",
    f"{CRATES}/android/adapter/src/moved.rs": """\
pub(crate) struct State;

impl State {
    pub fn tick(&self) -> &'static str {
        ""
    }
}

pub async fn run(callback: impl Into<String>) {}
""",
    f"{CRATES}/android/adapter/src/local_trait.rs": """\
pub trait Sink {
    fn push(&self);
}

impl Sink for crate::types::Handle {
    fn push(&self) {}
}
""",
    f"{CRATES}/android/adapter/src/android_trait.rs": """\
use support::Bridge;

pub struct Caller;

impl Bridge for Caller {
    fn call(&self) {}
}
""",
    f"{CRATES}/android/adapter/src/reexport.rs": "pub use crate::moved::run;\npub(crate) use crate::types::Kind;\n",
    f"{CRATES}/android/adapter/src/statics.rs": "static mut COUNTER: u64 = 0;\n\nmacro_rules! noop {\n    () => {};\n}\n",
}


def run(root: Path, *args: str) -> tuple[int, dict]:
    with contextlib.redirect_stdout(io.StringIO()):
        code = sut.main(list(args), root)
    return code, json.loads(
        (root / "build/reports/structure/boundary.json").read_text(encoding="utf-8")
    )


class BoundaryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.tmp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.tmp.name)
        for path, text in FILES.items():
            (cls.root / path).parent.mkdir(parents=True, exist_ok=True)
            (cls.root / path).write_text(text, encoding="utf-8")
        (cls.root / structure.scopes_file("boundary")).parent.mkdir(
            parents=True, exist_ok=True
        )
        (cls.root / structure.scopes_file("boundary")).write_text("", encoding="utf-8")
        subprocess.run(["git", "init", "-q"], cwd=cls.root, check=True)
        cls.code, cls.report = run(cls.root)
        cls.findings = {
            check: {
                v["path"]: v["members"]
                for v in cls.report["violations"]
                if v["check"] == check
            }
            for check in sut.CHECKS
        }

    @classmethod
    def tearDownClass(cls) -> None:
        cls.tmp.cleanup()

    def test_report_mode_exits_zero(self) -> None:
        self.assertEqual(self.code, 0)

    def test_platform_port_finds_each_production_spelling(self) -> None:
        self.assertEqual(
            self.findings["platform-port"],
            {
                f"{CRATES}/diagnostics/targeted/Cargo.toml": ["libc"],
                f"{CRATES}/dpi/plain/Cargo.toml": ["libc"],
                f"{CRATES}/runtime/renamed/Cargo.toml": ["libc"],
                f"{CRATES}/tunnel/inherited/Cargo.toml": ["nix"],
            },
        )

    def test_jni_thin_flags_code_outside_jni_modules(self) -> None:
        self.assertEqual(
            self.findings["jni-thin"],
            {
                f"{CRATES}/android/adapter/src/moved.rs": ["impl State", "fn run"],
                f"{CRATES}/android/adapter/src/local_trait.rs": [
                    "trait Sink",
                    "impl Sink for crate::types::Handle",
                ],
                f"{CRATES}/android/adapter/src/android_trait.rs": [
                    "impl Bridge for Caller"
                ],
                f"{CRATES}/android/adapter/src/statics.rs": [
                    "static COUNTER",
                    "macro_rules noop",
                ],
                f"{CRATES}/android/support/src/lib.rs": ["trait Bridge"],
            },
        )

    def test_check_fails_only_for_an_enforced_scope(self) -> None:
        scopes = self.root / structure.scopes_file("boundary")
        try:
            scopes.write_text(f"{CRATES}/platform\n", encoding="utf-8")
            self.assertEqual(run(self.root, "--check")[0], 0)
            scopes.write_text(f"{CRATES}/android/adapter\n", encoding="utf-8")
            self.assertEqual(run(self.root, "--check")[0], 1)
        finally:
            scopes.write_text("", encoding="utf-8")


if __name__ == "__main__":
    unittest.main()
