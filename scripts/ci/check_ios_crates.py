#!/usr/bin/env python3
"""Compile each network crate separately so feature unification cannot hide missing dependencies."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common import REPO_ROOT
from check_native_architecture_contracts import is_android_jni_dependency

WORKSPACE = REPO_ROOT / "native" / "rust" / "network"
MANIFEST = WORKSPACE / "Cargo.toml"
CARGO = ["bash", str(REPO_ROOT / "scripts" / "ci" / "cargo-guarded.sh"), "cargo"]
TARGET = "aarch64-apple-ios"


def network_crates(metadata: dict) -> set[str]:
    groups = metadata["metadata"]["ripdpi"]["group-dependencies"]
    crates = Path(metadata["workspace_root"]) / "crates"
    result = set()
    for package in metadata["packages"]:
        manifest = Path(package["manifest_path"])
        if manifest.is_relative_to(crates) and manifest.parent.parent.name in groups:
            result.add(package["name"])
    return result


def main() -> int:
    metadata = json.loads(
        subprocess.run(
            [*CARGO, "metadata", "--locked", "--no-deps", "--format-version", "1", "--manifest-path", str(MANIFEST)],
            cwd=WORKSPACE,
            check=True,
            capture_output=True,
            text=True,
        ).stdout
    )
    members = network_crates(metadata)
    forbidden = set(metadata["metadata"]["ripdpi"]["ios-check"]["forbidden"])
    listed = sorted(members - forbidden)
    failures = [f"{crate}: forbidden, but not a network crate" for crate in sorted(forbidden - members)]
    if not listed:
        failures.append("no network crates to check")
    for crate in listed:
        print(f"==> {crate} ({TARGET})", flush=True)
        check = subprocess.run(
            [*CARGO, "check", "--locked", "--manifest-path", str(MANIFEST), "-p", crate, "--target", TARGET],
            cwd=WORKSPACE,
            check=False,
        )
        if check.returncode != 0:
            failures.append(f"{crate}: does not compile for {TARGET}")
        closure = subprocess.run(
            [*CARGO, "tree", "--locked", "--manifest-path", str(MANIFEST), "-p", crate, "--target", TARGET]
            + ["--edges", "normal", "--prefix", "none"],
            cwd=WORKSPACE,
            check=True,
            capture_output=True,
            text=True,
        ).stdout
        linked = {line.split(" ", 1)[0] for line in closure.splitlines()}
        for name in sorted(linked):
            if name in forbidden or is_android_jni_dependency(name):
                failures.append(f"{crate}: links {name}, which an iOS build must not contain")
    for failure in failures:
        print(f"ios-check: {failure}", file=sys.stderr)
    if failures:
        return 1
    print(f"ios-check: {len(listed)} crates compile for {TARGET}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
