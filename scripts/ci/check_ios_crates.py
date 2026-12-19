#!/usr/bin/env python3
"""Check that every crate listed for iOS still compiles for an iOS target.

The list is `[workspace.metadata.ripdpi.ios-check] crates` in
native/rust/network/Cargo.toml. Each crate is checked alone with its default features,
because a workspace build unifies features and hides a missing one. Cargo runs
from native/rust/network, so rust-toolchain.toml and .cargo/config.toml apply. A listed
name that is not a workspace member fails the check, so a rename cannot shrink
the coverage silently.

`forbidden` in the same table lists the workspace crates that an iOS build must
not link (docs/adr/0041-snell-relay-cargo-feature.md). The check fails when the
normal dependencies of a listed crate reach one of them for the iOS target.
"""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from _common import REPO_ROOT

WORKSPACE = REPO_ROOT / "native" / "rust" / "network"
MANIFEST = WORKSPACE / "Cargo.toml"
CARGO = ["bash", str(REPO_ROOT / "scripts" / "ci" / "cargo-guarded.sh"), "cargo"]
TARGET = "aarch64-apple-ios"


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
    listed = metadata["metadata"]["ripdpi"]["ios-check"]["crates"]
    forbidden = metadata["metadata"]["ripdpi"]["ios-check"]["forbidden"]
    members = {package["name"] for package in metadata["packages"]}
    failures = [f"{crate}: listed more than once" for crate in sorted(set(listed)) if listed.count(crate) > 1]
    if not listed:
        failures.append("the ios-check list is empty")
    for crate in forbidden:
        if crate not in members:
            failures.append(f"{crate}: forbidden, but not a workspace member (renamed or removed?)")
    for crate in listed:
        if crate not in members:
            failures.append(f"{crate}: not a workspace member (renamed or removed?)")
            continue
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
        for name in forbidden:
            if name in linked:
                failures.append(f"{crate}: links {name}, which an iOS build must not contain")
    for failure in failures:
        print(f"ios-check: {failure}", file=sys.stderr)
    if failures:
        print(
            "ios-check: fix the crate, or remove it from [workspace.metadata.ripdpi.ios-check] "
            f"in {MANIFEST.relative_to(REPO_ROOT)} when iOS no longer needs it.",
            file=sys.stderr,
        )
        return 1
    print(f"ios-check: {len(listed)} crates compile for {TARGET}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
